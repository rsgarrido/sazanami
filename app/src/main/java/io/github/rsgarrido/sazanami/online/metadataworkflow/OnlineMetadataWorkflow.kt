package io.github.rsgarrido.sazanami.online.metadataworkflow

import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposal
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataAcknowledgement
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationOutcome
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationProblem
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationReview
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationState
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplier
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataReviewOutcome
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataSearchController
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Finding one song's metadata and writing what the user selected of it, as they go through it: the
 * session's steps ([OnlineMetadataSearchController]), and the review, confirmation and outcome of the
 * write ([OnlineMetadataApplier]). Requests, authorization, staleness and the write itself are
 * theirs; this only keeps them in step:
 *
 * - Results and selections cannot be changed while a decision about them is made or carried out.
 * - What was accepted belongs to one review, and is never carried over to another one.
 * - One confirmation starts one write. Nothing is confirmed, tried again or gone back to by itself.
 * - What became of the file is always told: here while the search is open, and through
 *   [closedWrites] when it ended first, as when online access was turned off or the interface was
 *   closed. It is waited for in [outliving], which must not depend on the interface.
 *
 * The session and the applier are never called while [lock] is held.
 */
internal class OnlineMetadataWorkflow(
    private val session: OnlineMetadataSearchController,
    private val applier: OnlineMetadataApplier,
    private val scope: CoroutineScope,
    private val outliving: CoroutineScope,
    private val closedWrites: OnlineMetadataClosedWrites,
    /**
     * After a confirmed write to the file of this song ended, and the library read the file again if it
     * was changed. The result is null when the write was refused, declined or given up before it began.
     */
    private val onWriteEnded: (Song, ReviewedTextWriteResult?) -> Unit
) {
    private val lock = Any()
    private val owner: Job? = scope.coroutineContext[Job]

    /** Tells requests for access of this workflow from those an earlier process or ViewModel made. */
    private val name = UUID.randomUUID().toString()
    private val _state = MutableStateFlow<OnlineMetadataWorkflowState?>(null)

    /** Null while no search is open. */
    val state: StateFlow<OnlineMetadataWorkflowState?> = _state.asStateFlow()

    /** One confirmation, until its outcome is known. */
    private class Attempt(val review: OnlineMetadataApplicationReview, val accepted: Set<OnlineMetadataAcknowledgement>) {
        /** Guarded by [lock]: the user closed its search, and so knows that whatever was not written was given up. */
        var isGivenUp = false
    }

    // Guarded by [lock].
    private var opened: Song? = null
    private var write: OnlineMetadataWriteStatus = OnlineMetadataWriteStatus.Idle

    /** The confirmation [write] is about; null once its search was closed. */
    private var attempt: Attempt? = null

    init {
        scope.launch { session.state.collect { sync() } }
        scope.launch { applier.state.collect { sync() } }
    }

    // --- Session ---------------------------------------------------------------------------------

    /** Starts over for [song], ending whatever was open. Reads its file and sends nothing. */
    fun open(song: Song): Boolean {
        close()
        if (!session.open(song)) return false
        synchronized(lock) { opened = song }
        sync()
        return true
    }

    /**
     * Ends the search with its steps, its results and whatever was not written yet. A write past its
     * commit boundary is settled all the same, and an outcome the user has not seen is kept for them.
     */
    fun close(byUser: Boolean = true) {
        val unseen = synchronized(lock) {
            val ended = write as? OnlineMetadataWriteStatus.Ended
            opened = null
            attempt?.isGivenUp = byUser
            attempt = null
            write = OnlineMetadataWriteStatus.Idle
            ended.takeUnless { byUser }
        }
        // First: what the user gives up is cancelled, and not merely outdated.
        applier.cancel()
        session.close()
        if (unseen != null) tellLater(unseen.review, unseen.outcome)
        sync()
    }

    fun search(title: String, artist: String, album: String?) = whileBrowsing {
        if (session.state.value.recordings !is OnlineMetadataStep.Running) session.search(title, artist, album)
    }

    fun loadMoreRecordings() = whileBrowsing { session.loadMoreRecordings() }

    fun cancelSearch() = whileBrowsing(session::cancelSearch)

    /** Choosing the recording that is already chosen returns to its releases instead of asking again. */
    fun selectRecording(recording: MusicBrainzId) = whileBrowsing {
        val current = session.state.value
        if (current.selectedRecording?.candidate?.recording?.id == recording && current.releases.isAnswered) {
            session.clearRelease()
        } else {
            session.selectRecording(recording)
        }
    }

    fun loadMoreReleases() = whileBrowsing { session.loadMoreReleases() }

    fun cancelReleases() = whileBrowsing(session::cancelReleases)

    fun clearRecording() = whileBrowsing(session::clearRecording)

    /** Likewise for its tracks. */
    fun selectRelease(release: MusicBrainzId) = whileBrowsing {
        val current = session.state.value
        if (current.selectedRelease?.release?.id == release && current.tracks.isAnswered) {
            session.clearTrack()
        } else {
            session.selectRelease(release)
        }
    }

    fun cancelTracks() = whileBrowsing(session::cancelTracks)

    fun clearRelease() = whileBrowsing(session::clearRelease)

    fun selectTrack(track: MusicBrainzId) = whileBrowsing { session.selectTrack(track) }

    fun clearTrack() = whileBrowsing(session::clearTrack)

    fun setSelected(proposal: OnlineMetadataProposal, selected: Boolean) = whileBrowsing { session.setSelected(proposal, selected) }

    fun selectFields(shortcut: OnlineMetadataSelectionShortcut) = whileBrowsing { session.selectFields(shortcut) }

    /** On its way, or here. */
    private val OnlineMetadataStep<*>.isAnswered: Boolean
        get() = this is OnlineMetadataStep.Running || this is OnlineMetadataStep.Done

    private inline fun whileBrowsing(action: () -> Unit) {
        synchronized(lock) {
            if (_state.value?.canBrowse != true) return
            write = OnlineMetadataWriteStatus.Idle
        }
        action()
        sync()
    }

    // --- Review ------------------------------------------------------------------------------------

    /** Fixes what is selected, then asks for the decision. */
    fun review() {
        sync()
        val reviewing = synchronized(lock) {
            val current = _state.value?.takeIf { it.canReview } ?: return
            OnlineMetadataWriteStatus.Reviewing(current.comparison ?: return).also { write = it }
        }
        sync()
        scope.launch {
            val outcome = applier.review(reviewing.comparison)
            val isAwaited = synchronized(lock) {
                if (write !== reviewing) return@synchronized false
                write = when (outcome) {
                    is OnlineMetadataReviewOutcome.Ready -> OnlineMetadataWriteStatus.Confirming(outcome.review)
                    is OnlineMetadataReviewOutcome.NotReviewed -> OnlineMetadataWriteStatus.NotReviewed(outcome.problem)
                }
                true
            }
            if (isAwaited) sync() else (outcome as? OnlineMetadataReviewOutcome.Ready)?.let { applier.dismiss(it.review) }
        }
    }

    /** Records that the user [accepted], or no longer accepts, [acknowledgement] for [review]. */
    fun acknowledge(review: OnlineMetadataApplicationReview, acknowledgement: OnlineMetadataAcknowledgement, accepted: Boolean) {
        synchronized(lock) {
            val confirming = confirmingLocked(review) ?: return
            write = OnlineMetadataWriteStatus.Confirming(
                review, if (accepted) confirming.accepted + acknowledgement else confirming.accepted - acknowledgement
            )
        }
        sync()
    }

    /** Declines [review]. What is selected stays so. */
    fun dismiss(review: OnlineMetadataApplicationReview) {
        synchronized(lock) {
            confirmingLocked(review) ?: return
            write = OnlineMetadataWriteStatus.Idle
        }
        applier.dismiss(review)
        sync()
    }

    private fun confirmingLocked(review: OnlineMetadataApplicationReview): OnlineMetadataWriteStatus.Confirming? =
        (write as? OnlineMetadataWriteStatus.Confirming)?.takeIf { it.review === review }

    // --- Writing -----------------------------------------------------------------------------------

    /** The one decision to write exactly [review]. Ignored unless all it requires is accepted, and the second time. */
    fun confirm(review: OnlineMetadataApplicationReview) {
        val confirmed = synchronized(lock) {
            val confirming = confirmingLocked(review)?.takeIf { it.canConfirm } ?: return
            write = OnlineMetadataWriteStatus.Writing(review)
            Attempt(review, confirming.accepted).also { attempt = it }
        }
        val outcome = applier.confirm(review, confirmed.accepted)
        sync()
        outliving.launch { finish(confirmed, outcome.await()) }
    }

    /** The song the system is to be asked about for [request]. Handed out once, whichever screen asks. */
    fun takeAccessRequest(request: String): Song? = awaiting(request)?.let { applier.takeAccessRequest(it.id) }

    /** The system's answer to [request]; one to any other request is ignored. */
    fun onAccessResult(request: String, granted: Boolean) {
        awaiting(request)?.let { applier.onAccessResult(it.id, granted) }
        sync()
    }

    fun onAccessRequestFailed(request: String) {
        awaiting(request)?.let { applier.onAccessRequestFailed(it.id) }
        sync()
    }

    private fun awaiting(request: String): OnlineMetadataWriteStatus.AwaitingAccess? {
        sync()
        return synchronized(lock) { (write as? OnlineMetadataWriteStatus.AwaitingAccess)?.takeIf { it.request == request } }
    }

    /** Stops the confirmed change unless its file is already being replaced; the outcome says which. */
    fun cancelWrite() {
        if (synchronized(lock) { attempt } == null) return
        applier.cancel()
        sync()
    }

    /** The user has seen the outcome and goes back to the comparison, where that is still possible. */
    fun goBack() {
        synchronized(lock) {
            if ((write as? OnlineMetadataWriteStatus.Ended)?.canGoBack != true) return
            write = OnlineMetadataWriteStatus.Idle
        }
        sync()
    }

    private fun finish(ended: Attempt, outcome: OnlineMetadataApplicationOutcome) {
        val isShown = synchronized(lock) {
            if (attempt !== ended) return@synchronized false
            attempt = null
            // An interface that is gone shows nothing any more.
            if (owner?.isActive == false) return@synchronized false
            write = if (outcome is OnlineMetadataApplicationOutcome.AcknowledgementRequired) {
                OnlineMetadataWriteStatus.Confirming(ended.review, ended.accepted)
            } else {
                OnlineMetadataWriteStatus.Ended(ended.review, outcome)
            }
            true
        }
        applier.dismissOutcome()
        val isMissed = outcome is OnlineMetadataApplicationOutcome.Finished || (outcome is OnlineMetadataApplicationOutcome.NotApplied && !ended.isGivenUp)
        if (!isShown && isMissed) tellLater(ended.review, outcome)
        // Not ended: the same review asks for its decision again.
        if (outcome !is OnlineMetadataApplicationOutcome.AcknowledgementRequired) {
            onWriteEnded(ended.review.song, (outcome as? OnlineMetadataApplicationOutcome.Finished)?.result)
        }
        sync()
    }

    private fun tellLater(review: OnlineMetadataApplicationReview, outcome: OnlineMetadataApplicationOutcome) =
        closedWrites.tell(OnlineMetadataClosedWrite(review.song.title, review.origin.isSynthetic, outcome))

    // --- State -------------------------------------------------------------------------------------

    /** Brings what is shown in line with the session and the applier. */
    private fun sync(): Unit = synchronized(lock) {
        val song = opened
        if (song == null) {
            _state.value = null
            return@synchronized
        }
        val found = OnlineMetadataWorkflowState(song, session.state.value)
        write = when (val current = write) {
            // Its results were withdrawn, and the review with them.
            is OnlineMetadataWriteStatus.Reviewing ->
                if (current.comparison === found.comparison) current else OnlineMetadataWriteStatus.Idle
            is OnlineMetadataWriteStatus.Confirming ->
                if (current.review.comparison === found.comparison) current
                else OnlineMetadataWriteStatus.NotReviewed(OnlineMetadataApplicationProblem.STALE_REVIEW)
            is OnlineMetadataWriteStatus.AwaitingAccess -> progressOf(current.review) ?: current
            is OnlineMetadataWriteStatus.Writing -> progressOf(current.review) ?: current
            else -> current
        }
        _state.value = found.copy(write = write)
    }

    /** Null before the applier has begun and after it ended, which its outcome tells. */
    private fun progressOf(review: OnlineMetadataApplicationReview): OnlineMetadataWriteStatus? =
        when (val applying = applier.state.value) {
            is OnlineMetadataApplicationState.AwaitingAccess ->
                OnlineMetadataWriteStatus.AwaitingAccess(review, "$name/${applying.access.id}", applying.access.id)
            is OnlineMetadataApplicationState.Applying -> OnlineMetadataWriteStatus.Writing(review, applying.stopping)
            OnlineMetadataApplicationState.Idle, is OnlineMetadataApplicationState.Ended -> null
        }
}
