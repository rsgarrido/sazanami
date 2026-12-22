package io.github.rsgarrido.sazanami.online

import java.net.MalformedURLException
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.util.Locale

/**
 * Which endpoints one provider may reach: HTTPS on the default port, to an exact host in the
 * allowlist. Subdomains are never implied: "api.example.org" does not allow "example.org", and
 * "example.org" does not allow "cdn.example.org". Concrete provider policies are added with their
 * providers; every redirect destination is validated with the same policy before connecting.
 *
 * A host may also restrict its paths ([allowedPaths]): an entry ending in "/" allows any longer
 * path below it, any other entry allows exactly that path. Paths with dot segments, empty
 * segments or encoded separators are never accepted for such a host, so a rule cannot be escaped
 * by path tricks. A host without an entry accepts any path.
 *
 * A provider with several kinds of requests can give each a policy of its own with [narrowedTo],
 * so a redirect cannot lead from one kind of endpoint to another. Narrowing never adds access.
 *
 * [redirectOnlyPaths] names further hosts that can never be requested, only reached by a redirect,
 * and only at an exact path without a query. An entry ending in "/" there grants nothing itself:
 * it is the outer limit within which [narrowedTo] can name the exact destinations of one request.
 * A provider's own policy with such an entry therefore still follows no redirect to that host.
 */
