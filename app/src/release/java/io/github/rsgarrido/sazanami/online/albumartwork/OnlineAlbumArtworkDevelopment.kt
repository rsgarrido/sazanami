package io.github.rsgarrido.sazanami.online.albumartwork

/**
 * Non-debug builds have no development album artwork source: nothing synthetic is compiled into
 * them, and online album artwork stays unavailable until
 * [OnlineAlbumArtworkFeatureAvailability.PROVIDER_APPROVED_FOR_RELEASE].
 * Must stay identical to the other non-debug build types' copy.
 */
internal object OnlineAlbumArtworkDevelopment {
    val source: OnlineAlbumArtworkSource? = null
}
