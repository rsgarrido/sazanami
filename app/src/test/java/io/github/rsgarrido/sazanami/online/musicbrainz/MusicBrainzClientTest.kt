package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.completed
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.json
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.text
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineTransportConfig
import io.github.rsgarrido.sazanami.online.OnlineUserAgent
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzFixtures.ARTIST_ID
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzFixtures.OTHER_ARTIST_ID
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzFixtures.artist
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzFixtures.lookup
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzFixtures.relation
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzFixtures.search
import io.github.rsgarrido.sazanami.online.onlineClientTest
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MusicBrainzClientTest {
    @get:Rule val folder = TemporaryFolder()

    private val provider = MusicBrainzProvider.descriptor
    private val artistId = MusicBrainzId.parse(ARTIST_ID)!!
    private val query = MusicBrainzArtistSearchQuery("Sazanami Test Ensemble")

    private fun <T> found(result: OnlineOperationResult<OnlineCatalogResult<T>>): T {
        val value = completed(result)
        assertTrue("Expected a result, got $value", value is OnlineCatalogResult.Found)
        return (value as OnlineCatalogResult.Found).value
    }

    private fun <T> failure(result: OnlineOperationResult<OnlineCatalogResult<T>>): OnlineCatalogFailure {
        val value = completed(result)
        assertTrue("Expected a failure, got $value", value is OnlineCatalogResult.Failed)
        return (value as OnlineCatalogResult.Failed).failure
    }

    @Test fun aSearchReturnsTextOnlyCandidatesThroughTheSharedTransport() = onlineClientTest(folder.root) { env ->
        env.respond(json(search(artist(), artist(id = OTHER_ARTIST_ID, disambiguation = "Another synthetic namesake"))))
        val page = found(env.start { MusicBrainzClient.searchArtists(this, query) }.await())
        assertEquals(listOf("Synthetic test ensemble", "Another synthetic namesake"), page.candidates.map { it.disambiguation })

        val sent = env.connector.requests.single()
        val uri = URI(sent.url.toString())
        assertEquals("musicbrainz.org", uri.host)
        assertEquals("/ws/2/artist", uri.rawPath)
        assertEquals(setOf("User-Agent", "Accept"), sent.headers.keys)
        assertEquals(OnlineUserAgent.DEFAULT, sent.headers["User-Agent"])
        assertEquals("application/json", sent.headers["Accept"])
        assertNull(env.throttle.cooldownRemaining(provider))
    }

    @Test fun aLookupReturnsTheChosenArtistsWikidataLinks() = onlineClientTest(folder.root) { env ->
        env.respond(json(lookup(ARTIST_ID, relation("https://www.wikidata.org/wiki/Q42"))))
        val details = found(env.start { MusicBrainzClient.lookupArtist(this, artistId) }.await())
        assertEquals(listOf("Q42"), details.wikidataEntities.map { it.value })
        assertEquals("/ws/2/artist/$ARTIST_ID", URI(env.connector.requests.single().url.toString()).rawPath)
    }

    @Test fun anUnknownArtistIsNotFoundAndItsErrorBodyIsNeverRead() = onlineClientTest(folder.root) { env ->
        env.respond(text(404, "{\"error\":\"Not Found\"}"))
        assertSame(OnlineCatalogResult.NotFound, completed(env.start { MusicBrainzClient.lookupArtist(this, artistId) }.await()))
        assertFalse(env.connector.exchanges.single().bodyRequested)
    }

    @Test fun anAnswerAboutAnotherArtistIsMalformed() = onlineClientTest(folder.root) { env ->
        env.respond(json(lookup(OTHER_ARTIST_ID)))
        val failure = failure(env.start { MusicBrainzClient.lookupArtist(this, artistId) }.await())
        assertEquals(OnlineCatalogFailureReason.MALFORMED_RESPONSE, failure.reason)
    }

    @Test fun invalidSearchesSendNothing() = onlineClientTest(folder.root) { env ->
        val failure = failure(env.start { MusicBrainzClient.searchArtists(this, MusicBrainzArtistSearchQuery("  ")) }.await())
        assertEquals(OnlineCatalogFailureReason.INVALID_REQUEST, failure.reason)
        assertTrue(env.connector.requests.isEmpty())
    }

    @Test fun requestsNeedTheArtistPicturesAuthorization() =
        onlineClientTest(folder.root, record = consented(setOf(OnlineFeature.LYRICS))) { env ->
            assertSame(OnlineOperationResult.NotAuthorized, env.start { MusicBrainzClient.searchArtists(this, query) }.await())
            assertTrue(env.connector.requests.isEmpty())
        }

    @Test fun onlyFeaturesListedOnTheSharedDescriptorMayUseMusicBrainz() =
        onlineClientTest(folder.root, record = consented(setOf(OnlineFeature.LYRICS, OnlineFeature.ARTIST_PICTURES))) { env ->
            assertFalse(OnlineFeature.LYRICS in MusicBrainzProvider.FEATURES)
            val result = env.start(OnlineFeature.LYRICS) { MusicBrainzClient.searchArtists(this, query) }.await()
            assertTrue("Expected a refusal, got $result", result is OnlineOperationResult.Failed)
            assertTrue(env.connector.requests.isEmpty())
        }

    @Test fun nothingIsSentWithoutAnIdentifyingUserAgent() =
        onlineClientTest(folder.root, config = OnlineTransportConfig(userAgent = "Sazanami/test")) { env ->
            val result = env.start { MusicBrainzClient.searchArtists(this, query) }.await()
            assertTrue("Expected a refusal, got $result", result is OnlineOperationResult.Failed)
            assertTrue(env.connector.requests.isEmpty())
        }

    @Test fun requestsAreAtLeastOneSecondApartAcrossOperations() = onlineClientTest(folder.root) { env ->
        env.respond(json(search(artist())), json(lookup(ARTIST_ID)))
        found(env.start { MusicBrainzClient.searchArtists(this, query) }.await())

        // A separate operation (as a later integration would start) shares the same pacing.
        val second = env.start { MusicBrainzClient.lookupArtist(this, artistId) }
        env.eventually { env.clock.waiting.value == 1 }
        env.clock.advance(999L)
        assertEquals(1, env.connector.requests.size)
        env.clock.advance(1L)
        found(second.await())
        assertEquals(2, env.connector.requests.size)
        assertFalse(env.overlapped.get())
    }

    @Test fun a503IsTheRateLimitAndDefersLaterRequestsWithoutRetrying() = onlineClientTest(folder.root) { env ->
        env.respond(text(503, "<html>Rate limited</html>"), json(search(artist())))
        val limited = failure(env.start { MusicBrainzClient.searchArtists(this, query) }.await())
        assertEquals(OnlineCatalogFailureReason.RATE_LIMITED, limited.reason)
        assertEquals(503, limited.statusCode)
        assertEquals("Nothing is retried", 1, env.connector.requests.size)
        // 10 s without a Retry-After, plus jitter (0.5 of up to 30%).
        assertEquals(11_500L, env.throttle.cooldownRemaining(provider))

        val next = env.start { MusicBrainzClient.searchArtists(this, query) }
        env.eventually { env.clock.waiting.value == 1 }
        env.clock.advance(11_499L)
        assertEquals(1, env.connector.requests.size)
        env.clock.advance(1L)
        found(next.await())
    }

    @Test fun retryAfterIsHonoredAndAnOverlongCooldownSendsNothing() = onlineClientTest(folder.root) { env ->
        env.respond(text(503, headers = mapOf("Retry-After" to "60")))
        val limited = failure(env.start { MusicBrainzClient.searchArtists(this, query) }.await())
        assertEquals(60_000L, limited.retryAfter?.delayMillis)

        val refused = failure(env.start { MusicBrainzClient.searchArtists(this, query) }.await())
        assertEquals(OnlineCatalogFailureReason.PROVIDER_COOLDOWN, refused.reason)
        assertEquals(69_000L, refused.retryAfter?.delayMillis)
        assertEquals(1, env.connector.requests.size)
    }

    @Test fun redirectsOutsideTheArtistEndpointsAreRejected() = onlineClientTest(folder.root) { env ->
        env.respond(text(302, headers = mapOf("Location" to "/ws/2/release/$ARTIST_ID")))
        val failure = failure(env.start { MusicBrainzClient.lookupArtist(this, artistId) }.await())
        assertEquals(OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE, failure.reason)
        assertEquals(1, env.connector.requests.size)
    }

    @Test fun malformedAndUnexpectedResponsesAreDistinguished() = onlineClientTest(folder.root) { env ->
        env.respond(json("{\"artists\":"), text(200, "<html></html>"))
        assertEquals(
            OnlineCatalogFailureReason.MALFORMED_RESPONSE,
            failure(env.start { MusicBrainzClient.searchArtists(this, query) }.await()).reason
        )
        env.clock.advance(1_000L)
        assertEquals(
            OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE,
            failure(env.start { MusicBrainzClient.searchArtists(this, query) }.await()).reason
        )
    }
}
