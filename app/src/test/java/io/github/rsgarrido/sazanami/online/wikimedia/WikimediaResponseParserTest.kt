package io.github.rsgarrido.sazanami.online.wikimedia

import io.github.rsgarrido.sazanami.online.OnlineContentType
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResponseException
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.DESCRIPTION
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.FILE
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.OTHER_FILE
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.THUMBNAIL
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.claims
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.error
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.imageInfo
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.metadata
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.missingPage
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.page
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaFixtures.statement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class WikimediaResponseParserTest {
    private val json = OnlineContentType.parse("application/json; charset=utf-8")
    private val file = CommonsFileName.parse(FILE)!!
    private val otherFile = CommonsFileName.parse(OTHER_FILE)!!

    private fun claimValues(body: String, property: WikidataEntityProperty = WikidataEntityProperty.IMAGE): WikidataClaimValues {
        val response = WikimediaResponseParser.parseClaims(body.toByteArray(Charsets.UTF_8), json, property)
        assertTrue("Expected data, got $response", response is WikimediaApiResponse.Data)
        return (response as WikimediaApiResponse.Data).value
    }

    private fun images(
        body: String,
        requested: List<CommonsFileName> = listOf(file),
        width: WikimediaThumbnailWidth = WikimediaThumbnailWidth.W1280
    ): CommonsImageInfoPage {
        val response = WikimediaResponseParser.parseImageInfo(body.toByteArray(Charsets.UTF_8), json, requested, width)
        assertTrue("Expected data, got $response", response is WikimediaApiResponse.Data)
        return (response as WikimediaApiResponse.Data).value
    }

    private fun assertMalformed(block: () -> Unit) {
        try {
            block()
            fail("Expected a malformed response")
        } catch (_: OnlineCatalogResponseException) {
        }
    }

    // --- Wikidata claims --------------------------------------------------------------------

    @Test fun preferredImagesComeFirstAndDeprecatedOnesAreExcluded() {
        val values = claimValues(
            claims(
                statement("Normal one.jpg"),
                statement("Deprecated.jpg", rank = "deprecated"),
                statement("Preferred.jpg", rank = "preferred"),
                statement("Normal two.jpg"),
                statement("Normal one.jpg")
            )
        )
        assertEquals(listOf("Preferred.jpg", "Normal one.jpg", "Normal two.jpg"), values.values)
        assertEquals(0, values.skippedStatements)
        assertFalse(values.truncated)
    }

    @Test fun statementsWithoutAValueOrOfTheWrongShapeAreLeftOut() {
        val values = claimValues(
            claims(
                statement("", snaktype = "novalue"),
                statement("", snaktype = "somevalue"),
                statement("Wrong datatype.jpg", datatype = "string"),
                statement("Wrong property.jpg", property = "P154"),
                statement("Bad rank.jpg", rank = "best"),
                statement("", valueJson = "{\"entity-type\":\"item\",\"numeric-id\":1}"),
                statement("x".repeat(WikimediaResponseParser.MAX_STATEMENT_VALUE_LENGTH + 1)),
                "\"not a statement\"",
                statement("Good.jpg")
            )
        )
        assertEquals(listOf("Good.jpg"), values.values)
        assertEquals("Values that state no value are not malformed", 6, values.skippedStatements)
    }

    @Test fun itemsWithoutStatementsHaveNoImages() {
        assertTrue(claimValues("{\"claims\":{}}").values.isEmpty())
        assertTrue(claimValues("{\"claims\":[]}").values.isEmpty())
        assertTrue(claimValues(claims(statement("A.jpg"), property = "P31")).values.isEmpty())
    }

    @Test fun musicBrainzIdentifiersUseTheirOwnDatatype() {
        val values = claimValues(
            claims(
                statement("0b30a7c9-3d47-4f5a-a6c6-5b5c0c0e7b88", property = "P434", datatype = "external-id"),
                statement("Not an id.jpg", property = "P434", datatype = "commonsMedia"),
                property = "P434"
            ),
            WikidataEntityProperty.MUSICBRAINZ_ARTIST_ID
        )
        assertEquals(listOf("0b30a7c9-3d47-4f5a-a6c6-5b5c0c0e7b88"), values.values)
    }

    @Test fun statementCountsAreBounded() {
        val many = (1..WikimediaResponseParser.MAX_STATEMENTS + 5).map { statement("Image $it.jpg") }
        val values = claimValues(claims(*many.toTypedArray()))
        assertEquals(WikimediaResponseParser.MAX_STATEMENTS, values.values.size)
        assertTrue(values.truncated)
    }

    @Test fun apiErrorsAreReportedByCodeOnly() {
        val response = WikimediaResponseParser.parseClaims(error("no-such-entity").toByteArray(), json, WikidataEntityProperty.IMAGE)
        assertEquals("no-such-entity", (response as WikimediaApiResponse.Error).code)
        val odd = WikimediaResponseParser.parseClaims(error("Weird Code!").toByteArray(), json, WikidataEntityProperty.IMAGE)
        assertEquals("unknown", (odd as WikimediaApiResponse.Error).code)
        val shapeless = WikimediaResponseParser.parseClaims("{\"error\":\"x\"}".toByteArray(), json, WikidataEntityProperty.IMAGE)
        assertEquals("unknown", (shapeless as WikimediaApiResponse.Error).code)
    }

    @Test fun claimsOfTheWrongShapeAreMalformed() {
        assertMalformed { claimValues("[]") }
        assertMalformed { claimValues("{}") }
        assertMalformed { claimValues("{\"claims\":\"P18\"}") }
        assertMalformed { claimValues("{\"claims\":[1]}") }
        assertMalformed { claimValues("{\"claims\":{\"P18\":{}}}") }
        assertMalformed { claimValues("{\"claims\":") }
    }

    // --- Commons image information ----------------------------------------------------------

    @Test fun imageInformationIsReducedToValidatedPlainData() {
        val image = images(imageInfo(page())).images.single()
        assertEquals(file, image.file)
        assertEquals(DESCRIPTION, image.descriptionPageUrl)
        assertEquals("image/jpeg", image.mediaType)
        assertEquals(4000, image.width)
        assertEquals(3000, image.height)
        assertEquals(2_456_789L, image.sizeBytes)
        assertEquals(THUMBNAIL, image.thumbnail?.url)
        assertEquals(1280, image.thumbnail?.width)
        assertEquals(960, image.thumbnail?.height)

        val metadata = image.metadata
        assertEquals("CC BY-SA 4.0", metadata.licenseShortName)
        assertEquals("https://creativecommons.org/licenses/by-sa/4.0", metadata.licenseUrl)
        assertEquals("cc-by-sa-4.0", metadata.licenseCode)
        assertEquals("Links are reduced to their text", "Synthetic Photographer", metadata.artist)
        assertEquals("Own work", metadata.credit)
        assertEquals("Creative Commons Attribution-Share Alike 4.0", metadata.usageTerms)
        assertEquals(true, metadata.attributionRequired)
        assertEquals(true, metadata.copyrighted)
        assertTrue(metadata.restrictions.isEmpty())
    }

    @Test fun descriptionHtmlNeverSurvives() {
        val image = images(
            imageInfo(
                page(
                    extmetadata = metadata(
                        artist = "<script>alert(1)</script><b>Jane</b> &amp; <i>John</i> <img src=x onerror=y>",
                        credit = "<style>p{}</style>Photo by \u202Eevil\u202C Jane",
                        licenseShortName = "<span>Public domain</span>"
                    )
                )
            )
        ).images.single()
        assertEquals("Jane & John", image.metadata.artist)
        assertEquals("Photo by evil Jane", image.metadata.credit)
        assertEquals("Public domain", image.metadata.licenseShortName)
    }

    @Test fun unreadableLicenseDetailsAreUnknown() {
        val metadata = images(
            imageInfo(
                page(
                    extmetadata = metadata(
                        licenseUrl = "javascript:alert(1)",
                        license = "CC BY SA",
                        attributionRequired = "maybe",
                        copyrighted = null,
                        restrictions = "personality|trademarked|Not Valid|personality"
                    )
                )
            )
        ).images.single().metadata
        assertNull(metadata.licenseUrl)
        assertNull(metadata.licenseCode)
        assertNull(metadata.attributionRequired)
        assertNull(metadata.copyrighted)
        assertEquals(setOf("personality", "trademarked"), metadata.restrictions)

        val missing = images(imageInfo(page(extmetadata = "{}"))).images.single().metadata
        assertNull(missing.licenseShortName)
        assertNull(missing.artist)
        val notAnObject = images(imageInfo(page(extmetadata = "[]"))).images.single().metadata
        assertNull(notAnObject.licenseShortName)
        val oversized = images(imageInfo(page(extmetadata = metadata(artist = "x".repeat(20_000))))).images.single().metadata
        assertNull("Oversized values are not read", oversized.artist)
    }

    @Test fun licenseLinksAreHttpsOnly() {
        fun link(url: String) = images(imageInfo(page(extmetadata = metadata(licenseUrl = url)))).images.single().metadata.licenseUrl
        assertEquals("https://creativecommons.org/licenses/by/4.0/", link("http://creativecommons.org/licenses/by/4.0/"))
        assertEquals("https://creativecommons.org/publicdomain/zero/1.0/deed.en", link("http://creativecommons.org/publicdomain/zero/1.0/deed.en"))
        assertNull(link("http://example.org/license"))
        assertNull(link("ftp://creativecommons.org/x"))
        assertNull(link("//creativecommons.org/licenses/by/4.0/"))
        assertNull(link("https://user@creativecommons.org/x"))
        assertEquals("https://www.gnu.org/licenses/fdl-1.3.html", link("https://www.gnu.org/licenses/fdl-1.3.html"))
    }

    @Test fun thumbnailsMustBeCommonsMediaNoWiderThanRequested() {
        fun thumbnail(url: String?, width: Int = 1280) = images(imageInfo(page(thumbUrl = url, thumbWidth = width))).images.single().thumbnail
        assertNull(thumbnail(null))
        assertNull(thumbnail("http://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/X.jpg/1280px-X.jpg"))
        assertNull(thumbnail("https://commons.wikimedia.org/wikipedia/commons/thumb/a/ab/X.jpg/1280px-X.jpg"))
        assertNull(thumbnail("https://upload.wikimedia.org/wikipedia/en/thumb/a/ab/X.jpg/1280px-X.jpg"))
        assertNull(thumbnail("https://upload.wikimedia.org/wikipedia/commons/../en/a/ab/X.jpg"))
        assertNull(thumbnail("https://upload.wikimedia.org.example.net/wikipedia/commons/a/ab/X.jpg"))
        assertNull(thumbnail(THUMBNAIL, width = 1920))
        // A small original is served as it is, from the same media path.
        assertEquals(
            "https://upload.wikimedia.org/wikipedia/commons/a/ab/Small.jpg",
            thumbnail("https://upload.wikimedia.org/wikipedia/commons/a/ab/Small.jpg", width = 800)?.url
        )
    }

    @Test fun pagesAreMatchedToRequestedFilesInRequestOrder() {
        val renamed = CommonsFileName.parse("Synthetic renamed.jpg")!!
        val page = images(
            imageInfo(
                page(title = "File:$OTHER_FILE"),
                page(title = "File:Synthetic renamed result.jpg"),
                missingPage("File:$FILE"),
                page(title = "File:Not requested.jpg"),
                page(title = "File:$OTHER_FILE"),
                normalized = "{\"fromencoded\":false,\"from\":\"File:Synthetic renamed.jpg\",\"to\":\"File:Synthetic renamed result.jpg\"}"
            ),
            requested = listOf(renamed, file, otherFile)
        )
        assertEquals(listOf(renamed, otherFile), page.images.map { it.file })
        assertEquals(listOf(file), page.missing)
        assertEquals("An unrequested page and a duplicate", 2, page.skippedPages)
    }

    @Test fun pagesWithoutAValidDescriptionPageAreSkipped() {
        listOf(
            null,
            "https://commons.wikimedia.org/wiki/Main_Page",
            "https://commons.wikimedia.org/wiki/File:",
            "http://commons.wikimedia.org/wiki/File:X.jpg",
            "https://commons.wikimedia.org.example.net/wiki/File:X.jpg",
            "https://commons.wikimedia.org/wiki/File:X.jpg?action=raw",
            "javascript:alert(1)"
        ).forEach { url ->
            val page = images(imageInfo(page(descriptionUrl = url)))
            assertTrue("Accepted description page $url", page.images.isEmpty())
            assertEquals(1, page.skippedPages)
        }
    }

    @Test fun imageInfoOfTheWrongShapeIsMalformed() {
        assertMalformed { images("{}") }
        assertMalformed { images("{\"query\":{}}") }
        assertMalformed { images("{\"query\":{\"pages\":{}}}") }
        assertMalformed { images("[]") }
        val response = WikimediaResponseParser.parseImageInfo(error("ratelimited").toByteArray(), json, listOf(file), WikimediaThumbnailWidth.W500)
        assertEquals("ratelimited", (response as WikimediaApiResponse.Error).code)
    }

    @Test fun pageCountsAreBounded() {
        val requested = (1..WikimediaResponseParser.MAX_PAGES).map { CommonsFileName.parse("Synthetic $it.jpg")!! }
        val pages = (1..WikimediaResponseParser.MAX_PAGES + 3).map { page(title = "File:Synthetic $it.jpg") }
        val result = images(imageInfo(*pages.toTypedArray()), requested = requested)
        assertEquals(WikimediaResponseParser.MAX_PAGES, result.images.size)
        assertEquals(3, result.skippedPages)
    }
}
