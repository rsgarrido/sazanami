package io.github.rsgarrido.sazanami.online

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** What the transport asks a connector to open. Redirects are never followed by the connector. */
class OnlineConnectionRequest internal constructor(
    val url: URL,
    val headers: Map<String, String>,
    val connectTimeoutMillis: Int,
    val readTimeoutMillis: Int
) {
    override fun toString(): String = "OnlineConnectionRequest(host=${url.host})"
}

/** Creates exchanges. Injectable so tests never touch the network. */
interface OnlineHttpConnector {
    /** Prepares an exchange without performing I/O, so it can be cancelled before it connects. */
    @Throws(IOException::class)
    fun prepare(request: OnlineConnectionRequest): OnlineHttpExchange
}

/** One HTTP GET exchange. */
interface OnlineHttpExchange : Closeable {
    /** Blocking: sends the request and reads the status line and headers. */
    @Throws(IOException::class)
    fun connect()

    val statusCode: Int
    val headers: Map<String?, List<String>>

    fun header(name: String): String?

    /** Blocking body stream; only called for a successful status. */
    @Throws(IOException::class)
    fun body(): InputStream

    /**
     * Aborts the exchange from any thread, unblocking a pending connect or read. Idempotent.
     */
    fun cancel()

    /** Releases the stream and connection. Idempotent. */
    override fun close()
}

/**
 * Production connector: the platform [HttpsURLConnection] with its default TLS socket factory,
 * certificate validation and hostname verification, none of which is customized. Automatic
 * redirects and the HTTP cache are disabled; the transport validates every hop itself.
 */
class HttpsUrlConnectionConnector : OnlineHttpConnector {
    override fun prepare(request: OnlineConnectionRequest): OnlineHttpExchange {
        val connection = request.url.openConnection() as? HttpsURLConnection
            ?: throw IOException("Only HTTPS connections are supported")
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.allowUserInteraction = false
        connection.requestMethod = "GET"
        connection.connectTimeout = request.connectTimeoutMillis
        connection.readTimeout = request.readTimeoutMillis
        request.headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
        return HttpsUrlConnectionExchange(connection)
    }
}

internal class HttpsUrlConnectionExchange(internal val connection: HttpsURLConnection) : OnlineHttpExchange {
    @Volatile private var stream: InputStream? = null
    @Volatile private var status = -1

    override fun connect() {
        connection.connect()
        status = connection.responseCode
    }

    override val statusCode: Int get() = status

    override val headers: Map<String?, List<String>> get() = connection.headerFields.orEmpty()

    override fun header(name: String): String? = connection.getHeaderField(name)

    override fun body(): InputStream = connection.inputStream.also { stream = it }

    // disconnect() closes the socket, which is how a blocked connect or read is interrupted.
    override fun cancel() {
        connection.disconnect()
    }

    override fun close() {
        try {
            stream?.close()
        } catch (_: IOException) {
            // Closing after an abort may fail; the connection is released below either way.
        } finally {
            connection.disconnect()
        }
    }
}
