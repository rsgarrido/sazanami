package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.net.Uri
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.BACK
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.FRONT
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.LEGACY
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.LEGACY_SECOND
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.MEDIA
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.REPLACEMENT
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
 * Replacing or clearing the front cover through the metadata editor's writer changes only the
 * front cover: back covers, other picture types, their descriptions and order, the text
 * metadata and the audio stay as they were. Where the front cover cannot be told apart, nothing
 * is written. Generated fixtures in a temporary folder only.
 */
class SelectiveFrontArtworkWriteTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var repository: TagEditorRepository

    @Before fun setUp() {
        music = temporary.newFolder("music")
        // Artwork changes are committed through the journaled writer, as in the app.
        val work = temporary.newFolder("work")
        repository = TagEditorRepository(
            EmbeddedLyricsRecovery(work, MetadataFileWriteLocks())::isPending,
            ArtworkMetadataFileWriter(work, playback = PlaybackFileUsage())
        )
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

    private fun replace(file: File) = repository.writeExplicitMetadataPatch(
        mock(Context::class.java), song(file), emptyMap(),
        BatchArtworkExecutionEdit.Replace(EmbeddedArtworkFixtures.replacementArtwork())
    )

    private fun clear(file: File) = repository.writeExplicitMetadataPatch(
        mock(Context::class.java), song(file), emptyMap(), BatchArtworkExecutionEdit.Clear
    )

    private fun pictures(file: File): List<EmbeddedPictureEntry> =
        EmbeddedPictureInventory.list(requireNotNull(MetadataTagIO.readTag(file)))

    private fun mp3(version: Int, vararg pictures: ByteArray): File = LyricsAudioFixtures.mp3(
        music,
        name = "v$version.mp3",
        version = version,
        frames = LyricsAudioFixtures.defaultId3Frames(version).dropLast(1) + pictures.toList()
    )

    private fun assertPicture(entry: EmbeddedPictureEntry, type: Int?, data: ByteArray, description: String? = null) {
        assertEquals(type, entry.pictureType)
        assertArrayEquals(data, entry.data)
        description?.let { assertEquals(it, entry.description) }
    }

    private fun assertContains(haystack: ByteArray, needle: ByteArray) {
        val found = (0..haystack.size - needle.size).any { start ->
            needle.indices.all { haystack[start + it] == needle[it] }
        }
        assertTrue("The audio payload must be unchanged", found)
    }

    // --- MP3 ------------------------------------------------------------------------------------

    @Test fun mp3ReplacingTheFrontKeepsBackAndOtherPicturesInOrder() {
        listOf(3, 4).forEach { version ->
            val file = mp3(
                version,
                LyricsAudioFixtures.id3Apic(version, FRONT, pictureType = 3, description = "Cover"),
                LyricsAudioFixtures.id3Apic(version, BACK, pictureType = 4, description = "Back side"),
                LyricsAudioFixtures.id3Apic(version, MEDIA, pictureType = 6, description = "Disc")
            )
            val tagsBefore = repository.readTags(song(file))

            val result = replace(file)

            assertTrue(result.message, result.wasSuccessful)
            val after = pictures(file)
            assertEquals(3, after.size)
            assertPicture(after[0], 3, REPLACEMENT)
            assertPicture(after[1], 4, BACK, "Back side")
            assertPicture(after[2], 6, MEDIA, "Disc")
            assertEquals(tagsBefore, repository.readTags(song(file)))
            assertContains(file.readBytes(), LyricsAudioFixtures.mpegFrames())
        }
    }

    @Test fun mp3ClearingTheFrontKeepsTheBackCover() {
        val file = mp3(
            4,
            LyricsAudioFixtures.id3Apic(4, BACK, pictureType = 4, description = "Back side"),
            LyricsAudioFixtures.id3Apic(4, FRONT, pictureType = 3)
        )
        val tagsBefore = repository.readTags(song(file))

        val result = clear(file)

        assertTrue(result.message, result.wasSuccessful)
        val after = pictures(file)
        assertEquals(1, after.size)
        assertPicture(after[0], 4, BACK, "Back side")
        assertEquals(tagsBefore, repository.readTags(song(file)))
    }

    @Test fun mp3ClearingTheOnlyFrontRemovesAllArtworkAsBefore() {
        val file = LyricsAudioFixtures.mp3(music)

        assertTrue(clear(file).wasSuccessful)

        assertTrue(pictures(file).isEmpty())
    }

    @Test fun mp3LegacyUntypedFrontIsReplaced() {
        val file = mp3(
            3,
            LyricsAudioFixtures.id3Apic(3, LEGACY, pictureType = 0),
            LyricsAudioFixtures.id3Apic(3, BACK, pictureType = 4)
        )

        assertTrue(replace(file).wasSuccessful)

        val after = pictures(file)
        assertEquals(2, after.size)
        assertPicture(after[0], 3, REPLACEMENT)
        assertPicture(after[1], 4, BACK)
    }

    @Test fun mp3SeveralUntypedPicturesAreAllKeptBehindTheNewFront() {
        val file = mp3(
            4,
            LyricsAudioFixtures.id3Apic(4, LEGACY, pictureType = 0, description = "one"),
            LyricsAudioFixtures.id3Apic(4, LEGACY_SECOND, pictureType = 0, description = "two")
        )

        assertTrue(replace(file).wasSuccessful)

        val after = pictures(file)
        assertEquals(3, after.size)
        assertPicture(after[0], 3, REPLACEMENT)
        assertPicture(after[1], 0, LEGACY, "one")
        assertPicture(after[2], 0, LEGACY_SECOND, "two")
    }

    @Test fun mp3ClearIsRefusedWhenAnotherPictureWouldStillBeShownAsTheFront() {
        val file = mp3(
            4,
            LyricsAudioFixtures.id3Apic(4, FRONT, pictureType = 3),
            LyricsAudioFixtures.id3Apic(4, BACK, pictureType = 4),
            LyricsAudioFixtures.id3Apic(4, MEDIA, pictureType = 6)
        )
        val before = file.readBytes()

        val result = clear(file)

        assertFalse(result.wasSuccessful)
        assertEquals(ExplicitPatchFailureKind.ARTWORK_UNSAFE, result.failureKind)
        assertArrayEquals("A refused change writes nothing", before, file.readBytes())
    }

    @Test fun mp3AddingAFrontToAFileWithOnlyABackCoverKeepsIt() {
        val file = mp3(4, LyricsAudioFixtures.id3Apic(4, BACK, pictureType = 4))

        assertTrue(replace(file).wasSuccessful)

        val after = pictures(file)
        assertEquals(2, after.size)
        assertPicture(after[0], 3, REPLACEMENT)
        assertPicture(after[1], 4, BACK)
    }

    // --- FLAC -----------------------------------------------------------------------------------

    @Test fun flacReplacingTheFrontKeepsOtherPicturesAndMetadata() {
        val file = LyricsAudioFixtures.flac(
            music,
            pictures = listOf(
                LyricsAudioFixtures.flacPicture(BACK, pictureType = 4, description = "Back"),
                LyricsAudioFixtures.flacPicture(FRONT, pictureType = 3, description = "Front"),
                LyricsAudioFixtures.flacPicture(MEDIA, pictureType = 6, description = "Disc")
            )
        )
        val tagsBefore = repository.readTags(song(file))

        val result = replace(file)

        assertTrue(result.message, result.wasSuccessful)
        val after = pictures(file)
        assertEquals(3, after.size)
        assertPicture(after[0], 3, REPLACEMENT)
        assertPicture(after[1], 4, BACK, "Back")
        assertPicture(after[2], 6, MEDIA, "Disc")
        assertEquals(tagsBefore, repository.readTags(song(file)))
        assertContains(file.readBytes(), LyricsAudioFixtures.flacFrames())
    }

    @Test fun flacClearingTheFrontKeepsTheBackCover() {
        val file = LyricsAudioFixtures.flac(
            music,
            pictures = listOf(
                LyricsAudioFixtures.flacPicture(FRONT, pictureType = 3),
                LyricsAudioFixtures.flacPicture(BACK, pictureType = 4, description = "Back")
            )
        )

        assertTrue(clear(file).wasSuccessful)

        val after = pictures(file)
        assertEquals(1, after.size)
        assertPicture(after[0], 4, BACK, "Back")
    }

    @Test fun flacClearIsRefusedForSeveralUntypedPictures() {
        val file = LyricsAudioFixtures.flac(
            music,
            pictures = listOf(
                LyricsAudioFixtures.flacPicture(LEGACY, pictureType = 0),
                LyricsAudioFixtures.flacPicture(LEGACY_SECOND, pictureType = 0)
            )
        )
        val before = file.readBytes()

        val result = clear(file)

        assertEquals(ExplicitPatchFailureKind.ARTWORK_UNSAFE, result.failureKind)
        assertArrayEquals(before, file.readBytes())
    }

    // --- M4A ------------------------------------------------------------------------------------

    @Test fun m4aReplacingTheOnlyCoverReplacesIt() {
        val file = LyricsAudioFixtures.m4a(music)
        val tagsBefore = repository.readTags(song(file))

        val result = replace(file)

        assertTrue(result.message, result.wasSuccessful)
        val after = pictures(file)
        assertEquals(1, after.size)
        assertPicture(after[0], null, REPLACEMENT)
        assertEquals(tagsBefore, repository.readTags(song(file)))
    }

    @Test fun m4aReplacingTheFrontKeepsLaterCoversInOrder() {
        val file = LyricsAudioFixtures.m4a(music, covers = listOf(FRONT, BACK, MEDIA))

        val result = replace(file)

        assertTrue(result.message, result.wasSuccessful)
        val after = pictures(file)
        assertEquals(3, after.size)
        assertPicture(after[0], null, REPLACEMENT)
        assertPicture(after[1], null, BACK)
        assertPicture(after[2], null, MEDIA)
    }

    @Test fun m4aClearIsRefusedWhenItHasSeveralCovers() {
        val file = LyricsAudioFixtures.m4a(music, covers = listOf(FRONT, BACK))
        val before = file.readBytes()

        val result = clear(file)

        assertFalse(result.wasSuccessful)
        assertEquals(ExplicitPatchFailureKind.ARTWORK_UNSAFE, result.failureKind)
        assertArrayEquals(before, file.readBytes())
    }

    @Test fun m4aClearingItsOnlyCoverRemovesIt() {
        val file = LyricsAudioFixtures.m4a(music)

        assertTrue(clear(file).wasSuccessful)

        assertTrue(pictures(file).isEmpty())
    }

    // --- Verification ---------------------------------------------------------------------------

    @Test fun verificationRejectsALostOrReorderedPicture() {
        val file = mp3(
            4,
            LyricsAudioFixtures.id3Apic(4, FRONT, pictureType = 3),
            LyricsAudioFixtures.id3Apic(4, BACK, pictureType = 4),
            LyricsAudioFixtures.id3Apic(4, MEDIA, pictureType = 6)
        )
        val tag = requireNotNull(MetadataTagIO.readTag(file))
        val entries = EmbeddedPictureInventory.list(tag)
        val expected = FrontArtworkExpectation(entries[0].contentSha256, entries.drop(1).map(EmbeddedPictureEntry::signature))
        assertTrue(EmbeddedFrontArtworkEditor.verify(tag, expected))
        assertFalse(EmbeddedFrontArtworkEditor.verify(tag, expected.copy(preservedSignatures = expected.preservedSignatures.reversed())))
        assertFalse(EmbeddedFrontArtworkEditor.verify(tag, expected.copy(preservedSignatures = expected.preservedSignatures.take(1))))
        assertFalse(EmbeddedFrontArtworkEditor.verify(tag, expected.copy(newFrontSha256 = sha256Hex(REPLACEMENT))))
    }
}
