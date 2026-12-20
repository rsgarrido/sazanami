package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.lyrics.FileEmbeddedLyricsReader
import java.io.File
import java.io.RandomAccessFile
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
 * MP4 container integrity beyond the media data bytes: the sample tables must still locate the
 * same samples. Generated M4A fixtures ([LyricsAudioFixtures.m4a]) in a temporary folder only.
 */
class AudioContainerLayoutTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private val format = EmbeddedLyricsFileFormat.MP4

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
    }

    @Test fun metadataOfAnotherSizeBeforeTheMediaDataStillLocatesTheSameSamples() {
        val short = LyricsAudioFixtures.m4a(music, name = "short.m4a")
        val long = LyricsAudioFixtures.m4a(music, name = "long.m4a", lyrics = listOf("A longer lyrics item ".repeat(40)))
        // The media data moved, and each file's chunk offsets follow it.
        assertNotEquals(chunkOffsets(short), chunkOffsets(long))

        assertTrue(AudioContainerLayout.contentPreserved(short, long, format))
    }

    @Test fun aChunkOffsetThatNoLongerFollowsTheMediaDataIsDetected() {
        val original = LyricsAudioFixtures.m4a(music, name = "a.m4a")
        val tampered = copyOf(original).also { file -> rewriteInt(file, entryPosition(file, "stco", 1, 8)) { it + 1 } }

        assertFalse(AudioContainerLayout.contentPreserved(original, tampered, format))
    }

    @Test fun aChangedSampleSizeIsDetected() {
        val original = LyricsAudioFixtures.m4a(music, name = "a.m4a")
        val tampered = copyOf(original).also { file -> rewriteInt(file, entryPosition(file, "stsz", 0, 12)) { it - 1 } }

        assertFalse(AudioContainerLayout.contentPreserved(original, tampered, format))
    }

    @Test fun chunksOutsideTheMediaDataAreRefused() {
        val outside = LyricsAudioFixtures.m4a(music, chunkOffsetBias = 100_000)
        val before = outside.readBytes()

        assertThrows(AudioContainerMismatchException::class.java) { AudioContainerLayout.read(outside, format) }
        val problem = (EmbeddedLyricsFileWriter(work, MetadataFileWriteLocks()).inspect(outside, false) as EmbeddedLyricsInspection.NotWritable).problem
        assertEquals(EmbeddedLyricsWriteProblem.UNSUPPORTED_FORMAT, problem)
        assertArrayEquals(before, outside.readBytes())
    }

    @Test fun aWrittenM4aWhoseMediaDataMovedStillPointsAtEverySample() {
        val file = LyricsAudioFixtures.m4a(music)
        val samplesBefore = samples(file)
        val writer = EmbeddedLyricsFileWriter(work, MetadataFileWriteLocks())
        val revision = (writer.inspect(file, false) as EmbeddedLyricsInspection.Writable).revision
        val lyrics = "Synthetic line\n".repeat(200)

        writer.write(file, lyrics, false, revision, allow) as EmbeddedLyricsWriteResult.Written

        assertEquals(listOf(lyrics), FileEmbeddedLyricsReader().read(file, "track").candidates.map { it.text })
        // Followed through the written file's own tables: every sample has its original bytes.
        val samplesAfter = samples(file)
        assertEquals(samplesBefore.size, samplesAfter.size)
        samplesBefore.zip(samplesAfter).forEach { (a, b) -> assertArrayEquals(a, b) }
    }

    @Test fun aStagedEditThatBreaksTheSampleTableIsNeverCommitted() {
        for (box in listOf("stco", "stsz")) {
            val file = LyricsAudioFixtures.m4a(music, name = "$box.m4a")
            val before = file.readBytes()
            val breakTable = object : EmbeddedLyricsWriteHooks {
                override fun afterStagedWrite(staged: File) =
                    if (box == "stco") rewriteInt(staged, entryPosition(staged, "stco", 1, 8)) { it + 1 }
                    else rewriteInt(staged, entryPosition(staged, "stsz", 1, 12)) { it + 1 }
            }
            val writer = EmbeddedLyricsFileWriter(work, MetadataFileWriteLocks(), hooks = breakTable)
            val revision = (writer.inspect(file, false) as EmbeddedLyricsInspection.Writable).revision

            val result = writer.write(file, "Synthetic words", false, revision, allow) as EmbeddedLyricsWriteResult.NotWritten

            assertEquals(box, EmbeddedLyricsWriteProblem.VERIFICATION_FAILED, result.problem)
            assertArrayEquals(box, before, file.readBytes())
        }
    }

    private val allow = object : EmbeddedLyricsWriteGuard {
        override fun isCurrent() = true
        override fun beginCommit() = true
    }

    private fun copyOf(file: File): File = File(music, "copy-" + file.name).also { file.copyTo(it) }

    /** The position of entry [index] of the table in box [type], whose entries follow [header] bytes of fields. */
    private fun entryPosition(file: File, type: String, index: Int, header: Int): Long {
        val bytes = file.readBytes()
        val name = type.toByteArray(Charsets.ISO_8859_1)
        val at = (0..bytes.size - 4).single { i -> (0 until 4).all { bytes[i + it] == name[it] } }
        return at + 4L + header + index * 4L
    }

    private fun rewriteInt(file: File, position: Long, change: (Int) -> Int) = RandomAccessFile(file, "rw").use {
        it.seek(position)
        val value = it.readInt()
        it.seek(position)
        it.writeInt(change(value))
    }

    private fun readInts(file: File, position: Long, count: Int): List<Int> = RandomAccessFile(file, "r").use { input ->
        input.seek(position)
        List(count) { input.readInt() }
    }

    private fun chunkOffsets(file: File): List<Int> = readInts(file, entryPosition(file, "stco", 0, 8), 2)

    /** The six samples, located as a decoder would: chunk offsets, samples per chunk, sample sizes. */
    private fun samples(file: File): List<ByteArray> {
        val offsets = chunkOffsets(file)
        // stsc entry: first chunk, samples per chunk, sample description.
        val perChunk = readInts(file, entryPosition(file, "stsc", 0, 8), 3)[1]
        val sizes = readInts(file, entryPosition(file, "stsz", 0, 12), 6)
        assertEquals(6, offsets.size * perChunk)
        return RandomAccessFile(file, "r").use { input ->
            var sample = 0
            offsets.flatMap { offset ->
                var position = offset.toLong()
                List(perChunk) {
                    ByteArray(sizes[sample++]).also { input.seek(position); input.readFully(it); position += it.size }
                }
            }
        }
    }
}
