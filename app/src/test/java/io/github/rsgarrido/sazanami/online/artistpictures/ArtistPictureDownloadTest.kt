package io.github.rsgarrido.sazanami.online.artistpictures

import io.github.rsgarrido.sazanami.online.FakeOnlineHttpExchange
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.completed
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.text
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.ARTIST
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.ENTITY
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.file
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.info
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.png
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.onlineClientTest
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsImageInfo
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArtistPictureDownloadTest {
    @get:Rule val folder = TemporaryFolder()

    private val source = MusicBrainzWikimediaArtistPictureSource
    private val retrievedAt = 1_766_188_800_000L

    private fun option(info: CommonsImageInfo = info(file("Synthetic portrait.jpg"))): ArtistPictureOption {
        val decision = ArtistPictureEligibility.evaluate(source.sourceId, ARTIST, ENTITY, info)
        return (decision as ArtistPictureEligibility.Decision.Eligible).option
    }

    private fun image(bytes: ByteArray, type: String = "image/png", headers: Map<String, String> = emptyMap()) =
        { FakeOnlineHttpExchange(headers = mapOf("Content-Type" to type) + headers, body = bytes) }

    private suspend fun OnlineClientTestEnvironment.download(option: ArtistPictureOption = option()): ArtistPictureDownloadResult =
        completed(start { ArtistPictureDownloader.download(source, this, option, nowEpochMillis = { retrievedAt }) }.await())

    private fun OnlineClientTestEnvironment.stagedCount() = manager.staging().stagedCount

    @Test fun aVerifiedThumbnailStaysStagedWithItsRetrieval() = onlineClientTest(folder.root) { env ->
        val bytes = png(1280, 960)
        env.respond(image(bytes))
        val result = env.download()
        assertTrue("Expected a download, got $result", result is ArtistPictureDownloadResult.Downloaded)
        val download = (result as ArtistPictureDownloadResult.Downloaded).download

        val sent = env.connector.requests.single()
        assertEquals("upload.wikimedia.org", sent.url.host)
        assertEquals("image/jpeg, image/png, image/webp", sent.headers["Accept"])

        assertTrue(download.isAvailable)
        assertEquals(bytes.size.toLong(), download.image.sizeBytes)
        assertEquals(ArtistPictureImageFormat.PNG, download.image.format)
        val retrieval = download.provenance.retrieval!!
        assertEquals(retrievedAt, retrieval.retrievedAtEpochMillis)
        assertEquals(WikimediaProvider.ID, retrieval.providerId)
        assertEquals(1280, retrieval.requestedWidth)
        assertEquals(download.image.sha256, retrieval.image.sha256)
        // A 4000 × 3000 JPEG original arrived as a 1280 × 960 PNG rendering.
        assertEquals(
            listOf(ArtistPictureTransformation.SCALED_BY_PROVIDER, ArtistPictureTransformation.CONVERTED_BY_PROVIDER),
            download.provenance.transformations
        )
        assertEquals("CC BY-SA 4.0", download.provenance.license.shortName)

        assertEquals(1, env.stagedCount())
        download.release()
        assertFalse(download.isAvailable)
        assertEquals(0, env.stagedCount())
    }

    @Test fun anUnchangedOriginalRecordsNoProviderTransformation() = onlineClientTest(folder.root) { env ->
        env.respond(image(png(1280, 960)))
        val unchanged = option(info(file("Small.png"), mediaType = "image/png", width = 1280, height = 960))
        val download = (env.download(unchanged) as ArtistPictureDownloadResult.Downloaded).download
        assertTrue(download.provenance.transformations.isEmpty())
        download.release()
    }

    @Test fun bytesThatAreNotTheDeclaredImageAreDiscarded() = onlineClientTest(folder.root) { env ->
        val png = png(1280, 960)
        env.respond(
            image(png, type = "image/jpeg"),
            image(png.copyOf(png.size - 12)),
            image(png(1000, 1000)),
            image(png(20_000, 20_000)),
            image(png(1280, 960, animated = true))
        )
        val expected = listOf(
            ArtistPictureImageProblem.TYPE_MISMATCH,
            ArtistPictureImageProblem.MALFORMED,
            ArtistPictureImageProblem.DIMENSIONS_MISMATCH,
            ArtistPictureImageProblem.UNSAFE_DIMENSIONS,
            ArtistPictureImageProblem.ANIMATED
        )
        expected.forEach { problem ->
            val result = env.download()
            assertTrue("Expected $problem, got $result", result is ArtistPictureDownloadResult.Rejected)
            assertEquals(problem, (result as ArtistPictureDownloadResult.Rejected).problem)
            assertEquals("Rejected files are deleted at once", 0, env.stagedCount())
            env.clock.advance(1_000L)
        }
    }

    @Test fun roundingDifferencesInTheRenderedSizeAreTolerated() = onlineClientTest(folder.root) { env ->
        env.respond(image(png(1281, 959)))
        val result = env.download()
        assertTrue(result is ArtistPictureDownloadResult.Downloaded)
        (result as ArtistPictureDownloadResult.Downloaded).download.release()
    }

    @Test fun theTransportRefusesWhatIsNotAnAcceptableImageResponse() = onlineClientTest(folder.root) { env ->
        env.respond(
            text(200, "<html>Not an image</html>"),
            image(ByteArray(16), headers = mapOf("Content-Length" to (WikimediaProvider.MAX_THUMBNAIL_BYTES + 1).toString())),
            text(404)
        )
        repeat(2) {
            val result = env.download()
            assertEquals(OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE, (result as ArtistPictureDownloadResult.Failed).failure.reason)
            env.clock.advance(1_000L)
        }
        assertSame404(env.download())
        assertEquals(0, env.stagedCount())
    }

    private fun assertSame404(result: ArtistPictureDownloadResult) =
        assertTrue("Expected NotFound, got $result", result === ArtistPictureDownloadResult.NotFound)

    @Test fun aDownloadIsDeletedWhenItsOperationFails() = onlineClientTest(folder.root) { env ->
        env.respond(image(png(1280, 960)))
        val result = env.start {
            val downloaded = ArtistPictureDownloader.download(source, this, option())
            assertTrue(downloaded is ArtistPictureDownloadResult.Downloaded)
            error("A later step failed")
        }.await()
        assertTrue(result is OnlineOperationResult.Failed)
        assertEquals(0, env.stagedCount())
    }

    @Test fun downloadsRunOnlyInArtistPictureOperationsForTheirOwnSource() =
        onlineClientTest(folder.root, record = consented(setOf(OnlineFeature.LYRICS, OnlineFeature.ARTIST_PICTURES))) { env ->
            val lyrics = env.start(OnlineFeature.LYRICS) { ArtistPictureDownloader.download(source, this, option()) }.await()
            assertTrue(lyrics is OnlineOperationResult.Failed)
            val foreign = env.start { ArtistPictureDownloader.download(FakeArtistPictureSource(sourceId = "other"), this, option()) }.await()
            assertTrue(foreign is OnlineOperationResult.Failed)
            assertTrue(env.connector.requests.isEmpty())
        }

    @Test fun locallyStagedBytesFollowTheSameLifecycle() = onlineClientTest(folder.root) { env ->
        val failed = env.start {
            assertTrue(stageLocal(png(16, 16), "image/png")!!.isAvailable)
            error("Discarded")
        }.await()
        assertTrue(failed is OnlineOperationResult.Failed)
        assertEquals(0, env.stagedCount())

        val kept = completed(env.start { stageLocal(png(16, 16), "image/png")!! }.await())
        assertTrue(kept.isAvailable)
        assertEquals("image/png", kept.mediaType)
        kept.release()
        assertEquals(0, env.stagedCount())
        assertTrue("Nothing was sent", env.connector.requests.isEmpty())
    }
}
