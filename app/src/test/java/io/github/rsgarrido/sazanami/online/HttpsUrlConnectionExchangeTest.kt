package io.github.rsgarrido.sazanami.online

import java.io.IOException
import java.net.URL
import java.security.cert.Certificate
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The production exchange over a scripted connection; nothing here opens a socket. */
class HttpsUrlConnectionExchangeTest {
    /**
     * Ignores disconnect() until connect() has set the connection up, like the platform's.
     * [onConnect] runs before that point and [onResponseCode] while the response is awaited.
     */
    private class ScriptedConnection(
        private val onConnect: () -> Unit = {},
        private val onResponseCode: () -> Unit = {}
    ) : HttpsURLConnection(URL("https://example.invalid/")) {
        val events = CopyOnWriteArrayList<String>()
        @Volatile private var established = false
        @Volatile var disconnected = false
            private set

        override fun connect() {
            events += "connect"
            onConnect()
            established = true
        }

        override fun getResponseCode(): Int {
            events += "responseCode"
            onResponseCode()
            if (disconnected) throw IOException("Socket closed")
            return 200
        }

        override fun disconnect() {
            if (established) disconnected = true
        }

        override fun usingProxy(): Boolean = false
        override fun getCipherSuite(): String = "none"
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
    }

    private fun assertCancelled(exchange: OnlineHttpExchange) {
        try {
            exchange.connect {}
            fail("A cancelled exchange must not complete")
        } catch (_: IOException) {
        }
    }

    /** From another thread, as the transport does. Fails if cancel() waits for connection work. */
    private fun cancelElsewhere(exchange: OnlineHttpExchange) {
        val canceller = thread(isDaemon = true) { exchange.cancel() }
        canceller.join(10_000)
        assertFalse("cancel() was blocked by the connection", canceller.isAlive)
    }

    @Test fun connectsChecksThenAsksForTheResponse() {
        val connection = ScriptedConnection()
        val exchange = HttpsUrlConnectionExchange(connection)
        exchange.connect { connection.events += "check" }
        assertEquals(listOf("connect", "check", "responseCode"), connection.events)
        assertEquals(200, exchange.statusCode)
        assertFalse(connection.disconnected)
        exchange.close()
        assertTrue(connection.disconnected)
    }

    @Test fun cancellationBeforeConnectingIsRememberedForGood() {
        val connection = ScriptedConnection()
        val exchange = HttpsUrlConnectionExchange(connection)
        repeat(2) { exchange.cancel() }
        assertFalse("The platform ignores an early disconnect", connection.disconnected)
        repeat(2) { assertCancelled(exchange) }
        assertTrue("Connected after cancellation", connection.events.isEmpty())
        exchange.close()
        assertCancelled(exchange)
        assertTrue(connection.events.isEmpty())
    }

    @Test fun cancellationWhileConnectingPreventsTheRequest() {
        lateinit var exchange: HttpsUrlConnectionExchange
        val connection = ScriptedConnection(onConnect = { cancelElsewhere(exchange) })
        exchange = HttpsUrlConnectionExchange(connection)
        assertCancelled(exchange)
        assertEquals(listOf("connect"), connection.events)
        assertEquals(-1, exchange.statusCode)
        exchange.close()
        assertTrue("The established connection is released", connection.disconnected)
    }

    @Test fun aRefusedCheckStopsTheExchangeAndIsPassedOn() {
        val connection = ScriptedConnection()
        val exchange = HttpsUrlConnectionExchange(connection)
        val refusal = IOException("Refused")
        try {
            exchange.connect { throw refusal }
            fail("The refusal must be passed on")
        } catch (error: IOException) {
            assertSame(refusal, error)
        }
        assertEquals(listOf("connect"), connection.events)
        exchange.close()
        assertTrue(connection.disconnected)
    }

    @Test fun cancellationWhileAwaitingTheResponseDisconnects() {
        lateinit var exchange: HttpsUrlConnectionExchange
        val connection = ScriptedConnection(onResponseCode = { cancelElsewhere(exchange) })
        exchange = HttpsUrlConnectionExchange(connection)
        assertCancelled(exchange)
        assertEquals(listOf("connect", "responseCode"), connection.events)
        assertTrue(connection.disconnected)
        repeat(2) { exchange.cancel() }
    }
}
