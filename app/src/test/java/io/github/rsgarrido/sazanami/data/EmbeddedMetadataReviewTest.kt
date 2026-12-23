package io.github.rsgarrido.sazanami.data

import java.io.File
import org.jaudiotagger.tag.FieldKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What a comparison is told a file holds. Generated fixtures in a temporary folder only. */
class EmbeddedMetadataReviewTest {
    @get:Rule val folder = TemporaryFolder()

    private fun read(file: File): ReviewedEmbeddedMetadata {
        val review = EmbeddedMetadataReviewer.review(file)
        assertTrue("Expected values, got $review", review is EmbeddedMetadataReview.Read)
        return (review as EmbeddedMetadataReview.Read).metadata
    }

    private fun flac(vararg comments: Pair<String, String>) = LyricsAudioFixtures.flac(folder.root, comments = comments.toList())

    private fun mp3(version: Int, vararg frames: Pair<String, String>) = LyricsAudioFixtures.mp3(
        folder.root, version = version, id3v1 = false, frames = frames.map { (id, text) -> LyricsAudioFixtures.id3Text(version, id, text) }
    )

    @Test fun onlyWhatTheFileItselfHoldsIsReported() {
        val file = flac("TITLE" to "Synthetic Wave", "DATE" to "1998-10")
        val song = AlbumArtworkFixtures.song(1, "Music/Library album", album = "Library album").copy(filePath = file.absolutePath)
        val before = file.readBytes()
        val reviewed = (EmbeddedMetadataReviewer.review(song) as EmbeddedMetadataReview.Read).metadata
        assertEquals(listOf("Synthetic Wave"), reviewed.valuesOf(ReviewedMetadataField.TITLE))
        assertEquals(listOf("1998-10"), reviewed.valuesOf(ReviewedMetadataField.DATE))
        assertEquals("Not the library's fallback", emptyList<String>(), reviewed.valuesOf(ReviewedMetadataField.ALBUM))
        assertEquals("Nor its artist", emptyList<String>(), reviewed.valuesOf(ReviewedMetadataField.ARTIST))
        assertArrayEquals(before, file.readBytes())
        assertFalse("No values in logs", "Wave" in reviewed.toString())
    }

    @Test fun everyStoredValueIsReportedAlsoWhereEditorsShowTheFirst() {
        val reviewed = read(
            flac("TITLE" to "First title", "TITLE" to "Second title", "ARTIST" to "A", "ARTIST" to "B", "DATE" to "1998", "DATE" to "2018")
        )
        assertEquals(listOf("First title", "Second title"), reviewed.valuesOf(ReviewedMetadataField.TITLE))
        assertEquals(listOf("A", "B"), reviewed.valuesOf(ReviewedMetadataField.ARTIST))
        assertEquals(listOf("1998", "2018"), reviewed.valuesOf(ReviewedMetadataField.DATE))
    }

    @Test fun theBaselineIsTheOneEditsAreGuardedWith() {
        val file = flac("TITLE" to "Synthetic Wave")
        val baseline = read(file).baseline
        assertEquals(EmbeddedTagContents.read(file).baseline(AudioFileRevision.of(file)!!), baseline)
        flac("TITLE" to "Another, longer title")
        assertFalse(read(file).baseline.agreesWith(baseline))
    }

    @Test fun missingAndUnreadableFilesAreNeverTakenForEmptyOnes() {
        assertSame(EmbeddedMetadataReview.Missing, EmbeddedMetadataReviewer.review(File(folder.root, "gone.flac")))
        val broken = folder.newFile("broken.flac").apply { writeBytes(ByteArray(64) { 7 }) }
        assertSame(EmbeddedMetadataReview.Unreadable, EmbeddedMetadataReviewer.review(broken))
    }

    @Test fun datesAreOnlyHeldInThePrecisionTheTagHasAPlaceFor() {
        val v3 = read(mp3(3, "TIT2" to "Title", "TYER" to "1998"))
        assertEquals(listOf(true, false, true), listOf("1998", "1998-10", "1998-10-05").map(v3::canHoldDate))
        val v4 = read(mp3(4, "TIT2" to "Title"))
        assertEquals(listOf(true, true, true, false), listOf("1998", "1998-10", "1998-10-05", "1998-13").map(v4::canHoldDate))
        val withoutTag = read(LyricsAudioFixtures.mp3(folder.root, "untagged.mp3", id3v2 = false, id3v1 = false))
        assertTrue("A new tag is made in the version its date needs", withoutTag.canHoldDate("1998-10"))
        assertTrue(read(flac("TITLE" to "Title")).canHoldDate("1998-10"))
    }

    @Test fun whatAnId3TagCanHoldIsWhatTheWriterStores() {
        for (version in 2..4) for (date in listOf("1998", "1998-10", "1998-10-05", "1998-13", "1998-00", "98", "")) {
            val stores = runCatching {
                Id3TagEdit(mapOf(FieldKey.YEAR to MetadataTextEdit(listOf(date)))).applyTo(Id3StoredTag(version, 0, emptyList()))
            }.isSuccess
            assertEquals("ID3v2.$version \"$date\"", stores, Id3TagEdit.canHoldDate(version, date))
        }
    }
}
