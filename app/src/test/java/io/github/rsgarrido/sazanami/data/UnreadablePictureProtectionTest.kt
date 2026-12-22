package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.net.Uri
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.BACK
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.FRONT
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.MEDIA
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.REPLACEMENT
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.random.Random
import org.jaudiotagger.audio.wav.WavOptions
import org.jaudiotagger.audio.wav.WavSaveOptions
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.id3.ID3Unsynchronization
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
 * The tag reader skips pictures and frames it cannot read, and only logs it, so writing its tag
 * back would lose them. Replacing or clearing the front cover of such a file is refused before
 * anything is edited, the same way from the metadata editor, a batch and online embedding, while
 * well-formed files are written as before. Generated fixtures in a temporary folder only.
 */
class UnreadablePictureProtectionTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private lateinit var writer: ArtworkMetadataFileWriter
    private lateinit var repository: TagEditorRepository
    private val playback = PlaybackFileUsage()
    private var stagedWrites = 0

    private val image = FrontArtworkImageData(REPLACEMENT, "image/jpeg", 1, 1)

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
        // As the tag editor configures them.
        TagOptionSingleton.getInstance().apply {
            setWavOptions(WavOptions.READ_ID3_UNLESS_ONLY_INFO)
            setWavSaveOptions(WavSaveOptions.SAVE_BOTH)
        }
        val hooks = object : EmbeddedLyricsWriteHooks {
            override fun afterStagedWrite(staged: File) {
                stagedWrites++
            }
        }
        writer = ArtworkMetadataFileWriter(work, hooks, playback)
        repository = TagEditorRepository(
            EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)::isPending, writer
        )
    }

    private val guard = object : EmbeddedLyricsWriteGuard {
        override fun isCurrent() = true
        override fun beginCommit() = true
    }

    private fun song(file: File) =
        AlbumArtworkFixtures.song(1, "Music/Album").copy(filePath = file.absolutePath, folderPath = file.parent.orEmpty())

    private fun pictures(file: File) = MetadataTagIO.readTag(file)?.let(EmbeddedPictureInventory::list).orEmpty()

    /** The metadata editor's write, which also carries text edits. */
    private fun edit(file: File, change: FrontArtworkChange) = writer.write(
        file, EmbeddedLyricsTargetIdentity("", "track-1", file.name),
        mapOf(FieldKey.TITLE to MetadataTextEdit(listOf("Edited title"))), change
    ) { true }

    private fun batch(file: File, change: BatchArtworkExecutionEdit) =
        repository.writeExplicitMetadataPatch(mock(Context::class.java), song(file), emptyMap(), change)

    private fun inspect(file: File) = repository.frontArtworkFiles().inspect(song(file), AlbumArtworkSide.FRONT)

    private fun embed(file: File) = repository.frontArtworkFiles().embed(
        song(file), AlbumArtworkSide.FRONT, image, requireNotNull(AudioFileRevision.of(file)), guard
    )

    /**
     * Every way of changing the front cover refuses [file], permanently and before editing even the
     * private copy. The tag reader lists only [listed] of its pictures, without failing.
     */
    private fun assertProtected(file: File, listed: Int) {
        val name = file.name
        val before = file.readBytes()
        val modified = file.lastModified()
        assertEquals("$name: pictures the tag reader lists", listed, pictures(file).size)

        listOf(FrontArtworkChange.Replace(image), FrontArtworkChange.Clear).forEach { change ->
            assertEquals(name, ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.UNREADABLE_PICTURE), edit(file, change))
        }
        listOf(
            BatchArtworkExecutionEdit.Replace(EmbeddedArtworkFixtures.replacementArtwork()),
            BatchArtworkExecutionEdit.Clear
        ).forEach { change ->
            val result = batch(file, change)
            assertFalse(name, result.wasSuccessful)
            assertEquals(name, ExplicitPatchFailureKind.ARTWORK_UNSAFE, result.failureKind)
            assertTrue("$name: ${result.message}", result.message.contains("can't be read"))
        }
        val edited = repository.readTags(song(file)).copy(title = "Edited title")
        val saved = repository.writeTagsAndArtwork(mock(Context::class.java), song(file), edited, mock(Uri::class.java))
        assertEquals("$name: metadata editor", TagEditorOutcome.ARTWORK_EXISTING_UNREADABLE, saved.outcome)
        assertEquals(name, FrontArtworkInspection.AmbiguousFrontCover, inspect(file))
        assertEquals(name, FrontArtworkEmbedResult.UNREADABLE_PICTURE, embed(file))

        assertArrayEquals("$name: byte for byte as it was", before, file.readBytes())
        assertEquals("$name: never opened for writing", modified, file.lastModified())
        assertEquals("$name: no private copy was edited", 0, stagedWrites)
        assertTrue("$name: nothing is left behind", work.list()!!.isEmpty())
    }

    /** [file] takes a new front cover and keeps its other pictures. */
    private fun assertWritten(file: File, name: String = file.name) {
        val others = pictures(file).drop(1).map { it.signature }
        assertTrue(name, inspect(file) is FrontArtworkInspection.Writable)
        assertEquals(name, FrontArtworkEmbedResult.WRITTEN, embed(file))
        val after = pictures(file)
        assertArrayEquals(name, REPLACEMENT, after.first().data)
        assertEquals(name, others, after.drop(1).map { it.signature })
        assertTrue(name, work.list()!!.isEmpty())
    }

    // --- ID3 ------------------------------------------------------------------------------------------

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

    /** An ID3v2.2 `PIC` frame. */
    private fun pic(data: ByteArray, type: Int, description: String) = frame(
        2, "PIC",
        byteArrayOf(0) + "PNG".toByteArray() + byteArrayOf(type.toByte()) + description.toByteArray() + byteArrayOf(0) + data
    )

    private fun front(version: Int) = LyricsAudioFixtures.id3Apic(version, FRONT, 3, "Cover")
    private fun disc(version: Int) = LyricsAudioFixtures.id3Apic(version, MEDIA, 6, "Disc")

    private fun mp3(name: String, version: Int, vararg frames: ByteArray, padding: Int = 2048) = LyricsAudioFixtures.mp3(
        music, "$name.mp3", version = version, frames = frames.toList(), padding = padding
    )

    /** An ID3 header with a revision the tag reader does not know: it leaves the whole tag unread. */
    private fun ByteArray.withUnknownRevision() = copyOf().also { it[4] = 1 }

    @Test fun picturesAfterAnInvalidId3FrameAreProtected() {
        listOf(3, 4).forEach { version ->
            val invalid = frame(version, "@@@@", byteArrayOf(1, 2, 3, 4))
            assertProtected(mp3("invalid-v$version", version, front(version), invalid, disc(version)), listed = 1)
        }
        val invalid = frame(2, "@@@", byteArrayOf(1, 2, 3, 4))
        assertProtected(mp3("invalid-v2", 2, pic(FRONT, 3, "Cover"), invalid, pic(MEDIA, 6, "Disc")), listed = 1)
    }

    @Test fun anId3PictureWhoseSizeExceedsItsTagIsProtected() {
        listOf(3, 4).forEach { version ->
            val overlong = frame(version, "APIC", byteArrayOf(0) + "image/png".toByteArray() + byteArrayOf(0, 4, 0) + BACK, declared = 1_000_000)
            assertProtected(mp3("overlong-v$version", version, front(version), overlong), listed = 1)
        }
    }

    @Test fun encryptedId3PicturesAndPicturesAfterAnEncryptedFrameAreProtected() {
        // The first body byte is the encryption method; the rest cannot be interpreted.
        val encryptedPicture = frame(3, "APIC", byteArrayOf(0x80.toByte()) + BACK, encoding = 0x40)
        assertProtected(mp3("encrypted-v3", 3, front(3), encryptedPicture), listed = 1)
        val encryptedText = frame(4, "TIT3", byteArrayOf(0x80.toByte()) + ByteArray(19) { 7 }, encoding = 0x04)
        assertProtected(mp3("encrypted-v4", 4, front(4), encryptedText, disc(4)), listed = 1)
    }

    @Test fun anId3TagLeftUnreadAsAWholeIsProtected() {
        val file = mp3("revision", 3, front(3), disc(3))
        file.writeBytes(file.readBytes().withUnknownRevision())
        assertProtected(file, listed = 0)
        val id3 = ArtworkContainerFixtures.defaultId3().withUnknownRevision()
        assertProtected(ArtworkContainerFixtures.wav(music, "revision.wav", id3 = id3), listed = 0)
        assertProtected(ArtworkContainerFixtures.aiff(music, "revision.aiff", id3 = id3), listed = 0)
    }

    @Test fun picturesAfterAnInvalidFrameInsideWavAndAiffAreProtected() {
        val id3 = ArtworkContainerFixtures.id3Tag(listOf(front(3), frame(3, "@@@@", byteArrayOf(1, 2, 3, 4)), disc(3)))
        assertProtected(ArtworkContainerFixtures.wav(music, "invalid.wav", id3 = id3), listed = 1)
        assertProtected(ArtworkContainerFixtures.aiff(music, "invalid.aiff", id3 = id3), listed = 1)
    }

    // --- FLAC -----------------------------------------------------------------------------------------

    @Test fun flacPictureBlocksTheTagReaderSkipsAreProtected() {
        val front = LyricsAudioFixtures.flacPicture(FRONT, 3)
        val disc = LyricsAudioFixtures.flacPicture(MEDIA, 6, "Disc")
        val skipped = mapOf(
            "undefined-type" to LyricsAudioFixtures.flacPicture(BACK, 99, "Undefined"),
            "truncated-image" to LyricsAudioFixtures.flacPicture(BACK, 4, "Back").let { it.copyOf(it.size - 10) },
            "empty" to ByteArray(0)
        )
        skipped.forEach { (name, block) ->
            assertProtected(LyricsAudioFixtures.flac(music, "$name.flac", pictures = listOf(front, block, disc)), listed = 2)
        }
    }

    // --- MP4 ------------------------------------------------------------------------------------------

    @Test fun mp4CoversReadAsOneOpaqueItemAreProtected() {
        val file = LyricsAudioFixtures.m4a(music, "opaque.m4a", covers = listOf(FRONT, BACK))
        val bytes = file.readBytes()
        val text = String(bytes, Charsets.ISO_8859_1)
        // The cover item no longer starts with an image, though it still holds one.
        "xtra".toByteArray().copyInto(bytes, text.indexOf("data", text.indexOf("covr")))
        file.writeBytes(bytes)
        assertProtected(file, listed = 1)
    }

    @Test fun mp4CoversInASecondItemListAreProtected() {
        assertProtected(
            LyricsAudioFixtures.m4a(music, "second-list.m4a", covers = listOf(FRONT), secondListCovers = listOf(BACK)), listed = 1
        )
        // Nothing is shown for this one, but clearing it would have written over the second list.
        assertProtected(
            LyricsAudioFixtures.m4a(music, "second-list-only.m4a", covers = emptyList(), secondListCovers = listOf(BACK)), listed = 0
        )
    }

    // --- Ogg Vorbis -----------------------------------------------------------------------------------

    @Test fun oggPicturesInACommentTheTagReaderStopsAtAreProtected() {
        // Longer than the comment header, and longer than the tag reader accepts at all.
        listOf("overlong" to 60_000, "refused-length" to 16_000_000).forEach { (name, length) ->
            val file = ArtworkContainerFixtures.oggVorbis(music, "$name.ogg")
            ArtworkContainerFixtures.rewriteOggPage(file, 1) { page ->
                val last = String(page, Charsets.ISO_8859_1).lastIndexOf("METADATA_BLOCK_PICTURE=")
                ArtworkContainerFixtures.le32(length).copyInto(page, last - 4)
            }
            assertProtected(file, listed = 1)
        }
    }

    @Test fun aWellFormedOggPictureTooLargeForTheTagReaderIsProtected() {
        // Base64 makes it longer than the 10,000,000 bytes at which the tag reader stops.
        val large = Random(61).nextBytes(7_600_000)
        val comments = listOf(
            "TITLE=Synthetic title",
            ArtworkContainerFixtures.vorbisPicture(FRONT, 3),
            ArtworkContainerFixtures.vorbisPicture(large, 4, "Back side")
        )
        assertProtected(ArtworkContainerFixtures.oggVorbis(music, "large.ogg", comments = comments), listed = 1)
    }

    @Test fun anOggPictureThatCannotBeDecodedIsReportedAsUnreadable() {
        val comments = listOf(ArtworkContainerFixtures.vorbisPicture(FRONT, 3), "METADATA_BLOCK_PICTURE=bm90IGEgcGljdHVyZQ==")
        val file = ArtworkContainerFixtures.oggVorbis(music, "undecodable.ogg", comments = comments)
        assertProtected(file, listed = pictures(file).size)
    }

    // --- Reporting --------------------------------------------------------------------------------------

    @Test fun theRefusalIsPermanentAndABatchDoesNotRetryIt() {
        assertFalse(ArtworkWriteRefusal.UNREADABLE_PICTURE.transient)
        val file = mp3("batch", 4, front(4), frame(4, "@@@@", byteArrayOf(1, 2, 3, 4)), disc(4))
        assertEquals(BatchTargetStatus.UNSUPPORTED, batch(file, BatchArtworkExecutionEdit.Clear).failureKind.toTargetStatus())
    }

    // --- Well-formed files are written as before --------------------------------------------------------

    @Test fun wellFormedFilesOfEveryFormatAreStillWritten() {
        listOf(
            mp3("sound-v3", 3, front(3), disc(3)),
            mp3("sound-v4", 4, front(4), disc(4)),
            LyricsAudioFixtures.flac(
                music, pictures = listOf(LyricsAudioFixtures.flacPicture(FRONT, 3), LyricsAudioFixtures.flacPicture(BACK, 4, "Back"))
            ),
            LyricsAudioFixtures.m4a(music, covers = listOf(FRONT, BACK)),
            ArtworkContainerFixtures.wav(music),
            ArtworkContainerFixtures.aiff(music),
            ArtworkContainerFixtures.oggVorbis(music)
        ).forEach { assertWritten(it) }
    }

    @Test fun wellFormedId3v22PicturesAreReadAndWritten() {
        val file = mp3("sound-v2", 2, pic(FRONT, 3, "Cover"), pic(MEDIA, 6, "Disc"))
        val listed = pictures(file)
        assertEquals(listOf(3, 6), listed.map { it.pictureType })
        assertEquals(listOf("image/png", "image/png"), listed.map { it.mimeType })
        assertEquals(listOf("Cover", "Disc"), listed.map { it.description })
        assertArrayEquals(FRONT, listed.first().data)
        assertArrayEquals(FRONT, TypedEmbeddedArtworkReader().read(file)?.front?.bytes)

        assertWritten(file)
        assertEquals("image/jpeg", pictures(file).first().mimeType)

        val back = repository.frontArtworkFiles().embed(
            song(file), AlbumArtworkSide.BACK, image, requireNotNull(AudioFileRevision.of(file)), guard
        )
        assertEquals(FrontArtworkEmbedResult.WRITTEN, back)
        assertEquals(listOf(3, 4, 6), pictures(file).map { it.pictureType })
        assertArrayEquals(MEDIA, pictures(file).last().data)
    }

    @Test fun filesWithoutPicturesOrTagsStillReceiveACover() {
        listOf(
            LyricsAudioFixtures.mp3(music, "no-tag.mp3", id3v2 = false, id3v1 = false),
            LyricsAudioFixtures.mp3(music, "id3v1-only.mp3", id3v2 = false),
            LyricsAudioFixtures.flac(music, "no-picture.flac", picture = false),
            LyricsAudioFixtures.m4a(music, "no-cover.m4a", covers = emptyList()),
            ArtworkContainerFixtures.wav(music, "no-id3.wav", id3 = null),
            ArtworkContainerFixtures.aiff(music, "no-id3.aiff", id3 = null),
            ArtworkContainerFixtures.oggVorbis(music, "no-picture.ogg", comments = listOf("TITLE=Synthetic title"))
        ).forEach { assertWritten(it) }
    }

    @Test fun theEndOfAWellFormedId3TagIsNotTakenForAnUnreadableFrame() {
        // Too little padding for another frame header, or none at all.
        listOf(3, 4).forEach { version ->
            listOf(0, 1, 3, 9, 10, 11).forEach { padding ->
                assertWritten(mp3("v$version-padding-$padding", version, front(version), disc(version), padding = padding))
            }
        }
    }

    @Test fun anUnsynchronisedId3TagIsNotTakenForAnUnreadableOne() {
        val picture = LyricsAudioFixtures.id3Apic(3, byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte(), 1), 3)
        val body = ID3Unsynchronization.unsynchronize(picture + disc(3))
        val out = ByteArrayOutputStream()
        out.write("ID3".toByteArray() + byteArrayOf(3, 0, 0x80.toByte()) + size(4, body.size) + body)
        out.write(LyricsAudioFixtures.mpegFrames())
        val file = File(music, "unsynchronised.mp3").apply { writeBytes(out.toByteArray()) }

        assertEquals(2, pictures(file).size)
        assertFalse(EmbeddedPictureSafeguard.hasUnreadPictures(MetadataTagIO.readTag(file), file, AudioContainerKind.MP3))
    }
}
