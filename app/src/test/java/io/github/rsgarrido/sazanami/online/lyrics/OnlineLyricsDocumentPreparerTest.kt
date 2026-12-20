package io.github.rsgarrido.sazanami.online.lyrics

import io.github.rsgarrido.sazanami.lyrics.LrcParser
import io.github.rsgarrido.sazanami.lyrics.LyricCueContent
import io.github.rsgarrido.sazanami.lyrics.LyricsDocument
import io.github.rsgarrido.sazanami.lyrics.LyricsDocumentTransfer
import io.github.rsgarrido.sazanami.lyrics.LyricsEditingLimits
import io.github.rsgarrido.sazanami.lyrics.LyricsLimits
import io.github.rsgarrido.sazanami.lyrics.LyricsTiming
import io.github.rsgarrido.sazanami.online.OnlineContentType
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFormat.PLAIN
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFormat.SYNCED
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparationProblem.EMPTY
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparationProblem.FORMAT_UNAVAILABLE
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparationProblem.INSTRUMENTAL
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparationProblem.INVALID_CHARACTERS
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparationProblem.INVALID_OFFSET
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparationProblem.LYRICS_UNAVAILABLE
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparationProblem.NOT_SYNCHRONIZED
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparationProblem.TOO_LARGE
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparationProblem.UNEXPECTED_TIMING
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Synthetic lyrics only; nothing here was obtained from a provider. */
class OnlineLyricsDocumentPreparerTest {
    private val parser = LrcParser()
    private val preparer = OnlineLyricsDocumentPreparer(parser)

    private val plainText = "First line\n\n  Second \u2014 \u00abline\u00bb\r\nThird \u6ce2 \uD83C\uDF0A"
    private val syncedText = "[ar:Sazanami Test Ensemble]\n[offset:250]\n[00:01.00]First \u6ce2\r\n[00:03.50]Second \uD83C\uDF0A"

    private fun candidate(plain: String? = plainText, synced: String? = syncedText, recordId: String = "3141") =
        OnlineLyricsCandidate(LrclibProvider.ID, recordId, "Tide", "Ensemble", null, 215_000L,
            OnlineLyricsContent.Available(plain, synced))

    private fun candidate(content: OnlineLyricsContent) =
        OnlineLyricsCandidate(LrclibProvider.ID, "3141", "Tide", "Ensemble", null, 215_000L, content)

    private fun ready(preparation: OnlineLyricsPreparation): PreparedOnlineLyrics {
        if (preparation !is OnlineLyricsPreparation.Ready) fail("Expected Ready, got $preparation")
        return (preparation as OnlineLyricsPreparation.Ready).lyrics
    }

    private fun assertRejected(expected: OnlineLyricsPreparationProblem, preparation: OnlineLyricsPreparation?) {
        assertTrue("Expected $expected, got $preparation", preparation is OnlineLyricsPreparation.Rejected)
        assertEquals(expected, (preparation as OnlineLyricsPreparation.Rejected).problem)
    }

    // --- Valid documents -----------------------------------------------------------------------

    @Test fun plainLyricsKeepTheirExactTextAndLineBreaks() {
        val prepared = ready(preparer.prepare(candidate(), PLAIN))
        assertEquals(LyricsTiming.PLAIN, prepared.timing)
        assertEquals(plainText, prepared.source.originalText)
        assertArrayEquals(plainText.toByteArray(Charsets.UTF_8), prepared.source.serializeUnchanged())
        assertEquals(listOf("\n", "\n", "\r\n", ""), prepared.source.lines.map { it.newline })
        val document = prepared.document as LyricsDocument.Unsynced
        assertEquals(
            listOf("First line", "", "  Second \u2014 \u00abline\u00bb", "Third \u6ce2 \uD83C\uDF0A"),
            document.lines.map { it.text }
        )
    }

    @Test fun synchronizedLyricsKeepTheOriginalLrcIncludingOffsetAndMetadata() {
        val prepared = ready(preparer.prepare(candidate(), SYNCED))
        assertEquals(LyricsTiming.LINE, prepared.timing)
        assertEquals(syncedText, prepared.source.originalText)
        assertArrayEquals(syncedText.toByteArray(Charsets.UTF_8), prepared.source.serializeUnchanged())
        assertEquals(250L, prepared.source.metadata.offsetMs)
        assertEquals("Sazanami Test Ensemble", prepared.source.metadata.artist)
        val cues = (prepared.document as LyricsDocument.Synced).cues
        assertEquals(listOf(1_250L, 3_750L), cues.map { it.timestampMs })
        assertEquals(listOf(1_000L, 3_500L), cues.map { it.sourceTimestampMs })
        assertEquals(
            listOf("First \u6ce2", "Second \uD83C\uDF0A"),
            cues.map { (it.content as LyricCueContent.Text).text }
        )
    }

