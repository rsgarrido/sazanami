package io.github.rsgarrido.sazanami.online.coverart

import io.github.rsgarrido.sazanami.online.OnlineContentType
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResponseException
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.IMAGE
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.OTHER_IMAGE
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.OTHER_RELEASE
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.RELEASE
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.RELEASE_ID
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.image
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.listing
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.thumbnails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CoverArtResponseParserTest {
    private val json = OnlineContentType.parse("application/json")

    private fun parse(body: String) = CoverArtResponseParser.parseListing(body.toByteArray(Charsets.UTF_8), json, RELEASE_ID)

    private fun parsed(record: String): CoverArtImage = parse(listing(record)).images.single()

    private fun assertMalformed(message: String, body: String) {
        try {
            parse(body)
            fail("Expected a malformed response: $message")
        } catch (expected: OnlineCatalogResponseException) {
            assertFalse("The message must not echo content", expected.message.orEmpty().contains(OTHER_RELEASE))
        }
    }

    @Test fun imagesAreKeptAsListed() {
        val result = parse(
            listing(
                image(),
                image(id = OTHER_IMAGE, types = "[\"Back\",\"Spine\"]", front = "false", back = "true")
            )
        )
        assertEquals(RELEASE, result.release.value)
        assertEquals(listOf(IMAGE, OTHER_IMAGE), result.images.map { it.id.value })
        assertEquals(listOf(listOf("Front"), listOf("Back", "Spine")), result.images.map { it.types })
        assertEquals(listOf(true, false), result.images.map { it.isFront })
        assertEquals(listOf(false, true), result.images.map { it.isBack })
        assertTrue(result.images.all { it.release == RELEASE_ID && it.availableSizes == CoverArtSize.entries.toSet() })
        assertEquals(0, result.skippedRecords)
        assertFalse(result.truncated)
        assertFalse("No identifiers in logs", "$result ${result.images}".contains(IMAGE))
    }

    @Test fun approvalIsReportedNotInterpreted() {
        assertEquals(true, parsed(image(approved = "true")).isCommunityApproved)
        // Pending images are still listed: deciding about them is not the parser's task.
        assertEquals(false, parsed(image(approved = "false")).isCommunityApproved)
        assertNull(parsed(image(approved = null)).isCommunityApproved)
    }

    @Test fun missingFieldsStayUnknown() {
        val bare = parsed(image(types = null, front = null, back = null, approved = null, thumbnails = null))
        assertTrue(bare.types.isEmpty())
        assertNull(bare.isFront)
        assertNull(bare.isBack)
        assertTrue(bare.availableSizes.isEmpty())
        // Neither side is derived from the types, nor a type from the flags.
        val typed = parsed(image(types = "[\"Back\"]", front = null, back = null))
        assertNull(typed.isBack)
        assertTrue(parsed(image(types = "[]", front = "true")).types.isEmpty())
    }

    @Test fun commentsAreKeptExactlyAsStated() {
        val commented = parsed(image(comment = "\" Obi & <b>spine</b> \""))
        assertEquals(" Obi & <b>spine</b> ", commented.comment)
        assertFalse("No comments in logs", "$commented".contains("Obi"))
        listOf(null, "null", "\"\"", "\"  \"").forEach { assertNull(parsed(image(comment = it)).comment) }
        // Like any other field of the wrong form, a comment that cannot be shown rejects its record.
        val result = parse(listing(image(), image(id = OTHER_IMAGE, comment = "\"a\\u0000b\""), image(id = OTHER_IMAGE, comment = "42")))
        assertEquals(listOf(IMAGE), result.images.map { it.id.value })
        assertEquals(2, result.skippedRecords)
    }

    @Test fun onlyStatedSupportedSizesAreAvailable() {
        assertEquals(setOf(CoverArtSize.SMALL, CoverArtSize.LARGE), parsed(image(thumbnails = thumbnails("250", "1200"))).availableSizes)
        assertEquals("Deprecated names", setOf(CoverArtSize.SMALL, CoverArtSize.MEDIUM), parsed(image(thumbnails = thumbnails("small", "large"))).availableSizes)
        assertTrue(parsed(image(thumbnails = thumbnails("2000", "original"))).availableSizes.isEmpty())
        assertTrue(parsed(image(thumbnails = "{\"250\":null,\"500\":\"\"}")).availableSizes.isEmpty())
    }

    @Test fun theListingMustNameTheRequestedRelease() {
        listOf("https", "http").forEach { scheme ->
            assertEquals(1, parse(listing(image(), release = "\"$scheme://musicbrainz.org/release/$RELEASE\"")).images.size)
        }
        listOf(
            null,
            "null",
            "42",
            "\"\"",
            "\"$RELEASE\"",
            "\"https://musicbrainz.org/release/$OTHER_RELEASE\"",
            "\"https://musicbrainz.org/release-group/$RELEASE\"",
            "\"https://musicbrainz.org/release/$RELEASE/cover-art\"",
            "\"https://musicbrainz.org/release/$OTHER_RELEASE?x=/release/$RELEASE\"",
            "\"https://musicbrainz.org.example.net/release/$RELEASE\"",
            "\"https://musicbrainz.org@example.net/release/$RELEASE\"",
            "\"mailto:musicbrainz.org\"",
            "\"not a url\""
        ).forEach { release -> assertMalformed("release $release", listing(image(), release = release)) }
    }

    @Test fun invalidRecordsAreSkippedAndCounted() {
        val result = parse(
            listing(
                image(),
                image(id = null),
                image(id = "\"../1\""),
                image(id = "1.5"),
                image(id = "{}"),
                image(id = OTHER_IMAGE, front = "\"yes\""),
                image(id = OTHER_IMAGE, types = "\"Front\""),
                image(id = OTHER_IMAGE, types = "[42]"),
                image(id = OTHER_IMAGE, types = "[\"${"x".repeat(CoverArtResponseParser.MAX_TYPE_LENGTH + 1)}\"]"),
                image(id = OTHER_IMAGE, thumbnails = "[]"),
                "null",
                // The same image again, as a number.
                image(id = IMAGE, front = "false")
            )
        )
        assertEquals(listOf(IMAGE), result.images.map { it.id.value })
        assertEquals("The first record is kept", true, result.images.single().isFront)
        assertEquals(11, result.skippedRecords)
    }

    @Test fun imagesAndTypesAreBounded() {
        assertTrue(parse(listing()).images.isEmpty())
        val many = (1..CoverArtResponseParser.MAX_IMAGES + 5).map { image(id = it.toString()) }
        val result = parse(listing(*many.toTypedArray()))
        assertEquals(CoverArtResponseParser.MAX_IMAGES, result.images.size)
        assertTrue(result.truncated)
        val types = (1..CoverArtResponseParser.MAX_TYPES + 5).joinToString(",", "[", "]") { "\"T$it\"" }
        assertEquals(CoverArtResponseParser.MAX_TYPES, parsed(image(types = types)).types.size)
    }

    @Test fun responsesOfTheWrongShapeAreMalformed() {
        val release = "\"release\":\"https://musicbrainz.org/release/$RELEASE\""
        listOf("", "[]", "{", "{}", "{$release}", "{$release,\"images\":{}}", listing(image(id = null))).forEach {
            assertMalformed("shape", it)
        }
    }
}
