package io.github.rsgarrido.sazanami.online.artistpictures

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.completed
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFeatureAvailability
import io.github.rsgarrido.sazanami.online.onlineClientTest
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaUrls
import io.github.rsgarrido.sazanami.ui.settings.OnlineFeatureSettingsCatalog
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The debug build's synthetic source through the real discovery, license, download and
 * verification steps. It runs inside real operations but sends nothing: every scripted
 * connector stays empty.
 */
class SyntheticOnlineArtistPictureSourceTest {
    @get:Rule val folder = TemporaryFolder()

    private val source = SyntheticOnlineArtistPictureSource

    private suspend fun OnlineClientTestEnvironment.discover(index: Int): ArtistPictureDiscovery {
        val result = completed(start { ArtistPictureDiscoverer.discover(source, this, source.artistId(index)) }.await())
        return (result as OnlineCatalogResult.Found).value
    }

    private suspend fun OnlineClientTestEnvironment.download(option: ArtistPictureOption): ArtistPictureDownloadResult =
        completed(start { ArtistPictureDownloader.download(source, this, option) }.await())

    @Test fun theDevelopmentHookOffersOnlyTheSyntheticSource() {
        assertTrue(OnlineArtistPicturesDevelopment.source === source)
        assertTrue(source.isSynthetic)
        assertTrue(OnlineArtistPicturesFeatureAvailability.current.sourceOrNull === source)
    }

    @Test fun syntheticResultsAreAlwaysMarkedAndListedInSettingsAsSuch() {
        assertEquals(R.string.online_artist_pictures_synthetic_notice, source.developmentNoticeRes)
        val listed = OnlineFeatureSettingsCatalog.available(OnlineLyricsFeatureAvailability.Unavailable)
            .single { it.feature == OnlineFeature.ARTIST_PICTURES }
        assertEquals(R.string.online_artist_pictures_synthetic_notice, listed.developmentNoticeRes)
    }

    @Test fun theFirstArtistHasThreeAcceptablePictures() = onlineClientTest(folder.root) { env ->
        val discovery = env.discover(1)
        assertNull(discovery.unavailability)
        assertTrue(discovery.rejected.isEmpty())
        assertEquals(listOf("CC BY-SA 4.0", "CC0 1.0", "Public domain"), discovery.options.map { it.provenance.license.shortName })
        discovery.options.forEach { option ->
            assertEquals(OnlineArtistPicturesFeatureAvailability.SYNTHETIC_SOURCE_ID, option.provenance.sourceId)
            assertEquals(WikimediaUrls.filePage(option.file), option.provenance.descriptionPageUrl)
        }

        val transformations = discovery.options.map { option ->
            val result = env.download(option)
            assertTrue("Expected a download, got $result", result is ArtistPictureDownloadResult.Downloaded)
            val download = (result as ArtistPictureDownloadResult.Downloaded).download
            assertEquals(ArtistPictureImageFormat.PNG, download.image.format)
            assertEquals(option.thumbnail.width to option.thumbnail.height, download.image.width to download.image.height)
            download.release()
            download.provenance.transformations
        }
        assertEquals(
            listOf(
                listOf(ArtistPictureTransformation.SCALED_BY_PROVIDER),
                listOf(ArtistPictureTransformation.SCALED_BY_PROVIDER, ArtistPictureTransformation.CONVERTED_BY_PROVIDER),
                emptyList()
            ),
            transformations
        )
        assertTrue("Nothing was sent", env.connector.requests.isEmpty())
    }

    @Test fun restrictedPicturesKeepTheirRestrictionsOrAreRejected() = onlineClientTest(folder.root) { env ->
        val discovery = env.discover(4)
        assertEquals(listOf(ArtistPictureRejection.LICENSE_MISSING), discovery.rejected.map { it.reason })
        val (portrait, mislabeled) = discovery.options
        assertEquals(setOf("personality"), portrait.provenance.restrictions)
        assertEquals("CC BY-SA 3.0 DE", mislabeled.provenance.license.shortName)
        val result = env.download(mislabeled)
        assertEquals(ArtistPictureImageProblem.TYPE_MISMATCH, (result as ArtistPictureDownloadResult.Rejected).problem)
        assertEquals(0, env.manager.staging().stagedCount)
    }

    @Test fun problemPicturesAreRejectedOrFailVerification() = onlineClientTest(folder.root) { env ->
        val discovery = env.discover(6)
        assertEquals(
            listOf(
                ArtistPictureRejection.LICENSE_NOT_PERMITTED,
                ArtistPictureRejection.LICENSE_CONFLICTING,
                ArtistPictureRejection.AUTHOR_MISSING
            ),
            discovery.rejected.map { it.reason }
        )
        val problems = discovery.options.map { option ->
            (env.download(option) as ArtistPictureDownloadResult.Rejected).problem
        }
        assertEquals(listOf(ArtistPictureImageProblem.MALFORMED, ArtistPictureImageProblem.UNSAFE_DIMENSIONS), problems)
        assertEquals(0, env.manager.staging().stagedCount)
    }

    @Test fun linkProblemsEndDiscoveryEarly() = onlineClientTest(folder.root) { env ->
        assertEquals(ArtistPictureUnavailability.NO_WIKIDATA_LINK, env.discover(2).unavailability)
        assertEquals(ArtistPictureUnavailability.NO_IMAGE_STATEMENT, env.discover(3).unavailability)
        assertEquals(ArtistPictureUnavailability.CONFLICTING_MUSICBRAINZ_LINK, env.discover(5).unavailability)
        assertEquals(ArtistPictureUnavailability.AMBIGUOUS_WIKIDATA_LINK, env.discover(7).unavailability)
    }

    @Test fun syntheticImagesAreOriginalDeterministicPngs() {
        val images = SyntheticArtistPictureImages
        val first = images.portrait(320, 240, seed = 1)
        assertArrayEquals(first, images.portrait(320, 240, seed = 1))
        assertFalse(first.contentEquals(images.portrait(320, 240, seed = 2)))
        val facts = (ArtistPictureImageInspector.inspect(first, "image/png") as ArtistPictureImageInspection.Valid).facts
        assertEquals(320 to 240, facts.width to facts.height)
        assertEquals(
            ArtistPictureImageProblem.MALFORMED,
            (ArtistPictureImageInspector.inspect(images.damaged(320, 240, 1), "image/png") as ArtistPictureImageInspection.Invalid).problem
        )
        assertEquals(
            ArtistPictureImageProblem.UNSAFE_DIMENSIONS,
            (ArtistPictureImageInspector.inspect(images.unsafeDimensions(), "image/png") as ArtistPictureImageInspection.Invalid).problem
        )
    }
}
