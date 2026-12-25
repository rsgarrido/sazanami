package io.github.rsgarrido.sazanami.online.lyrics

import io.github.rsgarrido.sazanami.BuildConfig
import io.github.rsgarrido.sazanami.online.EndlessInputStream
import io.github.rsgarrido.sazanami.online.FakeOnlineClock
import io.github.rsgarrido.sazanami.online.FakeOnlineConsentPersistence
import io.github.rsgarrido.sazanami.online.FakeOnlineHttpConnector
import io.github.rsgarrido.sazanami.online.FakeOnlineHttpExchange
import io.github.rsgarrido.sazanami.online.OnlineAccessPolicy
import io.github.rsgarrido.sazanami.online.OnlineConnectionRequest
import io.github.rsgarrido.sazanami.online.OnlineConsentRecord
import io.github.rsgarrido.sazanami.online.OnlineDisclosure
import io.github.rsgarrido.sazanami.online.OnlineDownloadStaging
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineHttpTransport
import io.github.rsgarrido.sazanami.online.OnlineJitterSource
import io.github.rsgarrido.sazanami.online.OnlineNetworkConditions
import io.github.rsgarrido.sazanami.online.OnlineNetworkState
import io.github.rsgarrido.sazanami.online.OnlineOperation
import io.github.rsgarrido.sazanami.online.OnlineOperationManager
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineProviderThrottle
import io.github.rsgarrido.sazanami.online.OnlineSearchCache
import io.github.rsgarrido.sazanami.online.OnlineUserAgent
import io.github.rsgarrido.sazanami.online.currentDisclosuresOf
import io.github.rsgarrido.sazanami.online.lyrics.LrclibFixtures.array
import io.github.rsgarrido.sazanami.online.lyrics.LrclibFixtures.record
import io.github.rsgarrido.sazanami.ui.settings.SettingsLinks
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.URI
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * LRCLIB requests through the real operation manager, throttle and transport, with a scripted
 * connector and a manual clock: no request ever leaves the machine.
 */
class LrclibClientTest {
    @get:Rule val folder = TemporaryFolder()

    private val provider = LrclibProvider.descriptor
    private val query = LrclibLookupQuery("Tide", "Sazanami Test Ensemble", "Shoreline", 215_000L)

    private fun consented(
        features: Set<OnlineFeature> = setOf(OnlineFeature.LYRICS, OnlineFeature.METADATA),
        unmeteredOnly: Boolean = false
    ) = OnlineConsentRecord(
        masterEnabled = true,
        enabledFeatures = features,
        acknowledgedDisclosureVersion = OnlineDisclosure.CURRENT_VERSION,
        unmeteredOnly = unmeteredOnly,
        revision = 1L,
        acknowledgedFeatureDisclosures = currentDisclosuresOf(features)
    )

    private class Env(
        val policy: OnlineAccessPolicy,
        val manager: OnlineOperationManager,
        val throttle: OnlineProviderThrottle,
        val connector: FakeOnlineHttpConnector,
        val clock: FakeOnlineClock,
        val network: AtomicReference<OnlineNetworkState>,
        private val responses: ConcurrentLinkedQueue<() -> FakeOnlineHttpExchange>,
        /** Set if a connection was prepared while an earlier exchange was still open. */
        val overlapped: AtomicBoolean
    ) {
        fun respond(vararg exchanges: () -> FakeOnlineHttpExchange) {
            exchanges.forEach { responses += it }
        }

        fun lookup(query: LrclibLookupQuery): OnlineOperation<OnlineLyricsLookupResult> =
            manager.start(OnlineFeature.LYRICS) { LrclibClient.lookup(this, query) }

        fun search(query: LrclibSearchQuery): OnlineOperation<OnlineLyricsSearchResult> =
            manager.start(OnlineFeature.LYRICS) { LrclibClient.search(this, query) }
    }

