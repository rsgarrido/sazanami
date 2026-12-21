package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.EndlessInputStream
import io.github.rsgarrido.sazanami.online.FakeOnlineHttpExchange
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.completed
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.json
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.text
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures.OTHER_RELEASE_ID
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures.RELEASE_ID
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures.release
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures.search
import io.github.rsgarrido.sazanami.online.onlineClientTest
import java.net.URI
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MusicBrainzReleaseClientTest {
    @get:Rule val folder = TemporaryFolder()

    private val album = OnlineFeature.ALBUM_ARTWORK
    private val artistPictures = OnlineFeature.ARTIST_PICTURES
    private val releaseId = MusicBrainzId.parse(RELEASE_ID)!!
    private val query = MusicBrainzReleaseSearchQuery("Synthetic Tides", "Sazanami Test Ensemble")
    private val artistQuery = MusicBrainzArtistSearchQuery("Sazanami Test Ensemble")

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

    @Test fun aSearchIsOneTextOnlyRequestAndSelectsNothing() =
        onlineClientTest(folder.root, record = consented(setOf(album))) { env ->
            env.respond(json(search(release(artwork = "{\"artwork\":true,\"front\":true}"))))
            val page = found(env.start(album) { MusicBrainzClient.searchReleases(this, query) }.await())
            assertEquals(listOf(RELEASE_ID), page.candidates.map { it.release.id.value })

            // Even a single perfect match with artwork leads to no lookup and no other host.
            val sent = env.connector.requests.single()
            assertEquals("musicbrainz.org", sent.url.host)
            assertEquals("/ws/2/release", URI(sent.url.toString()).rawPath)
            assertEquals(setOf("User-Agent", "Accept"), sent.headers.keys)
        }

    @Test fun anEmptyResultIsNotFollowedByABroaderSearch() =
        onlineClientTest(folder.root, record = consented(setOf(album))) { env ->
            env.respond(json(search()))
            assertTrue(found(env.start(album) { MusicBrainzClient.searchReleases(this, query) }.await()).candidates.isEmpty())
            assertEquals(1, env.connector.requests.size)
        }

    @Test fun invalidSearchesSendNothing() = onlineClientTest(folder.root, record = consented(setOf(album))) { env ->
        val unknown = MusicBrainzReleaseSearchQuery("Unknown Album", "Unknown Artist")
        val failure = failure(env.start(album) { MusicBrainzClient.searchReleases(this, unknown) }.await())
        assertEquals(OnlineCatalogFailureReason.INVALID_REQUEST, failure.reason)
        assertTrue(env.connector.requests.isEmpty())
    }

    @Test fun lookupsDistinguishMatchedMissingAndDifferentReleases() =
        onlineClientTest(folder.root, record = consented(setOf(album))) { env ->
            env.respond(json(release()), text(404, "{\"error\":\"Not Found\"}"), json(release(id = OTHER_RELEASE_ID)))
            val matched = found(env.start(album) { MusicBrainzClient.lookupRelease(this, releaseId) }.await())
            assertTrue(matched is MusicBrainzReleaseLookup.Matched)
            env.clock.advance(1_000L)
            assertSame(
                OnlineCatalogResult.NotFound,
                completed(env.start(album) { MusicBrainzClient.lookupRelease(this, releaseId) }.await())
            )
            env.clock.advance(1_000L)
            val different = found(env.start(album) { MusicBrainzClient.lookupRelease(this, releaseId) }.await())
            assertTrue(different is MusicBrainzReleaseLookup.DifferentRelease)
            assertEquals("The other release is not looked up", 3, env.connector.requests.size)
        }

    @Test fun aRedirectToAnotherReleaseIsStillReportedAsDifferent() =
        onlineClientTest(folder.root, record = consented(setOf(album))) { env ->
            env.respond(
                text(301, headers = mapOf("Location" to "/ws/2/release/$OTHER_RELEASE_ID?fmt=json")),
                json(release(id = OTHER_RELEASE_ID))
            )
            val result = found(env.start(album) { MusicBrainzClient.lookupRelease(this, releaseId) }.await())
            assertTrue(result is MusicBrainzReleaseLookup.DifferentRelease)
        }

    @Test fun redirectsOutsideTheReleaseEndpointsAreRejected() =
        onlineClientTest(folder.root, record = consented(setOf(album))) { env ->
            listOf(
                "/ws/2/artist/$RELEASE_ID",
                "/ws/2/release-group/$RELEASE_ID",
                "https://coverartarchive.org/release/$RELEASE_ID",
                "http://musicbrainz.org/ws/2/release/$RELEASE_ID"
            ).forEachIndexed { index, location ->
                env.respond(text(302, headers = mapOf("Location" to location)))
                val failure = failure(env.start(album) { MusicBrainzClient.lookupRelease(this, releaseId) }.await())
                assertEquals(OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE, failure.reason)
                assertEquals("Nothing was requested from $location", index + 1, env.connector.requests.size)
                env.clock.advance(1_000L)
            }
        }

    @Test fun malformedAndOversizedResponsesAreFailures() =
        onlineClientTest(folder.root, record = consented(setOf(album))) { env ->
            env.respond(json("{\"releases\":"), {
                FakeOnlineHttpExchange(
                    headers = mapOf("Content-Type" to "application/json"),
                    bodyStream = { EndlessInputStream() }
                )
            })
            assertEquals(
                OnlineCatalogFailureReason.MALFORMED_RESPONSE,
                failure(env.start(album) { MusicBrainzClient.searchReleases(this, query) }.await()).reason
            )
            env.clock.advance(1_000L)
            assertEquals(
                OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE,
                failure(env.start(album) { MusicBrainzClient.searchReleases(this, query) }.await()).reason
            )
        }

    @Test fun artistPictureConsentDoesNotCoverReleases() =
        onlineClientTest(folder.root, record = consented(setOf(artistPictures))) { env ->
            assertSame(
                OnlineOperationResult.NotAuthorized,
                env.start(album) { MusicBrainzClient.searchReleases(this, query) }.await()
            )
            // Nor can release requests be made under the artist pictures authorization.
            val search = env.start(artistPictures) { MusicBrainzClient.searchReleases(this, query) }.await()
            val lookup = env.start(artistPictures) { MusicBrainzClient.lookupRelease(this, releaseId) }.await()
            assertTrue(search is OnlineOperationResult.Failed)
            assertTrue(lookup is OnlineOperationResult.Failed)
            assertTrue(env.connector.requests.isEmpty())
        }

    @Test fun albumArtworkConsentDoesNotCoverArtists() =
        onlineClientTest(folder.root, record = consented(setOf(album))) { env ->
            assertSame(
                OnlineOperationResult.NotAuthorized,
                env.start(artistPictures) { MusicBrainzClient.searchArtists(this, artistQuery) }.await()
            )
            assertTrue(env.start(album) { MusicBrainzClient.searchArtists(this, artistQuery) }.await() is OnlineOperationResult.Failed)
            assertTrue(env.connector.requests.isEmpty())
        }

    @Test fun revocationEndsARunningSearchWithoutAResult() =
        onlineClientTest(folder.root, record = consented(setOf(album, artistPictures))) { env ->
            val exchange = FakeOnlineHttpExchange(blockConnect = true)
            env.respond({ exchange })
            val operation = env.start(album) { MusicBrainzClient.searchReleases(this, query) }
            env.eventually { exchange.blocked.count == 0L }

            env.policy.setFeatureEnabled(album, false)
            assertSame(OnlineOperationResult.NotAuthorized, operation.await())
            env.eventually { exchange.cancelled }
            assertSame(
                OnlineOperationResult.NotAuthorized,
                env.start(album) { MusicBrainzClient.searchReleases(this, query) }.await()
            )
            assertEquals(1, env.connector.requests.size)
            assertTrue("The other feature is unaffected", env.policy.isAuthorized(artistPictures))
        }

    @Test fun revocationWhileWaitingForTheSharedPaceSendsNothing() =
        onlineClientTest(folder.root, record = consented(setOf(album, artistPictures))) { env ->
            env.respond(json(MusicBrainzFixtures.search(MusicBrainzFixtures.artist())))
            found(env.start(artistPictures) { MusicBrainzClient.searchArtists(this, artistQuery) }.await())
            val waiting = env.start(album) { MusicBrainzClient.searchReleases(this, query) }
            env.eventually { env.clock.waiting.value == 1 }
            env.policy.setFeatureEnabled(album, false)
            assertSame(OnlineOperationResult.NotAuthorized, waiting.await())
            env.clock.advance(1_000L)
            assertEquals(1, env.connector.requests.size)
        }

    @Test fun artistAndReleaseRequestsShareOnePace() =
        onlineClientTest(folder.root, record = consented(setOf(album, artistPictures))) { env ->
            env.respond(json(MusicBrainzFixtures.search(MusicBrainzFixtures.artist())), json(search(release())))
            found(env.start(artistPictures) { MusicBrainzClient.searchArtists(this, artistQuery) }.await())

            val second = env.start(album) { MusicBrainzClient.searchReleases(this, query) }
            env.eventually { env.clock.waiting.value == 1 }
            env.clock.advance(999L)
            assertEquals(1, env.connector.requests.size)
            env.clock.advance(1L)
            found(second.await())
            assertEquals(2, env.connector.requests.size)
            assertFalse(env.overlapped.get())
        }

    @Test fun aRateLimitOnReleasesAlsoHoldsBackArtists() =
        onlineClientTest(folder.root, record = consented(setOf(album, artistPictures))) { env ->
            env.respond(text(503, headers = mapOf("Retry-After" to "60")))
            val limited = failure(env.start(album) { MusicBrainzClient.searchReleases(this, query) }.await())
            assertEquals(OnlineCatalogFailureReason.RATE_LIMITED, limited.reason)
            assertEquals(TimeUnit.SECONDS.toMillis(60), limited.retryAfter?.delayMillis)

            val refused = failure(env.start(artistPictures) { MusicBrainzClient.searchArtists(this, artistQuery) }.await())
            assertEquals(OnlineCatalogFailureReason.PROVIDER_COOLDOWN, refused.reason)
            assertEquals("Nothing is retried", 1, env.connector.requests.size)
        }
}
