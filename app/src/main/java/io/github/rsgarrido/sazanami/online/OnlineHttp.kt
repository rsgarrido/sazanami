package io.github.rsgarrido.sazanami.online

import io.github.rsgarrido.sazanami.BuildConfig
import io.github.rsgarrido.sazanami.ui.settings.SettingsLinks
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URISyntaxException
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * One GET request for an online feature. The URL must already be encoded; it is validated against
 * [endpointPolicy] before any connection, and so is every redirect.
 */
class OnlineHttpRequest(
    val feature: OnlineFeature,
    val url: String,
    val endpointPolicy: OnlineEndpointPolicy,
    /** Accepted media types (lowercase, without parameters), e.g. "application/json". */
    acceptedContentTypes: Set<String>,
    /** Hard limit on the decoded body size actually read, whatever Content-Length claims. */
    val maxResponseBytes: Long,
    headers: Map<String, String> = emptyMap()
) {
    val acceptedContentTypes: Set<String> = acceptedContentTypes.map { it.lowercase(Locale.ROOT) }.toSet()
    val headers: Map<String, String> = headers.toMap()

    init {
        require(this.acceptedContentTypes.isNotEmpty()) { "At least one content type is required" }
        require(maxResponseBytes in 1..MAX_RESPONSE_BYTES_LIMIT) { "Response limit out of range" }
        this.headers.forEach { (name, value) ->
            require(HEADER_NAME.matches(name)) { "Invalid header name" }
            require(name.lowercase(Locale.ROOT) !in RESERVED_HEADERS) { "Reserved header" }
            require(value.none { it == '\r' || it == '\n' || it == '\u0000' }) { "Invalid header value" }
        }
    }

    /** Never includes the URL or query, which may carry music metadata. */
    override fun toString(): String = "OnlineHttpRequest(feature=$feature)"

    companion object {
        /** Upper bound for any single response held by the transport. */
        const val MAX_RESPONSE_BYTES_LIMIT = 32L * 1024L * 1024L
        private val HEADER_NAME = Regex("^[A-Za-z0-9!#$%&'*+.^_`|~-]+$")
        private val RESERVED_HEADERS = setOf(
            "host", "user-agent", "cookie", "authorization", "proxy-authorization", "connection",
            "content-length", "transfer-encoding", "accept-encoding", "te", "upgrade"
        )
    }
}

/** Consumes a successful response body on the transport's I/O thread. */
interface OnlineBodyReader<T> {
    /**
     * Reads [body], a stream bounded by the request's limit; reading past the limit fails the
     * request. The stream is closed by the transport and must not be retained.
     */
    @Throws(IOException::class)
    fun read(body: InputStream, contentType: OnlineContentType): T

    /** Releases a result that is discarded because its authorization ended (e.g. a temp file). */
    fun discard(result: T) = Unit
}

object OnlineByteArrayReader : OnlineBodyReader<ByteArray> {
    override fun read(body: InputStream, contentType: OnlineContentType): ByteArray = body.readBytes()
}

/** A parsed Content-Type. */
class OnlineContentType internal constructor(val mediaType: String, val charset: String?) {
    override fun toString(): String = mediaType

    internal companion object {
        fun parse(value: String?): OnlineContentType? {
            if (value.isNullOrBlank()) return null
            val parts = value.split(';')
            val mediaType = parts.first().trim().lowercase(Locale.ROOT)
            if (!MEDIA_TYPE.matches(mediaType)) return null
            val charset = parts.drop(1)
                .map { it.trim() }
                .firstOrNull { it.startsWith("charset=", ignoreCase = true) }
                ?.substringAfter('=')
                ?.trim()
                ?.trim('"')
                ?.takeIf { it.isNotEmpty() }
            return OnlineContentType(mediaType, charset)
        }

        private val MEDIA_TYPE = Regex("^[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+$")
    }
}

/** Response headers with case-insensitive lookup. */
class OnlineResponseHeaders internal constructor(headers: Map<String?, List<String>>) {
    private val values: Map<String, List<String>> = headers.entries
        .filter { it.key != null }
        .groupBy({ it.key!!.lowercase(Locale.ROOT) }, { it.value })
        .mapValues { (_, lists) -> lists.flatten() }

    operator fun get(name: String): String? = values[name.lowercase(Locale.ROOT)]?.firstOrNull()

    fun values(name: String): List<String> = values[name.lowercase(Locale.ROOT)].orEmpty()

    val names: Set<String> get() = values.keys

    override fun toString(): String = "OnlineResponseHeaders(${values.size} names)"
}

/** A Retry-After instruction, resolved against the clock at the time the response arrived. */
class OnlineRetryAfter internal constructor(val delayMillis: Long) {
    override fun toString(): String = "OnlineRetryAfter(${delayMillis}ms)"

    internal companion object {
        /** RFC 9110: delay-seconds or an HTTP-date. Unparseable values are ignored. */
        fun parse(value: String?, nowMillis: Long): OnlineRetryAfter? {
            val trimmed = value?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            if (trimmed.all(Char::isDigit)) {
                val seconds = trimmed.toLongOrNull() ?: return OnlineRetryAfter(MAX_DELAY_MILLIS)
                return OnlineRetryAfter(minOf(seconds, MAX_DELAY_MILLIS / 1000L) * 1000L)
            }
            return try {
                val instant = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
                val delay = Duration.between(Instant.ofEpochMilli(nowMillis), instant).toMillis()
                OnlineRetryAfter(delay.coerceIn(0L, MAX_DELAY_MILLIS))
            } catch (_: DateTimeParseException) {
                null
            }
        }

        /** Instructions beyond a day are treated as a day; Session 4 decides what to do with them. */
        const val MAX_DELAY_MILLIS = 24L * 60L * 60L * 1000L
    }
}

