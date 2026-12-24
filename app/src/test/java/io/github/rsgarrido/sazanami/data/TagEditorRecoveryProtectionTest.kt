package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.net.Uri
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock

/**
 * In-app metadata edits leave a file with an unresolved interrupted write untouched, and
 * edit every other file as before. Generated fixtures in a temporary folder only.
 */
class TagEditorRecoveryProtectionTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private lateinit var repository: TagEditorRepository

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
        repository = TagEditorRepository(
            EmbeddedLyricsRecovery(work, MetadataFileWriteLocks())::isPending,
            ArtworkMetadataFileWriter(work, playback = PlaybackFileUsage())
        )
    }

    /** Leaves an unresolved journal for [file], as an interrupted lyrics write would. */
    private fun pendingRecoveryFor(file: File) {
        val directory = File(work, "journal").apply { mkdirs() }
        file.copyTo(File(directory, "original.mp3"))
        EmbeddedLyricsWriteJournal(file.absolutePath, EmbeddedLyricsTargetIdentity.UNKNOWN, file.length(), "0".repeat(64),
            file.length(), "1".repeat(64), 1).write(directory)
    }

    private fun song(file: File) = Song(
        id = 1L,
        title = "Synthetic",
        artist = "Synthetic Artist",
        album = "Synthetic Album",
        trackNumber = 0,
        duration = 100L,
        uri = mock(Uri::class.java),
        filePath = file.absolutePath,
        folderPath = file.parent.orEmpty(),
        albumArtUri = null,
        displayName = file.name
    )

    private val edit = EditableSongTags(title = "Edited", artist = "Edited artist", album = "Edited album", trackNumber = "3", year = "2026")

    /**
     * As the editor builds an edit: the file's current values with only the title changed. (A bare
     * [EditableSongTags] would also clear the fixture's track total and comment.)
     */
    private fun titleEdit(repository: TagEditorRepository, file: File) =
        repository.readTags(song(file)).copy(title = "Edited")

    private fun save(repository: TagEditorRepository, file: File, tags: EditableSongTags) =
        repository.writeTagsAndArtwork(mock(Context::class.java), song(file), tags, artworkUri = null)

    @Test fun aFileWithPendingRecoveryIsNotEditedAndTheReasonIsDistinct() {
        val file = LyricsAudioFixtures.mp3(music)
        val before = file.readBytes()
        pendingRecoveryFor(file)

        val single = save(repository, file, edit)
        val batch = repository.writeExplicitMetadataPatch(mock(Context::class.java), song(file), emptyMap(), BatchArtworkExecutionEdit.Untouched)

        assertEquals(TagEditorOutcome.RECOVERY_PENDING, single.outcome)
        assertFalse(single.wasSuccessful)
        assertFalse(batch.wasSuccessful)
        assertEquals(ExplicitPatchFailureKind.RECOVERY_PENDING, batch.failureKind)
        assertArrayEquals(before, file.readBytes())
        // The kept copy is untouched too.
        assertTrue(File(work, "journal/original.mp3").readBytes().contentEquals(before))
    }

    @Test fun otherFilesAreEditedAsBefore() {
        val blocked = LyricsAudioFixtures.mp3(music, name = "blocked.mp3")
        val other = LyricsAudioFixtures.mp3(music, name = "other.mp3")
        pendingRecoveryFor(blocked)

        val result = save(repository, other, titleEdit(repository, other))

        assertTrue(result.outcome.name, result.wasSuccessful)
        val tag = MetadataTagIO.readTag(other, "mp3")!!
        assertEquals("Edited", tag.getFirst(org.jaudiotagger.tag.FieldKey.TITLE))
        // Fields the edit left alone are preserved.
        // Normalized as the editor's own verification reads values.
        fun value(key: org.jaudiotagger.tag.FieldKey) = tag.getFirst(key).trim().trimEnd('\u0000').trim()
        assertEquals("Synthetic Artist", value(org.jaudiotagger.tag.FieldKey.ARTIST))
        assertEquals("A comment that must survive", value(org.jaudiotagger.tag.FieldKey.COMMENT))
    }

    @Test fun withoutTheJournaledWriterNothingIsEverWritten() {
        val file = LyricsAudioFixtures.mp3(music)
        val before = file.readBytes()
        val reader = TagEditorRepository()

        val single = save(reader, file, titleEdit(reader, file))
        val batch = reader.writeExplicitMetadataPatch(
            mock(Context::class.java), song(file),
            mapOf(org.jaudiotagger.tag.FieldKey.TITLE to MetadataTextEdit(listOf("Edited"))), BatchArtworkExecutionEdit.Untouched
        )

        assertEquals(TagEditorOutcome.ARTWORK_NOT_SAVED, single.outcome)
        assertFalse(single.wasSuccessful)
        assertFalse(batch.wasSuccessful)
        assertArrayEquals(before, file.readBytes())
    }
}
