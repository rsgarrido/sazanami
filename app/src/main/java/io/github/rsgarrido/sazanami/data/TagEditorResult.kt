package io.github.rsgarrido.sazanami.data

data class TagEditorResult(
    val outcome: TagEditorOutcome,
    val extension: String? = null
) {
    val wasSuccessful: Boolean get() = outcome.successful
}

enum class TagEditorOutcome(val successful: Boolean = false) {
    SAVED(true),
    SAVED_WITH_ARTWORK(true),
    NO_CHANGES(true),
    FILE_MISSING,
    EXTENSION_MISSING,
    UNSUPPORTED_FORMAT,
    INVALID_BPM,
    ARTWORK_UNREADABLE,
    ARTWORK_PREPARATION_FAILED,
    TAG_VERIFICATION_FAILED,
    ARTWORK_VERIFICATION_FAILED,
    PERMISSION_DENIED,
    WRITE_FAILED,
    /** An interrupted embedded lyrics write to the file is unresolved; nothing was written. */
    RECOVERY_PENDING
}
