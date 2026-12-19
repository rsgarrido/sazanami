package io.github.rsgarrido.sazanami.online.lyrics

import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineHttpRequest
import java.net.URLEncoder

/**
 * An exact lookup (GET /api/get). Values must come from the song's own metadata; callers never
 * derive them from file names. [durationMillis] is sent as whole seconds, which LRCLIB requires
 * to be between 1 and 3600.
 */
class LrclibLookupQuery(
    val trackName: String,
    val artistName: String,
    val albumName: String? = null,
    val durationMillis: Long? = null
) {
    /** Never includes the metadata. */
    override fun toString(): String = "LrclibLookupQuery"
}

/** A broader search (GET /api/search). Exactly one form is sent; they are never combined. */
sealed class LrclibSearchQuery {
    /** Structured search by metadata fields. LRCLIB's search takes no duration. */
    class Fields(
        val trackName: String,
        val artistName: String? = null,
        val albumName: String? = null
    ) : LrclibSearchQuery() {
        override fun toString(): String = "LrclibSearchQuery.Fields"
    }

    /** Free text the user explicitly entered, matched against any field. */
    class Keywords(val text: String) : LrclibSearchQuery() {
        override fun toString(): String = "LrclibSearchQuery.Keywords"
    }
}

enum class LrclibQueryProblem {
    MISSING_TRACK_NAME,
    MISSING_ARTIST_NAME,
    MISSING_SEARCH_TEXT,
    /** A value is longer than [LrclibRequests.MAX_TEXT_LENGTH] code points. */
    TEXT_TOO_LONG,
    /** A value contains control characters or invalid UTF-16. */
    INVALID_CHARACTERS,
    /** The duration does not round to 1..3600 seconds. */
    INVALID_DURATION
}

sealed class LrclibRequestResult {
    class Valid internal constructor(val request: OnlineHttpRequest) : LrclibRequestResult()

    /** Nothing may be sent; the caller has to correct the query. */
    class Invalid internal constructor(val problem: LrclibQueryProblem) : LrclibRequestResult() {
        override fun toString(): String = "Invalid($problem)"
    }
}

/**
 * Builds LRCLIB requests. The scheme, host and path are fixed; every value is trimmed, validated
 * and percent-encoded as UTF-8 (spaces as %20), so no value can add a parameter or change the
 * endpoint, while international characters and punctuation reach LRCLIB unchanged. An invalid
 * value, including an optional one, rejects the whole query rather than being dropped silently.
 * Only documented parameters are sent, and nothing about local files or the device.
 */
object LrclibRequests {
    const val MAX_TEXT_LENGTH = 256
    const val MIN_DURATION_SECONDS = 1L
    const val MAX_DURATION_SECONDS = 3_600L

    internal const val TRACK_NAME = "track_name"
    internal const val ARTIST_NAME = "artist_name"
    internal const val ALBUM_NAME = "album_name"
    internal const val DURATION = "duration"
    internal const val QUERY = "q"

    fun lookup(query: LrclibLookupQuery): LrclibRequestResult {
        val parameters = try {
            buildList<Pair<String, String>> {
                add(TRACK_NAME to required(query.trackName, LrclibQueryProblem.MISSING_TRACK_NAME))
                add(ARTIST_NAME to required(query.artistName, LrclibQueryProblem.MISSING_ARTIST_NAME))
                optional(query.albumName)?.let { add(ALBUM_NAME to it) }
                query.durationMillis?.let { add(DURATION to durationSeconds(it).toString()) }
            }
        } catch (invalid: InvalidQuery) {
            return LrclibRequestResult.Invalid(invalid.problem)
        }
        return LrclibRequestResult.Valid(
            request(LrclibProvider.LOOKUP_PATH, parameters, LrclibProvider.MAX_LOOKUP_RESPONSE_BYTES)
        )
    }

    fun search(query: LrclibSearchQuery): LrclibRequestResult {
        val parameters = try {
            when (query) {
                is LrclibSearchQuery.Fields -> buildList<Pair<String, String>> {
                    add(TRACK_NAME to required(query.trackName, LrclibQueryProblem.MISSING_TRACK_NAME))
                    optional(query.artistName)?.let { add(ARTIST_NAME to it) }
                    optional(query.albumName)?.let { add(ALBUM_NAME to it) }
                }
                is LrclibSearchQuery.Keywords ->
                    listOf(QUERY to required(query.text, LrclibQueryProblem.MISSING_SEARCH_TEXT))
            }
        } catch (invalid: InvalidQuery) {
            return LrclibRequestResult.Invalid(invalid.problem)
        }
        return LrclibRequestResult.Valid(
            request(LrclibProvider.SEARCH_PATH, parameters, LrclibProvider.MAX_SEARCH_RESPONSE_BYTES)
        )
    }

    private fun request(path: String, parameters: List<Pair<String, String>>, maxResponseBytes: Long): OnlineHttpRequest {
        val query = parameters.joinToString("&") { (name, value) -> "$name=${encode(value)}" }
        return OnlineHttpRequest(
            feature = OnlineFeature.LYRICS,
            url = "${LrclibProvider.BASE_URL}$path?$query",
            endpointPolicy = LrclibProvider.descriptor.endpointPolicy,
            acceptedContentTypes = setOf(LrclibProvider.JSON),
            maxResponseBytes = maxResponseBytes
        )
    }

    private class InvalidQuery(val problem: LrclibQueryProblem) : Exception(null, null, false, false)

    private fun required(value: String, missing: LrclibQueryProblem): String =
        optional(value) ?: throw InvalidQuery(missing)

    /** Trimmed and validated; null when absent or blank. */
    private fun optional(value: String?): String? {
        val trimmed = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (!isWellFormed(trimmed)) throw InvalidQuery(LrclibQueryProblem.INVALID_CHARACTERS)
        if (trimmed.codePointCount(0, trimmed.length) > MAX_TEXT_LENGTH) {
            throw InvalidQuery(LrclibQueryProblem.TEXT_TOO_LONG)
        }
        return trimmed
    }

    /** No control characters and no unpaired surrogates (which UTF-8 encoding would replace). */
    private fun isWellFormed(value: String): Boolean {
        var i = 0
        while (i < value.length) {
            val c = value[i]
            when {
                Character.isISOControl(c) -> return false
                Character.isHighSurrogate(c) -> {
                    if (i + 1 >= value.length || !Character.isLowSurrogate(value[i + 1])) return false
                    i++
                }
                Character.isLowSurrogate(c) -> return false
            }
            i++
        }
        return true
    }

    /** Rounded to the nearest second, then checked against LRCLIB's documented range. */
    private fun durationSeconds(millis: Long): Long {
        // Bounds checked before rounding, so the arithmetic cannot overflow.
        if (millis < 0L || millis >= (MAX_DURATION_SECONDS + 1L) * 1000L) {
            throw InvalidQuery(LrclibQueryProblem.INVALID_DURATION)
        }
        val seconds = (millis + 500L) / 1000L
        if (seconds !in MIN_DURATION_SECONDS..MAX_DURATION_SECONDS) {
            throw InvalidQuery(LrclibQueryProblem.INVALID_DURATION)
        }
        return seconds
    }

    // URLEncoder escapes everything but A-Z a-z 0-9 . - * _ and writes spaces as '+'. A literal
    // '+' is already escaped as %2B at that point, so replacing '+' affects spaces only.
    internal fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
}
