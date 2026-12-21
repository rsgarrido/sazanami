package io.github.rsgarrido.sazanami.online.coverart

import io.github.rsgarrido.sazanami.online.EndlessInputStream
import io.github.rsgarrido.sazanami.online.FakeOnlineHttpExchange
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.completed
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.json
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.text
import io.github.rsgarrido.sazanami.online.OnlineDownloadStaging
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineTransportConfig
import io.github.rsgarrido.sazanami.online.OnlineUserAgent
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.jpeg
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.png
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.IMAGE
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.ITEM
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.OTHER_RELEASE
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.RELEASE
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.RELEASE_ID
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.STORED_LISTING
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.image
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.listedImage
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.listing
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.olderStoredImage
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.storedImage
import io.github.rsgarrido.sazanami.online.images.OnlineImageFormat
import io.github.rsgarrido.sazanami.online.images.OnlineImageProblem
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzClient
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchQuery
import io.github.rsgarrido.sazanami.online.onlineClientTest
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Listings and downloads through the real manager, throttle, transport and staging; no network. */
class CoverArtArchiveClientTest {
    @get:Rule val folder = TemporaryFolder()

    private val album = OnlineFeature.ALBUM_ARTWORK
    private val consent = consented(setOf(album))

    private fun redirect(location: String, status: Int = 307) = text(status, headers = mapOf("Location" to location))

    private fun picture(bytes: ByteArray = jpeg(1200, 1180), type: String = "image/jpeg") =
        { FakeOnlineHttpExchange(headers = mapOf("Content-Type" to type), body = bytes) }

    private suspend fun OnlineClientTestEnvironment.list() =
        start(album) { CoverArtArchiveClient.listArtwork(this, RELEASE_ID) }.await()

    private suspend fun OnlineClientTestEnvironment.download(
        image: CoverArtImage = listedImage(),
        size: CoverArtSize = CoverArtSize.LARGE
    ): CoverArtDownloadResult = completed(start(album) { CoverArtDownloader.download(this, image, size) }.await())

    private fun failure(result: OnlineOperationResult<OnlineCatalogResult<CoverArtListing>>): OnlineCatalogFailure {
        val value = completed(result)
        assertTrue("Expected a failure, got $value", value is OnlineCatalogResult.Failed)
        return (value as OnlineCatalogResult.Failed).failure
    }

    private fun failure(result: CoverArtDownloadResult): OnlineCatalogFailure {
        assertTrue("Expected a failure, got $result", result is CoverArtDownloadResult.Failed)
        return (result as CoverArtDownloadResult.Failed).failure
    }

    private fun stagedFiles(): List<File> =
        File(folder.root, OnlineDownloadStaging.DIRECTORY_NAME).listFiles().orEmpty().toList()

    // --- Listings and downloads --------------------------------------------------------------

    @Test fun aListingFollowsItsRedirectAndDownloadsNothing() = onlineClientTest(folder.root, record = consent) { env ->
        env.respond(redirect(STORED_LISTING), json(listing(image())))
        val value = completed(env.list())
        assertTrue("Expected a listing, got $value", value is OnlineCatalogResult.Found)
        assertEquals(IMAGE, (value as OnlineCatalogResult.Found).value.images.single().id.value)

        assertEquals(
            listOf("https://coverartarchive.org/release/$RELEASE", STORED_LISTING),
            env.connector.requests.map { it.url.toString() }
        )
        // Both hosts receive only the app's identity: no cookies, credentials or referrer.
        env.connector.requests.forEach { sent ->
            assertEquals(mapOf("User-Agent" to OnlineUserAgent.DEFAULT, "Accept" to "application/json"), sent.headers)
        }
        assertTrue(env.connector.exchanges.all { it.closed })
        assertFalse("A redirect's body is never read", env.connector.exchanges.first().bodyRequested)
    }

    @Test fun aVerifiedImageStaysStagedUntilReleased() = onlineClientTest(folder.root, record = consent) { env ->
        val bytes = jpeg(1200, 1180)
        env.respond(redirect(storedImage()), picture(bytes))
        val result = env.download()
        assertTrue("Expected a download, got $result", result is CoverArtDownloadResult.Downloaded)
        val download = (result as CoverArtDownloadResult.Downloaded).download
        assertEquals(
            listOf("https://coverartarchive.org/release/$RELEASE/$IMAGE-1200", storedImage()),
            env.connector.requests.map { it.url.toString() }
        )
        assertEquals(OnlineImageFormat.JPEG, download.image.format)
        assertEquals(1200 to 1180, download.image.width to download.image.height)
        assertEquals(bytes.size.toLong(), download.image.sizeBytes)
        assertEquals(CoverArtSize.LARGE, download.requestedSize)
        assertTrue(download.isAvailable)
        assertEquals(1, stagedFiles().size)
        download.release()
        assertFalse(download.isAvailable)
        assertTrue(stagedFiles().isEmpty())
    }

