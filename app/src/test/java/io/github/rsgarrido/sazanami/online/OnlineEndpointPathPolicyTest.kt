package io.github.rsgarrido.sazanami.online

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Per-host path allowlists; hosts without rules keep accepting any path. */
class OnlineEndpointPathPolicyTest {
    private val policy = OnlineEndpointPolicy(
        allowedHosts = setOf("api.example.org", "media.example.org", "open.example.org"),
        allowedPaths = mapOf(
            "api.example.org" to setOf("/w/api.php", "/ws/2/artist", "/ws/2/artist/"),
            "media.example.org" to setOf("/files/")
        )
    )

    private fun assertRejected(url: String) {
        try {
            policy.validate(url)
            fail("Expected rejection: $url")
        } catch (expected: OnlineEndpointRejectedException) {
            assertFalse("The message must not echo the URL", expected.message.orEmpty().contains("example"))
        }
    }

    @Test fun exactAndPrefixRulesAccept() {
        assertEquals("api.example.org", policy.validate("https://api.example.org/w/api.php?action=query").host)
        policy.validate("https://api.example.org/ws/2/artist?query=a")
        policy.validate("https://api.example.org/ws/2/artist/0b30a7c9-3d47-4f5a-a6c6-5b5c0c0e7b88?inc=url-rels")
        policy.validate("https://media.example.org/files/thumb/a/ab/Name%20(1).jpg/1280px-Name%20(1).jpg")
    }

    @Test fun pathsOutsideTheRulesAreRejected() {
        listOf(
            "https://api.example.org/",
            "https://api.example.org/w/index.php",
            "https://api.example.org/w/api.php/extra",
            "https://api.example.org/W/API.PHP",
            "https://api.example.org/ws/2/artistx",
            "https://api.example.org/ws/2/release/abc",
            // A prefix rule needs something below it.
            "https://media.example.org/files/",
            "https://media.example.org/other/file.jpg"
        ).forEach(::assertRejected)
    }

    @Test fun pathTricksCannotEscapeARule() {
        listOf(
            "https://api.example.org/ws/2/artist/../../../w/index.php",
            "https://api.example.org/ws/2/artist/./x",
            "https://api.example.org/ws/2/artist/%2e%2e/x",
            "https://api.example.org/ws/2/artist/%2E%2e",
            "https://api.example.org/ws/2/artist/.%2e/x",
            "https://api.example.org/ws/2/artist/a%2fb",
            "https://api.example.org/ws/2/artist/a%5Cb",
            "https://api.example.org/ws/2/artist//x",
            "https://media.example.org/files//etc"
        ).forEach(::assertRejected)
    }

    @Test fun hostsWithoutRulesAcceptAnyPath() {
        policy.validate("https://open.example.org/")
        policy.validate("https://open.example.org/anything/at/all?x=1")
    }

    @Test fun redirectsAreHeldToTheSameRules() {
        val from = policy.validate("https://api.example.org/w/api.php?action=query")
        assertEquals("media.example.org", policy.resolveRedirect(from, "https://media.example.org/files/a.jpg").host)
        listOf("/w/index.php?title=x", "https://media.example.org/other/a.jpg", "/ws/2/artist/../../w/index.php").forEach { location ->
            try {
                policy.resolveRedirect(from, location)
                fail("Expected rejection: $location")
            } catch (_: OnlineEndpointRejectedException) {
            }
        }
    }

    @Test fun narrowingKeepsRequestsAndRedirectsToTheChosenPaths() {
        val narrowed = policy.narrowedTo(mapOf("api.example.org" to setOf("/ws/2/artist/")))
        assertTrue(narrowed.isWithin(policy))
        assertTrue(policy.isWithin(policy))
        assertFalse("The wider policy is not within the narrower one", policy.isWithin(narrowed))
        assertFalse("Equal rules are not enough", OnlineEndpointPolicy(policy.allowedHosts, policy.allowedPaths).isWithin(policy))

        val from = narrowed.validate("https://api.example.org/ws/2/artist/a")
        assertEquals("api.example.org", narrowed.resolveRedirect(from, "/ws/2/artist/b").host)
        listOf("/w/api.php", "/ws/2/artist", "https://media.example.org/files/a.jpg", "https://open.example.org/").forEach { location ->
            try {
                narrowed.resolveRedirect(from, location)
                fail("Expected rejection: $location")
            } catch (_: OnlineEndpointRejectedException) {
            }
        }
    }

