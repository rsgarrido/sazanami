package io.github.rsgarrido.sazanami.online

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException

class OnlineHttpTransportTest {
    private val current = OnlineDisclosure.CURRENT_VERSION
    private val endpoints = OnlineEndpointPolicy(setOf("api.example.org", "cdn.example.org"))
    private val unmetered = OnlineNetworkConditions { OnlineNetworkState(connected = true, unmetered = true) }
    private val metered = OnlineNetworkConditions { OnlineNetworkState(connected = true, unmetered = false) }
    private val testUserAgent = "Sazanami/test (+https://example.invalid/sazanami)"

    private fun consented(vararg features: OnlineFeature, unmeteredOnly: Boolean = false) = OnlineConsentRecord(
        masterEnabled = true,
        enabledFeatures = features.toSet(),
        acknowledgedDisclosureVersion = current,
        unmeteredOnly = unmeteredOnly,
        revision = 1L,
        acknowledgedFeatureDisclosures = currentDisclosuresOf(features.asIterable())
    )

    private fun request(
        url: String = "https://api.example.org/search?q=tide",
        feature: OnlineFeature = OnlineFeature.LYRICS,
        maxBytes: Long = 1024L,
        types: Set<String> = setOf("application/json")
    ) = OnlineHttpRequest(feature, url, endpoints, types, maxBytes)

    private class Env(
        val policy: OnlineAccessPolicy,
        val transport: OnlineHttpTransport,
        val connector: FakeOnlineHttpConnector
    ) {
        fun ticket(feature: OnlineFeature = OnlineFeature.LYRICS): OnlineAuthorizationTicket =
            policy.authorize(feature) ?: throw AssertionError("Expected $feature to be authorized")
    }

    private fun transportTest(
        record: OnlineConsentRecord = consented(OnlineFeature.LYRICS),
        network: OnlineNetworkConditions = unmetered,
        config: OnlineTransportConfig = OnlineTransportConfig(userAgent = testUserAgent, maxRedirects = 3),
        respond: (OnlineConnectionRequest) -> FakeOnlineHttpExchange = { FakeOnlineHttpExchange() },
        block: suspend CoroutineScope.(Env) -> Unit
    ) = runBlocking {
        val job = SupervisorJob()
        try {
            val policy = OnlineAccessPolicy(
                FakeOnlineConsentPersistence(record),
                CoroutineScope(job + Dispatchers.Default)
            )
            withTimeout(5_000) { policy.awaitLoadAttempt() }
            val connector = FakeOnlineHttpConnector(respond)
            val transport = OnlineHttpTransport(policy, connector, network, config, Dispatchers.IO) { NOW }
            withTimeout(20_000) { block(Env(policy, transport, connector)) }
        } finally {
            job.cancelAndJoin()
        }
    }

    private fun assertFailure(expected: OnlineFailureReason, result: OnlineHttpResult<*>) {
        assertTrue("Expected $expected, got $result", result is OnlineHttpResult.Failure)
        assertEquals(expected, (result as OnlineHttpResult.Failure).reason)
    }

    private fun FakeOnlineHttpConnector.assertAllClosed() {
        exchanges.forEach { assertTrue("Exchange left open", it.closed) }
    }

    private fun json(body: String = "{}", extra: Map<String, String> = emptyMap()) =
        FakeOnlineHttpExchange(headers = mapOf("Content-Type" to "application/json") + extra, body = body.toByteArray())

    private fun redirect(location: String?, status: Int = 302) =
        FakeOnlineHttpExchange(statusCode = status, headers = location?.let { mapOf("Location" to it) } ?: emptyMap())

    // --- Authorization ---------------------------------------------------------------------

    @Test fun missingConsentIssuesNoTicketAndOutdatedDisclosureIssuesNone() = runBlocking {
        val job = SupervisorJob()
        try {
            val noConsent = OnlineAccessPolicy(FakeOnlineConsentPersistence(), CoroutineScope(job + Dispatchers.Default))
            withTimeout(5_000) { noConsent.awaitLoadAttempt() }
            assertNull(noConsent.authorize(OnlineFeature.LYRICS))

            val outdated = OnlineAccessPolicy(
                FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS)),
                CoroutineScope(job + Dispatchers.Default),
                currentDisclosureVersion = current + 1
            )
            withTimeout(5_000) { outdated.awaitLoadAttempt() }
            assertNull(outdated.authorize(OnlineFeature.LYRICS))
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun revokedTicketMakesNoConnection() = transportTest { env ->
        val ticket = env.ticket()
        env.policy.disableOnlineFeatures()
        assertFailure(OnlineFailureReason.NOT_AUTHORIZED, env.transport.fetchBytes(ticket, request()))
        assertTrue(env.connector.requests.isEmpty())
    }

