package io.github.rsgarrido.sazanami.online.albumartwork

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenance
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenanceFixtures
import io.github.rsgarrido.sazanami.data.backup.SyntheticArtworkPolicy
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.completed
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkProvenance
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.coverart.CoverArtDownloadResult
import io.github.rsgarrido.sazanami.online.coverart.CoverArtSize
import io.github.rsgarrido.sazanami.online.images.OnlineImageProblem
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchQuery
import io.github.rsgarrido.sazanami.online.onlineClientTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The debug build's synthetic source through the real discovery and verification steps. It runs
 * inside real operations but sends nothing: every scripted connector stays empty.
 */
class SyntheticOnlineAlbumArtworkSourceTest {
    @get:Rule val folder = TemporaryFolder()

    private val album = OnlineFeature.ALBUM_ARTWORK
    private val source = SyntheticOnlineAlbumArtworkSource

    private fun syntheticTest(block: suspend OnlineClientTestEnvironment.() -> Unit) =
        onlineClientTest(folder.root, record = consented(setOf(album))) { env ->
            env.block()
            assertTrue("Nothing was sent", env.connector.requests.isEmpty())
        }

    private suspend fun OnlineClientTestEnvironment.search(title: String): MusicBrainzReleaseSearchPage {
        val query = MusicBrainzReleaseSearchQuery(title, "Edited Artist")
        return (completed(start(album) { source.searchReleases(this, query) }.await()) as OnlineCatalogResult.Found).value
    }

    private suspend fun OnlineClientTestEnvironment.discover(release: Int): OnlineAlbumArtworkDiscovery =
        completed(start(album) { OnlineAlbumArtworkDiscoverer.discover(source, this, source.releaseId(release)) }.await())

    private suspend fun OnlineClientTestEnvironment.acquire(candidate: OnlineAlbumArtworkCandidate): CoverArtDownloadResult =
        completed(start(album) { OnlineAlbumArtworkPreviews.acquire(source, this, candidate, candidate.largestSize) }.await())

    @Test fun theDevelopmentHookOffersOnlyTheMarkedSyntheticSource() {
        assertSame(source, OnlineAlbumArtworkDevelopment.source)
        assertSame(source, OnlineAlbumArtworkFeatureAvailability.current.sourceOrNull)
        assertEquals(OnlineAlbumArtworkOrigin("synthetic", isSynthetic = true), source.origin)
        assertEquals(R.string.online_album_artwork_synthetic_notice, source.developmentNoticeRes)
    }

    @Test fun searchesReturnDistinctEditionsWithKnownAndUnknownDetails() = syntheticTest {
        val candidates = search("Edited Title").candidates
        assertEquals(8, candidates.map { it.release.id }.distinct().size)
        assertTrue(candidates.all { it.release.title == "Edited Title" })
        assertEquals("Edited Artist", candidates.first().release.artistCredit)
        assertEquals(2 to 21, candidates[1].release.mediaCount to candidates[1].release.trackCount)
        val bare = candidates[2].release
        assertNull(bare.date ?: bare.country ?: bare.artistCredit ?: bare.mediaCount ?: bare.trackCount ?: bare.disambiguation)
        assertTrue(bare.labels.isEmpty() && bare.media.isEmpty())
        assertEquals(1, search("Edited Title #single").candidates.size)
        assertTrue(search("Edited Title #empty").candidates.isEmpty())
        assertTrue(search("Edited Title #many").truncated)
    }

    @Test fun completeArtworkIsOfferedClassifiedAndVerified() = syntheticTest {
        val found = discover(1) as OnlineAlbumArtworkDiscovery.Found
        assertEquals(
            listOf(OnlineAlbumArtworkKind.FRONT, OnlineAlbumArtworkKind.BACK, OnlineAlbumArtworkKind.FRONT, OnlineAlbumArtworkKind.OTHER),
            found.candidates.map { it.kind }
        )
        assertEquals(mapOf(OnlineAlbumArtworkWithholding.APPROVAL_PENDING to 1), found.withheld)
        found.candidates.forEach { candidate ->
            val result = acquire(candidate)
            assertTrue("Expected a download, got $result", result is CoverArtDownloadResult.Downloaded)
            val download = (result as CoverArtDownloadResult.Downloaded).download
            assertEquals(1_200, download.image.width)
            assertTrue(candidate.origin.isSynthetic)
            download.release()
        }
        assertEquals(0, manager.staging().stagedCount)
    }