    private fun clientTest(
        record: OnlineConsentRecord = consented(),
        jitter: OnlineJitterSource = OnlineJitterSource { 0.5 },
        block: suspend CoroutineScope.(Env) -> Unit
    ) = runBlocking {
        val job = SupervisorJob()
        try {
            val policy = OnlineAccessPolicy(FakeOnlineConsentPersistence(record), CoroutineScope(job + Dispatchers.Default))
            withTimeout(5_000) { policy.awaitLoadAttempt() }
            val responses = ConcurrentLinkedQueue<() -> FakeOnlineHttpExchange>()
            val overlapped = AtomicBoolean(false)
            lateinit var connector: FakeOnlineHttpConnector
            connector = FakeOnlineHttpConnector { _: OnlineConnectionRequest ->
                if (connector.exchanges.any { !it.closed }) overlapped.set(true)
                val next = responses.poll() ?: throw AssertionError("Unexpected request: nothing scripted")
                next()
            }
            val network = AtomicReference(OnlineNetworkState(connected = true, unmetered = true))
            // The default configuration, so the production User-Agent is what is sent.
            val transport = OnlineHttpTransport(
                policy,
                connector,
                OnlineNetworkConditions { network.get() },
                ioDispatcher = Dispatchers.IO
            ) { NOW }
            val clock = FakeOnlineClock()
            val throttle = OnlineProviderThrottle(clock, jitter = jitter)
            val stagingRoot = File(folder.root, OnlineDownloadStaging.DIRECTORY_NAME)
            val manager = OnlineOperationManager(
                policy = policy,
                transport = transport,
                throttle = throttle,
                searchCache = OnlineSearchCache(policy::isValid, clock),
                stagingFactory = { OnlineDownloadStaging(stagingRoot, policy::isValid, clock) },
                scope = CoroutineScope(job + Dispatchers.Default)
            )
            withTimeout(20_000) {
                block(Env(policy, manager, throttle, connector, clock, network, responses, overlapped))
            }
        } finally {
            job.cancelAndJoin()
        }
    }

    private fun json(body: String, status: Int = 200, headers: Map<String, String> = emptyMap()): () -> FakeOnlineHttpExchange = {
        FakeOnlineHttpExchange(
            statusCode = status,
            headers = mapOf("Content-Type" to "application/json") + headers,
            body = body.toByteArray(Charsets.UTF_8)
        )
    }

    private fun text(status: Int, body: String, headers: Map<String, String> = emptyMap()): () -> FakeOnlineHttpExchange = {
        FakeOnlineHttpExchange(
            statusCode = status,
            headers = mapOf("Content-Type" to "text/plain") + headers,
            body = body.toByteArray(Charsets.UTF_8)
        )
    }

    private fun <T> completed(result: OnlineOperationResult<T>): T {
        assertTrue("Expected completion, got $result", result is OnlineOperationResult.Completed)
        return (result as OnlineOperationResult.Completed).value
    }

    private fun found(result: OnlineOperationResult<OnlineLyricsLookupResult>): OnlineLyricsCandidate {
        val value = completed(result)
        assertTrue("Expected a candidate, got $value", value is OnlineLyricsLookupResult.Found)
        return (value as OnlineLyricsLookupResult.Found).candidate
    }

    private fun lookupFailure(result: OnlineOperationResult<OnlineLyricsLookupResult>): OnlineLyricsFailure {
        val value = completed(result)
        assertTrue("Expected a failure, got $value", value is OnlineLyricsLookupResult.Failed)
        return (value as OnlineLyricsLookupResult.Failed).failure
    }

    private fun searchFailure(result: OnlineOperationResult<OnlineLyricsSearchResult>): OnlineLyricsFailure {
        val value = completed(result)
        assertTrue("Expected a failure, got $value", value is OnlineLyricsSearchResult.Failed)
        return (value as OnlineLyricsSearchResult.Failed).failure
    }

    private suspend fun eventually(condition: () -> Boolean) {
        withTimeout(5_000) { while (!condition()) delay(5) }
    }

    private suspend fun CountDownLatch.awaitOnIo() {
        assertTrue("Timed out waiting for the exchange", withContext(Dispatchers.IO) { await(5, TimeUnit.SECONDS) })
    }

