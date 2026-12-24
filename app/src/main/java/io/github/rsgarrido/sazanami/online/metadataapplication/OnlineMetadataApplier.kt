package io.github.rsgarrido.sazanami.online.metadataapplication

import android.os.Build
import io.github.rsgarrido.sazanami.BuildConfig
import io.github.rsgarrido.sazanami.controller.MetadataEdits
import io.github.rsgarrido.sazanami.data.BatchTargetResolution
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteGuard
import io.github.rsgarrido.sazanami.data.LibraryBatchTargetResolver
import io.github.rsgarrido.sazanami.data.ReviewedTextFiles
import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperation
import io.github.rsgarrido.sazanami.online.OnlineOperationManager
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineTemporaryDataHolder
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFeatureAvailability
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataOrigin
import io.github.rsgarrido.sazanami.online.metadata.origin
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataSearchController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Writes the changes a user selected in an online metadata comparison into the one music file it was
 * made of. It finds and compares nothing itself, and no request is made. Nothing starts on its own.
 *
 * 1. [review] fixes what is selected in the shown comparison, for the user to read and confirm.
 * 2. [confirm] takes that review, once, with everything it requires accepted. Where the system has to
 *    be asked for access to the file, the change waits for the answer to its own request; an answer
 *    on its own starts nothing, and a review that is outdated by then is refused.
 * 3. The values are written through [ReviewedTextFiles], the metadata editors' journaled commit,
 *    inside a metadata operation, so that a revocation ends it.
 *
 * Before the write, while it is prepared and once more at its commit boundary, these must hold: this
 * build may write values of that source, the authorization the results came under, the comparison
 * being the shown one, and the library's track being the reviewed one; the file must hold what was
 * reviewed. From the commit boundary on the write is settled (written, or restored, or kept for
 * recovery), and that is what is reported, whatever was cancelled or revoked meanwhile.
 */
