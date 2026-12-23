package io.github.rsgarrido.sazanami.ui.library

import androidx.annotation.StringRes
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbedStatus
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingAcknowledgement
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingOutcome
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingProblem
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingTrack
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkTrackObstacle
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkEmbeddingState
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkImageProblem
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkImageStatus
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult

// Pure presentation rules for embedding album artwork in music files, for images from the device
// and from online sources alike. Every message is a fixed, localized resource.

/** What is happening to the album's music files; null when there is nothing to say. */
internal fun albumArtworkEmbedMessage(embed: AlbumArtworkEmbedStatus): ArtistPictureMessage? = when (embed) {
    AlbumArtworkEmbedStatus.Idle, is AlbumArtworkEmbedStatus.Confirming -> null
    AlbumArtworkEmbedStatus.Reviewing -> ArtistPictureMessage.text(R.string.online_album_artwork_embed_reviewing)
    is AlbumArtworkEmbedStatus.AwaitingAccess -> ArtistPictureMessage.text(R.string.online_album_artwork_embed_awaiting_access)
    // The progress has two numbers; see [albumArtworkEmbedProgress].
    is AlbumArtworkEmbedStatus.Embedding ->
        if (embed.stopping) ArtistPictureMessage.text(R.string.online_album_artwork_embed_stopping) else null
    is AlbumArtworkEmbedStatus.Finished ->
        embed.outcome.endedBy.let { endedBy ->
            ArtistPictureMessage.text(
                albumArtworkEmbedFinishedRes(endedBy),
                error = endedBy != null && endedBy != AlbumArtworkEmbeddingProblem.CANCELLED
            )
        }
    is AlbumArtworkEmbedStatus.NotEmbedded -> ArtistPictureMessage.text(albumArtworkNotEmbeddedRes(embed.problem), error = true)
}

/** The running progress, unless it is being stopped. */
internal fun albumArtworkEmbedProgress(embed: AlbumArtworkEmbedStatus): AlbumArtworkEmbedStatus.Embedding? =
    (embed as? AlbumArtworkEmbedStatus.Embedding)?.takeUnless { it.stopping }

internal fun albumArtworkEmbedIsBusy(embed: AlbumArtworkEmbedStatus): Boolean =
    embed is AlbumArtworkEmbedStatus.Reviewing || embed is AlbumArtworkEmbedStatus.AwaitingAccess ||
        embed is AlbumArtworkEmbedStatus.Embedding

@StringRes
private fun albumArtworkEmbedFinishedRes(endedBy: AlbumArtworkEmbeddingProblem?): Int = when (endedBy) {
    null -> R.string.online_album_artwork_embed_finished
    AlbumArtworkEmbeddingProblem.CANCELLED -> R.string.online_album_artwork_embed_finished_stopped
    AlbumArtworkEmbeddingProblem.NOT_AUTHORIZED -> R.string.online_album_artwork_embed_finished_not_authorized
    else -> R.string.online_album_artwork_embed_finished_early
}

/** One line of a finished embedding: how many files ended this way and, where listed, which. */
internal data class AlbumArtworkEmbedResultLine(
    @StringRes val res: Int,
    val count: Int,
    val titles: List<String>,
    val error: Boolean
)

/** Every result that occurred, always in the same order. Successful tracks are only counted, unless [nameAll]. */
internal fun albumArtworkEmbedResultLines(
    outcome: AlbumArtworkEmbeddingOutcome.Finished,
    nameAll: Boolean = false
): List<AlbumArtworkEmbedResultLine> =
    FrontArtworkEmbedResult.entries.mapNotNull { result ->
        val tracks = outcome.results.filter { it.result == result }
        if (tracks.isEmpty()) return@mapNotNull null
        val fine = result == FrontArtworkEmbedResult.WRITTEN || result == FrontArtworkEmbedResult.UNCHANGED
        AlbumArtworkEmbedResultLine(
            res = albumArtworkEmbedResultRes(result),
            count = tracks.size,
            titles = if (fine && !nameAll) emptyList() else tracks.map { it.track.song.title },
            error = !fine && result != FrontArtworkEmbedResult.CANCELLED
        )
    }

