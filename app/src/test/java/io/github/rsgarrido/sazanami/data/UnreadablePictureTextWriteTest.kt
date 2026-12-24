package io.github.rsgarrido.sazanami.data

import android.content.Context
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.BACK
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.FRONT
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.MEDIA
import java.io.File
import java.nio.ByteBuffer
import org.jaudiotagger.audio.wav.WavOptions
import org.jaudiotagger.audio.wav.WavSaveOptions
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.TagOptionSingleton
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
 * Lyrics and text-only metadata writes rewrite the whole tag, so they lose what the tag reader
 * skipped just as artwork writes would ([UnreadablePictureProtectionTest]). Such files are refused
 * with nothing written, and well-formed files are written as before. Generated fixtures in a
 * temporary folder only.
 */
class UnreadablePictureTextWriteTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private lateinit var repository: TagEditorRepository
    private lateinit var lyrics: EmbeddedLyricsFileWriter
    private var stagedWrites = 0

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
        // As the tag editor configures them.
        TagOptionSingleton.getInstance().apply {
            setWavOptions(WavOptions.READ_ID3_UNLESS_ONLY_INFO)
            setWavSaveOptions(WavSaveOptions.SAVE_BOTH)
        }
        repository = TagEditorRepository(
            EmbeddedLyricsRecovery(work, MetadataFileWriteLocks())::isPending,
            ArtworkMetadataFileWriter(work, playback = PlaybackFileUsage())
        )
        val hooks = object : EmbeddedLyricsWriteHooks {
            override fun afterStagedWrite(staged: File) {
                stagedWrites++
            }
        }
        lyrics = EmbeddedLyricsFileWriter(work, MetadataFileWriteLocks(), hooks = hooks, playback = PlaybackFileUsage())
    }

    private val guard = object : EmbeddedLyricsWriteGuard {
        override fun isCurrent() = true
        override fun beginCommit() = true
    }

    private fun song(file: File) =
        AlbumArtworkFixtures.song(1, "Music/Album").copy(filePath = file.absolutePath, folderPath = file.parent.orEmpty())

    private fun pictures(file: File) = MetadataTagIO.readTag(file)?.let(EmbeddedPictureInventory::list).orEmpty().map { it.signature }
    private fun title(file: File) = MetadataTagIO.readTag(file)!!.getFirst(FieldKey.TITLE).trim().trimEnd('\u0000').trim()

    private fun titleEdit(file: File, title: String) = repository.readTags(song(file)).copy(title = title)

    private fun save(file: File, tags: EditableSongTags) =
        repository.writeTagsAndArtwork(mock(Context::class.java), song(file), tags, artworkUri = null)

    private fun batch(file: File, title: String) = repository.writeExplicitMetadataPatch(
        mock(Context::class.java), song(file), mapOf(FieldKey.TITLE to MetadataTextEdit(listOf(title))), BatchArtworkExecutionEdit.Untouched
    )

    private fun assertUnchanged(file: File, write: () -> Unit) {
        val before = file.readBytes()
        val modified = file.lastModified()
        write()
        assertArrayEquals("${file.name}: byte for byte as it was", before, file.readBytes())
        assertEquals("${file.name}: never opened for writing", modified, file.lastModified())
        assertEquals("${file.name}: no temporary file is left beside it", 1, music.list()!!.count { it.contains(file.nameWithoutExtension) })
    }

    /** Every text-only save refuses [file], and a batch does not try it again. */
    private fun assertTextRefused(file: File) = assertUnchanged(file) {
        val name = file.name
        val edit = titleEdit(file, "Edited title")
        assertEquals(name, TagEditorOutcome.ARTWORK_EXISTING_UNREADABLE, save(file, edit).outcome)
        val patched = batch(file, "Edited title")
        assertFalse(name, patched.wasSuccessful)
        assertEquals(name, ExplicitPatchFailureKind.ARTWORK_UNSAFE, patched.failureKind)
        assertTrue("$name: ${patched.message}", patched.message.contains("can't be read"))
        assertEquals("$name: not retried", BatchTargetStatus.UNSUPPORTED, patched.failureKind.toTargetStatus())
    }

    /** The lyrics writer refuses [file] both when lyrics are offered and when they are written. */
    private fun assertLyricsRefused(file: File) = assertUnchanged(file) {
        val name = file.name
        listOf(false to "Plain words", true to "[00:01.00]Timed words").forEach { (synchronized, text) ->
            val inspected = lyrics.inspect(file, synchronized) as EmbeddedLyricsInspection.NotWritable
            assertEquals(name, EmbeddedLyricsWriteProblem.UNREADABLE_PICTURE, inspected.problem)
            val revision = EmbeddedLyricsFileRevision(file.length(), file.lastModified(), "")
            val written = lyrics.write(file, text, synchronized, revision, guard) as EmbeddedLyricsWriteResult.NotWritten
            assertEquals(name, EmbeddedLyricsWriteProblem.UNREADABLE_PICTURE, written.problem)
        }
        assertEquals("$name: no private copy was edited", 0, stagedWrites)
        assertTrue("$name: nothing is left behind", work.list()!!.isEmpty())
    }

    // --- Fixtures ---------------------------------------------------------------------------------------

    private fun size(version: Int, value: Int): ByteArray = when (version) {
        2 -> byteArrayOf((value shr 16).toByte(), (value shr 8).toByte(), value.toByte())
        3 -> ByteBuffer.allocate(4).putInt(value).array()
        else -> byteArrayOf(
            (value shr 21 and 0x7f).toByte(), (value shr 14 and 0x7f).toByte(), (value shr 7 and 0x7f).toByte(), (value and 0x7f).toByte()
        )
    }

    /** A frame as stored; [declared] is the size its header claims, [encoding] its second flags byte. */
    private fun frame(version: Int, id: String, body: ByteArray, declared: Int = body.size, encoding: Int = 0): ByteArray =
        id.toByteArray(Charsets.ISO_8859_1) + size(version, declared) +
            (if (version == 2) byteArrayOf() else byteArrayOf(0, encoding.toByte())) + body

    private fun pic(data: ByteArray, type: Int, description: String) = frame(
        2, "PIC",
        byteArrayOf(0) + "PNG".toByteArray() + byteArrayOf(type.toByte()) + description.toByteArray() + byteArrayOf(0) + data
    )

    private fun front(version: Int) = LyricsAudioFixtures.id3Apic(version, FRONT, 3, "Cover")
    private fun disc(version: Int) = LyricsAudioFixtures.id3Apic(version, MEDIA, 6, "Disc")
    private fun invalid(version: Int) = frame(version, if (version == 2) "@@@" else "@@@@", byteArrayOf(1, 2, 3, 4))

    private fun mp3(name: String, version: Int, vararg frames: ByteArray) =
        LyricsAudioFixtures.mp3(music, "$name.mp3", version = version, frames = frames.toList())

    private fun ByteArray.withUnknownRevision() = copyOf().also { it[4] = 1 }

    private fun invalidId3() = ArtworkContainerFixtures.id3Tag(listOf(front(3), invalid(3), disc(3)))

    /** MP3 files, in versions the lyrics writer supports, with a picture the tag reader skips. */
    private fun unreadableMp3Files(): List<File> = listOf(3, 4).flatMap { version ->
        val overlong = frame(version, "APIC", byteArrayOf(0) + "image/png".toByteArray() + byteArrayOf(0, 4, 0) + BACK, declared = 1_000_000)
        listOf(
            mp3("invalid-v$version", version, front(version), invalid(version), disc(version)),
            mp3("overlong-v$version", version, front(version), overlong)
        )
    } + listOf(
        mp3("encrypted-v3", 3, front(3), frame(3, "APIC", byteArrayOf(0x80.toByte()) + BACK, encoding = 0x40)),
        mp3("encrypted-v4", 4, front(4), frame(4, "TIT3", byteArrayOf(0x80.toByte()) + ByteArray(19) { 7 }, encoding = 0x04), disc(4)),
        mp3("revision", 3, front(3), disc(3)).apply { writeBytes(readBytes().withUnknownRevision()) }
    )

    private fun unreadableFlacFiles(): List<File> = mapOf(
        "undefined-type" to LyricsAudioFixtures.flacPicture(BACK, 99, "Undefined"),
        "truncated-image" to LyricsAudioFixtures.flacPicture(BACK, 4, "Back").let { it.copyOf(it.size - 10) },
        "empty-block" to ByteArray(0)
    ).map { (name, block) ->
        LyricsAudioFixtures.flac(
            music, "$name.flac",
            pictures = listOf(LyricsAudioFixtures.flacPicture(FRONT, 3), block, LyricsAudioFixtures.flacPicture(MEDIA, 6, "Disc"))
        )
    }

    private fun unreadableMp4Files(): List<File> {
        val opaque = LyricsAudioFixtures.m4a(music, "opaque.m4a", covers = listOf(FRONT, BACK))
        val bytes = opaque.readBytes()
        val text = String(bytes, Charsets.ISO_8859_1)
        // The cover item no longer starts with an image, though it still holds one.
        "xtra".toByteArray().copyInto(bytes, text.indexOf("data", text.indexOf("covr")))
        opaque.writeBytes(bytes)
        return listOf(
            opaque,
            LyricsAudioFixtures.m4a(music, "second-list.m4a", covers = listOf(FRONT), secondListCovers = listOf(BACK)),
            LyricsAudioFixtures.m4a(music, "only-in-second.m4a", covers = emptyList(), secondListCovers = listOf(BACK))
        )
    }

    // --- Refusals ---------------------------------------------------------------------------------------

    @Test fun lyricsAreNotWrittenToFilesWithUnreadPictures() {
        (unreadableMp3Files() + unreadableFlacFiles() + unreadableMp4Files()).forEach(::assertLyricsRefused)
    }

    @Test fun aFileDamagedAfterLyricsWereOfferedIsRefusedUnderTheWriteLock() {
        val file = mp3("offered", 4, front(4), disc(4))
        val offered = lyrics.inspect(file, false) as EmbeddedLyricsInspection.Writable
        val modified = file.lastModified()
        file.writeBytes(mp3("damaged", 4, front(4), invalid(4), disc(4)).readBytes())
        file.setLastModified(modified)

        assertUnchanged(file) {
            val written = lyrics.write(file, "Plain words", false, offered.revision, guard) as EmbeddedLyricsWriteResult.NotWritten
            assertEquals(EmbeddedLyricsWriteProblem.UNREADABLE_PICTURE, written.problem)
        }
        assertEquals(0, stagedWrites)
    }

    @Test fun textIsNotWrittenToMp3FilesWithUnreadPictures() {
        unreadableMp3Files().forEach(::assertTextRefused)
        assertTextRefused(mp3("invalid-v2", 2, pic(FRONT, 3, "Cover"), invalid(2), pic(MEDIA, 6, "Disc")))
    }

    @Test fun textIsNotWrittenToAnMp3FileWithASecondId3TagTheWriterWouldDrop() {
        val file = LyricsAudioFixtures.mp3(music, "second-tag.mp3", version = 3)
        file.writeBytes(ArtworkContainerFixtures.defaultId3() + file.readBytes())
        assertTextRefused(file)
    }

    @Test fun textIsNotWrittenToFlacAndMp4FilesWithUnreadPictures() {
        (unreadableFlacFiles() + unreadableMp4Files()).forEach(::assertTextRefused)
    }

    @Test fun textIsNotWrittenToWavAndAiffFilesWithUnreadPictures() {
        val revision = ArtworkContainerFixtures.defaultId3().withUnknownRevision()
        val second = ArtworkContainerFixtures.defaultId3()
        listOf(
            ArtworkContainerFixtures.wav(music, "wav-invalid.wav", id3 = invalidId3()),
            ArtworkContainerFixtures.wav(music, "wav-revision.wav", id3 = revision),
            ArtworkContainerFixtures.wav(music, "wav-second.wav", extraChunks = listOf("id3 " to second)),
            ArtworkContainerFixtures.aiff(music, "aiff-invalid.aiff", id3 = invalidId3()),
            ArtworkContainerFixtures.aiff(music, "aiff-revision.aiff", id3 = revision),
            ArtworkContainerFixtures.aiff(music, "aiff-second.aiff", extraChunks = listOf("ID3 " to second))
        ).forEach(::assertTextRefused)
    }

    @Test fun textIsNotWrittenToOggFilesWithUnreadPictures() {
        val undecodable = listOf(ArtworkContainerFixtures.vorbisPicture(FRONT, 3), "METADATA_BLOCK_PICTURE=bm90IGEgcGljdHVyZQ==")
        assertTextRefused(ArtworkContainerFixtures.oggVorbis(music, "undecodable.ogg", comments = undecodable))
        val overlong = ArtworkContainerFixtures.oggVorbis(music, "overlong.ogg")
        ArtworkContainerFixtures.rewriteOggPage(overlong, 1) { page ->
            val last = String(page, Charsets.ISO_8859_1).lastIndexOf("METADATA_BLOCK_PICTURE=")
            ArtworkContainerFixtures.le32(60_000).copyInto(page, last - 4)
        }
        assertTextRefused(overlong)
    }

    // --- Well-formed files are written as before --------------------------------------------------------

    private fun wellFormedFiles(suffix: String) = listOf(
        mp3("sound-v3$suffix", 3, front(3), disc(3)),
        mp3("sound-v4$suffix", 4, front(4), disc(4)),
        LyricsAudioFixtures.flac(
            music, "sound$suffix.flac",
            pictures = listOf(LyricsAudioFixtures.flacPicture(FRONT, 3), LyricsAudioFixtures.flacPicture(BACK, 4, "Back"))
        ),
        LyricsAudioFixtures.flac(music, "no-picture$suffix.flac", picture = false),
        LyricsAudioFixtures.m4a(music, "sound$suffix.m4a", covers = listOf(FRONT, BACK)),
        LyricsAudioFixtures.m4a(music, "no-cover$suffix.m4a", covers = emptyList())
    )

    @Test fun lyricsAreStillWrittenToWellFormedFilesAndTheirPicturesKept() {
        wellFormedFiles("-lyrics").forEach { file ->
            val before = pictures(file)
            val offered = lyrics.inspect(file, false) as EmbeddedLyricsInspection.Writable
            val written = lyrics.write(file, "Plain words", false, offered.revision, guard)
            assertTrue("${file.name}: $written", written is EmbeddedLyricsWriteResult.Written)
            assertEquals(file.name, before, pictures(file))
        }
    }

    @Test fun textIsStillWrittenToWellFormedFilesOfEveryFormatAndTheirPicturesKept() {
        val files = wellFormedFiles("-text") + listOf(
            mp3("sound-v2", 2, pic(FRONT, 3, "Cover"), pic(MEDIA, 6, "Disc")),
            ArtworkContainerFixtures.wav(music, "sound.wav"),
            ArtworkContainerFixtures.aiff(music, "sound.aiff"),
            ArtworkContainerFixtures.oggVorbis(music, "sound.ogg")
        )
        files.forEach { file ->
            val before = pictures(file)
            val single = save(file, titleEdit(file, "Edited title"))
            assertTrue("${file.name}: ${single.outcome}", single.wasSuccessful)
            assertEquals(file.name, "Edited title", title(file))
            val patched = batch(file, "Batch title")
            assertTrue("${file.name}: ${patched.message}", patched.wasSuccessful)
            assertEquals(file.name, "Batch title", title(file))
            assertEquals(file.name, before, pictures(file))
        }
    }

    @Test fun anUnusualLayoutIsRefusedForItsAudioAndNotForItsPictures() {
        // Bytes that are neither a tag nor audio between the two: where the audio starts is not certain.
        val tag = ArtworkContainerFixtures.defaultId3()
        val file = File(music, "junk.mp3").apply { writeBytes(tag + ByteArray(64) { 0x55 } + LyricsAudioFixtures.mpegFrames()) }
        assertFalse(EmbeddedPictureSafeguard.couldLosePicturesInAnyLayout(MetadataTagIO.readTag(file), file, AudioContainerKind.MP3))
        assertEquals(1, AudioContainerLayout.tagContents(file, AudioContainerKind.MP3).id3Tags)
        assertUnchanged(file) {
            assertEquals(TagEditorOutcome.TEXT_LAYOUT_UNSUPPORTED, save(file, titleEdit(file, "Edited title")).outcome)
            val patched = batch(file, "Edited title")
            assertEquals(ExplicitPatchFailureKind.TEXT_UNSUPPORTED, patched.failureKind)
            assertEquals("Not retried", BatchTargetStatus.UNSUPPORTED, patched.failureKind.toTargetStatus())
        }
        // Nor does a file without an ID3v2 tag hold a picture that cannot be read.
        val withoutId3v2 = LyricsAudioFixtures.mp3(music, "id3v1-only.mp3", id3v2 = false)
        assertFalse(
            EmbeddedPictureSafeguard.couldLosePicturesInAnyLayout(MetadataTagIO.readTag(withoutId3v2), withoutId3v2, AudioContainerKind.MP3)
        )
    }
}
