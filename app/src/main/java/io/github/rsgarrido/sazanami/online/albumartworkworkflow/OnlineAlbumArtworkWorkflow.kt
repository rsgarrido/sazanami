package io.github.rsgarrido.sazanami.online.albumartworkworkflow

import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkPreview
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAcknowledgement
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAssigner
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkReview
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkReviewOutcome
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkSaveOutcome
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkPreviewStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSearchController
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSearchState
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseArtworkStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseSearchStatus
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.coverart.CoverArtImageId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Finding and saving one album side's artwork, as the user goes through it: the session's steps
 * ([OnlineAlbumArtworkSearchController]), the picture of the preview it holds, and the review and
 * confirmation of saving it ([OnlineAlbumArtworkAssigner]). Requests, authorization, staleness and
 * persistence are theirs; this only keeps the three in step:
 *
 * - The picture is decoded from the session's own verified file, and only a picture that is on
 *   screen can be reviewed for saving. The same file is what the assigner stores.
 * - A decision belongs to one review. It ends when the preview it is about does, and what was
 *   accepted for it is never carried over to another one.
 * - While a save runs nothing else can be started; [close] cancels it, unless it is already
 *   committed, in which case the artwork stays saved.
 *
 * The session and the assigner are never called while [lock] is held.
 */
