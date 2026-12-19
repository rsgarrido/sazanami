package io.github.rsgarrido.sazanami.online.lyrics

import io.github.rsgarrido.sazanami.online.OnlineContentType
import io.github.rsgarrido.sazanami.online.lyrics.LrclibFixtures.PLAIN
import io.github.rsgarrido.sazanami.online.lyrics.LrclibFixtures.SYNCED
import io.github.rsgarrido.sazanami.online.lyrics.LrclibFixtures.array
import io.github.rsgarrido.sazanami.online.lyrics.LrclibFixtures.record
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LrclibResponseParserTest {
    private val json = OnlineContentType.parse("application/json")

    private fun lookup(body: String, contentType: OnlineContentType? = json) =
        LrclibResponseParser.parseLookup(body.toByteArray(Charsets.UTF_8), contentType)

    private fun search(body: String) = LrclibResponseParser.parseSearch(body.toByteArray(Charsets.UTF_8), json)

    private fun assertRejected(description: String, parse: () -> Any) {
        try {
            parse()
            fail("$description must be rejected")
        } catch (rejected: LrclibResponseException) {
            assertFalse("Messages never quote the response", rejected.message.orEmpty().contains("Tide"))
        }
    }

    private fun available(candidate: OnlineLyricsCandidate): OnlineLyricsContent.Available {
        assertTrue("Expected lyrics, got ${candidate.content}", candidate.content is OnlineLyricsContent.Available)
        return candidate.content as OnlineLyricsContent.Available
    }

    // --- Valid records -----------------------------------------------------------------------

    @Test fun aCompleteRecordBecomesAProviderNeutralCandidate() {
        val candidate = lookup(record().toString())
        assertEquals("lrclib", candidate.providerId)
        assertEquals("3141", candidate.recordId)
        assertEquals("Tide", candidate.trackName)
        assertEquals("Sazanami Test Ensemble", candidate.artistName)
        assertEquals("Shoreline", candidate.albumName)
        assertEquals(215_000L, candidate.durationMillis)
        val content = available(candidate)
        assertEquals("Plain text is preserved exactly", PLAIN, content.plain)
        assertEquals("Synced text, Unicode and timing tags are preserved exactly", SYNCED, content.synced)
    }

    @Test fun plainOnlySyncedOnlyAndCombinedRecordsAreDistinguished() {
        available(lookup(record(syncedLyrics = null).toString())).let {
            assertEquals(PLAIN, it.plain)
            assertNull(it.synced)
        }
        available(lookup(record(plainLyrics = null).toString())).let {
            assertNull(it.plain)
            assertEquals(SYNCED, it.synced)
        }
        available(lookup(record(omit = setOf("plainLyrics")).toString())).let {
            assertNull("An absent field is the same as null", it.plain)
            assertEquals(SYNCED, it.synced)
        }
        available(lookup(record().toString())).let {
            assertEquals(PLAIN, it.plain)
            assertEquals(SYNCED, it.synced)
        }
    }

    @Test fun instrumentalRecordsAreIdentified() {
        val candidate = lookup(record(instrumental = true, plainLyrics = null, syncedLyrics = null).toString())
        assertSame(OnlineLyricsContent.Instrumental, candidate.content)
        // The flag decides, even if text accompanies it.
        assertSame(OnlineLyricsContent.Instrumental, lookup(record(instrumental = true).toString()).content)
    }

    @Test fun recordsWithoutLyricsAreUnavailableRatherThanInstrumental() {
        assertSame(
            OnlineLyricsContent.Unavailable,
            lookup(record(plainLyrics = null, syncedLyrics = null).toString()).content
        )
        assertSame(
            "Blank text is no lyrics",
            OnlineLyricsContent.Unavailable,
            lookup(record(plainLyrics = "", syncedLyrics = "  \n ").toString()).content
        )
        assertSame(
            "A missing instrumental flag means not instrumental",
            OnlineLyricsContent.Unavailable,
            lookup(record(plainLyrics = null, syncedLyrics = null, omit = setOf("instrumental")).toString()).content
        )
    }

    @Test fun lyricsfileAndWordSyncFlagsAreIgnored() {
        // Only a Lyricsfile, flagged word-synced: there is still no supported lyrics text.
        val lyricsfileOnly = record(plainLyrics = null, syncedLyrics = null)
        assertSame(OnlineLyricsContent.Unavailable, lookup(lyricsfileOnly.toString()).content)

        // The flag does not turn line-synced text into anything else; it passes through as is.
        val lineSynced = "[00:01.00]line one\n[00:02.00]line two"
        assertEquals(lineSynced, available(lookup(record(syncedLyrics = lineSynced).toString())).synced)
        assertEquals(
            lineSynced,
            available(lookup(record(syncedLyrics = lineSynced, extra = mapOf("hasWordSync" to false)).toString())).synced
        )
        // An unexpected Lyricsfile value (wrong type) is ignored too.
        assertEquals(
            SYNCED,
            available(lookup(record(extra = mapOf("lyricsfile" to mapOf("lines" to listOf(1, 2)), "hasWordSync" to "yes")).toString())).synced
        )
    }

    @Test fun missingAndNullOptionalFieldsAreAccepted() {
        val candidate = lookup(record(albumName = null, duration = null, omit = setOf("instrumental")).toString())
        assertNull(candidate.albumName)
        assertNull(candidate.durationMillis)
        val absent = lookup(record(omit = setOf("albumName", "duration")).toString())
        assertNull(absent.albumName)
        assertNull(absent.durationMillis)
        assertNull("Blank album is absent", lookup(record(albumName = " ").toString()).albumName)
    }

    @Test fun durationsAreConvertedFromSeconds() {
        assertEquals(215_500L, lookup(record(duration = 215.5).toString()).durationMillis)
        assertEquals(1L, lookup(record(duration = 0.001).toString()).durationMillis)
        assertNull("Zero means unknown", lookup(record(duration = 0).toString()).durationMillis)
    }

    @Test fun theNameAliasIsUsedWhenTrackNameIsMissing() {
        assertEquals("Alias", lookup(record(trackName = null, extra = mapOf("name" to "Alias")).toString()).trackName)
        assertEquals("Alias", lookup(record(omit = setOf("trackName"), extra = mapOf("name" to "Alias")).toString()).trackName)
        assertEquals("trackName wins", "Tide", lookup(record(extra = mapOf("name" to "Alias")).toString()).trackName)
    }

    @Test fun unknownFieldsAreIgnored() {
        val withExtras = record(
            extra = mapOf(
                "futureField" to "value",
                "nested" to mapOf("deeper" to listOf(mapOf("x" to 1), null, true)),
                "anotherNumber" to 1.5e300
            )
        )
        assertEquals("Tide", lookup(withExtras.toString()).trackName)
    }

    @Test fun aByteOrderMarkAndAnExplicitUtf8CharsetAreAccepted() {
        val body = "\uFEFF" + record()
        assertEquals("Tide", lookup(body).trackName)
        assertEquals("Tide", lookup(record().toString(), OnlineContentType.parse("application/json; charset=UTF-8")).trackName)
        assertEquals("Tide", lookup(record().toString(), OnlineContentType.parse("application/json; charset=\"utf8\"")).trackName)
    }

    // --- Invalid records ---------------------------------------------------------------------

    @Test fun recordsWithInvalidRequiredFieldsAreRejected() {
        val invalid = mapOf(
            "missing id" to record(omit = setOf("id")),
            "null id" to record(id = null),
            "string id" to record(id = "3141"),
            "fractional id" to record(id = 3.5),
            "zero id" to record(id = 0),
            "negative id" to record(id = -2),
            "missing titles" to record(trackName = null, extra = emptyMap()),
            "blank title" to record(trackName = " ", extra = emptyMap()),
            "numeric title" to record(trackName = 7),
            "missing artist" to record(omit = setOf("artistName")),
            "blank artist" to record(artistName = ""),
            "object artist" to record(artistName = mapOf("name" to "x"))
        )
        invalid.forEach { (description, value) -> assertRejected(description) { lookup(value.toString()) } }
    }

    @Test fun presentOptionalFieldsOfTheWrongTypeAreRejected() {
        val invalid = mapOf(
            "string duration" to record(duration = "215"),
            "negative duration" to record(duration = -1),
            "implausible duration" to record(duration = 1e9),
            "string instrumental" to record(instrumental = "true"),
            "numeric instrumental" to record(instrumental = 1),
            "numeric lyrics" to record(plainLyrics = 42),
            "array lyrics" to record(syncedLyrics = listOf("a")),
            "numeric album" to record(albumName = 1)
        )
        invalid.forEach { (description, value) -> assertRejected(description) { lookup(value.toString()) } }
    }

    @Test fun oversizedFieldsAreRejected() {
        val longText = "a".repeat(LrclibResponseParser.MAX_TEXT_FIELD_LENGTH + 1)
        val longLyrics = "a".repeat(LrclibResponseParser.MAX_LYRICS_LENGTH + 1)
        assertRejected("long title") { lookup(record(trackName = longText).toString()) }
        assertRejected("long album") { lookup(record(albumName = longText).toString()) }
        assertRejected("long plain lyrics") { lookup(record(plainLyrics = longLyrics).toString()) }
        assertRejected("long synced lyrics") { lookup(record(syncedLyrics = longLyrics).toString()) }
        // At the limit is fine.
        val atLimit = "a".repeat(LrclibResponseParser.MAX_LYRICS_LENGTH)
        assertEquals(atLimit, available(lookup(record(plainLyrics = atLimit).toString())).plain)
    }

    // --- Malformed responses -----------------------------------------------------------------

    @Test fun malformedLookupResponsesAreRejected() {
        listOf(
            "",
            "   ",
            "null",
            "[]",
            "\"text\"",
            "42",
            "{",
            "{\"id\": 1,}",
            "{'id': 1}",
            record().toString().dropLast(1),
            record().toString() + " trailing",
            "<html>Server error</html>",
            "Failed to deserialize query string: missing field `artist_name`"
        ).forEach { body -> assertRejected("Body: ${body.take(40)}") { lookup(body) } }
    }

    @Test fun invalidEncodingsAreRejected() {
        val valid = record().toString().toByteArray(Charsets.UTF_8)
        val broken = valid.copyOf().also { it[10] = 0xC3.toByte(); it[11] = 0x28 }
        assertRejected("invalid UTF-8") { LrclibResponseParser.parseLookup(broken, json) }
        assertRejected("another charset") {
            LrclibResponseParser.parseLookup(valid, OnlineContentType.parse("application/json; charset=iso-8859-1"))
        }
    }

    // --- Search ------------------------------------------------------------------------------

    @Test fun anEmptySearchResultIsValid() {
        val page = search("[]")
        assertTrue(page.candidates.isEmpty())
        assertEquals(0, page.skippedRecords)
        assertFalse(page.truncated)
    }

    @Test fun searchResultsKeepTheirOrder() {
        val page = search(array(record(id = 1), record(id = 2, instrumental = true), record(id = 3, plainLyrics = null, syncedLyrics = null)))
        assertEquals(listOf("1", "2", "3"), page.candidates.map { it.recordId })
        assertTrue(page.candidates[0].content is OnlineLyricsContent.Available)
        assertSame(OnlineLyricsContent.Instrumental, page.candidates[1].content)
        assertSame(OnlineLyricsContent.Unavailable, page.candidates[2].content)
        assertEquals(0, page.skippedRecords)
    }

    @Test fun malformedSearchRecordsAreSkippedWithoutFailingTheRest() {
        val page = search(
            array(
                record(id = "bad"),
                record(id = 2),
                LrclibFixtures.json(42),
                LrclibFixtures.json(null),
                record(id = 5, artistName = null)
            )
        )
        assertEquals(listOf("2"), page.candidates.map { it.recordId })
        assertEquals(4, page.skippedRecords)
    }

    @Test fun aSearchWithOnlyMalformedRecordsIsMalformed() {
        assertRejected("only malformed records") { search(array(record(id = null), LrclibFixtures.json("x"))) }
    }

    @Test fun searchResponsesMustBeArrays() {
        listOf("{}", record().toString(), "null", "", "[", "[1,]").forEach { body ->
            assertRejected("Body: $body") { search(body) }
        }
    }

    @Test fun searchResultCountIsBounded() {
        val max = LrclibResponseParser.MAX_SEARCH_RECORDS
        val exactly = search(array(*Array(max) { record(id = it + 1L) }))
        assertEquals(max, exactly.candidates.size)
        assertFalse(exactly.truncated)

        val excessive = search(array(*Array(max + 30) { record(id = it + 1L) }))
        assertEquals(max, excessive.candidates.size)
        assertEquals("The first records are kept", (1..max).map { it.toString() }, excessive.candidates.map { it.recordId })
        assertTrue(excessive.truncated)
        assertEquals(0, excessive.skippedRecords)
    }

    @Test fun descriptionsNeverIncludeLyricsOrMetadata() {
        val candidate = lookup(record().toString())
        val descriptions = listOf(
            candidate.toString(),
            candidate.content.toString(),
            search(array(record())).toString(),
            OnlineLyricsLookupResult.Found(candidate).toString()
        )
        descriptions.forEach { description ->
            assertFalse(description, description.contains("Tide"))
            assertFalse(description, description.contains("Ensemble"))
            assertFalse(description, description.contains("wave"))
        }
    }
}
