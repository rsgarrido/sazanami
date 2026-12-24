package io.github.rsgarrido.sazanami.artworkembedding

import io.github.rsgarrido.sazanami.data.AlbumArtworkCompatibility
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkTracks
import io.github.rsgarrido.sazanami.data.AudioFileBaseline
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteGuard
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult
import io.github.rsgarrido.sazanami.data.FrontArtworkFiles
import io.github.rsgarrido.sazanami.data.FrontArtworkImageData
import io.github.rsgarrido.sazanami.data.FrontArtworkInspection
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.data.sortSongsInAlbumOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Embeds an image as the front or back cover of an album's music files, for every source of images
 * ([AlbumArtworkEmbeddingSource]). It is separate from saving artwork in the app: no saved artwork,
 * and nothing recorded about it, is read or changed here. Nothing starts on its own.
 *
 * 1. [review] lists the album's current tracks, with each file's state, whether it can be changed
 *    and what would be replaced. Nothing is claimed or changed.
 * 2. [confirm] takes that review, once, with the tracks the user chose and everything accepted.
 * 3. The image is claimed from its source, which hands over exactly the bytes it verified; those are
 *    embedded, never a converted, resized or stored copy.
 * 4. The files are written one after another through [FrontArtworkFiles], the metadata editors'
 *    journaled commit. Before each one, and again at its commit boundary, the authorization,
 *    cancellation and the track's place in the album are checked; the file must be as reviewed.
 *
 * Cancellation and revocation stop at the next file. One already past its commit boundary is
 * settled first (written, or restored, or kept for recovery), and files already written stay so:
 * this is not one transaction. No file is tried twice. An outcome is reported only after the last
 * write has settled and the library was asked to read the changed files again.
 */