internal class OnlineAlbumArtworkWorkflow(
    private val session: OnlineAlbumArtworkSearchController,
    private val assigner: OnlineAlbumArtworkAssigner,
    private val decoder: OnlineAlbumArtworkImageDecoder,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val lock = Any()
    private val _state = MutableStateFlow<OnlineAlbumArtworkWorkflowState?>(null)

    /** Null while no search is open. */
    val state: StateFlow<OnlineAlbumArtworkWorkflowState?> = _state.asStateFlow()

    // Guarded by [lock].
    private var side = AlbumArtworkSide.FRONT
    private var sessionId: Long? = null
    private var shown: OnlineAlbumArtworkPreview? = null
    private var image: OnlineAlbumArtworkImageStatus = OnlineAlbumArtworkImageStatus.None
    private var decoding: Job? = null
    private var save: OnlineAlbumArtworkSaveStatus = OnlineAlbumArtworkSaveStatus.Idle

    /** What the picture and the decision were last brought in line with; only this is published with them. */
    private var synced: OnlineAlbumArtworkSearchState = session.state.value

    /** Identifies the current review or save: an answer to an earlier one is dropped. */
    private var decision = 0L

    init {
        scope.launch { session.state.collect { sync() } }
    }

    // --- Session ---------------------------------------------------------------------------------

    /** Starts over for [side] of [album], ending whatever was open. Sends nothing. */
    fun open(album: AlbumArtworkIdentity, side: AlbumArtworkSide): Boolean {
        close()
        synchronized(lock) { this.side = side }
        val opened = session.open(album)
        sync()
        return opened
    }

    /** Ends the search with its steps, its preview and any save that is not yet committed. */
    fun close() {
        assigner.cancel()
        session.close()
        sync()
    }

    fun search(title: String, artist: String?) = unlessSaving {
        if (session.state.value.search !is OnlineReleaseSearchStatus.Searching) session.search(title, artist)
    }

    fun cancelSearch() = unlessSaving(session::cancelSearch)

    /** Choosing the release that is already chosen returns to its artwork instead of asking again. */
    fun selectRelease(release: MusicBrainzId) = unlessSaving {
        val current = session.state.value
        val answered = when (current.artwork) {
            OnlineReleaseArtworkStatus.Loading,
            is OnlineReleaseArtworkStatus.Found,
            is OnlineReleaseArtworkStatus.Unavailable -> true
            else -> false
        }
        if (current.selectedRelease?.release?.id == release && answered) session.clearArtwork() else session.selectRelease(release)
    }

    fun clearRelease() = unlessSaving(session::clearRelease)

    /** Downloads the preview of [image], unless it is already here or on its way. */
    fun selectArtwork(image: CoverArtImageId) = unlessSaving {
        val current = session.state.value.selection?.takeIf { it.candidate.id == image }
        val arrived = current?.preview is OnlineAlbumArtworkPreviewStatus.Loading || current?.preview is OnlineAlbumArtworkPreviewStatus.Ready
        if (!arrived) session.selectArtwork(image, current?.size)
    }

    fun clearArtwork() = unlessSaving(session::clearArtwork)

    private inline fun unlessSaving(action: () -> Unit) {
        if (synchronized(lock) { save is OnlineAlbumArtworkSaveStatus.Saving }) return
        action()
        sync()
    }

    // --- Review and save ---------------------------------------------------------------------------

    /** Reads what saving the picture on screen would replace, then asks for the decision. */
    fun review() {
        sync()
        val (preview, reviewedSide, current) = synchronized(lock) {
            if (_state.value?.canReview != true) return
            val held = shown ?: return
            save = OnlineAlbumArtworkSaveStatus.Reviewing
            publishLocked()
            Triple(held, side, ++decision)
        }
        scope.launch {
            val outcome = assigner.review(preview, reviewedSide)
            val answered = synchronized(lock) {
                if (current != decision) return@synchronized false
                save = when (outcome) {
                    is OnlineAlbumArtworkReviewOutcome.Ready -> OnlineAlbumArtworkSaveStatus.Confirming(outcome.review)
                    is OnlineAlbumArtworkReviewOutcome.NotReviewed -> OnlineAlbumArtworkSaveStatus.NotSaved(outcome.problem)
                }
                true
            }
            if (answered) sync() else (outcome as? OnlineAlbumArtworkReviewOutcome.Ready)?.let { assigner.dismiss(it.review) }
        }
    }

    /** Records that the user [accepted] (or no longer accepts) [acknowledgement] for [review]. */
    fun acknowledge(review: OnlineAlbumArtworkReview, acknowledgement: OnlineAlbumArtworkAcknowledgement, accepted: Boolean) =
        synchronized(lock) {
            val confirming = confirmingLocked(review) ?: return@synchronized
            save = OnlineAlbumArtworkSaveStatus.Confirming(
                review,
                if (accepted) confirming.accepted + acknowledgement else confirming.accepted - acknowledgement
            )
            publishLocked()
        }

    /** Saves [review], once, if it is the one on screen and everything it requires was accepted. */
    fun confirm(review: OnlineAlbumArtworkReview) {
        val (accepted, current) = synchronized(lock) {
            val confirming = confirmingLocked(review)?.takeIf { it.canConfirm } ?: return
            save = OnlineAlbumArtworkSaveStatus.Saving
            publishLocked()
            confirming.accepted to ++decision
        }
        val saving = assigner.confirm(review, accepted)
        scope.launch {
            val outcome = saving.await()
            synchronized(lock) {
                if (current != decision) return@launch
                save = when (outcome) {
                    is OnlineAlbumArtworkSaveOutcome.Saved -> OnlineAlbumArtworkSaveStatus.Saved(outcome.assignment.side)
                    is OnlineAlbumArtworkSaveOutcome.AcknowledgementRequired ->
                        OnlineAlbumArtworkSaveStatus.Confirming(outcome.review, accepted)
                    is OnlineAlbumArtworkSaveOutcome.NotSaved -> OnlineAlbumArtworkSaveStatus.NotSaved(outcome.problem)
                }
            }
            sync()
        }
    }

    /** Declines [review]; the picture stays on screen. */
    fun dismiss(review: OnlineAlbumArtworkReview) {
        synchronized(lock) {
            confirmingLocked(review) ?: return
            endDecisionLocked()
            publishLocked()
        }
        assigner.dismiss(review)
    }

    private fun confirmingLocked(review: OnlineAlbumArtworkReview): OnlineAlbumArtworkSaveStatus.Confirming? =
        (save as? OnlineAlbumArtworkSaveStatus.Confirming)?.takeIf { it.review === review }

    // --- Keeping in step with the session ------------------------------------------------------------

    /** Brings the picture and the decision in line with what the session holds now, and publishes. */
    private fun sync() {
        val declined = synchronized(lock) {
            val current = session.state.value
            synced = current
            val before = (save as? OnlineAlbumArtworkSaveStatus.Confirming)?.review
            if (current.target?.sessionId != sessionId) {
                sessionId = current.target?.sessionId
                clearImageLocked()
                endDecisionLocked()
            }
            when (val preview = current.selection?.preview) {
                is OnlineAlbumArtworkPreviewStatus.Ready -> if (preview.preview !== shown) {
                    if (save !is OnlineAlbumArtworkSaveStatus.Saving) endDecisionLocked()
                    startDecodingLocked(preview.preview)
                }
                // The same picture, now being saved or already used for a save.
                OnlineAlbumArtworkPreviewStatus.Claimed -> Unit
                else -> {
                    clearImageLocked()
                    // A running save reports for itself what became of it.
                    if (save !is OnlineAlbumArtworkSaveStatus.Saving) endDecisionLocked()
                }
            }
            publishLocked()
            before?.takeIf { confirmingLocked(it) == null }
        }
        declined?.let(assigner::dismiss)
    }

    private fun startDecodingLocked(preview: OnlineAlbumArtworkPreview) {
        clearImageLocked()
        shown = preview
        image = OnlineAlbumArtworkImageStatus.Decoding
        decoding = scope.launch {
            val decoded = withContext(ioDispatcher) { decode(preview) }
            // The file is gone rather than unreadable: asking makes the session notice and say so.
            if (decoded == null && !preview.isAvailable) session.albumOf(preview)
            synchronized(lock) {
                if (shown !== preview) return@launch
                image = decoded?.let(OnlineAlbumArtworkImageStatus::Shown) ?: OnlineAlbumArtworkImageStatus.Unreadable
            }
            sync()
        }
    }

    private fun decode(preview: OnlineAlbumArtworkPreview): OnlineAlbumArtworkImage? = try {
        decoder.decode(preview.file, MAX_DIMENSION)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    private fun clearImageLocked() {
        decoding?.cancel()
        decoding = null
        shown = null
        image = OnlineAlbumArtworkImageStatus.None
    }

    private fun endDecisionLocked() {
        decision++
        save = OnlineAlbumArtworkSaveStatus.Idle
    }

    private fun publishLocked() {
        _state.value = synced.target?.let { OnlineAlbumArtworkWorkflowState(it, side, synced, image, save) }
    }

    companion object {
        /** Enough to judge an image on a large screen; a stored copy is made from the file itself. */
        const val MAX_DIMENSION = 1_200
    }
}
