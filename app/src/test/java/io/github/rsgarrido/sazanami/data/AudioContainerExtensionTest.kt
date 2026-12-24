package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.net.Uri
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.REPLACEMENT
import io.github.rsgarrido.sazanami.lyrics.FileEmbeddedLyricsReader
import java.io.File
import java.nio.ByteBuffer
import org.jaudiotagger.audio.wav.WavOptions
import org.jaudiotagger.audio.wav.WavSaveOptions
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.TagOptionSingleton
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock

/**
 * What a file is decides whether and how it is written, not what it is named: one that is certainly
 * another container than its extension says is refused as that, for good, and is neither changed nor
 * renamed. Generated fixtures in a temporary folder only.
 */
class AudioContainerExtensionTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private val playback = PlaybackFileUsage()
    private val titleEdit = mapOf(FieldKey.TITLE to MetadataTextEdit(listOf("Edited title")))
    private val newFront = BatchArtworkExecutionEdit.Replace(EmbeddedArtworkFixtures.replacementArtwork())

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
        // As the tag editor configures them.
        TagOptionSingleton.getInstance().apply {
            setWavOptions(WavOptions.READ_ID3_UNLESS_ONLY_INFO)
            setWavSaveOptions(WavSaveOptions.SAVE_BOTH)
        }
    }

    private fun repository() = TagEditorRepository(
        EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)::isPending, ArtworkMetadataFileWriter(work, playback = playback)
    )

    private fun lyricsWriter() = EmbeddedLyricsFileWriter(work, MetadataFileWriteLocks(), FileEmbeddedLyricsReader(), playback = playback)

    private fun song(file: File) = Song(
        id = file.name.hashCode().toLong(),
        title = "Fallback title",
        artist = "Fallback artist",
        album = "Fallback album",
        trackNumber = 0,
        duration = 100L,
        uri = mock(Uri::class.java),
        filePath = file.absolutePath,
        folderPath = file.parent.orEmpty(),
        albumArtUri = null,
        displayName = file.name
    )

    private fun batch(file: File, edits: Map<FieldKey, MetadataTextEdit>, artwork: BatchArtworkExecutionEdit = BatchArtworkExecutionEdit.Untouched) =
        repository().writeExplicitMetadataPatch(mock(Context::class.java), song(file), edits, artwork)

    private fun single(file: File): TagEditorResult = repository().writeTagsAndArtwork(
        mock(Context::class.java), song(file), repository().readTags(song(file)).copy(title = "Edited title"), artworkUri = null
    )

    private fun File.named(name: String) = copyTo(File(music, name))

    /** One file of every container, by the name it is reported under. */
    private fun containers(): Map<String, File> {
        val originals = temporary.newFolder()
        return mapOf(
            "MP4" to LyricsAudioFixtures.m4a(originals),
            "MP3" to LyricsAudioFixtures.mp3(originals),
            "FLAC" to LyricsAudioFixtures.flac(originals),
            "WAV" to ArtworkContainerFixtures.wav(originals),
            "AIFF" to ArtworkContainerFixtures.aiff(originals),
            "Ogg" to ArtworkContainerFixtures.oggVorbis(originals)
        )
    }

    private fun assertMismatchRefused(file: File, contents: String) {
        val before = file.readBytes()
        file.setLastModified(1_600_000_000_000)
        val modified = file.lastModified()

        assertEquals("${file.name}: $contents", TagEditorResult(TagEditorOutcome.EXTENSION_MISMATCH, file.extension, contents), single(file))
        listOf(batch(file, titleEdit), batch(file, emptyMap(), newFront), batch(file, titleEdit, newFront)).forEach { refused ->
            assertEquals("${file.name}: ${refused.message}", ExplicitPatchFailureKind.EXTENSION_MISMATCH, refused.failureKind)
            assertEquals("Not retried", BatchTargetStatus.UNSUPPORTED, refused.failureKind.toTargetStatus())
        }
        assertEquals(file.name, FrontArtworkInspection.UnsupportedFormat, repository().frontArtworkFiles().inspect(song(file), AlbumArtworkSide.FRONT))
        if (EmbeddedLyricsFileFormat.forExtension(file.extension) != null) {
            val lyrics = lyricsWriter().inspect(file, false) as EmbeddedLyricsInspection.NotWritable
            assertEquals(file.name, EmbeddedLyricsWriteProblem.EXTENSION_MISMATCH, lyrics.problem)
        }
        assertArrayEquals("${file.name}: byte for byte as it was", before, file.readBytes())
        assertEquals("${file.name}: never opened for writing", modified, file.lastModified())
        assertTrue("${file.name}: nothing is left behind", work.list()!!.isEmpty())
        assertTrue(file.name, file.name in music.list()!!)
    }

    // --- Mislabeled files -----------------------------------------------------------------------------

    @Test fun aFileNamedLikeAnotherContainerIsRefusedForThat() {
        val kinds = mapOf("MP4" to "m4a", "MP3" to "mp3", "FLAC" to "flac", "WAV" to "wav", "AIFF" to "aiff", "Ogg" to "ogg")
        containers().forEach { (contents, original) ->
            kinds.filterKeys { it != contents }.values.forEach { extension ->
                assertMismatchRefused(original.named("${contents.lowercase()}-as.$extension"), contents)
            }
        }
    }

    @Test fun rawAacNamedMp3IsNotTakenForMpegAudio() {
        // Two ADTS frames; their first bytes differ from an MP3 frame's in the layer alone.
        val frame = byteArrayOf(0xff.toByte(), 0xf1.toByte(), 0x50, 0x80.toByte(), 0x03, 0xff.toByte(), 0xfc.toByte()) + ByteArray(24)
        val bare = File(music, "bare.mp3").apply { writeBytes(frame + frame) }
        val tagged = File(music, "tagged.mp3").apply { writeBytes(ArtworkContainerFixtures.defaultId3() + frame + frame) }
        listOf(bare, tagged).forEach { assertMismatchRefused(it, "AAC") }
    }

    @Test fun aFragmentedDownloadNamedMp3IsRefusedAsWhatItIs() {
        fun box(type: String, body: ByteArray) = ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(type.toByteArray()).put(body).array()
        val file = File(music, "download.mp3").apply {
            writeBytes(box("ftyp", "iso5\u0000\u0000\u0002\u0000iso5iso6mp41".toByteArray(Charsets.ISO_8859_1)) + box("moov", ByteArray(0)) + box("moof", ByteArray(0)))
        }
        assertMismatchRefused(file, "MP4")
    }

    @Test fun filesThatMayBeWhatTheyAreNamedAreNotJudged() {
        containers().values.forEach { file ->
            assertNull(file.name, DetectedAudioContainer.conflictWith(file, AudioContainerKind.forExtension(file.extension)!!))
        }
        // An ID3 tag says nothing about what follows it.
        val tagged = File(music, "tagged.flac").apply {
            writeBytes(ArtworkContainerFixtures.defaultId3() + LyricsAudioFixtures.flac(temporary.newFolder()).readBytes())
        }
        assertNull(DetectedAudioContainer.conflictWith(tagged, AudioContainerKind.FLAC))
        val unknown = listOf(ByteArray(0), ByteArray(5), ByteArray(64) { it.toByte() }, ArtworkContainerFixtures.defaultId3())
        unknown.forEachIndexed { index, bytes ->
            val file = File(music, "unknown-$index.mp3").apply { writeBytes(bytes) }
            AudioContainerKind.entries.forEach { assertNull("$index as $it", DetectedAudioContainer.conflictWith(file, it)) }
        }
        assertNull(DetectedAudioContainer.conflictWith(File(music, "missing.mp3"), AudioContainerKind.MP3))
    }

    // --- Extensions -----------------------------------------------------------------------------------

    /** [file] as an uncompressed AIFF-C file. */
    private fun aifc(file: File, name: String): File {
        val chunks = ArtworkContainerFixtures.chunks(file, littleEndian = false).map { (id, stored) ->
            // The compression type and its empty name.
            val body = if (id == "COMM") stored + "NONE".toByteArray() + byteArrayOf(0, 0) else stored
            id.toByteArray() + ByteBuffer.allocate(4).putInt(body.size).array() + body + ByteArray(body.size % 2)
        }.reduce(ByteArray::plus)
        return File(music, name).apply { writeBytes("FORM".toByteArray() + ByteBuffer.allocate(4).putInt(chunks.size + 4).array() + "AIFC".toByteArray() + chunks) }
    }

    @Test fun otherExtensionsOfSupportedContainersAreEdited() {
        val containers = containers()
        listOf(
            containers.getValue("MP4").named("book.m4b"),
            containers.getValue("Ogg").named("sound.oga"),
            aifc(containers.getValue("AIFF"), "sound.aifc"),
            containers.getValue("MP3").named("UPPER.MP3")
        ).forEach { file ->
            val original = file.copyTo(File(temporary.newFolder(), file.name))
            assertNull(file.name, repository().getEditingIssue(song(file)))
            assertEquals(file.name, TagEditorOutcome.SAVED, single(file).outcome)
            assertEquals(file.name, "Edited title", repository().readTags(song(file)).title)
            batch(file, emptyMap(), newFront).let { assertTrue("${file.name}: ${it.message}", it.wasSuccessful) }
            assertArrayEquals(file.name, REPLACEMENT, EmbeddedPictureInventory.list(MetadataTagIO.readTag(file)!!).first().data)
            assertTrue(file.name, AudioContainerLayout.contentPreserved(original, file, AudioContainerKind.forExtension(file.extension)!!))
        }
    }

    @Test fun anExtensionDoesNotMakeItsCodecSupported() {
        val opus = ArtworkContainerFixtures.oggVorbis(music, "opus.oga", identification = "OpusHead".toByteArray(Charsets.ISO_8859_1) + ByteArray(11))
        val before = opus.readBytes()
        assertEquals(TagEditorOutcome.TEXT_LAYOUT_UNSUPPORTED, single(opus).outcome)
        assertEquals(ExplicitPatchFailureKind.TEXT_UNSUPPORTED, batch(opus, titleEdit).failureKind)
        assertEquals(ExplicitPatchFailureKind.ARTWORK_UNSUPPORTED, batch(opus, emptyMap(), newFront).failureKind)
        assertArrayEquals(before, opus.readBytes())
        listOf("m4p", "opus", "aac", "wma").forEach { extension ->
            assertNull(extension, AudioContainerKind.forExtension(extension))
            val issue = repository().getEditingIssue(song(File(music, "sound.$extension").apply { writeBytes(ByteArray(4)) }))
            assertEquals(TagEditorResult(TagEditorOutcome.UNSUPPORTED_FORMAT, extension), issue)
        }
    }
}