internal class AlbumArtworkEmbedder(
    private val files: FrontArtworkFiles,
    /** The current library album with an owner key; called off the main thread, quick while unchanged. */
    private val tracks: (String) -> AlbumArtworkTracks?,
    /** Brings the library in line with changed files. True once it has; must not depend on the interface. */
    private val afterWrites: suspend (AlbumArtworkFileChanges) -> Boolean,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val lock = Any()
    private val owner: Job? = scope.coroutineContext[Job]

    // Guarded by [lock].
    private var reviewRequests = 0L
    private var pending: AlbumArtworkEmbeddingReview? = null
    private var active: Attempt? = null

    private class Attempt(
        val review: AlbumArtworkEmbeddingReview,
        val targets: List<AlbumArtworkEmbeddingTrack>,
        val onProgress: (Int) -> Unit
    ) {
        val outcome = CompletableDeferred<AlbumArtworkEmbeddingOutcome>()
        var run: AlbumArtworkEmbeddingRun? = null
        @Volatile var cancelled = false

        /** Why it ended early. */
        @Volatile var problem: AlbumArtworkEmbeddingProblem? = null

        /** What became of the first targets, in order; the rest were not started. */
        @Volatile var results: List<AlbumArtworkTrackResult> = emptyList()
        @Volatile var libraryRefreshed = false
    }

    init {
        owner?.invokeOnCompletion { synchronized(lock) { pending = null } }
    }

    /** Whether an image is still held for a review, or being embedded. */
    fun holdsImage(): Boolean = synchronized(lock) { active != null || pending?.source?.isAvailable == true }

    /** Drops a review whose image may no longer be used. Work in progress ends by itself. */
    fun prune(): Unit = synchronized(lock) {
        if (pending?.source?.isAuthorized == false) pending = null
    }

    /** Supersedes any earlier review and returns the request for a new one; null while files are being changed. */
    fun beginReview(): Long? = synchronized(lock) {
        if (active != null) return@synchronized null
        pending = null
        ++reviewRequests
    }

    /**
     * Prepares embedding the image of [source] as the cover for [side] in the files of the album
     * that was [chosenFor] it, for the [request] of [beginReview]. Reads local files only.
     */
    suspend fun review(
        request: Long,
        source: AlbumArtworkEmbeddingSource,
        chosenFor: AlbumArtworkIdentity,
        side: AlbumArtworkSide
    ): AlbumArtworkEmbeddingReviewOutcome {
        val prepared = try {
            withContext(ioDispatcher) { prepare(chosenFor, side, source) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return notReviewed(AlbumArtworkEmbeddingProblem.FAILED)
        }
        if (prepared == null) return notReviewed(AlbumArtworkEmbeddingProblem.ALBUM_CHANGED)
        return synchronized(lock) {
            when {
                !source.isAuthorized -> notReviewed(AlbumArtworkEmbeddingProblem.NOT_AUTHORIZED)
                // A later review, or a cancellation, came first.
                request != reviewRequests || owner?.isActive == false ->
                    notReviewed(AlbumArtworkEmbeddingProblem.STALE_REVIEW)
                else -> {
                    pending = prepared
                    AlbumArtworkEmbeddingReviewOutcome.Ready(prepared)
                }
            }
        }
    }

    /** Null when the library no longer has the album, or has another one in its place. */
    private suspend fun prepare(
        chosenFor: AlbumArtworkIdentity,
        side: AlbumArtworkSide,
        source: AlbumArtworkEmbeddingSource
    ): AlbumArtworkEmbeddingReview? {
        val current = currentAlbum(chosenFor) ?: return null
        val reviewed = sortSongsInAlbumOrder(current.songs.distinctBy(Song::membershipKey)).map { song ->
            currentCoroutineContext().ensureActive()
            when (val found = files.inspect(song, side)) {
                is FrontArtworkInspection.Writable ->
                    AlbumArtworkEmbeddingTrack(song, found.baseline, found.hasFrontCover, obstacle = null, hasBackCover = found.hasBackCover)
                FrontArtworkInspection.UnsupportedFormat -> unavailable(song, AlbumArtworkTrackObstacle.UNSUPPORTED_FORMAT)
                FrontArtworkInspection.Missing -> unavailable(song, AlbumArtworkTrackObstacle.MISSING)
                FrontArtworkInspection.Unreadable -> unavailable(song, AlbumArtworkTrackObstacle.UNREADABLE)
                FrontArtworkInspection.RecoveryPending -> unavailable(song, AlbumArtworkTrackObstacle.RECOVERY_PENDING)
                FrontArtworkInspection.NoFrontCover -> unavailable(song, AlbumArtworkTrackObstacle.NO_FRONT_COVER)
                FrontArtworkInspection.AmbiguousFrontCover ->
                    unavailable(song, AlbumArtworkTrackObstacle.AMBIGUOUS_FRONT_COVER)
            }
        }
        return AlbumArtworkEmbeddingReview(current.album, side, source, reviewed)
    }

    private fun unavailable(song: Song, obstacle: AlbumArtworkTrackObstacle) =
        AlbumArtworkEmbeddingTrack(song, baseline = null, hasFrontCover = false, obstacle = obstacle)

    /**
     * Embeds the reviewed image in the files of the [chosen] tracks, as the user explicitly
     * decided, having accepted [acknowledged]. If that lacks anything required, or nothing that
     * can be changed is chosen, nothing starts and the review remains open. Otherwise the review
     * is used up, whatever the outcome. [onProgress] receives how many tracks are done.
     */
    fun confirm(
        review: AlbumArtworkEmbeddingReview,
        chosen: Set<String>,
        acknowledged: Set<AlbumArtworkEmbeddingAcknowledgement> = emptySet(),
        onProgress: (Int) -> Unit = {}
    ): Deferred<AlbumArtworkEmbeddingOutcome> = synchronized(lock) {
        // A second tap on the same decision ends here: the first one goes on undisturbed.
        if (active != null) return@synchronized finished(AlbumArtworkEmbeddingProblem.IN_PROGRESS)
        if (!review.source.isAuthorized) {
            if (pending === review) pending = null
            return@synchronized finished(AlbumArtworkEmbeddingProblem.NOT_AUTHORIZED)
        }
        if (pending !== review) return@synchronized finished(AlbumArtworkEmbeddingProblem.STALE_REVIEW)
        if (chosen.isEmpty() || !review.choosable.containsAll(chosen)) {
            return@synchronized finished(AlbumArtworkEmbeddingProblem.NO_TRACKS_CHOSEN)
        }
        val missing = review.required(chosen) - acknowledged
        if (missing.isNotEmpty()) {
            return@synchronized CompletableDeferred(AlbumArtworkEmbeddingOutcome.AcknowledgementRequired(missing))
        }
        pending = null
        val attempt = Attempt(review, review.tracks.filter { it.key in chosen }, onProgress)
        active = attempt
        scope.launch { complete(attempt, runEmbedding(attempt)) }
            // Also covers an attempt whose owner ended: what became of its files is known by then.
            .invokeOnCompletion { complete(attempt, outcomeOf(attempt, AlbumArtworkEmbeddingProblem.CANCELLED)) }
        attempt.outcome
    }

    /** Declines [review]. Its source keeps the image. */
    fun dismiss(review: AlbumArtworkEmbeddingReview): Unit = synchronized(lock) {
        if (pending === review) pending = null
    }

    /** Drops any review and stops before the next file. The outcome is reported once the current one has settled. */
    fun cancel(): Unit = synchronized(lock) {
        reviewRequests++
        pending = null
        active?.let { attempt ->
            attempt.cancelled = true
            attempt.run?.cancel()
        }
    }

    private suspend fun runEmbedding(attempt: Attempt): AlbumArtworkEmbeddingOutcome {
        val run = attempt.review.source.start(owner) { isAuthorized -> embed(isAuthorized, attempt) }
        synchronized(lock) {
            attempt.run = run
            if (attempt.cancelled) run.cancel()
        }
        val ended = try {
            run.await()
        } catch (_: CancellationException) {
            // The owner is ending. A write in progress is settled before anything is reported.
            run.cancel()
            withContext(NonCancellable) { run.await() }
        }
        if (attempt.problem == null) {
            attempt.problem = when (ended) {
                null, AlbumArtworkEmbeddingProblem.NOT_AUTHORIZED -> ended
                else -> endedBy(attempt) ?: ended
            }
        }
        val changes = changesOf(attempt)
        attempt.libraryRefreshed = if (changes.settled.isEmpty() && !changes.needsRecovery) true else try {
            afterWrites(changes)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        return outcomeOf(attempt, AlbumArtworkEmbeddingProblem.FAILED)
    }

    /** Blocking work in one step, so that whatever was done is recorded even when it is cancelled meanwhile. */
    private suspend fun embed(isAuthorized: () -> Boolean, attempt: Attempt): Unit = withContext(ioDispatcher) {
        val artwork = claimArtwork(isAuthorized, attempt) ?: return@withContext
        for (target in attempt.targets) {
            endedBy(isAuthorized, attempt)?.let { problem ->
                attempt.problem = problem
                return@withContext
            }
            attempt.results += embedIn(target, artwork, isAuthorized, attempt)
            attempt.onProgress(attempt.results.size)
        }
        // The last file's write was ended before it began.
        if (attempt.results.lastOrNull()?.result == FrontArtworkEmbedResult.CANCELLED) attempt.problem = endedBy(isAuthorized, attempt)
    }

    /**
     * Takes the image from its source, or returns null having recorded why not. Until the album was
     * found unchanged the image stays with its source, so that the user can review it again.
     */
    private fun claimArtwork(isAuthorized: () -> Boolean, attempt: Attempt): FrontArtworkImageData? {
        fun refuse(problem: AlbumArtworkEmbeddingProblem): FrontArtworkImageData? {
            attempt.problem = problem
            return null
        }
        val review = attempt.review
        val album = currentAlbum(review.album)
        if (album == null || album.songs.mapTo(HashSet(), Song::membershipKey) != review.tracks.mapTo(HashSet()) { it.key }) {
            return refuse(AlbumArtworkEmbeddingProblem.ALBUM_CHANGED)
        }
        endedBy(isAuthorized, attempt)?.let { return refuse(it) }
        return when (val claim = review.source.claim()) {
            is AlbumArtworkEmbeddingClaim.Claimed -> claim.artwork
            is AlbumArtworkEmbeddingClaim.Refused -> refuse(claim.problem)
        }
    }

    private fun embedIn(
        target: AlbumArtworkEmbeddingTrack,
        artwork: FrontArtworkImageData,
        isAuthorized: () -> Boolean,
        attempt: Attempt
    ): AlbumArtworkTrackResult {
        fun current(): Song? = currentAlbum(attempt.review.album)?.songs?.firstOrNull(target::isStill)
        val changedMeanwhile = AlbumArtworkTrackResult(target, FrontArtworkEmbedResult.FILE_CHANGED)
        val reviewed = target.baseline ?: return changedMeanwhile
        val song = current() ?: return changedMeanwhile
        var moved = false
        val guard = object : EmbeddedLyricsWriteGuard {
            override fun isCurrent(): Boolean = endedBy(isAuthorized, attempt) == null

            override fun beginCommit(): Boolean {
                if (current() == null) moved = true
                return !moved && isCurrent()
            }
        }
        var settled: AudioFileBaseline? = null
        val result = files.embed(song, attempt.review.side, artwork, reviewed, guard) { settled = it }
        // Not cancelled by anyone: the track left the album while its write was prepared.
        if (result == FrontArtworkEmbedResult.CANCELLED && moved) return changedMeanwhile
        // A restored file is the reviewed one again, but nothing was embedded in it: it is not vouched for.
        return AlbumArtworkTrackResult(target, result, leftAs = settled.takeIf { result == FrontArtworkEmbedResult.WRITTEN })
    }

    /** The library's current album that [album] was, or null. */
    private fun currentAlbum(album: AlbumArtworkIdentity): AlbumArtworkTracks? =
        tracks(album.ownerKey)?.takeIf { AlbumArtworkCompatibility.isCompatible(album.descriptor, it.album) }

    private fun endedBy(isAuthorized: () -> Boolean, attempt: Attempt): AlbumArtworkEmbeddingProblem? =
        if (isAuthorized()) endedBy(attempt) else AlbumArtworkEmbeddingProblem.NOT_AUTHORIZED

    /** Whether, and how, [attempt] was ended from outside. */
    private fun endedBy(attempt: Attempt): AlbumArtworkEmbeddingProblem? = when {
        !attempt.review.source.isAuthorized -> AlbumArtworkEmbeddingProblem.NOT_AUTHORIZED
        // The owner's end counts at once, not only when its work has been told.
        attempt.cancelled || owner?.isActive == false -> AlbumArtworkEmbeddingProblem.CANCELLED
        else -> null
    }

    private val FrontArtworkEmbedResult.isSettledWrite: Boolean
        get() = this == FrontArtworkEmbedResult.WRITTEN || this == FrontArtworkEmbedResult.RESTORED

    private fun changesOf(attempt: Attempt): AlbumArtworkFileChanges {
        val results = attempt.results
        return AlbumArtworkFileChanges(
            settled = results.filter { it.result.isSettledWrite }.map { it.track.song },
            needsRecovery = results.any {
                it.result == FrontArtworkEmbedResult.RECOVERY_REQUIRED || it.result == FrontArtworkEmbedResult.RECOVERY_PENDING
            },
            ownWrites = results.ownWrites()
        )
    }

    /** What became of [attempt]'s files, however it ended; [unknown] when nothing else explains it. */
    private fun outcomeOf(attempt: Attempt, unknown: AlbumArtworkEmbeddingProblem): AlbumArtworkEmbeddingOutcome {
        val results = attempt.results
        if (results.all { it.result == FrontArtworkEmbedResult.CANCELLED }) {
            return AlbumArtworkEmbeddingOutcome.NotEmbedded(attempt.problem ?: unknown)
        }
        val all = attempt.targets.mapIndexed { index, target ->
            results.getOrNull(index) ?: AlbumArtworkTrackResult(target, FrontArtworkEmbedResult.CANCELLED)
        }
        val stopped = all.any { it.result == FrontArtworkEmbedResult.CANCELLED }
        return AlbumArtworkEmbeddingOutcome.Finished(
            all, if (stopped) attempt.problem ?: unknown else null, attempt.libraryRefreshed
        )
    }

    /** Reports [attempt]'s outcome once; later reports are ignored. */
    private fun complete(attempt: Attempt, outcome: AlbumArtworkEmbeddingOutcome): Unit = synchronized(lock) {
        if (active === attempt) active = null
        attempt.outcome.complete(outcome)
    }

    private fun notReviewed(problem: AlbumArtworkEmbeddingProblem) =
        AlbumArtworkEmbeddingReviewOutcome.NotReviewed(problem)

    private fun finished(problem: AlbumArtworkEmbeddingProblem): Deferred<AlbumArtworkEmbeddingOutcome> =
        CompletableDeferred(AlbumArtworkEmbeddingOutcome.NotEmbedded(problem))
}
