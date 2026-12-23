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
import kotlin.random.Random
import org.jaudiotagger.tag.FieldKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock

/**
 * What every way of writing an MP4 file (text, artwork, both, and lyrics) leaves of its items, its other
 * metadata and its audio, and which files are refused untouched. The files are built, taken apart and
 * their samples followed by code of this test alone, not by the parsers that write or verify them.
 * Generated fixtures in a temporary folder only.
 */
class Mp4PreservationWriteTest {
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

    // --- Boxes ----------------------------------------------------------------------------------------

    private fun latin(text: String) = text.toByteArray(Charsets.ISO_8859_1)

    private fun int(value: Int): ByteArray = ByteBuffer.allocate(4).putInt(value).array()

    private fun joined(parts: List<ByteArray>): ByteArray = ByteArrayOutputStream().also { out -> parts.forEach(out::write) }.toByteArray()

    private fun box(type: String, vararg contents: ByteArray): ByteArray {
        val body = joined(contents.toList())
        return int(8 + body.size) + latin(type) + body
    }

    private fun data(type: Int, content: ByteArray, locale: Int = 0) = box("data", int(type), int(locale), content)

    private fun text(value: String, locale: Int = 0) = data(1, value.toByteArray(Charsets.UTF_8), locale)

    private fun freeform(domain: String, name: String, vararg values: ByteArray) =
        box("----", box("mean", int(0), latin(domain)), box("name", int(0), latin(name)), *values)

    /** A box in a file: its contents start at [body] and end at [end]. */
    private class Found(val type: String, val start: Int, val body: Int, val end: Int)

    private fun boxes(bytes: ByteArray, from: Int = 0, to: Int = bytes.size): List<Found> {
        val found = mutableListOf<Found>()
        val input = ByteBuffer.wrap(bytes)
        var position = from
        while (to - position >= 8) {
            val size = input.getInt(position)
            assertTrue("A box of $size bytes within its container", size >= 8 && size <= to - position)
            found += Found(String(bytes, position + 4, 4, Charsets.ISO_8859_1), position, position + 8, position + size)
            position += size
        }
        return found
    }

    /** The boxes inside the only box at [path]. */
    private fun inside(bytes: ByteArray, vararg path: String): List<Found> = path.fold(boxes(bytes)) { level, type ->
        val parent = level.single { it.type == type }
        boxes(bytes, parent.body + if (type == "meta") 4 else 0, parent.end)
    }

    private fun items(file: File): List<ByteArray> {
        val bytes = file.readBytes()
        return inside(bytes, "moov", "udta", "meta", "ilst").map { bytes.copyOfRange(it.start, it.end) }
    }

    private fun assertItems(file: File, expected: List<ByteArray>) =
        assertEquals("${file.name}: items", expected.map { it.toList() }, items(file).map { it.toList() })

    // --- Items ----------------------------------------------------------------------------------------

    private val covers = box("covr", data(14, FRONT), data(14, BACK))
    private val encodingParams = freeform("com.apple.iTunes", "Encoding Params", data(0, latin("vers") + byteArrayOf(0, 0, 0, 1, 0x61, 0x63, 0, 0xff.toByte())))

    /** Items the tag library converts, shortens, ignores or retypes when it writes them. */
    private fun unusual(title: String = "Synthetic title", lyrics: String = "Old words", covers: ByteArray = this.covers): List<ByteArray> = listOf(
        encodingParams,
        box("\u00a9nam", text(title)),
        // A language, and a value followed by something else.
        box("\u00a9ART", text("Synthetic Artist", locale = 0x55c4), box("name", int(0), latin("beside"))),
        // Known items of types they do not have: UTF-16, and one confused with another.
        box("\u00a9alb", data(2, byteArrayOf(0, 0x41, 0, 0x42))),
        box("tmpo", data(15, byteArrayOf(0, 120))),
        box("cpil", data(0, byteArrayOf(1))),
        box("\u00a9wrt", text("First composer"), text("Second composer")),
        freeform("com.apple.iTunes", "Several values", text("One"), text("Two")),
        freeform("org.example", "Binary", data(0, byteArrayOf(0xff.toByte(), 0, 0xfe.toByte(), 0x80.toByte()))),
        freeform("com.apple.iTunes", "iTunSMPB", text(" 00000000 00000840 000001CA 00000000003F31F6")),
        box("XYZW", data(77, latin("UNKNOWN"))),
        // Not made of boxes.
        box("AAPR", latin("attributes of a cover")),
        box("trkn", data(0, byteArrayOf(0, 0, 0, 3, 0, 9, 0, 0))),
        box("disk", data(21, byteArrayOf(0, 0, 0, 1, 0, 2))),
        covers,
        box("\u00a9lyr", text(lyrics)),
        box("\u00a9too", text("Encoder 1.0"))
    )

