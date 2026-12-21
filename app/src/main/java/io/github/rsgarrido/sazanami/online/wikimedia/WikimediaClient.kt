package io.github.rsgarrido.sazanami.online.wikimedia

import io.github.rsgarrido.sazanami.online.OnlineHttpResult
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineResponseHeaders
import io.github.rsgarrido.sazanami.online.OnlineRetryAfter
import io.github.rsgarrido.sazanami.online.OnlineStagedFile
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailures
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogRequest
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.catalog.WikidataEntityId

/**
 * Wikidata and Wikimedia Commons requests, available only inside an explicitly started operation
 * of [io.github.rsgarrido.sazanami.online.OnlineOperationManager]. Every request goes through the
 * shared Wikimedia throttle (one at a time across all Wikimedia hosts) and the online transport.
 * Each call sends at most one request and never retries.
 *
 * Rate limits are honored whether they arrive as HTTP 429/503 (handled by the throttle) or as an
 * API error inside a successful response, which is reported to the throttle here. Nothing is
 * cached, logged, downloaded or saved here.
 */
object WikimediaClient {
    private val RATE_LIMIT_STATUSES = setOf(429)
    private val RATE_LIMIT_ERRORS = setOf("ratelimited", "maxlag")
    private const val NO_SUCH_ENTITY = "no-such-entity"

    /** The Commons files an item states as its image (P18), preferred first. */
    suspend fun imageFiles(scope: OnlineOperationScope, entity: WikidataEntityId): OnlineCatalogResult<WikidataImageFiles> =
        when (val result = claims(scope, entity, WikidataEntityProperty.IMAGE)) {
            is OnlineCatalogResult.Found -> {
                val files = result.value.values.mapNotNull(CommonsFileName::parse).distinct()
                val accepted = files.take(MAX_IMAGE_FILES)
                OnlineCatalogResult.Found(
                    WikidataImageFiles(
                        entity = entity,
                        files = accepted,
                        skippedStatements = result.value.skippedStatements + (result.value.values.size - files.size),
                        truncated = result.value.truncated || files.size > accepted.size
                    )
                )
            }
            OnlineCatalogResult.NotFound -> OnlineCatalogResult.NotFound
            is OnlineCatalogResult.Failed -> result
        }

    /** The MusicBrainz artists an item links to (P434), for confirming a MusicBrainz link both ways. */
    suspend fun musicBrainzArtists(scope: OnlineOperationScope, entity: WikidataEntityId): OnlineCatalogResult<List<MusicBrainzId>> =
        when (val result = claims(scope, entity, WikidataEntityProperty.MUSICBRAINZ_ARTIST_ID)) {
            is OnlineCatalogResult.Found -> OnlineCatalogResult.Found(result.value.values.mapNotNull(MusicBrainzId::parse).distinct())
            OnlineCatalogResult.NotFound -> OnlineCatalogResult.NotFound
            is OnlineCatalogResult.Failed -> result
        }

    /** Information and a [width] thumbnail URL for up to [WikimediaRequests.MAX_FILES_PER_REQUEST] files. */
    suspend fun imageInfo(
        scope: OnlineOperationScope,
        files: List<CommonsFileName>,
        width: WikimediaThumbnailWidth
    ): OnlineCatalogResult<CommonsImageInfoPage> {
        val request = when (val built = WikimediaRequests.imageInfo(scope.feature, files, width)) {
            is OnlineCatalogRequest.Invalid -> return OnlineCatalogFailures.invalidRequest()
            is OnlineCatalogRequest.Valid -> built.request
        }
        val requested = files.distinct()
        return when (val result = scope.request(WikimediaProvider.descriptor, request, CommonsImageInfoReader(requested, width))) {
            is OnlineHttpResult.Success -> when (val body = result.body) {
                is WikimediaApiResponse.Data -> OnlineCatalogResult.Found(body.value)
                is WikimediaApiResponse.Error -> apiFailure(scope, body.code, result.headers)
            }
            is OnlineHttpResult.HttpError -> OnlineCatalogResult.Failed(OnlineCatalogFailures.http(result, RATE_LIMIT_STATUSES))
            is OnlineHttpResult.Failure -> OnlineCatalogResult.Failed(OnlineCatalogFailures.transport(result))
        }
    }

