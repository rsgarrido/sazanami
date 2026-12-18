package io.github.rsgarrido.sazanami.localonly

import java.io.IOException

/**
 * Local-only resource policy for playback and artwork rendering.
 *
 * These paths must never reach the network, whether or not optional online features are
 * enabled: future online requests use their own authorized transport and render from local files.
 *
 * The policy is an allowlist of the schemes Sazanami actually produces. Matching is exact and
 * case-sensitive on purpose: Media3's DefaultDataSource and Coil's fetchers route schemes with
 * exact lowercase comparisons, so accepting e.g. "CONTENT" here would let a value through that the
 * downstream router does not treat as local. Anything else (http, https, rtmp, rtsp, udp, data,
 * mixed case or malformed schemes) is rejected.
 */
object LocalResourcePolicy {
    /** MediaStore and FileProvider URIs, including Sazanami's own artwork providers. */
    const val SCHEME_CONTENT = "content"
    /** App-private and folder artwork files, and Media3 local file playback. */
    const val SCHEME_FILE = "file"
    /** Bundled drawable resources, e.g. editor sample artwork. */
    const val SCHEME_ANDROID_RESOURCE = "android.resource"

    private val LOCAL_SCHEMES = setOf(SCHEME_CONTENT, SCHEME_FILE, SCHEME_ANDROID_RESOURCE)

    /** A null or empty scheme is a bare path, which Media3 and Coil both open as a local file. */
    fun isLocalScheme(scheme: String?): Boolean = scheme.isNullOrEmpty() || scheme in LOCAL_SCHEMES

    fun requireLocalScheme(scheme: String?) {
        if (!isLocalScheme(scheme)) throw RemoteResourceRejectedException(scheme)
    }
}

/**
 * Raised when a playback or artwork path is asked to open a non-local resource. It is an
 * [IOException] so Media3 and Coil report it as an ordinary load failure. The message carries
 * only the scheme, never the full URI.
 */
class RemoteResourceRejectedException(
    val scheme: String?,
    detail: String = "Non-local resource rejected"
) : IOException("$detail (scheme=${describeScheme(scheme)})")

private fun describeScheme(scheme: String?): String = when {
    scheme == null -> "none"
    scheme.length > MAX_REPORTED_SCHEME_LENGTH -> scheme.take(MAX_REPORTED_SCHEME_LENGTH) + "…"
    else -> scheme
}

private const val MAX_REPORTED_SCHEME_LENGTH = 32
