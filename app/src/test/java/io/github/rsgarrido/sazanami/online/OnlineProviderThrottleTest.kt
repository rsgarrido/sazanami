package io.github.rsgarrido.sazanami.online

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OnlineProviderThrottleTest {
    private val clock = FakeOnlineClock()
    private val authorized = {}

    private fun granted(decision: OnlineProviderThrottle.Decision): OnlinePermit {
        assertTrue("Expected a grant, got $decision", decision is OnlineProviderThrottle.Decision.Granted)
        return (decision as OnlineProviderThrottle.Decision.Granted).permit
    }

    private fun httpError(status: Int, retryAfterMillis: Long? = null) = OnlineHttpResult.HttpError(
        statusCode = status,
        retryAfter = retryAfterMillis?.let(::OnlineRetryAfter),
        headers = OnlineResponseHeaders(emptyMap()),
        host = "api.example.org"
    )

    private fun throttleTest(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) = runBlocking {
        withTimeout(10_000) { block() }
    }

    @Test fun requestsToOneProviderAreSpacedByItsMinimumInterval() = throttleTest {
        val throttle = OnlineProviderThrottle(clock)
        val provider = testProvider(rate = OnlineRatePolicy(minIntervalMillis = 1_000L))
        granted(throttle.acquire(provider, authorized)).release()

        val second = async(Dispatchers.Default) { throttle.acquire(provider, authorized) }
        clock.waiting.first { it == 1 }
        clock.advance(999L)
        yield()
        assertFalse(second.isCompleted)
        clock.advance(1L)
        granted(second.await()).release()
    }

    @Test fun featuresUsingTheSameProviderShareItsRateLimit() = throttleTest {
        val throttle = OnlineProviderThrottle(clock)
        val rate = OnlineRatePolicy(minIntervalMillis = 1_000L)
        val forLyrics = testProvider(features = setOf(OnlineFeature.LYRICS, OnlineFeature.METADATA), rate = rate)
        // Same identity, as another feature's code path would describe it.
        val forMetadata = testProvider(features = setOf(OnlineFeature.METADATA), rate = rate)
        val other = testProvider(id = "provider_b", rate = rate)

        granted(throttle.acquire(forLyrics, authorized)).release()
        // A different provider is not slowed down by provider_a.
        granted(throttle.acquire(other, authorized)).release()

        val shared = async(Dispatchers.Default) { throttle.acquire(forMetadata, authorized) }
        clock.waiting.first { it == 1 }
        assertFalse(shared.isCompleted)
        clock.advance(1_000L)
        granted(shared.await()).release()
    }

    @Test fun globalConcurrencyIsBoundedAcrossProviders() = throttleTest {
        val throttle = OnlineProviderThrottle(clock, maxConcurrentRequests = 1)
        val first = granted(throttle.acquire(testProvider(id = "provider_a"), authorized))
        val second = async(Dispatchers.Default) { throttle.acquire(testProvider(id = "provider_b"), authorized) }
        repeat(20) { yield() }
        assertFalse("Second request must wait for the global permit", second.isCompleted)
        first.release()
        granted(second.await()).release()
    }

    @Test fun permitsAreReleasedOnlyOnce() = throttleTest {
        val throttle = OnlineProviderThrottle(clock, maxConcurrentRequests = 1)
        val provider = testProvider(rate = OnlineRatePolicy(minIntervalMillis = 0L, maxConcurrentRequests = 1))
        val permit = granted(throttle.acquire(provider, authorized))
        permit.release()
        permit.release()
        val next = granted(throttle.acquire(provider, authorized))
        val blocked = async(Dispatchers.Default) { throttle.acquire(provider, authorized) }
        repeat(20) { yield() }
        assertFalse("A double release must not create an extra permit", blocked.isCompleted)
        next.release()
        granted(blocked.await()).release()
    }

    @Test fun retryAfterDefersLaterRequestsWithinTheMaximumWait() = throttleTest {
        val throttle = OnlineProviderThrottle(clock)
        val provider = testProvider(rate = OnlineRatePolicy(minIntervalMillis = 0L, maxWaitMillis = 30_000L))
        throttle.record(provider, httpError(429, retryAfterMillis = 20_000L))
        assertEquals(20_000L, throttle.cooldownRemaining(provider))
        assertNull("Cooldowns are per provider", throttle.cooldownRemaining(testProvider(id = "provider_b")))

        val waiting = async(Dispatchers.Default) { throttle.acquire(provider, authorized) }
        clock.waiting.first { it == 1 }
        clock.advance(19_999L)
        yield()
        assertFalse(waiting.isCompleted)
        clock.advance(1L)
        granted(waiting.await()).release()
    }

    @Test fun cooldownLongerThanTheMaximumWaitIsReportedNotWaitedOut() = throttleTest {
        val throttle = OnlineProviderThrottle(clock)
        val provider = testProvider(rate = OnlineRatePolicy(minIntervalMillis = 0L, maxWaitMillis = 30_000L))
        throttle.record(provider, httpError(503, retryAfterMillis = 120_000L))

        val decision = throttle.acquire(provider, authorized)
        assertTrue(decision is OnlineProviderThrottle.Decision.Cooldown)
        assertEquals(120_000L, (decision as OnlineProviderThrottle.Decision.Cooldown).retryAfter.delayMillis)
        assertEquals(0, clock.waiting.value)

        // Never earlier than permitted: still refused one millisecond before the end...
        clock.advance(89_999L)
        assertTrue(throttle.acquire(provider, authorized) is OnlineProviderThrottle.Decision.Cooldown)
        // ...and then a normal (waited) grant once within the maximum wait.
        clock.advance(1L)
        val later = async(Dispatchers.Default) { throttle.acquire(provider, authorized) }
        clock.waiting.first { it == 1 }
        clock.advance(30_000L)
        granted(later.await()).release()
    }

    @Test fun temporaryFailuresWithoutRetryAfterUseTheProviderCooldown() = throttleTest {
        val throttle = OnlineProviderThrottle(clock)
        val provider = testProvider(
            rate = OnlineRatePolicy(minIntervalMillis = 0L, temporaryFailureCooldownMillis = 45_000L, maxWaitMillis = 0L)
        )
        assertNull("A provider never throttled has no cooldown", throttle.cooldownRemaining(provider))
        throttle.record(provider, httpError(404))
        throttle.record(provider, OnlineHttpResult.Failure(OnlineFailureReason.TIMEOUT))
        assertNull("Permanent errors and local failures set no cooldown", throttle.cooldownRemaining(provider))

        throttle.record(provider, httpError(502))
        assertEquals(45_000L, throttle.cooldownRemaining(provider))
        assertTrue(throttle.acquire(provider, authorized) is OnlineProviderThrottle.Decision.Cooldown)

        // A shorter later hint never shortens an existing cooldown.
        throttle.record(provider, httpError(429, retryAfterMillis = 1_000L))
        assertEquals(45_000L, throttle.cooldownRemaining(provider))
    }

    @Test fun waitingIsCancellableAndLeaksNoPermits() = throttleTest {
        val throttle = OnlineProviderThrottle(clock, maxConcurrentRequests = 1)
        val provider = testProvider(rate = OnlineRatePolicy(minIntervalMillis = 1_000L))
        granted(throttle.acquire(provider, authorized)).release()

        val waiter = launch(Dispatchers.Default) { throttle.acquire(provider, authorized) }
        clock.waiting.first { it == 1 }
        waiter.cancelAndJoin()
        assertEquals(0, clock.waiting.value)

        clock.advance(10_000L)
        granted(throttle.acquire(provider, authorized)).release()
    }

    @Test fun authorizationIsRevalidatedAfterWaitingAndBeforeTheRequestStarts() = throttleTest {
        val throttle = OnlineProviderThrottle(clock, maxConcurrentRequests = 1)
        val provider = testProvider(rate = OnlineRatePolicy(minIntervalMillis = 1_000L))
        granted(throttle.acquire(provider, authorized)).release()

        val revoked = CompletableDeferred<Unit>()
        val waiter = async(Dispatchers.Default) {
            throttle.acquire(provider) { if (revoked.isCompleted) throw OnlineOperationRevokedException(OnlineFeature.LYRICS) }
        }
        clock.waiting.first { it == 1 }
        revoked.complete(Unit)
        clock.advance(1_000L)
        try {
            waiter.await()
            fail("A revoked caller must not be granted a request")
        } catch (_: OnlineOperationRevokedException) {
            // Expected.
        }
        // The refused caller holds no permit: the next request proceeds normally.
        clock.advance(1_000L)
        granted(throttle.acquire(provider, authorized)).release()
    }
}
