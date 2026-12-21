package io.github.rsgarrido.sazanami.online.artistpictures

import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineStagedFile
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.catalog.WikidataEntityId
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistDetails
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistSearchQuery
import io.github.rsgarrido.sazanami.online.onlineClientTest
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsFileName
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsImageInfoPage
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsThumbnail
import io.github.rsgarrido.sazanami.online.wikimedia.WikidataImageFiles
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaThumbnailWidth
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OnlineArtistPicturesFeatureAvailabilityTest {
    @get:Rule val folder = TemporaryFolder()

    private class FakeSource(override val sourceId: String, override val isSynthetic: Boolean) : OnlineArtistPictureSource {
        override suspend fun searchArtists(operation: OnlineOperationScope, query: MusicBrainzArtistSearchQuery):
            OnlineCatalogResult<MusicBrainzArtistSearchPage> = OnlineCatalogResult.NotFound

        override suspend fun artistDetails(operation: OnlineOperationScope, artist: MusicBrainzId):
            OnlineCatalogResult<MusicBrainzArtistDetails> = OnlineCatalogResult.NotFound

        override suspend fun imageFiles(operation: OnlineOperationScope, entity: WikidataEntityId):
            OnlineCatalogResult<WikidataImageFiles> = OnlineCatalogResult.NotFound

        override suspend fun imageInfo(operation: OnlineOperationScope, files: List<CommonsFileName>, width: WikimediaThumbnailWidth):
            OnlineCatalogResult<CommonsImageInfoPage> = OnlineCatalogResult.NotFound

        override suspend fun musicBrainzArtists(operation: OnlineOperationScope, entity: WikidataEntityId):
            OnlineCatalogResult<List<MusicBrainzId>> = OnlineCatalogResult.NotFound

        override suspend fun downloadThumbnail(operation: OnlineOperationScope, thumbnail: CommonsThumbnail):
            OnlineCatalogResult<OnlineStagedFile> = OnlineCatalogResult.NotFound
    }

    private val synthetic = FakeSource(OnlineArtistPicturesFeatureAvailability.SYNTHETIC_SOURCE_ID, isSynthetic = true)

    @Test fun theRealProvidersAreNotApprovedForRelease() {
        assertFalse(OnlineArtistPicturesFeatureAvailability.PROVIDER_APPROVED_FOR_RELEASE)
        val current = OnlineArtistPicturesFeatureAvailability.current.sourceOrNull
        assertTrue("No build may reach the real providers yet", current == null || current.isSynthetic)
    }

    @Test fun withoutApprovalOnlyADeclaredSyntheticSourceIsAccepted() {
        assertSame(
            OnlineArtistPicturesFeatureAvailability.Unavailable,
            OnlineArtistPicturesFeatureAvailability.decide(providerApproved = false, development = null)
        )
        assertSame(synthetic, OnlineArtistPicturesFeatureAvailability.decide(false, synthetic).sourceOrNull)
        listOf(
            FakeSource(OnlineArtistPicturesFeatureAvailability.SYNTHETIC_SOURCE_ID, isSynthetic = false),
            FakeSource(MusicBrainzWikimediaArtistPictureSource.SOURCE_ID, isSynthetic = true),
            FakeSource("other", isSynthetic = true)
        ).forEach { source ->
            assertSame(
                "A development hook must not route to a real provider",
                OnlineArtistPicturesFeatureAvailability.Unavailable,
                OnlineArtistPicturesFeatureAvailability.decide(false, source)
            )
        }
    }

    @Test fun approvalSelectsTheRealSource() {
        val available = OnlineArtistPicturesFeatureAvailability.decide(providerApproved = true, development = synthetic)
        assertSame(MusicBrainzWikimediaArtistPictureSource, available.sourceOrNull)
        assertFalse(MusicBrainzWikimediaArtistPictureSource.isSynthetic)
    }

    @Test fun theRealSourceServesArtistPictureOperationsOnly() =
        onlineClientTest(folder.root, record = consented(setOf(OnlineFeature.LYRICS, OnlineFeature.ARTIST_PICTURES))) { env ->
            val result = env.start(OnlineFeature.LYRICS) {
                MusicBrainzWikimediaArtistPictureSource.searchArtists(this, MusicBrainzArtistSearchQuery("Synthetic"))
            }.await()
            assertTrue("Expected a refusal, got $result", result is OnlineOperationResult.Failed)
            assertTrue(env.connector.requests.isEmpty())
        }
}