enum class OnlineFailureReason {
    /** No valid ticket for this feature, or the ticket was for another feature. */
    NOT_AUTHORIZED,
    /** Authorization ended while the request was in progress; any result was discarded. */
    AUTHORIZATION_REVOKED,
    ENDPOINT_REJECTED,
    REDIRECT_REJECTED,
    TOO_MANY_REDIRECTS,
    REDIRECT_LOOP,
    /** The unmetered-only preference cannot be satisfied (metered, or metering unknown). */
    NETWORK_RESTRICTED,
    OFFLINE,
    TIMEOUT,
    CONNECTION_FAILED,
    RESPONSE_TOO_LARGE,
    UNEXPECTED_CONTENT_TYPE,
    /** The body reader could not interpret the response. */
    MALFORMED_RESPONSE,
    /**
     * The provider asked to be left alone (Retry-After or a temporary failure) for longer than
     * the provider's maximum wait. No request was sent; see [OnlineHttpResult.Failure.retryAfter].
     */
    PROVIDER_COOLDOWN,
    /** The temporary download area has no room for this response's size limit. Nothing was sent. */
    STORAGE_LIMIT
}

/** Results never carry the request URL. */
sealed class OnlineHttpResult<out T> {
    class Success<T> internal constructor(
        val body: T,
        val statusCode: Int,
        val contentType: OnlineContentType,
        val headers: OnlineResponseHeaders,
        /** Host that served the final response after redirects. */
        val host: String
    ) : OnlineHttpResult<T>() {
        override fun toString(): String = "Success(status=$statusCode, type=$contentType, host=$host)"
    }

    /** A completed, unsuccessful HTTP exchange. The body is not read. Nothing is retried. */
    class HttpError internal constructor(
        val statusCode: Int,
        val retryAfter: OnlineRetryAfter?,
        val headers: OnlineResponseHeaders,
        val host: String
    ) : OnlineHttpResult<Nothing>() {
        val isRateLimited: Boolean get() = statusCode == 429
        /** Statuses that usually clear on their own; whether and when to retry is Session 4's call. */
        val isTemporary: Boolean get() = statusCode in TEMPORARY_STATUSES

        override fun toString(): String = "HttpError(status=$statusCode, retryAfter=$retryAfter, host=$host)"
    }

    class Failure internal constructor(
        val reason: OnlineFailureReason,
        val cause: Throwable? = null,
        /** When the provider may be asked again; set for [OnlineFailureReason.PROVIDER_COOLDOWN]. */
        val retryAfter: OnlineRetryAfter? = null
    ) : OnlineHttpResult<Nothing>() {
        override fun toString(): String = "Failure($reason${cause?.let { ", ${it.javaClass.simpleName}" }.orEmpty()})"
    }

    private companion object {
        val TEMPORARY_STATUSES = setOf(408, 425, 429, 500, 502, 503, 504)
    }
}

/** Transport-wide settings; providers never override the User-Agent. */
class OnlineTransportConfig(
    val userAgent: String = OnlineUserAgent.DEFAULT,
    val connectTimeoutMillis: Int = 10_000,
    val readTimeoutMillis: Int = 15_000,
    /** Deadline for the whole request, including redirects and reading the body. */
    val callTimeoutMillis: Long = 45_000L,
    val maxRedirects: Int = 5
) {
    init {
        require(userAgent.isNotBlank() && userAgent.none { it == '\r' || it == '\n' })
        require(connectTimeoutMillis > 0 && readTimeoutMillis > 0 && callTimeoutMillis > 0)
        require(maxRedirects in 0..10)
    }
}

/** Identifies the app, its version and where to reach the project. No device or user data. */
object OnlineUserAgent {
    fun build(appName: String, version: String, contactUrl: String): String =
        "$appName/$version (+$contactUrl)"

    val DEFAULT: String = build("Sazanami", BuildConfig.VERSION_NAME, SettingsLinks.REPOSITORY)

    /**
     * True for "Name/version (contact)" with a contact that is an absolute HTTPS URL (optionally
     * prefixed by "+") or an e-mail address, as MusicBrainz and Wikimedia ask of API clients.
     * Generic library or browser identities never qualify.
     */
    fun isIdentifying(userAgent: String): Boolean {
        val match = IDENTIFYING_PATTERN.matchEntire(userAgent) ?: return false
        val contact = match.groupValues[1].trim().removePrefix("+")
        if (contact.isEmpty() || contact.any(Char::isWhitespace)) return false
        if ('@' in contact) return EMAIL_PATTERN.matches(contact)
        val uri = try {
            URI(contact)
        } catch (_: URISyntaxException) {
            return false
        }
        return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrEmpty() && uri.rawUserInfo == null
    }

    private val IDENTIFYING_PATTERN =
        Regex("^[A-Za-z][A-Za-z0-9._-]{0,63}/[A-Za-z0-9][A-Za-z0-9._+-]{0,63} \\(([^()]{1,256})\\)( [\\x21-\\x7E ]{0,256})?$")
    private val EMAIL_PATTERN = Regex("^[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+$")
}
