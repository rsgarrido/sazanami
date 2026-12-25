package io.github.rsgarrido.sazanami.ui.tageditor

import androidx.annotation.StringRes
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.LeadingTag
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.data.StoredMetadataField
import io.github.rsgarrido.sazanami.data.StoredMetadataValue
import io.github.rsgarrido.sazanami.data.StoredValuePlace
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.metadata.OnlineDurationAgreement
import io.github.rsgarrido.sazanami.online.metadata.OnlineDurationEvidence
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposal
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposalStatus
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataValueKind
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataVariant
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationOutcome
import io.github.rsgarrido.sazanami.online.metadataapplication.libraryMessageRes
import io.github.rsgarrido.sazanami.online.metadataapplication.messageRes
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineLocalTrackStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataComparisonStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataMismatch
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataSearchState
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataWorkflowState
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataWriteStatus
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackKind
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackOccurrence
import io.github.rsgarrido.sazanami.ui.library.ArtistPictureMessage
import io.github.rsgarrido.sazanami.ui.library.albumArtworkFailureMessage

/*
 * How the online metadata search is put into words. Every message is a fixed, localized resource;
 * nothing here reads raw provider data such as bodies, URLs or exception messages, and nothing
 * chooses or ranks anything.
 */

/** What the back gesture does: one step at a time, and never away from a file that is being written. */
internal enum class OnlineMetadataBack { STAY, STOP_WAITING, TO_COMPARISON, TO_TRACKS, TO_RELEASES, TO_RECORDINGS, CLOSE }

internal fun onlineMetadataBack(state: OnlineMetadataWorkflowState): OnlineMetadataBack = when (val write = state.write) {
    is OnlineMetadataWriteStatus.Writing, is OnlineMetadataWriteStatus.Reviewing, is OnlineMetadataWriteStatus.Confirming ->
        OnlineMetadataBack.STAY
    is OnlineMetadataWriteStatus.AwaitingAccess -> OnlineMetadataBack.STOP_WAITING
    is OnlineMetadataWriteStatus.Ended -> if (write.canGoBack) OnlineMetadataBack.TO_COMPARISON else OnlineMetadataBack.CLOSE
    OnlineMetadataWriteStatus.Idle, is OnlineMetadataWriteStatus.NotReviewed -> when {
        state.session.selectedTrack != null -> OnlineMetadataBack.TO_TRACKS
        state.session.selectedRelease != null -> OnlineMetadataBack.TO_RELEASES
        state.session.selectedRecording != null -> OnlineMetadataBack.TO_RECORDINGS
        else -> OnlineMetadataBack.CLOSE
    }
}

// --- Steps ----------------------------------------------------------------------------------------------

private fun text(@StringRes res: Int, error: Boolean = false) = ArtistPictureMessage.text(res, error)

/** The status line under the search form; the file itself comes first, as nothing is searched without it. */
internal fun recordingsMessage(state: OnlineMetadataSearchState): ArtistPictureMessage? = when (state.local) {
    OnlineLocalTrackStatus.None -> null
    OnlineLocalTrackStatus.Reading -> text(R.string.online_metadata_reading)
    OnlineLocalTrackStatus.Missing -> text(R.string.online_metadata_local_missing, error = true)
    OnlineLocalTrackStatus.Unreadable -> text(R.string.online_metadata_local_unreadable, error = true)
    is OnlineLocalTrackStatus.Ready -> when (val step = state.recordings) {
        OnlineMetadataStep.Idle -> text(R.string.online_metadata_idle)
        OnlineMetadataStep.Running -> text(R.string.online_metadata_searching)
        is OnlineMetadataStep.Done ->
            if (step.value.matches.isEmpty()) text(R.string.online_metadata_no_recordings)
            else ArtistPictureMessage.count(R.plurals.online_metadata_recordings_found, step.value.matches.size)
        OnlineMetadataStep.Cancelled -> text(R.string.online_artist_picture_cancelled)
        else -> stepProblem(step, notFound = R.string.online_metadata_no_recordings)
    }
}

internal fun releasesMessage(state: OnlineMetadataSearchState): ArtistPictureMessage? = when (val step = state.releases) {
    OnlineMetadataStep.Idle -> null
    OnlineMetadataStep.Running -> text(R.string.online_metadata_releases_loading)
    is OnlineMetadataStep.Done ->
        if (step.value.matches.isEmpty()) text(R.string.online_metadata_no_releases)
        else ArtistPictureMessage.count(R.plurals.online_metadata_releases_found, step.value.matches.size)
    else -> stepProblem(step, notFound = R.string.online_metadata_recording_gone)
}

