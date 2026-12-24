package io.github.rsgarrido.sazanami.data

data class TagEditorResult(
    val outcome: TagEditorOutcome,
    val extension: String? = null,
    /** For [TagEditorOutcome.EXTENSION_MISMATCH], the name of the format the file really has. */
    val container: String? = null,
    /** The file as this save itself left it and verified it (written, or restored); null when it was not modified. */
    val settled: AudioFileBaseline? = null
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

    /** The file is certainly another format than its extension names; nothing was written, nor is it renamed. */
    EXTENSION_MISMATCH,
    INVALID_BPM,
    ARTWORK_UNREADABLE,
    ARTWORK_PREPARATION_FAILED,
    ARTWORK_VERIFICATION_FAILED,
    PERMISSION_DENIED,

    /** The system could not be asked for access to the file; nothing was written. */
    PERMISSION_REQUEST_FAILED,
    WRITE_FAILED,

    /**
     * It is not the file whose values were reviewed: replaced or changed since, or never read.
     * Nothing was written, and nothing is until its current values were reviewed.
     */
    FILE_CHANGED,
    /** An interrupted write to the file is unresolved; nothing was written. */
    RECOVERY_PENDING,
    /**
     * The file's front cover cannot be told apart from its other embedded pictures (e.g. back
     * covers), so it was not replaced and nothing was written.
     */
    ARTWORK_AMBIGUOUS,

    /**
     * One of the file's own embedded pictures, or a part of its tag that could hold one, cannot be
     * read, so saving could lose it. Applies to text-only edits as well; nothing was written.
     */
    ARTWORK_EXISTING_UNREADABLE,

    /**
     * Artwork can only be changed with the journaled write in containers whose audio it can prove
     * unchanged ([AudioContainerKind]), and only in a layout that check can follow; nothing was
     * written.
     */
    ARTWORK_FORMAT_UNSUPPORTED,

    /** [ARTWORK_FORMAT_UNSUPPORTED] for an edit of text alone, which is written the same way. */
    TEXT_LAYOUT_UNSUPPORTED,

    /**
     * The file's tags cannot hold one of the entered values exactly (a month without a day in
     * ID3v2.3, for example), so it was neither changed to fit nor written.
     */
    VALUE_NOT_STORABLE,

    // The following apply to every edit, with or without artwork.

    /** A playback source holds the file (playing, paused or preloaded); nothing was written. */
    ARTWORK_IN_USE,

    /** The edit did not verify in a private copy, and would not on a retry; nothing was written. */
    ARTWORK_NOT_VERIFIED,

    /** A transient problem stopped the edit before the file was modified; nothing was written. */
    ARTWORK_NOT_SAVED,

    /**
     * Writing the file began but failed or did not verify; the original was restored and verified
     * byte for byte. Its modification time may have changed.
     */
    ARTWORK_RESTORED,

    /**
     * Writing the file failed and the original could not be restored; the file may be damaged. A
     * copy of the original is kept for recovery, and the file is not edited again until resolved.
     */
    ARTWORK_RECOVERY_REQUIRED
}
