package io.github.rsgarrido.sazanami.online.lyrics

import io.github.rsgarrido.sazanami.online.OnlineFailureReason
import io.github.rsgarrido.sazanami.online.OnlineHttpResult
import io.github.rsgarrido.sazanami.online.OnlineOperationScope

/**
 * LRCLIB requests, available only inside an explicitly started operation of
 * [io.github.rsgarrido.sazanami.online.OnlineOperationManager]: the [OnlineOperationScope] carries
 * the lyrics authorization, and every request goes through the manager's shared throttle and the
 * online transport. Each call sends at most one request and never retries. Lookup and search
 * are separate operations; deciding when to use which is left to the caller.
 *
 * Cancelling the operation cancels the request (CancellationException propagates). If the lyrics
 * authorization ends, the scope throws and the operation finishes as not authorized; no result
 * is returned. Nothing is cached, logged, saved or applied here.
 */
object LrclibClient {
    suspend fun lookup(scope: OnlineOperationScope, query: LrclibLookupQuery): OnlineLyricsLookupResult {
        val request = when (val built = LrclibRequests.lookup(query)) {
            is LrclibRequestResult.Invalid -> return OnlineLyricsLookupResult.Failed(invalidRequest())
            is LrclibRequestResult.Valid -> built.request
        }
        return when (val result = scope.request(LrclibProvider.descriptor, request, LrclibLookupReader)) {
            is OnlineHttpResult.Success -> OnlineLyricsLookupResult.Found(result.body)
            is OnlineHttpResult.HttpError ->
                if (result.statusCode == HTTP_NOT_FOUND) {
                    OnlineLyricsLookupResult.NotFound
                } else {
                    OnlineLyricsLookupResult.Failed(httpFailure(result))
                }
            is OnlineHttpResult.Failure -> OnlineLyricsLookupResult.Failed(transportFailure(result))
        }
    }

    /** An empty [OnlineLyricsSearchResult.Results] means LRCLIB found nothing. */
    suspend fun search(scope: OnlineOperationScope, query: LrclibSearchQuery): OnlineLyricsSearchResult {
        val request = when (val built = LrclibRequests.search(query)) {
            is LrclibRequestResult.Invalid -> return OnlineLyricsSearchResult.Failed(invalidRequest())
            is LrclibRequestResult.Valid -> built.request
        }
        return when (val result = scope.request(LrclibProvider.descriptor, request, LrclibSearchReader)) {
            is OnlineHttpResult.Success -> result.body.let { page ->
                OnlineLyricsSearchResult.Results(page.candidates, page.skippedRecords, page.truncated)
            }
            // Search reports "nothing found" as an empty array, so 404 is not expected here.
            is OnlineHttpResult.HttpError -> OnlineLyricsSearchResult.Failed(httpFailure(result))
            is OnlineHttpResult.Failure -> OnlineLyricsSearchResult.Failed(transportFailure(result))
        }
    }

    private fun invalidRequest() = OnlineLyricsFailure(OnlineLyricsFailureReason.INVALID_REQUEST)

    /** Classified by status and Retry-After only: error bodies are never read or assumed JSON. */
    internal fun httpFailure(error: OnlineHttpResult.HttpError): OnlineLyricsFailure {
        val reason = when {
            error.statusCode == HTTP_BAD_REQUEST -> OnlineLyricsFailureReason.INVALID_REQUEST
            error.isRateLimited -> OnlineLyricsFailureReason.RATE_LIMITED
            error.isTemporary -> OnlineLyricsFailureReason.PROVIDER_UNAVAILABLE
            else -> OnlineLyricsFailureReason.UNSUPPORTED_RESPONSE
        }
        return OnlineLyricsFailure(reason, error.statusCode, error.retryAfter)
    }

    internal fun transportFailure(failure: OnlineHttpResult.Failure): OnlineLyricsFailure {
        val reason = when (failure.reason) {
            OnlineFailureReason.NOT_AUTHORIZED -> OnlineLyricsFailureReason.NOT_AUTHORIZED
            OnlineFailureReason.AUTHORIZATION_REVOKED -> OnlineLyricsFailureReason.AUTHORIZATION_REVOKED
            // The builder only produces lrclib.net URLs, so this would be a defect in the request.
            OnlineFailureReason.ENDPOINT_REJECTED -> OnlineLyricsFailureReason.INVALID_REQUEST
            OnlineFailureReason.REDIRECT_REJECTED,
            OnlineFailureReason.TOO_MANY_REDIRECTS,
            OnlineFailureReason.REDIRECT_LOOP,
            OnlineFailureReason.RESPONSE_TOO_LARGE,
            OnlineFailureReason.UNEXPECTED_CONTENT_TYPE -> OnlineLyricsFailureReason.UNSUPPORTED_RESPONSE
            OnlineFailureReason.MALFORMED_RESPONSE -> OnlineLyricsFailureReason.MALFORMED_RESPONSE
            OnlineFailureReason.NETWORK_RESTRICTED -> OnlineLyricsFailureReason.NETWORK_RESTRICTED
            OnlineFailureReason.OFFLINE -> OnlineLyricsFailureReason.OFFLINE
            OnlineFailureReason.TIMEOUT,
            OnlineFailureReason.CONNECTION_FAILED -> OnlineLyricsFailureReason.CONNECTION_FAILED
            OnlineFailureReason.PROVIDER_COOLDOWN -> OnlineLyricsFailureReason.PROVIDER_COOLDOWN
            // Only staged downloads reserve storage; these requests never do.
            OnlineFailureReason.STORAGE_LIMIT -> OnlineLyricsFailureReason.CONNECTION_FAILED
        }
        return OnlineLyricsFailure(reason, retryAfter = failure.retryAfter)
    }

    private const val HTTP_BAD_REQUEST = 400
    private const val HTTP_NOT_FOUND = 404
}
