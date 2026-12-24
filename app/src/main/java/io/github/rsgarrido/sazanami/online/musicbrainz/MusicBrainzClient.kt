package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.OnlineHttpResult
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailures
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogRequest
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult

/**
 * MusicBrainz requests, available only inside an explicitly started operation of
 * [io.github.rsgarrido.sazanami.online.OnlineOperationManager]: the [OnlineOperationScope] carries
 * the feature's authorization, and every request goes through the shared MusicBrainz throttle and
 * the online transport. Each call sends at most one request and never retries.
 *
 * Artist requests are for [MusicBrainzProvider.ARTIST_FEATURES], release lookup for
 * [MusicBrainzProvider.RELEASE_FEATURES], recordings, their releases and tracks for
 * [MusicBrainzProvider.METADATA_FEATURES], and release search for either of the last two
 * ([MusicBrainzProvider.RELEASE_SEARCH_FEATURES]): the operation's feature is what the request is
 * made for, and one feature's consent never covers another's requests. Cancelling the operation
 * cancels the request; if authorization ends, the scope throws and no result is returned. Nothing
 * is cached, logged or saved here.
 */
object MusicBrainzClient {
    /** MusicBrainz reports exceeding its rate limit with 503 (and 429 is treated alike). */
    private val RATE_LIMIT_STATUSES = setOf(429, 503)
    private const val HTTP_NOT_FOUND = 404

    /** Text-only candidates; an empty page means MusicBrainz found nothing. */
    suspend fun searchArtists(
        scope: OnlineOperationScope,
        query: MusicBrainzArtistSearchQuery
    ): OnlineCatalogResult<MusicBrainzArtistSearchPage> {
        val request = when (val built = MusicBrainzRequests.searchArtists(scope.feature, query)) {
            is OnlineCatalogRequest.Invalid -> return OnlineCatalogFailures.invalidRequest()
            is OnlineCatalogRequest.Valid -> built.request
        }
        return when (val result = scope.request(MusicBrainzProvider.descriptor, request, MusicBrainzSearchReader)) {
            is OnlineHttpResult.Success -> OnlineCatalogResult.Found(result.body)
            is OnlineHttpResult.HttpError -> OnlineCatalogResult.Failed(OnlineCatalogFailures.http(result, RATE_LIMIT_STATUSES))
            is OnlineHttpResult.Failure -> OnlineCatalogResult.Failed(OnlineCatalogFailures.transport(result))
        }
    }

    /** The artist the user explicitly chose; [OnlineCatalogResult.NotFound] if MusicBrainz has no such artist. */
    suspend fun lookupArtist(
        scope: OnlineOperationScope,
        artist: MusicBrainzId
    ): OnlineCatalogResult<MusicBrainzArtistDetails> {
        val request = when (val built = MusicBrainzRequests.lookupArtist(scope.feature, artist)) {
            is OnlineCatalogRequest.Invalid -> return OnlineCatalogFailures.invalidRequest()
            is OnlineCatalogRequest.Valid -> built.request
        }
        return when (val result = scope.request(MusicBrainzProvider.descriptor, request, MusicBrainzLookupReader(artist))) {
            is OnlineHttpResult.Success -> OnlineCatalogResult.Found(result.body)
            is OnlineHttpResult.HttpError -> if (result.statusCode == HTTP_NOT_FOUND) {
                OnlineCatalogResult.NotFound
            } else {
                OnlineCatalogResult.Failed(OnlineCatalogFailures.http(result, RATE_LIMIT_STATUSES))
            }
            is OnlineHttpResult.Failure -> OnlineCatalogResult.Failed(OnlineCatalogFailures.transport(result))
        }
    }

    /**
     * Text-only candidates, each an individual release; an empty page means MusicBrainz found
     * nothing. Nothing is selected, no broader search follows, and no artwork is looked up. With an
     * [offset] it is one page of a list, which continues at [MusicBrainzReleaseSearchPage.nextOffset]
     * only when the user asks for more.
     */
    suspend fun searchReleases(
        scope: OnlineOperationScope,
        query: MusicBrainzReleaseSearchQuery,
        offset: Int? = null
    ): OnlineCatalogResult<MusicBrainzReleaseSearchPage> {
        val request = when (val built = MusicBrainzRequests.searchReleases(scope.feature, query, offset)) {
            is OnlineCatalogRequest.Invalid -> return OnlineCatalogFailures.invalidRequest()
            is OnlineCatalogRequest.Valid -> built.request
        }
        val reader = if (offset == null) MusicBrainzReleaseSearchReader else MusicBrainzReleaseSearchPageReader(offset, query.limit)
        return when (val result = scope.request(MusicBrainzProvider.descriptor, request, reader)) {
            is OnlineHttpResult.Success -> OnlineCatalogResult.Found(result.body)
            is OnlineHttpResult.HttpError -> OnlineCatalogResult.Failed(OnlineCatalogFailures.http(result, RATE_LIMIT_STATUSES))
            is OnlineHttpResult.Failure -> OnlineCatalogResult.Failed(OnlineCatalogFailures.transport(result))
        }
    }

