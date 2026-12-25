package io.github.rsgarrido.sazanami.online.albumartwork

import io.github.rsgarrido.sazanami.online.FakeOnlineHttpExchange
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.completed
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.json
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.text
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.jpeg
import io.github.rsgarrido.sazanami.online.coverart.CoverArtDownloadResult
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures
import io.github.rsgarrido.sazanami.online.coverart.CoverArtSize
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchQuery
import io.github.rsgarrido.sazanami.online.onlineClientTest
import io.github.rsgarrido.sazanami.ui.settings.OnlineFeatureSettingsCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The decision for every kind of build. What the release and benchmark builds pass to it is
 * checked in their sources by the networking architecture test.
 */
class OnlineAlbumArtworkFeatureAvailabilityTest {
    @get:Rule val folder = TemporaryFolder()

    private val synthetic = OnlineAlbumArtworkFeatureAvailability.SYNTHETIC_SOURCE_ID

    @Test fun theRealProvidersAreNotApprovedForRelease() {
        assertFalse(OnlineAlbumArtworkFeatureAvailability.PROVIDER_APPROVED_FOR_RELEASE)
        val current = OnlineAlbumArtworkFeatureAvailability.current.sourceOrNull
        assertSame(OnlineAlbumArtworkDevelopment.source, current)
        assertTrue("No build may reach the real providers yet", current == null || current.isSynthetic)
    }

    @Test fun theCategoryIsListedInSettingsExactlyWhereThereIsASource() {
        val listed = OnlineFeatureSettingsCatalog.available().any { it.feature == OnlineFeature.ALBUM_ARTWORK }
        assertEquals(OnlineAlbumArtworkFeatureAvailability.current.sourceOrNull != null, listed)
    }

    @Test fun withoutApprovalOnlyADeclaredSyntheticSourceIsAccepted() {
        val unavailable = OnlineAlbumArtworkFeatureAvailability.Unavailable
        assertSame("Release and benchmark builds", unavailable, OnlineAlbumArtworkFeatureAvailability.decide(false, null))
        val declared = FakeOnlineAlbumArtworkSource(synthetic, isSynthetic = true)
        assertSame(declared, OnlineAlbumArtworkFeatureAvailability.decide(false, declared).sourceOrNull)
        listOf(
            MusicBrainzCoverArtSource,
            FakeOnlineAlbumArtworkSource(synthetic, isSynthetic = false),
            FakeOnlineAlbumArtworkSource(MusicBrainzCoverArtSource.SOURCE_ID, isSynthetic = true)
        ).forEach { source ->
            assertSame(
                "A development hook must not route to a real provider",
                unavailable,
                OnlineAlbumArtworkFeatureAvailability.decide(false, source)
            )
        }
    }

    @Test fun approvalSelectsTheRealSource() {
        val development = FakeOnlineAlbumArtworkSource(synthetic, isSynthetic = true)
        assertSame(MusicBrainzCoverArtSource, OnlineAlbumArtworkFeatureAvailability.decide(true, development).sourceOrNull)
        assertEquals(OnlineAlbumArtworkOrigin("musicbrainz_cover_art", isSynthetic = false), MusicBrainzCoverArtSource.origin)
    }

    @Test fun theRealSourceServesAlbumArtworkOperationsOnly() {
        val others = setOf(OnlineFeature.LYRICS, OnlineFeature.ARTIST_PICTURES, OnlineFeature.METADATA)
        val image = CoverArtFixtures.listedImage()
        val steps = listOf<suspend OnlineOperationScope.() -> Any>(
            { MusicBrainzCoverArtSource.searchReleases(this, MusicBrainzReleaseSearchQuery("Synthetic Tides")) },
            { MusicBrainzCoverArtSource.lookupRelease(this, image.release) },
            { MusicBrainzCoverArtSource.listArtwork(this, image.release) },
            { MusicBrainzCoverArtSource.stageImage(this, image, CoverArtSize.SMALL) }
        )
        onlineClientTest(folder.root, record = consented(others)) { env ->
            steps.forEach { step ->
                others.forEach { other ->
                    val result = env.start(other, step).await()
                    assertTrue("Expected a refusal, got $result", result is OnlineOperationResult.Failed)
                }
                assertSame(OnlineOperationResult.NotAuthorized, env.start(OnlineFeature.ALBUM_ARTWORK, step).await())
            }
            assertTrue(env.connector.requests.isEmpty())
        }
    }

    /** The approved-later path, through the real clients and transport with scripted answers. */
    @Test fun theRealSourceAsksOnlyForTheChosenReleaseAndImage() =
        onlineClientTest(folder.root, record = consented(setOf(OnlineFeature.ALBUM_ARTWORK))) { env ->
            fun redirect(location: String) = text(307, headers = mapOf("Location" to location))
            env.respond(
                json(MusicBrainzReleaseFixtures.release()),
                redirect(CoverArtFixtures.STORED_LISTING),
                json(CoverArtFixtures.listing(CoverArtFixtures.image())),
                redirect(CoverArtFixtures.storedImage()),
                { FakeOnlineHttpExchange(headers = mapOf("Content-Type" to "image/jpeg"), body = jpeg(1200, 1180)) }
            )
            val source = MusicBrainzCoverArtSource
            val found = completed(
                env.start(OnlineFeature.ALBUM_ARTWORK) {
                    OnlineAlbumArtworkDiscoverer.discover(source, this, CoverArtFixtures.RELEASE_ID)
                }.await()
            ) as OnlineAlbumArtworkDiscovery.Found
            assertEquals("Listing downloads no image", 3, env.connector.requests.size)
            env.clock.advance(1_000L)

            val candidate = found.candidates.single()
            val result = completed(
                env.start(OnlineFeature.ALBUM_ARTWORK) {
                    OnlineAlbumArtworkPreviews.acquire(source, this, candidate, candidate.largestSize)
                }.await()
            )
            assertTrue("Expected a download, got $result", result is CoverArtDownloadResult.Downloaded)
            assertEquals(
                listOf(
                    "https://coverartarchive.org/release/${CoverArtFixtures.RELEASE}",
                    CoverArtFixtures.STORED_LISTING,
                    "https://coverartarchive.org/release/${CoverArtFixtures.RELEASE}/${CoverArtFixtures.IMAGE}-1200",
                    CoverArtFixtures.storedImage()
                ),
                env.connector.requests.drop(1).map { it.url.toString() }
            )
            assertEquals("/ws/2/release/${CoverArtFixtures.RELEASE}", env.connector.requests.first().url.path)
            (result as CoverArtDownloadResult.Downloaded).download.release()
            assertEquals(0, env.manager.staging().stagedCount)
        }
}
