package io.github.rsgarrido.sazanami.data.backup

import io.github.rsgarrido.sazanami.BuildConfig

/**
 * What this build does with synthetic online content (artist pictures, album artwork and saved
 * lyrics). Only the made-up sources of debug builds can create any, and no other build type is
 * debuggable. This is the only place that decides it. It has nothing to do with online consent or
 * with which providers are available: everything here is local.
 */
internal object SyntheticArtworkPolicy {
    /**
     * Whether a backup's synthetic artwork and lyrics are restored. Release and benchmark builds
     * leave them out of every restore, before any image file or row is written, and report them;
     * they are never restored as manual content instead.
     */
    val RESTORES_SYNTHETIC: Boolean = BuildConfig.DEBUG

    /**
     * Whether synthetic artwork already stored here (from before an update, or from an Android
     * system backup) is displayed. Release and benchmark builds show the ordinary local artwork
     * instead. Its rows and image files are kept, and it can still be replaced or removed.
     */
    val PRESENTS_SYNTHETIC: Boolean = BuildConfig.DEBUG
}