@StringRes
internal fun albumArtworkEmbedResultRes(result: FrontArtworkEmbedResult): Int = when (result) {
    FrontArtworkEmbedResult.WRITTEN -> R.string.online_album_artwork_embed_result_written
    FrontArtworkEmbedResult.UNCHANGED -> R.string.online_album_artwork_embed_result_unchanged
    FrontArtworkEmbedResult.MISSING -> R.string.online_album_artwork_embed_result_missing
    FrontArtworkEmbedResult.FILE_CHANGED -> R.string.online_album_artwork_embed_result_changed
    FrontArtworkEmbedResult.UNSUPPORTED_FORMAT -> R.string.online_album_artwork_embed_result_unsupported
    FrontArtworkEmbedResult.AMBIGUOUS_FRONT_COVER -> R.string.online_album_artwork_embed_result_ambiguous
    FrontArtworkEmbedResult.UNREADABLE_PICTURE -> R.string.online_album_artwork_embed_result_picture_unreadable
    FrontArtworkEmbedResult.NO_FRONT_COVER -> R.string.online_album_artwork_embed_result_needs_front
    FrontArtworkEmbedResult.NOT_VERIFIED -> R.string.online_album_artwork_embed_result_not_verified
    FrontArtworkEmbedResult.PLAYBACK_CONFLICT -> R.string.online_album_artwork_embed_result_in_use
    FrontArtworkEmbedResult.PERMISSION_DENIED -> R.string.online_album_artwork_embed_result_permission
    FrontArtworkEmbedResult.RECOVERY_PENDING -> R.string.online_album_artwork_embed_result_recovery_pending
    FrontArtworkEmbedResult.CANCELLED -> R.string.online_album_artwork_embed_result_cancelled
    FrontArtworkEmbedResult.WRITE_FAILED -> R.string.online_album_artwork_embed_result_write_failed
    FrontArtworkEmbedResult.RESTORED -> R.string.online_album_artwork_embed_result_restored
    FrontArtworkEmbedResult.RECOVERY_REQUIRED -> R.string.online_album_artwork_embed_result_recovery_required
}

/** Why an image found online was not embedded: no music file was changed, and every message says so. */
@StringRes
internal fun albumArtworkNotEmbeddedRes(problem: AlbumArtworkEmbeddingProblem): Int = when (problem) {
    AlbumArtworkEmbeddingProblem.SOURCE_NOT_AVAILABLE -> R.string.online_album_artwork_embed_problem_source
    AlbumArtworkEmbeddingProblem.NOT_AUTHORIZED -> R.string.online_album_artwork_embed_problem_not_authorized
    AlbumArtworkEmbeddingProblem.PREVIEW_UNAVAILABLE -> R.string.online_album_artwork_embed_problem_preview
    AlbumArtworkEmbeddingProblem.PREVIEW_ALTERED -> R.string.online_album_artwork_embed_problem_altered
    AlbumArtworkEmbeddingProblem.IMAGE_FORMAT_UNSUPPORTED -> R.string.online_album_artwork_embed_problem_format
    AlbumArtworkEmbeddingProblem.ALBUM_CHANGED -> R.string.online_album_artwork_embed_problem_album
    AlbumArtworkEmbeddingProblem.NO_TRACKS_CHOSEN -> R.string.online_album_artwork_embed_problem_no_tracks
    AlbumArtworkEmbeddingProblem.ACCESS_DENIED -> R.string.online_album_artwork_embed_problem_access
    AlbumArtworkEmbeddingProblem.STALE_REVIEW -> R.string.online_album_artwork_embed_problem_stale
    AlbumArtworkEmbeddingProblem.IN_PROGRESS -> R.string.online_album_artwork_embed_problem_busy
    AlbumArtworkEmbeddingProblem.CANCELLED -> R.string.online_album_artwork_embed_problem_cancelled
    AlbumArtworkEmbeddingProblem.FAILED -> R.string.online_album_artwork_embed_problem_failed
}

@StringRes
internal fun albumArtworkEmbeddingAcknowledgementRes(
    acknowledgement: AlbumArtworkEmbeddingAcknowledgement,
    side: AlbumArtworkSide
): Int =
    when (acknowledgement) {
        AlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_FRONT -> R.string.online_album_artwork_embed_accept_replace
        AlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_BACK -> R.string.online_album_artwork_embed_accept_replace_back
        AlbumArtworkEmbeddingAcknowledgement.SIDE_NOT_REPORTED ->
            if (side == AlbumArtworkSide.FRONT) R.string.online_album_artwork_embed_accept_side
            else R.string.online_album_artwork_embed_accept_side_back
        AlbumArtworkEmbeddingAcknowledgement.SYNTHETIC_BECOMES_PART_OF_FILES ->
            R.string.online_album_artwork_embed_accept_synthetic
    }