    @Test fun bothDocumentedAndOlderFileNamesAreFollowed() = onlineClientTest(folder.root, record = consent) { env ->
        CoverArtSize.entries.flatMap { size -> listOf(size to storedImage(size.pixels), size to olderStoredImage(size.pixels)) }
            .forEach { (size, stored) ->
                env.respond(redirect(stored), picture(jpeg(size.pixels, size.pixels)))
                val result = env.download(size = size)
                assertTrue("Expected a download from $stored, got $result", result is CoverArtDownloadResult.Downloaded)
                assertEquals(stored, env.connector.requests.last().url.toString())
                (result as CoverArtDownloadResult.Downloaded).download.release()
                env.clock.advance(1_000L)
            }
    }

    @Test fun originalsAreNeverConnected() = onlineClientTest(folder.root, record = consent) { env ->
        env.respond(redirect("$ITEM/mbid-$RELEASE-$IMAGE.jpg"))
        assertEquals(OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE, failure(env.download()).reason)
        assertEquals(listOf("coverartarchive.org"), env.connector.hosts)
        assertTrue(stagedFiles().isEmpty())
    }

    @Test fun unlistedSizesSendNothing() = onlineClientTest(folder.root, record = consent) { env ->
        listOf(emptySet(), setOf(CoverArtSize.SMALL, CoverArtSize.MEDIUM)).forEach { sizes ->
            assertEquals(OnlineCatalogFailureReason.INVALID_REQUEST, failure(env.download(listedImage(sizes))).reason)
        }
        assertTrue(env.connector.requests.isEmpty())
    }

    @Test fun missingArtworkIsNotFoundAndNothingElseIsTried() = onlineClientTest(folder.root, record = consent) { env ->
        env.respond(text(404), redirect(STORED_LISTING), text(404), text(404))
        assertSame(OnlineCatalogResult.NotFound, completed(env.list()))
        assertEquals(1, env.connector.requests.size)
        env.clock.advance(1_000L)
        assertSame(OnlineCatalogResult.NotFound, completed(env.list()))
        env.clock.advance(1_000L)
        assertSame(CoverArtDownloadResult.NotFound, env.download())
        assertEquals(4, env.connector.requests.size)
    }

    @Test fun malformedOversizedAndForeignListingsAreFailures() = onlineClientTest(folder.root, record = consent) { env ->
        env.respond(
            json("{\"images\":"),
            json(listing(image(), release = "\"https://musicbrainz.org/release/$OTHER_RELEASE\"")),
            text(200, "<html></html>"),
            { FakeOnlineHttpExchange(headers = mapOf("Content-Type" to "application/json"), bodyStream = { EndlessInputStream() }) }
        )
        listOf(
            OnlineCatalogFailureReason.MALFORMED_RESPONSE,
            OnlineCatalogFailureReason.MALFORMED_RESPONSE,
            OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE,
            OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE
        ).forEach { expected ->
            assertEquals(expected, failure(env.list()).reason)
            env.clock.advance(1_000L)
        }
    }

    @Test fun unacceptableImagesAreDeletedAtOnce() = onlineClientTest(folder.root, record = consent) { env ->
        env.respond(
            picture(png(100, 100)),
            picture(jpeg(100, 100, endOfImage = false)),
            picture(jpeg(9_000, 100)),
            picture("<html></html>".toByteArray())
        )
        listOf(
            OnlineImageProblem.TYPE_MISMATCH,
            OnlineImageProblem.MALFORMED,
            OnlineImageProblem.UNSAFE_DIMENSIONS,
            OnlineImageProblem.UNSUPPORTED_FORMAT
        ).forEach { problem ->
            val result = env.download()
            assertTrue("Expected $problem, got $result", result is CoverArtDownloadResult.Rejected)
            assertEquals(problem, (result as CoverArtDownloadResult.Rejected).problem)
            assertTrue(stagedFiles().isEmpty())
            env.clock.advance(1_000L)
        }
    }

    @Test fun oversizedAndUndocumentedImageTypesAreRefusedByTheTransport() = onlineClientTest(folder.root, record = consent) { env ->
        env.respond(
            { FakeOnlineHttpExchange(headers = mapOf("Content-Type" to "image/jpeg"), bodyStream = { EndlessInputStream() }) },
            picture(png(100, 100), type = "image/png"),
            picture(ByteArray(16), type = "application/pdf")
        )
        repeat(3) {
            assertEquals(OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE, failure(env.download()).reason)
            assertTrue(stagedFiles().isEmpty())
            env.clock.advance(1_000L)
        }
    }