    @Test fun preparedDocumentsMatchTheExistingParserAndEditorImport() {
        listOf(PLAIN to plainText, SYNCED to syncedText, SYNCED to LrclibFixtures.SYNCED).forEach { (format, text) ->
            val prepared = ready(preparer.prepare(candidate(plain = text, synced = text.takeIf { format == SYNCED }), format))
            val direct = parser.project(parser.parseSource(text))
            assertEquals(direct.javaClass, prepared.document.javaClass)
            assertEquals(direct.metadata, prepared.document.metadata)
            if (direct is LyricsDocument.Synced) {
                val cues = (prepared.document as LyricsDocument.Synced).cues
                assertEquals(direct.cues.map { it.timestampMs to it.content }, cues.map { it.timestampMs to it.content })
                assertEquals(direct.cues.map { it.segments }, cues.map { it.segments })
            }
            // The same bytes pass the editor's own bounded import validation.
            LyricsDocumentTransfer.read(prepared.source.serializeUnchanged().inputStream())
        }
    }

    @Test fun supportedInlineWordTimingIsPreservedNotGenerated() {
        val prepared = ready(preparer.prepare(candidate(synced = LrclibFixtures.SYNCED), SYNCED))
        assertEquals(LyricsTiming.WORD, prepared.timing)
        assertEquals(LrclibFixtures.SYNCED, prepared.source.originalText)

        // Line-synchronized text never gains word timing.
        assertTrue((ready(preparer.prepare(candidate(), SYNCED)).document as LyricsDocument.Synced).cues.all { it.segments.isEmpty() })
    }

    @Test fun partiallyMalformedSynchronizedLyricsFollowExistingLocalBehavior() {
        val text = "[00:01.00]Good line\n[xx:yy]Unsupported line"
        val prepared = ready(preparer.prepare(candidate(synced = text), SYNCED))
        assertEquals(text, prepared.source.originalText)
        assertEquals(1, (prepared.document as LyricsDocument.Synced).cues.size)
        assertTrue(prepared.source.diagnostics.isNotEmpty())
    }

    @Test fun providerProvenanceIsPreserved() {
        val prepared = ready(preparer.prepare(candidate(recordId = "271828"), SYNCED))
        assertEquals(OnlineLyricsProvenance(LrclibProvider.ID, "271828", SYNCED), prepared.provenance)
        assertEquals(PLAIN, ready(preparer.prepare(candidate(), PLAIN)).provenance.format)
        assertFalse("Never includes lyrics", prepared.toString().contains("First"))
    }

    @Test fun parsedProviderRecordsPrepareEndToEnd() {
        val record = LrclibResponseParser.parseLookup(
            LrclibFixtures.record().toString().toByteArray(Charsets.UTF_8),
            OnlineContentType.parse("application/json")
        )
        val prepared = preparer.prepareOffered(record)
        assertEquals(LrclibFixtures.PLAIN, ready(prepared.getValue(PLAIN)).source.originalText)
        assertEquals(LrclibFixtures.SYNCED, ready(prepared.getValue(SYNCED)).source.originalText)
        assertEquals("3141", ready(prepared.getValue(SYNCED)).provenance.recordId)
    }

    // --- Formats -------------------------------------------------------------------------------

    @Test fun bothFormatsArePreparedIndependently() {
        val prepared = preparer.prepareOffered(candidate())
        assertEquals(listOf(PLAIN, SYNCED), prepared.keys.toList())
        assertEquals(LyricsTiming.PLAIN, ready(prepared.getValue(PLAIN)).timing)
        assertEquals(LyricsTiming.LINE, ready(prepared.getValue(SYNCED)).timing)
    }

    @Test fun malformedSynchronizedLyricsLeaveValidPlainLyricsUsable() {
        val prepared = preparer.prepareOffered(candidate(synced = "[aa:bb]First\n[1:2]Second\nThird"))
        assertRejected(NOT_SYNCHRONIZED, prepared[SYNCED])
        assertEquals(plainText, ready(prepared.getValue(PLAIN)).source.originalText)
    }

    @Test fun onlyOfferedFormatsArePrepared() {
        assertEquals(setOf(PLAIN), preparer.prepareOffered(candidate(synced = null)).keys)
        assertEquals(setOf(SYNCED), preparer.prepareOffered(candidate(plain = null)).keys)
    }

    @Test fun anUnavailableFormatIsNeverReplacedByTheOther() {
        assertRejected(FORMAT_UNAVAILABLE, preparer.prepare(candidate(synced = null), SYNCED))
        assertRejected(FORMAT_UNAVAILABLE, preparer.prepare(candidate(plain = null), PLAIN))
    }

