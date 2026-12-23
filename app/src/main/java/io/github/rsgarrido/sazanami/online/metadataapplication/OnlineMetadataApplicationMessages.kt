package io.github.rsgarrido.sazanami.online.metadataapplication

import androidx.annotation.StringRes
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProblem

/** What the user is asked to accept, in words. */
@get:StringRes
internal val OnlineMetadataAcknowledgement.messageRes: Int
    get() = when (this) {
        OnlineMetadataAcknowledgement.REGROUPS_TRACK -> R.string.online_metadata_accept_regroup
        OnlineMetadataAcknowledgement.REPLACES_SEVERAL_VALUES -> R.string.online_metadata_accept_replace_several
        OnlineMetadataAcknowledgement.WRITES_SYNTHETIC_DATA -> R.string.online_metadata_accept_synthetic
    }

/** Why a proposed value cannot be selected. */
@get:StringRes
internal val OnlineMetadataProblem.messageRes: Int
    get() = when (this) {
        OnlineMetadataProblem.FIELD_NOT_SUPPORTED -> R.string.online_metadata_field_unsupported
        OnlineMetadataProblem.CONTAINS_VALUE_SEPARATOR -> R.string.online_metadata_field_separator
        OnlineMetadataProblem.SURROUNDING_WHITE_SPACE -> R.string.online_metadata_field_white_space
        OnlineMetadataProblem.DATE_PRECISION -> R.string.online_metadata_field_date_precision
        OnlineMetadataProblem.VALUE_NOT_STORABLE -> R.string.online_metadata_field_not_storable
        OnlineMetadataProblem.EXISTING_VALUES_UNREADABLE -> R.string.online_metadata_field_unreadable
        OnlineMetadataProblem.LOSES_PAIRED_VALUE -> R.string.online_metadata_field_loses_pair
    }

@get:StringRes
internal val OnlineMetadataApplicationProblem.messageRes: Int
    get() = when (this) {
        OnlineMetadataApplicationProblem.NOT_AUTHORIZED -> R.string.online_metadata_problem_not_authorized
        OnlineMetadataApplicationProblem.SOURCE_NOT_AVAILABLE -> R.string.online_metadata_problem_source
        OnlineMetadataApplicationProblem.STALE_REVIEW -> R.string.online_metadata_problem_stale
        OnlineMetadataApplicationProblem.NOTHING_SELECTED -> R.string.online_metadata_problem_nothing_selected
        OnlineMetadataApplicationProblem.TRACK_CHANGED -> R.string.online_metadata_problem_track_changed
        OnlineMetadataApplicationProblem.IN_PROGRESS -> R.string.online_metadata_problem_busy
        OnlineMetadataApplicationProblem.PERMISSION_DECLINED -> R.string.online_metadata_problem_declined
        OnlineMetadataApplicationProblem.PERMISSION_REQUEST_FAILED -> R.string.online_metadata_problem_request_failed
        OnlineMetadataApplicationProblem.CANCELLED -> R.string.online_metadata_problem_cancelled
        OnlineMetadataApplicationProblem.FAILED -> R.string.online_metadata_problem_failed
    }

/** What became of the file; the shared wording of the metadata editors where it says the same. */
@get:StringRes
internal val OnlineMetadataApplicationOutcome.Finished.messageRes: Int
    get() = when (result) {
        ReviewedTextWriteResult.WRITTEN -> R.string.online_metadata_written
        ReviewedTextWriteResult.UNCHANGED -> R.string.online_metadata_unchanged
        ReviewedTextWriteResult.MISSING -> R.string.online_metadata_missing
        ReviewedTextWriteResult.FILE_CHANGED -> R.string.online_metadata_file_changed
        ReviewedTextWriteResult.UNSUPPORTED_FORMAT -> R.string.metadata_text_layout_unsupported
        ReviewedTextWriteResult.VALUE_NOT_STORABLE -> R.string.metadata_value_not_storable
        ReviewedTextWriteResult.UNREADABLE_PICTURE -> R.string.metadata_artwork_existing_unreadable
        ReviewedTextWriteResult.NOT_VERIFIED -> R.string.metadata_artwork_not_verified
        ReviewedTextWriteResult.PLAYBACK_CONFLICT -> R.string.metadata_artwork_in_use
        ReviewedTextWriteResult.PERMISSION_DENIED -> R.string.online_metadata_no_write_access
        ReviewedTextWriteResult.RECOVERY_PENDING -> R.string.metadata_recovery_pending
        ReviewedTextWriteResult.CANCELLED -> R.string.online_metadata_problem_cancelled
        ReviewedTextWriteResult.WRITE_FAILED -> R.string.metadata_artwork_not_saved
        ReviewedTextWriteResult.RESTORED -> R.string.metadata_artwork_restored
        ReviewedTextWriteResult.RECOVERY_REQUIRED -> R.string.metadata_artwork_recovery_required
    }

/** To be shown with [messageRes]; null when the library shows the file as it is now. */
@get:StringRes
internal val OnlineMetadataApplicationOutcome.Finished.libraryMessageRes: Int?
    get() = if (libraryRefreshed) null else R.string.online_metadata_library_pending
