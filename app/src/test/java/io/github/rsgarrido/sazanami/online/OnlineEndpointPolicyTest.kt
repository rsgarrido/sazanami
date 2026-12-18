package io.github.rsgarrido.sazanami.online

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test

class OnlineEndpointPolicyTest {
    private val policy = OnlineEndpointPolicy(setOf("api.example.org", "cdn.example.org"))

    private fun assertRejected(url: String) {
        try {
            policy.validate(url)
            fail("Expected rejection: $url")
        } catch (expected: OnlineEndpointRejectedException) {
            assertFalse("The message must not echo the URL", expected.message.orEmpty().contains("example"))
        }
    }

    @Test fun acceptsHttpsOnAllowlistedHostsAndNormalizes() {
        val endpoint = policy.validate("https://API.Example.org:443/search?q=a%20b&x=1")
        assertEquals("api.example.org", endpoint.host)
        assertEquals("https://api.example.org/search?q=a%20b&x=1", endpoint.url.toString())
        assertEquals("https://api.example.org/", policy.validate("https://api.example.org").url.toString())
        assertEquals("OnlineEndpoint(host=api.example.org)", endpoint.toString())
    }

    @Test fun rejectsNonHttpsSchemes() {
        listOf(
            "http://api.example.org/",
            "ftp://api.example.org/",
            "ws://api.example.org/",
            "file:///etc/hosts",
            "content://api.example.org/",
            "//api.example.org/",
            "/relative/path"
        ).forEach(::assertRejected)
    }

    @Test fun hostMatchingIsExact() {
        listOf(
            "https://example.org/",
            "https://evil.api.example.org/",
            "https://api.example.org.evil.invalid/",
            "https://apiexample.org/",
            "https://api.example.org./",
            "https://api-example.org/",
            "https://xn--api-example.org/",
            "https://127.0.0.1/",
            "https://[::1]/"
        ).forEach(::assertRejected)
    }

    @Test fun rejectsCredentialsPortsAndAuthorityTricks() {
        listOf(
            "https://user@api.example.org/",
            "https://user:pass@api.example.org/",
            "https://api.example.org@evil.invalid/",
            "https://evil.invalid#@api.example.org/",
            "https://api.example.org:8443/",
            "https://api.example.org:80/",
            "https://api.example.org:/",
            "https://api.example.org%2eevil.invalid/",
            "https://api.example.org\\@evil.invalid/",
            "https://api.example.org/a#fragment"
        ).forEach(::assertRejected)
    }

    @Test fun rejectsLoopbackOverHttpAndHttps() {
        // The platform may exempt loopback from cleartext restrictions; this policy never does.
        listOf(
            "http://localhost/",
            "http://ip6-localhost/",
            "http://127.0.0.1:8080/",
            "http://[::1]/",
            "https://localhost/",
            "https://ip6-localhost/",
            "https://127.0.0.1/",
            "https://[::1]/"
        ).forEach(::assertRejected)
    }

    @Test fun rejectsMalformedUrls() {
        listOf("", " ", "not a url", "https://", "https:///path", "https://api.example.org/a b", "https://api.example.org/%zz")
            .forEach(::assertRejected)
    }

    @Test fun redirectsResolveRelativeLocationsAndAreValidatedLikeRequests() {
        val from = policy.validate("https://api.example.org/v1/search?q=x")
        assertEquals("https://api.example.org/v1/next", policy.resolveRedirect(from, "next").url.toString())
        assertEquals("https://api.example.org/root", policy.resolveRedirect(from, "/root").url.toString())
        assertEquals("https://cdn.example.org/img.jpg", policy.resolveRedirect(from, "https://cdn.example.org/img.jpg").url.toString())
        listOf("http://cdn.example.org/", "//evil.invalid/", "https://evil.invalid/", "", "https://cdn.example.org:444/")
            .forEach { location ->
                try {
                    policy.resolveRedirect(from, location)
                    fail("Expected redirect rejection: $location")
                } catch (_: OnlineEndpointRejectedException) {
                    // Expected.
                }
            }
    }

    @Test fun allowlistEntriesMustBeExactLowercaseHostnames() {
        listOf(setOf<String>(), setOf("*.example.org"), setOf("Example.org"), setOf("example.org."), setOf("https://example.org"), setOf("localhost"))
            .forEach { hosts ->
                try {
                    OnlineEndpointPolicy(hosts)
                    fail("Expected invalid allowlist: $hosts")
                } catch (_: IllegalArgumentException) {
                    // Expected.
                }
            }
    }
}