internal fun tracksMessage(state: OnlineMetadataSearchState): ArtistPictureMessage? = when (val step = state.tracks) {
    OnlineMetadataStep.Idle -> null
    OnlineMetadataStep.Running -> text(R.string.online_metadata_tracks_loading)
    is OnlineMetadataStep.Done -> ArtistPictureMessage.count(R.plurals.online_metadata_tracks_found, step.value.matches.size)
    else -> stepProblem(step, notFound = R.string.online_metadata_release_gone)
}

/** The request for another page of a list; what was found before is still shown above it. */
internal fun moreMessage(more: OnlineMetadataStep<Nothing>): ArtistPictureMessage? = when (more) {
    OnlineMetadataStep.Idle, is OnlineMetadataStep.Done -> null
    OnlineMetadataStep.Running -> text(R.string.online_metadata_loading_more)
    else -> stepProblem(more, notFound = R.string.online_metadata_recording_gone)
}

/** Why a step brought nothing; null while it is not over, or when it did. */
internal fun stepProblem(
    step: OnlineMetadataStep<*>,
    @StringRes notFound: Int,
    /** What to enter before anything can be searched. */
    @StringRes textMissing: Int = R.string.online_metadata_query_missing
): ArtistPictureMessage? = when (step) {
    OnlineMetadataStep.Idle, OnlineMetadataStep.Running, is OnlineMetadataStep.Done -> null
    OnlineMetadataStep.NotFound -> text(notFound, error = true)
    is OnlineMetadataStep.Rejected -> text(
        when (step.mismatch) {
            OnlineMetadataMismatch.DIFFERENT_RELEASE -> R.string.online_metadata_release_replaced
            OnlineMetadataMismatch.RECORDING_NOT_ON_RELEASE -> R.string.online_metadata_recording_not_on_release
        },
        error = true
    )
    OnlineMetadataStep.Cancelled -> text(R.string.online_metadata_lookup_cancelled)
    is OnlineMetadataStep.InvalidQuery -> text(queryProblemRes(step.problem, textMissing), error = true)
    OnlineMetadataStep.NotAuthorized -> text(R.string.online_metadata_not_authorized, error = true)
    is OnlineMetadataStep.Failed -> metadataFailureMessage(step.failure)
}

@StringRes
private fun queryProblemRes(problem: OnlineCatalogQueryProblem, @StringRes textMissing: Int): Int = when (problem) {
    OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT, OnlineCatalogQueryProblem.NO_ITEMS -> textMissing
    OnlineCatalogQueryProblem.TEXT_TOO_LONG -> R.string.online_metadata_query_too_long
    OnlineCatalogQueryProblem.INVALID_CHARACTERS -> R.string.online_metadata_query_characters
    OnlineCatalogQueryProblem.INVALID_LIMIT, OnlineCatalogQueryProblem.TOO_MANY_ITEMS -> R.string.online_metadata_provider_rejected
}

/** The shared wording, except where that names another feature. */
internal fun metadataFailureMessage(failure: OnlineCatalogFailure?): ArtistPictureMessage = when (failure?.reason) {
    OnlineCatalogFailureReason.NOT_AUTHORIZED, OnlineCatalogFailureReason.AUTHORIZATION_REVOKED ->
        text(R.string.online_metadata_not_authorized, error = true)
    OnlineCatalogFailureReason.INVALID_REQUEST -> text(R.string.online_metadata_provider_rejected, error = true)
    else -> albumArtworkFailureMessage(failure)
}

/** Whether asking for exactly the same once more may help. It only happens when the user does so. */
internal fun stepCanRetry(step: OnlineMetadataStep<*>): Boolean =
    step is OnlineMetadataStep.Failed || step is OnlineMetadataStep.Cancelled

// --- Evidence -------------------------------------------------------------------------------------------

/** A length in words: with the file's own one as the second argument where the two differ. */
@StringRes
internal fun durationRes(duration: OnlineDurationEvidence): Int = when {
    duration.statedMillis == null -> R.string.online_metadata_length_unknown
    else -> when (duration.agreement) {
        OnlineDurationAgreement.UNKNOWN -> R.string.online_metadata_length
        OnlineDurationAgreement.CLOSE -> R.string.online_metadata_length_close
        OnlineDurationAgreement.DIFFERENT -> R.string.online_metadata_length_different
        OnlineDurationAgreement.FAR_APART -> R.string.online_metadata_length_far
    }
}

