package io.github.rsgarrido.sazanami.online

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class OnlineOperationManagerTest {
    @get:Rule val folder = TemporaryFolder()

    private val current = OnlineDisclosure.CURRENT_VERSION

    private fun consented(vararg features: OnlineFeature) = OnlineConsentRecord(
        masterEnabled = true,
        enabledFeatures = features.toSet(),
        acknowledgedDisclosureVersion = current,
        unmeteredOnly = false,
        revision = 1L,
        acknowledgedFeatureDisclosures = currentDisclosuresOf(features.asIterable())
    )

    private class Env(
        val policy: OnlineAccessPolicy,
        val manager: OnlineOperationManager,
        val connector: FakeOnlineHttpConnector,
        val clock: FakeOnlineClock,
        val stagingRoot: File
    )

    private fun managerTest(
        record: OnlineConsentRecord = consented(OnlineFeature.LYRICS, OnlineFeature.METADATA, OnlineFeature.ALBUM_ARTWORK),
        maxConcurrentOperations: Int = 2,
        respond: (OnlineConnectionRequest) -> FakeOnlineHttpExchange = { FakeOnlineHttpExchange() },
        block: suspend CoroutineScope.(Env) -> Unit
    ) = runBlocking {
        val job = SupervisorJob()
        try {
            val policy = OnlineAccessPolicy(FakeOnlineConsentPersistence(record), CoroutineScope(job + Dispatchers.Default))
            withTimeout(5_000) { policy.awaitLoadAttempt() }
            val connector = FakeOnlineHttpConnector(respond)
            val network = OnlineNetworkConditions { OnlineNetworkState(connected = true, unmetered = true) }
            val transport = OnlineHttpTransport(policy, connector, network, OnlineTransportConfig(userAgent = "Sazanami/test"), Dispatchers.IO) { NOW }
            val clock = FakeOnlineClock()
            val stagingRoot = File(folder.root, OnlineDownloadStaging.DIRECTORY_NAME)
            val manager = OnlineOperationManager(
                policy = policy,
                transport = transport,
                throttle = OnlineProviderThrottle(clock),
                searchCache = OnlineSearchCache(policy::isValid, clock),
                stagingFactory = { OnlineDownloadStaging(stagingRoot, policy::isValid, clock) },
                scope = CoroutineScope(job + Dispatchers.Default),
                maxConcurrentOperations = maxConcurrentOperations
            )
            withTimeout(20_000) { block(Env(policy, manager, connector, clock, stagingRoot)) }
        } finally {
            job.cancelAndJoin()
        }
    }

    private fun lyricsRequest(provider: OnlineProviderDescriptor, feature: OnlineFeature = OnlineFeature.LYRICS) =
        OnlineHttpRequest(feature, "https://api.example.org/search?q=tide", provider.endpointPolicy, setOf("application/json"), 1024L)

    private suspend fun eventually(condition: () -> Boolean) {
        withTimeout(5_000) { while (!condition()) delay(10) }
    }

    private fun assertNotAuthorized(result: OnlineOperationResult<*>) =
        assertSame("Expected NotAuthorized, got $result", OnlineOperationResult.NotAuthorized, result)

    // --- Authorization and lifecycle ---------------------------------------------------------

    @Test fun unauthorizedFeaturesRunNothing() = managerTest(record = consented(OnlineFeature.LYRICS)) { env ->
        var ran = false
        val operation = env.manager.start(OnlineFeature.ARTIST_PICTURES) { ran = true }
        assertNotAuthorized(operation.await())
        assertFalse(ran)
        assertEquals(OnlineOperationState.FINISHED, operation.state.value)
    }

    @Test fun authorizedOperationsCompleteAndAreNoLongerTracked() = managerTest { env ->
        val operation = env.manager.start(OnlineFeature.LYRICS) { "done" }
        val result = operation.await()
        assertTrue(result is OnlineOperationResult.Completed)
        assertEquals("done", (result as OnlineOperationResult.Completed).value)
        eventually { env.manager.activity.value == OnlineOperationActivity(0, 0) }
    }

    @Test fun failuresAreReportedWithoutLeakingTheOperation() = managerTest { env ->
        val result = env.manager.start(OnlineFeature.LYRICS) { error("boom") }.await()
        assertTrue(result is OnlineOperationResult.Failed)
        eventually { env.manager.activity.value == OnlineOperationActivity(0, 0) }
    }

    @Test fun concurrentOperationsAreBoundedAndTheRestQueue() = managerTest(maxConcurrentOperations = 2) { env ->
        val gate = CompletableDeferred<Unit>()
        val running = AtomicInteger()
        val maxRunning = AtomicInteger()
        val operations = List(3) {
            env.manager.start(OnlineFeature.LYRICS) {
                maxRunning.accumulateAndGet(running.incrementAndGet()) { a, b -> maxOf(a, b) }
                gate.await()
                running.decrementAndGet()
            }
        }
        eventually { env.manager.activity.value == OnlineOperationActivity(pending = 1, active = 2) }
        assertEquals(1, operations.count { it.state.value == OnlineOperationState.PENDING })
        gate.complete(Unit)
        operations.forEach { assertTrue(it.await() is OnlineOperationResult.Completed) }
        assertEquals(2, maxRunning.get())
    }

    @Test fun masterRevocationCancelsActiveAndQueuedOperations() = managerTest(maxConcurrentOperations = 1) { env ->
        val started = CompletableDeferred<Unit>()
        var queuedRan = false
        val active = env.manager.start(OnlineFeature.LYRICS) {
            started.complete(Unit)
            awaitCancellation()
        }
        val queued = env.manager.start(OnlineFeature.METADATA) { queuedRan = true }
        started.await()
        assertEquals(OnlineOperationState.PENDING, queued.state.value)

        env.policy.disableOnlineFeatures()
        assertNotAuthorized(active.await())
        assertNotAuthorized(queued.await())
        assertFalse("A queued operation must never start after revocation", queuedRan)
        eventually { env.manager.activity.value == OnlineOperationActivity(0, 0) }
    }

    @Test fun featureRevocationCancelsOnlyThatFeature() = managerTest { env ->
        val gate = CompletableDeferred<Unit>()
        val bothStarted = AtomicInteger()
        val lyrics = env.manager.start(OnlineFeature.LYRICS) { bothStarted.incrementAndGet(); gate.await() }
        val metadata = env.manager.start(OnlineFeature.METADATA) { bothStarted.incrementAndGet(); gate.await(); "kept" }
        eventually { bothStarted.get() == 2 }

        env.policy.setFeatureEnabled(OnlineFeature.LYRICS, false)
        assertNotAuthorized(lyrics.await())
        assertFalse(metadata.isFinished)
        gate.complete(Unit)
        assertEquals("kept", (metadata.await() as OnlineOperationResult.Completed).value)
    }

    @Test fun revokedOperationsNeverResumeAfterAccessIsReenabled() = managerTest { env ->
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var resumed = false
        val operation = env.manager.start(OnlineFeature.LYRICS) {
            started.complete(Unit)
            gate.await()
            resumed = true
        }
        started.await()
        env.policy.disableOnlineFeatures()
        env.policy.enableOnlineFeatures(current)
        assertTrue(env.policy.isAuthorized(OnlineFeature.LYRICS))
        // Whatever the timing of the access updates, the old ticket stays invalid and the
        // operation ends; only then is its wait released, so "resumed" proves nothing ran on.
        eventually { operation.isFinished }
        gate.complete(Unit)

        assertNotAuthorized(operation.await())
        assertFalse(resumed)
        // A new, explicitly started operation works.
        assertTrue(env.manager.start(OnlineFeature.LYRICS) { Unit }.await() is OnlineOperationResult.Completed)
    }

    @Test fun resultsProducedAfterRevocationAreDiscardedNotPublished() = managerTest { env ->
        val discarded = mutableListOf<String>()
        val operation = env.manager.start(OnlineFeature.LYRICS, discard = { value: String -> discarded += value }) {
            // Revocation lands while the block is finishing, with no suspension point left.
            runBlocking { env.policy.setFeatureEnabled(OnlineFeature.LYRICS, false) }
            "stale"
        }
        assertNotAuthorized(operation.await())
        assertEquals(listOf("stale"), discarded)
    }

    @Test fun callerAndOwnerCancellationCancelTheOperation() = managerTest { env ->
        val started = CompletableDeferred<Unit>()
        val byCaller = env.manager.start(OnlineFeature.LYRICS) { started.complete(Unit); awaitCancellation() }
        started.await()
        byCaller.cancel()
        assertSame(OnlineOperationResult.Cancelled, byCaller.await())

        val owner = Job()
        val ownerStarted = CompletableDeferred<Unit>()
        val byOwner = env.manager.start(OnlineFeature.LYRICS, owner = owner) { ownerStarted.complete(Unit); awaitCancellation() }
        ownerStarted.await()
        owner.cancel()
        assertSame(OnlineOperationResult.Cancelled, byOwner.await())
        eventually { env.manager.activity.value == OnlineOperationActivity(0, 0) }
    }

    @Test fun queuedOperationsCanBeCancelledByTheirCaller() = managerTest(maxConcurrentOperations = 1) { env ->
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val first = env.manager.start(OnlineFeature.LYRICS) { started.complete(Unit); gate.await() }
        var queuedRan = false
        val queued = env.manager.start(OnlineFeature.LYRICS) { queuedRan = true }
        started.await()
        queued.cancel()
        assertSame(OnlineOperationResult.Cancelled, queued.await())
        gate.complete(Unit)
        assertTrue(first.await() is OnlineOperationResult.Completed)
        assertFalse(queuedRan)
    }

    // --- Requests, throttling, caching, staging -------------------------------------------------

    @Test fun requestsAreThrottledAndAuthorizationIsRecheckedAfterTheWait() = managerTest { env ->
        val provider = testProvider(rate = OnlineRatePolicy(minIntervalMillis = 1_000L))
        val first = env.manager.start(OnlineFeature.LYRICS) { fetchBytes(provider, lyricsRequest(provider)) }.await()
        assertTrue((first as OnlineOperationResult.Completed).value is OnlineHttpResult.Success)

        val second = env.manager.start(OnlineFeature.LYRICS) { fetchBytes(provider, lyricsRequest(provider)) }
        env.clock.waiting.first { it == 1 }
        env.policy.setFeatureEnabled(OnlineFeature.LYRICS, false)
        env.clock.advance(1_000L)
        assertNotAuthorized(second.await())
        assertEquals("Nothing is sent after revocation", 1, env.connector.requests.size)
    }

    @Test fun requestsMayNarrowTheProvidersEndpointPolicyButNeverReplaceIt() = managerTest { env ->
        val provider = testProvider()
        suspend fun send(policy: OnlineEndpointPolicy) = env.manager.start(OnlineFeature.LYRICS) {
            fetchBytes(
                provider,
                OnlineHttpRequest(OnlineFeature.LYRICS, "https://api.example.org/search", policy, setOf("application/json"), 1024L)
            )
        }.await()
        val narrowed = provider.endpointPolicy.narrowedTo(mapOf("api.example.org" to setOf("/search")))
        assertTrue(send(narrowed) is OnlineOperationResult.Completed)
        assertTrue(send(OnlineEndpointPolicy(setOf("api.example.org"))) is OnlineOperationResult.Failed)
        assertEquals(1, env.connector.requests.size)
    }

    @Test fun providerRateLimitsAreSharedAcrossFeatures() = managerTest { env ->
        val provider = testProvider(
            features = setOf(OnlineFeature.LYRICS, OnlineFeature.METADATA),
            rate = OnlineRatePolicy(minIntervalMillis = 1_000L)
        )
        env.manager.start(OnlineFeature.LYRICS) { fetchBytes(provider, lyricsRequest(provider)) }.await()
        val metadata = env.manager.start(OnlineFeature.METADATA) {
            fetchBytes(provider, lyricsRequest(provider, OnlineFeature.METADATA))
        }
        env.clock.waiting.first { it == 1 }
        assertEquals(1, env.connector.requests.size)
        env.clock.advance(1_000L)
        assertTrue(metadata.await() is OnlineOperationResult.Completed)
        assertEquals(2, env.connector.requests.size)
    }

    @Test fun retryAfterBeyondTheMaximumWaitIsReturnedWithoutAnotherRequest() = managerTest(
        respond = { FakeOnlineHttpExchange(statusCode = 429, headers = mapOf("Retry-After" to "120")) }
    ) { env ->
        val provider = testProvider(rate = OnlineRatePolicy(minIntervalMillis = 0L, maxWaitMillis = 30_000L))
        val limited = env.manager.start(OnlineFeature.LYRICS) { fetchBytes(provider, lyricsRequest(provider)) }.await()
        val error = (limited as OnlineOperationResult.Completed).value as OnlineHttpResult.HttpError
        assertTrue(error.isRateLimited)

        val next = env.manager.start(OnlineFeature.LYRICS) { fetchBytes(provider, lyricsRequest(provider)) }.await()
        val failure = (next as OnlineOperationResult.Completed).value as OnlineHttpResult.Failure
        assertEquals(OnlineFailureReason.PROVIDER_COOLDOWN, failure.reason)
        assertEquals(120_000L, failure.retryAfter?.delayMillis)
        assertEquals("No automatic retry", 1, env.connector.requests.size)
    }

    @Test fun searchResultsAreCachedOnlyWhileAuthorizedAndWhenAllowed() = managerTest { env ->
        val provider = testProvider()
        val noCache = testProvider(id = "provider_b", cachePolicy = OnlineSearchCachePolicy.Disabled)
        val fetches = AtomicInteger()
        suspend fun searchWith(target: OnlineProviderDescriptor) = env.manager.start(OnlineFeature.LYRICS) {
            search(target, mapOf("q" to "tide"), String::class.java) { "result-${fetches.incrementAndGet()}" }
        }.await().let { (it as OnlineOperationResult.Completed).value }

        assertEquals("result-1", searchWith(provider))
        assertEquals("result-1", searchWith(provider))
        assertEquals("result-2", searchWith(noCache))
        assertEquals("result-3", searchWith(noCache))

        env.policy.disableOnlineFeatures()
        eventually { env.manager.searchCache.size == 0 }
        env.policy.enableOnlineFeatures(current)
        assertEquals("Re-enabling never revives old results", "result-4", searchWith(provider))
    }

    @Test fun stagedDownloadsBelongToTheCallerUntilAuthorizationEnds() = managerTest(
        respond = { FakeOnlineHttpExchange(headers = mapOf("Content-Type" to "image/jpeg"), body = byteArrayOf(1, 2, 3)) }
    ) { env ->
        val provider = testProvider(features = setOf(OnlineFeature.ALBUM_ARTWORK))
        val request = OnlineHttpRequest(
            OnlineFeature.ALBUM_ARTWORK, "https://api.example.org/cover.jpg", provider.endpointPolicy, setOf("image/jpeg"), 1024L
        )
        val result = env.manager.start(OnlineFeature.ALBUM_ARTWORK) { stage(provider, request) }.await()
        val staged = ((result as OnlineOperationResult.Completed).value as OnlineHttpResult.Success).body
        assertTrue("Completed operations hand their file to the caller", staged.isAvailable)

        env.policy.setFeatureEnabled(OnlineFeature.ALBUM_ARTWORK, false)
        eventually { !staged.isAvailable }
        assertTrue(env.stagingRoot.listFiles().orEmpty().isEmpty())
    }

    @Test fun cancelledOperationsDeleteTheirStagedFiles() = managerTest(
        respond = { FakeOnlineHttpExchange(headers = mapOf("Content-Type" to "image/jpeg"), body = byteArrayOf(1)) }
    ) { env ->
        val provider = testProvider(features = setOf(OnlineFeature.ALBUM_ARTWORK))
        val request = OnlineHttpRequest(
            OnlineFeature.ALBUM_ARTWORK, "https://api.example.org/cover.jpg", provider.endpointPolicy, setOf("image/jpeg"), 1024L
        )
        val staged = CompletableDeferred<OnlineStagedFile>()
        val operation = env.manager.start(OnlineFeature.ALBUM_ARTWORK) {
            staged.complete((stage(provider, request) as OnlineHttpResult.Success).body)
            awaitCancellation()
        }
        val file = staged.await()
        assertTrue(file.isAvailable)
        operation.cancel()
        assertSame(OnlineOperationResult.Cancelled, operation.await())
        eventually { !file.isAvailable }

        val failed = env.manager.start(OnlineFeature.ALBUM_ARTWORK) {
            stage(provider, request)
            error("Later step failed")
        }
        assertTrue(failed.await() is OnlineOperationResult.Failed)
        eventually { env.stagingRoot.listFiles().orEmpty().isEmpty() }
    }

    @Test fun stagingRefusesRequestsThatCannotFitWithoutSendingThem() = managerTest { env ->
        val provider = testProvider(features = setOf(OnlineFeature.ALBUM_ARTWORK))
        val tooLarge = OnlineHttpRequest(
            OnlineFeature.ALBUM_ARTWORK, "https://api.example.org/cover.jpg", provider.endpointPolicy, setOf("image/jpeg"),
            OnlineDownloadStaging.DEFAULT_MAX_FILE_BYTES + 1
        )
        val result = env.manager.start(OnlineFeature.ALBUM_ARTWORK) { stage(provider, tooLarge) }.await()
        val failure = (result as OnlineOperationResult.Completed).value as OnlineHttpResult.Failure
        assertEquals(OnlineFailureReason.STORAGE_LIMIT, failure.reason)
        assertTrue(env.connector.requests.isEmpty())
    }

    // --- Temporary data ------------------------------------------------------------------------

    @Test fun temporaryDataIsReportedWithoutCreatingStaging() = managerTest { env ->
        assertFalse(env.manager.hasTemporaryData)
        assertTrue("Nothing to clear is a success", env.manager.clearTemporaryData())
        assertFalse("Checking or clearing never creates the staging directory", env.stagingRoot.exists())
    }

    @Test fun registeredHoldersAreReportedClearedAndPrunedUntilDisposed() = managerTest { env ->
        val held = java.util.concurrent.atomic.AtomicBoolean(true)
        val clears = AtomicInteger()
        val prunes = kotlinx.coroutines.flow.MutableStateFlow(0)
        val holder = object : OnlineTemporaryDataHolder {
            override fun hasTemporaryData() = held.get()
            override fun clearTemporaryData() {
                clears.incrementAndGet()
                held.set(false)
            }
            override fun pruneTemporaryData() {
                prunes.value += 1
            }
        }
        val registration = env.manager.registerTemporaryDataHolder(holder)
        assertTrue(env.manager.hasTemporaryData)
        assertTrue(env.manager.clearTemporaryData())
        assertEquals(1, clears.get())
        assertFalse(env.manager.hasTemporaryData)
        assertFalse("Clearing never creates the staging directory", env.stagingRoot.exists())

        // Every change of authorization reaches the holder, which checks its own tickets.
        val before = prunes.value
        env.policy.setFeatureEnabled(OnlineFeature.LYRICS, false)
        withTimeout(5_000) { prunes.first { it > before } }

        registration.dispose()
        held.set(true)
        assertFalse(env.manager.hasTemporaryData)
        assertTrue(env.manager.clearTemporaryData())
        assertEquals(1, clears.get())
    }

    @Test fun clearingTemporaryDataRemovesCachedResultsAndStagedFilesOnly() = managerTest(
        respond = { FakeOnlineHttpExchange(headers = mapOf("Content-Type" to "image/jpeg"), body = byteArrayOf(1, 2, 3)) }
    ) { env ->
        val searchProvider = testProvider()
        env.manager.start(OnlineFeature.LYRICS) {
            search(searchProvider, mapOf("q" to "tide"), String::class.java) { "result" }
        }.await()
        assertTrue(env.manager.hasTemporaryData)

        val artworkProvider = testProvider(id = "provider_art", features = setOf(OnlineFeature.ALBUM_ARTWORK))
        val request = OnlineHttpRequest(
            OnlineFeature.ALBUM_ARTWORK, "https://api.example.org/cover.jpg", artworkProvider.endpointPolicy,
            setOf("image/jpeg"), 1024L
        )
        val result = env.manager.start(OnlineFeature.ALBUM_ARTWORK) { stage(artworkProvider, request) }.await()
        val staged = ((result as OnlineOperationResult.Completed).value as OnlineHttpResult.Success).body
        val saved = File(folder.newFolder("files"), "visual_assets/cover.jpg").apply {
            parentFile!!.mkdirs()
            writeText("saved")
        }
        val unrelatedCache = File(folder.root, "artwork_cache/cover.jpg").apply {
            parentFile!!.mkdirs()
            writeText("cache")
        }

        assertTrue(env.manager.clearTemporaryData())
        assertFalse(env.manager.hasTemporaryData)
        assertEquals(0, env.manager.searchCache.size)
        assertFalse(staged.isAvailable)
        assertTrue(env.stagingRoot.listFiles().orEmpty().isEmpty())
        assertEquals("saved", saved.readText())
        assertEquals("cache", unrelatedCache.readText())
        assertTrue("Clearing is not a revocation", env.policy.isAuthorized(OnlineFeature.LYRICS))
    }

    @Test fun backupRestoreResetCancelsOperationsAndClearsOnlyTemporaryData() = managerTest(
        maxConcurrentOperations = 1,
        respond = { FakeOnlineHttpExchange(headers = mapOf("Content-Type" to "image/jpeg"), body = byteArrayOf(1)) }
    ) { env ->
        val provider = testProvider(features = setOf(OnlineFeature.LYRICS, OnlineFeature.ALBUM_ARTWORK))
        val keptOutside = File(folder.root, "library_asset.jpg").apply { writeBytes(byteArrayOf(9)) }
        env.manager.start(OnlineFeature.LYRICS) {
            search(provider, mapOf("q" to "tide"), String::class.java) { "candidates" }
        }.await()
        val request = OnlineHttpRequest(
            OnlineFeature.ALBUM_ARTWORK, "https://api.example.org/cover.jpg", provider.endpointPolicy, setOf("image/jpeg"), 1024L
        )
        val staged = ((env.manager.start(OnlineFeature.ALBUM_ARTWORK) { stage(provider, request) }.await()
            as OnlineOperationResult.Completed).value as OnlineHttpResult.Success).body
        val started = CompletableDeferred<Unit>()
        val active = env.manager.start(OnlineFeature.LYRICS) { started.complete(Unit); awaitCancellation() }
        var queuedRan = false
        val queued = env.manager.start(OnlineFeature.METADATA) { queuedRan = true }
        started.await()
        assertTrue(env.manager.hasTemporaryData)

        val reset = OnlineRestoreReset(policy = { env.policy }, temporaryData = OperationManagerTemporaryData { env.manager })
        assertEquals(OnlineRestoreResetOutcome.RESET, reset.reset())

        assertNotAuthorized(active.await())
        assertNotAuthorized(queued.await())
        assertFalse(queuedRan)
        assertFalse(staged.isAvailable)
        assertEquals(0, env.manager.searchCache.size)
        assertFalse(env.manager.hasTemporaryData)
        assertTrue("Content outside staging is never touched", keptOutside.isFile)
        assertTrue(env.policy.access.value.authorizedFeatures.isEmpty())
        assertNotAuthorized(env.manager.start(OnlineFeature.LYRICS) { "after" }.await())
    }

    @Test fun temporaryDataAdapterNeverCreatesAManager() = runBlocking {
        var lookups = 0
        val data = OperationManagerTemporaryData { lookups++; null }
        assertFalse(data.hasData())
        assertTrue(data.clear())
        assertEquals(2, lookups)
    }

    private suspend fun awaitCancellation(): Nothing = kotlinx.coroutines.awaitCancellation()

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
