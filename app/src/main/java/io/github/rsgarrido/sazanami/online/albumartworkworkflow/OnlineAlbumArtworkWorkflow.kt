package io.github.rsgarrido.sazanami.online.albumartworkworkflow

import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkPreview
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAcknowledgement
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAssigner
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkReview
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkReviewOutcome
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkSaveOutcome
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbedder
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingAcknowledgement
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingOutcome
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingProblem
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingReview
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingReviewOutcome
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
 * confirmation of saving it in the app ([OnlineAlbumArtworkAssigner]) or of embedding it in the
 * album's music files ([OnlineAlbumArtworkEmbedder]). Requests, authorization, staleness and
 * persistence are theirs; this only keeps them in step:
 *
 * - The picture is decoded from the session's own verified file, and only a picture that is on
 *   screen can be reviewed. The same file is what the assigner stores and the embedder embeds.
 * - Saving and embedding are separate decisions. Each uses the preview up, so the other then
 *   needs it to be downloaded again, which only the user can ask for.
 * - A decision belongs to one review. It ends when the preview it is about does, and what was
 *   accepted for it is never carried over to another one.
 * - While a save runs nothing else can be started; [close] cancels it, unless it is already
 *   committed, in which case the artwork stays saved. The same goes for changing music files:
 *   [close] stops before the next one, and those already written stay so.
 * - What became of music files is never lost with the search: results the user has not seen are
 *   handed to [closedEmbedding] when a revocation, or anything else, ends it.
 *
 * The session, the assigner and the embedder are never called while [lock] is held.
 */
