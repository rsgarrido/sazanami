package io.github.rsgarrido.sazanami.online.coverart

import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineHttpRequest
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId

/**
 * Builds Cover Art Archive requests from validated identifiers and fixed sizes. URLs found in a
 * listing are never used.
 *
 * Each request has an endpoint policy of its own that reaches exactly its URL and follows a
 * redirect only to the archive.org file that stores what was asked for:
 *
 * - listing: /download/mbid-{release}/index.json
 * - image: /download/mbid-{release}/mbid-{release}-{image}-{size}.jpg, as the API documentation
 *   shows, or /download/mbid-{release}/mbid-{release}-{image}_thumb{size}.jpg, an older name of
 *   the same thumbnail. Which one is in use has not been verified, so exactly these two are
 *   accepted. The original has no size in its name and matches neither.
 *
 * A redirect to another release, image, size, file or host is refused before connecting to it.
 */
object CoverArtRequests {
    fun listing(feature: OnlineFeature, release: MusicBrainzId): OnlineHttpRequest = request(
        feature = feature,
        path = "${CoverArtArchiveProvider.RELEASE_PATH}${release.value}",
        storedAs = setOf("${item(release)}/index.json"),
        contentType = CoverArtArchiveProvider.JSON,
        maxResponseBytes = CoverArtArchiveProvider.MAX_LISTING_RESPONSE_BYTES
    )

    fun image(
        feature: OnlineFeature,
        release: MusicBrainzId,
        image: CoverArtImageId,
        size: CoverArtSize
    ): OnlineHttpRequest = request(
        feature = feature,
        path = "${CoverArtArchiveProvider.RELEASE_PATH}${release.value}/${image.value}-${size.pixels}",
        storedAs = "${item(release)}/mbid-${release.value}-${image.value}".let { file ->
            setOf("$file-${size.pixels}.jpg", "${file}_thumb${size.pixels}.jpg")
        },
        contentType = CoverArtArchiveProvider.JPEG,
        maxResponseBytes = CoverArtArchiveProvider.MAX_IMAGE_BYTES
    )

    /** The Internet Archive item holding the artwork of one release. */
    private fun item(release: MusicBrainzId) = "${CoverArtArchiveProvider.ARCHIVE_DOWNLOAD_PATH}mbid-${release.value}"

    private fun request(
        feature: OnlineFeature,
        path: String,
        storedAs: Set<String>,
        contentType: String,
        maxResponseBytes: Long
    ): OnlineHttpRequest {
        require(feature in CoverArtArchiveProvider.FEATURES) { "Not a feature that uses album artwork" }
        return OnlineHttpRequest(
            feature = feature,
            url = "${CoverArtArchiveProvider.BASE_URL}$path",
            endpointPolicy = CoverArtArchiveProvider.descriptor.endpointPolicy.narrowedTo(
                paths = mapOf(CoverArtArchiveProvider.HOST to setOf(path)),
                redirectOnly = mapOf(CoverArtArchiveProvider.ARCHIVE_HOST to storedAs)
            ),
            acceptedContentTypes = setOf(contentType),
            maxResponseBytes = maxResponseBytes
        )
    }
}
