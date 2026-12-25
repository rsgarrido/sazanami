package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.OnlineAttribution
import io.github.rsgarrido.sazanami.online.OnlineEndpointPolicy
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineProviderDescriptor
import io.github.rsgarrido.sazanami.online.OnlineRatePolicy
import io.github.rsgarrido.sazanami.online.OnlineSearchCachePolicy
import io.github.rsgarrido.sazanami.online.OnlineTransmittedData

/**
 * MusicBrainz (musicbrainz.org), the open music encyclopedia, through its keyless JSON web
 * service. Only six read requests are used: artist search (GET /ws/2/artist?query=…), artist
 * lookup with URL relationships (GET /ws/2/artist/{mbid}?inc=url-rels), release search
 * (GET /ws/2/release?query=…), release lookup (GET /ws/2/release/{mbid}?inc=…), recording search
 * (GET /ws/2/recording?query=…) and the releases of a recording
 * (GET /ws/2/release?recording={mbid}&inc=…). No account, API key, submission, tag, rating or
 * collection endpoint is used.
 *
 * This is the single MusicBrainz descriptor of the app. The throttle keeps its state per provider
 * id, so every feature that uses MusicBrainz shares one rate limit: a later feature is added to
 * [FEATURES] here, never given a descriptor of its own.
 *
 * Defining the provider performs no network or disk work: requests run only inside an explicitly
 * started, authorized operation (see [MusicBrainzClient]).
 *
 * Public-release checkpoint: reviewed against the MusicBrainz rate-limiting documentation
 * (1 request per second on average per source IP, 503 when exceeded, and a User-Agent of the form
 * "Application/version ( contact )"). The core data used here (artist names, disambiguation,
 * type, country, area, life span and URL relationships) is published under CC0.
 *
 * That review covered the artist fields only. The release fields read for album artwork
 * ([RELEASE_FEATURES]) and the release endpoints still have to be checked against the published
 * terms before any build offers them; the album artwork availability offers them in none yet.
 * The same holds for the recording, track, label and release group fields read for metadata
 * ([METADATA_FEATURES]) and their requests, which have never been made against the live service.
 */
object MusicBrainzProvider {
    const val ID = "musicbrainz"
    const val DISPLAY_NAME = "MusicBrainz"
    const val HOST = "musicbrainz.org"

    internal const val BASE_URL = "https://$HOST"
    internal const val ARTIST_PATH = "/ws/2/artist"
    internal const val RELEASE_PATH = "/ws/2/release"
    internal const val RECORDING_PATH = "/ws/2/recording"
    internal const val JSON = "application/json"

    /** Up to [MusicBrainzRequests.MAX_SEARCH_LIMIT] artists or releases with their nested details. */
    const val MAX_SEARCH_RESPONSE_BYTES = 512L * 1024L

    /**
     * One artist with all of its URL relationships, which can number in the hundreds, or one
     * release with its media and labels (its recordings only with [MAX_TRACKS_RESPONSE_BYTES]).
     */
    const val MAX_LOOKUP_RESPONSE_BYTES = 1024L * 1024L

    /** Recordings with every release they are on, of which a popular one has hundreds. */
    const val MAX_RECORDING_SEARCH_RESPONSE_BYTES = 2L * 1024L * 1024L

    /** One release with every track, each with its recording and credits. A larger one is refused. */
    const val MAX_TRACKS_RESPONSE_BYTES = 3L * 1024L * 1024L

    /** Consent to one of these features covers only its own kinds of request, never the others'. */
    internal val ARTIST_FEATURES: Set<OnlineFeature> = setOf(OnlineFeature.ARTIST_PICTURES)
    internal val RELEASE_FEATURES: Set<OnlineFeature> = setOf(OnlineFeature.ALBUM_ARTWORK)
    internal val METADATA_FEATURES: Set<OnlineFeature> = setOf(OnlineFeature.METADATA)

    /**
     * Finding an album is part of both, and a request of its own for each: it is made for, and
     * authorized by, the one feature the user started it from.
     */
    internal val RELEASE_SEARCH_FEATURES: Set<OnlineFeature> = RELEASE_FEATURES + METADATA_FEATURES

