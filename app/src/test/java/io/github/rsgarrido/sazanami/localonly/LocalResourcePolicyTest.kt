package io.github.rsgarrido.sazanami.localonly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LocalResourcePolicyTest {

    @Test
    fun schemesSazanamiProducesAreLocal() {
        listOf("content", "file", "android.resource").forEach { scheme ->
            assertTrue(scheme, LocalResourcePolicy.isLocalScheme(scheme))
        }
    }

    @Test
    fun bareLocalPathsAreLocal() {
        assertTrue(LocalResourcePolicy.isLocalScheme(null))
        assertTrue(LocalResourcePolicy.isLocalScheme(""))
    }

    @Test
    fun networkSchemesAreRejected() {
        listOf("http", "https", "rtmp", "rtsp", "udp", "ftp", "ws", "wss", "data", "asset", "rawresource")
            .forEach { scheme -> assertFalse(scheme, LocalResourcePolicy.isLocalScheme(scheme)) }
    }

    @Test
    fun schemeVariationsCannotBypassTheAllowlist() {
        listOf(
            "HTTP", "Https", "hTtPs",
            // Media3 and Coil route these exactly-cased schemes; variants are not treated as local.
            "CONTENT", "File", "Android.Resource",
            " content", "content ", "file\n", "\u0000file", "content+https", "https+content"
        ).forEach { scheme -> assertFalse("'$scheme'", LocalResourcePolicy.isLocalScheme(scheme)) }
    }

    @Test
    fun requireLocalSchemeThrowsTheGuardException() {
        LocalResourcePolicy.requireLocalScheme("content")
        LocalResourcePolicy.requireLocalScheme(null)
        try {
            LocalResourcePolicy.requireLocalScheme("https")
            fail("https must be rejected")
        } catch (expected: RemoteResourceRejectedException) {
            assertEquals("https", expected.scheme)
        }
    }

    @Test
    fun rejectionMessageCarriesOnlyABoundedScheme() {
        val longScheme = "x".repeat(200)
        val message = RemoteResourceRejectedException(longScheme).message.orEmpty()
        assertTrue(message, message.length < 120)
        assertEquals(
            "Non-local resource rejected (scheme=none)",
            RemoteResourceRejectedException(null).message
        )
    }
}
