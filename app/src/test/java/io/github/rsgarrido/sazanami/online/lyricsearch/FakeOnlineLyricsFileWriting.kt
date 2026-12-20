package io.github.rsgarrido.sazanami.online.lyricsearch

import io.github.rsgarrido.sazanami.data.EmbeddedLyricsField
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsFileFormat
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsFileRevision
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsInspection
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteGuard
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteProblem
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteResult
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.lyrics.SongLyricsIdentity
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred

/**
 * A music file in memory, written with the real writer's guard protocol: the guard is asked
 * whether the write is still current, then the commit boundary is requested, and only then is
 * anything "written". Gates hold a write before or after the boundary. No file is touched.
 */
internal class FakeOnlineLyricsFileWriting : OnlineLyricsFileWriting {
    @Volatile var support = OnlineLyricsFileWriteSupport.SUPPORTED
    @Volatile var embeddedText: String? = null
    @Volatile var revision = EmbeddedLyricsFileRevision(1000L, 1L, "initial")
    /** When set, inspections report this problem instead of a writable file. */
    @Volatile var inspectionProblem: EmbeddedLyricsWriteProblem? = null
    /** When set, the write ends with this result once past the boundary. */
    @Volatile var outcome: EmbeddedLyricsWriteResult? = null
    /** When set, thrown by inspections (e.g. an [Error] the controller must never catch). */
    @Volatile var inspectionFailure: Throwable? = null
    /** When set, thrown by the write once past the boundary, like [inspectionFailure]. */
    @Volatile var commitFailure: Throwable? = null

    /** Every settled write the controller handed to [followUp], in order, whatever session was shown. */
    val settled = CopyOnWriteArrayList<Pair<Song, OnlineLyricsFileWriteStatus>>()
    val followUp = OnlineLyricsFileWriteFollowUp { song, outcome -> settled += song to outcome }
    /** Called with the written text, e.g. to make the local repository read it. */
    @Volatile var onWritten: (String) -> Unit = {}

    @Volatile var beforeBoundary: CompletableDeferred<Unit>? = null
    @Volatile var afterBoundary: CompletableDeferred<Unit>? = null
    val writeStarted = CompletableDeferred<Unit>()
    val boundaryAnswered = CompletableDeferred<Boolean>()

    val inspections = AtomicInteger()
    val writeCalls = AtomicInteger()
    val writes = AtomicInteger()
    val published = AtomicInteger()
    @Volatile var writtenText: String? = null

    override fun support(song: Song) = support

    override suspend fun inspect(target: SongLyricsIdentity, song: Song, synchronized: Boolean): EmbeddedLyricsInspection {
        inspections.incrementAndGet()
        inspectionFailure?.let { throw it }
        inspectionProblem?.let { return EmbeddedLyricsInspection.NotWritable(it) }
        val existing = embeddedText
        return EmbeddedLyricsInspection.Writable(
            EmbeddedLyricsFileFormat.MP3,
            EmbeddedLyricsField.Id3Uslt("XXX", "", replacesExisting = existing != null),
            existing,
            revision
        )
    }

    override suspend fun write(
        target: SongLyricsIdentity,
        song: Song,
        text: String,
        synchronized: Boolean,
        expected: EmbeddedLyricsFileRevision,
        guard: EmbeddedLyricsWriteGuard
    ): EmbeddedLyricsWriteResult {
        writeCalls.incrementAndGet()
        writeStarted.complete(Unit)
        if (expected != revision) return EmbeddedLyricsWriteResult.NotWritten(EmbeddedLyricsWriteProblem.FILE_CHANGED)
        beforeBoundary?.await()
        if (!guard.isCurrent()) {
            boundaryAnswered.complete(false)
            return EmbeddedLyricsWriteResult.NotWritten(EmbeddedLyricsWriteProblem.CANCELLED)
        }
        val committing = guard.beginCommit()
        boundaryAnswered.complete(committing)
        if (!committing) return EmbeddedLyricsWriteResult.NotWritten(EmbeddedLyricsWriteProblem.CANCELLED)
        afterBoundary?.await()
        commitFailure?.let { throw it }
        outcome?.let { return it }
        val replaced = embeddedText != null
        embeddedText = text
        writtenText = text
        revision = revision.copy(modifiedMillis = revision.modifiedMillis + 1)
        writes.incrementAndGet()
        onWritten(text)
        return EmbeddedLyricsWriteResult.Written(changed = true, replacedExisting = replaced)
    }

    override suspend fun publish(song: Song) {
        published.incrementAndGet()
    }
}
