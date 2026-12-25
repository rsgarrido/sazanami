package io.github.rsgarrido.sazanami.online

import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue

/**
 * Provider clients through the real operation manager, throttle and transport, with a scripted
 * connector and a manual clock: no request ever leaves the machine.
 */
internal class OnlineClientTestEnvironment(
    val policy: OnlineAccessPolicy,
    val manager: OnlineOperationManager,
    val throttle: OnlineProviderThrottle,
    val connector: FakeOnlineHttpConnector,
    val clock: FakeOnlineClock,
    private val responses: ConcurrentLinkedQueue<() -> FakeOnlineHttpExchange>,
    /** Set if a connection was prepared while an earlier exchange was still open. */
    val overlapped: AtomicBoolean
) {
    fun respond(vararg exchanges: () -> FakeOnlineHttpExchange) {
        exchanges.forEach { responses += it }
    }

    fun <T> start(
        feature: OnlineFeature = OnlineFeature.ARTIST_PICTURES,
        block: suspend OnlineOperationScope.() -> T
    ): OnlineOperation<T> = manager.start(feature, block = block)

    suspend fun eventually(condition: () -> Boolean) {
        withTimeout(5_000) { while (!condition()) delay(5) }
    }

    companion object {
        const val NOW = 1_700_000_000_000L

        fun consented(features: Set<OnlineFeature> = setOf(OnlineFeature.ARTIST_PICTURES)) = OnlineConsentRecord(
            masterEnabled = true,
            enabledFeatures = features,
            acknowledgedDisclosureVersion = OnlineDisclosure.CURRENT_VERSION,
            unmeteredOnly = false,
            revision = 1L,
            acknowledgedFeatureDisclosures = currentDisclosuresOf(features)
        )

        fun json(body: String, status: Int = 200, headers: Map<String, String> = emptyMap()): () -> FakeOnlineHttpExchange = {
            FakeOnlineHttpExchange(
                statusCode = status,
                headers = mapOf("Content-Type" to "application/json; charset=utf-8") + headers,
                body = body.toByteArray(Charsets.UTF_8)
            )
        }

        fun text(status: Int, body: String = "", headers: Map<String, String> = emptyMap()): () -> FakeOnlineHttpExchange = {
            FakeOnlineHttpExchange(
                statusCode = status,
                headers = mapOf("Content-Type" to "text/html") + headers,
                body = body.toByteArray(Charsets.UTF_8)
            )
        }

        fun <T> completed(result: OnlineOperationResult<T>): T {
            assertTrue("Expected completion, got $result", result is OnlineOperationResult.Completed)
            return (result as OnlineOperationResult.Completed).value
        }
    }
}

internal fun onlineClientTest(
    root: File,
    record: OnlineConsentRecord = OnlineClientTestEnvironment.consented(),
    jitter: OnlineJitterSource = OnlineJitterSource { 0.5 },
    config: OnlineTransportConfig = OnlineTransportConfig(),
    block: suspend CoroutineScope.(OnlineClientTestEnvironment) -> Unit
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
        val transport = OnlineHttpTransport(
            policy,
            connector,
            OnlineNetworkConditions { network.get() },
            config = config,
            ioDispatcher = Dispatchers.IO
        ) { OnlineClientTestEnvironment.NOW }
        val clock = FakeOnlineClock()
        val throttle = OnlineProviderThrottle(clock, jitter = jitter)
        val stagingRoot = File(root, OnlineDownloadStaging.DIRECTORY_NAME)
        val manager = OnlineOperationManager(
            policy = policy,
            transport = transport,
            throttle = throttle,
            searchCache = OnlineSearchCache(policy::isValid, clock),
            stagingFactory = { OnlineDownloadStaging(stagingRoot, policy::isValid, clock) },
            scope = CoroutineScope(job + Dispatchers.Default)
        )
        withTimeout(20_000) {
            block(OnlineClientTestEnvironment(policy, manager, throttle, connector, clock, responses, overlapped))
        }
    } finally {
        job.cancelAndJoin()
    }
}