    /**
     * Downloads one rendered thumbnail into the operation's staging. The transport accepts only
     * JPEG, PNG or WebP bodies of at most [WikimediaProvider.MAX_THUMBNAIL_BYTES] from the upload
     * host's Commons media path; what the bytes actually are is for the caller to verify. The
     * staged file is deleted if the operation fails, is cancelled or loses authorization.
     */
    suspend fun thumbnail(scope: OnlineOperationScope, thumbnail: CommonsThumbnail): OnlineCatalogResult<OnlineStagedFile> {
        val request = when (val built = WikimediaRequests.thumbnail(scope.feature, thumbnail)) {
            is OnlineCatalogRequest.Invalid -> return OnlineCatalogFailures.invalidRequest()
            is OnlineCatalogRequest.Valid -> built.request
        }
        return when (val result = scope.stage(WikimediaProvider.descriptor, request)) {
            is OnlineHttpResult.Success -> OnlineCatalogResult.Found(result.body)
            is OnlineHttpResult.HttpError -> if (result.statusCode == HTTP_NOT_FOUND) {
                OnlineCatalogResult.NotFound
            } else {
                OnlineCatalogResult.Failed(OnlineCatalogFailures.http(result, RATE_LIMIT_STATUSES))
            }
            is OnlineHttpResult.Failure -> OnlineCatalogResult.Failed(OnlineCatalogFailures.transport(result))
        }
    }

    private suspend fun claims(
        scope: OnlineOperationScope,
        entity: WikidataEntityId,
        property: WikidataEntityProperty
    ): OnlineCatalogResult<WikidataClaimValues> {
        val request = when (val built = WikimediaRequests.entityClaims(scope.feature, entity, property)) {
            is OnlineCatalogRequest.Invalid -> return OnlineCatalogFailures.invalidRequest()
            is OnlineCatalogRequest.Valid -> built.request
        }
        return when (val result = scope.request(WikimediaProvider.descriptor, request, WikidataClaimsReader(property))) {
            is OnlineHttpResult.Success -> when (val body = result.body) {
                is WikimediaApiResponse.Data -> OnlineCatalogResult.Found(body.value)
                is WikimediaApiResponse.Error -> apiFailure(scope, body.code, result.headers)
            }
            is OnlineHttpResult.HttpError -> OnlineCatalogResult.Failed(OnlineCatalogFailures.http(result, RATE_LIMIT_STATUSES))
            is OnlineHttpResult.Failure -> OnlineCatalogResult.Failed(OnlineCatalogFailures.transport(result))
        }
    }

    private fun apiFailure(
        scope: OnlineOperationScope,
        code: String,
        headers: OnlineResponseHeaders
    ): OnlineCatalogResult<Nothing> = when (code) {
        NO_SUCH_ENTITY -> OnlineCatalogResult.NotFound
        in RATE_LIMIT_ERRORS -> {
            val retryAfter = OnlineRetryAfter.parse(headers["Retry-After"], System.currentTimeMillis())
            // Later requests wait as after an HTTP 429; this one is not retried.
            scope.recordProviderCooldown(WikimediaProvider.descriptor, retryAfter)
            OnlineCatalogResult.Failed(
                OnlineCatalogFailure(
                    OnlineCatalogFailureReason.RATE_LIMITED,
                    retryAfter = retryAfter
                        ?: OnlineRetryAfter(WikimediaProvider.descriptor.ratePolicy.temporaryFailureCooldownMillis)
                )
            )
        }
        else -> OnlineCatalogResult.Failed(OnlineCatalogFailure(OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE))
    }

    /** Image statements considered per item; items rarely state more than one or two. */
    const val MAX_IMAGE_FILES = 5

    private const val HTTP_NOT_FOUND = 404
}
