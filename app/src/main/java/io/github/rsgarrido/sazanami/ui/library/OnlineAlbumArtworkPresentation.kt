package io.github.rsgarrido.sazanami.ui.library

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkUnavailability
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkWithholding
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAcknowledgement
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAssignmentProblem
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingAcknowledgement
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingOutcome
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingProblem
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingTrack
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkTrackObstacle
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkPreviewStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseArtworkStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseSearchStatus
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkEmbedStatus
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkImageStatus
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkSaveStatus
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkWorkflowState
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRelease
import java.util.Locale

// Pure presentation rules for the online album artwork interface. Every message is a fixed,
// localized resource; provider text (titles, names, comments) is shown only as data in its own
// place, and nothing here reads addresses, bodies or exception messages.

/** Where system Back leads from what is on screen. */
internal enum class OnlineAlbumArtworkBack {
    /** A save is never interrupted by Back (closing explicitly cancels it), nor are music files being changed. */
    STAY,
    TO_ARTWORK,
    TO_RELEASES,
    CLOSE
}

internal fun onlineAlbumArtworkBack(state: OnlineAlbumArtworkWorkflowState): OnlineAlbumArtworkBack = when {
    state.isBusy -> OnlineAlbumArtworkBack.STAY
    state.save is OnlineAlbumArtworkSaveStatus.Saved -> OnlineAlbumArtworkBack.CLOSE
    state.session.selection != null -> OnlineAlbumArtworkBack.TO_ARTWORK
    state.session.selectedRelease != null -> OnlineAlbumArtworkBack.TO_RELEASES
    else -> OnlineAlbumArtworkBack.CLOSE
}

/** The status line of the release search. */
internal fun releaseSearchMessage(status: OnlineReleaseSearchStatus): ArtistPictureMessage = when (status) {
    OnlineReleaseSearchStatus.Idle -> ArtistPictureMessage.text(R.string.online_album_artwork_idle)
    OnlineReleaseSearchStatus.Searching -> ArtistPictureMessage.text(R.string.online_album_artwork_searching)
    is OnlineReleaseSearchStatus.Results ->
        ArtistPictureMessage.count(R.plurals.online_album_artwork_results, status.candidates.size)
    is OnlineReleaseSearchStatus.NoResults -> ArtistPictureMessage.text(R.string.online_album_artwork_no_results)
    OnlineReleaseSearchStatus.Cancelled -> ArtistPictureMessage.text(R.string.online_artist_picture_cancelled)
    is OnlineReleaseSearchStatus.InvalidQuery -> ArtistPictureMessage.text(releaseQueryProblemRes(status.problem), error = true)
    OnlineReleaseSearchStatus.NotAuthorized -> ArtistPictureMessage.text(R.string.online_album_artwork_not_authorized, error = true)
    is OnlineReleaseSearchStatus.Failed -> albumArtworkFailureMessage(status.failure)
}

/** Secondary notes about the results: more releases match than are shown, or some were unreadable. */
internal fun releaseSearchNotes(status: OnlineReleaseSearchStatus): List<Int> = buildList {
    if (status is OnlineReleaseSearchStatus.Results && (status.truncated || (status.totalCount ?: 0) > status.candidates.size)) {
        add(R.string.online_album_artwork_truncated)
    }
    val skipped = when (status) {
        is OnlineReleaseSearchStatus.Results -> status.skippedRecords
        is OnlineReleaseSearchStatus.NoResults -> status.skippedRecords
        else -> 0
    }
    if (skipped > 0) add(R.string.online_artist_picture_skipped)
}

@StringRes
internal fun releaseQueryProblemRes(problem: OnlineCatalogQueryProblem): Int = when (problem) {
    OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT -> R.string.online_album_artwork_problem_title
    OnlineCatalogQueryProblem.TEXT_TOO_LONG -> R.string.online_album_artwork_problem_too_long
    OnlineCatalogQueryProblem.INVALID_CHARACTERS -> R.string.online_album_artwork_problem_characters
    else -> R.string.online_artist_picture_problem_other
}