    @Test fun narrowingNeverAddsAccess() {
        listOf(
            mapOf("other.example.org" to setOf("/a")),
            mapOf("api.example.org" to setOf("/w/")),
            mapOf("api.example.org" to setOf("/w/api.php/")),
            mapOf("api.example.org" to setOf("/ws/2/")),
            mapOf("media.example.org" to emptySet())
        ).forEach { rules ->
            try {
                policy.narrowedTo(rules)
                fail("Expected a refusal: $rules")
            } catch (_: IllegalArgumentException) {
            }
        }
        // Below a prefix rule, or on a host that accepts any path.
        policy.narrowedTo(mapOf("media.example.org" to setOf("/files/thumb/"), "open.example.org" to setOf("/a")))
    }

    @Test fun redirectOnlyHostsAreReachedOnlyByRedirectAtAnExactPath() {
        val provider = OnlineEndpointPolicy(
            allowedHosts = setOf("api.example.org"),
            redirectOnlyPaths = mapOf("store.example.org" to setOf("/files/"))
        )
        val narrowed = provider.narrowedTo(
            paths = mapOf("api.example.org" to setOf("/a")),
            redirectOnly = mapOf("store.example.org" to setOf("/files/a.jpg"))
        )
        val from = narrowed.validate("https://api.example.org/a")
        assertFalse(from.isRedirectOnly)
        val stored = narrowed.resolveRedirect(from, "https://store.example.org/files/a.jpg")
        assertTrue(stored.isRedirectOnly)
        assertFalse(narrowed.resolveRedirect(stored, "https://api.example.org/a").isRedirectOnly)

        fun assertRefused(block: () -> Unit) = try {
            block()
            fail("Expected rejection")
        } catch (_: OnlineEndpointRejectedException) {
        }
        assertRefused { narrowed.validate("https://store.example.org/files/a.jpg") }
        listOf("/files/b.jpg", "/files/", "/files/a.jpg/", "/files/a.jpg?x", "/files/x/../a.jpg", "/files/%61.jpg").forEach { path ->
            assertRefused { narrowed.resolveRedirect(from, "https://store.example.org$path") }
        }
        // The provider's outer limit grants nothing, nor does narrowing that names no destination.
        listOf(provider, provider.narrowedTo(mapOf("api.example.org" to setOf("/a")))).forEach { policy ->
            listOf("/files/a.jpg", "/files/").forEach { path ->
                assertRefused { policy.resolveRedirect(from, "https://store.example.org$path") }
            }
        }
    }

    @Test fun redirectOnlyConfigurationIsValidated() {
        val provider = OnlineEndpointPolicy(
            allowedHosts = setOf("api.example.org"),
            redirectOnlyPaths = mapOf("store.example.org" to setOf("/files/"))
        )
        val api = mapOf("api.example.org" to setOf("/a"))
        listOf<() -> Unit>(
            { OnlineEndpointPolicy(setOf("api.example.org"), redirectOnlyPaths = mapOf("api.example.org" to setOf("/a"))) },
            { OnlineEndpointPolicy(setOf("api.example.org"), redirectOnlyPaths = mapOf("*.example.org" to setOf("/a"))) },
            { OnlineEndpointPolicy(setOf("api.example.org"), redirectOnlyPaths = mapOf("store.example.org" to emptySet())) },
            { OnlineEndpointPolicy(setOf("api.example.org"), redirectOnlyPaths = mapOf("store.example.org" to setOf("/a/../b"))) },
            { provider.narrowedTo(api, mapOf("other.example.org" to setOf("/files/a"))) },
            { provider.narrowedTo(api, mapOf("store.example.org" to setOf("/other/a"))) },
            { provider.narrowedTo(mapOf("store.example.org" to setOf("/files/a"))) },
            { policy.narrowedTo(mapOf("api.example.org" to setOf("/w/api.php")), mapOf("store.example.org" to setOf("/files/a"))) }
        ).forEachIndexed { index, configure ->
            try {
                configure()
                fail("Expected a refusal of case $index")
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    @Test fun ruleConfigurationIsValidated() {
        listOf(
            mapOf("other.example.org" to setOf("/a")),
            mapOf("api.example.org" to emptySet()),
            mapOf("api.example.org" to setOf("relative")),
            mapOf("api.example.org" to setOf("/a/../b")),
            mapOf("api.example.org" to setOf("/a//b")),
            mapOf("api.example.org" to setOf("/a?b"))
        ).forEach { rules ->
            try {
                OnlineEndpointPolicy(setOf("api.example.org"), rules)
                fail("Expected an invalid rule set: $rules")
            } catch (_: IllegalArgumentException) {
            }
        }
    }
}
