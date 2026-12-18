package io.github.rsgarrido.sazanami.online

import kotlinx.coroutines.delay

/**
 * Monotonic time for throttling, cache expiry and staging expiry. Injectable so tests control
 * time; wall-clock changes never shorten a cooldown or extend a cache entry.
 */
interface OnlineClock {
    fun nowMillis(): Long

    /** Suspends until [nowMillis] reaches [targetMillis]. Cancellable. */
    suspend fun delayUntil(targetMillis: Long)
}

object MonotonicOnlineClock : OnlineClock {
    override fun nowMillis(): Long = System.nanoTime() / 1_000_000L

    override suspend fun delayUntil(targetMillis: Long) {
        while (true) {
            val remaining = targetMillis - nowMillis()
            if (remaining <= 0L) return
            delay(remaining)
        }
    }
}