    // --- Files ----------------------------------------------------------------------------------------

    /** Two boxes of media data, each with one chunk of two samples. */
    private val media = listOf(Random(5).nextBytes(1000), Random(6).nextBytes(1000))
    private val ftyp = box("ftyp", latin("M4A "), int(0), latin("M4A mp42isom"))
    private val uuid = box("uuid", ByteArray(16) { it.toByte() }, latin("kept"))
    private val chapters = box("chpl", int(0x01000000), int(0), byteArrayOf(1), ByteArray(8), byteArrayOf(5), latin("Intro"))
    private val handler = box("hdlr", int(0), int(0), latin("mdirappl"), ByteArray(9))

    private fun metadata(items: List<ByteArray>, free: Int = 0) = box(
        "meta", int(0), handler, box("ilst", joined(items)), if (free > 0) box("free", ByteArray(free)) else ByteArray(0)
    )

    /** User data with [items], chapters after them, and the zero some applications end it with. */
    private fun tagged(items: List<ByteArray>, free: Int = 0) = box("udta", metadata(items, free), chapters, int(0))

    private fun track(offsets: LongArray, wide: Boolean, sample: String, extra: ByteArray): ByteArray {
        val chunks = offsets.map { if (wide) ByteBuffer.allocate(8).putLong(it).array() else int(it.toInt()) }
        val table = box(
            "stbl",
            box("stsd", int(0), int(1), box(sample, ByteArray(28))),
            box("stsc", int(0), int(1), int(1), int(2), int(1)),
            box("stsz", int(0), int(0), int(offsets.size * 2), joined(List(offsets.size * 2) { int(500) })),
            box(if (wide) "co64" else "stco", int(0), int(offsets.size), joined(chunks)),
            extra
        )
        return box("trak", box("tkhd", ByteArray(84)), box("mdia", box("minf", table)))
    }

    /** How a file is laid out: [mediaFirst] of its two media data boxes come before the movie. */
    private class Layout(val name: String, val mediaFirst: Int = 0, val freeInside: Int = 0, val freeAfter: Int = 0, val wide: Boolean = false)

    private val layouts = listOf(
        Layout("tight"), Layout("tight64", wide = true), Layout("inside", freeInside = 4096), Layout("after", freeAfter = 4096),
        Layout("between", mediaFirst = 1), Layout("last", mediaFirst = 2)
    )

    private fun mp4(
        layout: Layout = layouts[0],
        name: String = layout.name + ".m4a",
        userData: ByteArray = tagged(unusual(), layout.freeInside),
        sample: String = "mp4a",
        inTable: ByteArray = ByteArray(0),
        inMovie: ByteArray = ByteArray(0),
        after: ByteArray = ByteArray(0)
    ): File {
        fun movie(offsets: LongArray) =
            box("moov", box("mvhd", ByteArray(100)), track(offsets, layout.wide, sample, inTable), inMovie, userData) +
                if (layout.freeAfter > 0) box("free", ByteArray(layout.freeAfter)) else ByteArray(0)
        val offsets = LongArray(media.size)
        var position = ftyp.size + uuid.size
        media.forEachIndexed { index, samples ->
            if (index == layout.mediaFirst) position += movie(offsets).size
            offsets[index] = position + 8L
            position += 8 + samples.size
        }
        val parts = media.map { box("mdat", it) }.toMutableList().apply { add(layout.mediaFirst, movie(offsets)) }
        return File(music, name).apply { writeBytes(ftyp + uuid + joined(parts) + after) }
    }

