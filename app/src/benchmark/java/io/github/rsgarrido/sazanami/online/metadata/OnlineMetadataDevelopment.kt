package io.github.rsgarrido.sazanami.online.metadata

/**
 * Non-debug builds have no development metadata source: nothing synthetic is compiled into them,
 * and online metadata stays unavailable until
 * [OnlineMetadataFeatureAvailability.PROVIDER_APPROVED_FOR_RELEASE].
 * Must stay identical to the other non-debug build types' copy.
 */
internal object OnlineMetadataDevelopment {
    val source: OnlineMetadataSource? = null
}
