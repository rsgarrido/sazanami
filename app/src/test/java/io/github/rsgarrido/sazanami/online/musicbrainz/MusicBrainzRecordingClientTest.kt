package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.EndlessInputStream
import io.github.rsgarrido.sazanami.online.FakeOnlineHttpExchange
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.completed
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.json
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.text
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingFixtures.disc
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingFixtures.recording
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingFixtures.recordings
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingFixtures.releasePage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingFixtures.releaseWithTracks
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures.OTHER_RELEASE_ID
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures.release
import io.github.rsgarrido.sazanami.online.onlineClientTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The metadata requests through the real operations, throttle and transport. No network. */
class MusicBrainzRecordingClientTest {
    @get:Rule val folder = TemporaryFolder()

    private val metadata = OnlineFeature.METADATA
    private val everyMusicBrainzFeature = setOf(metadata, OnlineFeature.ARTIST_PICTURES, OnlineFeature.ALBUM_ARTWORK)
    private val recordingId = MusicBrainzId.parse(MusicBrainzRecordingFixtures.RECORDING_ID)!!
    private val releaseId = MusicBrainzId.parse(MusicBrainzReleaseFixtures.RELEASE_ID)!!
    private val query = MusicBrainzRecordingSearchQuery("Synthetic Wave", "Sazanami")

    private val steps = listOf<suspend OnlineOperationScope.() -> OnlineCatalogResult<*>>(
        { MusicBrainzClient.searchRecordings(this, query) },
        { MusicBrainzClient.browseReleases(this, recordingId) },
        { MusicBrainzClient.lookupReleaseTracks(this, releaseId) }
    )

    private fun <T> found(result: OnlineOperationResult<OnlineCatalogResult<T>>): T {
        val value = completed(result)
        assertTrue("Expected a result, got $value", value is OnlineCatalogResult.Found)
        return (value as OnlineCatalogResult.Found).value
    }

    private fun reason(result: OnlineOperationResult<OnlineCatalogResult<*>>): OnlineCatalogFailureReason {
        val value = completed(result)
        assertTrue("Expected a failure, got $value", value is OnlineCatalogResult.Failed)
        return (value as OnlineCatalogResult.Failed).failure.reason
    }

    @Test fun eachCallIsOneRequestAndNothingFollowsByItself() =
        onlineClientTest(folder.root, record = consented(setOf(metadata))) { env ->
            env.respond(json(recordings(recording(), count = 50)), json(releasePage(release(), count = 9)), json(releaseWithTracks(disc())))
            assertEquals(1, found(env.start(metadata) { MusicBrainzClient.searchRecordings(this, query) }.await()).nextOffset)
            env.clock.advance(1_000L)
            assertEquals(1, found(env.start(metadata) { MusicBrainzClient.browseReleases(this, recordingId) }.await()).nextOffset)
            env.clock.advance(1_000L)
            val answer = found(env.start(metadata) { MusicBrainzClient.lookupReleaseTracks(this, releaseId) }.await())
            assertTrue(answer is MusicBrainzReleaseTracksLookup.Matched)
            env.clock.advance(60_000L)
            assertEquals(
                listOf("/ws/2/recording", "/ws/2/release", "/ws/2/release/${releaseId.value}"),
                env.connector.requests.map { it.url.path }
            )
            assertTrue(env.connector.requests.all { it.headers.keys == setOf("User-Agent", "Accept") })
        }

    @Test fun missingRecordsAndOtherReleasesAreNotReplaced() =
        onlineClientTest(folder.root, record = consented(setOf(metadata))) { env ->
            env.respond(
                text(404), text(404),
                text(301, headers = mapOf("Location" to "/ws/2/release/$OTHER_RELEASE_ID?fmt=json")),
                json(releaseWithTracks(disc(), id = OTHER_RELEASE_ID))
            )
            assertSame(OnlineCatalogResult.NotFound, completed(env.start(metadata, steps[1]).await()))
            env.clock.advance(1_000L)
            assertSame(OnlineCatalogResult.NotFound, completed(env.start(metadata, steps[2]).await()))
            env.clock.advance(1_000L)
            val merged = found(env.start(metadata) { MusicBrainzClient.lookupReleaseTracks(this, releaseId) }.await())
            assertTrue(merged is MusicBrainzReleaseTracksLookup.DifferentRelease)
        }

    @Test fun redirectsToAnotherKindOfEndpointAreRejected() =
        onlineClientTest(folder.root, record = consented(everyMusicBrainzFeature)) { env ->
            listOf(
                steps[0] to "/ws/2/release?recording=${recordingId.value}",
                steps[0] to "/ws/2/recording/${recordingId.value}",
                steps[1] to "/ws/2/release/${releaseId.value}",
                steps[2] to "/ws/2/artist/${releaseId.value}",
                steps[2] to "https://coverartarchive.org/release/${releaseId.value}"
            ).forEachIndexed { index, (step, location) ->
                env.respond(text(302, headers = mapOf("Location" to location)))
                assertEquals(location, OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE, reason(env.start(metadata, step).await()))
                assertEquals(index + 1, env.connector.requests.size)
                env.clock.advance(1_000L)
            }
        }

