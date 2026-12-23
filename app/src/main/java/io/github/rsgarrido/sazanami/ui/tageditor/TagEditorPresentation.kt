package io.github.rsgarrido.sazanami.ui.tageditor

import android.content.res.Resources
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.TagEditorOutcome
import io.github.rsgarrido.sazanami.data.TagEditorResult

internal fun TagEditorResult.localizedMessage(resources: Resources): String {
    val message = when (outcome) {
        TagEditorOutcome.SAVED -> R.string.metadata_tags_saved
        TagEditorOutcome.SAVED_WITH_ARTWORK -> R.string.metadata_tags_artwork_saved
        TagEditorOutcome.NO_CHANGES -> R.string.metadata_no_changes_to_save
        TagEditorOutcome.FILE_MISSING -> R.string.metadata_audio_file_missing
        TagEditorOutcome.EXTENSION_MISSING -> R.string.metadata_audio_extension_missing
        TagEditorOutcome.UNSUPPORTED_FORMAT ->
            return resources.getString(R.string.metadata_extension_unsupported, extension.orEmpty())
        TagEditorOutcome.EXTENSION_MISMATCH ->
            return resources.getString(R.string.metadata_extension_mismatch, extension.orEmpty(), container.orEmpty())
        TagEditorOutcome.INVALID_BPM -> R.string.metadata_bpm_batch_error
        TagEditorOutcome.ARTWORK_UNREADABLE -> R.string.metadata_artwork_unreadable
        TagEditorOutcome.ARTWORK_PREPARATION_FAILED -> R.string.metadata_artwork_preparation_failed
        TagEditorOutcome.ARTWORK_VERIFICATION_FAILED -> R.string.metadata_artwork_unverified
        TagEditorOutcome.PERMISSION_DENIED -> R.string.metadata_write_permission_denied
        TagEditorOutcome.PERMISSION_REQUEST_FAILED -> R.string.metadata_write_permission_request_failed
        TagEditorOutcome.FILE_CHANGED -> R.string.metadata_file_changed
        TagEditorOutcome.WRITE_FAILED -> R.string.metadata_tag_write_failed
        TagEditorOutcome.RECOVERY_PENDING -> R.string.metadata_recovery_pending
        TagEditorOutcome.ARTWORK_AMBIGUOUS -> R.string.metadata_artwork_ambiguous
        TagEditorOutcome.ARTWORK_EXISTING_UNREADABLE -> R.string.metadata_artwork_existing_unreadable
        TagEditorOutcome.ARTWORK_FORMAT_UNSUPPORTED -> R.string.metadata_artwork_format_unsupported
        TagEditorOutcome.TEXT_LAYOUT_UNSUPPORTED -> R.string.metadata_text_layout_unsupported
        TagEditorOutcome.VALUE_NOT_STORABLE -> R.string.metadata_value_not_storable
        TagEditorOutcome.ARTWORK_IN_USE -> R.string.metadata_artwork_in_use
        TagEditorOutcome.ARTWORK_NOT_VERIFIED -> R.string.metadata_artwork_not_verified
        TagEditorOutcome.ARTWORK_NOT_SAVED -> R.string.metadata_artwork_not_saved
        TagEditorOutcome.ARTWORK_RESTORED -> R.string.metadata_artwork_restored
        TagEditorOutcome.ARTWORK_RECOVERY_REQUIRED -> R.string.metadata_artwork_recovery_required
    }
    return resources.getString(message)
}
