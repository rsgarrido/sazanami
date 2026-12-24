package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.OnlineContentType
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResponseException
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures.GROUP_ID
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures.OTHER_RELEASE_ID
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures.RELEASE_ID
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures.bareRelease
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures.medium
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures.release
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures.search
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MusicBrainzReleaseParserTest {
    private val json = OnlineContentType.parse("application/json; charset=utf-8")
    private val expected = MusicBrainzId.parse(RELEASE_ID)!!

    private fun parseSearch(body: String) = MusicBrainzReleaseParser.parseSearch(body.toByteArray(Charsets.UTF_8), json)

    private fun parsePage(body: String, offset: Int = 0, limit: Int = 10) =
        MusicBrainzReleaseParser.parseSearchPage(body.toByteArray(Charsets.UTF_8), json, offset, limit)

    private fun parseLookup(body: String) = MusicBrainzReleaseParser.parseLookup(body.toByteArray(Charsets.UTF_8), json, expected)

    private fun parsed(record: String): MusicBrainzRelease = parseSearch(search(record)).candidates.single().release

    private fun assertMalformed(block: () -> Unit) {
        try {
            block()
            fail("Expected a malformed response")
        } catch (_: OnlineCatalogResponseException) {
        }
    }

    @Test fun candidatesKeepEverythingThatTellsEditionsApart() {
        val page = parseSearch(search(release(), count = 42))
        val candidate = page.candidates.single()
        val release = candidate.release
        assertEquals(RELEASE_ID, release.id.value)
        assertEquals(GROUP_ID, release.releaseGroupId?.value)
        assertEquals("Synthetic Tides", release.title)
        assertEquals("Sazanami Test Ensemble", release.artistCredit)
        assertEquals("2004-05-01", release.date)
        assertEquals("JP", release.country)
        assertEquals("Official", release.status)
        assertEquals("synthetic remaster", release.disambiguation)
        assertEquals(listOf("Test Label" to "SZN-001"), release.labels.map { it.name to it.catalogNumber })
        assertEquals("4900000000000", release.barcode)
        assertEquals(listOf("CD"), release.media.map { it.format })
        assertEquals(1, release.mediaCount)
        assertEquals(12, release.trackCount)
        assertNull("Artwork was not described", release.artwork)
        assertEquals(100, candidate.score)
        assertEquals(42, page.totalCount)
        assertEquals(0, page.skippedRecords)
        assertFalse(page.truncated)
        assertFalse("No titles in logs", "$page $candidate $release".contains("Synthetic"))
    }

    @Test fun aPageOfASearchContinuesAfterWhatArrived() {
        val first = parsePage(search(release(), release(id = "invalid"), release(), count = 7))
        assertEquals("Counted by records received, not by the valid ones", 3, first.nextOffset)
        assertEquals(1 to 2, first.candidates.size to first.skippedRecords)
        assertEquals(7, first.totalCount)
        assertNull(parsePage(search(release(), release(id = OTHER_RELEASE_ID), count = 7, offset = 5), offset = 5).nextOffset)
        val far = MusicBrainzRequests.MAX_PAGE_OFFSET
        assertNull("Not requested any further", parsePage(search(release(), count = 9_000, offset = far), offset = far).nextOffset)
        assertTrue("An empty answer is an answer", parsePage(search()).candidates.isEmpty())
        assertNull("Without pages there is no next one", parseSearch(search(release(), count = 7)).nextOffset)
    }

    @Test fun aPageThatContradictsTheRequestOrItselfIsRefused() {
        val two = arrayOf(release(), release(id = OTHER_RELEASE_ID))
        assertMalformed { parsePage(search(release(), count = 9), offset = 5) }
        assertMalformed { parsePage(search(*two), limit = 1) }
        assertMalformed { parsePage(search(*two, count = 1)) }
        assertMalformed { parsePage(search(count = 3)) }
        assertMalformed { parsePage(search(release(id = "invalid"))) }
    }

    @Test fun missingDetailsStayUnknown() {
        listOf(
            bareRelease(),
            // Present but null or empty is just as unknown.
            release(
                credit = "null", group = "null", date = "\"\"", country = "null", status = "null", disambiguation = "\"\"",
                labels = "[]", barcode = "\"\"", media = "[]", artwork = "null", score = "null"
            )
        ).forEach { record ->
            val candidate = parseSearch(search(record)).candidates.single()
            val release = candidate.release
            assertEquals("Synthetic Tides", release.title)
            listOf(
                release.releaseGroupId, release.artistCredit, release.date, release.country, release.status,
                release.disambiguation, release.barcode, release.mediaCount, release.trackCount, release.artwork, candidate.score
            ).forEach { assertNull(it) }
            assertTrue(release.labels.isEmpty() && release.media.isEmpty())
        }
    }

    @Test fun undocumentedFormsOfDetailsAreUnknown() {
        val odd = parsed(release(date = "\"May 2004\"", country = "\"Japan\"", group = "{\"id\":\"x\"}", trackCount = "\"12\"", media = null))
        assertNull(odd.date)
        assertNull(odd.country)
        assertNull(odd.releaseGroupId)
        assertNull(odd.trackCount)
        assertEquals("2004", parsed(release(date = "\"2004\"")).date)
        assertEquals("XW", parsed(release(country = "\"XW\"")).country)
    }

    @Test fun compilationsAndCollaborationsKeepTheirCompleteCredit() {
        assertEquals("Various Artists", parsed(release(credit = "[{\"name\":\"Various Artists\"}]")).artistCredit)
        val collaboration = "[{\"name\":\"A\",\"joinphrase\":\" feat. \"},{\"artist\":{\"name\":\"B\"},\"joinphrase\":\" \"},{\"name\":\"C\"}]"
        assertEquals("A feat. B C", parsed(release(credit = collaboration)).artistCredit)
        assertNull("Never a partial credit", parsed(release(credit = "[{\"name\":\"A\",\"joinphrase\":\" & \"},{}]")).artistCredit)
        val endless = (1..200).joinToString(",", "[", "]") { "{\"name\":\"Synthetic Artist $it\",\"joinphrase\":\", \"}" }
        assertNull("Never a cut credit", parsed(release(credit = endless)).artistCredit)
    }

    @Test fun multiDiscReleasesCountMediaNotDiscIds() {
        val box = parsed(release(media = "[${medium(1, "CD", 10)},${medium(2, "CD", 11)},${medium(3, "DVD-Video", 5)}]"))
        assertEquals(3, box.mediaCount)
        assertEquals(listOf(1, 2, 3), box.media.map { it.position })
        assertEquals(listOf("CD", "CD", "DVD-Video"), box.media.map { it.format })
        assertEquals(listOf(10, 11, 5), box.media.map { it.trackCount })
        assertEquals(26, box.trackCount)

        val partial = "[${medium(1, "CD", 10)},${medium(2, null, null)}]"
        assertNull("A partial sum is not a total", parsed(release(media = partial)).trackCount)
        assertEquals("A stated total is used", 21, parsed(release(media = partial, trackCount = "21")).trackCount)
        assertNull(parsed(release(media = partial)).media[1].format)
    }

    @Test fun nestedListsAreBounded() {
        val media = (1..(MusicBrainzReleaseParser.MAX_MEDIA + 5)).joinToString(",", "[", "]") { medium(it, "CD", 2) }
        val labels = (1..(MusicBrainzReleaseParser.MAX_LABELS + 5)).joinToString(",", "[", "]") { "{\"label\":{\"name\":\"L$it\"}}" }
        val release = parsed(release(media = media, labels = labels))
        assertEquals(MusicBrainzReleaseParser.MAX_MEDIA, release.media.size)
        assertEquals("The count stays complete", MusicBrainzReleaseParser.MAX_MEDIA + 5, release.mediaCount)
        assertEquals((MusicBrainzReleaseParser.MAX_MEDIA + 5) * 2, release.trackCount)
        assertEquals(MusicBrainzReleaseParser.MAX_LABELS, release.labels.size)
    }

    @Test fun editionsWithTheSameTitleAndArtistStaySeparateInOrder() {
        val page = parseSearch(
            search(
                release(id = OTHER_RELEASE_ID, date = "\"1999\"", score = "80"),
                release(id = RELEASE_ID, date = "\"2004\"", score = "100")
            )
        )
        assertEquals("The provider's order, not the score's", listOf(OTHER_RELEASE_ID, RELEASE_ID), page.candidates.map { it.release.id.value })
        assertEquals(listOf(GROUP_ID, GROUP_ID), page.candidates.map { it.release.releaseGroupId?.value })
        assertEquals(listOf("1999", "2004"), page.candidates.map { it.release.date })
        assertEquals(0, page.skippedRecords)
    }

    @Test fun artworkIndicatorsAreKeptOnlyAsStated() {
        val artwork = parsed(release(artwork = "{\"artwork\":true,\"front\":true,\"back\":false,\"count\":3,\"darkened\":false}")).artwork!!
        assertEquals(listOf(true, true, false, false), listOf(artwork.hasArtwork, artwork.hasFront, artwork.hasBack, artwork.isDarkened))
        assertEquals(3, artwork.imageCount)
        val partial = parsed(release(artwork = "{\"front\":true}")).artwork!!
        assertEquals(true, partial.hasFront)
        assertNull(partial.hasBack)
        assertNull(partial.imageCount)
    }

    @Test fun invalidRecordsAreSkippedAndCounted() {
        val page = parseSearch(
            search(
                release(),
                release(id = null),
                release(id = "not-an-mbid"),
                release(id = OTHER_RELEASE_ID, title = null),
                release(id = OTHER_RELEASE_ID, title = "BAD").replace("\"BAD\"", "\"Bad\\u0007Title\""),
                release(id = OTHER_RELEASE_ID, title = "x".repeat(MusicBrainzResponseParser.MAX_TEXT_FIELD_LENGTH + 1)),
                release(id = OTHER_RELEASE_ID, status = "42"),
                release(id = OTHER_RELEASE_ID, media = "{}"),
                "\"not a release\"",
                // A duplicate of the first release.
                release(title = "Duplicate")
            )
        )
        assertEquals(listOf("Synthetic Tides"), page.candidates.map { it.release.title })
        assertEquals(9, page.skippedRecords)
    }

    @Test fun resultCountsAreBounded() {
        assertTrue(parseSearch(search()).candidates.isEmpty())
        val many = (1..30).map { release(id = "00000000-0000-4000-8000-%012d".format(it)) }
        val page = parseSearch(search(*many.toTypedArray()))
        assertEquals(MusicBrainzReleaseParser.MAX_SEARCH_RECORDS, page.candidates.size)
        assertTrue(page.truncated)
    }

    @Test fun responsesOfTheWrongShapeAreMalformed() {
        listOf("[]", "{\"count\":0}", "{\"releases\":{}}", "{\"releases\":", "{\"artists\":[]}", search(release(id = null))).forEach { body ->
            assertMalformed { parseSearch(body) }
        }
        assertMalformed { MusicBrainzReleaseParser.parseSearch(byteArrayOf(0x7B, 0xC3.toByte(), 0x28, 0x7D), json) }
        listOf("[]", "{}", release(title = null), release(id = null), release(id = "x"), search(release())).forEach { body ->
            assertMalformed { parseLookup(body) }
        }
    }

    @Test fun aLookupReturnsTheReleaseThatWasAskedFor() {
        val result = parseLookup(release(id = RELEASE_ID.uppercase(), score = null))
        assertEquals(RELEASE_ID, (result as MusicBrainzReleaseLookup.Matched).release.id.value)
    }

    @Test fun anotherReleaseIsReportedWithoutItsDetails() {
        // What a merged identifier looks like, and also what a wrong answer looks like.
        val result = parseLookup(release(id = OTHER_RELEASE_ID))
        assertTrue("Expected a different release, got $result", result is MusicBrainzReleaseLookup.DifferentRelease)
        assertEquals(OTHER_RELEASE_ID, (result as MusicBrainzReleaseLookup.DifferentRelease).reportedId.value)
        assertFalse(result.toString().contains(OTHER_RELEASE_ID))
    }

    @Test fun supplementaryDataIsNeverRead() {
        val parser = listOf("src/main/java", "app/src/main/java")
            .map { java.io.File(it, "io/github/rsgarrido/sazanami/online/musicbrainz/MusicBrainzReleaseParser.kt") }
            .first { it.isFile }
            .readText()
        listOf("\"tags\"", "\"rating\"", "\"annotation\"", "\"genres\"", "\"aliases\"").forEach { field ->
            assertFalse("The parser must not read $field", parser.contains(field))
        }
    }
}
