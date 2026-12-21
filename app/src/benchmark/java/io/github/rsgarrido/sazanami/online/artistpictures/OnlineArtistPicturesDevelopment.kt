package io.github.rsgarrido.sazanami.online.artistpictures

/**
 * Non-debug builds have no development artist picture source: nothing synthetic is compiled into
 * them, and online artist pictures stay unavailable until
 * [OnlineArtistPicturesFeatureAvailability.PROVIDER_APPROVED_FOR_RELEASE].
 * Must stay identical to the other non-debug build types' copy.
 */
internal object OnlineArtistPicturesDevelopment {
    val source: OnlineArtistPictureSource? = null
}