internal fun releaseArtworkMessage(status: OnlineReleaseArtworkStatus): ArtistPictureMessage? = when (status) {
    OnlineReleaseArtworkStatus.None -> null
    OnlineReleaseArtworkStatus.Loading -> ArtistPictureMessage.text(R.string.online_album_artwork_artwork_loading)
    is OnlineReleaseArtworkStatus.Found ->
        ArtistPictureMessage.count(R.plurals.online_album_artwork_artwork_found, status.discovery.candidates.size)
    is OnlineReleaseArtworkStatus.Unavailable -> ArtistPictureMessage.text(artworkUnavailabilityRes(status.discovery.reason))
    OnlineReleaseArtworkStatus.Cancelled -> ArtistPictureMessage.text(R.string.online_album_artwork_artwork_cancelled)
    OnlineReleaseArtworkStatus.NotAuthorized -> ArtistPictureMessage.text(R.string.online_album_artwork_not_authorized, error = true)
    is OnlineReleaseArtworkStatus.Failed -> albumArtworkFailureMessage(status.failure)
}

@StringRes
internal fun artworkUnavailabilityRes(reason: OnlineAlbumArtworkUnavailability): Int = when (reason) {
    OnlineAlbumArtworkUnavailability.RELEASE_NOT_FOUND -> R.string.online_album_artwork_unavailable_release
    OnlineAlbumArtworkUnavailability.RELEASE_REPLACED -> R.string.online_album_artwork_unavailable_replaced
    OnlineAlbumArtworkUnavailability.ARTWORK_WITHDRAWN -> R.string.online_album_artwork_unavailable_withdrawn
    OnlineAlbumArtworkUnavailability.NO_ARTWORK -> R.string.online_album_artwork_unavailable_none
    OnlineAlbumArtworkUnavailability.NOTHING_OFFERED -> R.string.online_album_artwork_unavailable_withheld
}

/** Why listed images are missing from the choice: one line per reason, always in the same order. */
internal fun withheldArtworkNotes(status: OnlineReleaseArtworkStatus): List<ArtistPictureMessage> {
    val withheld = when (status) {
        is OnlineReleaseArtworkStatus.Found -> status.discovery.withheld
        is OnlineReleaseArtworkStatus.Unavailable -> status.discovery.withheld
        else -> emptyMap()
    }
    return OnlineAlbumArtworkWithholding.entries.mapNotNull { reason ->
        withheld[reason]?.takeIf { it > 0 }?.let { ArtistPictureMessage.count(withholdingRes(reason), it) }
    }
}

@PluralsRes
private fun withholdingRes(reason: OnlineAlbumArtworkWithholding): Int = when (reason) {
    OnlineAlbumArtworkWithholding.APPROVAL_PENDING -> R.plurals.online_album_artwork_withheld_pending
    OnlineAlbumArtworkWithholding.APPROVAL_UNKNOWN -> R.plurals.online_album_artwork_withheld_unknown
    OnlineAlbumArtworkWithholding.NO_SUPPORTED_SIZE -> R.plurals.online_album_artwork_withheld_size
}

/** The artwork lookup did not finish and may be asked for again, by the user. */
internal fun releaseArtworkCanRetry(status: OnlineReleaseArtworkStatus): Boolean =
    status is OnlineReleaseArtworkStatus.Cancelled || status is OnlineReleaseArtworkStatus.Failed

/** What is happening to the chosen image's preview; null once it is on screen. */
internal fun albumArtworkPreviewMessage(state: OnlineAlbumArtworkWorkflowState): ArtistPictureMessage? =
    when (val preview = state.session.selection?.preview) {
        null, OnlineAlbumArtworkPreviewStatus.Claimed -> null
        OnlineAlbumArtworkPreviewStatus.Loading -> ArtistPictureMessage.text(R.string.online_artist_picture_preview_loading)
        is OnlineAlbumArtworkPreviewStatus.Ready -> when (state.image) {
            is OnlineAlbumArtworkImageStatus.Shown -> null
            OnlineAlbumArtworkImageStatus.Unreadable ->
                ArtistPictureMessage.text(R.string.online_album_artwork_preview_unreadable, error = true)
            OnlineAlbumArtworkImageStatus.None,
            OnlineAlbumArtworkImageStatus.Decoding -> ArtistPictureMessage.text(R.string.online_album_artwork_preview_decoding)
        }
        is OnlineAlbumArtworkPreviewStatus.Rejected ->
            ArtistPictureMessage.text(R.string.online_album_artwork_preview_rejected, error = true)
        OnlineAlbumArtworkPreviewStatus.NotFound ->
            ArtistPictureMessage.text(R.string.online_album_artwork_preview_not_found, error = true)
        OnlineAlbumArtworkPreviewStatus.Expired -> ArtistPictureMessage.text(R.string.online_album_artwork_preview_expired, error = true)
        OnlineAlbumArtworkPreviewStatus.Cancelled -> ArtistPictureMessage.text(R.string.online_artist_picture_preview_cancelled)
        OnlineAlbumArtworkPreviewStatus.NotAuthorized ->
            ArtistPictureMessage.text(R.string.online_album_artwork_not_authorized, error = true)
        is OnlineAlbumArtworkPreviewStatus.Failed -> albumArtworkFailureMessage(preview.failure)
    }

