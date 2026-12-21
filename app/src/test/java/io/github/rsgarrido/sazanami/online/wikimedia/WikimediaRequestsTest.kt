package io.github.rsgarrido.sazanami.online.wikimedia

import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineHttpRequest
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogRequest
import io.github.rsgarrido.sazanami.online.catalog.WikidataEntityId
import java.net.URI
import java.net.URLDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WikimediaRequestsTest {
    private val feature = OnlineFeature.ARTIST_PICTURES
    private val entity = WikidataEntityId.parse("Q42")!!

    private fun valid(result: OnlineCatalogRequest): OnlineHttpRequest {
        assertTrue("Expected a valid request, got $result", result is OnlineCatalogRequest.Valid)
        return (result as OnlineCatalogRequest.Valid).request
    }

    private fun parameters(request: OnlineHttpRequest): Map<String, String> =
        URI(request.url).rawQuery.split('&').associate { pair ->
            pair.substringBefore('=') to URLDecoder.decode(pair.substringAfter('='), "UTF-8")
        }

    private fun file(name: String) = CommonsFileName.parse(name)!!

    @Test fun claimsAskWikidataForOnePropertyWithoutReferences() {
        val request = valid(WikimediaRequests.entityClaims(feature, entity, WikidataEntityProperty.IMAGE))
        assertEquals(
            "https://www.wikidata.org/w/api.php?action=wbgetclaims&entity=Q42&property=P18&props=&format=json&formatversion=2",
            request.url
        )
        assertSame(WikimediaProvider.descriptor.endpointPolicy, request.endpointPolicy)
        assertEquals(setOf("application/json"), request.acceptedContentTypes)
        assertEquals(WikimediaProvider.MAX_CLAIMS_RESPONSE_BYTES, request.maxResponseBytes)
        WikimediaProvider.descriptor.endpointPolicy.validate(request.url)
        assertEquals("P434", parameters(valid(WikimediaRequests.entityClaims(feature, entity, WikidataEntityProperty.MUSICBRAINZ_ARTIST_ID)))["property"])
    }

    @Test fun imageInfoBatchesOneArtistsFilesAtAStandardWidth() {
        val request = valid(
            WikimediaRequests.imageInfo(
                feature,
                listOf(file(WikimediaFixtures.FILE), file(WikimediaFixtures.OTHER_FILE), file(WikimediaFixtures.FILE)),
                WikimediaThumbnailWidth.W1280
            )
        )
        val uri = URI(request.url)
        assertEquals("commons.wikimedia.org", uri.host)
        assertEquals("/w/api.php", uri.rawPath)
        val sent = parameters(request)
        assertEquals("query", sent["action"])
        assertEquals("imageinfo", sent["prop"])
        assertEquals("File:${WikimediaFixtures.FILE}|File:${WikimediaFixtures.OTHER_FILE}", sent["titles"])
        assertEquals("url|size|mime|extmetadata", sent["iiprop"])
        assertEquals("1280", sent["iiurlwidth"])
        assertEquals(WikimediaRequests.METADATA_FIELDS.joinToString("|"), sent["iiextmetadatafilter"])
        assertEquals("json", sent["format"])
        assertEquals("2", sent["formatversion"])
        // The title separator is percent-encoded, so a file name can never add another title.
        assertTrue(uri.rawQuery.contains("%7C"))
        assertEquals(WikimediaProvider.MAX_IMAGE_INFO_RESPONSE_BYTES, request.maxResponseBytes)
        WikimediaProvider.descriptor.endpointPolicy.validate(request.url)
    }

    @Test fun imageInfoIsBounded() {
        fun problem(files: List<CommonsFileName>) =
            (WikimediaRequests.imageInfo(feature, files, WikimediaThumbnailWidth.W330) as OnlineCatalogRequest.Invalid).problem
        assertEquals(OnlineCatalogQueryProblem.NO_ITEMS, problem(emptyList()))
        val eleven = (1..WikimediaRequests.MAX_FILES_PER_REQUEST + 1).map { file("Synthetic $it.jpg") }
        assertEquals(OnlineCatalogQueryProblem.TOO_MANY_ITEMS, problem(eleven))
        valid(WikimediaRequests.imageInfo(feature, eleven.take(WikimediaRequests.MAX_FILES_PER_REQUEST), WikimediaThumbnailWidth.W330))
    }

    @Test fun thumbnailsAreDownloadedOnlyAsBoundedRasterImages() {
        val thumbnail = CommonsThumbnail(WikimediaFixtures.THUMBNAIL, 1280, 960)
        val request = valid(WikimediaRequests.thumbnail(feature, thumbnail))
        assertEquals(WikimediaFixtures.THUMBNAIL, request.url)
        assertEquals(setOf("image/jpeg", "image/png", "image/webp"), request.acceptedContentTypes)
        assertEquals(WikimediaProvider.MAX_THUMBNAIL_BYTES, request.maxResponseBytes)
        WikimediaProvider.descriptor.endpointPolicy.validate(request.url)
    }

    @Test fun onlyStandardThumbnailWidthsExist() {
        val standard = setOf(20, 40, 60, 120, 250, 330, 500, 960, 1280, 1920, 3840)
        WikimediaThumbnailWidth.entries.forEach { assertTrue("${it.pixels} is not standard", it.pixels in standard) }
    }

    @Test fun fileNamesAreNormalizedLikeMediaWiki() {
        assertEquals("Example file name.JPG", file("example_file__name.JPG").value)
        assertEquals("Example file.jpg", file("  Example   file.jpg ").value)
        assertEquals("Émile.png", file("émile.png").value)
        assertEquals("File:Example.svg", file("Example.svg").pageTitle)
        assertEquals("CommonsFileName", file("Example.svg").toString())
        assertEquals(file("Example.webp"), CommonsFileName.fromPageTitle("File:Example.webp"))
        assertNull(CommonsFileName.fromPageTitle("Example.webp"))
        assertNull(CommonsFileName.fromPageTitle("Category:Example.webp"))
    }

    @Test fun onlyStillImageFileNamesMediaWikiCouldHoldAreAccepted() {
        listOf(
            null, "", "   ", ".jpg", ".hidden.jpg", "No extension", "Sound.ogg", "Document.pdf", "Video.webm",
            "File:Example.jpg", "a|b.jpg", "a#b.jpg", "a<b>.jpg", "a[b].jpg", "a{b}.jpg", "a/b.jpg", "a\\b.jpg",
            "a\u0000b.jpg", "a\nb.jpg", "a\uD800.jpg", "x".repeat(237) + ".jpg", "é".repeat(119) + ".jpg"
        ).forEach { assertNull("Accepted file name $it", CommonsFileName.parse(it)) }
        CommonsFileName.parse("x".repeat(236) + ".jpg")!!
        CommonsFileName.parse("Name (2019) – live, 東京.tiff")!!
    }

    @Test fun theProviderIsSequentialAndIdentified() {
        val descriptor = WikimediaProvider.descriptor
        assertEquals(setOf("www.wikidata.org", "commons.wikimedia.org", "upload.wikimedia.org"), descriptor.endpointPolicy.allowedHosts)
        assertEquals(1, descriptor.ratePolicy.maxConcurrentRequests)
        assertTrue("Under 200 requests a minute", descriptor.ratePolicy.minIntervalMillis >= 300L)
        assertTrue("At least five seconds without Retry-After", descriptor.ratePolicy.temporaryFailureCooldownMillis >= 5_000L)
        assertTrue(descriptor.requiresIdentifyingUserAgent)
        assertNull("Files carry their own licenses", descriptor.attribution.license)
        assertTrue(descriptor.attribution.sourceReferenceRequired)
    }
}
