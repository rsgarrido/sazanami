package io.github.rsgarrido.sazanami.online.wikimedia

import io.github.rsgarrido.sazanami.online.OnlineAttribution
import io.github.rsgarrido.sazanami.online.OnlineEndpointPolicy
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineProviderDescriptor
import io.github.rsgarrido.sazanami.online.OnlineRatePolicy
import io.github.rsgarrido.sazanami.online.OnlineSearchCachePolicy
import io.github.rsgarrido.sazanami.online.OnlineTransmittedData

/**
 * Wikimedia: Wikidata (www.wikidata.org) for an item's image statement (P18), and Wikimedia
 * Commons (commons.wikimedia.org) for that file's description, license and a rendered thumbnail
 * on upload.wikimedia.org. Only the Action API (/w/api.php) is called on the first two hosts, and
 * only Commons media paths on the third. No account, token, edit or upload is ever involved.
 *
 * One descriptor covers all three hosts, so the throttle paces them as one provider: requests are
 * strictly sequential across Wikidata, Commons and thumbnails, as the Wikimedia API etiquette
 * asks, and a Retry-After from any of them defers the others too.
 *
 * Public-release checkpoint: reviewed against the API etiquette (serial requests, identifying
 * User-Agent), the 2026 API rate limits (200 requests a minute for identified unauthenticated
 * clients; 429 or 503 with Retry-After, otherwise at least five seconds), and the thumbnail size
 * rules (only standard widths; see [WikimediaThumbnailWidth]). Files on Commons carry their own
 * licenses, so no license is asserted here: each imported file must keep its own attribution.
 */
object WikimediaProvider {
    const val ID = "wikimedia"
    const val DISPLAY_NAME = "Wikimedia Commons"
    const val WIKIDATA_HOST = "www.wikidata.org"
    const val COMMONS_HOST = "commons.wikimedia.org"
    const val UPLOAD_HOST = "upload.wikimedia.org"

    internal const val WIKIDATA_BASE_URL = "https://$WIKIDATA_HOST"
    internal const val COMMONS_BASE_URL = "https://$COMMONS_HOST"
    internal const val API_PATH = "/w/api.php"
    internal const val COMMONS_MEDIA_PATH = "/wikipedia/commons/"
    internal const val JSON = "application/json"

    /** One property's statements, without references. */
    const val MAX_CLAIMS_RESPONSE_BYTES = 256L * 1024L

    /** Up to [WikimediaRequests.MAX_FILES_PER_REQUEST] files with filtered metadata. */
    const val MAX_IMAGE_INFO_RESPONSE_BYTES = 512L * 1024L

    /** One rendered thumbnail of at most [WikimediaThumbnailWidth.W1280]. */
    const val MAX_THUMBNAIL_BYTES = 8L * 1024L * 1024L

    /** Raster formats Commons renders thumbnails in and the app can decode. */
    internal val THUMBNAIL_TYPES: Set<String> = setOf("image/jpeg", "image/png", "image/webp")

    internal val FEATURES: Set<OnlineFeature> = setOf(OnlineFeature.ARTIST_PICTURES)

    val descriptor = OnlineProviderDescriptor(
        id = ID,
        displayName = DISPLAY_NAME,
        features = FEATURES,
        endpointPolicy = OnlineEndpointPolicy(
            allowedHosts = setOf(WIKIDATA_HOST, COMMONS_HOST, UPLOAD_HOST),
            allowedPaths = mapOf(
                WIKIDATA_HOST to setOf(API_PATH),
                COMMONS_HOST to setOf(API_PATH),
                UPLOAD_HOST to setOf(COMMONS_MEDIA_PATH)
            )
        ),
        // Sequential, at most two requests a second (well under 200 a minute), and 250 ms after
        // the previous one finished. Retry-After is honored; without one, a temporary failure
        // leaves Wikimedia alone for 5 s plus up to 30% jitter. Nothing is retried automatically.
        ratePolicy = OnlineRatePolicy(
            minIntervalMillis = 500L,
            maxConcurrentRequests = 1,
            temporaryFailureCooldownMillis = 5_000L,
            cooldownJitterRatio = 0.3,
            minGapAfterCompletionMillis = 250L
        ),
        // Only identifiers obtained from MusicBrainz and Wikidata (an item id, file names) and,
        // with every request, the User-Agent and the device's IP address. Never search text.
        transmittedData = setOf(
            OnlineTransmittedData.CATALOG_IDENTIFIERS,
            OnlineTransmittedData.APP_IDENTITY_AND_IP_ADDRESS
        ),
        attribution = OnlineAttribution(
            sourceName = DISPLAY_NAME,
            sourceUrl = COMMONS_BASE_URL,
            license = null,
            attributionRequired = true,
            sourceReferenceRequired = true
        ),
        cachePolicy = OnlineSearchCachePolicy.Allowed,
        requiresIdentifyingUserAgent = true
    )
}
