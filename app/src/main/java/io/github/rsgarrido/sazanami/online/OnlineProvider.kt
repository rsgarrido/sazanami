package io.github.rsgarrido.sazanami.online

/**
 * Describes one online source. Concrete providers are added in their own milestones, each with
 * endpoints and rate limits verified against the provider's published terms.
 */
class OnlineProviderDescriptor(
    /** Stable identity used for throttling and cache keys; never shown to users. */
    val id: String,
    /** Proper name of the service, shown as-is in every locale. */
    val displayName: String,
    val features: Set<OnlineFeature>,
    val endpointPolicy: OnlineEndpointPolicy,
    val ratePolicy: OnlineRatePolicy,
    /** What a request to this provider reveals, for the disclosure and per-provider review. */
    val transmittedData: Set<OnlineTransmittedData>,
    val attribution: OnlineAttribution,
    val cachePolicy: OnlineSearchCachePolicy = OnlineSearchCachePolicy.Allowed
) {
    init {
        require(ID_PATTERN.matches(id)) { "Provider ids are lowercase identifiers" }
        require(displayName.isNotBlank())
        require(features.isNotEmpty())
    }

    override fun toString(): String = "OnlineProviderDescriptor($id)"

    private companion object {
        val ID_PATTERN = Regex("^[a-z][a-z0-9_]{1,39}$")
    }
}

/**
 * Shared by every feature using the provider. Requests are spaced by [minIntervalMillis] and at
 * most [maxConcurrentRequests] run at once. A cooldown (Retry-After, or [temporaryFailureCooldownMillis]
 * after a temporary failure without one) longer than [maxWaitMillis] is reported to the caller
 * instead of waited out; nothing is retried automatically.
 */
class OnlineRatePolicy(
    val minIntervalMillis: Long,
    val maxConcurrentRequests: Int = 1,
    val temporaryFailureCooldownMillis: Long = 60_000L,
    val maxWaitMillis: Long = 30_000L
) {
    init {
        require(minIntervalMillis >= 0L)
        require(maxConcurrentRequests in 1..4)
        require(temporaryFailureCooldownMillis >= 0L)
        require(maxWaitMillis >= 0L)
    }
}

/** Categories of information a provider receives. Device and account identifiers are never sent. */
enum class OnlineTransmittedData {
    TRACK_TITLE,
    ARTIST_NAME,
    ALBUM_TITLE,
    TRACK_DURATION,
    /** Identifiers such as MusicBrainz IDs obtained from earlier online results or tags. */
    CATALOG_IDENTIFIERS,
    /** Every request carries the app's User-Agent and, unavoidably, the device's IP address. */
    APP_IDENTITY_AND_IP_ADDRESS
}

/** How results from this provider must be credited where they are shown or imported. */
class OnlineAttribution(
    val sourceName: String,
    val sourceUrl: String?,
    /** License or terms that apply to content from this source, e.g. "CC BY-SA 4.0". */
    val license: String? = null,
    val attributionRequired: Boolean = true,
    /** Whether imported content must keep a reference to its source record. */
    val sourceReferenceRequired: Boolean = false
)

/** Whether search results may be kept in [OnlineSearchCache]. */
sealed class OnlineSearchCachePolicy {
    data object Allowed : OnlineSearchCachePolicy()

    /** For providers whose terms forbid storing results, even temporarily. */
    data object Disabled : OnlineSearchCachePolicy()
}
