package io.github.rsgarrido.sazanami.online

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.roundToLong

/**
 * Shared request pacing. State is per provider id, so every feature using a provider shares its
 * rate limit and cooldowns; a global semaphore bounds concurrent network requests across all
 * providers. Waiting is cancellable, and authorization is revalidated after every wait.
 *
 * Nothing is retried here. A response only updates the provider's cooldown for later requests.
 * Providers with [OnlineRatePolicy.cooldownJitterRatio] get that cooldown lengthened by a value
 * drawn from [jitter]; the jittered end is what later requests, and a reported
 * [Decision.Cooldown], wait for.
 */
class OnlineProviderThrottle internal constructor(
    private val clock: OnlineClock = MonotonicOnlineClock,
    maxConcurrentRequests: Int = DEFAULT_MAX_CONCURRENT_REQUESTS,
    private val jitter: OnlineJitterSource = OnlineJitterSource.Random
) {
    private val global = Semaphore(maxConcurrentRequests)
    private val states = HashMap<String, ProviderState>()

    init {
        require(maxConcurrentRequests in 1..8)
    }

    private class ProviderState(val policy: OnlineRatePolicy) {
        val reservation = Mutex()
        val concurrency = Semaphore(policy.maxConcurrentRequests)
        val completionPacing = policy.minGapAfterCompletionMillis > 0L
        // Guarded by [reservation] for writes from acquire; cooldown also written by record().
        @Volatile var nextStartAt = Long.MIN_VALUE
        @Volatile var cooldownUntil = Long.MIN_VALUE
        // Completion pacing only; written under this object's monitor.
        @Volatile var lastStartAt = Long.MIN_VALUE
        @Volatile var completionGapUntil = Long.MIN_VALUE

        /**
         * With completion pacing: the earliest start allowed by the previous request's actual
         * start and its completion. Without it, no constraint beyond the reserved slots.
         */
        fun pacedUntil(): Long = if (!completionPacing) {
            Long.MIN_VALUE
        } else {
            // lastStartAt starts at Long.MIN_VALUE, so adding the interval cannot overflow.
            maxOf(completionGapUntil, lastStartAt + policy.minIntervalMillis)
        }

        /** A request that opened a connection finished: later ones keep their distance. */
        fun recordCompletion(nowMillis: Long) {
            if (!completionPacing) return
            val until = nowMillis + policy.minGapAfterCompletionMillis
            synchronized(this) {
                if (until > completionGapUntil) completionGapUntil = until
            }
        }
    }

    sealed class Decision {
        /** A request may start now. [OnlinePermit.release] must be called when it finishes. */
        class Granted internal constructor(val permit: OnlinePermit) : Decision()

        /** The provider's cooldown exceeds its maximum wait. Nothing was reserved. */
        class Cooldown internal constructor(val retryAfter: OnlineRetryAfter) : Decision()
    }

    /**
     * Waits for the provider's next slot and for concurrency permits. [revalidate] runs after
     * each wait and should throw (e.g. a CancellationException) if the caller lost authorization.
     *
     * With completion pacing, the wait for the previous request's completion gap happens while
     * holding only this provider's slot, never a global permit, so other providers are not held up.
     */
    suspend fun acquire(provider: OnlineProviderDescriptor, revalidate: () -> Unit): Decision {
        val state = stateFor(provider)
        val policy = state.policy
        while (true) {
            val startAt = state.reservation.withLock {
                synchronized(state) {
                    val now = clock.nowMillis()
                    val earliest = maxOf(now, state.nextStartAt, state.cooldownUntil, state.pacedUntil())
                    if (earliest - now > policy.maxWaitMillis) {
                        return Decision.Cooldown(OnlineRetryAfter(earliest - now))
                    }
                    state.nextStartAt = earliest + policy.minIntervalMillis
                    earliest
                }
            }
            clock.delayUntil(startAt)
            revalidate()

            state.concurrency.acquire()
            try {
                // A request that finished while this one waited for the slot may require a gap.
                while (true) {
                    val ready = state.pacedUntil()
                    if (clock.nowMillis() >= ready) break
                    clock.delayUntil(ready)
                    revalidate()
                }
                global.acquire()
            } catch (failure: Throwable) {
                state.concurrency.release()
                throw failure
            }
            val permit = OnlinePermit { connectionAttempted ->
                // Recorded before the slot is released, so the next request sees it.
                if (connectionAttempted) state.recordCompletion(clock.nowMillis())
                global.release()
                state.concurrency.release()
            }
            try {
                revalidate()
            } catch (failure: Throwable) {
                permit.release()
                throw failure
            }
            // A cooldown, or with completion pacing another request's start or completion, may
            // have happened while this one waited for permits.
            val granted = synchronized(state) {
                val now = clock.nowMillis()
                (now >= state.cooldownUntil && now >= state.pacedUntil()).also { allowed ->
                    if (allowed && state.completionPacing) state.lastStartAt = now
                }
            }
            if (granted) return Decision.Granted(permit)
            permit.release()
        }
    }

    /**
     * Applies a finished request's outcome to later requests: Retry-After, or the provider's
     * default cooldown after a temporary failure without one.
     */
    fun record(provider: OnlineProviderDescriptor, result: OnlineHttpResult<*>) {
        val error = result as? OnlineHttpResult.HttpError ?: return
        val delayMillis = error.retryAfter?.delayMillis
            ?: if (error.isTemporary) stateFor(provider).policy.temporaryFailureCooldownMillis else return
        recordCooldown(provider, delayMillis)
    }

    /**
     * Defers later requests to [provider] by [delayMillis] (bounded like Retry-After) plus the
     * provider's jitter, e.g. for a rate limit a provider reports inside a response body. An
     * existing longer cooldown is kept.
     */
    fun recordCooldown(provider: OnlineProviderDescriptor, delayMillis: Long) {
        val state = stateFor(provider)
        val bounded = delayMillis.coerceIn(0L, OnlineRetryAfter.MAX_DELAY_MILLIS)
        val until = clock.nowMillis() + bounded + jitterMillis(bounded, state.policy.cooldownJitterRatio)
        synchronized(state) {
            if (until > state.cooldownUntil) state.cooldownUntil = until
        }
    }

    /** Remaining cooldown for [provider], or null. For status displays and tests. */
    fun cooldownRemaining(provider: OnlineProviderDescriptor): Long? {
        val until = stateFor(provider).cooldownUntil
        val now = clock.nowMillis()
        // Compare before subtracting: the "no cooldown" sentinel (Long.MIN_VALUE) would overflow.
        return if (until > now) until - now else null
    }

    /** Non-negative and at most [ratio] of [delayMillis]; zero when the provider wants none. */
    private fun jitterMillis(delayMillis: Long, ratio: Double): Long {
        if (ratio <= 0.0 || delayMillis <= 0L) return 0L
        val fraction = jitter.nextFraction().takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0
        // Rounded rather than truncated, so binary fractions such as 0.3 give whole milliseconds.
        val maxJitter = (delayMillis * ratio).roundToLong()
        return (maxJitter * fraction).roundToLong().coerceIn(0L, maxJitter)
    }

    private fun stateFor(provider: OnlineProviderDescriptor): ProviderState = synchronized(states) {
        states.getOrPut(provider.id) { ProviderState(provider.ratePolicy) }
    }

    companion object {
        const val DEFAULT_MAX_CONCURRENT_REQUESTS = 2
    }
}

/** Source of cooldown jitter. Injectable so tests choose the value. */
fun interface OnlineJitterSource {
    /** A value in [0, 1); values outside that range are clamped by the throttle. */
    fun nextFraction(): Double

    companion object {
        val Random = OnlineJitterSource { ThreadLocalRandom.current().nextDouble() }
    }
}

/**
 * Releases throttle permits exactly once. Completion pacing counts only requests that attempted a
 * connection: one refused before connecting (offline, not authorized, cancelled first) adds no gap.
 */
class OnlinePermit internal constructor(private val onRelease: (connectionAttempted: Boolean) -> Unit) {
    private var released = false
    @Volatile private var connectionAttempted = false

    /** Called by the transport just before it connects; the outcome no longer matters after that. */
    internal fun markConnectionAttempted() {
        connectionAttempted = true
    }

    fun release() {
        val first = synchronized(this) { !released.also { released = true } }
        if (first) onRelease(connectionAttempted)
    }
}
