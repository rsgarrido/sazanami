package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.OnlineContentType
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResponseException
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzFixtures.ARTIST_ID
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzFixtures.OTHER_ARTIST_ID
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzFixtures.artist
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzFixtures.lookup
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzFixtures.relation
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzFixtures.search
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MusicBrainzResponseParserTest {
    private val json = OnlineContentType.parse("application/json; charset=utf-8")
    private val expected = MusicBrainzId.parse(ARTIST_ID)!!

    private fun parseSearch(body: String) = MusicBrainzResponseParser.parseSearch(body.toByteArray(Charsets.UTF_8), json)

    private fun parseLookup(body: String) = MusicBrainzResponseParser.parseLookup(body.toByteArray(Charsets.UTF_8), json, expected)

    private fun assertMalformed(block: () -> Unit) {
        try {
            block()
            fail("Expected a malformed response")
        } catch (_: OnlineCatalogResponseException) {
        }
    }

    @Test fun candidatesKeepEverythingThatTellsArtistsApart() {
        val page = parseSearch(search(artist(), count = 42))
        val candidate = page.candidates.single()
        assertEquals(ARTIST_ID, candidate.id.value)
        assertEquals("Sazanami Test Ensemble", candidate.name)
        assertEquals("Test Ensemble, Sazanami", candidate.sortName)
        assertEquals("Synthetic test ensemble", candidate.disambiguation)
        assertEquals("Group", candidate.type)
        assertEquals("JP", candidate.country)
        assertEquals("Japan", candidate.area)
        assertEquals("2001-04", candidate.beginDate)
        assertNull(candidate.endDate)
        assertFalse(candidate.ended)
        assertEquals(100, candidate.score)
        assertEquals(42, page.totalCount)
        assertEquals(0, page.skippedRecords)
        assertFalse(page.truncated)
        assertFalse("No names in logs", candidate.toString().contains("Sazanami"))
    }

    @Test fun textIsKeptExactlyAndScoresMayBeStrings() {
        val page = parseSearch(search(artist(name = "  Ünïcödé 宇多田 & \"Co\"  ", disambiguation = "", score = "\"87\"")))
        val candidate = page.candidates.single()
        assertEquals("  Ünïcödé 宇多田 & \"Co\"  ", candidate.name)
        assertNull("Empty disambiguation means none", candidate.disambiguation)
        assertEquals(87, candidate.score)
        assertNull(parseSearch(search(artist(score = "250"))).candidates.single().score)
        assertNull(parseSearch(search(artist(score = "null"))).candidates.single().score)
    }

    @Test fun invalidRecordsAreSkippedAndCounted() {
        val page = parseSearch(
            search(
                artist(),
                artist(id = null),
                artist(id = "not-an-mbid"),
                artist(id = OTHER_ARTIST_ID, name = null),
                // A control character, written as a JSON escape.
                artist(id = OTHER_ARTIST_ID, name = "BAD").replace("\"BAD\"", "\"Bad\\u0007Name\""),
                // A present field of the wrong type.
                artist(id = OTHER_ARTIST_ID).replace("\"type\":\"Group\"", "\"type\":42"),
                // A duplicate of the first artist.
                artist(name = "Duplicate")
            )
        )
        assertEquals(listOf(ARTIST_ID), page.candidates.map { it.id.value })
        assertEquals(6, page.skippedRecords)
    }

    @Test fun malformedOptionalDetailsAreUnknownNotInvalid() {
        val body = artist(extra = "").replace("\"country\":\"JP\"", "\"country\":\"Japan\"")
            .replace("\"begin\":\"2001-04\"", "\"begin\":\"April 2001\"")
            .replace("\"ended\":null", "\"ended\":true")
        val candidate = parseSearch(search(body)).candidates.single()
        assertNull(candidate.country)
        assertNull(candidate.beginDate)
        assertTrue(candidate.ended)
    }

    @Test fun emptyResultsAreValidAndLargePagesAreTruncated() {
        val empty = parseSearch(search())
        assertTrue(empty.candidates.isEmpty())
        assertEquals(0, empty.skippedRecords)

        val many = (1..30).map { index -> artist(id = "00000000-0000-4000-8000-%012d".format(index)) }
        val page = parseSearch(search(*many.toTypedArray()))
        assertEquals(MusicBrainzResponseParser.MAX_SEARCH_RECORDS, page.candidates.size)
        assertTrue(page.truncated)
    }

    @Test fun responsesOfTheWrongShapeAreMalformed() {
        assertMalformed { parseSearch("[]") }
        assertMalformed { parseSearch("{\"count\":0}") }
        assertMalformed { parseSearch("{\"artists\":{}}") }
        assertMalformed { parseSearch("{\"artists\":") }
        assertMalformed { parseSearch(search(artist(id = null), artist(id = "x"))) }
        assertMalformed {
            MusicBrainzResponseParser.parseSearch(byteArrayOf(0x7B, 0xC3.toByte(), 0x28, 0x7D), json)
        }
        assertMalformed {
            MusicBrainzResponseParser.parseSearch(search().toByteArray(), OnlineContentType.parse("application/json; charset=iso-8859-1"))
        }
        // A byte order mark is tolerated.
        assertTrue(parseSearch("\uFEFF" + search()).candidates.isEmpty())
    }

    @Test fun aLookupFindsCurrentWikidataLinksOnly() {
        val details = parseLookup(
            lookup(
                ARTIST_ID,
                relation("https://www.wikidata.org/wiki/Q42"),
                relation("https://www.wikidata.org/wiki/Q42"),
                relation("https://www.wikidata.org/wiki/Q7", ended = true),
                relation("https://www.wikidata.org/wiki/Q8", type = "discogs"),
                relation("https://www.wikidata.org/wiki/Q9", targetType = "artist"),
                relation("http://www.wikidata.org/wiki/Q10"),
                relation("https://wikidata.org/wiki/Q11"),
                relation("https://www.wikidata.org.example.net/wiki/Q12"),
                relation("https://www.wikidata.org/wiki/Q13?uselang=en"),
                relation("https://www.wikidata.org/wiki/Q14#P18"),
                relation("https://user@www.wikidata.org/wiki/Q15"),
                relation("https://www.wikidata.org:8443/wiki/Q16"),
                relation("https://www.wikidata.org/wiki/P18"),
                relation("https://www.wikidata.org/wiki/Special:EntityPage/Q17"),
                relation("https://www.wikidata.org/entity/Q18"),
                // Without a target type the URL itself still has to be a Wikidata item.
                "{\"type\":\"wikidata\",\"url\":{\"resource\":\"https://www.wikidata.org/wiki/Q19\"}}",
                "{\"type\":\"wikidata\",\"url\":{\"resource\":\"https://example.org/wiki/Q21\"}}",
                // Malformed relations are skipped without failing the lookup.
                "\"not a relation\"",
                "{\"type\":\"wikidata\",\"ended\":\"no\",\"url\":{\"resource\":\"https://www.wikidata.org/wiki/Q22\"}}",
                relation("https://www.wikidata.org/wiki/Q20")
            )
        )
        assertEquals(listOf("Q42", "Q19", "Q20"), details.wikidataEntities.map { it.value })
        assertEquals("Synthetic test ensemble", details.disambiguation)
        assertFalse(details.relationsTruncated)
    }

    @Test fun lookupLinksAreBounded() {
        val relations = (1..(MusicBrainzResponseParser.MAX_WIKIDATA_LINKS + 3)).map { relation("https://www.wikidata.org/wiki/Q$it") }
        assertEquals(MusicBrainzResponseParser.MAX_WIKIDATA_LINKS, parseLookup(lookup(ARTIST_ID, *relations.toTypedArray())).wikidataEntities.size)
        assertTrue(parseLookup(lookup(ARTIST_ID)).wikidataEntities.isEmpty())
        assertTrue(parseLookup("{\"id\":\"$ARTIST_ID\",\"name\":\"X\"}").wikidataEntities.isEmpty())
    }

    @Test fun aLookupAboutAnotherArtistIsMalformed() {
        assertMalformed { parseLookup(lookup(OTHER_ARTIST_ID)) }
        assertMalformed { parseLookup("{\"name\":\"X\"}") }
        assertMalformed { parseLookup("{\"id\":\"$ARTIST_ID\"}") }
        assertMalformed { parseLookup("{\"id\":\"$ARTIST_ID\",\"name\":\"X\",\"relations\":{}}") }
    }
}
