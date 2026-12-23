package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.net.Uri
import io.github.rsgarrido.sazanami.data.ArtworkContainerFixtures.infoItem
import io.github.rsgarrido.sazanami.data.ArtworkContainerFixtures.infoList
import io.github.rsgarrido.sazanami.data.ArtworkContainerFixtures.le32
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.BACK
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.FRONT
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.REPLACEMENT
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.jaudiotagger.audio.wav.WavOptions
import org.jaudiotagger.audio.wav.WavSaveOptions
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.id3.AbstractID3v2Frame
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.id3.framebody.FrameBodyCOMM
import org.jaudiotagger.tag.wav.WavTag
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/**
 * A metadata edit of a WAV file changes the items and the tag it asks to change, and nothing else:
 * the written file is compared with the original chunk by chunk, as raw bytes with their headers
 * and pad bytes, and its INFO list with the exact bytes expected. Generated fixtures in a
 * temporary folder only.
 */
class WavPreservationWriteTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private val playback = PlaybackFileUsage()
    private val identity = EmbeddedLyricsTargetIdentity("", "track-1", "synthetic")
    private val titleEdit = mapOf(FieldKey.TITLE to MetadataTextEdit(listOf("Edited title")))
    private val replaceFront = FrontArtworkChange.Replace(FrontArtworkImageData(REPLACEMENT, "image/jpeg", 1, 1))

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
        // As the tag editor configures them.
        TagOptionSingleton.getInstance().apply {
            setWavOptions(WavOptions.READ_ID3_UNLESS_ONLY_INFO)
            setWavSaveOptions(WavSaveOptions.SAVE_BOTH)
        }
    }

    // --- Fixtures ---------------------------------------------------------------------------------

    /** A chunk as stored: header, body and, for an odd size, [pad]. */
    private fun chunk(id: String, body: ByteArray, pad: Int = 0): ByteArray =
        id.toByteArray(Charsets.ISO_8859_1) + le32(body.size) + body + if (body.size % 2 == 1) byteArrayOf(pad.toByte()) else byteArrayOf()

    private fun riff(chunks: List<ByteArray>): ByteArray {
        val body = chunks.fold(ByteArray(0), ByteArray::plus)
        return "RIFF".toByteArray() + le32(body.size + 4) + "WAVE".toByteArray() + body
    }

    private fun wav(name: String, vararg chunks: ByteArray): File = File(music, name).apply { writeBytes(riff(chunks.toList())) }

    private val format = chunk(
        "fmt ",
        ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(1).putShort(1).putInt(8_000).putInt(16_000).putShort(2).putShort(16).array()
    )
    private val broadcast = chunk("bext", "minimal-broadcast-extension".toByteArray(), pad = 0x7f)
    private val cues = chunk("cue ", le32(1) + le32(1) + le32(100) + "data".toByteArray() + le32(0) + le32(0) + le32(100))
    private val audio = chunk("data", ArtworkContainerFixtures.pcm())
    private val labels = chunk("LIST", ArtworkContainerFixtures.cueLabels())
    private val unknown = chunk("Xtra", byteArrayOf(9, 8, 7, 6, 5), pad = 0x55)

    /** "Café" in Latin-1, which is not UTF-8. */
    private val latin1 = "ICMT" to "Caf\u00e9".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0)

    private fun info(vararg items: Pair<String, ByteArray>) = chunk("LIST", infoList(items.toList()))

    private val frames = listOf(
        LyricsAudioFixtures.id3Text(3, "TIT2", "Synthetic title"),
        LyricsAudioFixtures.id3Text(3, "TPE1", "Synthetic Artist"),
        LyricsAudioFixtures.id3Text(3, "TRCK", "3/9"),
        LyricsAudioFixtures.id3Text(3, "TSRC", "XXSYN2600001"),
        LyricsAudioFixtures.id3Comment(3, "Kept value", description = "iTunNORM"),
        LyricsAudioFixtures.id3Uslt(3, "eng", "", "Lyrics that must survive"),
        LyricsAudioFixtures.id3Apic(3, FRONT, pictureType = 3, description = "Cover"),
        LyricsAudioFixtures.id3Apic(3, BACK, pictureType = 4, description = "Back side")
    )

    private fun id3(id: String = "id3 ", trailing: ByteArray = byteArrayOf()) = chunk(id, ArtworkContainerFixtures.id3Tag(frames) + trailing)

    /** Everything at once: metadata before and after the audio, with unusual INFO items among it. */
    private val unusualItems = listOf(
        infoItem("ISFT", "Encoder"),
        "IZZZ" to byteArrayOf(1, 2, 3),
        infoItem("INAM", "Info title"),
        latin1,
        infoItem("IGNR", "Rock"),
        "IENG" to byteArrayOf(),
        infoItem("itrk", "3"),
        infoItem("IGNR", "Alternative"),
        "IZZZ" to "Unterminated".toByteArray(),
        infoItem("ITRK", "3")
    )

    private fun fullWav(name: String): File =
        wav(name, format, broadcast, cues, info(*unusualItems.toTypedArray()), audio, labels, unknown, id3())

    // --- Helpers ----------------------------------------------------------------------------------

    private fun writer(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE) = ArtworkMetadataFileWriter(work, hooks, playback)

    private fun repository(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE) =
        TagEditorRepository(EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)::isPending, writer(hooks))

    private fun song(file: File): Song {
        val uri = mock(Uri::class.java)
        `when`(uri.toString()).thenReturn("content://media/external/audio/media/${file.name.hashCode()}")
        return Song(
            id = file.name.hashCode().toLong(),
            title = "Synthetic",
            artist = "Synthetic Artist",
            album = "Synthetic Album",
            trackNumber = 0,
            duration = 100L,
            uri = uri,
            filePath = file.absolutePath,
            folderPath = file.parent.orEmpty(),
            albumArtUri = null,
            displayName = file.name
        )
    }

    private fun single(
        file: File,
        repository: TagEditorRepository = repository(),
        change: EditableSongTags.() -> EditableSongTags
    ): TagEditorOutcome = repository.writeTagsAndArtwork(
        mock(Context::class.java), song(file), repository.readTags(song(file)).change(), artworkUri = null
    ).outcome

    private fun batch(
        file: File,
        edits: Map<FieldKey, MetadataTextEdit>,
        artwork: BatchArtworkExecutionEdit = BatchArtworkExecutionEdit.Untouched
    ): ExplicitMetadataPatchResult = repository().writeExplicitMetadataPatch(mock(Context::class.java), song(file), edits, artwork)

    private fun edit(vararg values: String) = MetadataTextEdit(values.toList())

    /** Every chunk as stored, header and pad byte included. */
    private fun chunks(bytes: ByteArray): List<ByteArray> {
        val chunks = mutableListOf<ByteArray>()
        var offset = 12
        while (offset + 8 <= bytes.size) {
            val size = ByteBuffer.wrap(bytes, offset + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            val end = minOf(offset + 8 + size + size % 2, bytes.size)
            chunks += bytes.copyOfRange(offset, end)
            offset = end
        }
        return chunks
    }

    private fun name(chunk: ByteArray): String {
        val id = String(chunk, 0, 4, Charsets.ISO_8859_1)
        return if (id == "LIST") "LIST:" + String(chunk, 8, 4, Charsets.ISO_8859_1) else id
    }

    private fun isMetadata(chunk: ByteArray) = name(chunk) == "LIST:INFO" || name(chunk).equals("id3 ", ignoreCase = true)

    /** Every chunk of [before] is in its place with its bytes, but for the metadata; what is new follows. */
    private fun assertOnlyMetadataDiffers(before: ByteArray, file: File) {
        val after = file.readBytes()
        val expected = chunks(before)
        val written = chunks(after)
        assertEquals("Chunk order", expected.map(::name), written.map(::name).take(expected.size))
        assertTrue("Only metadata is added", written.drop(expected.size).all(::isMetadata))
        expected.zip(written).filterNot { (chunk, _) -> isMetadata(chunk) }.forEach { (chunk, kept) ->
            assertArrayEquals(name(chunk), chunk, kept)
        }
        assertArrayEquals("RIFF size", le32(after.size - 8), after.copyOfRange(4, 8))
        assertTrue("No copies or journal are left", work.list()!!.isEmpty())
    }

    private fun assertInfo(file: File, vararg items: Pair<String, ByteArray>) =
        assertArrayEquals("INFO", info(*items), chunks(file.readBytes()).single { name(it) == "LIST:INFO" })

    private fun id3Tag(file: File): AbstractID3v2Tag = (MetadataTagIO.readTag(file) as WavTag).getID3Tag()
    private fun pictures(file: File) = EmbeddedPictureInventory.list(requireNotNull(MetadataTagIO.readTag(file)))

    /** The ID3 content besides the title, artist and pictures. */
    private fun assertOtherId3Kept(file: File) {
        val tag = id3Tag(file)
        assertEquals("Lyrics that must survive", tag.getFirst(FieldKey.LYRICS))
        assertEquals("XXSYN2600001", tag.getFirst(FieldKey.ISRC))
        assertEquals("3", tag.getFirst(FieldKey.TRACK))
        assertEquals("9", tag.getFirst(FieldKey.TRACK_TOTAL))
        val comments = tag.getFields(FieldKey.COMMENT).map { ((it as AbstractID3v2Frame).body as FrameBodyCOMM).description }
        assertTrue("Applications' comments", "iTunNORM" in comments)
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

    // --- Ordinary edits ---------------------------------------------------------------------------------

    private fun assertOnlyTheTitleChanges(file: File, save: () -> Unit) {
        val before = file.readBytes()
        val pictures = pictures(file).map { it.signature }

        save()

        assertOnlyMetadataDiffers(before, file)
        assertInfo(file, *unusualItems.map { if (it.first == "INAM") infoItem("INAM", "Edited title") else it }.toTypedArray())
        assertEquals("Edited title", id3Tag(file).getFirst(FieldKey.TITLE))
        assertEquals("Synthetic Artist", id3Tag(file).getFirst(FieldKey.ARTIST))
        assertOtherId3Kept(file)
        assertEquals(pictures, pictures(file).map { it.signature })
    }

    @Test fun theSingleEditorChangesOnlyTheEditedField() {
        val file = fullWav("single.wav")
        assertOnlyTheTitleChanges(file) { assertEquals(TagEditorOutcome.SAVED, single(file) { copy(title = "Edited title") }) }
    }

    @Test fun theBatchEditorChangesOnlyTheEditedField() {
        val file = fullWav("batch.wav")
        assertOnlyTheTitleChanges(file) {
            val patched = batch(file, titleEdit)
            assertTrue(patched.message, patched.wasSuccessful)
        }
    }

    @Test fun aNonstandardCopyOfTheTrackNumberFollowsAnEditedOne() {
        val other = "itrk" to "Side A\u0000".toByteArray()
        val file = wav("track.wav", format, audio, info(infoItem("itrk", "3"), other, infoItem("ITRK", "3")), id3())
        val before = file.readBytes()

        assertEquals(TagEditorOutcome.SAVED, single(file) { copy(trackNumber = "4") })

        assertOnlyMetadataDiffers(before, file)
        // Text that is not a number is not known to be one.
        assertInfo(file, infoItem("itrk", "4"), other, infoItem("ITRK", "4"))
        assertEquals("4", id3Tag(file).getFirst(FieldKey.TRACK))
        assertEquals("9", id3Tag(file).getFirst(FieldKey.TRACK_TOTAL))

        assertEquals(TagEditorOutcome.SAVED, single(file) { copy(trackNumber = "") })
        assertInfo(file, other)
        assertEquals("", repository().readTags(song(file)).trackNumber)
        assertEquals("9", repository().readTags(song(file)).trackTotal)
    }

    @Test fun aNonstandardTrackNumberIsNeitherAddedNorChangedByOtherEdits() {
        val file = wav("no-copy.wav", format, audio, info(infoItem("ITRK", "3")), id3())
        assertEquals(TagEditorOutcome.SAVED, single(file) { copy(trackNumber = "4") })
        assertInfo(file, infoItem("ITRK", "4"))

        val conflicting = wav("other-edit.wav", format, audio, info(infoItem("itrk", "7"), infoItem("ITRK", "3")), id3())
        assertEquals(TagEditorOutcome.SAVED, single(conflicting) { copy(trackTotal = "12") })
        assertInfo(conflicting, infoItem("itrk", "7"), infoItem("ITRK", "3"))
    }

    @Test fun aStagedCopyWithAStaleTrackNumberIsNeverCommitted() {
        val file = wav("stale.wav", format, audio, info(infoItem("itrk", "3"), infoItem("ITRK", "3")), id3())
        val hooks = object : EmbeddedLyricsWriteHooks {
            override fun afterStagedWrite(staged: File) {
                val rebuilt = chunks(staged.readBytes()).map { if (name(it) == "LIST:INFO") info(infoItem("itrk", "3"), infoItem("ITRK", "4")) else it }
                staged.writeBytes(riff(rebuilt))
            }
        }
        assertUntouched(file) {
            assertEquals(TagEditorOutcome.ARTWORK_NOT_VERIFIED, single(file, repository(hooks)) { copy(trackNumber = "4") })
        }
    }

    @Test fun conflictingValuesThatWereNotEditedStayAsTheyAre() {
        val items = arrayOf(infoItem("IART", "Another artist"), infoItem("INAM", "Another title"))
        val file = wav("conflict.wav", format, audio, info(*items), id3())

        assertEquals(TagEditorOutcome.SAVED, single(file) { copy(album = "New album") })

        assertInfo(file, *items, infoItem("IPRD", "New album"))
        assertEquals("Synthetic title", id3Tag(file).getFirst(FieldKey.TITLE))
        assertEquals("Synthetic Artist", id3Tag(file).getFirst(FieldKey.ARTIST))
    }

    @Test fun editingAnItemThatIsNotUtf8ReplacesThatItemAlone() {
        val file = wav("latin1.wav", format, audio, info(latin1, "ISFT" to latin1.second), id3())

        assertEquals(TagEditorOutcome.SAVED, single(file) { copy(comment = "Caf\u00e9 \u6ce2") })

        assertInfo(file, infoItem("ICMT", "Caf\u00e9 \u6ce2"), "ISFT" to latin1.second)
        assertEquals("Caf\u00e9 \u6ce2", repository().readTags(song(file)).comment)
        assertOtherId3Kept(file)
    }

    // --- Padding and places -------------------------------------------------------------------------------

    @Test fun aLastChunkWithoutItsPadByteReceivesOneOnlyWhenSomethingFollowsIt() {
        val unpadded = unknown.copyOf(unknown.size - 1)
        val file = wav("unpadded.wav", format, audio, unpadded)

        assertEquals(TagEditorOutcome.SAVED, single(file) { copy(title = "Edited title") })

        val written = chunks(file.readBytes())
        assertEquals(listOf("fmt ", "data", "Xtra", "LIST:INFO", "id3 "), written.map(::name))
        assertArrayEquals(audio, written[1])
        assertArrayEquals(unpadded + byteArrayOf(0), written[2])

        val last = wav("unpadded-last.wav", format, id3(), info(infoItem("INAM", "Info title")), audio, unpadded)
        val before = last.readBytes()
        assertEquals(TagEditorOutcome.SAVED, single(last) { copy(title = "Edited title") })
        assertOnlyMetadataDiffers(before, last)
    }

    @Test fun anInfoListWithoutItsLastPadByteOrWithTrailingZerosCanBeExtended() {
        // The last item has an odd size and its pad byte is not part of the list.
        val odd = infoList(listOf(infoItem("ISFT", "ab")))
        val unpadded = wav("info-odd.wav", format, chunk("LIST", odd.copyOf(odd.size - 1)), audio)
        assertEquals(TagEditorOutcome.SAVED, single(unpadded) { copy(title = "Edited title") })
        assertInfo(unpadded, infoItem("ISFT", "ab"), infoItem("INAM", "Edited title"))

        val zeros = wav("info-zeros.wav", format, chunk("LIST", odd + ByteArray(12)), audio)
        assertEquals(TagEditorOutcome.SAVED, single(zeros) { copy(title = "Edited title") })
        val expected = infoList(listOf(infoItem("ISFT", "ab"), infoItem("INAM", "Edited title"))) + ByteArray(12)
        assertArrayEquals(chunk("LIST", expected), chunks(zeros.readBytes())[1])
    }

    @Test fun anId3TagThatFitsItsPaddingKeepsItsSizeAndItsIdentifier() {
        val file = wav("in-place.wav", format, id3("ID3 "), audio, info(infoItem("INAM", "Info title")))
        val before = file.readBytes()

        assertEquals(TagEditorOutcome.SAVED, single(file) { copy(title = "Edited title") })

        assertOnlyMetadataDiffers(before, file)
        assertEquals(chunks(before)[1].size, chunks(file.readBytes())[1].size)
        assertEquals("ID3 ", name(chunks(file.readBytes())[1]))
        assertEquals("Edited title", id3Tag(file).getFirst(FieldKey.TITLE))
    }

    // --- Adding and clearing ----------------------------------------------------------------------------------

    @Test fun metadataIsAddedAtTheEndOfAnUntaggedFile() {
        val file = wav("untagged.wav", format, cues, audio, labels, unknown)
        val before = file.readBytes()

        assertEquals(TagEditorOutcome.SAVED, single(file) { copy(title = "New title", artist = "New artist") })

        assertOnlyMetadataDiffers(before, file)
        assertEquals(listOf("LIST:INFO", "id3 "), chunks(file.readBytes()).drop(5).map(::name))
        assertInfo(file, infoItem("INAM", "New title"), infoItem("IART", "New artist"))
        assertEquals("New title", id3Tag(file).getFirst(FieldKey.TITLE))
        assertEquals("New artist", id3Tag(file).getFirst(FieldKey.ARTIST))
    }

    @Test fun aFieldInfoCannotHoldIsAddedToTheId3TagAlone() {
        val file = wav("bpm.wav", format, audio)
        assertEquals(TagEditorOutcome.SAVED, single(file) { copy(bpm = "123") })
        assertEquals(listOf("fmt ", "data", "id3 "), chunks(file.readBytes()).map(::name))
        assertEquals("123", id3Tag(file).getFirst(FieldKey.BPM))
    }

    @Test fun clearingAFieldRemovesItFromBothAndNothingElse() {
        val file = fullWav("clear.wav")
        val before = file.readBytes()

        val patched = batch(file, mapOf(FieldKey.TITLE to MetadataTextEdit(emptyList()), FieldKey.GENRE to MetadataTextEdit(emptyList())))

        assertTrue(patched.message, patched.wasSuccessful)
        assertOnlyMetadataDiffers(before, file)
        assertInfo(file, *unusualItems.filterNot { it.first == "INAM" || it.first == "IGNR" }.toTypedArray())
        assertFalse(id3Tag(file).hasField(FieldKey.TITLE))
        assertOtherId3Kept(file)
    }

    @Test fun clearingAFieldThatOnlyInfoHoldsAddsNoId3Tag() {
        val file = wav("info-only.wav", format, audio, info(infoItem("INAM", "Info title"), infoItem("ICMT", "To be removed")))

        assertEquals(TagEditorOutcome.SAVED, single(file) { copy(comment = "") })

        assertEquals(listOf("fmt ", "data", "LIST:INFO"), chunks(file.readBytes()).map(::name))
        assertInfo(file, infoItem("INAM", "Info title"))
    }

    // --- Several values ----------------------------------------------------------------------------------------

    @Test fun severalArtistsAreSeparateInId3AndShareOneInfoItem() {
        val file = wav(
            "artists.wav", format, info(infoItem("INAM", "Info title"), infoItem("IART", "Synthetic Artist"), latin1), audio, labels, id3()
        )
        val before = file.readBytes()

        assertEquals(TagEditorOutcome.SAVED, single(file) { copy(artist = "First; Second") })

        assertOnlyMetadataDiffers(before, file)
        assertEquals(listOf("First", "Second"), id3Tag(file).getAll(FieldKey.ARTIST))
        assertInfo(file, infoItem("INAM", "Info title"), infoItem("IART", "First; Second"), latin1)
        assertEquals("First; Second", repository().readTags(song(file)).artist)

        // Both editors recognize what they stored.
        assertUntouched(file) {
            assertEquals(TagEditorOutcome.NO_CHANGES, single(file) { this })
            assertTrue(batch(file, mapOf(FieldKey.ARTIST to edit("First", "Second"))).wasSuccessful)
        }
    }

    @Test fun severalGenresReplaceEveryItemOfThatFieldAtTheFirstOne() {
        val file = fullWav("genres.wav")
        val before = file.readBytes()

        val patched = batch(file, mapOf(FieldKey.GENRE to edit("Jazz", "Blues")))

        assertTrue(patched.message, patched.wasSuccessful)
        assertOnlyMetadataDiffers(before, file)
        assertEquals(listOf("Jazz", "Blues"), id3Tag(file).getAll(FieldKey.GENRE))
        val expected = unusualItems.filterNot { it.first == "IGNR" && it.second.contentEquals(infoItem("IGNR", "Alternative").second) }
            .map { if (it.first == "IGNR") infoItem("IGNR", "Jazz; Blues") else it }
        assertInfo(file, *expected.toTypedArray())
    }

    @Test fun valuesThatCannotBeStoredExactlyAreRefused() {
        val file = fullWav("values.wav")
        listOf(
            // One of several values that itself holds the separator.
            FieldKey.ARTIST to edit("One; and the same", "Another"),
            FieldKey.TITLE to edit("Ends\u0000early"),
            FieldKey.TITLE to edit("Unpaired \ud83c"),
            FieldKey.BPM to edit("12\u0000")
        ).forEach { edit ->
            assertUntouched(file) {
                val result = writer().writeText(file, identity, mapOf(edit)) { true }
                assertEquals(ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.VALUE_NOT_STORABLE), result)
            }
        }
        assertUntouched(file) {
            val patched = batch(file, mapOf(FieldKey.ARTIST to edit("One; and the same", "Another")))
            assertEquals("Not retried", BatchTargetStatus.UNSUPPORTED, patched.failureKind.toTargetStatus())
        }
        // A single value may hold the separator.
        assertTrue(batch(file, mapOf(FieldKey.TITLE to edit("One; and the same"))).wasSuccessful)
    }

    // --- Artwork ----------------------------------------------------------------------------------------------------

    @Test fun aCoverAloneLeavesEverythingBeforeTheTagAsItIs() {
        val file = fullWav("cover.wav")
        val before = file.readBytes()

        assertEquals(ArtworkWriteResult.Written, writer().write(file, identity, emptyMap(), replaceFront) { true })

        assertOnlyMetadataDiffers(before, file)
        val tagAt = before.size - chunks(before).last().size
        assertArrayEquals(before.copyOfRange(8, tagAt), file.readBytes().copyOfRange(8, tagAt))
        assertEquals(listOf(3, 4), pictures(file).map { it.pictureType })
        assertArrayEquals(REPLACEMENT, pictures(file)[0].data)
        assertArrayEquals(BACK, pictures(file)[1].data)
        assertOtherId3Kept(file)
    }

    @Test fun aCoverForAnUntaggedFileAddsNoInfoList() {
        val file = wav("cover-untagged.wav", format, audio, labels)
        assertEquals(ArtworkWriteResult.Written, writer().write(file, identity, emptyMap(), replaceFront) { true })
        assertEquals(listOf("fmt ", "data", "LIST:adtl", "id3 "), chunks(file.readBytes()).map(::name))
        assertArrayEquals(REPLACEMENT, pictures(file).single().data)
    }

    @Test fun textAndCoverAreChangedTogetherAndNothingElse() {
        val file = fullWav("mixed.wav")
        val before = file.readBytes()

        val patched = batch(
            file, titleEdit + (FieldKey.ARTIST to edit("First", "Second")),
            BatchArtworkExecutionEdit.Replace(EmbeddedArtworkFixtures.replacementArtwork())
        )

        assertTrue(patched.message, patched.wasSuccessful)
        assertOnlyMetadataDiffers(before, file)
        val items = unusualItems.map { if (it.first == "INAM") infoItem("INAM", "Edited title") else it } + infoItem("IART", "First; Second")
        assertInfo(file, *items.toTypedArray())
        assertEquals("Edited title", id3Tag(file).getFirst(FieldKey.TITLE))
        assertEquals(listOf("First", "Second"), id3Tag(file).getAll(FieldKey.ARTIST))
        assertArrayEquals(REPLACEMENT, pictures(file)[0].data)
        assertArrayEquals(BACK, pictures(file)[1].data)
        assertEquals("Back side", pictures(file)[1].description)
        assertOtherId3Kept(file)
    }

    // --- Refused before the music file is modified ----------------------------------------------------------------------

    @Test fun layoutsWhosePreservationIsNotCertainAreRefused() {
        val title = infoItem("INAM", "Info title")
        val list = infoList(listOf(title))
        val sound = riff(listOf(format, audio, info(title), id3()))
        fun file(name: String, bytes: ByteArray) = File(music, "$name.wav").apply { writeBytes(bytes) }
        listOf(
            file("item-past-its-list", riff(listOf(format, audio, chunk("LIST", list + "ICMT".toByteArray() + le32(400) + ByteArray(4) { 65 })))),
            file("data-after-items", riff(listOf(format, audio, chunk("LIST", list + byteArrayOf(1, 2, 3))))),
            file("unnamed-item", riff(listOf(format, audio, chunk("LIST", list + chunk("I\u0001\u0002\u0003", byteArrayOf(1, 2)))))),
            file("two-lists", riff(listOf(format, info(title), audio, info(title)))),
            file("two-tags", riff(listOf(format, id3(), audio, id3("ID3 ")))),
            file("data-after-tag", riff(listOf(format, audio, id3(trailing = ByteArray(6) + byteArrayOf(1, 2))))),
            file("two-data-chunks", riff(listOf(format, audio, audio, info(title)))),
            file("truncated", sound.copyOf(sound.size - 40).also { le32(it.size - 8).copyInto(it, 4) }),
            file("riff-size", sound + ByteArray(6)),
            file("rf64", sound.copyOf().also { "RF64".toByteArray().copyInto(it) })
        ).forEach { file ->
            assertUntouched(file) {
                val refused = ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.UNSUPPORTED_FORMAT)
                assertEquals(file.name, refused, writer().writeText(file, identity, titleEdit) { true })
                assertEquals(file.name, refused, writer().write(file, identity, titleEdit, replaceFront) { true })
            }
        }
    }

    @Test fun aStagedCopyThatChangedAnythingElseIsNeverCommitted() {
        val edited = unusualItems.map { if (it.first == "INAM") infoItem("INAM", "Edited title") else it }
        fun rebuilt(change: (MutableList<ByteArray>) -> Unit): (File) -> Unit = { staged ->
            staged.writeBytes(riff(chunks(staged.readBytes()).toMutableList().also(change)))
        }
        fun withInfo(items: List<Pair<String, ByteArray>>) = rebuilt { it[3] = info(*items.toTypedArray()) }
        mapOf(
            "cue label" to rebuilt { it[5] = chunk("LIST", ArtworkContainerFixtures.cueLabels().also { body -> body[body.size - 3] = 65 }) },
            "lost cue labels" to rebuilt { it.removeAt(5) },
            "pad byte" to rebuilt { it[6] = chunk("Xtra", byteArrayOf(9, 8, 7, 6, 5), pad = 0) },
            "moved metadata" to rebuilt { it.add(it.removeAt(3)) },
            "audio" to rebuilt { it[4] = it[4].copyOf().also { data -> data[100] = (data[100] + 1).toByte() } },
            "re-encoded item" to withInfo(edited.map { if (it.first == "ICMT") infoItem("ICMT", "Caf\u00e9") else it }),
            "terminated item" to withInfo(edited.map { if (it.first == "IZZZ" && it.second.size == 12) infoItem("IZZZ", "Unterminated") else it }),
            "lost duplicate" to withInfo(edited.filterNot { it.first == "IGNR" && it.second.size == 12 }),
            "lost itrk" to withInfo(edited.filterNot { it.first == "itrk" }),
            "reordered items" to withInfo(edited.reversed()),
            "stale duplicate" to withInfo(listOf(infoItem("INAM", "Info title")) + edited)
        ).forEach { (changed, tamper) ->
            val file = fullWav("tampered.wav")
            val hooks = object : EmbeddedLyricsWriteHooks {
                override fun afterStagedWrite(staged: File) = tamper(staged)
            }
            assertUntouched(file) {
                assertEquals(changed, TagEditorOutcome.ARTWORK_NOT_VERIFIED, single(file, repository(hooks)) { copy(title = "Edited title") })
            }
        }
    }

    @Test fun aFailedCommitRestoresEveryByte() {
        val file = fullWav("restored.wav")
        val before = file.readBytes()
        val damages = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = original.writeBytes(original.readBytes().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
        }
        assertEquals(TagEditorOutcome.ARTWORK_RESTORED, single(file, repository(damages)) { copy(title = "Edited title") })
        assertArrayEquals(before, file.readBytes())
        assertTrue(work.list()!!.isEmpty())
    }
}