/** What is known about a track's file when embedding a cover for [side], after its format. */
@StringRes
internal fun albumArtworkEmbeddingTrackRes(track: AlbumArtworkEmbeddingTrack, side: AlbumArtworkSide): Int = when (track.obstacle) {
    null -> when (side) {
        AlbumArtworkSide.FRONT ->
            if (track.hasFrontCover) R.string.online_album_artwork_embed_track_front else R.string.online_album_artwork_embed_track_no_front
        AlbumArtworkSide.BACK ->
            if (track.hasBackCover) R.string.online_album_artwork_embed_track_back else R.string.online_album_artwork_embed_track_no_back
    }
    AlbumArtworkTrackObstacle.UNSUPPORTED_FORMAT -> R.string.online_album_artwork_embed_track_unsupported
    AlbumArtworkTrackObstacle.MISSING -> R.string.online_album_artwork_embed_track_missing
    AlbumArtworkTrackObstacle.UNREADABLE -> R.string.online_album_artwork_embed_track_unreadable
    AlbumArtworkTrackObstacle.RECOVERY_PENDING -> R.string.online_album_artwork_embed_track_recovery
    AlbumArtworkTrackObstacle.NO_FRONT_COVER -> R.string.online_album_artwork_embed_track_needs_front
    AlbumArtworkTrackObstacle.AMBIGUOUS_FRONT_COVER -> R.string.online_album_artwork_embed_track_ambiguous
}

// --- Images from the device ----------------------------------------------------------------------------

/** What is happening to an image chosen on the device, or to the files it is embedded in. */
internal fun localAlbumArtworkEmbedMessage(state: LocalAlbumArtworkEmbeddingState): ArtistPictureMessage? =
    when (val image = state.image) {
        LocalAlbumArtworkImageStatus.Loading -> ArtistPictureMessage.text(R.string.album_artwork_embed_local_checking)
        is LocalAlbumArtworkImageStatus.Refused ->
            ArtistPictureMessage.text(localAlbumArtworkImageProblemRes(image.problem), error = true)
        is LocalAlbumArtworkImageStatus.Ready -> when (val embed = state.embed) {
            is AlbumArtworkEmbedStatus.NotEmbedded ->
                ArtistPictureMessage.text(localAlbumArtworkNotEmbeddedRes(embed.problem), error = true)
            else -> albumArtworkEmbedMessage(embed)
        }
    }

internal fun localAlbumArtworkEmbedIsBusy(state: LocalAlbumArtworkEmbeddingState): Boolean =
    state.image is LocalAlbumArtworkImageStatus.Loading || albumArtworkEmbedIsBusy(state.embed)

/** Why an image cannot be embedded. No music file was changed, and saving it in the app is separate. */
@StringRes
internal fun localAlbumArtworkImageProblemRes(problem: LocalAlbumArtworkImageProblem): Int = when (problem) {
    LocalAlbumArtworkImageProblem.UNREADABLE -> R.string.album_artwork_embed_local_unreadable
    LocalAlbumArtworkImageProblem.TOO_LARGE -> R.string.album_artwork_embed_local_too_large
    LocalAlbumArtworkImageProblem.UNSUPPORTED_FORMAT -> R.string.album_artwork_embed_local_format
    LocalAlbumArtworkImageProblem.INCOMPLETE -> R.string.album_artwork_embed_local_incomplete
}

/** As [albumArtworkNotEmbeddedRes], without what can only happen to an image found online. */
@StringRes
internal fun localAlbumArtworkNotEmbeddedRes(problem: AlbumArtworkEmbeddingProblem): Int = when (problem) {
    AlbumArtworkEmbeddingProblem.SOURCE_NOT_AVAILABLE,
    AlbumArtworkEmbeddingProblem.NOT_AUTHORIZED,
    AlbumArtworkEmbeddingProblem.PREVIEW_UNAVAILABLE,
    AlbumArtworkEmbeddingProblem.PREVIEW_ALTERED -> R.string.online_album_artwork_embed_problem_failed
    else -> albumArtworkNotEmbeddedRes(problem)
}
