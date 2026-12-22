package io.github.rsgarrido.sazanami.online.lyricsearch

import io.github.rsgarrido.sazanami.data.local.LyricsOverrideEntity
import io.github.rsgarrido.sazanami.lyrics.LyricsCommitResult
import io.github.rsgarrido.sazanami.lyrics.LyricsDraftState
import io.github.rsgarrido.sazanami.lyrics.LyricsEditError
import io.github.rsgarrido.sazanami.lyrics.LyricsOverrideOrigin
import io.github.rsgarrido.sazanami.lyrics.LyricsOverrideStore
import io.github.rsgarrido.sazanami.lyrics.LyricsSourceDocument
import io.github.rsgarrido.sazanami.lyrics.LyricsTiming
import io.github.rsgarrido.sazanami.lyrics.SongLyricsIdentity
import io.github.rsgarrido.sazanami.online.lyrics.LrclibProvider
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFormat
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsProvenance

/**
 * Saves explicitly selected online lyrics as an ordinary app-managed lyrics override: the same
 * table, target resolution, size budget, revision and restore-epoch checks, removal and backup as
 * lyrics saved in the editor. There is no separate store for online lyrics.
 */
internal interface OnlineLyricsPersistence {
    /** The restore epoch; it changes atomically with a backup restore. */
    suspend fun epoch(): String

    /** App-managed overrides currently bound to [target]; more than one is ambiguous. */
    suspend fun associated(target: SongLyricsIdentity): List<LyricsOverrideEntity>

    /**
     * Commits [source] as [target]'s override if every check passes and [guard], evaluated inside
     * the write transaction immediately before the write, returns true. Null means the guard
     * refused and nothing was written. An editor draft for the target is kept.
     */
    suspend fun commit(
        target: SongLyricsIdentity,
        source: LyricsSourceDocument,
        baseline: LyricsDraftState,
        guard: () -> Boolean
    ): LyricsCommitResult?

    /**
     * Removes [target]'s override through the store's own removal, only if it is still the row
     * [overrideId] at [overrideRevision] and no backup was restored since [epoch]. An editor draft
     * for the target is kept. Null when removed; otherwise the store's reason.
     */
    suspend fun removeOverride(target: SongLyricsIdentity, overrideId: String, overrideRevision: String, epoch: String): LyricsEditError?
}

internal class OverrideStoreOnlineLyricsPersistence(private val store: LyricsOverrideStore) : OnlineLyricsPersistence {
    override suspend fun removeOverride(
        target: SongLyricsIdentity,
        overrideId: String,
        overrideRevision: String,
        epoch: String
    ): LyricsEditError? = store.remove(
        target,
        LyricsDraftState(epoch = epoch, originId = "", originRevision = "", overrideId = overrideId,
            overrideRevision = overrideRevision, baselineChecksum = ""),
        retainDraft = true
    )

    override suspend fun epoch(): String = store.epoch()

    override suspend fun associated(target: SongLyricsIdentity): List<LyricsOverrideEntity> = store.associated(target)

    override suspend fun commit(
        target: SongLyricsIdentity,
        source: LyricsSourceDocument,
        baseline: LyricsDraftState,
        guard: () -> Boolean
    ): LyricsCommitResult? = store.commitGuarded(target, source, baseline, retainDraft = true, guard = guard)
}

/** Provenance recovered from a saved override, for attribution in a future interface. */
data class OnlineLyricsSavedOrigin(
    val providerId: String,
    /** Null when it was not preserved: backups keep the provider but not its record. */
    val recordId: String?,
    /** From the saved document's timing, which the selected format determines. */
    val format: OnlineLyricsFormat,
    /** The stored document is still exactly the one retrieved. */
    val unchanged: Boolean
)

/**
 * Provenance stored in the override's existing origin columns, without a schema change:
 *
 * - origin id: `<provider id>:<record id>`, e.g. `lrclib:3141`. Backups keep the part before
 *   the first colon (the provider), as they do for every other origin.
 * - origin revision: the SHA-256 digest of the exact saved document bytes, which is also the
 *   override's checksum when saved; plain and synchronized documents never share it because
 *   their bytes differ.
 * - format: the stored timing (plain, or line/word synchronized).
 *
 * Recording a provider asserts nothing about the content's license. Editing the override in the
 * lyrics editor replaces its origin with the editor's, as for any other origin.
 *
 * [SYNTHETIC_PROVIDER_ID] marks made-up lyrics saved from a debug build's synthetic source, so
 * they are never attributed to a real provider (also after a backup is restored elsewhere).
 */
object OnlineLyricsOrigin {
    const val SYNTHETIC_PROVIDER_ID = LyricsOverrideOrigin.SYNTHETIC

    private val providers = setOf(LrclibProvider.ID, SYNTHETIC_PROVIDER_ID)

    fun originId(provenance: OnlineLyricsProvenance): String {
        require(provenance.providerId in providers) { "Unknown lyrics provider" }
        require(provenance.recordId.isNotEmpty() && ':' !in provenance.recordId) { "Invalid provider record" }
        return "${provenance.providerId}:${provenance.recordId}"
    }

    /** Null for overrides that did not come from an online provider. */
    fun of(row: LyricsOverrideEntity): OnlineLyricsSavedOrigin? {
        val providerId = row.originId.substringBefore(':')
        if (providerId !in providers) return null
        val recordId = row.originId.substringAfter(':', missingDelimiterValue = "").takeIf { it.isNotEmpty() }
        val format = when (row.timing) {
            LyricsTiming.PLAIN.name -> OnlineLyricsFormat.PLAIN
            LyricsTiming.LINE.name, LyricsTiming.WORD.name -> OnlineLyricsFormat.SYNCED
            else -> return null
        }
        return OnlineLyricsSavedOrigin(providerId, recordId, format, unchanged = row.originRevision == row.checksum)
    }
}