/** Whether the preview is still on its way to the screen. */
internal fun albumArtworkPreviewIsBusy(state: OnlineAlbumArtworkWorkflowState): Boolean = when (state.session.selection?.preview) {
    OnlineAlbumArtworkPreviewStatus.Loading -> true
    is OnlineAlbumArtworkPreviewStatus.Ready ->
        state.image is OnlineAlbumArtworkImageStatus.None || state.image is OnlineAlbumArtworkImageStatus.Decoding
    else -> false
}

internal fun albumArtworkSaveMessage(save: OnlineAlbumArtworkSaveStatus): ArtistPictureMessage? = when (save) {
    OnlineAlbumArtworkSaveStatus.Idle, is OnlineAlbumArtworkSaveStatus.Confirming -> null
    OnlineAlbumArtworkSaveStatus.Reviewing -> ArtistPictureMessage.text(R.string.online_album_artwork_reviewing)
    OnlineAlbumArtworkSaveStatus.Saving -> ArtistPictureMessage.text(R.string.album_artwork_saving)
    is OnlineAlbumArtworkSaveStatus.Saved -> ArtistPictureMessage.text(
        if (save.side == AlbumArtworkSide.FRONT) R.string.online_album_artwork_saved_front else R.string.online_album_artwork_saved_back
    )
    is OnlineAlbumArtworkSaveStatus.NotSaved -> ArtistPictureMessage.text(albumArtworkNotSavedRes(save.problem), error = true)
}

@StringRes
internal fun albumArtworkNotSavedRes(problem: OnlineAlbumArtworkAssignmentProblem): Int = when (problem) {
    OnlineAlbumArtworkAssignmentProblem.SOURCE_NOT_AVAILABLE -> R.string.online_album_artwork_not_saved_source
    OnlineAlbumArtworkAssignmentProblem.NOT_AUTHORIZED -> R.string.online_album_artwork_not_saved_not_authorized
    OnlineAlbumArtworkAssignmentProblem.PREVIEW_UNAVAILABLE -> R.string.online_album_artwork_not_saved_preview
    OnlineAlbumArtworkAssignmentProblem.PREVIEW_ALTERED -> R.string.online_album_artwork_not_saved_altered
    OnlineAlbumArtworkAssignmentProblem.PROVENANCE_UNUSABLE -> R.string.online_album_artwork_not_saved_provenance
    OnlineAlbumArtworkAssignmentProblem.IMAGE_NOT_IMPORTED -> R.string.online_album_artwork_not_saved_image
    OnlineAlbumArtworkAssignmentProblem.ALBUM_CHANGED -> R.string.online_album_artwork_not_saved_album
    OnlineAlbumArtworkAssignmentProblem.EXISTING_ARTWORK_CHANGED -> R.string.online_album_artwork_not_saved_changed
    OnlineAlbumArtworkAssignmentProblem.REPLACED_CONCURRENTLY -> R.string.online_album_artwork_not_saved_concurrent
    OnlineAlbumArtworkAssignmentProblem.BACKUP_RESTORED -> R.string.online_album_artwork_not_saved_restored
    OnlineAlbumArtworkAssignmentProblem.STALE_REVIEW -> R.string.online_album_artwork_not_saved_stale
    OnlineAlbumArtworkAssignmentProblem.SAVE_IN_PROGRESS -> R.string.online_album_artwork_not_saved_busy
    OnlineAlbumArtworkAssignmentProblem.CANCELLED -> R.string.online_album_artwork_not_saved_cancelled
    OnlineAlbumArtworkAssignmentProblem.STORAGE_FAILED -> R.string.online_album_artwork_not_saved_storage
}

