package io.github.rsgarrido.sazanami.online.lyricsearch

import io.github.rsgarrido.sazanami.data.local.LyricsOverrideEntity
import io.github.rsgarrido.sazanami.lyrics.LrcParser
import io.github.rsgarrido.sazanami.lyrics.LyricsCommitPolicy
import io.github.rsgarrido.sazanami.lyrics.LyricsCommitResult
import io.github.rsgarrido.sazanami.lyrics.LyricsDocumentEditor
import io.github.rsgarrido.sazanami.lyrics.LyricsDraftState
import io.github.rsgarrido.sazanami.lyrics.LyricsEditError
import io.github.rsgarrido.sazanami.lyrics.LyricsEditException
import io.github.rsgarrido.sazanami.lyrics.LyricsLookupResult
import io.github.rsgarrido.sazanami.lyrics.LyricsOverrideReader
import io.github.rsgarrido.sazanami.lyrics.LyricsSource
import io.github.rsgarrido.sazanami.lyrics.LyricsSourceDocument
import io.github.rsgarrido.sazanami.lyrics.LyricsSourceIssue
import io.github.rsgarrido.sazanami.lyrics.SongLyricsIdentity
import io.github.rsgarrido.sazanami.lyrics.SourcedLyrics
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * In-memory override storage with the store's commit order: validation, target resolution,
 * restore epoch, override revision (the real [LyricsCommitPolicy]), then the guard, then the
 * write, all under one lock that stands in for the database transaction. Also serves the rows to
 * the real local lyrics repository, like the store does. Gates hold a commit at chosen points.
 * Room-backed behavior is covered by the instrumented persistence test.
 */
internal class FakeOnlineLyricsPersistence : OnlineLyricsPersistence, LyricsOverrideReader {
    private val transaction = Mutex()
    private val parser = LrcParser()
    private val editor = LyricsDocumentEditor(parser)
    private val rows = LinkedHashMap<String, MutableList<LyricsOverrideEntity>>()

    @Volatile var epochValue = "initial"
    /** Track keys the library no longer resolves, or resolves to more than one track. */
    val missing: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())
    val ambiguous: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())

    /** Awaited before the transaction starts, once a commit has begun. */
    @Volatile var beforeTransaction: CompletableDeferred<Unit>? = null
    /** Awaited after the guard accepted and before the row is written. */
    @Volatile var afterGuard: CompletableDeferred<Unit>? = null
    @Volatile var failWrite = false
    /** Completed when a commit begins (before [beforeTransaction]). */
    @Volatile var commitStarted = CompletableDeferred<Unit>()
    /** Completed with the guard's answer. */
    @Volatile var guardAnswered = CompletableDeferred<Boolean>()

    val commits = AtomicInteger()
    val writes = AtomicInteger()

    fun rowsFor(trackKey: String): List<LyricsOverrideEntity> = synchronized(rows) { rows[trackKey].orEmpty().toList() }

    fun allRows(): List<LyricsOverrideEntity> = synchronized(rows) { rows.values.flatten() }

    /** Stores a row as the editor (or a restore) would, bypassing every check. */
    fun put(trackKey: String, text: String, id: String = UUID.randomUUID().toString(), originId: String = ""): LyricsOverrideEntity {
        val source = parser.parseSource(text.toByteArray(Charsets.UTF_8))
        val row = LyricsOverrideEntity(id, "{}", trackKey, source.serializeUnchanged(), UUID.randomUUID().toString(),
            source.revision, timing(source), originId, source.revision, 1L, 1L, "BOUND")
        synchronized(rows) {
            val list = rows.getOrPut(trackKey) { mutableListOf() }
            list.removeAll { it.id == id }
            list += row
        }
        return row
    }

    /** A backup restore: rows replaced and the epoch changed atomically. */
    fun restore(replacement: Map<String, List<LyricsOverrideEntity>> = emptyMap()) = synchronized(rows) {
        rows.clear()
        replacement.forEach { (key, list) -> rows[key] = list.toMutableList() }
        epochValue = UUID.randomUUID().toString()
    }

    override suspend fun epoch(): String = epochValue

    override suspend fun associated(target: SongLyricsIdentity): List<LyricsOverrideEntity> = rowsFor(target.trackKey)

    override suspend fun find(song: SongLyricsIdentity): LyricsLookupResult? {
        val found = rowsFor(song.trackKey)
        if (found.isEmpty()) return null
        if (found.size > 1) {
            return LyricsLookupResult.Unavailable(listOf(LyricsSourceIssue(song.trackKey, LyricsSourceIssue.Kind.AMBIGUOUS)))
        }
        val row = found.single()
        val source = editor.parse(row.sourceBytes)
        return LyricsLookupResult.Found(SourcedLyrics(parser.project(source), LyricsSource.LocalOverride(row.id), source, row.revision))
    }

    override suspend fun commit(
        target: SongLyricsIdentity,
        source: LyricsSourceDocument,
        baseline: LyricsDraftState,
        guard: () -> Boolean
    ): LyricsCommitResult? {
        commits.incrementAndGet()
        commitStarted.complete(Unit)
        beforeTransaction?.await()
        return transaction.withLock {
            try {
                editor.validate(source)
                if (target.reference == null || target.trackKey in missing) throw LyricsEditException(LyricsEditError.TARGET_MISSING)
                if (target.trackKey in ambiguous) throw LyricsEditException(LyricsEditError.TARGET_AMBIGUOUS)
                if (epochValue != baseline.epoch) throw LyricsEditException(LyricsEditError.RESTORE_CONFLICT)
                val previous = LyricsCommitPolicy.previous(rowsFor(target.trackKey), baseline)
                val accepted = guard()
                guardAnswered.complete(accepted)
                if (!accepted) return@withLock null
                afterGuard?.await()
                if (failWrite) throw IllegalStateException("Synthetic storage failure")
                val row = LyricsOverrideEntity(previous?.id ?: UUID.randomUUID().toString(), "{}", target.trackKey,
                    source.serializeUnchanged(), UUID.randomUUID().toString(), source.revision, timing(source),
                    baseline.originId, baseline.originRevision, previous?.createdAt ?: 2L, 2L, "BOUND")
                synchronized(rows) { rows[target.trackKey] = mutableListOf(row) }
                writes.incrementAndGet()
                LyricsCommitResult.Saved(row)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: LyricsEditException) {
                LyricsCommitResult.Failed(failure.reason)
            } catch (_: IllegalStateException) {
                LyricsCommitResult.Failed(LyricsEditError.STORAGE)
            }
        }
    }

    val removals = AtomicInteger()

    /** The store's removal checks: restore epoch, a single matching row, then identity and revision. */
    override suspend fun removeOverride(
        target: SongLyricsIdentity,
        overrideId: String,
        overrideRevision: String,
        epoch: String
    ): LyricsEditError? = transaction.withLock {
        removals.incrementAndGet()
        if (epochValue != epoch) return@withLock LyricsEditError.RESTORE_CONFLICT
        if (failWrite) return@withLock LyricsEditError.STORAGE
        synchronized(rows) {
            val list = rows[target.trackKey].orEmpty()
            if (list.size > 1) return@withLock LyricsEditError.TARGET_AMBIGUOUS
            val row = list.singleOrNull() ?: return@withLock LyricsEditError.REVISION_CONFLICT
            if (row.id != overrideId || row.revision != overrideRevision) return@withLock LyricsEditError.REVISION_CONFLICT
            rows.remove(target.trackKey)
        }
        null
    }

    private fun timing(source: LyricsSourceDocument): String =
        SourcedLyrics(parser.project(source), LyricsSource.LocalOverride("")).timing.name
}
