package io.github.rsgarrido.sazanami.online.coverart

import io.github.rsgarrido.sazanami.online.OnlineHttpResult
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineStagedFile
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailures
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult

/**
 * Cover Art Archive requests, available only inside an explicitly started album artwork operation
 * of [io.github.rsgarrido.sazanami.online.OnlineOperationManager]: the [OnlineOperationScope]
 * carries the authorization, and every request goes through the provider's throttle and the online
 * transport. Each call makes at most one request (with its redirects) and never retries.
 *
 * Not offered in any build yet; see [CoverArtArchiveProvider].
 */
object CoverArtArchiveClient {
    /** The archive reports exceeding its rate limit with 503 (and 429 is treated alike). */
    private val RATE_LIMIT_STATUSES = setOf(429, 503)
    private const val HTTP_NOT_FOUND = 404

    /**
     * What is listed for the release the user chose. [OnlineCatalogResult.NotFound] means the
     * archive has no artwork for this release; no other edition is tried.
     */
    suspend fun listArtwork(scope: OnlineOperationScope, release: MusicBrainzId): OnlineCatalogResult<CoverArtListing> {
        val request = CoverArtRequests.listing(scope.feature, release)
        return outcome(scope.request(CoverArtArchiveProvider.descriptor, request, CoverArtListingReader(release)))
    }

    /**
     * Downloads one listed image into the operation's staging. The bytes are unverified: use
     * [CoverArtDownloader]. A size the listing did not name is refused and nothing is sent.
     */
    suspend fun stageImage(
        scope: OnlineOperationScope,
        image: CoverArtImage,
        size: CoverArtSize
    ): OnlineCatalogResult<OnlineStagedFile> {
        val request = CoverArtRequests.image(scope.feature, image.release, image.id, size)
        if (size !in image.availableSizes) return OnlineCatalogFailures.invalidRequest()
        return outcome(scope.stage(CoverArtArchiveProvider.descriptor, request))
    }

    private fun <T> outcome(result: OnlineHttpResult<T>): OnlineCatalogResult<T> = when (result) {
        is OnlineHttpResult.Success -> OnlineCatalogResult.Found(result.body)
        is OnlineHttpResult.HttpError -> if (result.statusCode == HTTP_NOT_FOUND) {
            OnlineCatalogResult.NotFound
        } else {
            OnlineCatalogResult.Failed(OnlineCatalogFailures.http(result, RATE_LIMIT_STATUSES))
        }
        is OnlineHttpResult.Failure -> OnlineCatalogResult.Failed(OnlineCatalogFailures.transport(result))
    }
}
