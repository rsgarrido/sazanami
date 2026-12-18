package io.github.rsgarrido.sazanami.online

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/** Manual time: waits end only when a test advances the clock. [waiting] counts suspended waiters. */
internal class FakeOnlineClock(start: Long = 1_000_000L) : OnlineClock {
    private val time = MutableStateFlow(start)
    val waiting = MutableStateFlow(0)

    override fun nowMillis(): Long = time.value

    override suspend fun delayUntil(targetMillis: Long) {
        if (time.value >= targetMillis) return
        waiting.update { it + 1 }
        try {
            time.first { it >= targetMillis }
        } finally {
            waiting.update { it - 1 }
        }
    }

    fun advance(millis: Long) = time.update { it + millis }
}

internal fun testProvider(
    id: String = "provider_a",
    features: Set<OnlineFeature> = setOf(OnlineFeature.LYRICS),
    rate: OnlineRatePolicy = OnlineRatePolicy(minIntervalMillis = 0L),
    cachePolicy: OnlineSearchCachePolicy = OnlineSearchCachePolicy.Allowed,
    hosts: Set<String> = setOf("api.example.org")
) = OnlineProviderDescriptor(
    id = id,
    displayName = "Example",
    features = features,
    endpointPolicy = OnlineEndpointPolicy(hosts),
    ratePolicy = rate,
    transmittedData = setOf(OnlineTransmittedData.TRACK_TITLE, OnlineTransmittedData.APP_IDENTITY_AND_IP_ADDRESS),
    attribution = OnlineAttribution(sourceName = "Example", sourceUrl = null),
    cachePolicy = cachePolicy
)
