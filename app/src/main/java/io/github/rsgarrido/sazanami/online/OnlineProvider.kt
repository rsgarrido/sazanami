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
    val cachePolicy: OnlineSearchCachePolicy = OnlineSearchCachePolicy.Allowed,
    /**
     * For providers whose policies require clients to identify themselves with contact details.
     * Requests are refused before anything is sent unless the transport's User-Agent satisfies
     * [OnlineUserAgent.isIdentifying].
     */
    val requiresIdentifyingUserAgent: Boolean = false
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
 *
 * [cooldownJitterRatio] extends every such cooldown by a random amount of up to that fraction of
 * it, for providers that ask clients not to return in a synchronized wave. Jitter only lengthens
 * a cooldown, never shortens it; 0 (the default) adds none.
 *
 * [minGapAfterCompletionMillis] (completion pacing) additionally keeps the next request from
 * starting until that long after the previous request that opened a connection finished, and
 * then measures [minIntervalMillis] from the actual start of the previous request rather than
 * from its reserved slot. 0 (the default) leaves pacing exactly as described above.
 */
class OnlineRatePolicy(
    val minIntervalMillis: Long,
    val maxConcurrentRequests: Int = 1,
    val temporaryFailureCooldownMillis: Long = 60_000L,
    val maxWaitMillis: Long = 30_000L,
    val cooldownJitterRatio: Double = 0.0,
    val minGapAfterCompletionMillis: Long = 0L
) {
    init {
        require(minIntervalMillis >= 0L)
        require(maxConcurrentRequests in 1..4)
        require(temporaryFailureCooldownMillis >= 0L)
        require(maxWaitMillis >= 0L)
        require(cooldownJitterRatio in 0.0..MAX_COOLDOWN_JITTER_RATIO) { "Jitter ratio out of range" }
        require(minGapAfterCompletionMillis >= 0L)
    }

    companion object {
        const val MAX_COOLDOWN_JITTER_RATIO = 1.0
    }
}

/** Categories of information a provider receives. Device and account identifiers are never sent. */
enum class OnlineTransmittedData {
    TRACK_TITLE,
    ARTIST_NAME,
    ALBUM_TITLE,
    TRACK_DURATION,
    /** Free-text search terms the user typed or confirmed, which may combine any of the above. */
    SEARCH_TEXT,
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
