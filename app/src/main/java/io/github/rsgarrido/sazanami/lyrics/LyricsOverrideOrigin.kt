package io.github.rsgarrido.sazanami.lyrics

/**
 * How a saved override says that its lyrics are made up: the kind of its origin (the part before
 * the first colon, which is all a backup keeps) is [SYNTHETIC]. Only the synthetic source of
 * debug builds saves any. It lives here, not with the online code that writes it, so that the
 * lyrics screen and backups can recognize it without knowing anything about online lyrics.
 */
internal object LyricsOverrideOrigin {
    const val SYNTHETIC = "synthetic"

    /** [originId] is an override's origin id (`<kind>:<record>`) or a backup's origin kind. */
    fun isSynthetic(originId: String): Boolean = originId.substringBefore(':') == SYNTHETIC
}