    /** Every sample of [file], found as a player would: through the chunk offsets, not by looking for media data. */
    private fun samples(file: File): List<List<Byte>> {
        val bytes = file.readBytes()
        val input = ByteBuffer.wrap(bytes)
        val table = inside(bytes, "moov", "trak", "mdia", "minf", "stbl")
        val sizes = table.single { it.type == "stsz" }.let { at -> List(input.getInt(at.body + 8)) { input.getInt(at.body + 12 + 4 * it) } }
        val perChunk = input.getInt(table.single { it.type == "stsc" }.body + 12)
        val offsets = table.single { it.type == "stco" || it.type == "co64" }.let { at ->
            List(input.getInt(at.body + 4)) {
                if (at.type == "co64") input.getLong(at.body + 8 + 8 * it).toInt() else input.getInt(at.body + 8 + 4 * it)
            }
        }
        var sample = 0
        return offsets.flatMap { offset ->
            var position = offset
            List(perChunk) { bytes.copyOfRange(position, position + sizes[sample]).toList().also { position += sizes[sample++] } }
        }
    }

    private val expectedSamples = media.flatMap { listOf(it.copyOfRange(0, 500).toList(), it.copyOfRange(500, 1000).toList()) }

    /** Everything but the item list and empty space is as [mp4] made it, in its order, and every sample is found. */
    private fun assertRestKept(file: File) {
        val bytes = file.readBytes()
        fun kept(boxes: List<Found>, vararg but: String) = boxes.filter { it.type != "free" && it.type !in but }.map { bytes.copyOfRange(it.start, it.end).toList() }
        assertEquals("${file.name}: samples", expectedSamples, samples(file))
        assertEquals("${file.name}: file", listOf(ftyp, uuid, box("mdat", media[0]), box("mdat", media[1])).map { it.toList() }, kept(boxes(bytes), "moov"))
        assertEquals("${file.name}: user data", listOf(chapters.toList()), kept(inside(bytes, "moov", "udta"), "meta"))
        assertEquals("${file.name}: metadata", listOf(handler.toList()), kept(inside(bytes, "moov", "udta", "meta"), "ilst"))
        val user = inside(bytes, "moov").single { it.type == "udta" }
        assertEquals("${file.name}: the zero after the user data", 4, user.end - boxes(bytes, user.body, user.end).last().end)
        boxes(bytes).filter { it.type == "free" }.forEach { free -> assertTrue((free.body until free.end).all { bytes[it] == 0.toByte() }) }
    }

    // --- Fragmented files -----------------------------------------------------------------------------

    private fun fragment(number: Int, flags: Int, samples: ByteArray, extra: ByteArray): ByteArray {
        fun moof(offset: Int) = box(
            "moof", box("mfhd", int(0), int(number)),
            box(
                "traf", box("tfhd", int(flags), int(1), if (flags and 1 != 0) ByteArray(8) else ByteArray(0)),
                box("tfdt", int(0), int(number * 2048)), box("trun", int(0x201), int(2), int(offset), int(500), int(500)), extra
            )
        )
        return moof(moof(0).size + 8) + box("mdat", samples)
    }

    /**
     * A file as segments of a stream saved one after the other make it: a movie without samples, then
     * fragments, each found through an index before it. [flags] are those of the track fragment headers.
     */
    private fun fragmented(
        name: String,
        userData: ByteArray = tagged(unusual()),
        flags: Int = 0x020000,
        inFragment: ByteArray = ByteArray(0),
        beforeMovie: ByteArray = ByteArray(0),
        after: ByteArray = ByteArray(0)
    ): File {
        val movie = box(
            "moov", box("mvhd", ByteArray(100)), track(LongArray(0), false, "mp4a", ByteArray(0)),
            box("mvex", box("trex", int(0), int(1), int(1), ByteArray(12))), userData
        )
        val segments = media.mapIndexed { index, samples ->
            val fragment = fragment(index + 1, flags, samples, inFragment)
            box("styp", latin("msdh"), int(0), latin("msdhmsix")) +
                box("sidx", int(0), int(1), int(44100), int(0), int(0), int(1), int(fragment.size), int(2048), int(0)) + fragment
        }
        return File(music, name).apply { writeBytes(box("ftyp", latin("iso5"), int(512), latin("iso5iso6mp41")) + beforeMovie + movie + joined(segments) + after) }
    }

