package io.github.rsgarrido.sazanami.online

import android.content.Context
import android.security.NetworkSecurityPolicy
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** Device-side checks that need no network: nothing here connects. */
@RunWith(AndroidJUnit4::class)
class OnlineNetworkSecurityTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    /**
     * Off-device cleartext is forbidden by the app's config on every platform version.
     *
     * Loopback is deliberately not asserted here: on newer platforms (Conscrypt flag
     * network_security_config_localhost, e.g. Android 16) the platform adds an implicit
     * cleartext-permitted config for "localhost", "ip6-localhost" and loopback literals unless the
     * app's config declares a localhost domain itself. That on-device-only exemption is outside the
     * app's control by default; the app's own HTTPS-only layers are asserted for loopback below.
     */
    @Test fun cleartextTrafficIsForbiddenForExternalHosts() {
        val policy = NetworkSecurityPolicy.getInstance()
        assertFalse(policy.isCleartextTrafficPermitted)
        listOf("example.invalid", "musicbrainz.org", "lrclib.net", "192.168.1.10", "10.0.2.2", "[2001:db8::1]")
            .forEach { host -> assertFalse(host, policy.isCleartextTrafficPermitted(host)) }
    }

    @Test fun productionConnectorRefusesNonHttpsWithoutConnecting() {
        listOf(
            "http://example.invalid/",
            "http://localhost/",
            "http://ip6-localhost/",
            "http://127.0.0.1:8080/",
            "http://[::1]/"
        ).forEach { url ->
            val request = OnlineConnectionRequest(URL(url), emptyMap(), 1_000, 1_000)
            try {
                HttpsUrlConnectionConnector().prepare(request)
                fail("Plain HTTP must be refused: $url")
            } catch (_: IOException) {
                // Expected: refused before any I/O, regardless of the platform's localhost exemption.
            }
        }
    }

    @Test fun productionConnectorKeepsPlatformTlsAndDisablesAutomaticRedirects() {
        val request = OnlineConnectionRequest(
            URL("https://example.invalid/"),
            mapOf("User-Agent" to OnlineUserAgent.DEFAULT, "Accept" to "application/json"),
            1_234,
            5_678
        )
        // prepare() performs no I/O, so the configured connection can be inspected offline.
        val exchange = HttpsUrlConnectionConnector().prepare(request) as HttpsUrlConnectionExchange
        try {
            val connection = exchange.connection
            assertSame(HttpsURLConnection.getDefaultHostnameVerifier(), connection.hostnameVerifier)
            assertSame(HttpsURLConnection.getDefaultSSLSocketFactory(), connection.sslSocketFactory)
            assertFalse(connection.instanceFollowRedirects)
            assertFalse(connection.useCaches)
            assertEquals("GET", connection.requestMethod)
            assertEquals(1_234, connection.connectTimeout)
            assertEquals(5_678, connection.readTimeout)
            assertEquals(OnlineUserAgent.DEFAULT, connection.getRequestProperty("User-Agent"))
        } finally {
            exchange.close()
        }
    }

    @Test fun networkConditionsNeverThrow() {
        // Values depend on the device; the contract is that querying is safe and side-effect free.
        AndroidOnlineNetworkConditions(context).current()
    }
}