internal class OnlineAlbumArtworkWorkflow(
    private val session: OnlineAlbumArtworkSearchController,
    private val assigner: OnlineAlbumArtworkAssigner,
    private val embedder: OnlineAlbumArtworkEmbedder,
    private val decoder: OnlineAlbumArtworkImageDecoder,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val lock = Any()
    private val _state = MutableStateFlow<OnlineAlbumArtworkWorkflowState?>(null)

    /** Null while no search is open. */
    val state: StateFlow<OnlineAlbumArtworkWorkflowState?> = _state.asStateFlow()

    private val _closedEmbedding = MutableStateFlow<OnlineAlbumArtworkClosedEmbedding?>(null)

    /** Results left by a search that ended first, until [dismissClosedEmbedding]. Independent of any open search. */
    val closedEmbedding: StateFlow<OnlineAlbumArtworkClosedEmbedding?> = _closedEmbedding.asStateFlow()

    // Guarded by [lock].
    private var side = AlbumArtworkSide.FRONT
    private var sessionId: Long? = null
    private var shown: OnlineAlbumArtworkPreview? = null
    private var image: OnlineAlbumArtworkImageStatus = OnlineAlbumArtworkImageStatus.None
    private var decoding: Job? = null
    private var save: OnlineAlbumArtworkSaveStatus = OnlineAlbumArtworkSaveStatus.Idle
    private var embed: OnlineAlbumArtworkEmbedStatus = OnlineAlbumArtworkEmbedStatus.Idle

    /** The results in [embed], for as long as only the search shows them: until the user does anything else. */
    private var concluded: OnlineAlbumArtworkClosedEmbedding? = null

    /** What the picture and the decision were last brought in line with; only this is published with them. */
    private var synced: OnlineAlbumArtworkSearchState = session.state.value

    /** Identifies the current review, save or embedding: an answer to an earlier one is dropped. */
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

    /**
     * Ends the search with its steps, its preview and whatever saving or embedding has not
     * committed. Finished embedding results count as seen when [byUser], and are kept otherwise.
     * Those of an embedding that is still stopping are always kept: nobody has seen them.
     */
    fun close(byUser: Boolean = true) {
        if (byUser) synchronized(lock) { concluded = null }
        assigner.cancel()
        embedder.cancel()
        session.close()
        sync()
    }

    fun search(title: String, artist: String?) = unlessBusy {
        if (session.state.value.search !is OnlineReleaseSearchStatus.Searching) session.search(title, artist)
    }

    fun cancelSearch() = unlessBusy(session::cancelSearch)

    /** Choosing the release that is already chosen returns to its artwork instead of asking again. */
    fun selectRelease(release: MusicBrainzId) = unlessBusy {
        val current = session.state.value
        val answered = when (current.artwork) {
            OnlineReleaseArtworkStatus.Loading,
            is OnlineReleaseArtworkStatus.Found,
            is OnlineReleaseArtworkStatus.Unavailable -> true
            else -> false
        }
        if (current.selectedRelease?.release?.id == release && answered) session.clearArtwork() else session.selectRelease(release)
    }

    fun clearRelease() = unlessBusy(session::clearRelease)

    /** Downloads the preview of [image], unless it is already here or on its way. */
    fun selectArtwork(image: CoverArtImageId) = unlessBusy {
        val current = session.state.value.selection?.takeIf { it.candidate.id == image }
        val arrived = current?.preview is OnlineAlbumArtworkPreviewStatus.Loading || current?.preview is OnlineAlbumArtworkPreviewStatus.Ready
        if (!arrived) session.selectArtwork(image, current?.size)
    }

    fun clearArtwork() = unlessBusy(session::clearArtwork)

    private inline fun unlessBusy(action: () -> Unit) {
        synchronized(lock) {
            if (busyLocked()) return
            concluded = null
        }
        action()
        sync()
    }

    /** The preview is being used; whatever uses it reports for itself what became of it. */
    private fun busyLocked(): Boolean =
        save is OnlineAlbumArtworkSaveStatus.Saving || embed is OnlineAlbumArtworkEmbedStatus.Embedding

    // --- Review and save ---------------------------------------------------------------------------

    /** Reads what saving the picture on screen would replace, then asks for the decision. */
    fun review() {
        sync()
        val (preview, reviewedSide, current) = synchronized(lock) {
            if (_state.value?.canReview != true) return
            val held = shown ?: return
            save = OnlineAlbumArtworkSaveStatus.Reviewing
            embed = OnlineAlbumArtworkEmbedStatus.Idle
            concluded = null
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

    // --- Review and embedding in music files -------------------------------------------------------------

    /** Reads which of the album's files could take the picture on screen, then asks for the decision. */
    fun reviewEmbedding() {
        sync()
        val (preview, forSide, current) = synchronized(lock) {
            if (_state.value?.canReviewEmbedding != true) return
            val held = shown ?: return
            save = OnlineAlbumArtworkSaveStatus.Idle
            embed = OnlineAlbumArtworkEmbedStatus.Reviewing
            concluded = null
            publishLocked()
            Triple(held, side, ++decision)
        }
        scope.launch {
            val outcome = embedder.review(preview, forSide)
            val answered = synchronized(lock) {
                if (current != decision) return@synchronized false
                embed = when (outcome) {
                    // Every file that can be changed is suggested; the user decides which are.
                    is OnlineAlbumArtworkEmbeddingReviewOutcome.Ready ->
                        OnlineAlbumArtworkEmbedStatus.Confirming(outcome.review, outcome.review.choosable)
                    is OnlineAlbumArtworkEmbeddingReviewOutcome.NotReviewed ->
                        OnlineAlbumArtworkEmbedStatus.NotEmbedded(outcome.problem)
                }
                true
            }
            if (answered) sync() else (outcome as? OnlineAlbumArtworkEmbeddingReviewOutcome.Ready)?.let { embedder.dismiss(it.review) }
        }
    }

    /**
     * Sets which tracks of [review] are chosen. Accepting that their covers are replaced
     * was about the earlier choice, so it is asked for again when the choice grows.
     */
    fun chooseTracks(review: OnlineAlbumArtworkEmbeddingReview, chosen: Set<String>) = synchronized(lock) {
        val confirming = embeddingConfirmationLocked(review) ?: return@synchronized
        val valid = chosen intersect review.choosable
        val kept = if (review.replacing(valid - confirming.chosen) > 0) {
            confirming.accepted - setOf(
                OnlineAlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_FRONT,
                OnlineAlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_BACK
            )
        } else {
            confirming.accepted
        }
        embed = OnlineAlbumArtworkEmbedStatus.Confirming(review, valid, kept)
        publishLocked()
    }

    /** Records that the user [accepted] (or no longer accepts) [acknowledgement] for [review]. */
    fun acknowledgeEmbedding(
        review: OnlineAlbumArtworkEmbeddingReview,
        acknowledgement: OnlineAlbumArtworkEmbeddingAcknowledgement,
        accepted: Boolean
    ) = synchronized(lock) {
        val confirming = embeddingConfirmationLocked(review) ?: return@synchronized
        embed = OnlineAlbumArtworkEmbedStatus.Confirming(
            review,
            confirming.chosen,
            if (accepted) confirming.accepted + acknowledgement else confirming.accepted - acknowledgement
        )
        publishLocked()
    }

    /**
     * The user's decision to change the chosen files of [review], once, if it is the one on
     * screen and everything it requires was accepted. Nothing is written yet: the caller makes
     * sure the app may write the returned files and answers with [onFileAccess]. Null if ignored.
     */
    fun confirmEmbedding(review: OnlineAlbumArtworkEmbeddingReview): OnlineAlbumArtworkFileAccess? = synchronized(lock) {
        val confirming = embeddingConfirmationLocked(review)?.takeIf { it.canConfirm } ?: return@synchronized null
        val access = OnlineAlbumArtworkFileAccess(++decision, review.tracks.filter { it.key in confirming.chosen }.map { it.song })
        embed = OnlineAlbumArtworkEmbedStatus.AwaitingAccess(access, confirming)
        publishLocked()
        access
    }

    /** Whether access to the files of the request [id] was [granted]. Any other request's answer is ignored. */
    fun onFileAccess(id: Long, granted: Boolean) {
        val confirmed = synchronized(lock) {
            val waiting = (embed as? OnlineAlbumArtworkEmbedStatus.AwaitingAccess)?.takeIf { it.access.id == id } ?: return
            embed = if (granted) {
                OnlineAlbumArtworkEmbedStatus.Embedding(done = 0, total = waiting.confirmed.chosen.size)
            } else {
                OnlineAlbumArtworkEmbedStatus.NotEmbedded(OnlineAlbumArtworkEmbeddingProblem.ACCESS_DENIED)
            }
            publishLocked()
            waiting.confirmed
        }
        if (!granted) {
            embedder.dismiss(confirmed.review)
            return
        }
        val embedding = embedder.confirm(confirmed.review, confirmed.chosen, confirmed.accepted) { done ->
            synchronized(lock) {
                val running = embed as? OnlineAlbumArtworkEmbedStatus.Embedding
                if (id == decision && running != null) {
                    embed = running.copy(done = done)
                    publishLocked()
                }
            }
        }
        scope.launch {
            val ended = when (val outcome = embedding.await()) {
                is OnlineAlbumArtworkEmbeddingOutcome.Finished -> OnlineAlbumArtworkEmbedStatus.Finished(outcome)
                is OnlineAlbumArtworkEmbeddingOutcome.AcknowledgementRequired -> confirmed
                is OnlineAlbumArtworkEmbeddingOutcome.NotEmbedded -> OnlineAlbumArtworkEmbedStatus.NotEmbedded(outcome.problem)
            }
            val album = confirmed.review.album.descriptor
            val results = OnlineAlbumArtworkClosedEmbedding(album.displayTitle, album.displayArtist, ended)
                .takeIf { ended !== confirmed }
            synchronized(lock) {
                if (id != decision) {
                    // The search ended while the last file was settled.
                    if (results != null) _closedEmbedding.value = results
                    return@launch
                }
                embed = ended
                // It may be about to end for the same reason as the embedding did.
                concluded = results?.takeIf {
                    ended is OnlineAlbumArtworkEmbedStatus.Finished ||
                        ended == OnlineAlbumArtworkEmbedStatus.NotEmbedded(OnlineAlbumArtworkEmbeddingProblem.NOT_AUTHORIZED)
                }
            }
            sync()
        }
    }

    /** Stops before the next file. The one being written is settled, and the results are then shown. */
    fun cancelEmbedding() {
        synchronized(lock) {
            val running = embed as? OnlineAlbumArtworkEmbedStatus.Embedding ?: return
            embed = running.copy(stopping = true)
            publishLocked()
        }
        embedder.cancel()
    }

    /** The user has seen [closed]; it is gone for good. */
    fun dismissClosedEmbedding(closed: OnlineAlbumArtworkClosedEmbedding) {
        _closedEmbedding.compareAndSet(closed, null)
    }

    /** Declines [review]; the picture stays on screen. */
    fun dismissEmbedding(review: OnlineAlbumArtworkEmbeddingReview) {
        synchronized(lock) {
            embeddingConfirmationLocked(review) ?: return
            endDecisionLocked()
            publishLocked()
        }
        embedder.dismiss(review)
    }

    private fun embeddingConfirmationLocked(review: OnlineAlbumArtworkEmbeddingReview): OnlineAlbumArtworkEmbedStatus.Confirming? =
        (embed as? OnlineAlbumArtworkEmbedStatus.Confirming)?.takeIf { it.review === review }

    /** The review of embedding that is still to be decided, or confirmed but not yet started. */
    private fun openEmbeddingLocked(): OnlineAlbumArtworkEmbeddingReview? = when (val current = embed) {
        is OnlineAlbumArtworkEmbedStatus.Confirming -> current.review
        is OnlineAlbumArtworkEmbedStatus.AwaitingAccess -> current.confirmed.review
        else -> null
    }

    // --- Keeping in step with the session ------------------------------------------------------------

    /** Brings the picture and the decision in line with what the session holds now, and publishes. */
    private fun sync() {
        val (declined, declinedEmbedding) = synchronized(lock) {
            val current = session.state.value
            synced = current
            val before = (save as? OnlineAlbumArtworkSaveStatus.Confirming)?.review
            val embeddingBefore = openEmbeddingLocked()
            if (current.target?.sessionId != sessionId) {
                sessionId = current.target?.sessionId
                clearImageLocked()
                endDecisionLocked()
            }
            when (val preview = current.selection?.preview) {
                is OnlineAlbumArtworkPreviewStatus.Ready -> if (preview.preview !== shown) {
                    if (!busyLocked()) endDecisionLocked()
                    startDecodingLocked(preview.preview)
                }
                // The same picture, now being used, or already used up.
                OnlineAlbumArtworkPreviewStatus.Claimed -> Unit
                else -> {
                    clearImageLocked()
                    if (!busyLocked()) endDecisionLocked()
                }
            }
            publishLocked()
            before?.takeIf { confirmingLocked(it) == null } to embeddingBefore?.takeIf { openEmbeddingLocked() !== it }
        }
        declined?.let(assigner::dismiss)
        declinedEmbedding?.let(embedder::dismiss)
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
        // Still here, so the user did nothing to end it.
        concluded?.let { _closedEmbedding.value = it }
        concluded = null
        save = OnlineAlbumArtworkSaveStatus.Idle
        embed = OnlineAlbumArtworkEmbedStatus.Idle
    }

    private fun publishLocked() {
        _state.value = synced.target?.let { OnlineAlbumArtworkWorkflowState(it, side, synced, image, save, embed) }
    }

    companion object {
        /** Enough to judge an image on a large screen; a stored copy is made from the file itself. */
        const val MAX_DIMENSION = 1_200
    }
}
