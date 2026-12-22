package io.github.rsgarrido.sazanami.online.albumartworkembedding

import io.github.rsgarrido.sazanami.BuildConfig
import io.github.rsgarrido.sazanami.data.AlbumArtworkCompatibility
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkTracks
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteGuard
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult
import io.github.rsgarrido.sazanami.data.FrontArtworkFiles
import io.github.rsgarrido.sazanami.data.FrontArtworkImageData
import io.github.rsgarrido.sazanami.data.FrontArtworkInspection
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.data.sortSongsInAlbumOrder
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperation
import io.github.rsgarrido.sazanami.online.OnlineOperationManager
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineTemporaryDataHolder
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFeatureAvailability
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkOrigin
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkPreview
import io.github.rsgarrido.sazanami.online.albumartwork.origin
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSearchController
import io.github.rsgarrido.sazanami.online.images.OnlineImageFormat
import io.github.rsgarrido.sazanami.online.images.OnlineImageInspection
import io.github.rsgarrido.sazanami.online.images.OnlineImageInspector
import java.io.IOException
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
 * Embeds the verified preview an online album artwork session holds as the front or back cover of
 * the music files of the session's album. It is separate from saving artwork in the app: no saved
 * artwork, and nothing recorded about it, is read or changed here. Nothing starts on its own, and
 * nothing is ever requested or downloaded.
 *
 * 1. [review] lists the album's current tracks, with each file's state, whether it can be changed
 *    and what would be replaced. Nothing is claimed or changed.
 * 2. [confirm] takes that review, once, with the tracks the user chose and everything accepted.
 * 3. Inside an album artwork operation the preview is claimed from the session. Its bytes are read
 *    once and checked against what was verified; exactly those bytes are embedded, never a
 *    converted, resized or stored copy. The staged file is released before any music file is touched.
 * 4. The files are written one after another through [FrontArtworkFiles], the metadata editors'
 *    journaled commit. Before each one, and again at its commit boundary, the authorization,
 *    cancellation and the track's place in the album are checked; the file must be as reviewed.
 *
 * Cancellation and revocation stop at the next file. One already past its commit boundary is
 * settled first (written, or restored, or kept for recovery), and files already written stay so:
 * this is not one transaction. No file is tried twice. An outcome is reported only after the last
 * write has settled and the library was asked to read the changed files again.
 */