    @Test fun sleeveScansAndSmallImagesKeepWhatIsStated() = syntheticTest {
        val found = discover(2) as OnlineAlbumArtworkDiscovery.Found
        val (sleeve, small, untyped) = found.candidates
        assertEquals(OnlineAlbumArtworkKind.FRONT_AND_BACK, sleeve.kind)
        assertTrue(sleeve.hasMultipleTypes)
        assertEquals(CoverArtSize.SMALL, small.largestSize)
        assertEquals(OnlineAlbumArtworkKind.UNKNOWN, untyped.kind)
        assertEquals(mapOf(OnlineAlbumArtworkWithholding.NO_SUPPORTED_SIZE to 1), found.withheld)
    }

    @Test fun releasesWithoutUsableArtworkAreReported() = syntheticTest {
        val reasons = listOf(3, 4, 6, 7, 8).map { (discover(it) as OnlineAlbumArtworkDiscovery.Unavailable).reason }
        assertEquals(
            listOf(
                OnlineAlbumArtworkUnavailability.NO_ARTWORK,
                OnlineAlbumArtworkUnavailability.NOTHING_OFFERED,
                OnlineAlbumArtworkUnavailability.ARTWORK_WITHDRAWN,
                OnlineAlbumArtworkUnavailability.RELEASE_REPLACED,
                OnlineAlbumArtworkUnavailability.RELEASE_NOT_FOUND
            ),
            reasons
        )
    }

    @Test fun problemImagesFailTheSharedVerification() = syntheticTest {
        val results = (discover(5) as OnlineAlbumArtworkDiscovery.Found).candidates.map { acquire(it) }
        assertEquals(
            listOf(OnlineImageProblem.TYPE_MISMATCH, OnlineImageProblem.MALFORMED, OnlineImageProblem.UNSAFE_DIMENSIONS),
            results.take(3).map { (it as CoverArtDownloadResult.Rejected).problem }
        )
        assertSame(CoverArtDownloadResult.NotFound, results.last())
        assertEquals(0, manager.staging().stagedCount)
    }

    @Test fun savedSyntheticArtworkCanNeverPassForARealRelease() {
        val made = SavedAlbumArtworkProvenanceFixtures.synthetic().copy(
            sourceId = source.origin.sourceId,
            musicBrainzReleaseId = source.releaseId(2).value,
            imageId = source.imageId(2, 1).value
        )
        assertTrue(made.isSynthetic)
        assertNull(made.catalogReference)
        assertThrows(IllegalArgumentException::class.java) {
            made.copy(sourceId = SavedAlbumArtworkProvenance.SOURCE_MUSICBRAINZ_COVER_ART)
        }
        assertTrue("Debug builds restore it from backups", SyntheticArtworkPolicy.RESTORES_SYNTHETIC)
    }

    @Test fun everyVerifiedSyntheticImageCanBeRecordedWhenSaved() = syntheticTest {
        listOf(1, 2).forEach { release ->
            (discover(release) as OnlineAlbumArtworkDiscovery.Found).candidates.forEach { candidate ->
                val download = (acquire(candidate) as CoverArtDownloadResult.Downloaded).download
                val preview = OnlineAlbumArtworkPreview(download, candidate, acquiredAtEpochMillis = 1L)
                val provenance = OnlineAlbumArtworkProvenance.of(preview)
                assertEquals(source.releaseId(release).value to candidate.id.value, provenance?.run { musicBrainzReleaseId to imageId })
                assertEquals(true to candidate.types, provenance?.run { isSynthetic to reportedTypes })
                preview.release()
            }
        }
        assertEquals(0, manager.staging().stagedCount)
    }

    @Test fun otherFeaturesOperationsAreRefused() =
        onlineClientTest(folder.root, record = consented(setOf(OnlineFeature.ARTIST_PICTURES))) { env ->
            val result = env.start(OnlineFeature.ARTIST_PICTURES) {
                source.searchReleases(this, MusicBrainzReleaseSearchQuery("Synthetic Album"))
            }.await()
            assertTrue(result is OnlineOperationResult.Failed)
        }

    @Test fun syntheticCoversAreDeterministicAndDistinct() {
        val images = SyntheticAlbumArtworkImages
        val front = images.cover(250, 250, seed = 1, back = false)
        assertArrayEquals(front, images.cover(250, 250, seed = 1, back = false))
        assertFalse(front.contentEquals(images.cover(250, 250, seed = 1, back = true)))
        assertFalse(front.contentEquals(images.cover(250, 250, seed = 2, back = false)))
    }
}
