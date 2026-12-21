package io.github.rsgarrido.sazanami.online.artistpictures

import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.completed
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.ARTIST
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.ENTITY
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.OTHER_ARTIST
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.OTHER_ENTITY
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.details
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.file
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.info
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.metadata
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.onlineClientTest
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaThumbnailWidth
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaUrls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArtistPictureDiscoveryTest {
    @get:Rule val folder = TemporaryFolder()

    private val source = FakeArtistPictureSource()

    private suspend fun OnlineClientTestEnvironment.discover(): ArtistPictureDiscovery {
        val result = completed(start { ArtistPictureDiscoverer.discover(source, this, ARTIST) }.await())
        assertTrue("Expected a discovery, got $result", result is OnlineCatalogResult.Found)
        return (result as OnlineCatalogResult.Found).value
    }

    @Test fun eligiblePicturesAreOfferedWithTheirProvenance() = onlineClientTest(folder.root) { env ->
        val files = source.statesFiles("Synthetic portrait.jpg", "Synthetic live.png")
        source.infos = listOf(
            info(files[0], metadata(restrictions = setOf("personality"))),
            info(files[1], metadata("CC0", null, "cc0", artist = null, attributionRequired = false), mediaType = "image/png")
        )
        val discovery = env.discover()

        assertNull(discovery.unavailability)
        assertSame(ENTITY, discovery.entity)
        assertEquals(files, discovery.options.map { it.file })
        assertEquals(listOf("details", "backlinks", "files", "info"), source.calls)
        assertEquals(listOf(files to WikimediaThumbnailWidth.W1280), source.imageInfoRequests)

        val provenance = discovery.options[0].provenance
        assertEquals(MusicBrainzWikimediaArtistPictureSource.SOURCE_ID, provenance.sourceId)
        assertEquals(ARTIST, provenance.musicBrainzArtist)
        assertEquals(ENTITY, provenance.wikidataEntity)
        assertEquals(files[0], provenance.commonsFile)
        assertEquals(WikimediaUrls.filePage(files[0]), provenance.descriptionPageUrl)
        assertEquals("CC BY-SA 4.0", provenance.license.shortName)
        assertEquals("Synthetic Photographer", provenance.author)
        assertEquals("Own work", provenance.credit)
        assertEquals("Creative Commons Attribution-Share Alike 4.0", provenance.usageTerms)
        assertTrue(provenance.attributionRequired)
        assertEquals(setOf("personality"), provenance.restrictions)
        assertEquals("image/jpeg", provenance.original.mediaType)
        assertEquals(4000 to 3000, provenance.original.width to provenance.original.height)
        assertNull("Nothing has been downloaded", provenance.retrieval)
        assertTrue(provenance.transformations.isEmpty())

        val cc0 = discovery.options[1].provenance
        assertNull(cc0.author)
        assertEquals(false, cc0.attributionRequired)
    }

    @Test fun ineligiblePicturesAreReportedWithTheirReason() = onlineClientTest(folder.root) { env ->
        val files = source.statesFiles("A.jpg", "B.jpg", "C.jpg", "D.jpg", "E.jpg")
        source.infos = listOf(
            info(files[0], metadata("CC BY-NC 4.0", null, "cc-by-nc-4.0")),
            info(files[1], metadata(artist = null)),
            info(files[2], thumbnail = null),
            info(files[3], descriptionPageUrl = null)
            // E.jpg is missing on Commons.
        )
        val discovery = env.discover()
        assertTrue(discovery.options.isEmpty())
        assertEquals(ArtistPictureUnavailability.NO_ELIGIBLE_IMAGE, discovery.unavailability)
        assertEquals(
            listOf(
                ArtistPictureRejection.LICENSE_NOT_PERMITTED,
                ArtistPictureRejection.AUTHOR_MISSING,
                ArtistPictureRejection.NO_THUMBNAIL,
                ArtistPictureRejection.SOURCE_MISSING,
                ArtistPictureRejection.FILE_MISSING
            ),
            discovery.rejected.map { it.reason }
        )
        assertEquals(files, discovery.rejected.map { it.file })
    }

    @Test fun onlyStillImagesAreOffered() = onlineClientTest(folder.root) { env ->
        val files = source.statesFiles("Clip.jpg", "Unknown.jpg")
        source.infos = listOf(info(files[0], mediaType = "video/webm"), info(files[1], mediaType = null))
        assertEquals(
            listOf(ArtistPictureRejection.UNSUPPORTED_MEDIA, ArtistPictureRejection.UNSUPPORTED_MEDIA),
            env.discover().rejected.map { it.reason }
        )
    }

    @Test fun atMostFiveStatedImagesAreConsidered() = onlineClientTest(folder.root) { env ->
        val files = source.statesFiles("1.jpg", "2.jpg", "3.jpg", "4.jpg", "5.jpg", "6.jpg", "7.jpg")
        source.infos = files.map { info(it) }
        val discovery = env.discover()
        assertEquals(ArtistPictureDiscoverer.MAX_OPTIONS, discovery.options.size)
        assertEquals(files.take(5), discovery.options.map { it.file })
        assertTrue(discovery.truncated)
        assertEquals(files.take(5), source.imageInfoRequests.single().first)
    }

    @Test fun theArtistMustHaveExactlyOneWikidataLink() = onlineClientTest(folder.root) { env ->
        source.details = OnlineCatalogResult.Found(details(ARTIST, emptyList()))
        assertEquals(ArtistPictureUnavailability.NO_WIKIDATA_LINK, env.discover().unavailability)

        source.details = OnlineCatalogResult.Found(details(ARTIST, listOf(ENTITY, OTHER_ENTITY)))
        assertEquals(ArtistPictureUnavailability.AMBIGUOUS_WIKIDATA_LINK, env.discover().unavailability)

        source.details = OnlineCatalogResult.NotFound
        assertEquals(ArtistPictureUnavailability.ARTIST_NOT_FOUND, env.discover().unavailability)
        assertEquals("Nothing else is asked", listOf("details", "details", "details"), source.calls)
    }

    @Test fun aConflictingMusicBrainzBackLinkEndsDiscovery() = onlineClientTest(folder.root) { env ->
        source.statesFiles("A.jpg")
        source.backLinks = OnlineCatalogResult.Found(listOf(OTHER_ARTIST))
        val discovery = env.discover()
        assertEquals(ArtistPictureUnavailability.CONFLICTING_MUSICBRAINZ_LINK, discovery.unavailability)
        assertNull(discovery.entity)
        assertEquals(listOf("details", "backlinks"), source.calls)
    }

    @Test fun backLinksConfirmOrAreAbsent() = onlineClientTest(folder.root) { env ->
        val files = source.statesFiles("A.jpg")
        source.infos = listOf(info(files[0]))
        source.backLinks = OnlineCatalogResult.Found(listOf(OTHER_ARTIST, ARTIST))
        assertEquals(1, env.discover().options.size)
        source.backLinks = OnlineCatalogResult.Found(emptyList())
        assertEquals(1, env.discover().options.size)
        source.backLinks = OnlineCatalogResult.NotFound
        assertEquals(ArtistPictureUnavailability.WIKIDATA_ITEM_NOT_FOUND, env.discover().unavailability)
    }

    @Test fun anItemWithoutImagesHasNothingToOffer() = onlineClientTest(folder.root) { env ->
        source.statesFiles()
        assertEquals(ArtistPictureUnavailability.NO_IMAGE_STATEMENT, env.discover().unavailability)
        assertEquals(listOf("details", "backlinks", "files"), source.calls)
    }

    @Test fun providerFailuresAreReturnedAndStopDiscovery() = onlineClientTest(folder.root) { env ->
        source.statesFiles("A.jpg")
        source.backLinks = OnlineCatalogResult.Failed(OnlineCatalogFailure(OnlineCatalogFailureReason.RATE_LIMITED))
        val result = completed(env.start { ArtistPictureDiscoverer.discover(source, this, ARTIST) }.await())
        assertEquals(OnlineCatalogFailureReason.RATE_LIMITED, (result as OnlineCatalogResult.Failed).failure.reason)
        assertEquals(listOf("details", "backlinks"), source.calls)
    }

    @Test fun discoveryRunsOnlyInArtistPictureOperations() =
        onlineClientTest(folder.root, record = consented(setOf(OnlineFeature.LYRICS, OnlineFeature.ARTIST_PICTURES))) { env ->
            val result = env.start(OnlineFeature.LYRICS) { ArtistPictureDiscoverer.discover(source, this, ARTIST) }.await()
            assertTrue(result is OnlineOperationResult.Failed)
            assertTrue(source.calls.isEmpty())
            assertTrue(file("A.jpg").value.isNotEmpty())
        }
}
