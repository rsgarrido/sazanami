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

    // --- Cooldown jitter ---------------------------------------------------------------------

    private fun jittered(ratio: Double = 0.3, maxWaitMillis: Long = 30_000L, temporaryCooldownMillis: Long = 60_000L) =
        testProvider(
            rate = OnlineRatePolicy(
                minIntervalMillis = 0L,
                temporaryFailureCooldownMillis = temporaryCooldownMillis,
                maxWaitMillis = maxWaitMillis,
                cooldownJitterRatio = ratio
            )
        )

    @Test fun jitterLengthensRetryAfterForProvidersThatRequestIt() = throttleTest {
        val throttle = OnlineProviderThrottle(clock, jitter = { 0.5 })
        val provider = jittered()
        throttle.record(provider, httpError(429, retryAfterMillis = 10_000L))
        assertEquals("Retry-After plus 0.5 of the 30% allowance", 11_500L, throttle.cooldownRemaining(provider))

        val waiting = async(Dispatchers.Default) { throttle.acquire(provider, authorized) }
        clock.waiting.first { it == 1 }
        clock.advance(11_499L)
        yield()
        assertFalse("Never earlier than the jittered cooldown", waiting.isCompleted)
        clock.advance(1L)
        granted(waiting.await()).release()
    }

    @Test fun jitterIsBoundedAndNeverShortensTheCooldown() {
        val expected = mapOf(
            -1.0 to 10_000L,
            Double.NaN to 10_000L,
            0.0 to 10_000L,
            0.999 to 12_997L,
            1.0 to 13_000L,
            5.0 to 13_000L,
            Double.POSITIVE_INFINITY to 10_000L
        )
        expected.forEach { (fraction, cooldown) ->
            val throttle = OnlineProviderThrottle(FakeOnlineClock(), jitter = { fraction })
            val provider = jittered()
            throttle.record(provider, httpError(503, retryAfterMillis = 10_000L))
            assertEquals("Jitter fraction $fraction", cooldown, throttle.cooldownRemaining(provider))
        }
    }

    @Test fun jitterAppliesToTheDefaultTemporaryFailureCooldown() {
        val throttle = OnlineProviderThrottle(clock, jitter = { 0.5 })
        val provider = jittered(temporaryCooldownMillis = 20_000L)
        throttle.record(provider, httpError(500))
        assertEquals(23_000L, throttle.cooldownRemaining(provider))
        // An immediate Retry-After of zero gains no jitter, and never shortens the cooldown.
        throttle.record(provider, httpError(429, retryAfterMillis = 0L))
        assertEquals(23_000L, throttle.cooldownRemaining(provider))
    }

    @Test fun providersWithoutJitterKeepTheirExactCooldowns() {
        val throttle = OnlineProviderThrottle(clock, jitter = { error("Jitter must not be drawn for this provider") })
        val provider = testProvider(
            rate = OnlineRatePolicy(minIntervalMillis = 0L, temporaryFailureCooldownMillis = 45_000L)
        )
        throttle.record(provider, httpError(429, retryAfterMillis = 10_000L))
        assertEquals(10_000L, throttle.cooldownRemaining(provider))
        throttle.record(provider, httpError(502))
        assertEquals(45_000L, throttle.cooldownRemaining(provider))
    }

    @Test fun aJitteredCooldownBeyondTheMaximumWaitIsReportedInFull() = throttleTest {
        val throttle = OnlineProviderThrottle(clock, jitter = { 1.0 })
        val provider = jittered(maxWaitMillis = 10_000L)
        // 9 s fits the maximum wait; with up to 30% jitter (2.7 s) it does not.
        throttle.record(provider, httpError(429, retryAfterMillis = 9_000L))

        val refused = throttle.acquire(provider, authorized)
        assertTrue(refused is OnlineProviderThrottle.Decision.Cooldown)
        assertEquals(11_700L, (refused as OnlineProviderThrottle.Decision.Cooldown).retryAfter.delayMillis)

        clock.advance(1_699L)
        assertTrue(throttle.acquire(provider, authorized) is OnlineProviderThrottle.Decision.Cooldown)
        clock.advance(1L)
        val later = async(Dispatchers.Default) { throttle.acquire(provider, authorized) }
        clock.waiting.first { it == 1 }
        clock.advance(9_999L)
        yield()
        assertFalse(later.isCompleted)
        clock.advance(1L)
        granted(later.await()).release()
    }

    @Test fun jitterRatiosAreValidated() {
        listOf(-0.1, 1.5, Double.NaN).forEach { ratio ->
            try {
                OnlineRatePolicy(minIntervalMillis = 0L, cooldownJitterRatio = ratio)
                fail("Ratio $ratio must be rejected")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
        assertEquals(0.0, OnlineRatePolicy(minIntervalMillis = 0L).cooldownJitterRatio, 0.0)
    }

    // --- Completion pacing -------------------------------------------------------------------
    //
    // The manual clock only moves when a test advances it, so a request waiting for a later time
    // cannot be granted early, and clock.waiting shows when a caller is suspended on such a wait.

    private fun paced(id: String = "provider_a") = testProvider(
        id = id,
        rate = OnlineRatePolicy(minIntervalMillis = 1_000L, maxConcurrentRequests = 1, minGapAfterCompletionMillis = 500L)
    )

    /** Releases [permit] as a request that reached the network. */
    private fun finishConnected(permit: OnlinePermit) {
        permit.markConnectionAttempted()
        permit.release()
    }

    @Test fun aShortRequestIsFollowedAfterTheIntervalNotTheGap() = throttleTest {
        val throttle = OnlineProviderThrottle(clock)
        val provider = paced()
        val first = granted(throttle.acquire(provider, authorized))
        clock.advance(100L)
        finishConnected(first) // Gap until 600, interval until 1 000.

        val second = async(Dispatchers.Default) { throttle.acquire(provider, authorized) }
        clock.waiting.first { it == 1 }
        clock.advance(899L)
        yield()
        assertFalse(second.isCompleted)
        clock.advance(1L)
        granted(second.await()).release()
    }

    @Test fun aLongRequestIsFollowedAfterItsCompletionGapWithoutHoldingAGlobalPermit() = throttleTest {
        val throttle = OnlineProviderThrottle(clock, maxConcurrentRequests = 1)
        val provider = paced()
        val first = granted(throttle.acquire(provider, authorized))

        val second = async(Dispatchers.Default) { throttle.acquire(provider, authorized) }
        clock.waiting.first { it == 1 }
        clock.advance(1_000L)
        // Its slot has come, but the first request still holds the provider's only request slot.
        clock.waiting.first { it == 0 }
        repeat(20) { yield() }
        assertFalse(second.isCompleted)

        clock.advance(500L)
        finishConnected(first) // Finished at 1 500: the next start is due at 2 000.
        clock.waiting.first { it == 1 }
        // The wait holds no global permit: with a single one, another provider still proceeds.
        granted(throttle.acquire(testProvider(id = "provider_b"), authorized)).release()

        clock.advance(499L)
        yield()
        assertFalse(second.isCompleted)
        clock.advance(1L)
        granted(second.await()).release()
    }

    @Test fun requestsThatNeverConnectedAddNoGap() = throttleTest {
        val throttle = OnlineProviderThrottle(clock)
        val provider = paced()
        val refused = granted(throttle.acquire(provider, authorized))
        clock.advance(1_500L)
        refused.release() // E.g. offline or revoked before connecting.

        val next = granted(throttle.acquire(provider, authorized))
        assertEquals("Granted without waiting", 0, clock.waiting.value)
        clock.advance(1_200L)
        finishConnected(next) // Finished at 2 700: the gap (to 3 200) outlasts the interval (2 500).

        val third = async(Dispatchers.Default) { throttle.acquire(provider, authorized) }
        clock.waiting.first { it == 1 }
        clock.advance(499L)
        yield()
        assertFalse(third.isCompleted)
        clock.advance(1L)
        granted(third.await()).release()
    }

    @Test fun providersWithoutCompletionPacingAreUnaffected() = throttleTest {
        val throttle = OnlineProviderThrottle(clock)
        val provider = testProvider(rate = OnlineRatePolicy(minIntervalMillis = 1_000L))
        val first = granted(throttle.acquire(provider, authorized))
        clock.advance(1_500L)
        finishConnected(first)
        granted(throttle.acquire(provider, authorized)).release()
        assertEquals("No gap after completion", 0, clock.waiting.value)
    }

    @Test fun cancellationDuringTheCompletionGapReleasesTheProviderSlot() = throttleTest {
        val throttle = OnlineProviderThrottle(clock, maxConcurrentRequests = 1)
        val provider = paced()
        val first = granted(throttle.acquire(provider, authorized))
        val waiter = async(Dispatchers.Default) { throttle.acquire(provider, authorized) }
        clock.waiting.first { it == 1 }
        clock.advance(1_000L)
        clock.waiting.first { it == 0 }
        clock.advance(500L)
        finishConnected(first)
        clock.waiting.first { it == 1 } // In the completion gap.

        waiter.cancelAndJoin()
        assertEquals(0, clock.waiting.value)
        clock.advance(10_000L)
        // Neither the provider slot nor the single global permit leaked.
        granted(throttle.acquire(provider, authorized)).release()
        granted(throttle.acquire(testProvider(id = "provider_b"), authorized)).release()
    }

    @Test fun authorizationIsRevalidatedAfterTheCompletionGap() = throttleTest {
        val throttle = OnlineProviderThrottle(clock)
        val provider = paced()
        val first = granted(throttle.acquire(provider, authorized))
        val revoked = CompletableDeferred<Unit>()
        val waiter = async(Dispatchers.Default) {
            throttle.acquire(provider) { if (revoked.isCompleted) throw OnlineOperationRevokedException(OnlineFeature.LYRICS) }
        }
        clock.waiting.first { it == 1 }
        clock.advance(1_000L)
        clock.waiting.first { it == 0 }
        clock.advance(500L)
        finishConnected(first)
        clock.waiting.first { it == 1 }
        revoked.complete(Unit)
        clock.advance(500L)
        try {
            waiter.await()
            fail("A revoked caller must not be granted a request")
        } catch (_: OnlineOperationRevokedException) {
            // Expected.
        }
        granted(throttle.acquire(provider, authorized)).release()
    }

    @Test fun overlappingCallersKeepTheIntervalFromActualStartsAndTheGapFromCompletions() = throttleTest {
        val throttle = OnlineProviderThrottle(clock)
        val provider = paced()
        val first = granted(throttle.acquire(provider, authorized)) // Starts at 0.
        val second = async(Dispatchers.Default) { throttle.acquire(provider, authorized) } // Slot 1 000.
        clock.waiting.first { it == 1 }
        val third = async(Dispatchers.Default) { throttle.acquire(provider, authorized) } // Slot 2 000.
        clock.waiting.first { it == 2 }

        clock.advance(1_500L)
        clock.waiting.first { it == 1 } // Second waits for the slot; third for its own reserved time.
        finishConnected(first) // Finished at 1 500: second may start at 2 000.
        clock.waiting.first { it == 2 }
        clock.advance(499L)
        yield()
        assertFalse(second.isCompleted)
        clock.advance(1L)
        val secondPermit = granted(second.await()) // Starts at 2 000.

        // Third's reserved time has passed, but second holds the slot.
        clock.waiting.first { it == 0 }
        repeat(20) { yield() }
        assertFalse(third.isCompleted)
        clock.advance(100L)
        finishConnected(secondPermit) // Finished at 2 100: gap to 2 600, interval to 3 000.
        clock.waiting.first { it == 1 }
        clock.advance(899L)
        yield()
        assertFalse("One second after second's actual start, not its reserved slot", third.isCompleted)
        clock.advance(1L)
        granted(third.await()).release()
    }

    @Test fun completionPacingNeverShortensACooldown() = throttleTest {
        // A cooldown longer than the gap: the cooldown decides.
        val throttle = OnlineProviderThrottle(clock)
        val provider = paced()
        val first = granted(throttle.acquire(provider, authorized))
        clock.advance(1_500L)
        finishConnected(first) // Gap to 2 000.
        throttle.record(provider, httpError(429, retryAfterMillis = 3_000L)) // Cooldown to 4 500.
        val afterCooldown = async(Dispatchers.Default) { throttle.acquire(provider, authorized) }
        clock.waiting.first { it == 1 }
        clock.advance(2_999L)
        yield()
        assertFalse(afterCooldown.isCompleted)
        clock.advance(1L)
        granted(afterCooldown.await()).release()
    }

    @Test fun aShortCooldownNeverShortensTheCompletionGap() = throttleTest {
        val throttle = OnlineProviderThrottle(clock)
        val provider = paced()
        val first = granted(throttle.acquire(provider, authorized))
        clock.advance(1_500L)
        finishConnected(first) // Gap to 2 000.
        throttle.record(provider, httpError(503, retryAfterMillis = 100L)) // Cooldown to 1 600.
        assertEquals(100L, throttle.cooldownRemaining(provider))
        val afterGap = async(Dispatchers.Default) { throttle.acquire(provider, authorized) }
        clock.waiting.first { it == 1 }
        clock.advance(499L)
        yield()
        assertFalse(afterGap.isCompleted)
        clock.advance(1L)
        granted(afterGap.await()).release()
    }

    @Test fun completionGapsAreValidated() {
        try {
            OnlineRatePolicy(minIntervalMillis = 0L, minGapAfterCompletionMillis = -1L)
            fail("A negative gap must be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        assertEquals(0L, OnlineRatePolicy(minIntervalMillis = 0L).minGapAfterCompletionMillis)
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