    // --- Results -----------------------------------------------------------------------------

    @Test fun aLookupReturnsACandidateThroughTheSharedTransport() = clientTest { env ->
        env.respond(json(record().toString()))
        val candidate = found(env.lookup(query).await())
        assertEquals("lrclib", candidate.providerId)
        assertEquals("3141", candidate.recordId)
        assertEquals(LrclibFixtures.SYNCED, (candidate.content as OnlineLyricsContent.Available).synced)

        val sent = env.connector.requests.single()
        val uri = URI(sent.url.toString())
        assertEquals("https", uri.scheme)
        assertEquals("lrclib.net", uri.host)
        assertEquals("/api/get", uri.rawPath)
        assertEquals(
            "Only the User-Agent and Accept headers: no credentials, keys or app identifiers",
            setOf("User-Agent", "Accept"),
            sent.headers.keys
        )
        assertEquals("application/json", sent.headers["Accept"])
        assertEquals(OnlineUserAgent.DEFAULT, sent.headers["User-Agent"])
        assertTrue(OnlineUserAgent.DEFAULT.startsWith("Sazanami/${BuildConfig.VERSION_NAME} "))
        assertTrue(OnlineUserAgent.DEFAULT.contains(SettingsLinks.REPOSITORY))
        assertNull("A success sets no cooldown", env.throttle.cooldownRemaining(provider))
    }

    @Test fun notFoundIsDistinctFromFailureAndSetsNoCooldown() = clientTest { env ->
        // LRCLIB answers 404 with JSON, but only the status is relied on.
        env.respond(text(404, "Not Found"))
        assertSame(OnlineLyricsLookupResult.NotFound, completed(env.lookup(query).await()))
        assertFalse("Error bodies are never read", env.connector.exchanges.single().bodyRequested)
        assertNull(env.throttle.cooldownRemaining(provider))
    }

    @Test fun anEmptySearchIsAValidResult() = clientTest { env ->
        env.respond(json("[]"))
        val result = completed(env.search(LrclibSearchQuery.Fields("Tide")).await())
        assertTrue("Expected results, got $result", result is OnlineLyricsSearchResult.Results)
        result as OnlineLyricsSearchResult.Results
        assertTrue(result.candidates.isEmpty())
        assertEquals(0, result.skippedRecords)
        assertFalse(result.truncated)
        assertEquals("/api/search", URI(env.connector.requests.single().url.toString()).rawPath)
    }

    @Test fun searchResultsAreReturnedWithSkippedRecordsCounted() = clientTest { env ->
        env.respond(json(array(record(id = 1), record(id = null), record(id = 3, instrumental = true))))
        val result = completed(env.search(LrclibSearchQuery.Keywords("tide")).await()) as OnlineLyricsSearchResult.Results
        assertEquals(listOf("1", "3"), result.candidates.map { it.recordId })
        assertSame(OnlineLyricsContent.Instrumental, result.candidates[1].content)
        assertEquals(1, result.skippedRecords)
    }

    // --- Errors ------------------------------------------------------------------------------

    @Test fun httpErrorsAreClassifiedByStatusAndRetryAfterAlone() {
        data class Case(val status: Int, val retryAfter: String?, val reason: OnlineLyricsFailureReason, val retryAfterMillis: Long?)
        listOf(
            Case(400, null, OnlineLyricsFailureReason.INVALID_REQUEST, null),
            Case(429, "5", OnlineLyricsFailureReason.RATE_LIMITED, 5_000L),
            Case(429, null, OnlineLyricsFailureReason.RATE_LIMITED, null),
            Case(500, null, OnlineLyricsFailureReason.PROVIDER_UNAVAILABLE, null),
            Case(503, "1", OnlineLyricsFailureReason.PROVIDER_UNAVAILABLE, 1_000L),
            Case(401, null, OnlineLyricsFailureReason.UNSUPPORTED_RESPONSE, null),
            Case(418, null, OnlineLyricsFailureReason.UNSUPPORTED_RESPONSE, null)
        ).forEach { case ->
            clientTest { env ->
                val headers = case.retryAfter?.let { mapOf("Retry-After" to it) }.orEmpty()
                // Non-JSON bodies, as an edge proxy might send.
                env.respond(text(case.status, "<html>Error ${case.status}</html>", headers))
                val failure = lookupFailure(env.lookup(query).await())
                assertEquals("Status ${case.status}", case.reason, failure.reason)
                assertEquals(case.status, failure.statusCode)
                assertEquals(case.retryAfterMillis, failure.retryAfter?.delayMillis)
                assertFalse(env.connector.exchanges.single().bodyRequested)
                assertEquals("Nothing is retried", 1, env.connector.requests.size)
            }
        }
    }