    @Test fun synchronizedLabelWithoutTimestampsIsNotSynchronized() {
        assertRejected(NOT_SYNCHRONIZED, preparer.prepare(candidate(synced = "Just words\nwithout timing"), SYNCED))
        assertRejected(NOT_SYNCHRONIZED, preparer.prepare(candidate(synced = "[ar:Someone]\n[offset:100]"), SYNCED))
    }

    @Test fun plainLabelWithTimestampsIsNotPresentedAsPlain() {
        assertRejected(UNEXPECTED_TIMING, preparer.prepare(candidate(plain = "[00:01.00]Timed line"), PLAIN))
    }

    // --- Unusable documents --------------------------------------------------------------------

    @Test fun emptyAndWhitespaceOnlyLyricsAreRejected() {
        assertRejected(EMPTY, preparer.prepare(candidate(plain = ""), PLAIN))
        assertRejected(EMPTY, preparer.prepare(candidate(plain = " \n\t\r\n "), PLAIN))
        assertRejected(EMPTY, preparer.prepare(candidate(synced = "  \n"), SYNCED))
        // Parsing succeeds, but timestamps over blank lines are not lyrics.
        assertRejected(EMPTY, preparer.prepare(candidate(synced = "[00:01.00]\n[00:02.00]  "), SYNCED))
        // Only lines the parser does not display.
        assertRejected(EMPTY, preparer.prepare(candidate(plain = "[ar:Someone]\n[unsupported"), PLAIN))
    }

    @Test fun oversizedDocumentsAreRejectedAtTheEditorsLimits() {
        val tooManyCharacters = "a".repeat(LyricsEditingLimits.DOCUMENT_BYTES + 1)
        assertRejected(TOO_LARGE, preparer.prepare(candidate(plain = tooManyCharacters), PLAIN))

        // Fewer characters than the limit, but more UTF-8 bytes.
        val tooManyBytes = "\u6ce2".repeat(LyricsEditingLimits.DOCUMENT_BYTES / 3 + 1)
        assertTrue(tooManyBytes.length < LyricsEditingLimits.DOCUMENT_BYTES)
        assertRejected(TOO_LARGE, preparer.prepare(candidate(plain = tooManyBytes), PLAIN))

        // Within the byte limit, beyond the parser's line limit.
        val tooManyLines = "a\n".repeat(LyricsLimits.LINES + 1)
        assertTrue(tooManyLines.length < LyricsEditingLimits.DOCUMENT_BYTES)
        assertRejected(TOO_LARGE, preparer.prepare(candidate(plain = tooManyLines), PLAIN))

        // Within the byte limit, beyond the parser's line-length limit.
        val longLine = "a".repeat(LyricsLimits.LINE_CHARACTERS + 1)
        assertRejected(TOO_LARGE, preparer.prepare(candidate(plain = longLine), PLAIN))
        val belowLimit = ("a".repeat(1_000) + "\n").repeat(200)
        ready(preparer.prepare(candidate(plain = belowLimit), PLAIN))
    }

    @Test fun invalidCharactersAreRejectedRatherThanReplaced() {
        assertRejected(INVALID_CHARACTERS, preparer.prepare(candidate(plain = "Line\u0001two"), PLAIN))
        assertRejected(INVALID_CHARACTERS, preparer.prepare(candidate(plain = "Line\u0000two"), PLAIN))
        assertRejected(INVALID_CHARACTERS, preparer.prepare(candidate(plain = "Broken \uD800 surrogate"), PLAIN))
        assertRejected(INVALID_CHARACTERS, preparer.prepare(candidate(plain = "Broken \uDC00 surrogate"), PLAIN))
        // Tabs are ordinary lyrics text.
        ready(preparer.prepare(candidate(plain = "Tab\tseparated"), PLAIN))
    }

    @Test fun invalidOffsetsAreRejectedAsTheEditorDoes() {
        assertRejected(INVALID_OFFSET, preparer.prepare(candidate(synced = "[offset:soon]\n[00:01.00]Line"), SYNCED))
        assertEquals(-250L, ready(preparer.prepare(candidate(synced = "[offset:-250]\n[00:01.00]Line"), SYNCED)).source.metadata.offsetMs)
    }

    @Test fun instrumentalAndUnavailableRecordsProduceNoDocument() {
        OnlineLyricsFormat.entries.forEach { format ->
            assertRejected(INSTRUMENTAL, preparer.prepare(candidate(OnlineLyricsContent.Instrumental), format))
            assertRejected(LYRICS_UNAVAILABLE, preparer.prepare(candidate(OnlineLyricsContent.Unavailable), format))
        }
        assertTrue(preparer.prepareOffered(candidate(OnlineLyricsContent.Instrumental)).isEmpty())
        assertTrue(preparer.prepareOffered(candidate(OnlineLyricsContent.Unavailable)).isEmpty())
    }
}