/** What the user accepts by ticking [acknowledgement], in full: nothing is accepted by implication. */
@StringRes
internal fun albumArtworkAcknowledgementRes(acknowledgement: OnlineAlbumArtworkAcknowledgement, side: AlbumArtworkSide): Int {
    val front = side == AlbumArtworkSide.FRONT
    return when (acknowledgement) {
        OnlineAlbumArtworkAcknowledgement.REPLACES_SAVED_ARTWORK ->
            if (front) R.string.online_album_artwork_accept_replace_front else R.string.online_album_artwork_accept_replace_back
        OnlineAlbumArtworkAcknowledgement.REPLACES_ANOTHER_ALBUMS_ARTWORK -> R.string.online_album_artwork_accept_occupant
        OnlineAlbumArtworkAcknowledgement.SIDE_NOT_REPORTED ->
            if (front) R.string.online_album_artwork_accept_side_front else R.string.online_album_artwork_accept_side_back
    }
}

// --- Embedding in music files --------------------------------------------------------------------------

/** What is happening to the album's music files; null when there is nothing to say. */
internal fun albumArtworkEmbedMessage(embed: OnlineAlbumArtworkEmbedStatus): ArtistPictureMessage? = when (embed) {
    OnlineAlbumArtworkEmbedStatus.Idle, is OnlineAlbumArtworkEmbedStatus.Confirming -> null
    OnlineAlbumArtworkEmbedStatus.Reviewing -> ArtistPictureMessage.text(R.string.online_album_artwork_embed_reviewing)
    is OnlineAlbumArtworkEmbedStatus.AwaitingAccess -> ArtistPictureMessage.text(R.string.online_album_artwork_embed_awaiting_access)
    // The progress has two numbers; see [albumArtworkEmbedProgress].
    is OnlineAlbumArtworkEmbedStatus.Embedding ->
        if (embed.stopping) ArtistPictureMessage.text(R.string.online_album_artwork_embed_stopping) else null
    is OnlineAlbumArtworkEmbedStatus.Finished ->
        embed.outcome.endedBy.let { endedBy ->
            ArtistPictureMessage.text(
                albumArtworkEmbedFinishedRes(endedBy),
                error = endedBy != null && endedBy != OnlineAlbumArtworkEmbeddingProblem.CANCELLED
            )
        }
    is OnlineAlbumArtworkEmbedStatus.NotEmbedded -> ArtistPictureMessage.text(albumArtworkNotEmbeddedRes(embed.problem), error = true)
}

/** The running progress, unless it is being stopped. */
internal fun albumArtworkEmbedProgress(embed: OnlineAlbumArtworkEmbedStatus): OnlineAlbumArtworkEmbedStatus.Embedding? =
    (embed as? OnlineAlbumArtworkEmbedStatus.Embedding)?.takeUnless { it.stopping }

internal fun albumArtworkEmbedIsBusy(embed: OnlineAlbumArtworkEmbedStatus): Boolean =
    embed is OnlineAlbumArtworkEmbedStatus.Reviewing || embed is OnlineAlbumArtworkEmbedStatus.AwaitingAccess ||
        embed is OnlineAlbumArtworkEmbedStatus.Embedding

