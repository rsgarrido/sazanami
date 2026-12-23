package io.github.rsgarrido.sazanami.data

import org.jaudiotagger.tag.FieldKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdvancedMetadataEditingTest {
    @Test
    fun `untouched multi-values create no patch while explicit edit uses semicolon policy`() {
        val original = EditableSongTags(
            title = "Title",
            artist = "Artist One; Artist Two",
            album = "Album",
            trackNumber = "1",
            year = "2026",
            genre = "Rock; Alternative",
            composer = "Composer One; Composer Two"
        )

        assertTrue(original.changedFieldsFrom(original).isEmpty())

        val edits = original.copy(genre = "Jazz; Fusion ; ; Contemporary")
            .changedFieldsFrom(original)

        assertEquals(setOf(FieldKey.GENRE), edits.keys)
        assertEquals(
            listOf("Jazz", "Fusion", "Contemporary"),
            edits[FieldKey.GENRE]?.values
        )
    }

    @Test
    fun `album artist and track-disc totals use normalized field patches`() {
        val original = EditableSongTags("Title", "Artist", "Album", "2", "2026")
        val edits = original.copy(
            albumArtist = "Album Artist One; Album Artist Two",
            trackTotal = "12",
            discNumber = "1",
            discTotal = "2"
        ).changedFieldsFrom(original)

        assertEquals(
            listOf("Album Artist One", "Album Artist Two"),
            edits[FieldKey.ALBUM_ARTIST]?.values
        )
        assertEquals(listOf("12"), edits[FieldKey.TRACK_TOTAL]?.values)
        assertEquals(listOf("1"), edits[FieldKey.DISC_NO]?.values)
        assertEquals(listOf("2"), edits[FieldKey.DISC_TOTAL]?.values)
    }

    @Test
    fun `capabilities expose advanced fields only for writable metadata formats`() {
        val supportedFormats = listOf(
            AudioMetadataFormat.MP3,
            AudioMetadataFormat.FLAC,
            AudioMetadataFormat.MP4,
            AudioMetadataFormat.OGG,
            AudioMetadataFormat.WAV,
            AudioMetadataFormat.AIFF
        )

        supportedFormats.forEach { format ->
            EditableMetadataField.entries.forEach { field ->
                assertTrue("$format should support $field", format.editorCapabilities().supports(field))
            }
        }
        EditableMetadataField.entries.forEach { field ->
            assertFalse(AudioMetadataFormat.UNKNOWN.editorCapabilities().supports(field))
        }
    }
}
