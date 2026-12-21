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
    /**
     * Blocking: establishes the connection, sends the request and reads the status line and
     * headers. [beforeRequest] runs once the connection is established and before the response is
     * asked for; if it throws, the exchange goes no further and the exception is passed on.
     */
    @Throws(IOException::class)
    fun connect(beforeRequest: () -> Unit)

    val statusCode: Int
    val headers: Map<String?, List<String>>

    fun header(name: String): String?

    /** Blocking body stream; only called for a successful status. */
    @Throws(IOException::class)
    fun body(): InputStream

    /**
     * Aborts the exchange from any thread, unblocking a pending connect or read. Permanent and
     * idempotent: an exchange cancelled before or while it connects does not go on to ask for a
     * response.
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

/**
 * The platform ignores disconnect() until connect() has set up its internals, so a cancellation
 * arriving earlier would be lost. It is therefore remembered here and checked around connect().
 */
internal class HttpsUrlConnectionExchange(internal val connection: HttpsURLConnection) : OnlineHttpExchange {
    // Guards only [cancelled], never I/O. A cancel() that connect() did not see is ordered after
    // the preceding connection work, so its disconnect() finds the established connection.
    private val cancellationLock = Any()
    private var cancelled = false
    @Volatile private var stream: InputStream? = null
    @Volatile private var status = -1

    override fun connect(beforeRequest: () -> Unit) {
        throwIfCancelled()
        connection.connect()
        beforeRequest()
        throwIfCancelled()
        status = connection.responseCode
    }

    private fun throwIfCancelled() {
        if (synchronized(cancellationLock) { cancelled }) throw IOException("Canceled")
    }

    override val statusCode: Int get() = status

    override val headers: Map<String?, List<String>> get() = connection.headerFields.orEmpty()

    override fun header(name: String): String? = connection.getHeaderField(name)

    override fun body(): InputStream = connection.inputStream.also { stream = it }

    // disconnect() closes the socket, which is how a blocked connect or read is interrupted.
    override fun cancel() {
        synchronized(cancellationLock) { cancelled = true }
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