@StringRes
private fun albumArtworkEmbedFinishedRes(endedBy: OnlineAlbumArtworkEmbeddingProblem?): Int = when (endedBy) {
    null -> R.string.online_album_artwork_embed_finished
    OnlineAlbumArtworkEmbeddingProblem.CANCELLED -> R.string.online_album_artwork_embed_finished_stopped
    OnlineAlbumArtworkEmbeddingProblem.NOT_AUTHORIZED -> R.string.online_album_artwork_embed_finished_not_authorized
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
    outcome: OnlineAlbumArtworkEmbeddingOutcome.Finished,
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

/** Why no music file was changed; every message says so. */
@StringRes
internal fun albumArtworkNotEmbeddedRes(problem: OnlineAlbumArtworkEmbeddingProblem): Int = when (problem) {
    OnlineAlbumArtworkEmbeddingProblem.SOURCE_NOT_AVAILABLE -> R.string.online_album_artwork_embed_problem_source
    OnlineAlbumArtworkEmbeddingProblem.NOT_AUTHORIZED -> R.string.online_album_artwork_embed_problem_not_authorized
    OnlineAlbumArtworkEmbeddingProblem.PREVIEW_UNAVAILABLE -> R.string.online_album_artwork_embed_problem_preview
    OnlineAlbumArtworkEmbeddingProblem.PREVIEW_ALTERED -> R.string.online_album_artwork_embed_problem_altered
    OnlineAlbumArtworkEmbeddingProblem.IMAGE_FORMAT_UNSUPPORTED -> R.string.online_album_artwork_embed_problem_format
    OnlineAlbumArtworkEmbeddingProblem.ALBUM_CHANGED -> R.string.online_album_artwork_embed_problem_album
    OnlineAlbumArtworkEmbeddingProblem.NO_TRACKS_CHOSEN -> R.string.online_album_artwork_embed_problem_no_tracks
    OnlineAlbumArtworkEmbeddingProblem.ACCESS_DENIED -> R.string.online_album_artwork_embed_problem_access
    OnlineAlbumArtworkEmbeddingProblem.STALE_REVIEW -> R.string.online_album_artwork_embed_problem_stale
    OnlineAlbumArtworkEmbeddingProblem.IN_PROGRESS -> R.string.online_album_artwork_embed_problem_busy
    OnlineAlbumArtworkEmbeddingProblem.CANCELLED -> R.string.online_album_artwork_embed_problem_cancelled
    OnlineAlbumArtworkEmbeddingProblem.FAILED -> R.string.online_album_artwork_embed_problem_failed
}

@StringRes
internal fun albumArtworkEmbeddingAcknowledgementRes(
    acknowledgement: OnlineAlbumArtworkEmbeddingAcknowledgement,
    side: AlbumArtworkSide
): Int =
    when (acknowledgement) {
        OnlineAlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_FRONT -> R.string.online_album_artwork_embed_accept_replace
        OnlineAlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_BACK -> R.string.online_album_artwork_embed_accept_replace_back
        OnlineAlbumArtworkEmbeddingAcknowledgement.SIDE_NOT_REPORTED ->
            if (side == AlbumArtworkSide.FRONT) R.string.online_album_artwork_embed_accept_side
            else R.string.online_album_artwork_embed_accept_side_back
        OnlineAlbumArtworkEmbeddingAcknowledgement.SYNTHETIC_BECOMES_PART_OF_FILES ->
            R.string.online_album_artwork_embed_accept_synthetic
    }

/** What is known about a track's file when embedding a cover for [side], after its format. */
@StringRes
internal fun albumArtworkEmbeddingTrackRes(track: OnlineAlbumArtworkEmbeddingTrack, side: AlbumArtworkSide): Int = when (track.obstacle) {
    null -> when (side) {
        AlbumArtworkSide.FRONT ->
            if (track.hasFrontCover) R.string.online_album_artwork_embed_track_front else R.string.online_album_artwork_embed_track_no_front
        AlbumArtworkSide.BACK ->
            if (track.hasBackCover) R.string.online_album_artwork_embed_track_back else R.string.online_album_artwork_embed_track_no_back
    }
    OnlineAlbumArtworkTrackObstacle.UNSUPPORTED_FORMAT -> R.string.online_album_artwork_embed_track_unsupported
    OnlineAlbumArtworkTrackObstacle.MISSING -> R.string.online_album_artwork_embed_track_missing
    OnlineAlbumArtworkTrackObstacle.UNREADABLE -> R.string.online_album_artwork_embed_track_unreadable
    OnlineAlbumArtworkTrackObstacle.RECOVERY_PENDING -> R.string.online_album_artwork_embed_track_recovery
    OnlineAlbumArtworkTrackObstacle.NO_FRONT_COVER -> R.string.online_album_artwork_embed_track_needs_front
    OnlineAlbumArtworkTrackObstacle.AMBIGUOUS_FRONT_COVER -> R.string.online_album_artwork_embed_track_ambiguous
}

/** Null means something unexpected went wrong locally. */
internal fun albumArtworkFailureMessage(failure: OnlineCatalogFailure?): ArtistPictureMessage = when (failure?.reason) {
    null -> ArtistPictureMessage.text(R.string.online_artist_picture_internal_failure, error = true)
    OnlineCatalogFailureReason.INVALID_REQUEST -> ArtistPictureMessage.text(R.string.online_album_artwork_provider_rejected, error = true)
    OnlineCatalogFailureReason.NOT_AUTHORIZED,
    OnlineCatalogFailureReason.AUTHORIZATION_REVOKED ->
        ArtistPictureMessage.text(R.string.online_album_artwork_not_authorized, error = true)
    OnlineCatalogFailureReason.OFFLINE -> ArtistPictureMessage.text(R.string.online_artist_picture_offline, error = true)
    OnlineCatalogFailureReason.NETWORK_RESTRICTED -> ArtistPictureMessage.text(R.string.online_artist_picture_metered, error = true)
    OnlineCatalogFailureReason.RATE_LIMITED,
    OnlineCatalogFailureReason.PROVIDER_COOLDOWN -> {
        val minutes = failure?.retryAfter?.delayMillis?.let { ((it + 59_999L) / 60_000L).coerceIn(1L, 60L).toInt() }
        if (minutes == null) {
            ArtistPictureMessage.text(R.string.online_artist_picture_cooldown, error = true)
        } else {
            ArtistPictureMessage.count(R.plurals.online_artist_picture_cooldown_minutes, minutes, error = true)
        }
    }
    OnlineCatalogFailureReason.CONNECTION_FAILED,
    OnlineCatalogFailureReason.PROVIDER_UNAVAILABLE ->
        ArtistPictureMessage.text(R.string.online_artist_picture_provider_failure, error = true)
    OnlineCatalogFailureReason.MALFORMED_RESPONSE,
    OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE ->
        ArtistPictureMessage.text(R.string.online_artist_picture_response_failure, error = true)
    OnlineCatalogFailureReason.STORAGE_LIMIT -> ArtistPictureMessage.text(R.string.online_artist_picture_storage_limit, error = true)
}

/** How many of each medium a release has, e.g. two CDs and a DVD. */
internal data class ReleaseMediaGroup(val format: String, val count: Int)

/**
 * What tells one edition from another, exactly as far as it is stated: nothing is filled in, and
 * an edition without details says so rather than looking like another one.
 */
internal data class ReleaseEditionDetails(
    val artist: String?,
    val edition: String?,
    /** As stated, possibly only a year. */
    val date: String?,
    val country: String?,
    val status: String?,
    /** Each as "name catalog number", with whichever part is stated. */
    val labels: List<String>,
    val barcode: String?,
    val media: List<ReleaseMediaGroup>,
    /** Stated only when [media] does not already account for every medium. */
    val mediaCount: Int?,
    val trackCount: Int?
) {
    /** Whether anything besides the title and artist is known. */
    val isBare: Boolean
        get() = edition == null && date == null && country == null && status == null && labels.isEmpty() &&
            barcode == null && media.isEmpty() && mediaCount == null && trackCount == null
}

internal fun releaseEditionDetails(release: MusicBrainzRelease): ReleaseEditionDetails {
    val formats = release.media.map { it.format?.trim()?.takeIf(String::isNotEmpty) }
    val known = formats.filterNotNull()
    val complete = known.isNotEmpty() && known.size == formats.size &&
        (release.mediaCount == null || release.mediaCount == formats.size)
    return ReleaseEditionDetails(
        artist = release.artistCredit?.takeIf(String::isNotBlank),
        edition = release.disambiguation?.takeIf(String::isNotBlank),
        date = release.date?.takeIf(String::isNotBlank),
        country = release.country?.takeIf(String::isNotBlank),
        status = release.status?.takeIf(String::isNotBlank),
        labels = release.labels.mapNotNull { label ->
            listOfNotNull(label.name, label.catalogNumber).filter(String::isNotBlank).joinToString(" ").takeIf(String::isNotEmpty)
        }.distinct(),
        barcode = release.barcode?.takeIf(String::isNotBlank),
        media = known.groupingBy { it }.eachCount().map { (format, count) -> ReleaseMediaGroup(format, if (complete) count else 1) },
        mediaCount = if (complete) null else release.mediaCount ?: formats.size.takeIf { it > 0 },
        trackCount = release.trackCount
    )
}

/** MusicBrainz's own codes for areas that are not countries. */
@StringRes
internal fun releaseAreaRes(code: String): Int? = when (code.uppercase(Locale.ROOT)) {
    "XW" -> R.string.online_album_artwork_country_worldwide
    "XE" -> R.string.online_album_artwork_country_europe
    else -> null
}

/** The country's name in the app's language; a code without a name is shown as stated. */
internal fun releaseCountryName(code: String, locale: Locale): String =
    Locale("", code.uppercase(Locale.ROOT)).getDisplayCountry(locale).takeIf(String::isNotBlank) ?: code

/** Common statuses get a localized name; any other is shown as stated. */
@StringRes
internal fun releaseStatusRes(status: String): Int? = when (status.lowercase(Locale.ROOT)) {
    "official" -> R.string.online_album_artwork_status_official
    "promotion" -> R.string.online_album_artwork_status_promotion
    "bootleg" -> R.string.online_album_artwork_status_bootleg
    "pseudo-release" -> R.string.online_album_artwork_status_pseudo
    else -> null
}
