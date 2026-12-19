package io.github.rsgarrido.sazanami.online.lyrics

import io.github.rsgarrido.sazanami.online.OnlineAttribution
import io.github.rsgarrido.sazanami.online.OnlineEndpointPolicy
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineProviderDescriptor
import io.github.rsgarrido.sazanami.online.OnlineRatePolicy
import io.github.rsgarrido.sazanami.online.OnlineSearchCachePolicy
import io.github.rsgarrido.sazanami.online.OnlineTransmittedData

/**
 * LRCLIB (lrclib.net), a public lyrics database with a documented, keyless API. Only its stable
 * read endpoints are used: GET /api/get (exact lookup) and GET /api/search. No beta, publishing,
 * challenge or flagging endpoint, database dump or scraping is used, and no API key or app
 * registration identifier is ever sent.
 *
 * Defining the provider performs no network or disk work: requests run only inside an
 * explicitly started, authorized [io.github.rsgarrido.sazanami.online.OnlineOperationManager]
 * operation (see [LrclibClient]).
 *
 * Public-release checkpoint: LRCLIB's API terms, content-rights position and privacy statement
 * have not been confirmed. Access to the API does not establish permission to persist, embed or
 * redistribute returned lyrics, so search results are not cached and nothing is saved here.
 */
object LrclibProvider {
    const val ID = "lrclib"
    const val DISPLAY_NAME = "LRCLIB"
    const val HOST = "lrclib.net"

    internal const val LOOKUP_PATH = "/api/get"
    internal const val SEARCH_PATH = "/api/search"
    internal const val BASE_URL = "https://$HOST"
    internal const val JSON = "application/json"

    /** One record holds plain and synced lyrics plus a Lyricsfile copy that is not used. */
    const val MAX_LOOKUP_RESPONSE_BYTES = 2L * 1024L * 1024L

    /** Up to [LrclibResponseParser.MAX_SEARCH_RECORDS] such records. */
    const val MAX_SEARCH_RESPONSE_BYTES = 4L * 1024L * 1024L

    val descriptor = OnlineProviderDescriptor(
        id = ID,
        displayName = DISPLAY_NAME,
        features = setOf(OnlineFeature.LYRICS),
        endpointPolicy = OnlineEndpointPolicy(setOf(HOST)),
        // LRCLIB asks for sequential requests with a pause between them (200-500 ms), that
        // Retry-After be honored, and for up to 30% random jitter afterwards so throttled clients
        // do not return together. Requests therefore start at least 1 s apart and at least 500 ms
        // after the previous one finished. Nothing is retried automatically.
        ratePolicy = OnlineRatePolicy(
            minIntervalMillis = 1_000L,
            maxConcurrentRequests = 1,
            cooldownJitterRatio = 0.3,
            minGapAfterCompletionMillis = 500L
        ),
        // What Sazanami sends: the metadata fields of the query (or search text the user
        // entered) and, with every request, its User-Agent and the device's IP address. Never
        // file paths, URIs, storage or device identifiers, or listening history. What LRCLIB
        // records on its side is governed by its own privacy statement.
        transmittedData = setOf(
            OnlineTransmittedData.TRACK_TITLE,
            OnlineTransmittedData.ARTIST_NAME,
            OnlineTransmittedData.ALBUM_TITLE,
            OnlineTransmittedData.TRACK_DURATION,
            OnlineTransmittedData.SEARCH_TEXT,
            OnlineTransmittedData.APP_IDENTITY_AND_IP_ADDRESS
        ),
        // No license is asserted: the applicable terms are unconfirmed. Results are credited to
        // LRCLIB and keep a reference to their source record.
        attribution = OnlineAttribution(
            sourceName = DISPLAY_NAME,
            sourceUrl = BASE_URL,
            license = null,
            attributionRequired = true,
            sourceReferenceRequired = true
        ),
        // Not cached until LRCLIB's terms are shown to allow it.
        cachePolicy = OnlineSearchCachePolicy.Disabled
    )
}
