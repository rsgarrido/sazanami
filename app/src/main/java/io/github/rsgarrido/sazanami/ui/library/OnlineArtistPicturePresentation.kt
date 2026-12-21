package io.github.rsgarrido.sazanami.ui.library

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.online.artistpictureassignment.ArtistPictureAssignmentProblem
import io.github.rsgarrido.sazanami.online.artistpictureassignment.ExistingArtistPicture
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureUnavailability
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPictureModification
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPicturePreviewStatus
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPictureSaveStatus
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPictureSearchFailure
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPictureSearchFailureKind
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPicturesStatus
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistSearchStatus
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistCandidate
import io.github.rsgarrido.sazanami.ui.lyrics.OnlineLyricsSearchLayout
import java.util.Locale

/**
 * Pure presentation rules for the online artist picture interface. Every message is a fixed,
 * localized resource; provider text (artist names, disambiguation, credits) is shown only as data
 * in its own place, and nothing here reads addresses, bodies or exception messages.
 */
internal data class ArtistPictureMessage(
    @StringRes val res: Int = 0,
    @PluralsRes val plural: Int = 0,
    val quantity: Int = 0,
    val error: Boolean = false
) {
    companion object {
        fun text(@StringRes res: Int, error: Boolean = false) = ArtistPictureMessage(res = res, error = error)
        fun count(@PluralsRes plural: Int, quantity: Int, error: Boolean = false) =
            ArtistPictureMessage(plural = plural, quantity = quantity, error = error)
    }
}

/**
 * The development notice for the pictures or inspection pane: none in the side-by-side layout,
 * where the artists pane beside it already shows the same full notice, so it is never shown
 * twice at once. A single-pane layout shows the detail pane alone, so it keeps the notice.
 */
internal fun detailPaneNoticeRes(developmentNoticeRes: Int?, layout: OnlineLyricsSearchLayout): Int? =
    developmentNoticeRes.takeUnless { layout == OnlineLyricsSearchLayout.EXPANDED }

/** The status line of the artist search, or null when the results speak for themselves. */
internal fun artistSearchMessage(status: ArtistSearchStatus): ArtistPictureMessage? = when (status) {
    ArtistSearchStatus.Idle -> ArtistPictureMessage.text(R.string.online_artist_picture_idle)
    is ArtistSearchStatus.Searching -> ArtistPictureMessage.text(R.string.online_artist_picture_searching)
    is ArtistSearchStatus.Results -> ArtistPictureMessage.count(R.plurals.online_artist_picture_results, status.candidates.size)
    is ArtistSearchStatus.NoResults -> ArtistPictureMessage.text(R.string.online_artist_picture_no_results)
    ArtistSearchStatus.Cancelled -> ArtistPictureMessage.text(R.string.online_artist_picture_cancelled)
    is ArtistSearchStatus.InvalidQuery -> ArtistPictureMessage.text(queryProblemRes(status.problem), error = true)
    ArtistSearchStatus.NotAuthorized -> ArtistPictureMessage.text(R.string.online_artist_picture_not_authorized, error = true)
    is ArtistSearchStatus.Failed -> failureMessage(status.failure)
}

/** Secondary notes about the results: some records unreadable, or more results than shown. */
internal fun artistSearchNotes(status: ArtistSearchStatus): List<Int> = buildList {
    val skipped = when (status) {
        is ArtistSearchStatus.Results -> status.skippedRecords
        is ArtistSearchStatus.NoResults -> status.skippedRecords
        else -> 0
    }
    if (status is ArtistSearchStatus.Results && status.truncated) add(R.string.online_artist_picture_truncated)
    if (skipped > 0) add(R.string.online_artist_picture_skipped)
}