    @Test fun aSearchNotFoundStatusIsUnexpected() = clientTest { env ->
        env.respond(text(404, "Not Found"))
        val failure = searchFailure(env.search(LrclibSearchQuery.Fields("Tide")).await())
        assertEquals(OnlineLyricsFailureReason.UNSUPPORTED_RESPONSE, failure.reason)
        assertEquals(404, failure.statusCode)
    }

    @Test fun malformedAndUnsupportedResponsesAreDistinguished() {
        val cases = listOf<Pair<() -> FakeOnlineHttpExchange, OnlineLyricsFailureReason>>(
            json("{not json") to OnlineLyricsFailureReason.MALFORMED_RESPONSE,
            json("[]") to OnlineLyricsFailureReason.MALFORMED_RESPONSE,
            json(record(id = null).toString()) to OnlineLyricsFailureReason.MALFORMED_RESPONSE,
            text(200, record().toString()) to OnlineLyricsFailureReason.UNSUPPORTED_RESPONSE,
            {
                FakeOnlineHttpExchange(
                    headers = mapOf("Content-Type" to "application/json"),
                    bodyStream = { EndlessInputStream() }
                )
            } to OnlineLyricsFailureReason.UNSUPPORTED_RESPONSE,
            {
                FakeOnlineHttpExchange(
                    statusCode = 302,
                    headers = mapOf("Location" to "https://lyrics.example.org/api/get")
                )
            } to OnlineLyricsFailureReason.UNSUPPORTED_RESPONSE
        )
        cases.forEach { (response, reason) ->
            clientTest { env ->
                env.respond(response)
                assertEquals(reason, lookupFailure(env.lookup(query).await()).reason)
                assertEquals("Only lrclib.net is contacted, once", listOf("lrclib.net"), env.connector.hosts)
            }
        }
    }

    @Test fun oversizedResponsesStopAtTheLookupLimit() = clientTest { env ->
        val endless = EndlessInputStream()
        env.respond({ FakeOnlineHttpExchange(headers = mapOf("Content-Type" to "application/json"), bodyStream = { endless }) })
        assertEquals(OnlineLyricsFailureReason.UNSUPPORTED_RESPONSE, lookupFailure(env.lookup(query).await()).reason)
        assertTrue("Reading stops just past the limit", endless.served <= LrclibProvider.MAX_LOOKUP_RESPONSE_BYTES + 64 * 1024)
    }

    @Test fun invalidQueriesSendNothing() = clientTest { env ->
        val lookup = lookupFailure(env.lookup(LrclibLookupQuery(" ", "Ensemble")).await())
        assertEquals(OnlineLyricsFailureReason.INVALID_REQUEST, lookup.reason)
        assertNull(lookup.statusCode)
        val search = searchFailure(env.search(LrclibSearchQuery.Keywords("")).await())
        assertEquals(OnlineLyricsFailureReason.INVALID_REQUEST, search.reason)
        assertTrue(env.connector.requests.isEmpty())
    }

