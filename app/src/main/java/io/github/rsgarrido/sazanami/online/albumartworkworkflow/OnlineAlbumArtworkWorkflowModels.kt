package io.github.rsgarrido.sazanami.online.albumartworkworkflow

import androidx.compose.ui.graphics.ImageBitmap
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAcknowledgement
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAssignmentProblem
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkReview
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingAcknowledgement
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingOutcome
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingProblem
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingReview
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

/** The user's decision to embed the shown preview in the album's music files. Separate from saving it. */
internal sealed class OnlineAlbumArtworkEmbedStatus {
    data object Idle : OnlineAlbumArtworkEmbedStatus()

    /** Reading the album's files. */
    data object Reviewing : OnlineAlbumArtworkEmbedStatus()

    /** Asking which tracks of exactly [review] to change. What was [accepted] counts for this review only. */
    class Confirming(
        val review: OnlineAlbumArtworkEmbeddingReview,
        /** The keys of the chosen tracks. */
        val chosen: Set<String>,
        val accepted: Set<OnlineAlbumArtworkEmbeddingAcknowledgement> = emptySet()
    ) : OnlineAlbumArtworkEmbedStatus() {
        val required: Set<OnlineAlbumArtworkEmbeddingAcknowledgement> = review.required(chosen)
        val canConfirm: Boolean get() = chosen.isNotEmpty() && accepted.containsAll(required)
    }

    /** Confirmed; Android is asking the user to let the app change these files. Nothing is written yet. */
    class AwaitingAccess internal constructor(
        val access: OnlineAlbumArtworkFileAccess,
        internal val confirmed: Confirming
    ) : OnlineAlbumArtworkEmbedStatus()

    /** Files are being changed one by one. When [stopping], the current one is still settled first. */
    data class Embedding(val done: Int, val total: Int, val stopping: Boolean = false) : OnlineAlbumArtworkEmbedStatus()

    /** At least one file was processed; each has its own result. */
    class Finished(val outcome: OnlineAlbumArtworkEmbeddingOutcome.Finished) : OnlineAlbumArtworkEmbedStatus()

    /** No music file was changed. */
    data class NotEmbedded(val problem: OnlineAlbumArtworkEmbeddingProblem) : OnlineAlbumArtworkEmbedStatus()
}

/**
 * What became of an album's music files when the search closed, by itself or not, before the user
 * could see it. Local results only: no preview, review or authorization is kept with them. Held in
 * memory until the user dismisses it, and never recorded.
 */
internal class OnlineAlbumArtworkClosedEmbedding(
    val albumTitle: String,
    val albumArtist: String,
    /** [OnlineAlbumArtworkEmbedStatus.Finished] or [OnlineAlbumArtworkEmbedStatus.NotEmbedded]. */
    val status: OnlineAlbumArtworkEmbedStatus
)

/** The files a confirmed embedding needs write access to; [id] identifies the request for its answer. */
internal class OnlineAlbumArtworkFileAccess internal constructor(val id: Long, val songs: List<Song>)

/** Everything the interface shows for one open search. */
internal data class OnlineAlbumArtworkWorkflowState(
    val target: OnlineAlbumArtworkSearchTarget,
    /** The side the user asked to find artwork for; it is the one saved, whatever the image shows. */
    val side: AlbumArtworkSide,
    val session: OnlineAlbumArtworkSearchState,
    val image: OnlineAlbumArtworkImageStatus,
    val save: OnlineAlbumArtworkSaveStatus,
    val embed: OnlineAlbumArtworkEmbedStatus = OnlineAlbumArtworkEmbedStatus.Idle
) {
    val isSaving: Boolean get() = save is OnlineAlbumArtworkSaveStatus.Saving
    val isEmbedding: Boolean get() = embed is OnlineAlbumArtworkEmbedStatus.Embedding

    /** The image is being used, so nothing else can be started. */
    val isBusy: Boolean get() = isSaving || isEmbedding

    /** Only an image that is on screen, and still held by the session, can be saved. */
    val canReview: Boolean
        get() = image is OnlineAlbumArtworkImageStatus.Shown &&
            session.selection?.preview is OnlineAlbumArtworkPreviewStatus.Ready &&
            (save is OnlineAlbumArtworkSaveStatus.Idle || save is OnlineAlbumArtworkSaveStatus.NotSaved) &&
            (embed is OnlineAlbumArtworkEmbedStatus.Idle || embed is OnlineAlbumArtworkEmbedStatus.NotEmbedded)

    /** Embedding is offered for front covers only, under the same conditions as saving. */
    val canReviewEmbedding: Boolean get() = side == AlbumArtworkSide.FRONT && canReview

    /** The chosen image may be downloaded again, because its preview did not arrive or is gone. */
    val canDownloadAgain: Boolean
        get() = when (session.selection?.preview) {
            OnlineAlbumArtworkPreviewStatus.Cancelled,
            OnlineAlbumArtworkPreviewStatus.Expired,
            is OnlineAlbumArtworkPreviewStatus.Failed -> !isBusy
            // Used up by a save that failed or by an embedding: another use needs another download.
            OnlineAlbumArtworkPreviewStatus.Claimed -> save is OnlineAlbumArtworkSaveStatus.NotSaved ||
                embed is OnlineAlbumArtworkEmbedStatus.NotEmbedded || embed is OnlineAlbumArtworkEmbedStatus.Finished
            else -> false
        }
}