internal fun picturesMessage(status: ArtistPicturesStatus): ArtistPictureMessage? = when (status) {
    ArtistPicturesStatus.None -> null
    ArtistPicturesStatus.Loading -> ArtistPictureMessage.text(R.string.online_artist_picture_pictures_loading)
    is ArtistPicturesStatus.Found -> ArtistPictureMessage.count(R.plurals.online_artist_picture_pictures_found, status.options.size)
    is ArtistPicturesStatus.Unavailable -> ArtistPictureMessage.text(unavailabilityRes(status.reason))
    ArtistPicturesStatus.Cancelled -> ArtistPictureMessage.text(R.string.online_artist_picture_pictures_cancelled)
    ArtistPicturesStatus.NotAuthorized -> ArtistPictureMessage.text(R.string.online_artist_picture_not_authorized, error = true)
    is ArtistPicturesStatus.Failed -> failureMessage(status.failure)
}

internal fun previewMessage(status: ArtistPicturePreviewStatus): ArtistPictureMessage? = when (status) {
    ArtistPicturePreviewStatus.Loading -> ArtistPictureMessage.text(R.string.online_artist_picture_preview_loading)
    is ArtistPicturePreviewStatus.Ready -> null
    is ArtistPicturePreviewStatus.Rejected -> ArtistPictureMessage.text(R.string.online_artist_picture_preview_rejected, error = true)
    ArtistPicturePreviewStatus.NotFound -> ArtistPictureMessage.text(R.string.online_artist_picture_preview_not_found, error = true)
    ArtistPicturePreviewStatus.Cancelled -> ArtistPictureMessage.text(R.string.online_artist_picture_preview_cancelled)
    ArtistPicturePreviewStatus.NotAuthorized -> ArtistPictureMessage.text(R.string.online_artist_picture_not_authorized, error = true)
    is ArtistPicturePreviewStatus.Failed -> failureMessage(status.failure)
}

/** A preview that did not load may be requested again, unless authorization ended. */
internal fun previewCanRetry(status: ArtistPicturePreviewStatus): Boolean =
    status is ArtistPicturePreviewStatus.Cancelled || status is ArtistPicturePreviewStatus.Failed

internal fun saveMessage(status: ArtistPictureSaveStatus): ArtistPictureMessage? = when (status) {
    ArtistPictureSaveStatus.Idle, is ArtistPictureSaveStatus.Confirming -> null
    ArtistPictureSaveStatus.Saving -> ArtistPictureMessage.text(R.string.online_artist_picture_saving)
    ArtistPictureSaveStatus.Saved -> ArtistPictureMessage.text(R.string.online_artist_picture_saved)
    is ArtistPictureSaveStatus.NotSaved -> ArtistPictureMessage.text(notSavedRes(status.problem), error = true)
}

internal fun failureMessage(failure: ArtistPictureSearchFailure): ArtistPictureMessage = when (failure.kind) {
    ArtistPictureSearchFailureKind.OFFLINE -> ArtistPictureMessage.text(R.string.online_artist_picture_offline, error = true)
    ArtistPictureSearchFailureKind.NETWORK_RESTRICTED -> ArtistPictureMessage.text(R.string.online_artist_picture_metered, error = true)
    ArtistPictureSearchFailureKind.COOLDOWN -> {
        val minutes = failure.retryAfterMillis?.let { ((it + 59_999L) / 60_000L).coerceIn(1L, 60L).toInt() }
        if (minutes == null) {
            ArtistPictureMessage.text(R.string.online_artist_picture_cooldown, error = true)
        } else {
            ArtistPictureMessage.count(R.plurals.online_artist_picture_cooldown_minutes, minutes, error = true)
        }
    }
    ArtistPictureSearchFailureKind.PROVIDER_UNAVAILABLE -> ArtistPictureMessage.text(R.string.online_artist_picture_provider_failure, error = true)
    ArtistPictureSearchFailureKind.PROVIDER_REJECTED -> ArtistPictureMessage.text(R.string.online_artist_picture_provider_rejected, error = true)
    ArtistPictureSearchFailureKind.RESPONSE -> ArtistPictureMessage.text(R.string.online_artist_picture_response_failure, error = true)
    ArtistPictureSearchFailureKind.STORAGE_LIMIT -> ArtistPictureMessage.text(R.string.online_artist_picture_storage_limit, error = true)
    ArtistPictureSearchFailureKind.INTERNAL -> ArtistPictureMessage.text(R.string.online_artist_picture_internal_failure, error = true)
}