    @Test fun offlineAndMeteredNetworksAreReported() {
        clientTest { env ->
            env.network.set(OnlineNetworkState(connected = false, unmetered = false))
            env.respond(json(record().toString()))
            assertEquals(OnlineLyricsFailureReason.OFFLINE, lookupFailure(env.lookup(query).await()).reason)
            assertTrue(env.connector.requests.isEmpty())
        }
        clientTest(record = consented(unmeteredOnly = true)) { env ->
            env.network.set(OnlineNetworkState(connected = true, unmetered = false))
            env.respond(json(record().toString()))
            assertEquals(OnlineLyricsFailureReason.NETWORK_RESTRICTED, lookupFailure(env.lookup(query).await()).reason)
            assertTrue(env.connector.requests.isEmpty())
        }
    }

    // --- Authorization -----------------------------------------------------------------------

    @Test fun requestsRequireLyricsAuthorization() {
        clientTest(record = consented(features = setOf(OnlineFeature.METADATA))) { env ->
            env.respond(json(record().toString()))
            assertSame(OnlineOperationResult.NotAuthorized, env.lookup(query).await())
            // Another feature's authorization cannot be used for LRCLIB.
            val misused = env.manager.start(OnlineFeature.METADATA) { LrclibClient.lookup(this, query) }.await()
            assertTrue("Expected a refusal, got $misused", misused is OnlineOperationResult.Failed)
            assertTrue(env.connector.requests.isEmpty())
        }
        clientTest(record = OnlineConsentRecord()) { env ->
            assertSame(OnlineOperationResult.NotAuthorized, env.search(LrclibSearchQuery.Keywords("tide")).await())
            assertTrue(env.connector.requests.isEmpty())
        }
    }

    @Test fun cancellationAbortsTheActiveRequest() = clientTest { env ->
        env.respond({ FakeOnlineHttpExchange(blockConnect = true) })
        val operation = env.lookup(query)
        eventually { env.connector.exchanges.isNotEmpty() }
        val exchange = env.connector.exchanges.single()
        exchange.blocked.awaitOnIo()
        operation.cancel()
        assertSame(OnlineOperationResult.Cancelled, operation.await())
        assertTrue(exchange.cancelled)
        assertEquals("Nothing is retried", 1, env.connector.requests.size)
    }

    @Test fun revocationAbortsTheActiveRequest() = clientTest { env ->
        env.respond({ FakeOnlineHttpExchange(blockConnect = true) })
        val operation = env.lookup(query)
        eventually { env.connector.exchanges.isNotEmpty() }
        val exchange = env.connector.exchanges.single()
        exchange.blocked.awaitOnIo()
        env.policy.setFeatureEnabled(OnlineFeature.LYRICS, false)
        assertSame(OnlineOperationResult.NotAuthorized, operation.await())
        assertTrue(exchange.cancelled)
        assertEquals(1, env.connector.requests.size)
    }

    @Test fun revocationWhilePacingSendsNothing() = clientTest { env ->
        env.respond(json(record().toString()))
        found(env.lookup(query).await())
        val waiting = env.lookup(query)
        eventually { env.clock.waiting.value == 1 }
        env.policy.setFeatureEnabled(OnlineFeature.LYRICS, false)
        assertSame(OnlineOperationResult.NotAuthorized, waiting.await())
        env.clock.advance(60_000L)
        assertEquals(1, env.connector.requests.size)
    }

    // --- Pacing and cooldowns ----------------------------------------------------------------

    @Test fun requestsArePacedAtLeastOneSecondApart() = clientTest { env ->
        env.respond(json(record().toString()), json("[]"))
        found(env.lookup(query).await())

        val second = env.search(LrclibSearchQuery.Fields("Tide"))
        eventually { env.clock.waiting.value == 1 }
        env.clock.advance(999L)
        // The manual clock has not reached the slot, so the request cannot have been sent.
        assertEquals(1, env.connector.requests.size)
        env.clock.advance(1L)
        assertTrue(completed(second.await()) is OnlineLyricsSearchResult.Results)
        assertEquals(2, env.connector.requests.size)
    }

