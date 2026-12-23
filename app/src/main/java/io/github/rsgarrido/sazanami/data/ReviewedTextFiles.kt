package io.github.rsgarrido.sazanami.data

/** How setting reviewed values in one music file ended. */
internal enum class ReviewedTextWriteResult {
    /** The new values were verified in a private copy and then in the file itself. */
    WRITTEN,

    /** The file already held exactly these values; it was not touched. */
    UNCHANGED,
    MISSING,

    /** It is not the file that was reviewed, or changed while the write was prepared. */
    FILE_CHANGED,

    /** Its audio and other tags cannot be proven unchanged by a write, or it is not the format its name says. */
    UNSUPPORTED_FORMAT,
    VALUE_NOT_STORABLE,

    /** An embedded picture cannot be read, so writing the file could lose it. */
    UNREADABLE_PICTURE,

    /** The edited private copy did not hold exactly the intended change. */
    NOT_VERIFIED,
    PLAYBACK_CONFLICT,
    PERMISSION_DENIED,
    RECOVERY_PENDING,

    /** Ended by the caller before the file was written. */
    CANCELLED,
    WRITE_FAILED,

    /** Writing began but failed; the original bytes were written back and verified. */
    RESTORED,

    /** The original could not be restored: the file may be damaged, and a copy is kept for recovery. */
    RECOVERY_REQUIRED
}

/**
 * Sets fields of a music file to values the user reviewed, through the metadata editors' own write
 * locks, recovery checks and journaled commit. Blocking; call off the main thread.
 */
internal interface ReviewedTextFiles {
    /**
     * Makes each of [values] the only value of its field in [song]'s file, if that is still
     * [reviewed]; everything else in it is kept. [guard] may end the write until its commit boundary;
     * from there it is always settled. [onSettled] receives the file as a write (or a restoration)
     * left it and verified it, and nothing when it was not modified.
     */
    fun write(
        song: Song,
        values: Map<ReviewedMetadataField, String>,
        reviewed: AudioFileBaseline,
        guard: EmbeddedLyricsWriteGuard,
        onSettled: (AudioFileBaseline) -> Unit = {}
    ): ReviewedTextWriteResult
}