@StringRes
internal fun queryProblemRes(problem: OnlineCatalogQueryProblem): Int = when (problem) {
    OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT -> R.string.online_artist_picture_problem_text
    OnlineCatalogQueryProblem.TEXT_TOO_LONG -> R.string.online_artist_picture_problem_too_long
    OnlineCatalogQueryProblem.INVALID_CHARACTERS -> R.string.online_artist_picture_problem_characters
    else -> R.string.online_artist_picture_problem_other
}

@StringRes
internal fun unavailabilityRes(reason: ArtistPictureUnavailability): Int = when (reason) {
    ArtistPictureUnavailability.ARTIST_NOT_FOUND -> R.string.online_artist_picture_unavailable_artist
    ArtistPictureUnavailability.NO_WIKIDATA_LINK -> R.string.online_artist_picture_unavailable_no_link
    ArtistPictureUnavailability.AMBIGUOUS_WIKIDATA_LINK -> R.string.online_artist_picture_unavailable_ambiguous
    ArtistPictureUnavailability.WIKIDATA_ITEM_NOT_FOUND -> R.string.online_artist_picture_unavailable_item
    ArtistPictureUnavailability.CONFLICTING_MUSICBRAINZ_LINK -> R.string.online_artist_picture_unavailable_conflict
    ArtistPictureUnavailability.NO_IMAGE_STATEMENT -> R.string.online_artist_picture_unavailable_none
    ArtistPictureUnavailability.NO_ELIGIBLE_IMAGE -> R.string.online_artist_picture_unavailable_ineligible
}

@StringRes
internal fun notSavedRes(problem: ArtistPictureAssignmentProblem): Int = when (problem) {
    ArtistPictureAssignmentProblem.UNSUPPORTED_ARTIST -> R.string.online_artist_picture_not_saved_unsupported
    ArtistPictureAssignmentProblem.OPTION_FROM_ANOTHER_SOURCE,
    ArtistPictureAssignmentProblem.STALE_CONFIRMATION -> R.string.online_artist_picture_not_saved_stale
    ArtistPictureAssignmentProblem.ASSIGNMENT_IN_PROGRESS -> R.string.online_artist_picture_not_saved_busy
    ArtistPictureAssignmentProblem.EXISTING_PICTURE_CHANGED -> R.string.online_artist_picture_not_saved_changed
    ArtistPictureAssignmentProblem.REPLACED_CONCURRENTLY -> R.string.online_artist_picture_not_saved_concurrent
    ArtistPictureAssignmentProblem.BACKUP_RESTORED -> R.string.online_artist_picture_not_saved_restored
    ArtistPictureAssignmentProblem.NOT_AUTHORIZED -> R.string.online_artist_picture_not_saved_not_authorized
    ArtistPictureAssignmentProblem.CANCELLED -> R.string.online_artist_picture_not_saved_cancelled
    ArtistPictureAssignmentProblem.PICTURE_NOT_FOUND -> R.string.online_artist_picture_not_saved_not_found
    ArtistPictureAssignmentProblem.PICTURE_REJECTED -> R.string.online_artist_picture_not_saved_rejected
    ArtistPictureAssignmentProblem.DOWNLOAD_FAILED -> R.string.online_artist_picture_not_saved_download
    ArtistPictureAssignmentProblem.STORAGE_FAILED -> R.string.online_artist_picture_not_saved_storage
}