    @Test fun expiredTicketStaysInvalidAfterReauthorization() = transportTest { env ->
        val stale = env.ticket()
        env.policy.setFeatureEnabled(OnlineFeature.LYRICS, false)
        env.policy.setFeatureEnabled(OnlineFeature.LYRICS, true)
        assertFailure(OnlineFailureReason.NOT_AUTHORIZED, env.transport.fetchBytes(stale, request()))
        assertTrue(env.connector.requests.isEmpty())
        assertTrue(env.transport.fetchBytes(env.ticket(), request()) is OnlineHttpResult.Success)
    }

    @Test fun ticketForAnotherFeatureOrPolicyMakesNoConnection() =
        transportTest(record = consented(OnlineFeature.LYRICS, OnlineFeature.ALBUM_ARTWORK)) { env ->
            val artworkTicket = env.ticket(OnlineFeature.ALBUM_ARTWORK)
            assertFailure(OnlineFailureReason.NOT_AUTHORIZED, env.transport.fetchBytes(artworkTicket, request()))

            val job = SupervisorJob()
            try {
                val other = OnlineAccessPolicy(
                    FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS)),
                    CoroutineScope(job + Dispatchers.Default)
                )
                withTimeout(5_000) { other.awaitLoadAttempt() }
                val foreign = other.authorize(OnlineFeature.LYRICS)!!
                assertFailure(OnlineFailureReason.NOT_AUTHORIZED, env.transport.fetchBytes(foreign, request()))
            } finally {
                job.cancelAndJoin()
            }
            assertTrue(env.connector.requests.isEmpty())
        }

    // --- Endpoints and redirects -----------------------------------------------------------

    @Test fun cleartextAndUnlistedHostsMakeNoConnection() = transportTest { env ->
        listOf(
            "http://api.example.org/search",
            "https://evil.example.invalid/search",
            "https://api.example.org.evil.invalid/search",
            "https://user:pass@api.example.org/search",
            "https://api.example.org:8443/search",
            "http://localhost/search",
            "http://127.0.0.1/search",
            "http://[::1]/search",
            "not a url"
        ).forEach { url ->
            assertFailure(OnlineFailureReason.ENDPOINT_REJECTED, env.transport.fetchBytes(env.ticket(), request(url)))
        }
        assertTrue(env.connector.requests.isEmpty())
    }

    @Test fun successSendsIdentifyingHeadersAndReturnsTheBody() = transportTest(
        respond = { json("""{"ok":true}""", mapOf("Content-Type" to "application/json; charset=utf-8")) }
    ) { env ->
        val result = env.transport.fetchBytes(env.ticket(), request())
        assertTrue("$result", result is OnlineHttpResult.Success)
        result as OnlineHttpResult.Success
        assertArrayEquals("""{"ok":true}""".toByteArray(), result.body)
        assertEquals("application/json", result.contentType.mediaType)
        assertEquals("utf-8", result.contentType.charset)
        assertEquals("api.example.org", result.host)
        val sent = env.connector.requests.single()
        assertEquals(testUserAgent, sent.headers["User-Agent"])
        assertEquals("application/json", sent.headers["Accept"])
        assertEquals("/search", sent.url.path)
        assertEquals("q=tide", sent.url.query)
        env.connector.assertAllClosed()
    }

    @Test fun validRedirectsAreFollowedAfterValidation() {
        val script = ArrayDeque(
            listOf(
                redirect("https://cdn.example.org/a", 301),
                redirect("/b", 307),
                redirect("https://CDN.example.org:443/c", 308),
                json()
            )
        )
        transportTest(respond = { script.removeFirst() }) { env ->
            val result = env.transport.fetchBytes(env.ticket(), request())
            assertTrue("$result", result is OnlineHttpResult.Success)
            assertEquals("cdn.example.org", (result as OnlineHttpResult.Success).host)
            assertEquals(
                listOf("api.example.org", "cdn.example.org", "cdn.example.org", "cdn.example.org"),
                env.connector.hosts
            )
            assertEquals(listOf("/search", "/a", "/b", "/c"), env.connector.requests.map { it.url.path })
            env.connector.assertAllClosed()
        }
    }

    @Test fun requestHeadersAreNotForwardedToARedirectOnlyHost() {
        val policy = OnlineEndpointPolicy(
            allowedHosts = setOf("api.example.org", "cdn.example.org"),
            redirectOnlyPaths = mapOf("store.example.net" to setOf("/a.json"))
        )
        val script = ArrayDeque(listOf(redirect("https://cdn.example.org/a"), redirect("https://store.example.net/a.json"), json()))
        transportTest(respond = { script.removeFirst() }) { env ->
            val request = OnlineHttpRequest(
                OnlineFeature.LYRICS, "https://api.example.org/a", policy, setOf("application/json"), 1024L,
                headers = mapOf("X-Example" to "value")
            )
            val result = env.transport.fetchBytes(env.ticket(), request)
            assertTrue("$result", result is OnlineHttpResult.Success)
            assertEquals(listOf("api.example.org", "cdn.example.org", "store.example.net"), env.connector.hosts)
            // The provider's own hosts keep receiving them, as before.
            assertEquals(listOf("value", "value", null), env.connector.requests.map { it.headers["X-Example"] })
            assertEquals(setOf("User-Agent", "Accept"), env.connector.requests.last().headers.keys)
        }
    }

    @Test fun invalidRedirectDestinationsAreNeverConnected() {
        listOf(
            "http://cdn.example.org/a",
            "https://evil.example.invalid/a",
            "https://cdn.example.org.evil.invalid/a",
            "//evil.example.invalid/a",
            "https://user@cdn.example.org/a",
            "https://cdn.example.org:8443/a",
            "https://cdn.example.org/a#fragment",
            "https://cdn.example.org/a b",
            "",
            null
        ).forEach { location ->
            transportTest(respond = { redirect(location) }) { env ->
                assertFailure(OnlineFailureReason.REDIRECT_REJECTED, env.transport.fetchBytes(env.ticket(), request()))
                assertEquals("Only the original request may connect for '$location'", 1, env.connector.requests.size)
                env.connector.assertAllClosed()
            }
        }
    }

    @Test fun redirectLoopsAreDetected() {
        val script = ArrayDeque(
            listOf(redirect("https://cdn.example.org/a"), redirect("https://api.example.org/search?q=tide"))
        )
        transportTest(respond = { script.removeFirst() }) { env ->
            assertFailure(OnlineFailureReason.REDIRECT_LOOP, env.transport.fetchBytes(env.ticket(), request()))
            assertEquals(2, env.connector.requests.size)
        }
    }

    @Test fun redirectCountIsBounded() {
        var hop = 0
        transportTest(respond = { redirect("https://cdn.example.org/hop${hop++}") }) { env ->
            assertFailure(OnlineFailureReason.TOO_MANY_REDIRECTS, env.transport.fetchBytes(env.ticket(), request()))
            // The original request plus maxRedirects (3) followed hops; the 4th redirect is refused.
            assertEquals(4, env.connector.requests.size)
            env.connector.assertAllClosed()
        }
    }

    // --- Response handling ----------------------------------------------------------------

    @Test fun declaredOversizedResponseIsRefusedBeforeReading() = transportTest(
        respond = { json(extra = mapOf("Content-Length" to "4096")) }
    ) { env ->
        assertFailure(OnlineFailureReason.RESPONSE_TOO_LARGE, env.transport.fetchBytes(env.ticket(), request()))
        assertFalse(env.connector.exchanges.single().bodyRequested)
        env.connector.assertAllClosed()
    }

    @Test fun undeclaredOrUnderstatedBodiesAreBoundedByBytesRead() {
        val endless = EndlessInputStream()
        transportTest(
            respond = {
                FakeOnlineHttpExchange(headers = mapOf("Content-Type" to "application/json"), bodyStream = { endless })
            }
        ) { env ->
            assertFailure(OnlineFailureReason.RESPONSE_TOO_LARGE, env.transport.fetchBytes(env.ticket(), request()))
            assertTrue("Read ${endless.served} bytes", endless.served <= 1024L + 8 * 1024L)
            env.connector.assertAllClosed()
        }
        transportTest(
            respond = { json("x".repeat(2048), mapOf("Content-Length" to "10")) }
        ) { env ->
            assertFailure(OnlineFailureReason.RESPONSE_TOO_LARGE, env.transport.fetchBytes(env.ticket(), request()))
        }
    }

    @Test fun bodyExactlyAtTheLimitIsAccepted() = transportTest(respond = { json("x".repeat(1024)) }) { env ->
        val result = env.transport.fetchBytes(env.ticket(), request())
        assertTrue("$result", result is OnlineHttpResult.Success)
        assertEquals(1024, (result as OnlineHttpResult.Success).body.size)
    }

    @Test fun readerSwallowingTheLimitCannotReturnATruncatedBody() = transportTest(
        respond = { json("x".repeat(4096)) }
    ) { env ->
        val discarded = CopyOnWriteArrayList<String>()
        val swallowing = object : OnlineBodyReader<String> {
            override fun read(body: InputStream, contentType: OnlineContentType): String {
                val out = StringBuilder()
                try {
                    while (true) {
                        val value = body.read()
                        if (value == -1) break
                        out.append(value.toChar())
                    }
                } catch (_: IOException) {
                    // A careless reader.
                }
                return out.toString()
            }

            override fun discard(result: String) {
                discarded += result
            }
        }
        assertFailure(OnlineFailureReason.RESPONSE_TOO_LARGE, env.transport.execute(env.ticket(), request(), swallowing))
        assertEquals(1, discarded.size)
    }

    @Test fun unexpectedContentTypesAreRejected() {
        listOf(mapOf("Content-Type" to "text/html"), mapOf("Content-Type" to "application/json5"), emptyMap(), mapOf("Content-Type" to "garbage"))
            .forEach { headers ->
                transportTest(respond = { FakeOnlineHttpExchange(headers = headers) }) { env ->
                    assertFailure(OnlineFailureReason.UNEXPECTED_CONTENT_TYPE, env.transport.fetchBytes(env.ticket(), request()))
                    assertFalse(env.connector.exchanges.single().bodyRequested)
                }
            }
    }

    @Test fun unsuccessfulResponsesExposeStatusAndRetryAfterWithoutRetrying() {
        transportTest(respond = { FakeOnlineHttpExchange(429, mapOf("Retry-After" to "120", "X-RateLimit-Remaining" to "0")) }) { env ->
            val result = env.transport.fetchBytes(env.ticket(), request())
            assertTrue("$result", result is OnlineHttpResult.HttpError)
            result as OnlineHttpResult.HttpError
            assertTrue(result.isRateLimited)
            assertTrue(result.isTemporary)
            assertEquals(120_000L, result.retryAfter?.delayMillis)
            assertEquals("0", result.headers["x-ratelimit-remaining"])
            assertEquals(1, env.connector.requests.size)
            assertFalse(env.connector.exchanges.single().bodyRequested)
            env.connector.assertAllClosed()
        }
        transportTest(respond = { FakeOnlineHttpExchange(503, mapOf("Retry-After" to "Thu, 01 Jan 2026 00:01:00 GMT")) }) { env ->
            val result = env.transport.fetchBytes(env.ticket(), request()) as OnlineHttpResult.HttpError
            assertEquals(60_000L, result.retryAfter?.delayMillis)
            assertTrue(result.isTemporary)
            assertFalse(result.isRateLimited)
        }
        transportTest(respond = { FakeOnlineHttpExchange(404) }) { env ->
            val result = env.transport.fetchBytes(env.ticket(), request()) as OnlineHttpResult.HttpError
            assertFalse(result.isTemporary)
            assertNull(result.retryAfter)
        }
    }

    @Test fun readerFailuresAreReportedAsMalformed() = transportTest { env ->
        val failing = object : OnlineBodyReader<Unit> {
            override fun read(body: InputStream, contentType: OnlineContentType) = throw IllegalStateException("bad json")
        }
        assertFailure(OnlineFailureReason.MALFORMED_RESPONSE, env.transport.execute(env.ticket(), request(), failing))
        env.connector.assertAllClosed()
    }

    @Test fun connectionFailuresAndSocketTimeoutsAreReported() {
        transportTest(respond = { FakeOnlineHttpExchange(connectFailure = IOException("refused")) }) { env ->
            assertFailure(OnlineFailureReason.CONNECTION_FAILED, env.transport.fetchBytes(env.ticket(), request()))
            env.connector.assertAllClosed()
        }
        transportTest(respond = { FakeOnlineHttpExchange(connectFailure = SocketTimeoutException("read timed out")) }) { env ->
            assertFailure(OnlineFailureReason.TIMEOUT, env.transport.fetchBytes(env.ticket(), request()))
            env.connector.assertAllClosed()
        }
    }

    // --- Deadlines, cancellation and revocation -------------------------------------------

    @Test fun callDeadlineAbortsABlockedConnection() = transportTest(
        config = OnlineTransportConfig(userAgent = testUserAgent, callTimeoutMillis = 200L),
        respond = { FakeOnlineHttpExchange(blockConnect = true) }
    ) { env ->
        assertFailure(OnlineFailureReason.TIMEOUT, env.transport.fetchBytes(env.ticket(), request()))
        val exchange = env.connector.exchanges.single()
        assertTrue(exchange.cancelled)
        assertTrue(exchange.closed)
    }

    @Test fun cancellingTheCallerAbortsBlockingConnectAndRead() {
        listOf(
            FakeOnlineHttpExchange(blockConnect = true),
            FakeOnlineHttpExchange(headers = mapOf("Content-Type" to "application/json"), body = ByteArray(512), blockBodyAfter = 16)
        ).forEach { scripted ->
            transportTest(respond = { scripted }) { env ->
                val call = async(Dispatchers.Default) { env.transport.fetchBytes(env.ticket(), request()) }
                assertTrue(withContext(Dispatchers.IO) { scripted.blocked.await(10, TimeUnit.SECONDS) })
                call.cancel()
                try {
                    call.await()
                    fail("A cancelled call must not deliver a result")
                } catch (_: CancellationException) {
                    // Expected.
                }
                assertTrue("Blocking I/O was not aborted", scripted.cancelled)
                assertTrue(scripted.closed)
            }
        }
    }

    @Test fun revocationDuringConnectOrReadAbortsTheRequest() {
        listOf(
            FakeOnlineHttpExchange(blockConnect = true),
            FakeOnlineHttpExchange(headers = mapOf("Content-Type" to "application/json"), body = ByteArray(512), blockBodyAfter = 16)
        ).forEach { scripted ->
            transportTest(respond = { scripted }) { env ->
                val call = async(Dispatchers.Default) { env.transport.fetchBytes(env.ticket(), request()) }
                assertTrue(withContext(Dispatchers.IO) { scripted.blocked.await(10, TimeUnit.SECONDS) })
                env.policy.setFeatureEnabled(OnlineFeature.LYRICS, false)
                assertFailure(OnlineFailureReason.AUTHORIZATION_REVOKED, call.await())
                assertTrue("Revocation did not abort the connection", scripted.cancelled)
                assertTrue(scripted.closed)
            }
        }
    }

    @Test fun revokingAnotherFeatureDoesNotAbortTheRequest() =
        transportTest(record = consented(OnlineFeature.LYRICS, OnlineFeature.METADATA)) { env ->
            val ticket = env.ticket()
            env.policy.setFeatureEnabled(OnlineFeature.METADATA, false)
            assertTrue(env.transport.fetchBytes(ticket, request()) is OnlineHttpResult.Success)
        }

    @Test fun lateResultIsDiscardedAfterRevocation() = transportTest(respond = { json("""{"late":true}""") }) { env ->
        val entered = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        val discarded = CopyOnWriteArrayList<ByteArray>()
        val slowReader = object : OnlineBodyReader<ByteArray> {
            override fun read(body: InputStream, contentType: OnlineContentType): ByteArray {
                val bytes = body.readBytes()
                entered.countDown()
                proceed.await(10, TimeUnit.SECONDS)
                return bytes
            }

            override fun discard(result: ByteArray) {
                discarded += result
            }
        }
        val call = async(Dispatchers.Default) { env.transport.execute(env.ticket(), request(), slowReader) }
        assertTrue(withContext(Dispatchers.IO) { entered.await(10, TimeUnit.SECONDS) })
        env.policy.disableOnlineFeatures()
        proceed.countDown()
        assertFailure(OnlineFailureReason.AUTHORIZATION_REVOKED, call.await())
        assertEquals(1, discarded.size)
        assertArrayEquals("""{"late":true}""".toByteArray(), discarded.single())
    }

    @Test fun revocationBetweenRedirectHopsStopsBeforeTheNextConnection() {
        lateinit var policy: OnlineAccessPolicy
        val locationReads = AtomicInteger()
        val first = FakeOnlineHttpExchange(
            statusCode = 302,
            headers = mapOf("Location" to "https://cdn.example.org/a"),
            onHeader = { name ->
                // The first hop has answered; the in-memory revocation is immediate.
                if (name == "Location") {
                    locationReads.incrementAndGet()
                    runBlocking { policy.disableOnlineFeatures() }
                }
            }
        )
        transportTest(respond = { request -> if (request.url.host == "api.example.org") first else json() }) { env ->
            policy = env.policy
            assertFailure(OnlineFailureReason.AUTHORIZATION_REVOKED, env.transport.fetchBytes(env.ticket(), request()))
            assertTrue("The first hop must have connected", first.connected && first.requested)
            assertEquals(1, locationReads.get())
            assertEquals("The second hop must not be prepared", listOf("api.example.org"), env.connector.hosts)
            env.connector.assertAllClosed()
        }
    }

    /**
     * Revokes while the network state is read, or while the connection is being established. The
     * transport's watchdog is kept from running until the exchange is closed, so only the
     * transport's own checks can stop the request.
     */
    private fun revokedWithDelayedWatchdog(
        duringNetworkLookup: Boolean = false,
        verify: (exchange: FakeOnlineHttpExchange, connectionAttempts: Int) -> Unit
    ) {
        lateinit var policy: OnlineAccessPolicy
        val caller = HeldDispatcher()
        val revoke = {
            caller.hold()
            runBlocking { policy.disableOnlineFeatures() }
            Unit
        }
        val exchange = FakeOnlineHttpExchange(onConnect = { if (!duringNetworkLookup) revoke() })
        val attempts = AtomicInteger()
        transportTest(
            network = {
                if (duringNetworkLookup) revoke()
                OnlineNetworkState(connected = true, unmetered = true)
            },
            respond = { exchange }
        ) { env ->
            policy = env.policy
            val ticket = env.ticket()
            val call = async(caller) {
                env.transport.execute(ticket, request(), OnlineByteArrayReader) { attempts.incrementAndGet() }
            }
            try {
                assertTrue(withContext(Dispatchers.IO) { exchange.finished.await(10, TimeUnit.SECONDS) })
                assertFalse("The watchdog must not have delivered the abort", exchange.cancelled)
            } finally {
                caller.release()
            }
            assertFailure(OnlineFailureReason.AUTHORIZATION_REVOKED, call.await())
            assertFalse(exchange.requested)
            assertFalse(exchange.bodyRequested)
            assertEquals(1, env.connector.requests.size)
            verify(exchange, attempts.get())
        }
    }

    @Test fun revocationDuringTheNetworkLookupPreventsTheConnection() =
        revokedWithDelayedWatchdog(duringNetworkLookup = true) { exchange, attempts ->
            assertFalse("Connected after revocation", exchange.connected)
            assertEquals("A refused request is not a connection attempt", 0, attempts)
        }

    @Test fun revocationWhileConnectingPreventsTheRequest() =
        revokedWithDelayedWatchdog { exchange, attempts ->
            assertTrue(exchange.connected)
            assertEquals(1, attempts)
        }

    @Test fun authorizedRequestsPassEveryCheckOnceConnected() {
        val exchange = json()
        val attempts = AtomicInteger()
        transportTest(respond = { exchange }) { env ->
            val result = env.transport.execute(env.ticket(), request(), OnlineByteArrayReader) { attempts.incrementAndGet() }
            assertTrue("$result", result is OnlineHttpResult.Success)
            assertTrue(exchange.connected && exchange.requested && exchange.closed)
            assertFalse(exchange.cancelled)
            assertEquals(1, attempts.get())
        }
    }

    // --- Network conditions ---------------------------------------------------------------

    @Test fun unmeteredOnlyRefusesMeteredAndUnknownNetworks() {
        listOf(
            metered,
            OnlineNetworkConditions { OnlineNetworkState.UNKNOWN },
            OnlineNetworkConditions { OnlineNetworkState(connected = true, unmetered = null) },
            OnlineNetworkConditions { throw SecurityException("no ACCESS_NETWORK_STATE") }
        ).forEach { network ->
            transportTest(record = consented(OnlineFeature.LYRICS, unmeteredOnly = true), network = network) { env ->
                assertFailure(OnlineFailureReason.NETWORK_RESTRICTED, env.transport.fetchBytes(env.ticket(), request()))
                assertTrue(env.connector.requests.isEmpty())
            }
        }
    }

    @Test fun unmeteredOnlyAllowsUnmeteredNetworksAndIsOffByDefault() {
        transportTest(record = consented(OnlineFeature.LYRICS, unmeteredOnly = true), network = unmetered) { env ->
            assertTrue(env.transport.fetchBytes(env.ticket(), request()) is OnlineHttpResult.Success)
        }
        transportTest(record = consented(OnlineFeature.LYRICS), network = metered) { env ->
            assertTrue(env.transport.fetchBytes(env.ticket(), request()) is OnlineHttpResult.Success)
        }
    }

    @Test fun unmeteredOnlyChangesApplyToTheNextRequest() = transportTest(network = metered) { env ->
        val ticket = env.ticket()
        env.policy.setUnmeteredOnly(true)
        assertFailure(OnlineFailureReason.NETWORK_RESTRICTED, env.transport.fetchBytes(ticket, request()))
        assertTrue(env.connector.requests.isEmpty())
    }

    @Test fun offlineNetworkMakesNoConnection() =
        transportTest(network = { OnlineNetworkState(connected = false, unmetered = false) }) { env ->
            assertFailure(OnlineFailureReason.OFFLINE, env.transport.fetchBytes(env.ticket(), request()))
            assertTrue(env.connector.requests.isEmpty())
        }

    @Test fun pendingResultIsDiscardedWhenTheCallerIsCancelledAfterReading() = transportTest(
        respond = { json() }
    ) { env ->
        val discarded = CompletableDeferred<ByteArray>()
        val readerDone = CountDownLatch(1)
        val hold = CountDownLatch(1)
        val reader = object : OnlineBodyReader<ByteArray> {
            override fun read(body: InputStream, contentType: OnlineContentType): ByteArray {
                val bytes = body.readBytes()
                readerDone.countDown()
                hold.await(10, TimeUnit.SECONDS)
                return bytes
            }

            override fun discard(result: ByteArray) {
                discarded.complete(result)
            }
        }
        val call = async(Dispatchers.Default) { env.transport.execute(env.ticket(), request(), reader) }
        assertTrue(withContext(Dispatchers.IO) { readerDone.await(10, TimeUnit.SECONDS) })
        call.cancel()
        hold.countDown()
        try {
            call.await()
            fail("A cancelled call must not deliver a result")
        } catch (_: CancellationException) {
            // Expected.
        }
        assertArrayEquals("{}".toByteArray(), withTimeout(5_000) { discarded.await() })
    }

    /** Runs work normally until [hold], then keeps it queued until [release]. */
    private class HeldDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Pair<CoroutineContext, Runnable>>()
        private var held = false

        fun hold() = synchronized(queue) { held = true }

        fun release() {
            val waiting = synchronized(queue) {
                held = false
                queue.toList().also { queue.clear() }
            }
            waiting.forEach { (context, block) -> Dispatchers.Default.dispatch(context, block) }
        }

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            val queued = synchronized(queue) { held.also { if (it) queue.addLast(context to block) } }
            if (!queued) Dispatchers.Default.dispatch(context, block)
        }
    }

    private companion object {
        /** 2026-01-01T00:00:00Z */
        const val NOW = 1_767_225_600_000L
    }
}
