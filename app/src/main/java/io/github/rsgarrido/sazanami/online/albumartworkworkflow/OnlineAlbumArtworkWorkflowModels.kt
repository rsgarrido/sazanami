package io.github.rsgarrido.sazanami.online.albumartworkworkflow

import androidx.compose.ui.graphics.ImageBitmap
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbedStatus
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAcknowledgement
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAssignmentProblem
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkReview
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkPreviewStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSearchState
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSearchTarget
import java.io.File

/** A verified preview decoded for display, whole and the right way up. Held in memory only. */
internal class OnlineAlbumArtworkImage(val bitmap: ImageBitmap, val width: Int, val height: Int) {
    override fun toString(): String = "OnlineAlbumArtworkImage(${width}x$height)"
}

internal fun interface OnlineAlbumArtworkImageDecoder {
    /** Decodes [file], or returns null if it cannot be shown. Blocking; never touches the network. */
    fun decode(file: File, maxDimension: Int): OnlineAlbumArtworkImage?
}

/** The picture of the preview the session holds. */
internal sealed class OnlineAlbumArtworkImageStatus {
    /** There is no preview to show. */
    data object None : OnlineAlbumArtworkImageStatus()

    data object Decoding : OnlineAlbumArtworkImageStatus()

    /** Stays on screen while, and after, the same bytes are saved. */
    class Shown(val image: OnlineAlbumArtworkImage) : OnlineAlbumArtworkImageStatus()

    /** This device cannot display it, so it cannot be saved either. */
    data object Unreadable : OnlineAlbumArtworkImageStatus()
}

/** The user's decision to save the shown preview. */
internal sealed class OnlineAlbumArtworkSaveStatus {
    data object Idle : OnlineAlbumArtworkSaveStatus()

    /** Reading what saving would replace. */
    data object Reviewing : OnlineAlbumArtworkSaveStatus()

    /** Asking for the decision on exactly [review]. What was [accepted] counts for this review only. */
    class Confirming(
        val review: OnlineAlbumArtworkReview,
        val accepted: Set<OnlineAlbumArtworkAcknowledgement> = emptySet()
    ) : OnlineAlbumArtworkSaveStatus() {
        val canConfirm: Boolean get() = accepted.containsAll(review.required)
    }

    data object Saving : OnlineAlbumArtworkSaveStatus()

    /** Committed. The library shows it, offline too. */
    data class Saved(val side: AlbumArtworkSide) : OnlineAlbumArtworkSaveStatus()

    /** Nothing was saved, and what was there before is unchanged. */
    data class NotSaved(val problem: OnlineAlbumArtworkAssignmentProblem) : OnlineAlbumArtworkSaveStatus()
}

/** Everything the interface shows for one open search. */
internal data class OnlineAlbumArtworkWorkflowState(
    val target: OnlineAlbumArtworkSearchTarget,
    /** The side the user asked to find artwork for; it is the one saved, whatever the image shows. */
    val side: AlbumArtworkSide,
    val session: OnlineAlbumArtworkSearchState,
    val image: OnlineAlbumArtworkImageStatus,
    val save: OnlineAlbumArtworkSaveStatus,
    val embed: AlbumArtworkEmbedStatus = AlbumArtworkEmbedStatus.Idle
) {
    val isSaving: Boolean get() = save is OnlineAlbumArtworkSaveStatus.Saving
    val isEmbedding: Boolean get() = embed is AlbumArtworkEmbedStatus.Embedding

    /** The image is being used, so nothing else can be started. */
    val isBusy: Boolean get() = isSaving || isEmbedding

    /** Only an image that is on screen, and still held by the session, can be saved. */
    val canReview: Boolean
        get() = image is OnlineAlbumArtworkImageStatus.Shown &&
            session.selection?.preview is OnlineAlbumArtworkPreviewStatus.Ready &&
            (save is OnlineAlbumArtworkSaveStatus.Idle || save is OnlineAlbumArtworkSaveStatus.NotSaved) &&
            (embed is AlbumArtworkEmbedStatus.Idle || embed is AlbumArtworkEmbedStatus.NotEmbedded)

    /** Embedding is offered for the side searched for, under the same conditions as saving. */
    val canReviewEmbedding: Boolean get() = canReview

    /** The chosen image may be downloaded again, because its preview did not arrive or is gone. */
    val canDownloadAgain: Boolean
        get() = when (session.selection?.preview) {
            OnlineAlbumArtworkPreviewStatus.Cancelled,
            OnlineAlbumArtworkPreviewStatus.Expired,
            is OnlineAlbumArtworkPreviewStatus.Failed -> !isBusy
            // Used up by a save that failed or by an embedding: another use needs another download.
            OnlineAlbumArtworkPreviewStatus.Claimed -> save is OnlineAlbumArtworkSaveStatus.NotSaved ||
                embed is AlbumArtworkEmbedStatus.NotEmbedded || embed is AlbumArtworkEmbedStatus.Finished
            else -> false
        }
}
