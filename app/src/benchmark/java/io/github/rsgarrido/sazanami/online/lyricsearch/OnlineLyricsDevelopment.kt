package io.github.rsgarrido.sazanami.online.lyricsearch

/**
 * Non-debug builds have no development lyrics source: nothing synthetic is compiled into them,
 * and online lyrics stay unavailable until [OnlineLyricsFeatureAvailability.PROVIDER_APPROVED_FOR_RELEASE].
 * Must stay identical to the other non-debug build types' copy.
 */
internal object OnlineLyricsDevelopment {
    val source: OnlineLyricsSource? = null
}