    // --- Redirects ---------------------------------------------------------------------------

    @Test fun refusedRedirectsAreNeverConnected() = onlineClientTest(folder.root, record = consent) { env ->
        listOf(
            storedImage(500),
            olderStoredImage(500),
            STORED_LISTING,
            storedImage().replace("https:", "http:"),
            "https://archive.org.example.net/download/mbid-$RELEASE/index.json",
            "https://archive.org/download/mbid-$OTHER_RELEASE/mbid-$OTHER_RELEASE-$IMAGE-1200.jpg",
            "https://archive.org/download/mbid-$OTHER_RELEASE/mbid-$OTHER_RELEASE-${IMAGE}_thumb1200.jpg"
        ).forEachIndexed { index, location ->
            env.respond(redirect(location))
            assertEquals(OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE, failure(env.download()).reason)
            assertEquals("Connected to $location", index + 1, env.connector.requests.size)
            env.clock.advance(1_000L)
        }
        env.respond(redirect("https://archive.org/download/mbid-$OTHER_RELEASE/index.json"))
        assertEquals(OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE, failure(env.list()).reason)
        assertEquals(setOf("coverartarchive.org"), env.connector.hosts.toSet())
    }

    @Test fun undocumentedStorageHostsAreRefusedAfterTheArchive() = onlineClientTest(folder.root, record = consent) { env ->
        env.respond(
            redirect(storedImage()),
            redirect("https://ia800100.us.archive.org/1/items/mbid-$RELEASE/mbid-$RELEASE-$IMAGE-1200.jpg", status = 302)
        )
        assertEquals(OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE, failure(env.download()).reason)
        assertEquals(listOf("coverartarchive.org", "archive.org"), env.connector.hosts)
        assertTrue(stagedFiles().isEmpty())
    }

    @Test fun redirectLoopsEndTheRequest() = onlineClientTest(folder.root, record = consent) { env ->
        env.respond(redirect(STORED_LISTING), redirect(STORED_LISTING))
        assertEquals(OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE, failure(env.list()).reason)
        assertEquals(2, env.connector.requests.size)
        env.clock.advance(1_000L)
        env.respond(redirect(STORED_LISTING), redirect("https://coverartarchive.org/release/$RELEASE"))
        assertEquals(OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE, failure(env.list()).reason)
        assertEquals(4, env.connector.requests.size)
    }

    @Test fun redirectDepthIsBounded() = onlineClientTest(folder.root, record = consent) { env ->
        val limit = OnlineTransportConfig().maxRedirects
        // The same endpoint with an ever-changing query is not a loop, but still ends.
        repeat(limit + 1) { env.respond(redirect("https://coverartarchive.org/release/$RELEASE?n=$it")) }
        assertEquals(OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE, failure(env.list()).reason)
        assertEquals(limit + 1, env.connector.requests.size)
    }

    // --- Authorization, cancellation and cleanup -----------------------------------------------

    @Test fun onlyAlbumArtworkConsentAllowsRequests() =
        onlineClientTest(folder.root, record = consented(setOf(OnlineFeature.ARTIST_PICTURES, OnlineFeature.LYRICS))) { env ->
            assertSame(OnlineOperationResult.NotAuthorized, env.list())
            listOf(OnlineFeature.ARTIST_PICTURES, OnlineFeature.LYRICS).forEach { other ->
                val listing = env.start(other) { CoverArtArchiveClient.listArtwork(this, RELEASE_ID) }.await()
                val download = env.start(other) { CoverArtDownloader.download(this, listedImage(), CoverArtSize.SMALL) }.await()
                assertTrue(listing is OnlineOperationResult.Failed)
                assertTrue(download is OnlineOperationResult.Failed)
            }
            assertTrue(env.connector.requests.isEmpty())
        }

    @Test fun revocationBetweenHopsStopsBeforeTheArchive() = onlineClientTest(folder.root, record = consent) { env ->
        val first = FakeOnlineHttpExchange(
            statusCode = 307,
            headers = mapOf("Location" to STORED_LISTING),
            // The first hop has answered with its redirect.
            onHeader = { name -> if (name == "Location") runBlocking { env.policy.setFeatureEnabled(album, false) } }
        )
        env.respond({ first }, json(listing(image())))
        assertSame(OnlineOperationResult.NotAuthorized, env.list())
        assertTrue("The first hop must have connected", first.connected && first.requested)
        assertEquals("The second hop must not be prepared", listOf("coverartarchive.org"), env.connector.hosts)
        assertTrue(first.closed)
    }

