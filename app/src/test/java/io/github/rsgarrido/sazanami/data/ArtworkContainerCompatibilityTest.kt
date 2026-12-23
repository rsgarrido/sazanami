package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.ArtworkContainerFixtures.OggPacket
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.BACK
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.FRONT
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.MEDIA
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.REPLACEMENT
import java.io.File
import java.io.RandomAccessFile
import kotlin.random.Random
import org.jaudiotagger.audio.wav.WavOptions
import org.jaudiotagger.audio.wav.WavSaveOptions
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag
import org.jaudiotagger.tag.wav.WavTag
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Artwork writes to WAV, AIFF and Ogg Vorbis through the shared journaled commit: the front
 * cover is replaced or removed while every other picture, the audio, the container structures
 * the tag writer must keep, and unrelated metadata are proven unchanged in a private copy first.
 * Layouts the check cannot follow are refused before anything is copied. Generated fixtures
 * ([ArtworkContainerFixtures]) in a temporary folder only.
 */
class ArtworkContainerCompatibilityTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private val playback = PlaybackFileUsage()
    private val identity = EmbeddedLyricsTargetIdentity("", "track-1", "synthetic")

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
        // As the tag editor configures them.
        TagOptionSingleton.getInstance().apply {
            setWavOptions(WavOptions.READ_ID3_UNLESS_ONLY_INFO)
            setWavSaveOptions(WavSaveOptions.SAVE_BOTH)
        }
    }

    @After fun restoreOptions() {
        TagOptionSingleton.getInstance().apply {
            setWavOptions(WavOptions.READ_ID3_UNLESS_ONLY_INFO)
            setWavSaveOptions(WavSaveOptions.SAVE_BOTH)
        }
    }

    private fun writer(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE) =
        ArtworkMetadataFileWriter(work, hooks, playback)

    private fun write(
        file: File,
        change: FrontArtworkChange = FrontArtworkChange.Replace(FrontArtworkImageData(REPLACEMENT, "image/jpeg", 1, 1)),
        textEdits: Map<FieldKey, MetadataTextEdit> = emptyMap(),
        hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE,
        textEditsMatch: (File) -> Boolean = { true }
    ): ArtworkWriteResult = writer(hooks).write(file, identity, textEdits, change, textEditsMatch)

    private fun pictures(file: File) = EmbeddedPictureInventory.list(requireNotNull(MetadataTagIO.readTag(file)))

    private fun copyOf(file: File, name: String) = file.copyTo(File(temporary.newFolder(), name))

    private fun assertRefused(
        file: File,
        refusal: ArtworkWriteRefusal,
        hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE,
        change: FrontArtworkChange = FrontArtworkChange.Replace(FrontArtworkImageData(REPLACEMENT, "image/jpeg", 1, 1))
    ) {
        val before = file.readBytes()
        val result = write(file, change = change, hooks = hooks)
        assertEquals(ArtworkWriteResult.NotWritten(refusal), result)
        assertArrayEquals(before, file.readBytes())
        assertTrue(work.list()!!.isEmpty())
    }

    private fun tamperStaged(change: (File) -> Unit) = object : EmbeddedLyricsWriteHooks {
        override fun afterStagedWrite(staged: File) = change(staged)
    }

    private fun flipByte(file: File, position: Long) = RandomAccessFile(file, "rw").use { output ->
        output.seek(position)
        val value = output.read()
        output.seek(position)
        output.write(value xor 0x01)
    }

    // --- WAV --------------------------------------------------------------------------------------

    @Test fun aWavFrontIsReplacedAndTheAudioOtherPicturesChunksAndInfoAreKept() {
        val file = ArtworkContainerFixtures.wav(music)
        val audio = ArtworkContainerFixtures.chunk(file, "data", littleEndian = true)
        val encoder = AudioContainerLayout.wavInfoItems(file).single { it.first == "ISFT" }
        val edits = mapOf(FieldKey.TITLE to MetadataTextEdit(listOf("Edited title")))

        val result = write(file, textEdits = edits) { written ->
            (MetadataTagIO.readTag(written) as WavTag).getID3Tag().getFirst(FieldKey.TITLE).trimEnd('\u0000') == "Edited title"
        }

        assertEquals(ArtworkWriteResult.Written, result)
        val after = pictures(file)
        assertEquals(listOf(3, 4, 6), after.map { it.pictureType })
        assertArrayEquals(REPLACEMENT, after[0].data)
        assertArrayEquals(BACK, after[1].data)
        assertArrayEquals(MEDIA, after[2].data)
        assertArrayEquals(audio, ArtworkContainerFixtures.chunk(file, "data", littleEndian = true))
        assertArrayEquals(byteArrayOf(9, 8, 7, 6, 5), ArtworkContainerFixtures.chunk(file, "Xtra", littleEndian = true))
        val tag = MetadataTagIO.readTag(file) as WavTag
        assertEquals("Synthetic Artist", tag.getID3Tag().getFirst(FieldKey.ARTIST))
        // The INFO title was edited with the ID3 title; the other INFO item kept its bytes.
        assertTrue(AudioContainerLayout.wavInfoItems(file).contains(encoder))
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun aCoverLeavesAnInfoListBeforeTheAudioAndTheAudioWhereTheyAre() {
        val file = ArtworkContainerFixtures.wav(music, infoBeforeData = true)
        val audio = ArtworkContainerFixtures.chunk(file, "data", littleEndian = true)
        val audioAt = ArtworkContainerFixtures.chunkBodyOffset(file, "data", littleEndian = true)

        assertEquals(ArtworkWriteResult.Written, write(file))

        assertArrayEquals(audio, ArtworkContainerFixtures.chunk(file, "data", littleEndian = true))
        assertEquals(audioAt, ArtworkContainerFixtures.chunkBodyOffset(file, "data", littleEndian = true))
        assertArrayEquals(REPLACEMENT, pictures(file).first().data)
    }

    @Test fun aWavWithOnlyInfoReceivesItsFirstCoverInANewId3Chunk() {
        val file = ArtworkContainerFixtures.wav(music, id3 = null)
        val info = AudioContainerLayout.wavInfoItems(file)

        assertEquals(ArtworkWriteResult.Written, write(file))

        assertArrayEquals(REPLACEMENT, pictures(file).single().data)
        // Every INFO item survives, with its raw bytes and in its place.
        assertTrue(info.isNotEmpty())
        assertEquals(info, AudioContainerLayout.wavInfoItems(file))
    }

    @Test fun aWavFrontIsRemovedAndTheBackCoverKept() {
        // Only a front and a back cover: once the front is gone, nothing would be shown as one.
        val file = ArtworkContainerFixtures.wav(
            music,
            id3 = ArtworkContainerFixtures.id3Tag(
                listOf(
                    LyricsAudioFixtures.id3Text(3, "TIT2", "Synthetic title"),
                    LyricsAudioFixtures.id3Apic(3, FRONT, pictureType = 3, description = "Cover"),
                    LyricsAudioFixtures.id3Apic(3, BACK, pictureType = 4, description = "Back side")
                )
            )
        )
        val audio = ArtworkContainerFixtures.chunk(file, "data", littleEndian = true)

        assertEquals(ArtworkWriteResult.Written, write(file, change = FrontArtworkChange.Clear))

        val remaining = pictures(file)
        assertEquals(listOf(4), remaining.map { it.pictureType })
        assertEquals("Back side", remaining.single().description)
        assertArrayEquals(audio, ArtworkContainerFixtures.chunk(file, "data", littleEndian = true))
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun aWavFrontWhoseRemovalWouldPromoteAnotherPictureIsRefusedUntouched() {
        // After the front cover, the disc picture is the first non-back picture: it would be
        // shown as the front cover, so the removal could not clear it (the MP3 and FLAC rule).
        val file = ArtworkContainerFixtures.wav(music)
        assertRefused(file, ArtworkWriteRefusal.AMBIGUOUS_FRONT_COVER, change = FrontArtworkChange.Clear)
        assertEquals(listOf(3, 4, 6), pictures(file).map { it.pictureType })
    }

    @Test fun wavCueLabelsAreKeptWhenTheCoverIsReplaced() {
        val file = ArtworkContainerFixtures.wav(music, extraChunks = listOf("LIST" to ArtworkContainerFixtures.cueLabels()))

        assertEquals(ArtworkWriteResult.Written, write(file))

        assertArrayEquals(REPLACEMENT, pictures(file).first().data)
        assertArrayEquals(
            ArtworkContainerFixtures.cueLabels(),
            ArtworkContainerFixtures.chunks(file, littleEndian = true).last { it.first == "LIST" }.second
        )
    }

    @Test fun aSecondWavInfoListIsRefused() {
        val second = ArtworkContainerFixtures.infoList(listOf(ArtworkContainerFixtures.infoItem("ICMT", "Unread second list")))
        val file = ArtworkContainerFixtures.wav(music, extraChunks = listOf("LIST" to second))
        assertRefused(file, ArtworkWriteRefusal.UNSUPPORTED_FORMAT)
    }

    @Test fun aRiffSizeThatDoesNotMatchTheFileIsRefused() {
        val file = ArtworkContainerFixtures.wav(music)
        file.appendBytes(ByteArray(6))
        assertRefused(file, ArtworkWriteRefusal.UNSUPPORTED_FORMAT)
    }

    @Test fun infoTextThatIsNotUtf8IsKeptAsItIs() {
        // "Café" in Latin-1: the tag library reads INFO as UTF-8 and would write it back changed.
        val latin1 = "ICMT" to "Caf\u00e9".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0)
        val file = ArtworkContainerFixtures.wav(music, info = listOf(latin1, ArtworkContainerFixtures.infoItem("INAM", "Info title")))
        val list = ArtworkContainerFixtures.chunk(file, "LIST", littleEndian = true)

        assertEquals(ArtworkWriteResult.Written, write(file))

        assertArrayEquals(list, ArtworkContainerFixtures.chunk(file, "LIST", littleEndian = true))
    }

    @Test fun aStagedWavWhoseAudioChangedIsNeverCommitted() {
        val file = ArtworkContainerFixtures.wav(music)
        val hooks = tamperStaged { staged -> flipByte(staged, ArtworkContainerFixtures.chunkBodyOffset(staged, "data", true) + 100) }
        assertRefused(file, ArtworkWriteRefusal.VERIFICATION_FAILED, hooks)
    }

    @Test fun aStagedWavThatLostAnUnrelatedInfoItemIsNeverCommitted() {
        val file = ArtworkContainerFixtures.wav(music)
        val original = AudioContainerLayout.wavInfoItems(file)
        val hooks = tamperStaged { staged ->
            // Rename the kept ISFT item (same size, so the chunk structure stays valid).
            val bytes = staged.readBytes()
            val at = String(bytes, Charsets.ISO_8859_1).lastIndexOf("ISFT")
            "IXXX".toByteArray(Charsets.ISO_8859_1).copyInto(bytes, at)
            staged.writeBytes(bytes)
        }
        assertTrue(original.any { it.first == "ISFT" })
        assertRefused(file, ArtworkWriteRefusal.VERIFICATION_FAILED, hooks)
    }

    // --- AIFF -------------------------------------------------------------------------------------

    @Test fun anAiffFrontIsReplacedAndTheSoundCommonAndTextChunksAreKept() {
        val file = ArtworkContainerFixtures.aiff(music)
        val sound = ArtworkContainerFixtures.chunk(file, "SSND", littleEndian = false)
        val common = ArtworkContainerFixtures.chunk(file, "COMM", littleEndian = false)
        val name = ArtworkContainerFixtures.chunk(file, "NAME", littleEndian = false)

        assertEquals(ArtworkWriteResult.Written, write(file))

        val after = pictures(file)
        assertEquals(listOf(3, 4, 6), after.map { it.pictureType })
        assertArrayEquals(REPLACEMENT, after[0].data)
        assertArrayEquals(BACK, after[1].data)
        assertArrayEquals(sound, ArtworkContainerFixtures.chunk(file, "SSND", littleEndian = false))
        assertArrayEquals(common, ArtworkContainerFixtures.chunk(file, "COMM", littleEndian = false))
        assertArrayEquals(name, ArtworkContainerFixtures.chunk(file, "NAME", littleEndian = false))
        assertEquals("Synthetic Artist", MetadataTagIO.readTag(file)?.getFirst(FieldKey.ARTIST))
    }

    @Test fun anAiffWithoutATagReceivesItsFirstCover() {
        val file = ArtworkContainerFixtures.aiff(music, id3 = null)

        assertEquals(ArtworkWriteResult.Written, write(file))

        assertArrayEquals(REPLACEMENT, pictures(file).single().data)
    }

    @Test fun aLowercaseAiffId3ChunkIsEditedUnderItsOwnIdentifier() {
        val file = ArtworkContainerFixtures.aiff(music, id3 = null, extraChunks = listOf("id3 " to ArtworkContainerFixtures.defaultId3()))
        val ids = ArtworkContainerFixtures.chunks(file, littleEndian = false).map { it.first }

        assertEquals(ArtworkWriteResult.Written, write(file))

        assertEquals(ids, ArtworkContainerFixtures.chunks(file, littleEndian = false).map { it.first })
        assertEquals(listOf(3, 4, 6), pictures(file).map { it.pictureType })
        assertArrayEquals(REPLACEMENT, pictures(file).first().data)
    }

    @Test fun aStagedAiffWhoseSoundChangedIsNeverCommitted() {
        val file = ArtworkContainerFixtures.aiff(music)
        val hooks = tamperStaged { staged -> flipByte(staged, ArtworkContainerFixtures.chunkBodyOffset(staged, "SSND", false) + 200) }
        assertRefused(file, ArtworkWriteRefusal.VERIFICATION_FAILED, hooks)
    }

    // --- Ogg Vorbis -------------------------------------------------------------------------------

    @Test fun anOggFrontIsReplacedAndTheBackCoverCommentsAndAudioPacketsAreKept() {
        val file = ArtworkContainerFixtures.oggVorbis(music)
        val original = copyOf(file, "original.ogg")
        val edits = mapOf(FieldKey.TITLE to MetadataTextEdit(listOf("Edited title")))

        val result = write(file, textEdits = edits) { written -> MetadataTagIO.readTag(written)?.getFirst(FieldKey.TITLE) == "Edited title" }

        assertEquals(ArtworkWriteResult.Written, result)
        val after = pictures(file)
        assertEquals(listOf(3, 4), after.map { it.pictureType })
        assertArrayEquals(REPLACEMENT, after[0].data)
        assertArrayEquals(BACK, after[1].data)
        assertEquals("Back side", after[1].description)
        val tag = MetadataTagIO.readTag(file) as VorbisCommentTag
        assertEquals("Synthetic Artist", tag.getFirst(FieldKey.ARTIST))
        assertEquals("A comment that must survive", tag.getFirst(FieldKey.COMMENT))
        assertEquals("Synthetic vendor", tag.vendor)
        assertEquals(
            AudioContainerLayout.read(original, AudioContainerKind.OGG_VORBIS).structure,
            AudioContainerLayout.read(file, AudioContainerKind.OGG_VORBIS).structure
        )
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun aLargeOggCoverThatRenumbersEveryLaterPageKeepsTheAudioPackets() {
        val file = ArtworkContainerFixtures.oggVorbis(music)
        val original = copyOf(file, "original.ogg")
        val pagesBefore = ArtworkContainerFixtures.oggPages(file).size
        // Larger than one page, so the comment header spans new pages and later pages are renumbered.
        val large = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte()) + Random(51).nextBytes(90_000)

        val result = write(file, change = FrontArtworkChange.Replace(FrontArtworkImageData(large, "image/jpeg", 1, 1)))

        assertEquals(ArtworkWriteResult.Written, result)
        assertTrue(ArtworkContainerFixtures.oggPages(file).size > pagesBefore)
        assertArrayEquals(large, pictures(file).first().data)
        assertTrue(AudioContainerLayout.contentPreserved(original, file, AudioContainerKind.OGG_VORBIS))
    }

    @Test fun anOggFrontIsRemovedAndTheBackCoverKept() {
        val file = ArtworkContainerFixtures.oggVorbis(music)

        assertEquals(ArtworkWriteResult.Written, write(file, change = FrontArtworkChange.Clear))

        assertEquals(listOf(4), pictures(file).map { it.pictureType })
    }

    @Test fun anOggWithoutPicturesReceivesItsFirstCover() {
        val file = ArtworkContainerFixtures.oggVorbis(music, comments = listOf("TITLE=Synthetic title"))

        assertEquals(ArtworkWriteResult.Written, write(file))

        assertArrayEquals(REPLACEMENT, pictures(file).single().data)
    }

    @Test fun anUndecodableOggPictureIsNeverDropped() {
        val comments = listOf("TITLE=Synthetic title", "METADATA_BLOCK_PICTURE=bm90IGEgcGljdHVyZQ==")
        val file = ArtworkContainerFixtures.oggVorbis(music, comments = comments)
        assertRefused(file, ArtworkWriteRefusal.UNREADABLE_PICTURE)
    }

    @Test fun opusInAnOggFileIsRefusedBeforeAnyCopy() {
        val file = ArtworkContainerFixtures.oggVorbis(music, identification = "OpusHead".toByteArray(Charsets.ISO_8859_1) + ByteArray(11))
        assertRefused(file, ArtworkWriteRefusal.UNSUPPORTED_FORMAT)
    }

    @Test fun chainedOggStreamsAreRefused() {
        val file = File(music, "chained.ogg").apply {
            writeBytes(ArtworkContainerFixtures.oggStream(serial = 1) + ArtworkContainerFixtures.oggStream(serial = 2))
        }
        assertRefused(file, ArtworkWriteRefusal.UNSUPPORTED_FORMAT)
    }

    @Test fun anOggPageWithABadChecksumIsRefused() {
        val file = ArtworkContainerFixtures.oggVorbis(music)
        flipByte(file, ArtworkContainerFixtures.oggPages(file).last().last)
        assertRefused(file, ArtworkWriteRefusal.UNSUPPORTED_FORMAT)
    }

    @Test fun aStagedOggWhoseAudioChangedIsNeverCommitted() {
        val file = ArtworkContainerFixtures.oggVorbis(music)
        // A valid page (checksummed again) whose last audio byte differs.
        val hooks = tamperStaged { staged -> ArtworkContainerFixtures.rewriteOggPage(staged, -1) { page -> page[page.size - 1] = (page[page.size - 1] + 1).toByte() } }
        assertRefused(file, ArtworkWriteRefusal.VERIFICATION_FAILED, hooks)
    }

    @Test fun aStagedOggWhoseGranulePositionChangedIsNeverCommitted() {
        val file = ArtworkContainerFixtures.oggVorbis(music)
        val hooks = tamperStaged { staged -> ArtworkContainerFixtures.rewriteOggPage(staged, -1) { page -> page[6] = (page[6] + 1).toByte() } }
        assertRefused(file, ArtworkWriteRefusal.VERIFICATION_FAILED, hooks)
    }

    // --- The Ogg layout itself --------------------------------------------------------------------

    @Test fun oggPagesRenumberedAfterLongerHeadersStillCarryTheSameAudio() {
        val onePage = ArtworkContainerFixtures.oggVorbis(music, name = "one.ogg")
        val twoPages = ArtworkContainerFixtures.oggVorbis(music, name = "two.ogg", headerSegments = 3)
        assertNotEquals(ArtworkContainerFixtures.oggPages(onePage).size, ArtworkContainerFixtures.oggPages(twoPages).size)

        assertTrue(AudioContainerLayout.contentPreserved(onePage, twoPages, AudioContainerKind.OGG_VORBIS))
    }

    @Test fun oggAudioPacketsInAnotherOrderAreDetected() {
        val audio = ArtworkContainerFixtures.vorbisAudio()
        val swapped = audio.toMutableList().apply {
            val first = this[3]
            this[3] = OggPacket(this[4].bytes, first.granule)
            this[4] = OggPacket(first.bytes, this[4].granule)
        }
        val original = ArtworkContainerFixtures.oggVorbis(music, name = "a.ogg", audio = audio)
        val reordered = ArtworkContainerFixtures.oggVorbis(music, name = "b.ogg", audio = swapped)

        assertFalse(AudioContainerLayout.contentPreserved(original, reordered, AudioContainerKind.OGG_VORBIS))
    }

    @Test fun anotherSerialNumberIsDetected() {
        val original = ArtworkContainerFixtures.oggVorbis(music, name = "a.ogg", serial = 1)
        val other = ArtworkContainerFixtures.oggVorbis(music, name = "b.ogg", serial = 2)

        assertFalse(AudioContainerLayout.contentPreserved(original, other, AudioContainerKind.OGG_VORBIS))
    }

    @Test fun ourOggChecksumMatchesTheTagWritersOwn() {
        val page = ArtworkContainerFixtures.oggStream(serial = 7).copyOf(58)
        val stored = java.nio.ByteBuffer.wrap(page, 22, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
        for (index in 22 until 26) page[index] = 0
        // The first page: 27 header bytes, one lacing value and the 30-byte identification header.
        assertEquals(stored, AudioContainerLayout.oggCrc(0, page, page.size))
    }

    @Test fun dataAfterTheLastOggPageIsRefusedUnlessItIsAnId3v1Tag() {
        val version1 = "TAG".toByteArray(Charsets.ISO_8859_1) + ByteArray(125)
        val file = ArtworkContainerFixtures.oggVorbis(music)
        val plain = copyOf(file, "plain.ogg")
        listOf(ByteArray(128), version1.copyOf(127), version1 + ByteArray(1), version1 + version1).forEachIndexed { index, data ->
            val trailing = copyOf(plain, "trailing-$index.ogg").apply { appendBytes(data) }
            assertThrows(AudioContainerMismatchException::class.java) { AudioContainerLayout.read(trailing, AudioContainerKind.OGG_VORBIS) }
        }

        file.appendBytes(version1)
        assertTrue(AudioContainerLayout.contentPreserved(file, copyOf(file, "tagged.ogg"), AudioContainerKind.OGG_VORBIS))
        assertFalse("The tag may not go", AudioContainerLayout.contentPreserved(file, plain, AudioContainerKind.OGG_VORBIS))
    }
}
