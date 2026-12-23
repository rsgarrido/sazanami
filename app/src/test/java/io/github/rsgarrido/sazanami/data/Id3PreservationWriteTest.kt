package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.net.Uri
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.BACK
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.FRONT
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.REPLACEMENT
import io.github.rsgarrido.sazanami.lyrics.FileEmbeddedLyricsReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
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
 * What every way of writing an MP3, WAV or AIFF file (text, artwork, both, and lyrics) leaves of its
 * ID3 tags, compared by the bytes of their frames, and which edits are refused with the file
 * untouched. Generated fixtures in a temporary folder only.
 */
class Id3PreservationWriteTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private val playback = PlaybackFileUsage()
    private val identity = EmbeddedLyricsTargetIdentity("", "track-1", "synthetic")
    private val titleEdit = mapOf(FieldKey.TITLE to edit("Edited title"))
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

    // --- Frames ---------------------------------------------------------------------------------------

    private fun size(version: Int, value: Int): ByteArray = when (version) {
        2 -> byteArrayOf((value shr 16).toByte(), (value shr 8).toByte(), value.toByte())
        3 -> ByteBuffer.allocate(4).putInt(value).array()
        else -> byteArrayOf(
            (value shr 21 and 0x7f).toByte(), (value shr 14 and 0x7f).toByte(), (value shr 7 and 0x7f).toByte(), (value and 0x7f).toByte()
        )
    }

    private fun frame(version: Int, id: String, content: ByteArray, status: Int = 0, format: Int = 0): ByteArray =
        latin(id) + size(version, content.size) + (if (version == 2) byteArrayOf() else byteArrayOf(status.toByte(), format.toByte())) + content

    private fun latin(text: String) = text.toByteArray(Charsets.ISO_8859_1)

    private fun text(version: Int, id: String, value: String, status: Int = 0) = frame(version, id, byteArrayOf(0) + latin(value), status)

    private fun comment(version: Int, value: String, description: String = "", language: String = "eng") = frame(
        version, if (version == 2) "COM" else "COMM", byteArrayOf(0) + latin(language) + latin(description) + byteArrayOf(0) + latin(value)
    )

    private fun pic(data: ByteArray, type: Int, description: String) = frame(
        2, "PIC", byteArrayOf(0) + latin("PNG") + byteArrayOf(type.toByte()) + latin(description) + byteArrayOf(0) + data
    )

    /** Frames the tag library reorders, converts, clears the flags of, or drops when it writes a tag. */
    private fun unusual(version: Int): List<ByteArray> {
        // In ID3v2.4 invalid UTF-8, and in v2.3 UTF-16 that ends within a character.
        val malformed = if (version == 4) byteArrayOf(3, 0x43, 0xc3.toByte(), 0x28) else byteArrayOf(1, 0xff.toByte(), 0xfe.toByte(), 0x43, 0, 0x44)
        return listOf(
            frame(version, "PRIV", latin("owner") + byteArrayOf(0, 1, 2, 3), status = 0x40),
            text(version, "TIT2", "Synthetic title", status = 0x20),
            text(version, "TPE1", "Synthetic Artist"),
            frame(version, "TPE3", malformed),
            text(version, "TALB", "Synthetic Album"),
            text(version, "TALB", "Another album"),
            frame(version, "TIT3", ByteArray(0)),
            frame(version, "TXXX", byteArrayOf(7, 0) + latin("Mood") + byteArrayOf(0) + latin("Calm"), format = if (version == 4) 0x40 else 0x20),
            frame(version, "XYZW", byteArrayOf(1, 2, 3, 4)),
            text(version, "TRCK", "3/9"),
            comment(version, " 0000036A 000002F4", "iTunNORM"),
            comment(version, "The comment"),
            LyricsAudioFixtures.id3Apic(version, FRONT, pictureType = 3, description = "Cover"),
            LyricsAudioFixtures.id3Apic(version, BACK, pictureType = 4, description = "Back side"),
            LyricsAudioFixtures.id3Uslt(version, "eng", "", "Old words"),
            text(version, "TSRC", "XXSYN2600001", status = 0x20)
        )
    }

    // --- Files ----------------------------------------------------------------------------------------

    private fun mp3(name: String, version: Int, vararg frames: ByteArray, padding: Int = 2048) =
        LyricsAudioFixtures.mp3(music, name, version = version, frames = frames.toList(), padding = padding)

    private fun version1Only(name: String) = LyricsAudioFixtures.mp3(music, name, id3v2 = false)

    private fun wav(name: String, vararg frames: ByteArray) =
        ArtworkContainerFixtures.wav(music, name, id3 = ArtworkContainerFixtures.id3Tag(frames.toList()))

    private fun aiff(name: String, vararg frames: ByteArray) =
        ArtworkContainerFixtures.aiff(music, name, id3 = ArtworkContainerFixtures.id3Tag(frames.toList()))

    private fun unusualFiles(suffix: String): List<File> = listOf(
        mp3("v3$suffix.mp3", 3, *unusual(3).toTypedArray()),
        mp3("v4$suffix.mp3", 4, *unusual(4).toTypedArray()),
        wav("wav$suffix.wav", *unusual(3).toTypedArray()),
        aiff("aiff$suffix.aiff", *unusual(3).toTypedArray())
    )

    private fun tagOf(file: File): Id3StoredTag =
        Id3StoredTag.parse(AudioContainerLayout.id3Tag(file, AudioContainerKind.forExtension(file.extension)!!)!!)

    private fun signatures(file: File, vararg but: String) = tagOf(file).frames.filter { it.id !in but }.map { it.signature }

    /** The text of the only frame [id], or null without one. */
    private fun stored(file: File, id: String): String? =
        tagOf(file).frames.filter { it.id == id }.also { assertTrue("$id: ${it.size}", it.size <= 1) }.firstOrNull()?.let { Id3Text.firstValue(it.content) }

    private fun version1(file: File) = file.readBytes().let { it.copyOfRange(it.size - 128, it.size) }

    // --- Writes ---------------------------------------------------------------------------------------

    private fun writer(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE, maximumIffSize: Long = Long.MAX_VALUE) =
        ArtworkMetadataFileWriter(work, hooks, playback, maximumIffSize)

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

    private fun tags(file: File) = repository().readTags(song(file))

    private fun single(file: File, change: EditableSongTags.() -> EditableSongTags): TagEditorOutcome =
        repository().writeTagsAndArtwork(mock(Context::class.java), song(file), tags(file).change(), artworkUri = null).outcome

    private fun batch(
        file: File,
        edits: Map<FieldKey, MetadataTextEdit>,
        artwork: BatchArtworkExecutionEdit = BatchArtworkExecutionEdit.Untouched
    ) = repository().writeExplicitMetadataPatch(mock(Context::class.java), song(file), edits, artwork)

    private fun assertSaved(file: File, change: EditableSongTags.() -> EditableSongTags) =
        assertEquals(file.name, TagEditorOutcome.SAVED, single(file, change))

    private val guard = object : EmbeddedLyricsWriteGuard {
        override fun isCurrent() = true
        override fun beginCommit() = true
    }

    private fun lyricsWriter() = EmbeddedLyricsFileWriter(work, MetadataFileWriteLocks(), FileEmbeddedLyricsReader(), playback = playback)

    private fun writeLyrics(file: File, text: String): EmbeddedLyricsWriteResult {
        val offered = lyricsWriter().inspect(file, false) as EmbeddedLyricsInspection.Writable
        return lyricsWriter().write(file, text, false, offered.revision, guard)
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

    private fun assertValueRefused(file: File, edits: Map<FieldKey, MetadataTextEdit>) = assertUntouched(file) {
        val refused = batch(file, edits)
        assertEquals("${file.name}: $edits", ExplicitPatchFailureKind.VALUE_UNSUPPORTED, refused.failureKind)
        assertEquals("Not retried", BatchTargetStatus.UNSUPPORTED, refused.failureKind.toTargetStatus())
    }

    // --- Unedited frames ------------------------------------------------------------------------------

    /** The frames of an MP3 file's ID3v2.3 or v2.4 tag, walked here and not by the app's parser; only padding may follow them. */
    private fun rawFrames(file: File): List<ByteArray> {
        val bytes = file.readBytes()
        assertEquals("ID3", String(bytes, 0, 3, Charsets.ISO_8859_1))
        fun size(at: Int, bits: Int) = (0 until 4).fold(0) { value, index -> (value shl bits) or (bytes[at + index].toInt() and 0xff) }
        val end = 10 + size(6, 7)
        val frames = mutableListOf<ByteArray>()
        var position = 10
        while (position < end && bytes[position] != 0.toByte()) {
            val next = position + 10 + size(position + 4, if (bytes[3].toInt() == 4) 7 else 8)
            assertTrue("A frame within the tag", next <= end)
            frames += bytes.copyOfRange(position, next)
            position = next
        }
        assertTrue("Only padding after the frames", (position until end).all { bytes[it] == 0.toByte() })
        assertArrayEquals("Audio directly after the tag", LyricsAudioFixtures.mpegFrames(), bytes.copyOfRange(end, bytes.size - 128))
        return frames
    }

    @Test fun everyByteOfTheOtherFramesIsKeptAsSeenWithoutTheAppsParser() {
        listOf(3, 4).forEach { version ->
            fun others(frames: List<ByteArray>) = frames.filter { String(it, 0, 4, Charsets.ISO_8859_1) != "TIT2" }.map { it.toList() }
            val file = mp3("raw-v$version.mp3", version, *unusual(version).toTypedArray())
            // Grows beyond the padding, so the audio moves as well.
            listOf("Edited title", "x".repeat(4000)).forEach { title ->
                assertSaved(file) { copy(title = title) }
                val frames = rawFrames(file)
                assertEquals("v$version", others(unusual(version)), others(frames))
                assertEquals("v$version: one title", unusual(version).size, frames.size)
                assertEquals(title, tags(file).title)
            }
        }
    }

    @Test fun aTextEditKeepsEveryOtherFrameItsFlagsAndItsPlace() {
        val writes = mapOf<String, (File) -> Unit>(
            "-single" to { file -> assertSaved(file) { copy(title = "Edited title") } },
            "-batch" to { file -> batch(file, titleEdit).let { assertTrue("${file.name}: ${it.message}", it.wasSuccessful) } }
        )
        writes.forEach { (suffix, write) ->
            unusualFiles(suffix).forEach { file ->
                val original = file.copyTo(File(temporary.newFolder(), file.name))
                val before = tagOf(file)

                write(file)

                val after = tagOf(file)
                assertEquals(file.name, before.version, after.version)
                assertEquals("${file.name}: places", before.frames.map { it.id }, after.frames.map { it.id })
                assertEquals("${file.name}: frames", signatures(original, "TIT2"), signatures(file, "TIT2"))
                assertEquals("Edited title", stored(file, "TIT2"))
                assertEquals("${file.name}: its own flags", 0x20, after.frames.single { it.id == "TIT2" }.statusFlags)
                assertTrue(AudioContainerLayout.contentPreserved(original, file, AudioContainerKind.forExtension(file.extension)!!))
            }
        }
    }

    @Test fun anArtworkEditKeepsEveryOtherFrame() {
        val replacement = BatchArtworkExecutionEdit.Replace(EmbeddedArtworkFixtures.replacementArtwork())
        listOf("-alone" to emptyMap<FieldKey, MetadataTextEdit>(), "-with-text" to titleEdit).forEach { (suffix, edits) ->
            unusualFiles(suffix).forEach { file ->
                val before = tagOf(file).frames
                val others = signatures(file, "APIC", "TIT2")

                val result = batch(file, edits, replacement)

                assertTrue("${file.name}: ${result.message}", result.wasSuccessful)
                val after = tagOf(file).frames
                assertEquals(file.name, others, signatures(file, "APIC", "TIT2"))
                assertEquals("${file.name}: places", before.map { it.id }, after.map { it.id })
                assertEquals("${file.name}: the back cover", before.last { it.id == "APIC" }.signature, after.last { it.id == "APIC" }.signature)
                assertEquals(file.name, if (edits.isEmpty()) "Synthetic title" else "Edited title", stored(file, "TIT2"))
            }
        }
    }

    @Test fun lyricsKeepEveryOtherFrame() {
        listOf(3, 4).forEach { version ->
            val file = mp3("lyrics-v$version.mp3", version, *unusual(version).toTypedArray())
            val ids = tagOf(file).frames.map { it.id }
            val others = signatures(file, "USLT")

            val written = writeLyrics(file, "New words \u6ce2")

            assertTrue("$written", written is EmbeddedLyricsWriteResult.Written)
            assertEquals(others, signatures(file, "USLT"))
            assertEquals(ids, tagOf(file).frames.map { it.id })
            assertEquals("New words \u6ce2", MetadataTagIO.readTag(file)!!.getFirst(FieldKey.LYRICS))
        }
    }

    @Test fun version22TagsKeepTheirVersionAndFrames() {
        val file = mp3(
            "v22.mp3", 2,
            text(2, "TSS", "Encoder"), text(2, "TT2", "Synthetic title"), text(2, "TP1", "Synthetic Artist"),
            text(2, "TAL", "Synthetic Album"), text(2, "TAL", "Another album"),
            comment(2, "Kept value", "iTunNORM"), pic(FRONT, 3, "Cover"), pic(BACK, 4, "Back side")
        )
        val others = signatures(file, "TT2")

        assertSaved(file) { copy(title = "Edited title") }
        assertEquals(2, tagOf(file).version)
        assertEquals("Edited title", stored(file, "TT2"))
        assertEquals(others, signatures(file, "TT2"))

        val withoutPictures = signatures(file, "PIC")
        assertTrue(batch(file, emptyMap(), BatchArtworkExecutionEdit.Replace(EmbeddedArtworkFixtures.replacementArtwork())).wasSuccessful)
        assertEquals(withoutPictures, signatures(file, "PIC"))
        assertEquals(others.last(), tagOf(file).frames.last().signature)
        assertEquals(listOf(3, 4), EmbeddedPictureInventory.list(MetadataTagIO.readTag(file)!!).map { it.pictureType })
    }

    @Test fun anUnsynchronisedTagKeepsItsContent() {
        val marked = frame(3, "PRIV", latin("owner") + byteArrayOf(0, 0xff.toByte(), 0xe0.toByte(), 0xff.toByte(), 0, 1))
        val body = ID3Unsynchronization.unsynchronize(text(3, "TIT2", "Synthetic title") + marked + text(3, "TPE1", "Artist") + ByteArray(256))
        val file = File(music, "unsynchronised.mp3").apply {
            writeBytes(latin("ID3") + byteArrayOf(3, 0, 0x80.toByte()) + size(4, body.size) + body + LyricsAudioFixtures.mpegFrames())
        }
        val others = signatures(file, "TIT2")
        assertArrayEquals(marked.copyOfRange(10, marked.size), tagOf(file).frames[1].content)

        assertSaved(file) { copy(title = "Edited title") }

        assertEquals(others, signatures(file, "TIT2"))
        assertEquals("Edited title", tags(file).title)
    }

    @Test fun repeatedFramesOfAnEditedFieldAreReplacedByOne() {
        val file = mp3("repeated.mp3", 4, text(4, "TPE1", "One"), text(4, "TIT2", "Title"), text(4, "TPE1", "Two"), text(4, "TCON", "Rock"))

        assertSaved(file) { copy(artist = "Three; Four", genre = "Jazz; Fusion") }

        assertEquals(listOf("TPE1", "TIT2", "TCON"), tagOf(file).frames.map { it.id })
        assertEquals("Three; Four", tags(file).artist)
        assertEquals("Jazz; Fusion", tags(file).genre)
    }

    @Test fun aStagedCopyWhoseFlagsChangedIsNeverCommitted() {
        val file = mp3("tampered.mp3", 3, *unusual(3).toTypedArray())
        val hooks = object : EmbeddedLyricsWriteHooks {
            // The tag reader shows the same tag with and without the flag.
            override fun afterStagedWrite(staged: File) {
                val bytes = staged.readBytes()
                val flags = String(bytes, Charsets.ISO_8859_1).indexOf("PRIV") + 8
                staged.writeBytes(bytes.also { it[flags] = 0 })
            }
        }
        assertUntouched(file) {
            val refused = ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.VERIFICATION_FAILED)
            assertEquals(refused, writer(hooks).writeText(file, identity, titleEdit) { true })
            assertEquals(refused, writer(hooks).write(file, identity, emptyMap(), replaceFront) { true })
        }
    }

    // --- Tags that cannot be written back exactly -----------------------------------------------------

    @Test fun tagsThatCannotBeKeptExactlyAreRefusedOnEveryPath() {
        // A header flag that is not defined.
        val header = mp3("header.mp3", 3, text(3, "TIT2", "Title")).apply { writeBytes(readBytes().also { it[5] = 0x10 }) }
        assertUntouched(header) {
            assertEquals(TagEditorOutcome.TEXT_LAYOUT_UNSUPPORTED, single(header) { copy(title = "Edited title") })
            assertEquals(ExplicitPatchFailureKind.TEXT_UNSUPPORTED, batch(header, titleEdit).failureKind)
            val refused = ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.UNSUPPORTED_FORMAT)
            assertEquals(refused, writer().write(header, identity, emptyMap(), replaceFront) { true })
            val lyrics = lyricsWriter().inspect(header, false) as EmbeddedLyricsInspection.NotWritable
            assertEquals(EmbeddedLyricsWriteProblem.UNSUPPORTED_FORMAT, lyrics.problem)
        }
        // The edited frame belongs to a group; editing another field is fine.
        val grouped = mp3("grouped.mp3", 3, frame(3, "TIT2", byteArrayOf(7, 0) + latin("Title"), format = 0x20), text(3, "TPE1", "Artist"))
        assertUntouched(grouped) { assertEquals(TagEditorOutcome.TEXT_LAYOUT_UNSUPPORTED, single(grouped) { copy(title = "Edited title") }) }
        assertSaved(grouped) { copy(artist = "Edited artist") }
    }

    // --- ID3v1 ----------------------------------------------------------------------------------------

    @Test fun anId3v1TagIsRepeatedInTheId3v2TagAnEditCreates() {
        val replacement = BatchArtworkExecutionEdit.Replace(EmbeddedArtworkFixtures.replacementArtwork())
        val writes = mapOf<String, (File) -> Boolean>(
            "text" to { file -> batch(file, titleEdit).wasSuccessful },
            "artwork" to { file -> batch(file, emptyMap(), replacement).wasSuccessful },
            "lyrics" to { file -> writeLyrics(file, "New words") is EmbeddedLyricsWriteResult.Written }
        )
        writes.forEach { (kind, write) ->
            val file = version1Only("$kind.mp3")
            val shown = tags(file)
            val version1 = version1(file)
            assertEquals("Synthetic v1 title", shown.title)

            assertTrue(kind, write(file))

            assertEquals(kind, if (kind == "text") shown.copy(title = "Edited title") else shown, tags(file))
            assertArrayEquals("$kind: the ID3v1 tag itself", version1, version1(file))
            assertEquals(kind, 3, tagOf(file).version)
        }
    }

    @Test fun anId3v1TagWithAValueThatCannotBeRepeatedIsRefusedUnlessItIsEdited() {
        val file = version1Only("year.mp3").apply { writeBytes(readBytes().also { latin("19x4").copyInto(it, it.size - 128 + 93) }) }
        assertUntouched(file) {
            assertEquals(ExplicitPatchFailureKind.TEXT_UNSUPPORTED, batch(file, titleEdit).failureKind)
            val lyrics = lyricsWriter().inspect(file, false) as EmbeddedLyricsInspection.NotWritable
            assertEquals(EmbeddedLyricsWriteProblem.UNSUPPORTED_FORMAT, lyrics.problem)
        }
        assertSaved(file) { copy(year = "1994") }
        assertEquals("1994", tags(file).year)
        assertEquals("Synthetic v1 title", tags(file).title)
    }

    @Test fun anId3v1TagBesideAnId3v2TagStaysAsItIs() {
        val file = mp3("both.mp3", 3, text(3, "TIT2", "Title"))
        val version1 = version1(file)
        assertSaved(file) { copy(title = "Edited title") }
        assertArrayEquals(version1, version1(file))
        // Its values were hidden before, and are not brought back.
        assertEquals(listOf("TIT2"), tagOf(file).frames.map { it.id })
    }

    // --- Dates ----------------------------------------------------------------------------------------

    @Test fun datesAreStoredAtTheirPrecisionOrRefused() {
        val v3 = mp3("date-v3.mp3", 3, text(3, "TIT2", "Title"), text(3, "TYER", "2020"))
        assertValueRefused(v3, mapOf(FieldKey.YEAR to edit("2021-05")))
        assertUntouched(v3) { assertEquals(TagEditorOutcome.VALUE_NOT_STORABLE, single(v3) { copy(year = "2021-05") }) }
        assertSaved(v3) { copy(year = "2021-05-06") }
        assertEquals("2021", stored(v3, "TYER"))
        assertEquals("0605", stored(v3, "TDAT"))
        assertEquals("2021-05-06", tags(v3).year)
        // The day of the old date does not stay behind.
        assertSaved(v3) { copy(year = "2022") }
        assertEquals(null, stored(v3, "TDAT"))
        assertEquals("2022", tags(v3).year)
        assertTrue(batch(v3, mapOf(FieldKey.YEAR to MetadataTextEdit(emptyList()))).wasSuccessful)
        assertEquals(listOf("TIT2"), tagOf(v3).frames.map { it.id })

        val v4 = mp3("date-v4.mp3", 4, text(4, "TIT2", "Title"), text(4, "TDRC", "2020"))
        listOf("2021-05", "2021-05-06", "2021").forEach { date ->
            assertSaved(v4) { copy(year = date) }
            assertEquals(date, stored(v4, "TDRC"))
            assertEquals(date, tags(v4).year)
        }
        assertValueRefused(v4, mapOf(FieldKey.YEAR to edit("2021-13")))

        // A new tag is one that can hold the date.
        val none = LyricsAudioFixtures.mp3(music, "date-none.mp3", id3v2 = false, id3v1 = false)
        assertSaved(none) { copy(year = "2021-05") }
        assertEquals(4, tagOf(none).version)
        assertEquals("2021-05", tags(none).year)
    }

    // --- Track and disc numbers -----------------------------------------------------------------------

    @Test fun eitherHalfOfATrackOrDiscNumberIsEditedAndClearedAlone() {
        val clear = MetadataTextEdit(emptyList())
        listOf(3, 4).forEach { version ->
            listOf(
                Triple("TRCK", FieldKey.TRACK, FieldKey.TRACK_TOTAL),
                Triple("TPOS", FieldKey.DISC_NO, FieldKey.DISC_TOTAL)
            ).forEach { (id, number, total) ->
                val file = mp3("$id-v$version.mp3", version, text(version, id, "03/9"), text(version, "TIT2", "Title"))
                fun shown() = tags(file).let { if (id == "TRCK") it.trackNumber to it.trackTotal else it.discNumber to it.discTotal }
                fun assertStored(edits: Map<FieldKey, MetadataTextEdit>, expected: String?, number: String, total: String) {
                    val result = batch(file, edits)
                    assertTrue("$id $edits: ${result.message}", result.wasSuccessful)
                    assertEquals(expected, stored(file, id))
                    assertEquals(number to total, shown())
                }
                assertStored(mapOf(total to edit("12")), "03/12", "03", "12")
                assertStored(mapOf(number to clear), "0/12", "", "12")
                assertStored(mapOf(total to edit("10")), "0/10", "", "10")
                assertStored(mapOf(number to edit("4")), "4/10", "4", "10")
                assertStored(mapOf(total to clear), "4", "4", "")
                assertStored(mapOf(number to clear), null, "", "")
                assertStored(mapOf(total to edit("7")), "0/7", "", "7")
                assertStored(mapOf(total to clear), null, "", "")
            }
        }
    }

    @Test fun aHalfThatCannotBeToldFromTheRestIsNotEditedAlone() {
        val file = mp3("side.mp3", 3, text(3, "TIT2", "Title"), text(3, "TRCK", "A3"))
        assertValueRefused(file, mapOf(FieldKey.TRACK_TOTAL to edit("9")))
        assertValueRefused(file, mapOf(FieldKey.TRACK to edit("three")))
        assertTrue(batch(file, mapOf(FieldKey.TRACK to edit("3"), FieldKey.TRACK_TOTAL to edit("9"))).wasSuccessful)
        assertEquals("3/9", stored(file, "TRCK"))
    }

    // --- Comments -------------------------------------------------------------------------------------

    @Test fun aCommentInAnotherLanguageIsKeptAndNeverShownInPlaceOfAClearedOne() {
        val file = mp3(
            "languages.mp3", 3,
            comment(3, "Kept value", "iTunNORM"), comment(3, "English"), comment(3, "Deutsch", language = "deu"), text(3, "TIT2", "Title")
        )
        val others = signatures(file).filterIndexed { index, _ -> index != 1 }

        assertSaved(file) { copy(comment = "Edited \u6ce2") }

        assertEquals("Edited \u6ce2", tags(file).comment)
        assertEquals(others, signatures(file).filterIndexed { index, _ -> index != 1 })
        assertEquals("eng", Id3Text.described(tagOf(file).frames[1].content)!!.languageCode)
        assertValueRefused(file, mapOf(FieldKey.COMMENT to MetadataTextEdit(emptyList())))
    }

    @Test fun aNewCommentIsAddedBesideApplicationsOwn() {
        listOf(2, 3, 4).forEach { version ->
            val file = mp3(
                "applications-v$version.mp3", version,
                comment(version, "Kept value", "iTunNORM"), comment(version, "Kept mood", "MusicMatch_Mood"),
                text(version, if (version == 2) "TT2" else "TIT2", "Title")
            )
            val others = signatures(file)
            assertEquals("", tags(file).comment)

            assertSaved(file) { copy(comment = "Mine") }
            assertEquals("Mine", tags(file).comment)
            assertEquals(others, signatures(file).take(3))

            assertSaved(file) { copy(comment = "") }
            assertEquals(others, signatures(file))
        }
    }

    // --- WAV and AIFF ---------------------------------------------------------------------------------

    @Test fun anAiffTagUnderALowercaseIdentifierIsReadAndWrittenInPlace() {
        val file = ArtworkContainerFixtures.aiff(
            music, "lowercase.aiff", id3 = null,
            extraChunks = listOf("id3 " to ArtworkContainerFixtures.defaultId3(), "ANNO" to latin("After"))
        )
        val ids = ArtworkContainerFixtures.chunks(file, littleEndian = false).map { it.first }
        assertEquals("Synthetic title", tags(file).title)
        assertEquals(3, EmbeddedPictureInventory.list(MetadataTagIO.readTag(file)!!).size)

        assertSaved(file) { copy(title = "Edited title") }
        assertEquals(ArtworkWriteResult.Written, writer().write(file, identity, emptyMap(), replaceFront) { true })

        assertEquals(ids, ArtworkContainerFixtures.chunks(file, littleEndian = false).map { it.first })
        assertEquals("Edited title", tags(file).title)
        assertArrayEquals(REPLACEMENT, EmbeddedPictureInventory.list(MetadataTagIO.readTag(file)!!).first().data)
    }

    /** [file] as an uncompressed AIFF-C file. */
    private fun asAifc(file: File): File {
        val out = ByteArrayOutputStream()
        ArtworkContainerFixtures.chunks(file, littleEndian = false).forEach { (id, stored) ->
            // The compression type and its empty name.
            val body = if (id == "COMM") stored + latin("NONE") + byteArrayOf(0, 0) else stored
            out.write(latin(id) + size(3, body.size) + body + ByteArray(body.size % 2))
        }
        return file.apply { writeBytes(latin("FORM") + size(3, out.size() + 4) + latin("AIFC") + out.toByteArray()) }
    }

    @Test fun anAifcFileKeepsEveryOtherChunk() {
        val file = asAifc(aiff("compressed.aiff", *unusual(3).toTypedArray()))
        fun others() = ArtworkContainerFixtures.chunks(file, littleEndian = false).filter { it.first != "ID3 " }.map { it.first to sha256Hex(it.second) }
        val before = others()
        val frames = signatures(file, "TIT2")

        assertSaved(file) { copy(title = "Edited title") }

        assertEquals(before, others())
        assertEquals(frames, signatures(file, "TIT2"))
    }

    @Test fun aiffLayoutsWhosePreservationIsNotCertainAreRefused() {
        val id3 = ArtworkContainerFixtures.defaultId3()
        listOf(
            ArtworkContainerFixtures.aiff(music, "two-spellings.aiff", id3 = id3, extraChunks = listOf("id3 " to id3)),
            ArtworkContainerFixtures.aiff(music, "after-tag.aiff", id3 = id3 + byteArrayOf(0, 0, 1, 2)),
            ArtworkContainerFixtures.aiff(music, "form-size.aiff").apply { appendBytes(ByteArray(6)) },
            // An extension does not make a file AIFF.
            ArtworkContainerFixtures.wav(music, "riff.wav").let { it.copyTo(File(music, "riff.aiff")) }
        ).forEach { file ->
            assertUntouched(file) {
                val refusal = if (file.name == "riff.aiff") ArtworkWriteRefusal.EXTENSION_MISMATCH else ArtworkWriteRefusal.UNSUPPORTED_FORMAT
                val refused = ArtworkWriteResult.NotWritten(refusal)
                assertFalse("${file.name}: not retried", refusal.transient)
                assertEquals(file.name, refused, writer().writeText(file, identity, titleEdit) { true })
                assertEquals(file.name, refused, writer().write(file, identity, emptyMap(), replaceFront) { true })
            }
        }
    }

    @Test fun aFileThatWouldOutgrowItsContainerIsRefusedForGood() {
        listOf(wav("large.wav", text(3, "TIT2", "Title")), aiff("large.aiff", text(3, "TIT2", "Title"))).forEach { file ->
            // As large as its container would allow already: the cover does not fit in the tag's padding.
            val full = writer(maximumIffSize = file.length() - 8)
            assertUntouched(file) {
                val refused = full.write(file, identity, emptyMap(), replaceFront) { true }
                assertEquals(file.name, ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.UNSUPPORTED_FORMAT), refused)
            }
            assertFalse(ArtworkWriteRefusal.UNSUPPORTED_FORMAT.transient)
            // An edit that needs no more room is still made.
            assertEquals(file.name, ArtworkWriteResult.Written, full.writeText(file, identity, mapOf(FieldKey.TITLE to edit("Other"))) { true })
        }
    }
}