    @Test fun onlyOneRequestRunsAtATimeAndTheNextWaitsAfterCompletion() = clientTest { env ->
        val release = CountDownLatch(1)
        val body = record().toString().toByteArray(Charsets.UTF_8)
        env.respond(
            {
                FakeOnlineHttpExchange(
                    headers = mapOf("Content-Type" to "application/json"),
                    bodyStream = { GatedInputStream(release, body) }
                )
            },
            json(record(id = 2).toString())
        )
        val first = env.lookup(query)
        eventually { env.connector.requests.size == 1 }
        val second = env.lookup(query)
        eventually { env.clock.waiting.value == 1 }
        // Past the pacing interval, only the provider's single request slot holds it back.
        env.clock.advance(1_000L)
        eventually { env.clock.waiting.value == 0 }
        repeat(20) { yield() }
        assertEquals(1, env.connector.requests.size)

        // The first request takes 1.5 s in all; the next may start only 500 ms after it ends.
        env.clock.advance(500L)
        release.countDown()
        assertEquals("3141", found(first.await()).recordId)
        eventually { env.clock.waiting.value == 1 }
        env.clock.advance(499L)
        assertEquals("The manual clock has not reached the gap's end", 1, env.connector.requests.size)
        env.clock.advance(1L)
        assertEquals("2", found(second.await()).recordId)
        assertFalse("A connection was prepared while another was open", env.overlapped.get())
    }

    @Test fun aShortRequestIsFollowedAfterTheIntervalNotTheGap() = clientTest { env ->
        env.respond(json(record().toString()), json(record(id = 2).toString()))
        // Completes at once: the 500 ms gap ends long before the 1 s interval.
        found(env.lookup(query).await())
        val second = env.lookup(query)
        eventually { env.clock.waiting.value == 1 }
        env.clock.advance(999L)
        assertEquals(1, env.connector.requests.size)
        env.clock.advance(1L)
        assertEquals("2", found(second.await()).recordId)
    }

    @Test fun retryAfterWithJitterDefersLaterRequestsAndNothingIsRetried() = clientTest(jitter = { 0.5 }) { env ->
        env.respond(text(429, "Too Many Requests", mapOf("Retry-After" to "10")), json(record().toString()))
        val limited = lookupFailure(env.lookup(query).await())
        assertEquals(OnlineLyricsFailureReason.RATE_LIMITED, limited.reason)
        assertEquals(10_000L, limited.retryAfter?.delayMillis)
        assertEquals("Nothing is retried", 1, env.connector.requests.size)
        assertEquals("Retry-After plus jitter (up to 30%)", 11_500L, env.throttle.cooldownRemaining(provider))

        // A later, user-initiated request still waits out the whole cooldown.
        val next = env.lookup(query)
        eventually { env.clock.waiting.value == 1 }
        env.clock.advance(11_499L)
        assertEquals(1, env.connector.requests.size)
        env.clock.advance(1L)
        found(next.await())
        assertEquals(2, env.connector.requests.size)
    }

    @Test fun aCooldownBeyondTheMaximumWaitIsReportedWithoutSending() = clientTest(jitter = { 0.5 }) { env ->
        env.respond(text(503, "Busy", mapOf("Retry-After" to "60")))
        assertEquals(OnlineLyricsFailureReason.PROVIDER_UNAVAILABLE, lookupFailure(env.lookup(query).await()).reason)

        val refused = lookupFailure(env.lookup(query).await())
        assertEquals(OnlineLyricsFailureReason.PROVIDER_COOLDOWN, refused.reason)
        assertEquals("The full jittered cooldown is reported", 69_000L, refused.retryAfter?.delayMillis)
        assertEquals(1, env.connector.requests.size)
    }

    /** Serves [bytes] once [release] opens, like a slow response. */
    private class GatedInputStream(private val release: CountDownLatch, bytes: ByteArray) : InputStream() {
        private val delegate = ByteArrayInputStream(bytes)

        override fun read(): Int {
            await()
            return delegate.read()
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            await()
            return delegate.read(b, off, len)
        }

        private fun await() {
            // Bounded so a broken test fails instead of hanging the build.
            check(release.await(30, TimeUnit.SECONDS)) { "Response was never released" }
        }
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
