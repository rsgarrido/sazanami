package io.github.rsgarrido.sazanami.online.wikimedia

import io.github.rsgarrido.sazanami.online.FakeOnlineHttpExchange
import io.github.rsgarrido.sazanami.online.OnlineByteArrayReader
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.completed
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.json
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.text
import io.github.rsgarrido.sazanami.online.OnlineFailureReason
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineHttpResult
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineUserAgent
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogRequest
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.catalog.WikidataEntityId
import io.github.rsgarrido.sazanami.online.onlineClientTest
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.FILE
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.OTHER_FILE
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.THUMBNAIL
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.claims
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.error
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.imageInfo
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.page
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.statement
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WikimediaClientTest {
    @get:Rule val folder = TemporaryFolder()

    private val provider = WikimediaProvider.descriptor
    private val entity = WikidataEntityId.parse("Q42")!!
    private val file = CommonsFileName.parse(FILE)!!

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

    @Test fun imageFilesComeFromWikidataWithInvalidNamesLeftOut() = onlineClientTest(folder.root) { env ->
        env.respond(json(claims(statement(FILE, rank = "preferred"), statement("Not an image.pdf"), statement(OTHER_FILE))))
        val files = found(env.start { WikimediaClient.imageFiles(this, entity) }.await())
        assertEquals(listOf(FILE, OTHER_FILE), files.files.map { it.value })
        assertEquals(1, files.skippedStatements)
        assertSame(entity, files.entity)

        val sent = env.connector.requests.single()
        assertEquals("www.wikidata.org", sent.url.host)
        assertEquals("/w/api.php", URI(sent.url.toString()).rawPath)
        assertEquals(OnlineUserAgent.DEFAULT, sent.headers["User-Agent"])
    }

    @Test fun anUnknownItemIsNotFound() = onlineClientTest(folder.root) { env ->
        env.respond(json(error("no-such-entity")))
        assertSame(OnlineCatalogResult.NotFound, completed(env.start { WikimediaClient.imageFiles(this, entity) }.await()))
        assertNull(env.throttle.cooldownRemaining(provider))
    }

    @Test fun otherApiErrorsAreUnsupported() = onlineClientTest(folder.root) { env ->
        env.respond(json(error("internal_api_error_DBQueryError")))
        assertEquals(
            OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE,
            failure(env.start { WikimediaClient.imageFiles(this, entity) }.await()).reason
        )
    }

    @Test fun musicBrainzLinksBackAreReadFromTheItem() = onlineClientTest(folder.root) { env ->
        env.respond(
            json(
                claims(
                    statement("0b30a7c9-3d47-4f5a-a6c6-5b5c0c0e7b88", property = "P434", datatype = "external-id"),
                    statement("not-an-mbid", property = "P434", datatype = "external-id"),
                    property = "P434"
                )
            )
        )
        val artists = found(env.start { WikimediaClient.musicBrainzArtists(this, entity) }.await())
        assertEquals(listOf("0b30a7c9-3d47-4f5a-a6c6-5b5c0c0e7b88"), artists.map { it.value })
    }

    @Test fun imageInfoComesFromCommonsForTheRequestedFiles() = onlineClientTest(folder.root) { env ->
        env.respond(json(imageInfo(page())))
        val images = found(env.start { WikimediaClient.imageInfo(this, listOf(file), WikimediaThumbnailWidth.W1280) }.await())
        assertEquals(THUMBNAIL, images.images.single().thumbnail?.url)
        assertEquals("commons.wikimedia.org", env.connector.requests.single().url.host)
    }

    @Test fun anInvalidImageInfoRequestSendsNothing() = onlineClientTest(folder.root) { env ->
        val failure = failure(env.start { WikimediaClient.imageInfo(this, emptyList(), WikimediaThumbnailWidth.W500) }.await())
        assertEquals(OnlineCatalogFailureReason.INVALID_REQUEST, failure.reason)
        assertTrue(env.connector.requests.isEmpty())
    }

    @Test fun requestsAreSequentialAcrossWikidataAndCommons() = onlineClientTest(folder.root) { env ->
        env.respond(json(claims(statement(FILE))), json(imageInfo(page())))
        found(env.start { WikimediaClient.imageFiles(this, entity) }.await())

        val second = env.start { WikimediaClient.imageInfo(this, listOf(file), WikimediaThumbnailWidth.W1280) }
        env.eventually { env.clock.waiting.value == 1 }
        env.clock.advance(499L)
        assertEquals("Another host, the same pacing", 1, env.connector.requests.size)
        env.clock.advance(1L)
        found(second.await())
        assertEquals(listOf("www.wikidata.org", "commons.wikimedia.org"), env.connector.hosts)
        assertTrue(!env.overlapped.get())
    }

    @Test fun anHttp429HonorsRetryAfterAcrossAllWikimediaHosts() = onlineClientTest(folder.root) { env ->
        env.respond(text(429, headers = mapOf("Retry-After" to "3")), json(imageInfo(page())))
        val limited = failure(env.start { WikimediaClient.imageFiles(this, entity) }.await())
        assertEquals(OnlineCatalogFailureReason.RATE_LIMITED, limited.reason)
        assertEquals(3_000L, limited.retryAfter?.delayMillis)
        // Retry-After plus jitter (0.5 of up to 30%); nothing was retried.
        assertEquals(3_450L, env.throttle.cooldownRemaining(provider))
        assertEquals(1, env.connector.requests.size)

        // A request to Commons waits out the cooldown Wikidata asked for.
        val next = env.start { WikimediaClient.imageInfo(this, listOf(file), WikimediaThumbnailWidth.W1280) }
        env.eventually { env.clock.waiting.value == 1 }
        env.clock.advance(3_449L)
        assertEquals(1, env.connector.requests.size)
        env.clock.advance(1L)
        found(next.await())
    }

    @Test fun aRateLimitInsideTheResponseBodyIsHonoredToo() = onlineClientTest(folder.root) { env ->
        env.respond(json(error("ratelimited"), headers = mapOf("Retry-After" to "7")), json(claims()))
        val limited = failure(env.start { WikimediaClient.imageFiles(this, entity) }.await())
        assertEquals(OnlineCatalogFailureReason.RATE_LIMITED, limited.reason)
        assertEquals(7_000L, limited.retryAfter?.delayMillis)
        assertEquals(8_050L, env.throttle.cooldownRemaining(provider))
        assertEquals("Nothing is retried", 1, env.connector.requests.size)

        val next = env.start { WikimediaClient.imageFiles(this, entity) }
        env.eventually { env.clock.waiting.value == 1 }
        env.clock.advance(8_049L)
        assertEquals(1, env.connector.requests.size)
        env.clock.advance(1L)
        assertTrue(found(next.await()).files.isEmpty())
    }

    @Test fun aBodyRateLimitWithoutRetryAfterWaitsAtLeastFiveSeconds() = onlineClientTest(folder.root) { env ->
        env.respond(json(error("ratelimited")))
        val limited = failure(env.start { WikimediaClient.imageFiles(this, entity) }.await())
        assertEquals(5_000L, limited.retryAfter?.delayMillis)
        assertEquals(5_750L, env.throttle.cooldownRemaining(provider))
    }

    @Test fun aServerOverloadIsTemporaryAndDefersLaterRequests() = onlineClientTest(folder.root) { env ->
        env.respond(text(503))
        val failure = failure(env.start { WikimediaClient.imageFiles(this, entity) }.await())
        assertEquals(OnlineCatalogFailureReason.PROVIDER_UNAVAILABLE, failure.reason)
        assertEquals(5_750L, env.throttle.cooldownRemaining(provider))
    }

    @Test fun redirectsLeavingTheApiOrMediaPathsAreRejected() = onlineClientTest(folder.root) { env ->
        env.respond(text(302, headers = mapOf("Location" to "https://commons.wikimedia.org/wiki/Special:Random")))
        val failure = failure(env.start { WikimediaClient.imageInfo(this, listOf(file), WikimediaThumbnailWidth.W1280) }.await())
        assertEquals(OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE, failure.reason)
        assertEquals(1, env.connector.requests.size)
    }

    @Test fun thumbnailDownloadsAcceptOnlyBoundedRasterImages() = onlineClientTest(folder.root) { env ->
        val thumbnail = CommonsThumbnail(THUMBNAIL, 1280, 960)
        val download = (WikimediaRequests.thumbnail(OnlineFeature.ARTIST_PICTURES, thumbnail) as OnlineCatalogRequest.Valid).request
        env.respond(
            { FakeOnlineHttpExchange(headers = mapOf("Content-Type" to "image/jpeg"), body = byteArrayOf(1, 2, 3)) },
            { FakeOnlineHttpExchange(headers = mapOf("Content-Type" to "text/html"), body = "<html>".toByteArray()) },
            {
                FakeOnlineHttpExchange(
                    headers = mapOf("Content-Type" to "image/png", "Content-Length" to (WikimediaProvider.MAX_THUMBNAIL_BYTES + 1).toString())
                )
            }
        )
        val accepted = completed(env.start { request(provider, download, OnlineByteArrayReader) }.await())
        assertTrue(accepted is OnlineHttpResult.Success)
        assertEquals("upload.wikimedia.org", (accepted as OnlineHttpResult.Success).host)

        env.clock.advance(1_000L)
        val html = completed(env.start { request(provider, download, OnlineByteArrayReader) }.await())
        assertEquals(OnlineFailureReason.UNEXPECTED_CONTENT_TYPE, (html as OnlineHttpResult.Failure).reason)

        env.clock.advance(1_000L)
        val oversized = completed(env.start { request(provider, download, OnlineByteArrayReader) }.await())
        assertEquals(OnlineFailureReason.RESPONSE_TOO_LARGE, (oversized as OnlineHttpResult.Failure).reason)
    }
}