@StringRes
internal fun variantRes(variant: OnlineMetadataVariant): Int = when (variant) {
    OnlineMetadataVariant.STANDARD -> R.string.online_metadata_variant_standard
    OnlineMetadataVariant.LIVE -> R.string.online_metadata_variant_live
    OnlineMetadataVariant.REMIX -> R.string.online_metadata_variant_remix
    OnlineMetadataVariant.COMPILATION -> R.string.online_metadata_variant_compilation
    OnlineMetadataVariant.SOUNDTRACK -> R.string.online_metadata_variant_soundtrack
    OnlineMetadataVariant.DJ_MIX -> R.string.online_metadata_variant_dj_mix
    OnlineMetadataVariant.MIXTAPE -> R.string.online_metadata_variant_mixtape
    OnlineMetadataVariant.DEMO -> R.string.online_metadata_variant_demo
    OnlineMetadataVariant.OTHER -> R.string.online_metadata_variant_other
}

/** Where on a release a recording is, so that two places of the same one can be told apart. */
internal data class TrackPlace(
    val medium: Int,
    /** Null for a track the medium does not count, and where none is stated. */
    val position: Int?,
    @StringRes val kindRes: Int?,
    /** As printed, where that says something else than [position]. */
    val printed: String?
)

internal fun trackPlace(occurrence: MusicBrainzTrackOccurrence): TrackPlace {
    val track = occurrence.track
    val position = track.position?.takeIf { track.kind == MusicBrainzTrackKind.REGULAR }
    return TrackPlace(
        medium = occurrence.medium.position,
        position = position,
        kindRes = when (track.kind) {
            MusicBrainzTrackKind.REGULAR -> null
            MusicBrainzTrackKind.PREGAP -> R.string.online_metadata_track_pregap
            MusicBrainzTrackKind.DATA -> R.string.online_metadata_track_data
        },
        printed = track.number?.takeIf { it.isNotBlank() && it != position?.toString() }
    )
}

// --- Comparison ----------------------------------------------------------------------------------------

@StringRes
internal fun fieldRes(field: ReviewedMetadataField): Int = when (field) {
    ReviewedMetadataField.TITLE -> R.string.metadata_title
    ReviewedMetadataField.ARTIST -> R.string.metadata_artist
    ReviewedMetadataField.ALBUM -> R.string.metadata_album
    ReviewedMetadataField.ALBUM_ARTIST -> R.string.metadata_album_artist
    ReviewedMetadataField.TRACK_NUMBER -> R.string.metadata_track_number
    ReviewedMetadataField.TRACK_TOTAL -> R.string.metadata_track_total
    ReviewedMetadataField.DISC_NUMBER -> R.string.metadata_disc_number
    ReviewedMetadataField.DISC_TOTAL -> R.string.metadata_disc_total
    ReviewedMetadataField.DATE -> R.string.metadata_date_year
    ReviewedMetadataField.PUBLISHER -> R.string.metadata_publisher
}

/** What a value means where the field's name alone does not say so; null elsewhere. */
@StringRes
internal fun kindRes(kind: OnlineMetadataValueKind): Int? = when (kind) {
    OnlineMetadataValueKind.TRACK_ARTIST -> R.string.online_metadata_kind_track_artist
    OnlineMetadataValueKind.RELEASE_ARTIST -> R.string.online_metadata_kind_release_artist
    OnlineMetadataValueKind.RELEASE_DATE -> R.string.online_metadata_kind_release_date
    OnlineMetadataValueKind.ORIGINAL_RELEASE_DATE -> R.string.online_metadata_kind_original_date
    OnlineMetadataValueKind.RELEASE_LABEL -> R.string.online_metadata_kind_label
    OnlineMetadataValueKind.TRACK_TITLE, OnlineMetadataValueKind.RELEASE_TITLE, OnlineMetadataValueKind.TRACK_POSITION,
    OnlineMetadataValueKind.MEDIUM_TRACK_COUNT, OnlineMetadataValueKind.MEDIUM_POSITION, OnlineMetadataValueKind.MEDIUM_COUNT -> null
}

/** What selecting [proposal] would do, or why it cannot be selected. */
@StringRes
internal fun proposalStatusRes(proposal: OnlineMetadataProposal): Int = when (proposal.status) {
    OnlineMetadataProposalStatus.ADDS -> R.string.online_metadata_status_adds
    OnlineMetadataProposalStatus.CHANGES -> R.string.online_metadata_status_changes
    OnlineMetadataProposalStatus.UNCHANGED -> R.string.online_metadata_status_same
    OnlineMetadataProposalStatus.UNREPRESENTABLE -> proposal.problem?.messageRes ?: R.string.online_metadata_field_unsupported
}

@StringRes
private fun placeRes(place: StoredValuePlace): Int = when (place) {
    StoredValuePlace.TAG -> R.string.online_metadata_place_tag
    StoredValuePlace.ID3V2 -> R.string.online_metadata_place_id3
    StoredValuePlace.ID3V1 -> R.string.online_metadata_place_id3v1
    StoredValuePlace.RIFF_INFO -> R.string.online_metadata_place_info
    StoredValuePlace.OTHER_NAME -> R.string.online_metadata_place_other
    StoredValuePlace.LEADING_ID3 -> R.string.online_metadata_place_leading
}