/** What the replacement confirmation states, one line per thing replaced, then that nothing was downloaded yet. */
internal fun replacementLines(existing: Set<ExistingArtistPicture>): List<Int> = buildList {
    if (ExistingArtistPicture.MANUAL_PICTURE in existing) add(R.string.online_artist_picture_replace_manual)
    if (ExistingArtistPicture.ONLINE_PICTURE in existing) add(R.string.online_artist_picture_replace_online)
    if (ExistingArtistPicture.FOLDER_ARTWORK in existing) add(R.string.online_artist_picture_replace_folder)
    add(R.string.online_artist_picture_replace_download)
}

@StringRes
internal fun modificationRes(modification: ArtistPictureModification): Int = when (modification) {
    ArtistPictureModification.SCALED_BY_PROVIDER -> R.string.online_artist_picture_change_scaled_provider
    ArtistPictureModification.CONVERTED_BY_PROVIDER -> R.string.online_artist_picture_change_converted_provider
    ArtistPictureModification.SCALED_BY_APP -> R.string.online_artist_picture_change_scaled_app
    ArtistPictureModification.REENCODED_BY_APP -> R.string.online_artist_picture_change_reencoded_app
}

/** Known restriction codes get a localized name; any other is shown as stated. */
@StringRes
internal fun restrictionRes(restriction: String): Int? = when (restriction) {
    "personality" -> R.string.online_artist_picture_restriction_personality
    "trademarked" -> R.string.online_artist_picture_restriction_trademarked
    else -> null
}

/**
 * The details that tell same-named artists apart, in a fixed order: MusicBrainz's own
 * disambiguation comment first, then type, country or area, and life span. Type and life span
 * labels are resolved by the caller; country codes are shown as localized country names.
 */
internal data class ArtistCandidateDetails(
    val disambiguation: String?,
    @StringRes val typeRes: Int?,
    val place: String?,
    val lifeSpan: ArtistLifeSpan?
)

internal sealed class ArtistLifeSpan {
    data class Between(val begin: String, val end: String) : ArtistLifeSpan()
    data class Since(val begin: String) : ArtistLifeSpan()
    data class Until(val end: String) : ArtistLifeSpan()
    data object Ended : ArtistLifeSpan()
}

internal fun artistCandidateDetails(candidate: MusicBrainzArtistCandidate, locale: Locale): ArtistCandidateDetails {
    val typeRes = when (candidate.type?.lowercase(Locale.ROOT)) {
        null -> null
        "person" -> R.string.online_artist_picture_type_person
        "group" -> R.string.online_artist_picture_type_group
        "orchestra" -> R.string.online_artist_picture_type_orchestra
        "choir" -> R.string.online_artist_picture_type_choir
        "character" -> R.string.online_artist_picture_type_character
        else -> R.string.online_artist_picture_type_other
    }
    val country = candidate.country?.takeIf { it.length == 2 && it.all(Char::isLetter) && it.uppercase(Locale.ROOT) != "XW" }
        ?.let { code -> Locale("", code.uppercase(Locale.ROOT)).getDisplayCountry(locale).takeIf { it.isNotBlank() && it != code } }
    val place = listOfNotNull(candidate.area?.takeIf(String::isNotBlank), country).distinct().joinToString(", ").ifEmpty { null }
    val begin = candidate.beginDate?.takeIf(String::isNotBlank)
    val end = candidate.endDate?.takeIf(String::isNotBlank)
    val lifeSpan = when {
        begin != null && end != null -> ArtistLifeSpan.Between(begin, end)
        begin != null && !candidate.ended -> ArtistLifeSpan.Since(begin)
        begin != null -> ArtistLifeSpan.Between(begin, "?")
        end != null -> ArtistLifeSpan.Until(end)
        candidate.ended -> ArtistLifeSpan.Ended
        else -> null
    }
    return ArtistCandidateDetails(
        disambiguation = candidate.disambiguation?.takeIf(String::isNotBlank),
        typeRes = typeRes,
        place = place,
        lifeSpan = lifeSpan
    )
}