class OnlineEndpointPolicy private constructor(
    allowedHosts: Set<String>,
    allowedPaths: Map<String, Set<String>>,
    redirectOnlyPaths: Map<String, Set<String>>,
    private val narrowedFrom: OnlineEndpointPolicy?
) {
    constructor(
        allowedHosts: Set<String>,
        allowedPaths: Map<String, Set<String>> = emptyMap(),
        redirectOnlyPaths: Map<String, Set<String>> = emptyMap()
    ) : this(allowedHosts, allowedPaths, redirectOnlyPaths, narrowedFrom = null)

    val allowedHosts: Set<String> = allowedHosts.toSet()
    val allowedPaths: Map<String, Set<String>> = allowedPaths.mapValues { (_, paths) -> paths.toSet() }
    val redirectOnlyPaths: Map<String, Set<String>> = redirectOnlyPaths.mapValues { (_, paths) -> paths.toSet() }

    init {
        require(this.allowedHosts.isNotEmpty()) { "An endpoint policy needs at least one host" }
        (this.allowedHosts + this.redirectOnlyPaths.keys).forEach { host ->
            require(HOST_PATTERN.matches(host)) { "Allowlisted hosts must be lowercase DNS names" }
        }
        this.allowedPaths.keys.forEach { host ->
            require(host in this.allowedHosts) { "Path rules need an allowlisted host" }
        }
        this.redirectOnlyPaths.keys.forEach { host ->
            require(host !in this.allowedHosts) { "A redirect-only host cannot also be requested" }
        }
        (this.allowedPaths.values + this.redirectOnlyPaths.values).forEach { paths ->
            require(paths.isNotEmpty()) { "A path rule set needs at least one path" }
            paths.forEach { path ->
                require(PATH_RULE_PATTERN.matches(path) && isPlainPath(path)) { "Path rules are plain absolute paths" }
            }
        }
    }

    /**
     * A policy reaching only [paths], which must name hosts of this policy and lie within its path
     * rules, and following redirects only to them and to [redirectOnly], which must likewise lie
     * within [redirectOnlyPaths]. The result [isWithin] this policy.
     */
    internal fun narrowedTo(
        paths: Map<String, Set<String>>,
        redirectOnly: Map<String, Set<String>> = emptyMap()
    ): OnlineEndpointPolicy {
        paths.forEach { (host, rules) ->
            require(host in allowedHosts) { "Narrowing cannot add a host" }
            val outer = allowedPaths[host] ?: return@forEach
            require(isCovered(rules, outer)) { "Narrowing cannot add a path" }
        }
        redirectOnly.forEach { (host, rules) ->
            require(isCovered(rules, redirectOnlyPaths[host].orEmpty())) { "Narrowing cannot add a redirect destination" }
        }
        return OnlineEndpointPolicy(paths.keys, paths, redirectOnly, narrowedFrom = this)
    }

    /** True for [other] itself and for policies made from it with [narrowedTo]. */
    internal fun isWithin(other: OnlineEndpointPolicy): Boolean =
        this === other || narrowedFrom?.isWithin(other) == true

    /** Validates an absolute request URL. Redirect-only hosts are never accepted here. */
    fun validate(url: String): OnlineEndpoint {
        val uri = try {
            URI(url)
        } catch (_: URISyntaxException) {
            throw OnlineEndpointRejectedException("Malformed URL")
        }
        return validate(uri, isRedirect = false)
    }

    /** Resolves a redirect Location against [from] and validates the destination. */
    fun resolveRedirect(from: OnlineEndpoint, location: String): OnlineEndpoint {
        if (location.isBlank()) throw OnlineEndpointRejectedException("Empty redirect location")
        val target = try {
            from.uri.resolve(URI(location.trim()))
        } catch (_: URISyntaxException) {
            throw OnlineEndpointRejectedException("Malformed redirect location")
        } catch (_: IllegalArgumentException) {
            throw OnlineEndpointRejectedException("Malformed redirect location")
        }
        return validate(target, isRedirect = true)
    }

    private fun validate(uri: URI, isRedirect: Boolean): OnlineEndpoint {
        if (!uri.isAbsolute || uri.isOpaque) throw OnlineEndpointRejectedException("Not an absolute URL")
        if (!uri.scheme.equals(HTTPS, ignoreCase = true)) throw OnlineEndpointRejectedException("Not HTTPS")
        if (uri.rawUserInfo != null) throw OnlineEndpointRejectedException("URL credentials are not allowed")
        if (uri.rawFragment != null) throw OnlineEndpointRejectedException("URL fragments are not allowed")
        if (uri.port != -1 && uri.port != DEFAULT_HTTPS_PORT) throw OnlineEndpointRejectedException("Port not allowed")
        val host = uri.host?.lowercase(Locale.ROOT)
            ?: throw OnlineEndpointRejectedException("Missing or invalid host")
        val redirectOnlyRules = if (isRedirect) redirectOnlyPaths[host] else null
        if (host !in allowedHosts && redirectOnlyRules == null) throw OnlineEndpointRejectedException("Host not allowed")
        // The authority must be exactly the host (optionally with :443); nothing else may hide in it.
        val authority = uri.rawAuthority?.lowercase(Locale.ROOT)
        if (authority != host && authority != "$host:$DEFAULT_HTTPS_PORT") {
            throw OnlineEndpointRejectedException("Unexpected URL authority")
        }

        val path = uri.rawPath.takeUnless { it.isNullOrEmpty() } ?: "/"
        if (redirectOnlyRules != null) {
            // One exact, plain path: entries ending in "/" are limits for narrowing, not grants.
            if (path.endsWith("/") || path !in redirectOnlyRules) throw OnlineEndpointRejectedException("Path not allowed")
            if (uri.rawQuery != null) throw OnlineEndpointRejectedException("Query not allowed")
        }
        allowedPaths[host]?.let { rules ->
            if (!isPathAllowed(path, rules)) throw OnlineEndpointRejectedException("Path not allowed")
        }
        val normalized = buildString {
            append(HTTPS).append("://").append(host).append(path)
            uri.rawQuery?.let { append('?').append(it) }
        }
        val normalizedUri = try {
            URI(normalized)
        } catch (_: URISyntaxException) {
            throw OnlineEndpointRejectedException("Malformed URL")
        }
        val url = try {
            URL(normalizedUri.toASCIIString())
        } catch (_: MalformedURLException) {
            throw OnlineEndpointRejectedException("Malformed URL")
        }
        // Re-check with the parser the connection will use, so the two parsers cannot disagree.
        if (url.protocol != HTTPS || url.host.lowercase(Locale.ROOT) != host ||
            url.userInfo != null || url.port != -1
        ) {
            throw OnlineEndpointRejectedException("Inconsistent URL")
        }
        return OnlineEndpoint(host, normalizedUri, url, isRedirectOnly = redirectOnlyRules != null)
    }

    private companion object {
        const val HTTPS = "https"
        const val DEFAULT_HTTPS_PORT = 443
        val PATH_RULE_PATTERN = Regex("^/[A-Za-z0-9._~/-]*$")
        val ENCODED_SEPARATOR = Regex("(?i)%(2f|5c)")
        val ENCODED_DOT = Regex("(?i)%2e")

        /** Every rule equals an [outer] rule or lies below one ending in "/". */
        fun isCovered(rules: Set<String>, outer: Set<String>): Boolean =
            rules.all { rule -> outer.any { rule == it || (it.endsWith("/") && rule.startsWith(it)) } }

        fun isPathAllowed(rawPath: String, rules: Set<String>): Boolean {
            if (!isPlainPath(rawPath) || ENCODED_SEPARATOR.containsMatchIn(rawPath) || '\\' in rawPath) return false
            return rules.any { rule ->
                if (rule.endsWith("/")) rawPath.length > rule.length && rawPath.startsWith(rule) else rawPath == rule
            }
        }

        /** No empty, "." or ".." segment (also when the dots are percent-encoded). */
        fun isPlainPath(path: String): Boolean {
            if (!path.startsWith("/")) return false
            val segments = path.substring(1).split('/')
            return segments.withIndex().none { (index, segment) ->
                val decodedDots = ENCODED_DOT.replace(segment, ".")
                // A trailing empty segment is the "/" that ends a prefix rule or directory path.
                (segment.isEmpty() && index != segments.lastIndex) || decodedDots == "." || decodedDots == ".."
            }
        }
        val HOST_PATTERN = Regex("^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$")
    }
}

/** A validated endpoint. Its string form names only the host, so it is safe to log. */
class OnlineEndpoint internal constructor(
    val host: String,
    internal val uri: URI,
    internal val url: URL,
    /** Reached by a redirect to a host that is not itself part of the provider's API. */
    internal val isRedirectOnly: Boolean = false
) {
    override fun toString(): String = "OnlineEndpoint(host=$host)"
}

/** The message describes the rule that failed, never the rejected URL. */
class OnlineEndpointRejectedException(reason: String) : IllegalArgumentException(reason)
