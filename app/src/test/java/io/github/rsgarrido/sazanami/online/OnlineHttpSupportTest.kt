package io.github.rsgarrido.sazanami.online

import io.github.rsgarrido.sazanami.BuildConfig
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class OnlineHttpSupportTest {
    private val endpoints = OnlineEndpointPolicy(setOf("api.example.org"))

    @Test fun userAgentIdentifiesTheAppVersionAndRepositoryOnly() {
        assertEquals(
            "Sazanami/${BuildConfig.VERSION_NAME} (+https://github.com/rsgarrido/sazanami)",
            OnlineUserAgent.DEFAULT
        )
        assertEquals("Sazanami/1.6.0 (+https://example.invalid)", OnlineUserAgent.build("Sazanami", "1.6.0", "https://example.invalid"))
        assertEquals(OnlineUserAgent.DEFAULT, OnlineTransportConfig().userAgent)
    }

    @Test fun requestsRejectReservedOrUnsafeHeaders() {
        listOf(
            mapOf("User-Agent" to "x"),
            mapOf("host" to "evil.invalid"),
            mapOf("Cookie" to "a=b"),
            mapOf("Authorization" to "x"),
            mapOf("Accept-Encoding" to "br"),
            mapOf("X-Test" to "a\r\nInjected: 1"),
            mapOf("Bad Header" to "x")
        ).forEach { headers ->
            try {
                OnlineHttpRequest(OnlineFeature.LYRICS, "https://api.example.org/", endpoints, setOf("application/json"), 1024, headers)
                fail("Expected rejection: ${headers.keys}")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
        OnlineHttpRequest(OnlineFeature.LYRICS, "https://api.example.org/", endpoints, setOf("application/json"), 1024, mapOf("Accept-Language" to "en"))
    }

    @Test fun requestsRequireBoundedLimitsAndContentTypes() {
        listOf(0L, -1L, OnlineHttpRequest.MAX_RESPONSE_BYTES_LIMIT + 1).forEach { limit ->
            try {
                OnlineHttpRequest(OnlineFeature.LYRICS, "https://api.example.org/", endpoints, setOf("application/json"), limit)
                fail("Expected rejection: $limit")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
        try {
            OnlineHttpRequest(OnlineFeature.LYRICS, "https://api.example.org/", endpoints, emptySet(), 1024)
            fail("Expected rejection without content types")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test fun requestStringsNeverContainTheUrl() {
        val request = OnlineHttpRequest(
            OnlineFeature.LYRICS, "https://api.example.org/search?track=Private+Song", endpoints, setOf("application/json"), 1024
        )
        assertFalse(request.toString().contains("Private"))
        assertFalse(request.toString().contains("example"))
    }

    @Test fun contentTypesAreParsedStrictly() {
        val parsed = OnlineContentType.parse("Application/JSON; Charset=\"UTF-8\"")!!
        assertEquals("application/json", parsed.mediaType)
        assertEquals("UTF-8", parsed.charset)
        assertNull(OnlineContentType.parse("image/jpeg")!!.charset)
        listOf(null, "", "json", "application/", "/json", "text/html, application/json").forEach {
            assertNull("$it", OnlineContentType.parse(it))
        }
    }

    @Test fun retryAfterAcceptsSecondsAndHttpDates() {
        val now = 1_767_225_600_000L // 2026-01-01T00:00:00Z
        assertEquals(30_000L, OnlineRetryAfter.parse("30", now)?.delayMillis)
        assertEquals(0L, OnlineRetryAfter.parse("0", now)?.delayMillis)
        assertEquals(90_000L, OnlineRetryAfter.parse("Thu, 01 Jan 2026 00:01:30 GMT", now)?.delayMillis)
        assertEquals(0L, OnlineRetryAfter.parse("Wed, 31 Dec 2025 23:00:00 GMT", now)?.delayMillis)
        assertEquals(OnlineRetryAfter.MAX_DELAY_MILLIS, OnlineRetryAfter.parse("999999999999999999999", now)?.delayMillis)
        assertEquals(OnlineRetryAfter.MAX_DELAY_MILLIS, OnlineRetryAfter.parse("604800", now)?.delayMillis)
        listOf(null, "", "-5", "soon", "1.5").forEach { assertNull("$it", OnlineRetryAfter.parse(it, now)) }
    }

    @Test fun responseHeadersAreCaseInsensitive() {
        val headers = OnlineResponseHeaders(mapOf(null to listOf("HTTP/1.1 200 OK"), "Retry-After" to listOf("5"), "x-a" to listOf("1", "2")))
        assertEquals("5", headers["retry-after"])
        assertEquals(listOf("1", "2"), headers.values("X-A"))
        assertFalse(headers.names.contains(""))
    }

    @Test fun boundedStreamAllowsExactlyTheLimit() {
        val stream = BoundedInputStream(ByteArrayInputStream(ByteArray(10) { it.toByte() }), 10)
        assertArrayEquals(ByteArray(10) { it.toByte() }, stream.readBytes())
        assertFalse(stream.exceeded)
    }

    @Test fun boundedStreamFailsOneBytePastTheLimit() {
        listOf<(BoundedInputStream) -> Unit>(
            { it.readBytes() },
            { stream -> while (stream.read() != -1) Unit },
            { stream -> stream.skip(10); stream.skip(1); stream.read() }
        ).forEach { consume ->
            val stream = BoundedInputStream(ByteArrayInputStream(ByteArray(11)), 10)
            try {
                consume(stream)
                fail("Expected the limit to be enforced")
            } catch (_: IOException) {
                assertTrue(stream.exceeded)
            }
        }
    }

    @Test fun networkGateFailsClosedOnlyWhenRestricted() {
        val unknown = OnlineNetworkState.UNKNOWN
        val metered = OnlineNetworkState(connected = true, unmetered = false)
        val unmetered = OnlineNetworkState(connected = true, unmetered = true)
        val offline = OnlineNetworkState(connected = false, unmetered = false)
        assertNull(OnlineNetworkGate.refusal(unmetered, unmeteredOnly = true))
        assertEquals(OnlineFailureReason.NETWORK_RESTRICTED, OnlineNetworkGate.refusal(metered, unmeteredOnly = true))
        assertEquals(OnlineFailureReason.NETWORK_RESTRICTED, OnlineNetworkGate.refusal(unknown, unmeteredOnly = true))
        assertNull(OnlineNetworkGate.refusal(metered, unmeteredOnly = false))
        assertNull(OnlineNetworkGate.refusal(unknown, unmeteredOnly = false))
        assertEquals(OnlineFailureReason.OFFLINE, OnlineNetworkGate.refusal(offline, unmeteredOnly = false))
        assertEquals(OnlineFailureReason.OFFLINE, OnlineNetworkGate.refusal(offline, unmeteredOnly = true))
    }
}
