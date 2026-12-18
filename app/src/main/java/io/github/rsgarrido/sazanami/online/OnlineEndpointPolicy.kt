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
 */
class OnlineEndpointPolicy(allowedHosts: Set<String>) {
    val allowedHosts: Set<String> = allowedHosts.toSet()

    init {
        require(this.allowedHosts.isNotEmpty()) { "An endpoint policy needs at least one host" }
        this.allowedHosts.forEach { host ->
            require(HOST_PATTERN.matches(host)) { "Allowlisted hosts must be lowercase DNS names" }
        }
    }

    /** Validates an absolute request URL. */
    fun validate(url: String): OnlineEndpoint {
        val uri = try {
            URI(url)
        } catch (_: URISyntaxException) {
            throw OnlineEndpointRejectedException("Malformed URL")
        }
        return validate(uri)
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
        return validate(target)
    }

    private fun validate(uri: URI): OnlineEndpoint {
        if (!uri.isAbsolute || uri.isOpaque) throw OnlineEndpointRejectedException("Not an absolute URL")
        if (!uri.scheme.equals(HTTPS, ignoreCase = true)) throw OnlineEndpointRejectedException("Not HTTPS")
        if (uri.rawUserInfo != null) throw OnlineEndpointRejectedException("URL credentials are not allowed")
        if (uri.rawFragment != null) throw OnlineEndpointRejectedException("URL fragments are not allowed")
        if (uri.port != -1 && uri.port != DEFAULT_HTTPS_PORT) throw OnlineEndpointRejectedException("Port not allowed")
        val host = uri.host?.lowercase(Locale.ROOT)
            ?: throw OnlineEndpointRejectedException("Missing or invalid host")
        if (host !in allowedHosts) throw OnlineEndpointRejectedException("Host not allowed")
        // The authority must be exactly the host (optionally with :443); nothing else may hide in it.
        val authority = uri.rawAuthority?.lowercase(Locale.ROOT)
        if (authority != host && authority != "$host:$DEFAULT_HTTPS_PORT") {
            throw OnlineEndpointRejectedException("Unexpected URL authority")
        }

        val path = uri.rawPath.takeUnless { it.isNullOrEmpty() } ?: "/"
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
        return OnlineEndpoint(host, normalizedUri, url)
    }

    private companion object {
        const val HTTPS = "https"
        const val DEFAULT_HTTPS_PORT = 443
        val HOST_PATTERN = Regex("^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$")
    }
}

/** A validated endpoint. Its string form names only the host, so it is safe to log. */
class OnlineEndpoint internal constructor(
    val host: String,
    internal val uri: URI,
    internal val url: URL
) {
    override fun toString(): String = "OnlineEndpoint(host=$host)"
}

/** The message describes the rule that failed, never the rejected URL. */
class OnlineEndpointRejectedException(reason: String) : IllegalArgumentException(reason)
