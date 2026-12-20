package io.github.rsgarrido.sazanami.online.catalog

import io.github.rsgarrido.sazanami.online.OnlineFailureReason
import io.github.rsgarrido.sazanami.online.OnlineHttpRequest
import io.github.rsgarrido.sazanami.online.OnlineHttpResult
import io.github.rsgarrido.sazanami.online.OnlineRetryAfter

/**
 * Why a catalog request (MusicBrainz, Wikidata, Wikimedia Commons) produced no usable answer.
 * Localized messages are a later concern.
 */
enum class OnlineCatalogFailureReason {
    /** The query failed local validation (nothing was sent), or the provider rejected it. */
    INVALID_REQUEST,
    NOT_AUTHORIZED,
    AUTHORIZATION_REVOKED,
    OFFLINE,
    /** The unmetered-only preference cannot be satisfied. */
    NETWORK_RESTRICTED,
    /** The connection failed or timed out. */
    CONNECTION_FAILED,
    /** The provider refused the request because of its rate limit. */
    RATE_LIMITED,
    /** The provider's cooldown exceeds the maximum wait, so no request was sent. */
    PROVIDER_COOLDOWN,
    /** A temporary provider failure. */
    PROVIDER_UNAVAILABLE,
    /** The body could not be interpreted as the documented response. */
    MALFORMED_RESPONSE,
    /** An unexpected status, content type, size, redirect or provider error code. */
    UNSUPPORTED_RESPONSE,
    /** The temporary download area has no room for a download. Nothing was sent. */
    STORAGE_LIMIT
}

class OnlineCatalogFailure internal constructor(
    val reason: OnlineCatalogFailureReason,
    /** The HTTP status when the provider answered with an error status. */
    val statusCode: Int? = null,
    /** When the provider may be asked again; never earlier than the provider requested. */
    val retryAfter: OnlineRetryAfter? = null
) {
    override fun toString(): String = "OnlineCatalogFailure($reason, status=$statusCode, retryAfter=$retryAfter)"
}

/**
 * Outcome of one catalog request. An empty search result is [Found], not [NotFound]: [NotFound]
 * means the provider has no record for an identifier that was asked for.
 */
sealed class OnlineCatalogResult<out T> {
    class Found<T> internal constructor(val value: T) : OnlineCatalogResult<T>() {
        override fun toString(): String = "Found($value)"
    }

    data object NotFound : OnlineCatalogResult<Nothing>()

    class Failed internal constructor(val failure: OnlineCatalogFailure) : OnlineCatalogResult<Nothing>() {
        override fun toString(): String = "Failed($failure)"
    }
}

/** Why a query was refused locally. Nothing is ever sent for an invalid query. */
enum class OnlineCatalogQueryProblem {
    MISSING_SEARCH_TEXT,
    /** Longer than the request builder's limit, in code points. */
    TEXT_TOO_LONG,
    /** Control characters or invalid UTF-16. */
    INVALID_CHARACTERS,
    INVALID_LIMIT,
    /** No item was given where at least one is required. */
    NO_ITEMS,
    TOO_MANY_ITEMS
}

sealed class OnlineCatalogRequest {
    class Valid internal constructor(val request: OnlineHttpRequest) : OnlineCatalogRequest() {
        override fun toString(): String = "Valid"
    }

    class Invalid internal constructor(val problem: OnlineCatalogQueryProblem) : OnlineCatalogRequest() {
        override fun toString(): String = "Invalid($problem)"
    }
}

/** Classification shared by the catalog clients. Error bodies are never read or assumed JSON. */
internal object OnlineCatalogFailures {
    fun invalidRequest() = OnlineCatalogResult.Failed(OnlineCatalogFailure(OnlineCatalogFailureReason.INVALID_REQUEST))

    /**
     * By status and Retry-After only. [rateLimitStatuses] are the statuses the provider documents
     * for its rate limit (MusicBrainz uses 503, Wikimedia 429).
     */
    fun http(error: OnlineHttpResult.HttpError, rateLimitStatuses: Set<Int>): OnlineCatalogFailure {
        val reason = when {
            error.statusCode == HTTP_BAD_REQUEST -> OnlineCatalogFailureReason.INVALID_REQUEST
            error.statusCode in rateLimitStatuses -> OnlineCatalogFailureReason.RATE_LIMITED
            error.isTemporary -> OnlineCatalogFailureReason.PROVIDER_UNAVAILABLE
            else -> OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE
        }
        return OnlineCatalogFailure(reason, error.statusCode, error.retryAfter)
    }

    fun transport(failure: OnlineHttpResult.Failure): OnlineCatalogFailure {
        val reason = when (failure.reason) {
            OnlineFailureReason.NOT_AUTHORIZED -> OnlineCatalogFailureReason.NOT_AUTHORIZED
            OnlineFailureReason.AUTHORIZATION_REVOKED -> OnlineCatalogFailureReason.AUTHORIZATION_REVOKED
            // Builders only produce allowlisted URLs, so this would be a defect in the request.
            OnlineFailureReason.ENDPOINT_REJECTED -> OnlineCatalogFailureReason.INVALID_REQUEST
            OnlineFailureReason.REDIRECT_REJECTED,
            OnlineFailureReason.TOO_MANY_REDIRECTS,
            OnlineFailureReason.REDIRECT_LOOP,
            OnlineFailureReason.RESPONSE_TOO_LARGE,
            OnlineFailureReason.UNEXPECTED_CONTENT_TYPE -> OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE
            OnlineFailureReason.MALFORMED_RESPONSE -> OnlineCatalogFailureReason.MALFORMED_RESPONSE
            OnlineFailureReason.NETWORK_RESTRICTED -> OnlineCatalogFailureReason.NETWORK_RESTRICTED
            OnlineFailureReason.OFFLINE -> OnlineCatalogFailureReason.OFFLINE
            OnlineFailureReason.TIMEOUT,
            OnlineFailureReason.CONNECTION_FAILED -> OnlineCatalogFailureReason.CONNECTION_FAILED
            OnlineFailureReason.PROVIDER_COOLDOWN -> OnlineCatalogFailureReason.PROVIDER_COOLDOWN
            OnlineFailureReason.STORAGE_LIMIT -> OnlineCatalogFailureReason.STORAGE_LIMIT
        }
        return OnlineCatalogFailure(reason, retryAfter = failure.retryAfter)
    }

    private const val HTTP_BAD_REQUEST = 400
}