internal class OnlineMetadataApplier(
    private val manager: OnlineOperationManager,
    private val discovery: OnlineMetadataSearchController,
    availability: OnlineMetadataFeatureAvailability,
    private val files: ReviewedTextFiles,
    /** The current library; called off the main thread. */
    private val library: () -> List<Song>,
    /**
     * Brings the library in line with the file that was written or restored, if any, and offers one
     * that could not be settled for recovery. True once it has; must not depend on the interface.
     */
    private val afterWrite: suspend (settled: List<Song>, needsRecovery: Boolean) -> Boolean,
    private val scope: CoroutineScope,
    /** Whether the system has to be asked for access before each write. */
    private val asksForAccess: Boolean,
    /** Made-up values may become part of music files in debug builds only. */
    allowsSynthetic: Boolean = BuildConfig.DEBUG,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    /** The only source whose values may be written in this build; null when there is none. */
    private val origin: OnlineMetadataOrigin? =
        availability.sourceOrNull?.origin?.takeIf { allowsSynthetic || !it.isSynthetic }
    private val tracks = LibraryBatchTargetResolver()
    private val lock = Any()
    private val owner: Job? = scope.coroutineContext[Job]
    private val _state = MutableStateFlow<OnlineMetadataApplicationState>(OnlineMetadataApplicationState.Idle)

    val state: StateFlow<OnlineMetadataApplicationState> = _state.asStateFlow()

    // Guarded by [lock].
    private var requests = 0L
    private var pending: OnlineMetadataApplicationReview? = null
    private var active: Attempt? = null

    /** One confirmed review, until its outcome is known. */
    private class Attempt(val id: Long, val review: OnlineMetadataApplicationReview) {
        val outcome = CompletableDeferred<OnlineMetadataApplicationOutcome>()

        /** Guarded by [lock]: the request for access was handed out, and the write was started. */
        var wasRequested = false
        var isWriting = false
        var operation: OnlineOperation<Unit>? = null

        @Volatile var cancelled = false

        /** Why it ended before the file was written. */
        @Volatile var problem: OnlineMetadataApplicationProblem? = null
        @Volatile var song: Song? = null
        @Volatile var result: ReviewedTextWriteResult? = null
        @Volatile var libraryRefreshed = false
    }

    private val holder = object : OnlineTemporaryDataHolder {
        override fun hasTemporaryData(): Boolean = synchronized(lock) { pending != null || active != null }

        override fun clearTemporaryData(): Unit = cancel()

        // The manager itself ends a running operation whose authorization ended.
        override fun pruneTemporaryData(): Unit = synchronized(lock) {
            if (pending?.let { !manager.ticketIsValid(it.ticket) } == true) pending = null
            active?.let { attempt ->
                if (!attempt.isWriting && !manager.ticketIsValid(attempt.review.ticket)) {
                    endUnwritten(attempt, OnlineMetadataApplicationProblem.NOT_AUTHORIZED)
                }
            }
        }
    }

    private val registration = manager.registerTemporaryDataHolder(holder)

    init {
        owner?.invokeOnCompletion {
            registration.dispose()
            synchronized(lock) {
                pending = null
                active?.let { if (!it.isWriting) endUnwritten(it, OnlineMetadataApplicationProblem.CANCELLED) }
            }
        }
    }

    // --- Review -----------------------------------------------------------------------------------

    /**
     * Prepares applying what is selected in [comparison], which must be the one the discovery session
     * shows. Supersedes any earlier review, and a confirmed one that still waits for access. Writes nothing.
     */
    suspend fun review(comparison: OnlineMetadataComparison): OnlineMetadataReviewOutcome {
        val request = synchronized(lock) {
            active?.let { attempt ->
                if (attempt.isWriting) return notReviewed(OnlineMetadataApplicationProblem.IN_PROGRESS)
                endUnwritten(attempt, OnlineMetadataApplicationProblem.STALE_REVIEW)
            }
            pending = null
            ++requests
        }
        if (!isAllowed(comparison.origin)) return notReviewed(OnlineMetadataApplicationProblem.SOURCE_NOT_AVAILABLE)
        val ticket = discovery.authorizationOf(comparison) ?: return notReviewed(
            if (manager.authorize(OnlineFeature.METADATA) == null) OnlineMetadataApplicationProblem.NOT_AUTHORIZED
            else OnlineMetadataApplicationProblem.STALE_REVIEW
        )
        if (comparison.selected.isEmpty()) return notReviewed(OnlineMetadataApplicationProblem.NOTHING_SELECTED)
        val song = withContext(ioDispatcher) { currentTrack(comparison) }
            ?: return notReviewed(OnlineMetadataApplicationProblem.TRACK_CHANGED)
        val prepared = OnlineMetadataApplicationReview(comparison, song, ticket)
        return synchronized(lock) {
            // A later review, or a cancellation, came first.
            if (request != requests || owner?.isActive == false) {
                return@synchronized notReviewed(OnlineMetadataApplicationProblem.STALE_REVIEW)
            }
            problemOf(prepared)?.let { return@synchronized notReviewed(it) }
            pending = prepared
            OnlineMetadataReviewOutcome.Ready(prepared)
        }
    }

    /** Whether [review] could still be confirmed, as far as is known without looking at the file. */
    fun isCurrent(review: OnlineMetadataApplicationReview): Boolean =
        synchronized(lock) { pending === review && problemOf(review) == null }

    /** Declines [review]. What is selected in the comparison stays so. */
    fun dismiss(review: OnlineMetadataApplicationReview): Unit = synchronized(lock) {
        if (pending === review) pending = null
    }

    // --- Confirmation -------------------------------------------------------------------------------

    /**
     * Applies exactly the changes of [review], as the user explicitly decided, having accepted
     * [acknowledged]. If that lacks anything required, nothing starts and the review remains open.
     * Otherwise it is used up, whatever the outcome.
     */
    fun confirm(
        review: OnlineMetadataApplicationReview,
        acknowledged: Set<OnlineMetadataAcknowledgement> = emptySet()
    ): Deferred<OnlineMetadataApplicationOutcome> = synchronized(lock) {
        // A second tap on the same decision ends here: the first one goes on undisturbed.
        if (active != null) return@synchronized notApplied(OnlineMetadataApplicationProblem.IN_PROGRESS)
        problemOf(review)?.let { problem ->
            if (pending === review) pending = null
            return@synchronized notApplied(problem)
        }
        if (pending !== review) return@synchronized notApplied(OnlineMetadataApplicationProblem.STALE_REVIEW)
        val missing = review.required - acknowledged
        if (missing.isNotEmpty()) {
            return@synchronized CompletableDeferred(OnlineMetadataApplicationOutcome.AcknowledgementRequired(missing))
        }
        pending = null
        val attempt = Attempt(++requests, review)
        active = attempt
        if (asksForAccess) {
            _state.value = OnlineMetadataApplicationState.AwaitingAccess(OnlineMetadataFileAccess(attempt.id, review.song))
        } else {
            startLocked(attempt)
        }
        attempt.outcome
    }

    /** The track the system is to be asked about for the request [id]. Handed out once, whichever screen asks. */
    fun takeAccessRequest(id: Long): Song? = synchronized(lock) {
        val attempt = active?.takeIf { it.id == id && !it.isWriting && !it.wasRequested } ?: return@synchronized null
        attempt.wasRequested = true
        attempt.review.song
    }

    /**
     * The system's answer to the request [id]; a second one, or one to another request, is ignored.
     * Access lets the confirmed change go on only while its review still holds.
     */
    fun onAccessResult(id: Long, granted: Boolean): Unit = synchronized(lock) {
        val attempt = awaitingAnswer(id) ?: return@synchronized
        val problem = if (granted) problemOf(attempt.review) else OnlineMetadataApplicationProblem.PERMISSION_DECLINED
        if (problem == null) startLocked(attempt) else endUnwritten(attempt, problem)
    }

    /** The system could not be asked for the request [id]. */
    fun onAccessRequestFailed(id: Long): Unit = synchronized(lock) {
        awaitingAnswer(id)?.let { endUnwritten(it, OnlineMetadataApplicationProblem.PERMISSION_REQUEST_FAILED) } ?: Unit
    }

    private fun awaitingAnswer(id: Long): Attempt? = active?.takeIf { it.id == id && it.wasRequested && !it.isWriting }

    /** Drops any review and ends a confirmed change, unless its file is already being written; its outcome says which. */
    fun cancel(): Unit = synchronized(lock) {
        requests++
        pending = null
        val attempt = active ?: return@synchronized
        if (attempt.isWriting) {
            attempt.cancelled = true
            attempt.operation?.cancel()
            _state.value = OnlineMetadataApplicationState.Applying(stopping = true)
        } else {
            endUnwritten(attempt, OnlineMetadataApplicationProblem.CANCELLED)
        }
    }

    /** The user has seen what became of the last change. */
    fun dismissOutcome(): Unit = synchronized(lock) {
        if (_state.value is OnlineMetadataApplicationState.Ended) _state.value = OnlineMetadataApplicationState.Idle
    }

    // --- Writing ------------------------------------------------------------------------------------

    private fun startLocked(attempt: Attempt) {
        attempt.isWriting = true
        _state.value = OnlineMetadataApplicationState.Applying()
        scope.launch { complete(attempt, run(attempt)) }
            // Also covers an attempt whose owner ended: what became of its file is known by then.
            .invokeOnCompletion { complete(attempt, outcomeOf(attempt, OnlineMetadataApplicationProblem.CANCELLED)) }
    }

    private suspend fun run(attempt: Attempt): OnlineMetadataApplicationOutcome {
        val operation = manager.start(OnlineFeature.METADATA, owner = owner) {
            val running = this
            // Blocking work in one step, so that whatever was done is recorded even when it is cancelled meanwhile.
            withContext(ioDispatcher) { write(attempt) { running.isAuthorized } }
        }
        synchronized(lock) {
            attempt.operation = operation
            if (attempt.cancelled) operation.cancel()
        }
        val ended = try {
            operation.await()
        } catch (_: CancellationException) {
            // The owner is ending. A write in progress is settled before anything is reported.
            operation.cancel()
            withContext(NonCancellable) { operation.await() }
        }
        val song = attempt.song
        val result = attempt.result
        val isSettled = result == ReviewedTextWriteResult.WRITTEN || result == ReviewedTextWriteResult.RESTORED
        val needsRecovery = result == ReviewedTextWriteResult.RECOVERY_REQUIRED || result == ReviewedTextWriteResult.RECOVERY_PENDING
        attempt.libraryRefreshed = if (song == null || !(isSettled || needsRecovery)) true else try {
            // Waited for also without the owner, so that what is reported is what really became of it.
            withContext(NonCancellable) { afterWrite(if (isSettled) listOf(song) else emptyList(), needsRecovery) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        return outcomeOf(
            attempt,
            when (ended) {
                OnlineOperationResult.NotAuthorized -> OnlineMetadataApplicationProblem.NOT_AUTHORIZED
                OnlineOperationResult.Cancelled -> OnlineMetadataApplicationProblem.CANCELLED
                is OnlineOperationResult.Completed, is OnlineOperationResult.Failed -> OnlineMetadataApplicationProblem.FAILED
            }
        )
    }

    private fun write(attempt: Attempt, isAuthorized: () -> Boolean) {
        val review = attempt.review
        /** Records why the change may no longer happen, if so. */
        fun mayGoOn(): Boolean {
            attempt.problem = when {
                !isAuthorized() -> OnlineMetadataApplicationProblem.NOT_AUTHORIZED
                // The owner's end counts at once, not only when its work has been told.
                attempt.cancelled || owner?.isActive == false -> OnlineMetadataApplicationProblem.CANCELLED
                else -> problemOf(review)
            }
            return attempt.problem == null
        }
        fun track(): Song? = currentTrack(review.comparison).also { current ->
            if (current == null) attempt.problem = OnlineMetadataApplicationProblem.TRACK_CHANGED
        }
        if (!mayGoOn()) return
        val song = track() ?: return
        attempt.song = song
        val guard = object : EmbeddedLyricsWriteGuard {
            override fun isCurrent(): Boolean = mayGoOn()

            // The authorization last: nothing is asked between it and the write.
            override fun beginCommit(): Boolean = track() != null && mayGoOn()
        }
        attempt.result = files.write(song, review.changes.associate { it.field to it.value }, review.baseline, guard)
    }

    // --- What has to hold ---------------------------------------------------------------------------

    private fun isAllowed(origin: OnlineMetadataOrigin): Boolean = this.origin != null && origin == this.origin

    /** Why [review] may not be applied, or not any more; its file and its track are asked about separately. */
    private fun problemOf(review: OnlineMetadataApplicationReview): OnlineMetadataApplicationProblem? = when {
        !isAllowed(review.origin) -> OnlineMetadataApplicationProblem.SOURCE_NOT_AVAILABLE
        !manager.ticketIsValid(review.ticket) -> OnlineMetadataApplicationProblem.NOT_AUTHORIZED
        discovery.authorizationOf(review.comparison) !== review.ticket -> OnlineMetadataApplicationProblem.STALE_REVIEW
        else -> null
    }

    /** The library's track that [comparison] was made of, if both it and its file are still as they were then. */
    private fun currentTrack(comparison: OnlineMetadataComparison): Song? =
        (tracks.resolve(comparison.target, library()) as? BatchTargetResolution.Resolved)?.song

    // --- Outcome ------------------------------------------------------------------------------------

    /** What became of [attempt], however it ended; [unknown] when nothing else explains why nothing was written. */
    private fun outcomeOf(attempt: Attempt, unknown: OnlineMetadataApplicationProblem): OnlineMetadataApplicationOutcome {
        val result = attempt.result
        return if (result == null || result == ReviewedTextWriteResult.CANCELLED) {
            OnlineMetadataApplicationOutcome.NotApplied(attempt.problem ?: unknown)
        } else {
            OnlineMetadataApplicationOutcome.Finished(result, attempt.libraryRefreshed)
        }
    }

    private fun endUnwritten(attempt: Attempt, problem: OnlineMetadataApplicationProblem) =
        complete(attempt, OnlineMetadataApplicationOutcome.NotApplied(problem))

    /** Reports [attempt]'s outcome once; later reports are ignored. */
    private fun complete(attempt: Attempt, outcome: OnlineMetadataApplicationOutcome): Unit = synchronized(lock) {
        if (active === attempt) {
            active = null
            _state.value = OnlineMetadataApplicationState.Ended(outcome)
        }
        attempt.outcome.complete(outcome)
    }

    private fun notReviewed(problem: OnlineMetadataApplicationProblem) = OnlineMetadataReviewOutcome.NotReviewed(problem)

    private fun notApplied(problem: OnlineMetadataApplicationProblem): Deferred<OnlineMetadataApplicationOutcome> =
        CompletableDeferred(OnlineMetadataApplicationOutcome.NotApplied(problem))

    companion object {
        /** Writes with the metadata editors' own repository, and publishes what was written as they do. */
        fun forEdits(
            edits: MetadataEdits,
            manager: OnlineOperationManager,
            discovery: OnlineMetadataSearchController,
            availability: OnlineMetadataFeatureAvailability,
            library: () -> List<Song>,
            scope: CoroutineScope
        ) = OnlineMetadataApplier(
            manager = manager,
            discovery = discovery,
            availability = availability,
            files = edits.repository.reviewedTextFiles(),
            library = library,
            afterWrite = { settled, needsRecovery -> edits.publisher.publishWrites(settled, needsRecovery) },
            scope = scope,
            asksForAccess = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        )
    }
}