    /** Every sample of the fragmented [file], each located from its own fragment, which its index must point at. */
    private fun fragmentSamples(file: File): List<List<Byte>> {
        val bytes = file.readBytes()
        val input = ByteBuffer.wrap(bytes)
        val top = boxes(bytes)
        top.forEachIndexed { index, found ->
            if (found.type == "sidx") assertEquals("Index", top[index + 1].start, found.end + input.getInt(found.body + 16))
        }
        return top.filter { it.type == "moof" }.flatMap { moof ->
            val run = boxes(bytes, moof.body, moof.end).single { it.type == "traf" }.let { boxes(bytes, it.body, it.end) }.single { it.type == "trun" }
            var position = moof.start + input.getInt(run.body + 8)
            List(input.getInt(run.body + 4)) {
                val size = input.getInt(run.body + 12 + 4 * it)
                bytes.copyOfRange(position, position + size).toList().also { position += size }
            }
        }
    }

    // --- Writes ---------------------------------------------------------------------------------------

    private fun writer(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE) = ArtworkMetadataFileWriter(work, hooks, playback)

    private fun repository() = TagEditorRepository(EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)::isPending, writer())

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

    private val clear = MetadataTextEdit(emptyList())

    private fun tags(file: File) = repository().readTags(song(file))

    private fun single(file: File, change: EditableSongTags.() -> EditableSongTags): TagEditorOutcome =
        repository().writeTagsAndArtwork(mock(Context::class.java), song(file), tags(file).change(), artworkUri = null).outcome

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
        val inspection = lyricsWriter().inspect(file, false)
        assertTrue("${file.name}: ${(inspection as? EmbeddedLyricsInspection.NotWritable)?.problem}", inspection is EmbeddedLyricsInspection.Writable)
        val written = lyricsWriter().write(file, text, false, (inspection as EmbeddedLyricsInspection.Writable).revision, guard)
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

    // --- Unedited items, metadata and audio -----------------------------------------------------------

    @Test fun theFixturesLocateEverySample() {
        layouts.forEach { assertRestKept(mp4(it)) }
        assertEquals(expectedSamples, fragmentSamples(fragmented("fixture.m4a")))
    }

    @Test fun aTextEditKeepsEveryOtherItemItsBytesAndItsPlace() {
        textWrites.forEach { (name, write) ->
            layouts.forEach { layout ->
                val file = mp4(layout, "$name-${layout.name}.m4a")
                write(file)
                assertItems(file, unusual(title = "Edited title"))
                assertRestKept(file)
            }
        }
    }

    @Test fun textArtworkAndLyricsOfAnySizeLeaveTheRest() {
        val long = "A much longer value. ".repeat(500)
        val replaced = box("covr", data(13, REPLACEMENT), data(14, BACK))
        layouts.forEach { layout ->
            val file = mp4(layout)
            assertWritten(file, emptyMap(), newFront)
            assertItems(file, unusual(covers = replaced))
            assertRestKept(file)

            writeLyrics(file, long)
            assertItems(file, unusual(covers = replaced, lyrics = long))
            assertRestKept(file)

            assertWritten(file, titleEdit, newFront)
            writeLyrics(file, "Short")
            assertItems(file, unusual(title = "Edited title", covers = replaced, lyrics = "Short"))
            assertRestKept(file)
            assertEquals("Edited title", tags(file).title)
        }
    }

    @Test fun freeSpaceIsUsedBeforeTheAudioIsMoved() {
        layouts.filter { it.freeInside > 0 || it.freeAfter > 0 }.forEach { layout ->
            val file = mp4(layout)
            val size = file.length()
            val audio = boxes(file.readBytes()).filter { it.type == "mdat" }.map { it.start }
            listOf("Edited title", "Another, somewhat longer title", "T").forEach { title ->
                assertWritten(file, mapOf(FieldKey.TITLE to edit(title)))
                assertEquals("${layout.name}: $title", size, file.length())
                assertEquals("${layout.name}: $title", audio, boxes(file.readBytes()).filter { it.type == "mdat" }.map { it.start })
                assertRestKept(file)
            }
        }
        val moved = mp4()
        val before = boxes(moved.readBytes()).first { it.type == "mdat" }.start
        assertWritten(moved)
        assertNotEquals(before, boxes(moved.readBytes()).first { it.type == "mdat" }.start)
        assertRestKept(moved)
    }

    @Test fun titlesOfEverySmallDifferenceInSizeKeepTheAudioFindable() {
        // What is left of the space may be too small for the header of a box.
        layouts.forEach { layout ->
            (1..18).forEach { length ->
                val file = mp4(layout)
                val title = "x".repeat(length)
                assertWritten(file, mapOf(FieldKey.TITLE to edit(title)))
                assertItems(file, unusual(title = title))
                assertRestKept(file)
            }
        }
    }

    @Test fun aFileWithoutItemsReceivesThemAndNothingElseChanges() {
        val bare = mapOf(
            "no-user-data" to ByteArray(0), "no-metadata" to box("udta", chapters), "no-list" to box("udta", box("meta", int(0), handler), chapters)
        )
        bare.forEach { (name, userData) ->
            val titled = mp4(name = "$name-text.m4a", userData = userData)
            assertWritten(titled)
            assertItems(titled, listOf(box("\u00a9nam", text("Edited title"))))
            val covered = mp4(name = "$name-artwork.m4a", userData = userData)
            assertWritten(covered, emptyMap(), newFront)
            assertItems(covered, listOf(box("covr", data(13, REPLACEMENT))))
            val sung = mp4(name = "$name-lyrics.m4a", userData = userData)
            writeLyrics(sung, "Words")
            assertItems(sung, listOf(box("\u00a9lyr", text("Words"))))
            listOf(titled, covered, sung).forEach { file ->
                val bytes = file.readBytes()
                assertEquals(file.name, expectedSamples, samples(file))
                assertEquals(file.name, userData.isNotEmpty(), inside(bytes, "moov", "udta").any { it.type == "chpl" })
            }
        }
    }

    // --- Edited fields --------------------------------------------------------------------------------

    @Test fun everyEditableFieldIsStoredShownAndClearedAlone() {
        val edited = EditableSongTags(
            title = "Title \u6ce2", artist = "One; Two", album = "Album", trackNumber = "4", year = "2026-12-22", albumArtist = "Band; Guest",
            trackTotal = "12", discNumber = "1", discTotal = "2", genre = "Rock; Alternative", composer = "First; Second", comment = "Note",
            publisher = "Label", copyright = "Copyright 2026", bpm = "128"
        )
        val file = mp4(userData = tagged(listOf(encodingParams)))
        assertEquals(TagEditorOutcome.SAVED, single(file) { edited.copy(capabilities = capabilities) })
        assertEquals(edited, tags(file).copy(capabilities = edited.capabilities))
        assertEquals(encodingParams.toList(), items(file).first().toList())

        var expected = edited
        fun clearing(key: FieldKey, shown: EditableSongTags) {
            assertWritten(file, mapOf(key to clear))
            expected = shown
            assertEquals("$key", shown, tags(file).copy(capabilities = edited.capabilities))
        }
        clearing(FieldKey.GENRE, expected.copy(genre = ""))
        clearing(FieldKey.COMPOSER, expected.copy(composer = ""))
        clearing(FieldKey.COMMENT, expected.copy(comment = ""))
        clearing(FieldKey.RECORD_LABEL, expected.copy(publisher = ""))
        clearing(FieldKey.COPYRIGHT, expected.copy(copyright = ""))
        clearing(FieldKey.BPM, expected.copy(bpm = ""))
        clearing(FieldKey.TRACK_TOTAL, expected.copy(trackTotal = ""))
        clearing(FieldKey.DISC_NO, expected.copy(discNumber = ""))
        assertRestKept(file)
    }

    @Test fun severalValuesInOneItemAreShownAndOnlyReplacedTogether() {
        val file = mp4()
        assertEquals("First composer; Second composer", tags(file).composer)
        assertWritten(file, mapOf(FieldKey.COMPOSER to edit("New", "Newer")))
        assertEquals("New; Newer", tags(file).composer)
        val expected = unusual().flatMap { item ->
            if (String(item, 4, 4, Charsets.ISO_8859_1) == "\u00a9wrt") listOf("New", "Newer").map { box("\u00a9wrt", text(it)) } else listOf(item)
        }
        assertItems(file, expected)
    }

    @Test fun halfOfATrackOrDiscNumberKeepsTheOtherHalfAndItsType() {
        fun stored(file: File, type: String) = items(file).filter { String(it, 4, 4, Charsets.ISO_8859_1) == type }.map { it.toList() }
        val file = mp4()
        assertWritten(file, mapOf(FieldKey.TRACK to edit("300"), FieldKey.DISC_TOTAL to edit("5")))
        assertEquals(listOf(box("trkn", data(0, byteArrayOf(0, 0, 1, 44, 0, 9, 0, 0))).toList()), stored(file, "trkn"))
        assertEquals(listOf(box("disk", data(21, byteArrayOf(0, 0, 0, 1, 0, 5))).toList()), stored(file, "disk"))
        assertWritten(file, mapOf(FieldKey.TRACK to clear))
        assertEquals(listOf(box("trkn", data(0, byteArrayOf(0, 0, 0, 0, 0, 9, 0, 0))).toList()), stored(file, "trkn"))
        assertWritten(file, mapOf(FieldKey.TRACK_TOTAL to clear))
        assertEquals("Nothing is left to store", emptyList<List<Byte>>(), stored(file, "trkn"))
        assertRestKept(file)
    }

    @Test fun anEditedGenreReplacesItsNumberedForm() {
        val numbered = box("gnre", data(0, byteArrayOf(0, 18)))
        val written = box("\u00a9gen", text("Old genre"))
        val file = mp4(name = "genre.m4a", userData = tagged(listOf(encodingParams, numbered, written)))
        assertWritten(file, mapOf(FieldKey.GENRE to edit("New genre")))
        assertItems(file, listOf(encodingParams, box("\u00a9gen", text("New genre"))))
        val cleared = mp4(name = "cleared.m4a", userData = tagged(listOf(numbered, encodingParams, written)))
        assertWritten(cleared, mapOf(FieldKey.GENRE to clear))
        assertItems(cleared, listOf(encodingParams))
    }

    @Test fun valuesAnItemCannotHoldExactlyAreRefused() {
        val file = mp4()
        listOf(
            FieldKey.TRACK to "03", FieldKey.TRACK to "A1", FieldKey.DISC_TOTAL to "40000",
            FieldKey.ALBUM to "half a pair \ud83c", FieldKey.ALBUM to "with a \u0000 inside"
        ).forEach { (key, value) ->
            assertUntouched(file) {
                val refused = batch(file, mapOf(key to edit(value)))
                assertEquals("$key", ExplicitPatchFailureKind.VALUE_UNSUPPORTED, refused.failureKind)
                assertEquals("Not retried", BatchTargetStatus.UNSUPPORTED, refused.failureKind.toTargetStatus())
            }
        }
    }

    @Test fun clearingTheOnlyCoverRemovesItsItemAlone() {
        val file = mp4(userData = tagged(unusual(covers = box("covr", data(14, FRONT)))))
        assertWritten(file, emptyMap(), BatchArtworkExecutionEdit.Clear)
        assertItems(file, unusual().filter { String(it, 4, 4, Charsets.ISO_8859_1) != "covr" })
        assertRestKept(file)
    }

    @Test fun audiobooksAreEditedLikeAnyOtherFile() {
        val file = mp4(name = "book.m4b")
        assertEquals(null, repository().getEditingIssue(song(file)))
        assertWritten(file)
        writeLyrics(file, "New words")
        assertItems(file, unusual(title = "Edited title", lyrics = "New words"))
        assertRestKept(file)
    }

    @Test fun metadataOfAnotherKindBesideTheItemsIsKept() {
        val keyed = box("meta", int(0), box("hdlr", int(0), int(0), latin("mdta"), ByteArray(13)), box("keys", int(0), int(0)), box("ilst"))
        val file = mp4(name = "keyed.m4a", inMovie = keyed)
        assertWritten(file)
        val bytes = file.readBytes()
        val stored = inside(bytes, "moov").single { it.type == "meta" }
        assertArrayEquals(keyed, bytes.copyOfRange(stored.start, stored.end))
        assertRestKept(file)
    }

    // --- Fragmented files -----------------------------------------------------------------------------

    @Test fun fragmentsLocatedFromTheirOwnPositionStayPlayable() {
        fun afterMovie(file: File) = file.readBytes().let { bytes -> bytes.drop(boxes(bytes).single { it.type == "moov" }.end) }
        val withItems = fragmented("fragments.m4a")
        val without = fragmented("fragments-untagged.mp4", userData = ByteArray(0))
        listOf(withItems, without).forEach { file ->
            val fragments = afterMovie(file)
            assertEquals(TagEditorOutcome.SAVED, single(file) { copy(title = "Edited title") })
            assertWritten(file, emptyMap(), newFront)
            writeLyrics(file, "New words")
            assertEquals("${file.name}: samples", expectedSamples, fragmentSamples(file))
            assertEquals("${file.name}: fragments", fragments, afterMovie(file))
            assertEquals("Edited title", tags(file).title)
        }
        assertItems(withItems, unusual("Edited title", "New words", box("covr", data(13, REPLACEMENT), data(14, BACK))))
    }

    @Test fun fragmentsWhosePositionsAreNotCertainAreRefused() {
        listOf(
            fragmented("base-offset.m4a", flags = 1),
            fragmented("encrypted.m4a", inFragment = box("senc", int(0), int(0))),
            fragmented("auxiliary.m4a", inFragment = box("saio", int(0), int(1), int(0))),
            fragmented("random-access.m4a", after = box("mfra", box("mfro", int(0), int(24)))),
            fragmented("index-first.m4a", beforeMovie = box("sidx", ByteArray(24))),
            fragmented("media-first.m4a", beforeMovie = box("mdat", ByteArray(16))),
            mp4(name = "index-alone.m4a", after = box("sidx", ByteArray(24)))
        ).forEach(::assertRefusedForGood)
    }

    // --- Refused --------------------------------------------------------------------------------------

    @Test fun protectedAndUnfollowableFilesAreRefused() {
        val twoLists = tagged(listOf(box("\u00a9nam", text("One")))) + tagged(listOf(box("\u00a9nam", text("Two"))))
        listOf(
            mp4(name = "fairplay.m4a", sample = "drms"),
            mp4(name = "common.m4a", sample = "enca"),
            mp4(name = "system.m4a", inMovie = box("pssh", ByteArray(24))),
            mp4(name = "positions.m4a", inTable = box("saio", int(0), int(1), int(0))),
            mp4(name = "two-lists.m4a", userData = twoLists),
            mp4(name = "two-movies.m4a", after = box("moov", box("mvhd", ByteArray(100)))),
            mp4(name = "item-positions.m4a", after = box("meta", int(0), box("iloc", ByteArray(8)))),
            mp4(name = "truncated.m4a").apply { writeBytes(readBytes().let { it.copyOf(it.size - 10) }) },
            mp4(name = "trailing.m4a", after = byteArrayOf(1, 2, 3)),
            mp4(name = "outside.m4a").apply {
                // The first chunk is said to be far after the end of the file.
                writeBytes(readBytes().also { it[String(it, Charsets.ISO_8859_1).indexOf("stco") + 12] = 0x7f })
            },
            // The tag reader fails on a disc number stored as text.
            mp4(name = "text-number.m4a", userData = tagged(listOf(box("disk", text("1/2")))))
        ).forEach(::assertRefusedForGood)
        assertEquals(TagEditorOutcome.UNSUPPORTED_FORMAT, repository().getEditingIssue(song(mp4(name = "store.m4p")))!!.outcome)
    }

    // --- Tampered copies ------------------------------------------------------------------------------

    /** The first [old] in [bytes] is overwritten by [new]. */
    private fun overwrite(bytes: ByteArray, old: String, new: String) {
        val at = String(bytes, Charsets.ISO_8859_1).indexOf(old)
        assertTrue("$old is there", at >= 0 && old.length == new.length)
        latin(new).copyInto(bytes, at)
    }

    /** Adds one to the last byte of the [entry]th number in the box [type], whose numbers start [header] bytes into it. */
    private fun increase(bytes: ByteArray, type: String, header: Int, entry: Int) {
        val at = String(bytes, Charsets.ISO_8859_1).indexOf(type) + 4 + header + 4 * entry + 3
        bytes[at] = (bytes[at] + 1).toByte()
    }

    @Test fun aStagedCopyThatLostOrChangedAnythingIsNeverCommitted() {
        val file = mp4()
        val refused = ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.VERIFICATION_FAILED)
        val binary = "\u00ff\u0000\u00fe\u0080"
        mapOf<String, (ByteArray) -> Unit>(
            "a binary value" to { overwrite(it, binary, "\u00ff\u0000\u00fe\u0081") },
            "the type of a binary value" to { overwrite(it, "\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000$binary", "\u0000\u0000\u0000\u0001\u0000\u0000\u0000\u0000$binary") },
            "encoding parameters" to { overwrite(it, "vers\u0000\u0000\u0000\u0001", "vers\u0000\u0000\u0000\u0002") },
            "a second value" to { overwrite(it, "Second composer", "Second composeR") },
            "a second freeform value" to { overwrite(it, "Two", "Too") },
            "a language" to { overwrite(it, "\u0055\u00c4Synthetic Artist", "\u0000\u0000Synthetic Artist") },
            "an ignored item" to { overwrite(it, "\u0000A\u0000B", "\u0000A\u0000C") },
            "an unknown item" to { overwrite(it, "UNKNOWN", "UNKNOWn") },
            "the name of an item" to { overwrite(it, "iTunSMPB", "iTunSMPA") },
            "the second cover" to { bytes -> overwrite(bytes, String(BACK, Charsets.ISO_8859_1), String(BACK.copyOf().also { it[99] = (it[99] + 1).toByte() }, Charsets.ISO_8859_1)) },
            "the order" to { bytes ->
                overwrite(bytes, "cpil", "####")
                overwrite(bytes, "tmpo", "cpil")
                overwrite(bytes, "####", "tmpo")
            },
            "chapters" to { overwrite(it, "Intro", "Outro") },
            "another box" to { overwrite(it, "kept", "Kept") },
            "a chunk offset" to { increase(it, "stco", 8, 1) },
            "a sample size" to { increase(it, "stsz", 12, 1) },
            "the audio" to { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        ).forEach { (label, tamper) ->
            val hooks = object : EmbeddedLyricsWriteHooks {
                override fun afterStagedWrite(staged: File) = staged.writeBytes(staged.readBytes().also(tamper))
            }
            assertUntouched(file) {
                assertEquals("$label: text", refused, writer(hooks).writeText(file, identity, titleEdit) { true })
                val reviewed = writer(hooks).writeReviewed(file, identity, FrontArtworkChange.Replace(image), AudioFileRevision.of(file)!!, guard)
                assertEquals("$label: artwork", refused, reviewed)
            }
        }
    }

    @Test fun aStagedFragmentedCopyWhoseFragmentsChangedIsNeverCommitted() {
        val file = fragmented("tampered.m4a")
        mapOf<String, (ByteArray) -> ByteArray>(
            "a sample offset" to { bytes -> bytes.also { increase(it, "trun", 8, 0) } },
            "an index" to { bytes -> bytes.also { increase(it, "sidx", 16, 0) } },
            // The fragments themselves are unchanged, but no longer where they were after the movie.
            "a gap" to { bytes -> boxes(bytes).first { it.type == "mdat" }.end.let { at -> bytes.copyOf(at) + box("free", ByteArray(8)) + bytes.drop(at).toByteArray() } }
        ).forEach { (label, tamper) ->
            val hooks = object : EmbeddedLyricsWriteHooks {
                override fun afterStagedWrite(staged: File) = staged.writeBytes(tamper(staged.readBytes()))
            }
            assertUntouched(file) {
                val refused = ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.VERIFICATION_FAILED)
                assertEquals(label, refused, writer(hooks).writeText(file, identity, titleEdit) { true })
            }
        }
    }
}