    @Test fun malformedAndOversizedAnswersAreFailures() =
        onlineClientTest(folder.root, record = consented(setOf(metadata))) { env ->
            steps.forEach { step ->
                env.respond(json("{\"unexpected\":true}"), {
                    FakeOnlineHttpExchange(headers = mapOf("Content-Type" to "application/json"), bodyStream = { EndlessInputStream() })
                })
                assertEquals(OnlineCatalogFailureReason.MALFORMED_RESPONSE, reason(env.start(metadata, step).await()))
                env.clock.advance(1_000L)
                assertEquals(OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE, reason(env.start(metadata, step).await()))
                env.clock.advance(1_000L)
            }
        }

    @Test fun noOtherConsentCoversMetadataNorMetadataTheOthers() {
        onlineClientTest(folder.root, record = consented(everyMusicBrainzFeature - metadata)) { env ->
            steps.forEach { step ->
                assertSame(OnlineOperationResult.NotAuthorized, env.start(metadata, step).await())
                (everyMusicBrainzFeature - metadata).forEach { other ->
                    assertTrue("$other", env.start(other, step).await() is OnlineOperationResult.Failed)
                }
            }
            assertTrue(env.connector.requests.isEmpty())
        }
        onlineClientTest(folder.root, record = consented(setOf(metadata))) { env ->
            listOf<suspend OnlineOperationScope.() -> Any>(
                { MusicBrainzClient.searchArtists(this, MusicBrainzArtistSearchQuery("a")) },
                { MusicBrainzClient.lookupArtist(this, recordingId) },
                { MusicBrainzClient.lookupRelease(this, releaseId) }
            ).forEach { step -> assertTrue(env.start(metadata, step).await() is OnlineOperationResult.Failed) }
            assertTrue(env.connector.requests.isEmpty())
        }
    }

    @Test fun aSearchForAlbumsNeedsTheConsentOfTheFeatureItIsFor() {
        val step: suspend OnlineOperationScope.() -> OnlineCatalogResult<MusicBrainzReleaseSearchPage> =
            { MusicBrainzClient.searchReleases(this, MusicBrainzReleaseSearchQuery("a"), offset = 2) }
        onlineClientTest(folder.root, record = consented(setOf(OnlineFeature.ALBUM_ARTWORK))) { env ->
            assertSame(OnlineOperationResult.NotAuthorized, env.start(metadata, step).await())
            assertTrue(env.connector.requests.isEmpty())
        }
        onlineClientTest(folder.root, record = consented(setOf(metadata))) { env ->
            assertSame(OnlineOperationResult.NotAuthorized, env.start(OnlineFeature.ALBUM_ARTWORK, step).await())
            env.respond(json(MusicBrainzReleaseFixtures.search(release(), count = 9, offset = 2)))
            val page = found(env.start(metadata, step).await())
            assertEquals(3, page.nextOffset)
            assertTrue("offset=2" in env.connector.requests.single().url.query)
        }
    }

    @Test fun metadataSharesThePaceOfEveryOtherMusicBrainzFeature() =
        onlineClientTest(folder.root, record = consented(everyMusicBrainzFeature)) { env ->
            env.respond(json(MusicBrainzFixtures.search(MusicBrainzFixtures.artist())), json(recordings(recording())), text(503))
            completed(env.start { MusicBrainzClient.searchArtists(this, MusicBrainzArtistSearchQuery("a")) }.await())
            val second = env.start(metadata) { MusicBrainzClient.searchRecordings(this, query) }
            env.eventually { env.clock.waiting.value == 1 }
            env.clock.advance(999L)
            assertEquals(1, env.connector.requests.size)
            env.clock.advance(1L)
            found(second.await())
            assertFalse(env.overlapped.get())

            // Being asked to slow down holds back the others as well, and nothing is retried.
            env.clock.advance(1_000L)
            assertEquals(OnlineCatalogFailureReason.RATE_LIMITED, reason(env.start(metadata, steps[1]).await()))
            env.respond(json(MusicBrainzReleaseFixtures.search(release())))
            val held = env.start(OnlineFeature.ALBUM_ARTWORK) {
                MusicBrainzClient.searchReleases(this, MusicBrainzReleaseSearchQuery("a"))
            }
            env.eventually { env.clock.waiting.value == 1 || held.isFinished }
            assertEquals(3, env.connector.requests.size)
            held.cancel()
        }

    @Test fun revocationEndsARunningRequestWithoutAResult() =
        onlineClientTest(folder.root, record = consented(everyMusicBrainzFeature)) { env ->
            val exchange = FakeOnlineHttpExchange(blockConnect = true)
            env.respond({ exchange })
            val operation = env.start(metadata, steps[2])
            env.eventually { exchange.blocked.count == 0L }
            env.policy.setFeatureEnabled(metadata, false)
            assertSame(OnlineOperationResult.NotAuthorized, operation.await())
            env.eventually { exchange.cancelled }
            assertTrue("The other features are unaffected", env.policy.isAuthorized(OnlineFeature.ALBUM_ARTWORK))
        }
}