internal class OnlineAlbumArtworkEmbedder(
    private val manager: OnlineOperationManager,
    private val session: OnlineAlbumArtworkSearchController,
    availability: OnlineAlbumArtworkFeatureAvailability,
    private val files: FrontArtworkFiles,
    /** The current library album with an owner key; called off the main thread, quick while unchanged. */
    private val tracks: (String) -> AlbumArtworkTracks?,
    /** Brings the library in line with changed files. True once it has; must not depend on the interface. */
    private val afterWrites: suspend (OnlineAlbumArtworkFileChanges) -> Boolean,
    private val scope: CoroutineScope,
    /** Made-up artwork may become part of music files in debug builds only. */
    allowsSynthetic: Boolean = BuildConfig.DEBUG,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    /** The only source whose images may be embedded in this build; null when there is none. */
    private val origin: OnlineAlbumArtworkOrigin? =
        availability.sourceOrNull?.origin?.takeIf { allowsSynthetic || !it.isSynthetic }
    private val lock = Any()
    private val owner: Job? = scope.coroutineContext[Job]

    // Guarded by [lock].
    private var reviewRequests = 0L
    private var pending: OnlineAlbumArtworkEmbeddingReview? = null
    private var active: Attempt? = null

    private class Attempt(
        val review: OnlineAlbumArtworkEmbeddingReview,
        val targets: List<OnlineAlbumArtworkEmbeddingTrack>,
        val onProgress: (Int) -> Unit
    ) {
        val outcome = CompletableDeferred<OnlineAlbumArtworkEmbeddingOutcome>()
        var operation: OnlineOperation<Unit>? = null
        @Volatile var cancelled = false

        /** Why it ended early. */
        @Volatile var problem: OnlineAlbumArtworkEmbeddingProblem? = null

        /** What became of the first targets, in order; the rest were not started. */
        @Volatile var results: List<FrontArtworkEmbedResult> = emptyList()
        @Volatile var libraryRefreshed = false
    }

    private val holder = object : OnlineTemporaryDataHolder {
        override fun hasTemporaryData(): Boolean =
            synchronized(lock) { active != null || pending?.preview?.isAvailable == true }

        override fun clearTemporaryData(): Unit = cancel()

        override fun pruneTemporaryData(): Unit = synchronized(lock) {
            // The manager itself cancels a running operation whose authorization ended.
            if (pending?.let { manager.ticketIsValid(it.ticket) } == false) pending = null
        }
    }

    private val registration = manager.registerTemporaryDataHolder(holder)

    init {
        owner?.invokeOnCompletion {
            registration.dispose()
            synchronized(lock) { pending = null }
        }
    }

    /**
     * Prepares embedding [preview], which the session must be holding, as the cover for [side] in
     * the files of the album the session is for. Supersedes any earlier review. Reads local files only.
     */
    suspend fun review(
        preview: OnlineAlbumArtworkPreview,
        side: AlbumArtworkSide
    ): OnlineAlbumArtworkEmbeddingReviewOutcome {
        val request = synchronized(lock) {
            if (active != null) return notReviewed(OnlineAlbumArtworkEmbeddingProblem.IN_PROGRESS)
            pending = null
            ++reviewRequests
        }
        if (origin == null || preview.origin != origin) {
            return notReviewed(OnlineAlbumArtworkEmbeddingProblem.SOURCE_NOT_AVAILABLE)
        }
        val chosenFor = session.albumOf(preview) ?: return notReviewed(
            if (manager.ticketIsValid(preview.ticket)) OnlineAlbumArtworkEmbeddingProblem.PREVIEW_UNAVAILABLE
            else OnlineAlbumArtworkEmbeddingProblem.NOT_AUTHORIZED
        )
        if (preview.image.format !in EMBEDDABLE) return notReviewed(OnlineAlbumArtworkEmbeddingProblem.IMAGE_FORMAT_UNSUPPORTED)
        val prepared = try {
            withContext(ioDispatcher) { prepare(chosenFor, side, preview) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return notReviewed(OnlineAlbumArtworkEmbeddingProblem.FAILED)
        }
        if (prepared == null) return notReviewed(OnlineAlbumArtworkEmbeddingProblem.ALBUM_CHANGED)
        return synchronized(lock) {
            when {
                !manager.ticketIsValid(prepared.ticket) -> notReviewed(OnlineAlbumArtworkEmbeddingProblem.NOT_AUTHORIZED)
                // A later review, or a cancellation, came first.
                request != reviewRequests || owner?.isActive == false ->
                    notReviewed(OnlineAlbumArtworkEmbeddingProblem.STALE_REVIEW)
                else -> {
                    pending = prepared
                    OnlineAlbumArtworkEmbeddingReviewOutcome.Ready(prepared)
                }
            }
        }
    }

    /** Null when the library no longer has the album, or has another one in its place. */
    private suspend fun prepare(
        chosenFor: AlbumArtworkIdentity,
        side: AlbumArtworkSide,
        preview: OnlineAlbumArtworkPreview
    ): OnlineAlbumArtworkEmbeddingReview? {
        val current = currentAlbum(chosenFor) ?: return null
        val reviewed = sortSongsInAlbumOrder(current.songs.distinctBy(Song::membershipKey)).map { song ->
            currentCoroutineContext().ensureActive()
            when (val found = files.inspect(song, side)) {
                is FrontArtworkInspection.Writable ->
                    OnlineAlbumArtworkEmbeddingTrack(song, found.revision, found.hasFrontCover, obstacle = null, hasBackCover = found.hasBackCover)
                FrontArtworkInspection.UnsupportedFormat -> unavailable(song, OnlineAlbumArtworkTrackObstacle.UNSUPPORTED_FORMAT)
                FrontArtworkInspection.Missing -> unavailable(song, OnlineAlbumArtworkTrackObstacle.MISSING)
                FrontArtworkInspection.Unreadable -> unavailable(song, OnlineAlbumArtworkTrackObstacle.UNREADABLE)
                FrontArtworkInspection.RecoveryPending -> unavailable(song, OnlineAlbumArtworkTrackObstacle.RECOVERY_PENDING)
                FrontArtworkInspection.NoFrontCover -> unavailable(song, OnlineAlbumArtworkTrackObstacle.NO_FRONT_COVER)
                FrontArtworkInspection.AmbiguousFrontCover ->
                    unavailable(song, OnlineAlbumArtworkTrackObstacle.AMBIGUOUS_FRONT_COVER)
            }
        }
        return OnlineAlbumArtworkEmbeddingReview(current.album, side, preview, reviewed)
    }

    private fun unavailable(song: Song, obstacle: OnlineAlbumArtworkTrackObstacle) =
        OnlineAlbumArtworkEmbeddingTrack(song, revision = null, hasFrontCover = false, obstacle = obstacle)

    /**
     * Embeds the reviewed image in the files of the [chosen] tracks, as the user explicitly
     * decided, having accepted [acknowledged]. If that lacks anything required, or nothing that
     * can be changed is chosen, nothing starts and the review remains open. Otherwise the review
     * is used up, whatever the outcome. [onProgress] receives how many tracks are done.
     */
    fun confirm(
        review: OnlineAlbumArtworkEmbeddingReview,
        chosen: Set<String>,
        acknowledged: Set<OnlineAlbumArtworkEmbeddingAcknowledgement> = emptySet(),
        onProgress: (Int) -> Unit = {}
    ): Deferred<OnlineAlbumArtworkEmbeddingOutcome> = synchronized(lock) {
        // A second tap on the same decision ends here: the first one goes on undisturbed.
        if (active != null) return@synchronized finished(OnlineAlbumArtworkEmbeddingProblem.IN_PROGRESS)
        if (!manager.ticketIsValid(review.ticket)) {
            if (pending === review) pending = null
            return@synchronized finished(OnlineAlbumArtworkEmbeddingProblem.NOT_AUTHORIZED)
        }
        if (pending !== review) return@synchronized finished(OnlineAlbumArtworkEmbeddingProblem.STALE_REVIEW)
        if (chosen.isEmpty() || !review.choosable.containsAll(chosen)) {
            return@synchronized finished(OnlineAlbumArtworkEmbeddingProblem.NO_TRACKS_CHOSEN)
        }
        val missing = review.required(chosen) - acknowledged
        if (missing.isNotEmpty()) {
            return@synchronized CompletableDeferred(OnlineAlbumArtworkEmbeddingOutcome.AcknowledgementRequired(missing))
        }
        pending = null
        val attempt = Attempt(review, review.tracks.filter { it.key in chosen }, onProgress)
        active = attempt
        scope.launch { complete(attempt, runEmbedding(attempt)) }
            // Also covers an attempt whose owner ended: what became of its files is known by then.
            .invokeOnCompletion { complete(attempt, outcomeOf(attempt, OnlineAlbumArtworkEmbeddingProblem.CANCELLED)) }
        attempt.outcome
    }

    /** Declines [review]. The session keeps its preview. */
    fun dismiss(review: OnlineAlbumArtworkEmbeddingReview): Unit = synchronized(lock) {
        if (pending === review) pending = null
    }

    /** Drops any review and stops before the next file. The outcome is reported once the current one has settled. */
    fun cancel(): Unit = synchronized(lock) {
        reviewRequests++
        pending = null
        active?.let { attempt ->
            attempt.cancelled = true
            attempt.operation?.cancel()
        }
    }

    private suspend fun runEmbedding(attempt: Attempt): OnlineAlbumArtworkEmbeddingOutcome {
        val operation = manager.start(OnlineFeature.ALBUM_ARTWORK, owner = owner) { embed(this, attempt) }
        synchronized(lock) {
            attempt.operation = operation
            if (attempt.cancelled) operation.cancel()
        }
        val result = try {
            operation.await()
        } catch (_: CancellationException) {
            // The owner is ending. A write in progress is settled before anything is reported.
            operation.cancel()
            withContext(NonCancellable) { operation.await() }
        }
        if (attempt.problem == null) {
            attempt.problem = when (result) {
                is OnlineOperationResult.Completed -> null
                OnlineOperationResult.NotAuthorized -> OnlineAlbumArtworkEmbeddingProblem.NOT_AUTHORIZED
                OnlineOperationResult.Cancelled -> endedBy(attempt) ?: OnlineAlbumArtworkEmbeddingProblem.CANCELLED
                is OnlineOperationResult.Failed -> endedBy(attempt) ?: OnlineAlbumArtworkEmbeddingProblem.FAILED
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
        return outcomeOf(attempt, OnlineAlbumArtworkEmbeddingProblem.FAILED)
    }

    /** Blocking work in one step, so that whatever was done is recorded even when it is cancelled meanwhile. */
    private suspend fun embed(operation: OnlineOperationScope, attempt: Attempt): Unit = withContext(ioDispatcher) {
        val artwork = claimArtwork(operation, attempt) ?: return@withContext
        for (target in attempt.targets) {
            endedBy(operation, attempt)?.let { problem ->
                attempt.problem = problem
                return@withContext
            }
            attempt.results += embedIn(target, artwork, operation, attempt)
            attempt.onProgress(attempt.results.size)
        }
        // The last file's write was ended before it began.
        if (attempt.results.lastOrNull() == FrontArtworkEmbedResult.CANCELLED) attempt.problem = endedBy(operation, attempt)
    }

    /**
     * Takes the preview from the session and returns its verified bytes, or null having recorded
     * why not. Until the album was found unchanged the preview stays with the session, so that the
     * user can review it again; once claimed it is used up, and its file released at once.
     */
    private fun claimArtwork(operation: OnlineOperationScope, attempt: Attempt): FrontArtworkImageData? {
        fun refuse(problem: OnlineAlbumArtworkEmbeddingProblem): FrontArtworkImageData? {
            attempt.problem = problem
            return null
        }
        val review = attempt.review
        val preview = review.preview
        val album = currentAlbum(review.album)
        if (album == null || album.songs.mapTo(HashSet(), Song::membershipKey) != review.tracks.mapTo(HashSet()) { it.key }) {
            return refuse(OnlineAlbumArtworkEmbeddingProblem.ALBUM_CHANGED)
        }
        endedBy(operation, attempt)?.let { return refuse(it) }
        if (!session.claimPreview(preview)) return refuse(OnlineAlbumArtworkEmbeddingProblem.PREVIEW_UNAVAILABLE)
        try {
            val bytes = try {
                if (preview.file.length() != preview.image.sizeBytes) {
                    return refuse(
                        if (preview.file.isFile) OnlineAlbumArtworkEmbeddingProblem.PREVIEW_ALTERED
                        else OnlineAlbumArtworkEmbeddingProblem.PREVIEW_UNAVAILABLE
                    )
                }
                preview.file.readBytes()
            } catch (_: IOException) {
                return refuse(OnlineAlbumArtworkEmbeddingProblem.PREVIEW_UNAVAILABLE)
            }
            // Asked of the very bytes that are embedded, not of the file they came from.
            val found = OnlineImageInspector.inspect(bytes, preview.image.format.mediaType, preview.image.sizeBytes)
            val facts = (found as? OnlineImageInspection.Valid)?.facts
            if (facts == null || facts.sha256 != preview.image.sha256) return refuse(OnlineAlbumArtworkEmbeddingProblem.PREVIEW_ALTERED)
            if (facts.format !in EMBEDDABLE) return refuse(OnlineAlbumArtworkEmbeddingProblem.IMAGE_FORMAT_UNSUPPORTED)
            return FrontArtworkImageData(bytes, facts.format.mediaType, facts.width, facts.height)
        } finally {
            preview.release()
        }
    }

    private fun embedIn(
        target: OnlineAlbumArtworkEmbeddingTrack,
        artwork: FrontArtworkImageData,
        operation: OnlineOperationScope,
        attempt: Attempt
    ): FrontArtworkEmbedResult {
        fun current(): Song? = currentAlbum(attempt.review.album)?.songs?.firstOrNull(target::isStill)
        val revision = target.revision ?: return FrontArtworkEmbedResult.FILE_CHANGED
        val song = current() ?: return FrontArtworkEmbedResult.FILE_CHANGED
        var moved = false
        val guard = object : EmbeddedLyricsWriteGuard {
            override fun isCurrent(): Boolean = endedBy(operation, attempt) == null

            override fun beginCommit(): Boolean {
                if (current() == null) moved = true
                return !moved && isCurrent()
            }
        }
        val result = files.embed(song, attempt.review.side, artwork, revision, guard)
        // Not cancelled by anyone: the track left the album while its write was prepared.
        return if (result == FrontArtworkEmbedResult.CANCELLED && moved) FrontArtworkEmbedResult.FILE_CHANGED else result
    }

    /** The library's current album that [album] was, or null. */
    private fun currentAlbum(album: AlbumArtworkIdentity): AlbumArtworkTracks? =
        tracks(album.ownerKey)?.takeIf { AlbumArtworkCompatibility.isCompatible(album.descriptor, it.album) }

    private fun endedBy(operation: OnlineOperationScope, attempt: Attempt): OnlineAlbumArtworkEmbeddingProblem? =
        if (operation.isAuthorized) endedBy(attempt) else OnlineAlbumArtworkEmbeddingProblem.NOT_AUTHORIZED

    /** Whether, and how, [attempt] was ended from outside. */
    private fun endedBy(attempt: Attempt): OnlineAlbumArtworkEmbeddingProblem? = when {
        !manager.ticketIsValid(attempt.review.ticket) -> OnlineAlbumArtworkEmbeddingProblem.NOT_AUTHORIZED
        // The owner's end counts at once, not only when its operation has been told.
        attempt.cancelled || owner?.isActive == false -> OnlineAlbumArtworkEmbeddingProblem.CANCELLED
        else -> null
    }

    private fun changesOf(attempt: Attempt): OnlineAlbumArtworkFileChanges {
        val results = attempt.results
        return OnlineAlbumArtworkFileChanges(
            settled = attempt.targets.zip(results)
                .filter { (_, result) -> result == FrontArtworkEmbedResult.WRITTEN || result == FrontArtworkEmbedResult.RESTORED }
                .map { (target, _) -> target.song },
            needsRecovery = FrontArtworkEmbedResult.RECOVERY_REQUIRED in results || FrontArtworkEmbedResult.RECOVERY_PENDING in results
        )
    }

    /** What became of [attempt]'s files, however it ended; [unknown] when nothing else explains it. */
    private fun outcomeOf(attempt: Attempt, unknown: OnlineAlbumArtworkEmbeddingProblem): OnlineAlbumArtworkEmbeddingOutcome {
        val results = attempt.results
        if (results.all { it == FrontArtworkEmbedResult.CANCELLED }) {
            return OnlineAlbumArtworkEmbeddingOutcome.NotEmbedded(attempt.problem ?: unknown)
        }
        val all = attempt.targets.mapIndexed { index, target ->
            OnlineAlbumArtworkTrackResult(target, results.getOrElse(index) { FrontArtworkEmbedResult.CANCELLED })
        }
        val stopped = all.any { it.result == FrontArtworkEmbedResult.CANCELLED }
        return OnlineAlbumArtworkEmbeddingOutcome.Finished(
            all, if (stopped) attempt.problem ?: unknown else null, attempt.libraryRefreshed
        )
    }

    /** Reports [attempt]'s outcome once; later reports are ignored. */
    private fun complete(attempt: Attempt, outcome: OnlineAlbumArtworkEmbeddingOutcome): Unit = synchronized(lock) {
        if (active === attempt) active = null
        attempt.outcome.complete(outcome)
    }

    private fun notReviewed(problem: OnlineAlbumArtworkEmbeddingProblem) =
        OnlineAlbumArtworkEmbeddingReviewOutcome.NotReviewed(problem)

    private fun finished(problem: OnlineAlbumArtworkEmbeddingProblem): Deferred<OnlineAlbumArtworkEmbeddingOutcome> =
        CompletableDeferred(OnlineAlbumArtworkEmbeddingOutcome.NotEmbedded(problem))

    private companion object {
        /** What every supported container holds as is. Never extended by converting an image. */
        val EMBEDDABLE = setOf(OnlineImageFormat.JPEG, OnlineImageFormat.PNG)
    }
}
