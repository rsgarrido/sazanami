package io.github.rsgarrido.sazanami.online

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Scripted connector: no sockets, every exchange is recorded and observable. */
internal class FakeOnlineHttpConnector(
    private val respond: (OnlineConnectionRequest) -> FakeOnlineHttpExchange
) : OnlineHttpConnector {
    val requests = CopyOnWriteArrayList<OnlineConnectionRequest>()
    val exchanges = CopyOnWriteArrayList<FakeOnlineHttpExchange>()

    override fun prepare(request: OnlineConnectionRequest): OnlineHttpExchange {
        requests += request
        return respond(request).also { exchanges += it }
    }

    val hosts: List<String> get() = requests.map { it.url.host }
}

/**
 * A scripted exchange. [blockConnect] and [blockBodyAfter] simulate a blocking socket that only
 * an abort (cancel) can unblock, like a real connection. [onConnect] runs while the connection is
 * being established and [onHeader] when a header is read, so a test can act at exactly that point.
 */
internal class FakeOnlineHttpExchange(
    override val statusCode: Int = 200,
    headers: Map<String, String> = mapOf("Content-Type" to "application/json"),
    private val body: ByteArray = "{}".toByteArray(),
    private val blockConnect: Boolean = false,
    private val blockBodyAfter: Int? = null,
    private val connectFailure: IOException? = null,
    private val bodyStream: (() -> InputStream)? = null,
    private val onConnect: () -> Unit = {},
    private val onHeader: (String) -> Unit = {}
) : OnlineHttpExchange {
    // Typed like the interface: Map is invariant in its key, and real connections can report a
    // null key (the status line), so Map<String, ...> is not a Map<String?, ...>.
    private val headerMap: Map<String?, List<String>> = buildMap {
        headers.forEach { (name, value) -> put(name, listOf(value)) }
    }
    private val aborted = CountDownLatch(1)
    /** Counted down when connect() or a blocking read starts waiting. */
    val blocked = CountDownLatch(1)

    /** Counted down by close(), which the transport calls last. */
    val finished = CountDownLatch(1)

    @Volatile var connected = false
        private set
    /** The exchange got past its connection and asked for the response. */
    @Volatile var requested = false
        private set
    @Volatile var cancelled = false
        private set
    @Volatile var closed = false
        private set
    @Volatile var bodyRequested = false
        private set

    override val headers: Map<String?, List<String>> get() = headerMap

    override fun header(name: String): String? {
        onHeader(name)
        return headerMap.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
    }

    override fun connect(beforeRequest: () -> Unit) {
        connectFailure?.let { throw it }
        if (blockConnect) awaitAbort()
        if (cancelled) throw IOException("Canceled")
        onConnect()
        connected = true
        beforeRequest()
        if (cancelled) throw IOException("Canceled")
        requested = true
    }

    override fun body(): InputStream {
        bodyRequested = true
        bodyStream?.let { return it() }
        val prefix = ByteArrayInputStream(body)
        val blockAfter = blockBodyAfter ?: return prefix
        return object : InputStream() {
            private var served = 0
            override fun read(): Int {
                val buffer = ByteArray(1)
                return if (read(buffer, 0, 1) == -1) -1 else buffer[0].toInt() and 0xFF
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (served >= blockAfter) awaitAbort()
                val read = prefix.read(b, off, minOf(len, blockAfter - served))
                if (read > 0) served += read
                return read
            }
        }
    }

    override fun cancel() {
        cancelled = true
        aborted.countDown()
    }

    override fun close() {
        closed = true
        finished.countDown()
    }

    private fun awaitAbort(): Nothing {
        blocked.countDown()
        // Bounded so a broken test fails instead of hanging the build.
        aborted.await(30, TimeUnit.SECONDS)
        throw IOException("Socket closed")
    }
}

/** Never-ending body: proves the limit applies to bytes read, not to Content-Length. */
internal class EndlessInputStream : InputStream() {
    @Volatile var served = 0L
        private set

    override fun read(): Int {
        served++
        return 'a'.code
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        b.fill('a'.code.toByte(), off, off + len)
        served += len
        return len
    }
}
