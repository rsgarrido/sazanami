package io.github.rsgarrido.sazanami.online

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock

/**
 * Shared request pacing. State is per provider id, so every feature using a provider shares its
 * rate limit and cooldowns; a global semaphore bounds concurrent network requests across all
 * providers. Waiting is cancellable, and authorization is revalidated after every wait.
 *
 * Nothing is retried here. A response only updates the provider's cooldown for later requests.
 */
class OnlineProviderThrottle internal constructor(
    private val clock: OnlineClock = MonotonicOnlineClock,
    maxConcurrentRequests: Int = DEFAULT_MAX_CONCURRENT_REQUESTS
) {
    private val global = Semaphore(maxConcurrentRequests)
    private val states = HashMap<String, ProviderState>()

    init {
        require(maxConcurrentRequests in 1..8)
    }

    private class ProviderState(val policy: OnlineRatePolicy) {
        val reservation = Mutex()
        val concurrency = Semaphore(policy.maxConcurrentRequests)
        // Guarded by [reservation] for writes from acquire; cooldown also written by record().
        @Volatile var nextStartAt = Long.MIN_VALUE
        @Volatile var cooldownUntil = Long.MIN_VALUE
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
     */
    suspend fun acquire(provider: OnlineProviderDescriptor, revalidate: () -> Unit): Decision {
        val state = stateFor(provider)
        val policy = state.policy
        while (true) {
            val startAt = state.reservation.withLock {
                val now = clock.nowMillis()
                val earliest = maxOf(now, state.nextStartAt, state.cooldownUntil)
                if (earliest - now > policy.maxWaitMillis) {
                    return Decision.Cooldown(OnlineRetryAfter(earliest - now))
                }
                state.nextStartAt = earliest + policy.minIntervalMillis
                earliest
            }
            clock.delayUntil(startAt)
            revalidate()

            state.concurrency.acquire()
            try {
                global.acquire()
            } catch (cancelled: Throwable) {
                state.concurrency.release()
                throw cancelled
            }
            val permit = OnlinePermit {
                global.release()
                state.concurrency.release()
            }
            try {
                revalidate()
            } catch (failure: Throwable) {
                permit.release()
                throw failure
            }
            // A cooldown may have been set by another request while this one waited for permits.
            if (clock.nowMillis() >= state.cooldownUntil) return Decision.Granted(permit)
            permit.release()
        }
    }

    /**
     * Applies a finished request's outcome to later requests: Retry-After, or the provider's
     * default cooldown after a temporary failure without one.
     */
    fun record(provider: OnlineProviderDescriptor, result: OnlineHttpResult<*>) {
        val error = result as? OnlineHttpResult.HttpError ?: return
        val state = stateFor(provider)
        val delayMillis = error.retryAfter?.delayMillis
            ?: if (error.isTemporary) state.policy.temporaryFailureCooldownMillis else return
        val until = clock.nowMillis() + delayMillis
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

    private fun stateFor(provider: OnlineProviderDescriptor): ProviderState = synchronized(states) {
        states.getOrPut(provider.id) { ProviderState(provider.ratePolicy) }
    }

    companion object {
        const val DEFAULT_MAX_CONCURRENT_REQUESTS = 2
    }
}

/** Releases throttle permits exactly once. */
class OnlinePermit internal constructor(private val onRelease: () -> Unit) {
    private var released = false

    fun release() {
        val first = synchronized(this) { !released.also { released = true } }
        if (first) onRelease()
    }
}
