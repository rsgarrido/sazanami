package io.github.rsgarrido.sazanami.online

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** User-Agent identification and cooldowns reported from response bodies. */
class OnlineProviderRequirementsTest {
    @Test fun theActualSazanamiUserAgentMeetsTheProviderRequirements() {
        // Exactly what every request sends: app name, this build's version and the project page.
        assertEquals(
            "Sazanami/${io.github.rsgarrido.sazanami.BuildConfig.VERSION_NAME} (+https://github.com/rsgarrido/sazanami)",
            OnlineUserAgent.DEFAULT
        )
        assertTrue(OnlineTransportConfig().userAgent == OnlineUserAgent.DEFAULT)
        assertTrue(OnlineUserAgent.isIdentifying(OnlineTransportConfig().userAgent))
        // A version suffix added to a build type later must keep the User-Agent identifying.
        assertTrue(
            "VERSION_NAME must be a single token of letters, digits and . _ + -",
            Regex("^[A-Za-z0-9][A-Za-z0-9._+-]{0,63}$").matches(io.github.rsgarrido.sazanami.BuildConfig.VERSION_NAME)
        )
    }

    @Test fun theAppUserAgentIdentifiesTheAppAndAContact() {
        assertTrue(OnlineUserAgent.isIdentifying(OnlineUserAgent.DEFAULT))
        assertTrue(OnlineUserAgent.isIdentifying(OnlineUserAgent.build("Sazanami", "1.6.0-debug", "https://example.org/sazanami")))
        // The forms the MusicBrainz and Wikimedia policies give as examples.
        assertTrue(OnlineUserAgent.isIdentifying("MyAwesomeTagger/1.2.0 ( me@example.com )"))
        assertTrue(OnlineUserAgent.isIdentifying("MyAwesomeTagger/1.2.0 ( https://tagger.example.com )"))
        assertTrue(OnlineUserAgent.isIdentifying("CoolBot/0.0 (https://example.org/coolbot/) generic-library/0.0"))
    }

    @Test fun anonymousOrGenericUserAgentsDoNotQualify() {
        listOf(
            "",
            "Sazanami/test",
            "Java/17",
            "Python-urllib/3.12",
            "Apache-HttpClient/4.5",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64)",
            "App/1.0 (contact)",
            "App/1.0 (+http://example.org)",
            "App/1.0 (ftp://example.org)",
            "App/1.0 (https://)",
            "App/1.0 (https://user@example.org)",
            "App/1.0 (me@localhost)",
            "App (https://example.org)",
            "/1.0 (https://example.org)",
            "App/1.0 (https://example.org)\r\nX-Injected: 1"
        ).forEach { userAgent ->
            assertFalse("Should not qualify: $userAgent", OnlineUserAgent.isIdentifying(userAgent))
        }
    }

    @Test fun aReportedCooldownDefersRequestsAndKeepsALongerOne() {
        val clock = FakeOnlineClock()
        val throttle = OnlineProviderThrottle(clock)
        val provider = testProvider()

        throttle.recordCooldown(provider, 5_000L)
        assertEquals(5_000L, throttle.cooldownRemaining(provider))
        throttle.recordCooldown(provider, 2_000L)
        assertEquals("A shorter report never shortens a cooldown", 5_000L, throttle.cooldownRemaining(provider))
        clock.advance(5_000L)
        assertNull(throttle.cooldownRemaining(provider))
    }

    @Test fun reportedCooldownsAreBoundedAndJittered() {
        val clock = FakeOnlineClock()
        val provider = testProvider(rate = OnlineRatePolicy(minIntervalMillis = 0L, cooldownJitterRatio = 0.3))
        val throttle = OnlineProviderThrottle(clock, jitter = { 0.5 })
        throttle.recordCooldown(provider, 10_000L)
        assertEquals(11_500L, throttle.cooldownRemaining(provider))

        val bounded = OnlineProviderThrottle(clock, jitter = { 0.0 })
        bounded.recordCooldown(provider, Long.MAX_VALUE)
        assertEquals(OnlineRetryAfter.MAX_DELAY_MILLIS, bounded.cooldownRemaining(provider))
        val negative = OnlineProviderThrottle(clock)
        negative.recordCooldown(provider, -1L)
        assertNull(negative.cooldownRemaining(provider))
    }
}
