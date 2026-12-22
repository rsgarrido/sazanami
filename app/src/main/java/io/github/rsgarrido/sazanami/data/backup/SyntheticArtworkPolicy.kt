package io.github.rsgarrido.sazanami.data.backup

import io.github.rsgarrido.sazanami.BuildConfig

/**
 * Whether this build restores synthetic online artwork (artist pictures and album artwork) from a
 * backup. Only the made-up sources of debug builds can create any. No other build type is
 * debuggable, so release and benchmark builds leave it out of every restore, before any of its
 * image files is written, and report it; it is never restored as manual artwork instead.
 *
 * This is the only place that decides it. It has nothing to do with online consent or with which
 * providers are available: a restore is always local.
 */
internal object SyntheticArtworkPolicy {
    val RESTORES_SYNTHETIC: Boolean = BuildConfig.DEBUG
}
