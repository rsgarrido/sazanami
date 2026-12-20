package io.github.rsgarrido.sazanami.online.lyrics

import io.github.rsgarrido.sazanami.online.OnlineRetryAfter

/**
 * Lyrics content offered by one provider record, kept exactly as the provider returned it. It is
 * a candidate only: nothing here is selected, converted, saved or applied automatically.
 *
 * Word-level timing formats a provider may also offer (such as LRCLIB's Lyricsfile) are not
 * represented, and no flag about them is taken as a statement about [Available.synced].
 */
sealed class OnlineLyricsContent {
    /** The provider marks the track as instrumental. Identified, but not saveable initially. */
    data object Instrumental : OnlineLyricsContent()

    /** Not marked instrumental, yet the record carries neither plain nor synchronized lyrics. */
    data object Unavailable : OnlineLyricsContent()

    /**
     * At least one of [plain] and [synced] is present. [synced] is the provider's
     * line-synchronized LRC text, unverified and unmodified (Unicode and timing tags included).
     */
    class Available(val plain: String?, val synced: String?) : OnlineLyricsContent() {
        init {
            require(plain != null || synced != null) { "Available content needs lyrics" }
        }

        /** Never includes lyrics text. */
        override fun toString(): String = "Available(plain=${plain != null}, synced=${synced != null})"
    }
}

/**
 * One provider record, independent of the provider's response format. Matching, ranking,
 * previews and persistence are later concerns; [providerId] and [recordId] are what a future
 * saved copy would cite as its source.
 */
class OnlineLyricsCandidate(
    val providerId: String,
    /** The provider's own record identifier; never a local identifier. */
    val recordId: String,
    val trackName: String,
    val artistName: String,
    val albumName: String?,
    /** As reported by the provider; null when absent or unknown. */
    val durationMillis: Long?,
    val content: OnlineLyricsContent
) {
    /** Never includes music metadata or lyrics. */
    override fun toString(): String = "OnlineLyricsCandidate($providerId:$recordId, $content)"
}

/** Why a lyrics request produced no usable answer. Localized messages are a later concern. */
enum class OnlineLyricsFailureReason {
    /** The query failed local validation (nothing was sent), or the provider rejected it (400). */
    INVALID_REQUEST,
    NOT_AUTHORIZED,
    AUTHORIZATION_REVOKED,
    OFFLINE,
    /** The unmetered-only preference cannot be satisfied. */
    NETWORK_RESTRICTED,
    /** The connection failed or timed out. */
    CONNECTION_FAILED,
    /** The provider refused the request because of its rate limit (429). */
    RATE_LIMITED,
    /** The provider's cooldown exceeds the maximum wait, so no request was sent. */
    PROVIDER_COOLDOWN,
    /** A temporary provider failure, such as 500 or 503. */
    PROVIDER_UNAVAILABLE,
    /** The body could not be interpreted as the documented response. */
    MALFORMED_RESPONSE,
    /** An unexpected status, content type, size or redirect. */
    UNSUPPORTED_RESPONSE
}

class OnlineLyricsFailure internal constructor(
    val reason: OnlineLyricsFailureReason,
    /** The HTTP status when the provider answered with an error status. */
    val statusCode: Int? = null,
    /** When the provider may be asked again; never earlier than the provider requested. */
    val retryAfter: OnlineRetryAfter? = null
) {
    override fun toString(): String = "OnlineLyricsFailure($reason, status=$statusCode, retryAfter=$retryAfter)"
}

/** Outcome of an exact lookup. */
sealed class OnlineLyricsLookupResult {
    class Found internal constructor(val candidate: OnlineLyricsCandidate) : OnlineLyricsLookupResult() {
        override fun toString(): String = "Found($candidate)"
    }

    /** The provider has no record for this track. */
    data object NotFound : OnlineLyricsLookupResult()

    class Failed internal constructor(val failure: OnlineLyricsFailure) : OnlineLyricsLookupResult() {
        override fun toString(): String = "Failed($failure)"
    }
}

/** Outcome of a broader search. An empty [Results] is a valid answer, not a failure. */
sealed class OnlineLyricsSearchResult {
    class Results internal constructor(
        val candidates: List<OnlineLyricsCandidate>,
        /** Records that were present but malformed, and therefore left out. */
        val skippedRecords: Int,
        /** True if the provider returned more records than are accepted; the rest were ignored. */
        val truncated: Boolean
    ) : OnlineLyricsSearchResult() {
        override fun toString(): String =
            "Results(${candidates.size} candidates, skipped=$skippedRecords, truncated=$truncated)"
    }

    class Failed internal constructor(val failure: OnlineLyricsFailure) : OnlineLyricsSearchResult() {
        override fun toString(): String = "Failed($failure)"
    }
}
