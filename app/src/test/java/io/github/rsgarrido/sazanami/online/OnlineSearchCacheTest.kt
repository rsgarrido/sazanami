package io.github.rsgarrido.sazanami.online

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineSearchCacheTest {
    private val clock = FakeOnlineClock()
    private val valid = mutableSetOf<OnlineAuthorizationTicket>()
    private val issuer = Any()

    private fun ticket(feature: OnlineFeature = OnlineFeature.LYRICS) =
        OnlineAuthorizationTicket(feature, issuer, 0L, 0L).also { valid += it }

    private fun cache(maxEntries: Int = 8, maxAgeMillis: Long = 60_000L) =
        OnlineSearchCache({ it in valid }, clock, maxEntries, maxAgeMillis)

    private fun key(query: String, provider: String = "provider_a", feature: OnlineFeature = OnlineFeature.LYRICS) =
        OnlineSearchKey(provider, feature, mapOf("q" to query))

    @Test fun storesAndReturnsResultsForAnAuthorizedCaller() {
        val cache = cache()
        val ticket = ticket()
        assertTrue(cache.put(key("tide"), ticket, listOf("a", "b")))
        assertEquals(listOf("a", "b"), cache.get(key("tide"), ticket(), List::class.java))
        assertNull(cache.get(key("other"), ticket, List::class.java))
        assertNull("Wrong type is a miss", cache.get(key("tide"), ticket, String::class.java))
    }

    @Test fun identityIncludesProviderFeatureAndNormalizedParameters() {
        val cache = cache()
        val lyrics = ticket()
        val metadata = ticket(OnlineFeature.METADATA)
        cache.put(key("tide"), lyrics, "lyrics-result")
        cache.put(key("tide", feature = OnlineFeature.METADATA), metadata, "metadata-result")

        assertEquals("lyrics-result", cache.get(OnlineSearchKey("provider_a", OnlineFeature.LYRICS, mapOf("Q" to " tide ")), lyrics, String::class.java))
        assertEquals("metadata-result", cache.get(key("tide", feature = OnlineFeature.METADATA), metadata, String::class.java))
        assertNull(cache.get(key("tide", provider = "provider_b"), lyrics, String::class.java))
        // A ticket for another feature can neither read nor write this feature's entries.
        assertNull(cache.get(key("tide"), metadata, String::class.java))
        assertFalse(cache.put(key("new"), metadata, "x"))
    }

    @Test fun entriesExpire() {
        val cache = cache(maxAgeMillis = 60_000L)
        val ticket = ticket()
        cache.put(key("tide"), ticket, "result")
        clock.advance(59_999L)
        assertEquals("result", cache.get(key("tide"), ticket, String::class.java))
        clock.advance(1L)
        assertNull(cache.get(key("tide"), ticket, String::class.java))
        assertEquals(0, cache.size)
    }

    @Test fun leastRecentlyUsedEntryIsEvictedAtCapacity() {
        val cache = cache(maxEntries = 2)
        val ticket = ticket()
        cache.put(key("a"), ticket, "a")
        cache.put(key("b"), ticket, "b")
        cache.get(key("a"), ticket, String::class.java)
        cache.put(key("c"), ticket, "c")
        assertEquals(2, cache.size)
        assertEquals("a", cache.get(key("a"), ticket, String::class.java))
        assertNull(cache.get(key("b"), ticket, String::class.java))
        assertEquals("c", cache.get(key("c"), ticket, String::class.java))
    }

    @Test fun unauthorizedCallersGetNothingAndCannotStore() {
        val cache = cache()
        val ticket = ticket()
        cache.put(key("tide"), ticket, "result")
        val revoked = ticket().also { valid -= it }
        assertNull(cache.get(key("tide"), revoked, String::class.java))
        assertFalse(cache.put(key("other"), revoked, "x"))
        assertEquals(1, cache.size)
    }

    @Test fun entriesProducedUnderEndedAuthorizationAreUnreachableEvenForNewTickets() {
        val cache = cache()
        val old = ticket()
        cache.put(key("tide"), old, "stale")
        valid -= old
        // Access re-enabled: a fresh, valid ticket must not see the stale result.
        assertNull(cache.get(key("tide"), ticket(), String::class.java))
        assertEquals(0, cache.size)
    }

    @Test fun pruneAndExplicitClearing() {
        val cache = cache()
        val lyrics = ticket()
        val metadata = ticket(OnlineFeature.METADATA)
        val revoked = ticket()
        cache.put(key("a"), lyrics, "a")
        cache.put(key("b", provider = "provider_b"), lyrics, "b")
        cache.put(key("c", feature = OnlineFeature.METADATA), metadata, "c")
        cache.put(key("d"), revoked, "d")
        valid -= revoked

        cache.prune()
        assertEquals(3, cache.size)
        cache.clear("provider_b")
        assertEquals(2, cache.size)
        cache.clear(OnlineFeature.METADATA)
        assertEquals(1, cache.size)
        cache.clear()
        assertEquals(0, cache.size)
    }

    @Test fun keysNeverExposeSearchParameters() {
        val key = OnlineSearchKey("provider_a", OnlineFeature.LYRICS, mapOf("artist" to "Private Artist", "title" to "Secret Song"))
        val text = key.toString()
        assertFalse(text.contains("Private Artist"))
        assertFalse(text.contains("Secret Song"))
        assertTrue(text.contains("provider_a"))
    }
}