    /** Every feature using MusicBrainz; they all share this descriptor's rate limit. */
    internal val FEATURES: Set<OnlineFeature> = ARTIST_FEATURES + RELEASE_FEATURES + METADATA_FEATURES

    private val ARTIST_PATHS = setOf(ARTIST_PATH, "$ARTIST_PATH/")
    private val RELEASE_PATHS = setOf(RELEASE_PATH, "$RELEASE_PATH/")

    /** Recordings are only searched, never looked up. */
    private val RECORDING_PATHS = setOf(RECORDING_PATH)

    val descriptor = OnlineProviderDescriptor(
        id = ID,
        displayName = DISPLAY_NAME,
        features = FEATURES,
        // Exactly the search paths and the lookup paths below them.
        endpointPolicy = OnlineEndpointPolicy(
            allowedHosts = setOf(HOST),
            allowedPaths = mapOf(HOST to ARTIST_PATHS + RELEASE_PATHS + RECORDING_PATHS)
        ),
        // One request at a time, starting at least 1 s after the previous one started and 250 ms
        // after it finished, so slow responses never cause a burst. MusicBrainz answers 503 when
        // the rate is exceeded and declines everything until it drops: without a Retry-After the
        // provider is left alone for 10 s plus up to 30% jitter. Nothing is retried automatically.
        ratePolicy = OnlineRatePolicy(
            minIntervalMillis = 1_000L,
            maxConcurrentRequests = 1,
            temporaryFailureCooldownMillis = 10_000L,
            cooldownJitterRatio = 0.3,
            minGapAfterCompletionMillis = 250L
        ),
        // What Sazanami sends: the track title, artist name, album title or search text the user
        // confirmed, MusicBrainz identifiers of artists, recordings and releases the user chose,
        // and with every request its User-Agent and the device's IP address. Never file names or
        // paths, local identifiers, audio, listening history or a track's duration, which is only
        // compared on the device.
        transmittedData = setOf(
            OnlineTransmittedData.TRACK_TITLE,
            OnlineTransmittedData.ARTIST_NAME,
            OnlineTransmittedData.ALBUM_TITLE,
            OnlineTransmittedData.SEARCH_TEXT,
            OnlineTransmittedData.CATALOG_IDENTIFIERS,
            OnlineTransmittedData.APP_IDENTITY_AND_IP_ADDRESS
        ),
        // Every artist field read here is MusicBrainz core data, dedicated to the public domain
        // under CC0 1.0, which requires no attribution (release fields: see the checkpoint above).
        // This describes MusicBrainz data only, never cover art. Search responses also carry
        // supplementary data (tags, ratings) under other terms; the parsers never read it, and no
        // annotation, tag or rating endpoint is used. MusicBrainz identifiers are still kept with
        // any picture found through them, so its source can always be traced and credited as a
        // courtesy.
        attribution = OnlineAttribution(
            sourceName = DISPLAY_NAME,
            sourceUrl = BASE_URL,
            license = "CC0 1.0",
            attributionRequired = false,
            sourceReferenceRequired = true
        ),
        // Candidate lists are public-domain data; the in-memory search cache may hold them.
        cachePolicy = OnlineSearchCachePolicy.Allowed,
        requiresIdentifyingUserAgent = true
    )

    /** No kind of request can be redirected to another kind's endpoint. */
    internal val artistEndpoints = descriptor.endpointPolicy.narrowedTo(mapOf(HOST to ARTIST_PATHS))
    internal val releaseEndpoints = descriptor.endpointPolicy.narrowedTo(mapOf(HOST to RELEASE_PATHS))
    internal val recordingSearchEndpoints = descriptor.endpointPolicy.narrowedTo(mapOf(HOST to RECORDING_PATHS))
    /** Lists of releases for metadata, whether searched for or those of a recording; no lookup. */
    internal val releaseListEndpoints = descriptor.endpointPolicy.narrowedTo(mapOf(HOST to setOf(RELEASE_PATH)))
    internal val releaseTracksEndpoints = descriptor.endpointPolicy.narrowedTo(mapOf(HOST to setOf("$RELEASE_PATH/")))
}