/** A value of the file, with where it is kept; [places] is empty where that needs no mention. */
internal data class StoredValueLine(val text: String, val places: List<Int>)

/** Every different value an edit replaces. Where they disagree, each is shown with its place. */
internal fun replacedLines(stored: StoredMetadataField): List<StoredValueLine> {
    val lines = lines(stored.values.filter { it.isReplaced })
    return if (lines.size > 1) lines else lines.map { it.copy(places = emptyList()) }
}

/** Every value that stays in the file whatever is written, always with its place. */
internal fun remainingLines(stored: StoredMetadataField): List<StoredValueLine> = lines(stored.values.filterNot { it.isReplaced })

private fun lines(values: List<StoredMetadataValue>): List<StoredValueLine> =
    values.groupBy { it.text }.map { (text, same) -> StoredValueLine(text, same.map { placeRes(it.place) }.distinct()) }

@StringRes
internal fun shortcutRes(shortcut: OnlineMetadataSelectionShortcut): Int = when (shortcut) {
    OnlineMetadataSelectionShortcut.ALL_AVAILABLE -> R.string.online_metadata_select_all
    OnlineMetadataSelectionShortcut.MISSING -> R.string.online_metadata_select_missing
    OnlineMetadataSelectionShortcut.NONE -> R.string.online_metadata_select_none
}

/** What to say about a tag that no edit changes; null where the file has none. */
@StringRes
internal fun leadingTagRes(tag: LeadingTag): Int? = when (tag) {
    LeadingTag.NONE -> null
    LeadingTag.READ -> R.string.online_metadata_leading_tag
    LeadingTag.NOT_ALL_READABLE -> R.string.online_metadata_leading_tag_unreadable
}

internal fun comparisonMessage(status: OnlineMetadataComparisonStatus): ArtistPictureMessage? = when (status) {
    OnlineMetadataComparisonStatus.None -> null
    OnlineMetadataComparisonStatus.Comparing -> text(R.string.online_metadata_comparing)
    is OnlineMetadataComparisonStatus.Ready -> text(R.string.online_metadata_compare_hint)
    OnlineMetadataComparisonStatus.FileChanged -> text(R.string.online_metadata_compare_file_changed, error = true)
}

// --- Writing -------------------------------------------------------------------------------------------

/** What is being done with the selected changes, or what became of them, in one line. */
internal fun writeMessage(write: OnlineMetadataWriteStatus): ArtistPictureMessage? = when (write) {
    OnlineMetadataWriteStatus.Idle, is OnlineMetadataWriteStatus.Confirming -> null
    is OnlineMetadataWriteStatus.Reviewing -> text(R.string.online_metadata_reviewing)
    is OnlineMetadataWriteStatus.NotReviewed -> text(write.problem.messageRes, error = true)
    is OnlineMetadataWriteStatus.AwaitingAccess -> text(R.string.online_metadata_awaiting_access)
    is OnlineMetadataWriteStatus.Writing ->
        text(if (write.stopping) R.string.online_metadata_stopping else R.string.online_metadata_writing)
    is OnlineMetadataWriteStatus.Ended -> outcomeMessage(write.outcome)
}

internal fun writeIsBusy(write: OnlineMetadataWriteStatus): Boolean =
    write is OnlineMetadataWriteStatus.Reviewing || write is OnlineMetadataWriteStatus.AwaitingAccess || write is OnlineMetadataWriteStatus.Writing

/** Exactly what became of the file; null only for an outcome that started nothing and leaves the review open. */
internal fun outcomeMessage(outcome: OnlineMetadataApplicationOutcome): ArtistPictureMessage? = when (outcome) {
    is OnlineMetadataApplicationOutcome.AcknowledgementRequired -> null
    is OnlineMetadataApplicationOutcome.NotApplied -> text(outcome.problem.messageRes, error = true)
    is OnlineMetadataApplicationOutcome.Finished -> text(
        outcome.messageRes,
        error = outcome.result != ReviewedTextWriteResult.WRITTEN && outcome.result != ReviewedTextWriteResult.UNCHANGED
    )
}

/** What else there is to know about [outcome]. */
internal fun outcomeNotes(outcome: OnlineMetadataApplicationOutcome): List<Int> =
    if (outcome is OnlineMetadataApplicationOutcome.Finished) {
        listOfNotNull(
            R.string.online_metadata_written_note.takeIf { outcome.result == ReviewedTextWriteResult.WRITTEN },
            outcome.libraryMessageRes
        )
    } else {
        emptyList()
    }
