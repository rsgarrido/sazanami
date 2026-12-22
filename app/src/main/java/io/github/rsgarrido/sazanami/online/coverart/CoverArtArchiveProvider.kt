package io.github.rsgarrido.sazanami.online.coverart

import io.github.rsgarrido.sazanami.online.OnlineAttribution
import io.github.rsgarrido.sazanami.online.OnlineEndpointPolicy
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineProviderDescriptor
import io.github.rsgarrido.sazanami.online.OnlineRatePolicy
import io.github.rsgarrido.sazanami.online.OnlineSearchCachePolicy
import io.github.rsgarrido.sazanami.online.OnlineTransmittedData
import io.github.rsgarrido.sazanami.online.images.OnlineImageInspector

/**
 * The Cover Art Archive (coverartarchive.org), a project of MusicBrainz and the Internet Archive,
 * through its keyless read API. Only two endpoints are used: the artwork listing of one release
 * (GET /release/{mbid}) and one image of it at a documented thumbnail size
 * (GET /release/{mbid}/{image id}-{250|500|1200}). Originals, the "front" and "back" shortcuts and
 * release groups, whose artwork is chosen from another edition, are not used.
 *
 * NOT APPROVED FOR ANY RELEASE. The integration is approved for implementation and synthetic
 * testing only; the album artwork availability offers it in no build. Open before it may be:
 *
 * - Storage redirects. Requests are answered with a redirect to archive.org (see
 *   [CoverArtRequests] for the exact destinations accepted). archive.org is expected to redirect
 *   again to individual storage hosts whose names are not documented by the Cover Art Archive.
 *   Those are refused, so real downloads are expected to fail until they have been reviewed.
 * - Redirects that name http: rather than https: are refused, as are redirects to the item of
 *   another release, which releases merged in MusicBrainz may be answered with.
 * - Rights. The artwork belongs to its rights holders. The Cover Art Archive states no license for
 *   an image, and neither its availability nor a community approval is a permission. Whether and
 *   how it may be stored, backed up or embedded has to be settled, with the attribution to show.
 * - The usage conditions of the Internet Archive, which receives each request after the redirect.
 */
object CoverArtArchiveProvider {
    const val ID = "cover_art_archive"
    const val DISPLAY_NAME = "Cover Art Archive"
    const val HOST = "coverartarchive.org"

    /** Where artwork is stored. Reached only by redirect, never requested. */
    internal const val ARCHIVE_HOST = "archive.org"
    internal const val BASE_URL = "https://$HOST"
    internal const val RELEASE_PATH = "/release/"
    internal const val ARCHIVE_DOWNLOAD_PATH = "/download/"
    internal const val JSON = "application/json"

    /** Thumbnails are JPEG files, whatever the format of the original. */
    internal const val JPEG = "image/jpeg"

    /** The listing of one release; even large box sets describe a few hundred images at most. */
    const val MAX_LISTING_RESPONSE_BYTES = 1024L * 1024L

    /** One thumbnail of at most 1200 pixels. */
    const val MAX_IMAGE_BYTES = OnlineImageInspector.MAX_BYTES

    internal val FEATURES: Set<OnlineFeature> = setOf(OnlineFeature.ALBUM_ARTWORK)

    val descriptor = OnlineProviderDescriptor(
        id = ID,
        displayName = DISPLAY_NAME,
        features = FEATURES,
        // The archive entry only limits what a request may name as its own destination: this
        // policy itself follows no redirect there.
        endpointPolicy = OnlineEndpointPolicy(
            allowedHosts = setOf(HOST),
            allowedPaths = mapOf(HOST to setOf(RELEASE_PATH)),
            redirectOnlyPaths = mapOf(ARCHIVE_HOST to setOf(ARCHIVE_DOWNLOAD_PATH))
        ),
        // One request (with its redirects) at a time, at least 1 s after the previous one started
        // and 250 ms after it finished. A rate limit or temporary failure of either host, reported
        // with 503, leaves both alone for the time it states, or 10 s, plus up to 30% jitter.
        // Nothing is retried automatically.
        ratePolicy = OnlineRatePolicy(
            minIntervalMillis = 1_000L,
            maxConcurrentRequests = 1,
            temporaryFailureCooldownMillis = 10_000L,
            cooldownJitterRatio = 0.3,
            minGapAfterCompletionMillis = 250L
        ),
        // The identifiers of the release and image the user chose, and with every request the
        // User-Agent and IP address, which archive.org receives as well.
        transmittedData = setOf(
            OnlineTransmittedData.CATALOG_IDENTIFIERS,
            OnlineTransmittedData.APP_IDENTITY_AND_IP_ADDRESS
        ),
        // No license is stated for the images, so none is claimed; see the open points above.
        attribution = OnlineAttribution(
            sourceName = DISPLAY_NAME,
            sourceUrl = BASE_URL,
            license = null,
            attributionRequired = true,
            sourceReferenceRequired = true
        ),
        cachePolicy = OnlineSearchCachePolicy.Disabled,
        requiresIdentifyingUserAgent = true
    )
}