    /**
     * Recordings matching all of [query], from record [offset] on; an empty page means there are no
     * (more) matches. Nothing is selected, and neither a broader search nor another page follows.
     */
    suspend fun searchRecordings(
        scope: OnlineOperationScope,
        query: MusicBrainzRecordingSearchQuery,
        offset: Int = 0
    ): OnlineCatalogResult<MusicBrainzRecordingSearchPage> {
        val request = when (val built = MusicBrainzRequests.searchRecordings(scope.feature, query, offset)) {
            is OnlineCatalogRequest.Invalid -> return OnlineCatalogFailures.invalidRequest()
            is OnlineCatalogRequest.Valid -> built.request
        }
        val reader = MusicBrainzRecordingSearchReader(offset, query.limit)
        return when (val result = scope.request(MusicBrainzProvider.descriptor, request, reader)) {
            is OnlineHttpResult.Success -> OnlineCatalogResult.Found(result.body)
            is OnlineHttpResult.HttpError -> OnlineCatalogResult.Failed(OnlineCatalogFailures.http(result, RATE_LIMIT_STATUSES))
            is OnlineHttpResult.Failure -> OnlineCatalogResult.Failed(OnlineCatalogFailures.transport(result))
        }
    }

    /**
     * One page of the releases [recording] is on, from record [offset] on. The next page, which is
     * only requested when the user asks for it, starts at [MusicBrainzReleaseBrowsePage.nextOffset].
     */
    suspend fun browseReleases(
        scope: OnlineOperationScope,
        recording: MusicBrainzId,
        offset: Int = 0,
        limit: Int = MusicBrainzRequests.MAX_SEARCH_LIMIT
    ): OnlineCatalogResult<MusicBrainzReleaseBrowsePage> {
        val request = when (val built = MusicBrainzRequests.browseReleases(scope.feature, recording, offset, limit)) {
            is OnlineCatalogRequest.Invalid -> return OnlineCatalogFailures.invalidRequest()
            is OnlineCatalogRequest.Valid -> built.request
        }
        return when (val result = scope.request(MusicBrainzProvider.descriptor, request, MusicBrainzReleaseBrowseReader(offset, limit))) {
            is OnlineHttpResult.Success -> OnlineCatalogResult.Found(result.body)
            is OnlineHttpResult.HttpError -> if (result.statusCode == HTTP_NOT_FOUND) {
                OnlineCatalogResult.NotFound
            } else {
                OnlineCatalogResult.Failed(OnlineCatalogFailures.http(result, RATE_LIMIT_STATUSES))
            }
            is OnlineHttpResult.Failure -> OnlineCatalogResult.Failed(OnlineCatalogFailures.transport(result))
        }
    }

    /** The release the user explicitly chose with all of its tracks; otherwise as [lookupRelease]. */
    suspend fun lookupReleaseTracks(
        scope: OnlineOperationScope,
        release: MusicBrainzId
    ): OnlineCatalogResult<MusicBrainzReleaseTracksLookup> {
        val request = when (val built = MusicBrainzRequests.lookupReleaseTracks(scope.feature, release)) {
            is OnlineCatalogRequest.Invalid -> return OnlineCatalogFailures.invalidRequest()
            is OnlineCatalogRequest.Valid -> built.request
        }
        return when (val result = scope.request(MusicBrainzProvider.descriptor, request, MusicBrainzReleaseTracksReader(release))) {
            is OnlineHttpResult.Success -> OnlineCatalogResult.Found(result.body)
            is OnlineHttpResult.HttpError -> if (result.statusCode == HTTP_NOT_FOUND) {
                OnlineCatalogResult.NotFound
            } else {
                OnlineCatalogResult.Failed(OnlineCatalogFailures.http(result, RATE_LIMIT_STATUSES))
            }
            is OnlineHttpResult.Failure -> OnlineCatalogResult.Failed(OnlineCatalogFailures.transport(result))
        }
    }

    /**
     * The release the user explicitly chose; [OnlineCatalogResult.NotFound] if MusicBrainz has no
     * such release. Another release in its place is reported as
     * [MusicBrainzReleaseLookup.DifferentRelease] and never looked up or adopted here.
     */
    suspend fun lookupRelease(
        scope: OnlineOperationScope,
        release: MusicBrainzId
    ): OnlineCatalogResult<MusicBrainzReleaseLookup> {
        val request = when (val built = MusicBrainzRequests.lookupRelease(scope.feature, release)) {
            is OnlineCatalogRequest.Invalid -> return OnlineCatalogFailures.invalidRequest()
            is OnlineCatalogRequest.Valid -> built.request
        }
        return when (val result = scope.request(MusicBrainzProvider.descriptor, request, MusicBrainzReleaseLookupReader(release))) {
            is OnlineHttpResult.Success -> OnlineCatalogResult.Found(result.body)
            is OnlineHttpResult.HttpError -> if (result.statusCode == HTTP_NOT_FOUND) {
                OnlineCatalogResult.NotFound
            } else {
                OnlineCatalogResult.Failed(OnlineCatalogFailures.http(result, RATE_LIMIT_STATUSES))
            }
            is OnlineHttpResult.Failure -> OnlineCatalogResult.Failed(OnlineCatalogFailures.transport(result))
        }
    }
}
