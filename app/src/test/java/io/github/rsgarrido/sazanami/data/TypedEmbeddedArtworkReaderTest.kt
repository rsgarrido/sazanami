package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.BACK
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.FRONT
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.LEGACY
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.MEDIA
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Typed front/back identification read from real (generated) MP3, FLAC and M4A containers. */
class TypedEmbeddedArtworkReaderTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private val reader = TypedEmbeddedArtworkReader()

    @Before fun setUp() {
        music = temporary.newFolder("music")
    }

    private fun mp3(version: Int, vararg pictures: ByteArray): File = LyricsAudioFixtures.mp3(
        music,
        name = "v$version-${pictures.size}.mp3",
        version = version,
        frames = LyricsAudioFixtures.defaultId3Frames(version).dropLast(1) + pictures.toList()
    )

    private fun readUnchanged(file: File): TypedEmbeddedArtwork {
        val before = file.readBytes()
        val artwork = requireNotNull(reader.read(file)) { "The file could not be read" }
        assertArrayEquals("Reading must not modify the file", before, file.readBytes())
        return artwork
    }

    @Test fun mp3TypedFrontAndBackAreIdentifiedWhateverTheirOrder() {
        listOf(3, 4).forEach { version ->
            val file = mp3(
                version,
                LyricsAudioFixtures.id3Apic(version, BACK, pictureType = 4, description = "Back side"),
                LyricsAudioFixtures.id3Apic(version, MEDIA, pictureType = 6, description = "Disc"),
                LyricsAudioFixtures.id3Apic(version, FRONT, pictureType = 3)
            )
            val artwork = readUnchanged(file)
            assertEquals(AudioMetadataFormat.MP3, artwork.format)
            assertArrayEquals(FRONT, artwork.front?.bytes)
            assertEquals(EmbeddedArtworkEvidence.TYPED, artwork.front?.evidence)
            assertEquals(3, artwork.front?.pictureType)
            assertArrayEquals(BACK, artwork.back?.bytes)
            assertEquals("Back side", artwork.back?.description)
            assertTrue(artwork.backCoverSupported)
            assertEquals(3, artwork.pictureCount)
        }
    }

    @Test fun mp3LegacyUntypedArtworkIsTheFrontCoverAsBefore() {
        val file = mp3(4, LyricsAudioFixtures.id3Apic(4, LEGACY, pictureType = 0))
        val artwork = readUnchanged(file)
        assertArrayEquals(LEGACY, artwork.front?.bytes)
        assertEquals(EmbeddedArtworkEvidence.FIRST_NON_BACK_PICTURE, artwork.front?.evidence)
        assertNull(artwork.back)
    }

    @Test fun mp3OrdinaryArtworkIsUnchanged() {
        // The default fixture: one PNG front cover, as most files have.
        val file = LyricsAudioFixtures.mp3(music)
        val artwork = readUnchanged(file)
        assertArrayEquals(LyricsAudioFixtures.ARTWORK, artwork.front?.bytes)
        assertNull(artwork.back)
    }

    @Test fun mp3BackCoverAloneIsNeverTheFrontCover() {
        val file = mp3(3, LyricsAudioFixtures.id3Apic(3, BACK, pictureType = 4))
        val artwork = readUnchanged(file)
        assertNull(artwork.front)
        assertArrayEquals(BACK, artwork.back?.bytes)
    }

    @Test fun mp3WithoutPicturesHasNoArtwork() {
        val file = mp3(4)
        val artwork = readUnchanged(file)
        assertNull(artwork.front)
        assertNull(artwork.back)
        assertEquals(0, artwork.pictureCount)
    }

    @Test fun flacTypedFrontAndBackAreIdentified() {
        val file = LyricsAudioFixtures.flac(
            music,
            pictures = listOf(
                LyricsAudioFixtures.flacPicture(BACK, pictureType = 4, description = "Back"),
                LyricsAudioFixtures.flacPicture(LEGACY, pictureType = 0, description = "Other"),
                LyricsAudioFixtures.flacPicture(FRONT, pictureType = 3, description = "Front")
            )
        )
        val artwork = readUnchanged(file)
        assertEquals(AudioMetadataFormat.FLAC, artwork.format)
        assertArrayEquals(FRONT, artwork.front?.bytes)
        assertEquals(EmbeddedArtworkEvidence.TYPED, artwork.front?.evidence)
        assertArrayEquals(BACK, artwork.back?.bytes)
        assertEquals(3, artwork.pictureCount)
    }

    @Test fun flacBackCoverFirstAndUntypedSecondUsesTheUntypedPictureAsFront() {
        val file = LyricsAudioFixtures.flac(
            music,
            pictures = listOf(
                LyricsAudioFixtures.flacPicture(BACK, pictureType = 4),
                LyricsAudioFixtures.flacPicture(LEGACY, pictureType = 0)
            )
        )
        val artwork = readUnchanged(file)
        assertArrayEquals(LEGACY, artwork.front?.bytes)
        assertEquals(EmbeddedArtworkEvidence.FIRST_NON_BACK_PICTURE, artwork.front?.evidence)
        assertArrayEquals(BACK, artwork.back?.bytes)
    }

    @Test fun m4aUsesItsFirstCoverAndReportsNoBackCover() {
        val file = LyricsAudioFixtures.m4a(music, covers = listOf(FRONT, BACK))
        val artwork = readUnchanged(file)
        assertEquals(AudioMetadataFormat.MP4, artwork.format)
        assertArrayEquals(FRONT, artwork.front?.bytes)
        assertEquals(EmbeddedArtworkEvidence.MP4_FIRST_COVER, artwork.front?.evidence)
        assertNull(artwork.front?.pictureType)
        // The second image may well be a back cover, but MP4 cannot say so: never guessed.
        assertNull(artwork.back)
        assertFalse(artwork.backCoverSupported)
        assertEquals(2, artwork.pictureCount)
    }

    @Test fun m4aWithoutCoversHasNoArtwork() {
        val artwork = readUnchanged(LyricsAudioFixtures.m4a(music, covers = emptyList()))
        assertNull(artwork.front)
        assertNull(artwork.back)
    }

    @Test fun explicitExtensionReadsAFileWithoutASuffix() {
        val file = mp3(4, LyricsAudioFixtures.id3Apic(4, FRONT), LyricsAudioFixtures.id3Apic(4, BACK, pictureType = 4))
        val withoutSuffix = File(music, "descriptor").also { file.copyTo(it) }
        val artwork = requireNotNull(reader.read(withoutSuffix, "mp3"))
        assertArrayEquals(FRONT, artwork.front?.bytes)
        assertArrayEquals(BACK, artwork.back?.bytes)
    }

    @Test fun anUnreadableFileGivesNoResult() {
        val broken = File(music, "broken.flac").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        assertNull(reader.read(broken))
    }
}
