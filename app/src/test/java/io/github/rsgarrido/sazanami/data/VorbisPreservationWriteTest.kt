package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.net.Uri
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.BACK
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.FRONT
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.MEDIA
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.REPLACEMENT
import io.github.rsgarrido.sazanami.lyrics.FileEmbeddedLyricsReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock

/**
 * What every way of writing a FLAC or Ogg Vorbis file (text, artwork, both, and lyrics) leaves of its
 * comments, metadata blocks, pages and packets, compared by their bytes, and which edits are refused
 * with the file untouched. Generated fixtures in a temporary folder only.
 */
class VorbisPreservationWriteTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private val playback = PlaybackFileUsage()
    private val identity = EmbeddedLyricsTargetIdentity("", "track-1", "synthetic")
    private val image = FrontArtworkImageData(REPLACEMENT, "image/jpeg", 1, 1)
    private val titleEdit = mapOf(FieldKey.TITLE to edit("Edited title"))
    private val newFront = BatchArtworkExecutionEdit.Replace(EmbeddedArtworkFixtures.replacementArtwork())

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
    }

    // --- Comments -------------------------------------------------------------------------------------

    private fun latin(text: String) = text.toByteArray(Charsets.ISO_8859_1)

    private fun utf8(vararg comments: String) = comments.map { it.toByteArray(Charsets.UTF_8) }

    /** Not UTF-8, as some encoders write it. */
    private val vendor = latin("Vendor \u00e9 1.0")

    /** Comments the tag library converts, renames, reorders or groups when it writes them. */
    private fun unusual(title: String = "title=Synthetic title", lyrics: String = "LYRICS=Old words"): List<ByteArray> =
        utf8(title, "ARTIST=Synthetic Artist", "CUSTOM=One") +
            latin("NOTE=Caf\u00e9") +
            utf8("custom=Two", "a comment without a name", "", "CUSTOM=One", "=a value without a name", lyrics, "REPLAYGAIN_TRACK_GAIN=-6.50 dB", "EMPTY=")

    private fun header(comments: List<ByteArray>, trailing: ByteArray = ByteArray(0), count: Int = comments.size): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(ArtworkContainerFixtures.le32(vendor.size))
        out.write(vendor)
        out.write(ArtworkContainerFixtures.le32(count))
        comments.forEach { comment ->
            out.write(ArtworkContainerFixtures.le32(comment.size))
            out.write(comment)
        }
        out.write(trailing)
        return out.toByteArray()
    }

    /** The comment header of [file], as its container holds it. */
    private fun storedHeader(file: File): ByteArray =
        if (file.extension != "flac") packets(file)[1].bytes.drop(7).toByteArray() else blocks(file).single { it.type == 4 }.body

    private fun assertComments(file: File, expected: List<ByteArray>) = assertArrayEquals(
        "${file.name}: comments", header(expected, if (file.extension != "flac") OGG_TRAILING else ByteArray(0)), storedHeader(file)
    )

    // --- FLAC files -----------------------------------------------------------------------------------

    private class Block(val type: Int, val body: ByteArray) {
        val isSpace: Boolean get() = type == 1 && body.all { it == 0.toByte() }
        val signature: Pair<Int, List<Byte>> get() = type to body.toList()
    }

    private fun flac(name: String, blocks: List<Block>, prefix: ByteArray = ByteArray(0)): File {
        val out = ByteArrayOutputStream()
        out.write(prefix)
        out.write(latin("fLaC"))
        blocks.forEachIndexed { index, block ->
            val last = if (index == blocks.lastIndex) 1 shl 31 else 0
            out.write(ByteBuffer.allocate(4).putInt(last or (block.type shl 24) or block.body.size).array())
            out.write(block.body)
        }
        out.write(LyricsAudioFixtures.flacFrames())
        return File(music, name).apply { writeBytes(out.toByteArray()) }
    }

    /** The blocks of [file]; its audio must follow the last one. */
    private fun blocks(file: File, prefix: Int = 0): List<Block> {
        val input = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.BIG_ENDIAN)
        input.position(prefix + 4)
        val blocks = mutableListOf<Block>()
        do {
            val header = input.getInt()
            blocks += Block(header ushr 24 and 0x7f, ByteArray(header and 0xffffff).also { input.get(it) })
        } while (header >= 0)
        assertArrayEquals("${file.name}: audio", LyricsAudioFixtures.flacFrames(), ByteArray(input.remaining()).also { input.get(it) })
        return blocks
    }

    /** Stream information and a seek table that the tag library accepts. */
    private val infoAndSeekTable: List<Block> by lazy {
        blocks(LyricsAudioFixtures.flac(temporary.newFolder(), picture = false)).filter { it.type == 0 || it.type == 3 }
    }

    private val disc = LyricsAudioFixtures.flacPicture(MEDIA, 6, "Disc")
    private val front = LyricsAudioFixtures.flacPicture(FRONT, 3, "Cover")
    private val back = LyricsAudioFixtures.flacPicture(BACK, 4, "Back side")

    /** Every kind of block, in no usual order; with [undefined], one of a type that is not defined yet. */
    private fun allBlocks(comments: List<ByteArray> = unusual(), undefined: Boolean = true, padding: Int = 2048): List<Block> = listOfNotNull(
        infoAndSeekTable[0],
        Block(2, latin("SZNM first application")),
        infoAndSeekTable[1],
        Block(5, latin("CUE-DATA") + ByteArray(400) { it.toByte() }),
        Block(1, latin("not only zeros") + ByteArray(20)),
        Block(40, latin("UNDEFINED") + byteArrayOf(0, 1, 2)).takeIf { undefined },
        Block(4, header(comments)),
        Block(6, disc),
        Block(6, front),
        Block(6, back),
        Block(2, latin("SZNM second application")),
        Block(1, ByteArray(padding))
    )

    private fun signatures(blocks: List<Block>, vararg but: Int) = blocks.filter { !it.isSpace && it.type !in but }.map { it.signature }

    private fun picturesOf(file: File, prefix: Int = 0) = blocks(file, prefix).filter { it.type == 6 }.map { it.body.toList() }

    // --- Ogg files ------------------------------------------------------------------------------------

    /** [granule] is that of the page the packet ends on, if it is the last to end there; [last] marks the end of the stream. */
    private data class Packet(val bytes: List<Byte>, val granule: Long?, val last: Boolean)

    /** The packets of [file], whose pages must be sound by the tag library's own checksum. */
    private fun packets(file: File): List<Packet> {
        val whole = file.readBytes()
        val tagged = whole.size > 128 && String(whole, whole.size - 128, 3, Charsets.ISO_8859_1) == "TAG"
        val pages = if (tagged) File(temporary.newFolder(), file.name).apply { writeBytes(whole.copyOf(whole.size - 128)) } else file
        val bytes = pages.readBytes()
        val packets = mutableListOf<Packet>()
        val packet = ByteArrayOutputStream()
        var open = false
        ArtworkContainerFixtures.oggPages(pages).forEachIndexed { index, range ->
            val page = bytes.copyOfRange(range.first.toInt(), range.last.toInt() + 1)
            val label = "${file.name}: page $index"
            assertArrayEquals("$label: checksum", ArtworkContainerFixtures.withChecksum(page.copyOf()), page)
            val fields = ByteBuffer.wrap(page).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals("$label: sequence", index, fields.getInt(18))
            val flags = page[5].toInt()
            assertEquals("$label: continuation", open, flags and 1 != 0)
            assertEquals("$label: beginning", index == 0, flags and 2 != 0)
            val lacing = List(page[26].toInt() and 0xff) { page[27 + it].toInt() and 0xff }
            val end = lacing.indexOfLast { it < 255 }
            if (end < 0) assertEquals("$label: nothing ends here", -1L, fields.getLong(6))
            var offset = 27 + lacing.size
            lacing.forEachIndexed { segment, size ->
                packet.write(page, offset, size)
                offset += size
                open = size == 255
                if (!open) {
                    packets += Packet(packet.toByteArray().toList(), if (segment == end) fields.getLong(6) else null, segment == end && flags and 4 != 0)
                    packet.reset()
                }
            }
        }
        assertFalse("${file.name}: complete", open)
        return packets
    }

    private fun ogg(
        name: String,
        comments: List<ByteArray> = unusual(),
        headerSegments: Int = 255,
        audioOnHeaderPage: Boolean = false,
        audio: List<ArtworkContainerFixtures.OggPacket> = ArtworkContainerFixtures.vorbisAudio(),
        header: ByteArray = header(comments, OGG_TRAILING)
    ) = ArtworkContainerFixtures.oggVorbis(
        music, name, headerSegments = headerSegments, audio = audio,
        commentHeader = latin("\u0003vorbis") + header, audioOnHeaderPage = audioOnHeaderPage
    )

    /** The identification and setup headers and the audio with its timing are as in [before]. */
    private fun assertStreamKept(before: List<Packet>, file: File) {
        val after = packets(file)
        assertEquals(file.name, before.size, after.size)
        assertEquals("${file.name}: identification", before[0], after[0])
        assertEquals("${file.name}: setup", before[2].bytes, after[2].bytes)
        assertEquals("${file.name}: audio", before.drop(3), after.drop(3))
    }

    private val version1 = (latin("TAG") + latin("Stored v1 title")).copyOf(128)

    private fun picture(bytes: ByteArray) = "METADATA_BLOCK_PICTURE=" + Base64.getEncoder().encodeToString(bytes)

    // --- Writes ---------------------------------------------------------------------------------------

    private fun writer(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE, memory: OggMemoryLimit = OggMemoryLimit()) =
        ArtworkMetadataFileWriter(work, hooks, playback, oggMemory = memory)

    private fun repository(writer: ArtworkMetadataFileWriter = writer()) =
        TagEditorRepository(EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)::isPending, writer)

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

    private fun edit(vararg values: String) = MetadataTextEdit(values.toList())

    private fun single(file: File, change: EditableSongTags.() -> EditableSongTags): TagEditorOutcome = repository().writeTagsAndArtwork(
        mock(Context::class.java), song(file), repository().readTags(song(file)).change(), artworkUri = null
    ).outcome

    private fun batch(
        file: File,
        edits: Map<FieldKey, MetadataTextEdit> = titleEdit,
        artwork: BatchArtworkExecutionEdit = BatchArtworkExecutionEdit.Untouched
    ) = repository().writeExplicitMetadataPatch(mock(Context::class.java), song(file), edits, artwork)

    private fun assertWritten(
        file: File,
        edits: Map<FieldKey, MetadataTextEdit> = titleEdit,
        artwork: BatchArtworkExecutionEdit = BatchArtworkExecutionEdit.Untouched
    ) = batch(file, edits, artwork).let { assertTrue("${file.name}: ${it.message}", it.wasSuccessful) }

    private val textWrites = mapOf<String, (File) -> Unit>(
        "single" to { file -> assertEquals(file.name, TagEditorOutcome.SAVED, single(file) { copy(title = "Edited title") }) },
        "batch" to { file -> assertWritten(file) }
    )

    private val guard = object : EmbeddedLyricsWriteGuard {
        override fun isCurrent() = true
        override fun beginCommit() = true
    }

    private fun lyricsWriter() = EmbeddedLyricsFileWriter(work, MetadataFileWriteLocks(), FileEmbeddedLyricsReader(), playback = playback)

    private fun writeLyrics(file: File, text: String) {
        val offered = lyricsWriter().inspect(file, false) as EmbeddedLyricsInspection.Writable
        val written = lyricsWriter().write(file, text, false, offered.revision, guard)
        assertTrue("${file.name}: ${(written as? EmbeddedLyricsWriteResult.NotWritten)?.problem}", written is EmbeddedLyricsWriteResult.Written)
    }

    private fun assertUntouched(file: File, write: () -> Unit) {
        val before = file.readBytes()
        file.setLastModified(1_600_000_000_000)
        val modified = file.lastModified()
        write()
        assertArrayEquals("${file.name}: byte for byte as it was", before, file.readBytes())
        assertEquals("${file.name}: never opened for writing", modified, file.lastModified())
        assertTrue("${file.name}: nothing is left behind", work.list()!!.isEmpty())
    }

    /** Every way of writing refuses [file], and a batch does not try it again. */
    private fun assertRefusedForGood(file: File) = assertUntouched(file) {
        assertEquals(file.name, TagEditorOutcome.TEXT_LAYOUT_UNSUPPORTED, single(file) { copy(title = "Edited title") })
        val text = batch(file)
        assertEquals("${file.name}: ${text.message}", ExplicitPatchFailureKind.TEXT_UNSUPPORTED, text.failureKind)
        val artwork = batch(file, emptyMap(), newFront)
        assertEquals("${file.name}: ${artwork.message}", ExplicitPatchFailureKind.ARTWORK_UNSUPPORTED, artwork.failureKind)
        listOf(text, artwork).forEach { assertEquals("Not retried", BatchTargetStatus.UNSUPPORTED, it.failureKind.toTargetStatus()) }
        assertTrue(file.name, lyricsWriter().inspect(file, false) is EmbeddedLyricsInspection.NotWritable)
    }

    // --- Unedited comments ----------------------------------------------------------------------------

    @Test fun aTextEditKeepsEveryOtherCommentItsBytesAndItsPlace() {
        textWrites.forEach { (name, write) ->
            listOf(flac("$name.flac", allBlocks()), flac("$name-defined.flac", allBlocks(undefined = false)), ogg("$name.ogg")).forEach { file ->
                write(file)
                assertComments(file, unusual(title = "TITLE=Edited title"))
            }
        }
    }

    @Test fun anEditedFieldReplacesItsCommentsWhereTheFirstOneWas() {
        val comments = utf8("ARTIST=One", "NOTE=a", "Artist=Two", "COMMENT=Gone", "TITLE=Same", "NOTE=b", "comment=Gone too")
        listOf(flac("fields.flac", listOf(infoAndSeekTable[0], Block(4, header(comments)))), ogg("fields.ogg", comments)).forEach { file ->
            assertWritten(
                file, mapOf(FieldKey.ARTIST to edit("New \u6ce2", "Newer"), FieldKey.COMMENT to MetadataTextEdit(emptyList()), FieldKey.ALBUM to edit("Added"))
            )
            assertComments(file, utf8("ARTIST=New \u6ce2", "ARTIST=Newer", "NOTE=a", "TITLE=Same", "NOTE=b", "ALBUM=Added"))
        }
    }

    @Test fun valuesThatHaveNoEncodingOrAreTooLongForTheReaderAreRefused() {
        listOf(flac("values.flac", allBlocks()), ogg("values.ogg")).forEach { file ->
            listOf("half a pair \ud83c", "with a \u0000 inside", "x".repeat(StoredVorbisHeader.MAX_COMMENT_BYTES)).forEach { value ->
                assertUntouched(file) {
                    val refused = batch(file, mapOf(FieldKey.ALBUM to edit(value)))
                    assertEquals(file.name, ExplicitPatchFailureKind.VALUE_UNSUPPORTED, refused.failureKind)
                    assertEquals("Not retried", BatchTargetStatus.UNSUPPORTED, refused.failureKind.toTargetStatus())
                }
            }
        }
    }

    // --- Fields under another name --------------------------------------------------------------------

    private fun withComments(name: String, comments: List<ByteArray>) = listOf(
        flac("$name.flac", listOf(infoAndSeekTable[0], Block(4, header(comments)))), ogg("$name.ogg", comments), ogg("$name.oga", comments)
    )

    @Test fun aFieldStoredUnderAnotherNameIsShownEditedAndCleared() {
        val only = utf8("YEAR=2010", "TITLE=Same", "ALBUM ARTIST=Old band")
        withComments("only", only).forEach { file ->
            val shown = repository().readTags(song(file))
            assertEquals(file.name, "2010", shown.year)
            assertEquals(file.name, "Old band", shown.albumArtist)
            assertEquals(file.name, TagEditorOutcome.SAVED, single(file) { copy(year = "2011", albumArtist = "New band") })
            assertComments(file, utf8("DATE=2011", "TITLE=Same", "ALBUMARTIST=New band"))
        }
        val cleared = mapOf(FieldKey.YEAR to MetadataTextEdit(emptyList()), FieldKey.ALBUM_ARTIST to MetadataTextEdit(emptyList()))
        withComments("cleared", only).forEach { file ->
            assertWritten(file, cleared)
            assertComments(file, utf8("TITLE=Same"))
        }
    }

    @Test fun aCopyUnderAnotherNameFollowsItsFieldAndAnotherStatementIsKept() {
        val year = mapOf(FieldKey.YEAR to edit("2011"))
        withComments("copy", utf8("DATE=2010-05-01", "YEAR=2010", "NOTE=a")).forEach { file ->
            assertWritten(file, year)
            assertComments(file, utf8("DATE=2011", "NOTE=a"))
        }
        val differs = utf8("DATE=2010-05-01", "YEAR=1969", "NOTE=a")
        withComments("differs", differs).forEach { file ->
            assertWritten(file, year)
            assertComments(file, utf8("DATE=2011", "YEAR=1969", "NOTE=a"))
            assertWritten(file, mapOf(FieldKey.YEAR to MetadataTextEdit(emptyList())))
            assertComments(file, utf8("NOTE=a"))
        }
        // Neither is touched by another edit.
        withComments("other", differs).forEach { file ->
            assertWritten(file, mapOf(FieldKey.ALBUM to edit("Added")))
            assertComments(file, differs + utf8("ALBUM=Added"))
        }
    }

    @Test fun losingAnotherStatementUnderAnotherNameIsNoticed() {
        fun file(name: String, vararg comments: String) = flac("$name.flac", listOf(infoAndSeekTable[0], Block(4, header(utf8(*comments)))))
        val original = file("before", "DATE=2010", "YEAR=1969")
        fun preserved(after: File) = VorbisPreservation.preserved(original, after, AudioContainerKind.FLAC, setOf(FieldKey.YEAR))
        assertTrue(preserved(file("kept", "DATE=2011", "YEAR=1969")))
        assertFalse(preserved(file("lost", "DATE=2011")))
        assertTrue(preserved(file("cleared")))
        assertFalse("It would be shown in place of the cleared one", preserved(file("left", "YEAR=1969")))
    }

    @Test fun replayGainIsReadFromAFlacFileWithAnUndefinedBlock() {
        listOf(true, false).forEach { undefined ->
            val gain = repository().readReplayGainTags(song(flac("gain-$undefined.flac", allBlocks(undefined = undefined))))
            assertEquals(-6.5f, requireNotNull(gain.trackGainDb), 0.001f)
        }
    }

    // --- FLAC blocks ----------------------------------------------------------------------------------

    @Test fun everyOtherFlacBlockKeepsItsBytesAndItsPlace() {
        listOf(true, false).forEach { undefined ->
            textWrites.forEach { (name, write) ->
                val file = flac("blocks-$name-$undefined.flac", allBlocks(undefined = undefined))
                val before = AudioContainerLayout.read(file, AudioContainerKind.FLAC)

                write(file)

                assertEquals(file.name, signatures(allBlocks(unusual(title = "TITLE=Edited title"), undefined)), signatures(blocks(file)))
                assertTrue("The audio is not moved", before.payloadInPlace(AudioContainerLayout.read(file, AudioContainerKind.FLAC)))
            }
        }
    }

    @Test fun aNewFlacFrontCoverLeavesTheOtherPicturesBlocksAndComments() {
        listOf(emptyMap<FieldKey, MetadataTextEdit>(), titleEdit).forEach { edits ->
            val file = flac("front-${edits.size}.flac", allBlocks())

            assertWritten(file, edits, newFront)

            val comments = if (edits.isEmpty()) unusual() else unusual(title = "TITLE=Edited title")
            assertEquals(signatures(allBlocks(comments), 6), signatures(blocks(file), 6))
            val pictures = picturesOf(file)
            assertEquals("The front cover first", listOf(disc.toList(), back.toList()), pictures.drop(1))
            assertArrayEquals(REPLACEMENT, EmbeddedPictureInventory.list(MetadataTagIO.readTag(file)!!).first().data)
        }
    }

    @Test fun clearingAndReplacingFlacCoversLeavesTheOthersWhereTheyAre() {
        // With the disc picture left, readers would show that one as the front cover, so clearing is refused.
        val frontAndBack = allBlocks().filterNot { it.body === disc }
        val cleared = flac("cleared.flac", frontAndBack)
        assertWritten(cleared, emptyMap(), BatchArtworkExecutionEdit.Clear)
        assertEquals(signatures(frontAndBack.filterNot { it.body === front }), signatures(blocks(cleared)))

        val backed = flac("backed.flac", allBlocks())
        val written = writer().writeReviewedBack(backed, identity, image, AudioFileRevision.of(backed)!!, guard)
        assertEquals(ArtworkWriteResult.Written, written)
        assertEquals(signatures(allBlocks(), 6), signatures(blocks(backed), 6))
        assertEquals(listOf(disc.toList(), front.toList()), picturesOf(backed).dropLast(1))
        assertNotEquals(back.toList(), picturesOf(backed).last())
    }

    @Test fun flacLyricsLeaveEverythingElse() {
        val file = flac("lyrics.flac", allBlocks())
        writeLyrics(file, "New words \u6ce2")
        assertEquals(signatures(allBlocks(unusual(lyrics = "LYRICS=New words \u6ce2"))), signatures(blocks(file)))
    }

    @Test fun aFlacFileWithoutCommentsReceivesThemOnlyForText() {
        val bare = listOf(infoAndSeekTable[0], Block(6, disc))
        val artwork = flac("bare-artwork.flac", bare)
        assertWritten(artwork, emptyMap(), newFront)
        assertTrue(blocks(artwork).none { it.type == 4 })

        val text = flac("bare-text.flac", bare)
        assertWritten(text)
        val stored = StoredVorbisHeader.parse(blocks(text).single { it.type == 4 }.body)
        assertEquals(VorbisCommentTag.DEFAULT_VENDOR, String(stored.vendor, Charsets.UTF_8))
        assertEquals(listOf("TITLE=Edited title"), stored.comments.map { String(it, Charsets.UTF_8) })
        assertEquals(signatures(bare), signatures(blocks(text), 4))
    }

    @Test fun flacMetadataThatOutgrowsItsPaddingByAnyAmountStaysSound() {
        // The space left over may be too small for the header of a padding block.
        (1..14).forEach { growth ->
            val file = flac("growth-$growth.flac", allBlocks(padding = 8))
            val title = "Synthetic title" + "x".repeat(growth)
            assertWritten(file, mapOf(FieldKey.TITLE to edit(title)))
            assertEquals(signatures(allBlocks(unusual(title = "TITLE=$title"))), signatures(blocks(file)))
        }
    }

    // --- An ID3v2 tag before FLAC ---------------------------------------------------------------------

    @Test fun anId3TagBeforeAFlacStreamIsKeptByEveryWrite() {
        val prefix = ArtworkContainerFixtures.defaultId3()
        val writes = textWrites + mapOf<String, (File) -> Unit>(
            "artwork" to { file -> assertWritten(file, emptyMap(), newFront) },
            "both" to { file -> assertWritten(file, titleEdit, newFront) },
            "lyrics" to { file -> writeLyrics(file, "New words") }
        )
        listOf(2048, 0).forEach { padding ->
            writes.forEach { (name, write) ->
                // Read by the tag library, and around the block it does not know.
                val stored = allBlocks(undefined = padding == 0, padding = padding)
                val file = flac("prefix-$name-$padding.flac", stored, prefix)

                write(file)

                assertArrayEquals("$name: the ID3 tag", prefix, file.readBytes().copyOf(prefix.size))
                val after = blocks(file, prefix.size)
                assertEquals("$name: blocks", signatures(stored, 4, 6), signatures(after, 4, 6))
                if (name != "artwork" && name != "both") assertEquals("$name: pictures", listOf(disc, front, back).map { it.toList() }, picturesOf(file, prefix.size))
            }
        }
    }

    @Test fun anId3TagThatIsNotDirectlyBeforeTheStreamIsRefused() {
        val prefix = ArtworkContainerFixtures.defaultId3()
        assertRefusedForGood(flac("gap.flac", allBlocks(), prefix + ByteArray(16)))
        assertRefusedForGood(flac("overlong.flac", allBlocks(), prefix.copyOf().also { it[6] = 0x7f }))
    }

    // --- Malformed files --------------------------------------------------------------------------------

    @Test fun flacMetadataThatCannotBeFollowedIsRefusedForGood() {
        val comments = utf8("TITLE=Synthetic title", "ARTIST=Synthetic Artist")
        val info = infoAndSeekTable[0]
        val overlong = header(comments).also { bytes ->
            val at = String(bytes, Charsets.ISO_8859_1).indexOf("ARTIST=")
            ArtworkContainerFixtures.le32(60_000).copyInto(bytes, at - 4)
        }
        mapOf(
            "several" to listOf(info, Block(4, header(comments)), Block(4, header(comments))),
            "overlong" to listOf(info, Block(4, overlong)),
            "overcounted" to listOf(info, Block(4, header(comments, count = 3))),
            "negative" to listOf(info, Block(4, header(comments, count = -1).let { it.copyOf(it.size - 3) })),
            "invalid-type" to listOf(info, Block(4, header(comments)), Block(127, ByteArray(4)))
        ).forEach { (name, blocks) -> assertRefusedForGood(flac("$name.flac", blocks)) }
    }

    @Test fun oggCommentsThatCannotBeFollowedAreRefusedForGood() {
        val comments = utf8("TITLE=Synthetic title")
        assertRefusedForGood(ogg("unframed.ogg", header = header(comments, byteArrayOf(0))))
        val trailing = ogg("trailing.ogg", comments).apply { appendBytes(ByteArray(128)) }
        assertRefusedForGood(trailing)
    }

    // --- Ogg pages ------------------------------------------------------------------------------------

    @Test fun everyOggWriteKeepsTheStreamAndTheOtherComments() {
        val comments = unusual() + utf8(picture(front), "AFTER=the front", picture(back), "LAST=comment")
        listOf(255, 3).forEach { segments ->
            listOf(false, true).forEach { shared ->
                val name = "stream-$segments-$shared"
                textWrites.forEach { (kind, write) ->
                    val file = ogg("$name-$kind.ogg", comments, segments, shared)
                    val before = packets(file)
                    write(file)
                    assertStreamKept(before, file)
                    assertComments(file, unusual(title = "TITLE=Edited title") + comments.drop(unusual().size))
                }
                val file = ogg("$name-artwork.ogg", comments, segments, shared)
                val before = packets(file)
                assertWritten(file, emptyMap(), newFront)
                assertStreamKept(before, file)
                val after = StoredVorbisHeader.parse(storedHeader(file)).comments.map { it.toList() }
                val new = after.single { comment -> comments.none { it.toList() == comment } }
                // The new cover is directly before the picture that follows it.
                val expected = comments.map { it.toList() }.filterNot { it == picture(front).toByteArray().toList() }.toMutableList()
                expected.add(expected.indexOf(picture(back).toByteArray().toList()), new)
                assertEquals(name, expected, after)
            }
        }
    }

    @Test fun oggHeadersGrowAndShrinkAcrossPageBoundaries() {
        val file = ogg("sizes.ogg", utf8("TITLE=Synthetic title", "NOTE=kept"))
        val original = file.readBytes()
        val before = packets(file)
        val rest = before[1].bytes.size - "Synthetic title".length
        // Around full pages, and where a packet ends with an empty segment on the page it fills or the next.
        listOf(255, 510, 64_769, 64_770, 65_024, 65_025, 65_026, 65_280, 130_049, 130_050, 130_051, 300).forEach { size ->
            val title = "x".repeat(size - rest)
            assertWritten(file, mapOf(FieldKey.TITLE to edit(title)))
            assertStreamKept(before, file)
            assertEquals(size, packets(file)[1].bytes.size)
            assertComments(file, utf8("TITLE=$title", "NOTE=kept"))
        }
        assertWritten(file, mapOf(FieldKey.TITLE to edit("Synthetic title")))
        assertArrayEquals("As it was at first", original, file.readBytes())
    }

    @Test fun anId3v1TagAfterAnOggStreamIsKeptByEveryWrite() {
        val writes = textWrites + mapOf<String, (File) -> Unit>("artwork" to { file -> assertWritten(file, emptyMap(), newFront) })
        listOf(255, 3).forEach { segments ->
            writes.forEach { (name, write) ->
                val file = ogg("version1-$name-$segments.ogg", headerSegments = segments).apply { appendBytes(version1) }
                val before = packets(file)
                write(file)
                assertArrayEquals(name, version1, file.readBytes().let { it.copyOfRange(it.size - 128, it.size) })
                assertStreamKept(before, file)
            }
        }
    }

    @Test fun aLegacyOggCoverIsReplacedWithItsTypeAndNothingElse() {
        val comments = utf8("TITLE=Synthetic title", "COVERARTMIME=image/png", "COVERART=" + Base64.getEncoder().encodeToString(FRONT), "NOTE=kept")
        val file = ogg("legacy.ogg", comments)

        assertWritten(file, emptyMap(), newFront)

        val after = StoredVorbisHeader.parse(storedHeader(file)).comments.map { String(it, Charsets.UTF_8) }
        assertEquals(listOf("TITLE=Synthetic title", "NOTE=kept"), after.dropLast(1))
        assertTrue(after.last().startsWith("METADATA_BLOCK_PICTURE="))
    }

    // --- Memory ---------------------------------------------------------------------------------------

    @Test fun anOggFileLargerThanTheFreeMemoryIsWrittenPageByPage() {
        val file = ogg("large.ogg", utf8("TITLE=Synthetic title"), audio = ArtworkContainerFixtures.vorbisAudio(count = 4_000))
        val free = 200_000L
        assertTrue(file.length() > free)
        val before = packets(file)

        val result = writer(memory = OggMemoryLimit(available = { free })).writeText(file, identity, titleEdit) { true }

        assertEquals(ArtworkWriteResult.Written, result)
        assertStreamKept(before, file)
        assertComments(file, utf8("TITLE=Edited title"))
    }

    @Test fun oggHeadersTooLargeToEditAreRefusedForGoodAndAShortageOnlyForNow() {
        val file = ogg("limits.ogg")
        fun refused(memory: OggMemoryLimit, title: String = "Edited title"): ArtworkWriteRefusal {
            var refusal: ArtworkWriteRefusal? = null
            assertUntouched(file) {
                val result = writer(memory = memory).writeText(file, identity, mapOf(FieldKey.TITLE to edit(title))) { true }
                refusal = (result as ArtworkWriteResult.NotWritten).refusal
            }
            return refusal!!
        }
        val tooLarge = refused(OggMemoryLimit(maximumHeaderBytes = 100))
        assertEquals(ArtworkWriteRefusal.UNSUPPORTED_FORMAT, tooLarge)
        assertFalse(tooLarge.transient)
        assertEquals("Outgrown by the edit", ArtworkWriteRefusal.UNSUPPORTED_FORMAT, refused(OggMemoryLimit(maximumHeaderBytes = 2_000), "x".repeat(5_000)))
        val shortage = refused(OggMemoryLimit(available = { 0L }))
        assertEquals(ArtworkWriteRefusal.WRITE_FAILED, shortage)
        assertTrue(shortage.transient)
    }

    // --- Verification -----------------------------------------------------------------------------------

    /** The first [old] in [bytes] is overwritten by [new]. */
    private fun overwrite(bytes: ByteArray, old: String, new: String) {
        val at = String(bytes, Charsets.ISO_8859_1).indexOf(old)
        assertTrue("$old is there", at >= 0 && old.length == new.length)
        latin(new).copyInto(bytes, at)
    }

    /** Neither a text edit nor one of the cover is committed when [tamper] changed the edited copy. */
    private fun assertNoticed(label: String, file: File, tamper: (File) -> Unit) {
        val hooks = object : EmbeddedLyricsWriteHooks {
            override fun afterStagedWrite(staged: File) = tamper(staged)
        }
        val refused = ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.VERIFICATION_FAILED)
        assertUntouched(file) {
            assertEquals("$label: text", refused, writer(hooks).writeText(file, identity, titleEdit) { true })
            assertEquals("$label: artwork", refused, writer(hooks).writeReviewed(file, identity, FrontArtworkChange.Replace(image), AudioFileRevision.of(file)!!, guard))
        }
    }

    private val commentTampers = mapOf<String, (ByteArray) -> Unit>(
        "the case of a name" to { bytes -> overwrite(bytes, "custom=Two", "Custom=Two") },
        "a comment without a name" to { bytes -> overwrite(bytes, "a comment without", "a comment w1thout") },
        "text that is not UTF-8" to { bytes -> overwrite(bytes, "NOTE=Caf\u00e9", "NOTE=Caf\u00e8") },
        "the vendor" to { bytes -> overwrite(bytes, "Vendor \u00e9", "Vendor \u00e8") },
        "the order" to { bytes ->
            overwrite(bytes, "CUSTOM=One", "##########")
            overwrite(bytes, "custom=Two", "CUSTOM=One")
            overwrite(bytes, "##########", "custom=Two")
        }
    )

    @Test fun aStagedFlacFileThatLostOrChangedAnythingIsNeverCommitted() {
        val file = flac("tampered.flac", allBlocks(), ArtworkContainerFixtures.defaultId3())
        val tampers = commentTampers + mapOf<String, (ByteArray) -> Unit>(
            "a cue sheet" to { bytes -> overwrite(bytes, "CUE-DATA", "CUE-DATB") },
            "an application" to { bytes -> overwrite(bytes, "second application", "second applicatioN") },
            "an undefined block" to { bytes -> overwrite(bytes, "UNDEFINED", "UNDEFINEd") },
            "padding that holds data" to { bytes -> overwrite(bytes, "not only zeros", "not only zeroS") },
            "the ID3 tag" to { bytes -> bytes[12] = (bytes[12] + 1).toByte() },
            "the audio" to { bytes -> bytes[bytes.size - 1] = (bytes[bytes.size - 1] + 1).toByte() }
        )
        tampers.forEach { (label, tamper) ->
            assertNoticed(label, file) { staged -> staged.writeBytes(staged.readBytes().also(tamper)) }
        }
    }

    @Test fun aStagedOggFileThatLostOrChangedAnythingIsNeverCommitted() {
        val file = ogg("tampered.ogg").apply { appendBytes(version1) }
        commentTampers.forEach { (label, tamper) ->
            assertNoticed(label, file) { staged -> ArtworkContainerFixtures.rewriteOggPage(staged, 1, tamper) }
        }
        assertNoticed("the ID3v1 tag", file) { staged -> staged.writeBytes(staged.readBytes().also { it[it.size - 1] = 9 }) }
        assertNoticed("the ID3v1 tag is gone", file) { staged -> staged.writeBytes(staged.readBytes().let { it.copyOf(it.size - 128) }) }
    }

    @Test fun repeatedCommentsAreComparedInOrder() {
        fun preserved(before: List<ByteArray>, after: List<ByteArray>, vararg edited: FieldKey) = VorbisPreservation.preserved(
            flac("before.flac", listOf(infoAndSeekTable[0], Block(4, header(before)))),
            flac("after.flac", listOf(infoAndSeekTable[0], Block(4, header(after)))),
            AudioContainerKind.FLAC, edited.toSet()
        )
        val original = utf8("TITLE=Synthetic", "COMMENT=One", "COMMENT=Two")
        assertTrue(preserved(original, original))
        assertFalse(preserved(original, utf8("TITLE=Synthetic", "COMMENT=Two", "COMMENT=One")))
        assertFalse(preserved(original, utf8("TITLE=Synthetic", "COMMENT=One")))
        assertTrue(preserved(original, utf8("TITLE=Synthetic", "COMMENT=One"), FieldKey.COMMENT))
    }

    private companion object {
        /** The framing bit, and bytes after it that belong to the packet as well. */
        val OGG_TRAILING = byteArrayOf(1, 0, 0)
    }
}