    @Test fun cancellationDuringTheSecondHopAbortsItAndKeepsNothing() = onlineClientTest(folder.root, record = consent) { env ->
        val archive = FakeOnlineHttpExchange(blockConnect = true)
        env.respond(redirect(storedImage()), { archive })
        val operation = env.start(album) { CoverArtDownloader.download(this, listedImage(), CoverArtSize.LARGE) }
        env.eventually { archive.blocked.count == 0L }
        operation.cancel()
        assertSame(OnlineOperationResult.Cancelled, operation.await())
        env.eventually { archive.cancelled && archive.closed }
        assertTrue(stagedFiles().isEmpty())
    }

    @Test fun revocationDuringADownloadDeletesThePartialFile() = onlineClientTest(folder.root, record = consent) { env ->
        val archive = FakeOnlineHttpExchange(
            headers = mapOf("Content-Type" to "image/jpeg"),
            body = jpeg(1200, 1180),
            blockBodyAfter = 100
        )
        env.respond(redirect(storedImage()), { archive })
        val operation = env.start(album) { CoverArtDownloader.download(this, listedImage(), CoverArtSize.LARGE) }
        env.eventually { archive.blocked.count == 0L }
        assertEquals("A partial file exists while downloading", 1, stagedFiles().size)
        env.policy.setFeatureEnabled(album, false)
        assertSame(OnlineOperationResult.NotAuthorized, operation.await())
        env.eventually { stagedFiles().isEmpty() }
    }

    @Test fun aLaterFailureInTheOperationDeletesItsDownload() = onlineClientTest(folder.root, record = consent) { env ->
        env.respond(redirect(storedImage()), picture())
        val result = env.start(album) {
            assertTrue(CoverArtDownloader.download(this, listedImage(), CoverArtSize.LARGE) is CoverArtDownloadResult.Downloaded)
            error("A later step failed")
        }.await()
        assertTrue(result is OnlineOperationResult.Failed)
        assertTrue(stagedFiles().isEmpty())
    }

    @Test fun aKeptDownloadDoesNotOutliveItsAuthorization() = onlineClientTest(folder.root, record = consent) { env ->
        env.respond(redirect(storedImage()), picture())
        val download = (env.download() as CoverArtDownloadResult.Downloaded).download
        env.policy.setFeatureEnabled(album, false)
        env.manager.staging().cleanup()
        assertFalse(download.isAvailable)
        assertTrue(stagedFiles().isEmpty())
    }

    // --- Pacing ------------------------------------------------------------------------------

    @Test fun requestsAreSequentialAndAtLeastOneSecondApart() = onlineClientTest(folder.root, record = consent) { env ->
        env.respond(redirect(STORED_LISTING), json(listing(image())), redirect(storedImage()), picture())
        completed(env.list())
        val second = env.start(album) { CoverArtDownloader.download(this, listedImage(), CoverArtSize.LARGE) }
        env.eventually { env.clock.waiting.value == 1 }
        env.clock.advance(999L)
        assertEquals(2, env.connector.requests.size)
        env.clock.advance(1L)
        (completed(second.await()) as CoverArtDownloadResult.Downloaded).download.release()
        assertEquals(4, env.connector.requests.size)
        assertFalse(env.overlapped.get())
    }

    @Test fun aRateLimitFromEitherHostDefersLaterRequestsWithoutRetrying() = onlineClientTest(folder.root, record = consent) { env ->
        env.respond(redirect(STORED_LISTING), text(503, headers = mapOf("Retry-After" to "60")))
        val limited = failure(env.list())
        assertEquals(OnlineCatalogFailureReason.RATE_LIMITED, limited.reason)
        assertEquals(60_000L, limited.retryAfter?.delayMillis)
        val refused = failure(env.list())
        assertEquals(OnlineCatalogFailureReason.PROVIDER_COOLDOWN, refused.reason)
        assertEquals("Nothing is retried", 2, env.connector.requests.size)
    }

    @Test fun musicBrainzIsPacedSeparately() = onlineClientTest(folder.root, record = consent) { env ->
        env.respond(text(503, headers = mapOf("Retry-After" to "60")), json(MusicBrainzReleaseFixtures.search()))
        assertEquals(OnlineCatalogFailureReason.RATE_LIMITED, failure(env.list()).reason)
        // Neither the interval nor the cooldown of one provider holds back the other.
        val search = env.start(album) { MusicBrainzClient.searchReleases(this, MusicBrainzReleaseSearchQuery("Synthetic Tides")) }
        assertTrue(completed(search.await()) is OnlineCatalogResult.Found)
        assertEquals(listOf("coverartarchive.org", "musicbrainz.org"), env.connector.hosts)
        assertTrue("The item address was never needed", env.connector.requests.none { it.url.toString().startsWith(ITEM) })
    }
}
