package io.github.rsgarrido.sazanami.data

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Reviewed values through the real journaled writer. Generated fixtures in a temporary folder only. */
class ReviewedTextFilesTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private val playback = PlaybackFileUsage()

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
        TagEditorRepository()
    }

    private class Guard(val current: Boolean = true, val commits: Boolean = true) : EmbeddedLyricsWriteGuard {
        override fun isCurrent() = current
        override fun beginCommit() = commits
    }

    private fun files(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE) = TagEditorRepository(
        EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)::isPending,
        ArtworkMetadataFileWriter(work, hooks, playback)
    ).reviewedTextFiles()

    private fun song(file: File) = AlbumArtworkFixtures.song(1, "Music/Album").copy(filePath = file.absolutePath)

    private fun review(file: File) = (EmbeddedMetadataReviewer.review(file) as EmbeddedMetadataReview.Read).metadata

    private fun write(
        file: File,
        values: Map<ReviewedMetadataField, String>,
        reviewed: AudioFileBaseline = review(file).baseline,
        guard: EmbeddedLyricsWriteGuard = Guard(),
        hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE,
        onSettled: (AudioFileBaseline) -> Unit = {}
    ) = files(hooks).write(song(file), values, reviewed, guard, onSettled)

    private fun id3(version: Int) = listOf(
        LyricsAudioFixtures.id3Text(version, "TIT2", "Old title"),
        LyricsAudioFixtures.id3Text(version, "TIT2", "Older title"),
        LyricsAudioFixtures.id3Text(version, "TPE1", "Kept artist"),
        LyricsAudioFixtures.id3Text(version, "TRCK", "3/12"),
        LyricsAudioFixtures.id3Uslt(version, "eng", "", "Kept lyrics"),
        LyricsAudioFixtures.id3Apic(version, LyricsAudioFixtures.ARTWORK)
    )

    private val comments = listOf(
        "TITLE" to "Old title", "TITLE" to "Older title", "ARTIST" to "Kept artist", "TRACKNUMBER" to "3", "TRACKTOTAL" to "12",
        "LYRICS" to "Kept lyrics"
    )

    /** One file of each supported format, each with two titles, a picture and lyrics. */
    private fun everyFormat(): List<File> = listOf(
        LyricsAudioFixtures.mp3(music, "v3.mp3", version = 3, frames = id3(3)),
        LyricsAudioFixtures.mp3(music, "v4.mp3", version = 4, frames = id3(4)),
        LyricsAudioFixtures.flac(music, "track.flac", comments = comments),
        ArtworkContainerFixtures.oggVorbis(
            music, "track.ogg",
            comments = comments.map { (name, value) -> "$name=$value" } + ArtworkContainerFixtures.vorbisPicture(LyricsAudioFixtures.ARTWORK)
        ),
        LyricsAudioFixtures.m4a(
            music, "track.m4a", lyrics = listOf("Kept lyrics"),
            extraItems = listOf(LyricsAudioFixtures.mp4Item("\u00a9nam", "Older title"))
        ),
        ArtworkContainerFixtures.wav(
            music, "track.wav", id3 = ArtworkContainerFixtures.id3Tag(id3(3)),
            info = listOf(
                ArtworkContainerFixtures.infoItem("INAM", "A third title"), ArtworkContainerFixtures.infoItem("ISFT", "Synthetic encoder")
            )
        ),
        ArtworkContainerFixtures.aiff(music, "track.aiff", id3 = ArtworkContainerFixtures.id3Tag(id3(3)))
    )

    @Test fun onlyTheGivenFieldsChangeInEveryFormat() {
        everyFormat().forEach { file ->
            val label = file.name
            val original = file.copyTo(File(temporary.root, "original-$label"))
            val before = review(file)
            assertTrue("$label has several titles", before.valuesOf(ReviewedMetadataField.TITLE).size > 1)
            val values = mapOf(ReviewedMetadataField.TITLE to "New title 波", ReviewedMetadataField.TRACK_TOTAL to "14")
                .filterKeys(before::supports)
            var settled: AudioFileBaseline? = null

            assertEquals(label, ReviewedTextWriteResult.WRITTEN, write(file, values, before.baseline) { settled = it })

            val after = review(file)
            values.forEach { (field, value) ->
                assertEquals("$label $field", listOf(value), after.valuesOf(field))
            }
            (ReviewedMetadataField.entries - values.keys).forEach { field ->
                assertEquals("$label $field", before.valuesOf(field), after.valuesOf(field))
            }
            assertEquals(label, before.baseline.picturesDigest, after.baseline.picturesDigest)
            assertTrue(label, AudioContainerLayout.contentPreserved(original, file, AudioContainerKind.forExtension(file.extension)!!))
            assertTrue("$label keeps its lyrics", listOf(Charsets.UTF_8, Charsets.UTF_16LE).any {
                String("Kept lyrics".toByteArray(it), Charsets.ISO_8859_1) in String(file.readBytes(), Charsets.ISO_8859_1)
            })
            assertEquals(label, sha256Hex(file.readBytes()), settled?.contentSha256)

            val written = file.readBytes()
            assertEquals("$label is not written again", ReviewedTextWriteResult.UNCHANGED, write(file, values) { settled = null })
            assertArrayEquals(label, written, file.readBytes())
            assertTrue(settled != null)
        }
        assertTrue("Nothing is left behind", work.list()!!.isEmpty())
    }

    @Test fun aRepeatedValueTheTagLibraryLeavesOutIsStillReplaced() {
        val file = LyricsAudioFixtures.mp3(
            music, frames = listOf(LyricsAudioFixtures.id3Text(4, "TIT2", "New title"), LyricsAudioFixtures.id3Text(4, "TIT2", "Other title"))
        )
        assertEquals(ReviewedTextWriteResult.WRITTEN, write(file, mapOf(ReviewedMetadataField.TITLE to "New title")))
        assertEquals(listOf("New title"), review(file).valuesOf(ReviewedMetadataField.TITLE))
    }

    /** Runs [write] and expects [result] and the file as it was. */
    private fun assertUntouched(file: File, result: ReviewedTextWriteResult, write: () -> ReviewedTextWriteResult) {
        val before = file.readBytes()
        assertEquals(result, write())
        assertArrayEquals(before, file.readBytes())
        assertTrue(work.list()!!.isEmpty())
    }

    private val title = mapOf(ReviewedMetadataField.TITLE to "New title")

    @Test fun aHiddenValueThatChangedSinceTheReviewRefusesTheWrite() {
        val file = LyricsAudioFixtures.flac(music, comments = comments)
        val reviewed = review(file).baseline
        val modified = file.lastModified()
        val content = String(file.readBytes(), Charsets.ISO_8859_1)
        file.writeBytes(content.replace("Older title", "Other title").toByteArray(Charsets.ISO_8859_1))
        assertTrue(file.setLastModified(modified))
        assertUntouched(file, ReviewedTextWriteResult.FILE_CHANGED) { write(file, title, reviewed) }
        assertUntouched(file, ReviewedTextWriteResult.FILE_CHANGED) { write(file, title, currentBaseline(file)) }
        assertEquals("Reviewed again", ReviewedTextWriteResult.WRITTEN, write(file, title))
    }

    @Test fun everyRefusalLeavesTheFileAsItWas() {
        val file = LyricsAudioFixtures.flac(music, comments = comments)
        assertUntouched(file, ReviewedTextWriteResult.CANCELLED) { write(file, title, guard = Guard(current = false)) }
        assertUntouched(file, ReviewedTextWriteResult.CANCELLED) { write(file, title, guard = Guard(commits = false)) }
        playback.acquire(PlaybackFileUsage.keys(null, file)).use {
            assertUntouched(file, ReviewedTextWriteResult.PLAYBACK_CONFLICT) { write(file, title) }
        }
        val refused = object : EmbeddedLyricsWriteHooks {
            override fun beforeOpen(original: File): Unit = throw FileNotFoundException("Synthetic")
        }
        assertUntouched(file, ReviewedTextWriteResult.PERMISSION_DENIED) { write(file, title, hooks = refused) }
        val m4a = LyricsAudioFixtures.m4a(music)
        assertUntouched(m4a, ReviewedTextWriteResult.VALUE_NOT_STORABLE) {
            write(m4a, mapOf(ReviewedMetadataField.TRACK_TOTAL to "70000"))
        }
        val gone = LyricsAudioFixtures.flac(music, "gone.flac")
        val reviewed = review(gone).baseline
        assertTrue(gone.delete())
        assertEquals(ReviewedTextWriteResult.MISSING, write(gone, title, reviewed))
    }

    @Test fun aFailedWriteIsRestoredOrKeptForRecovery() {
        val file = LyricsAudioFixtures.flac(music, comments = comments)
        val restorable = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File): Unit = throw IOException("Synthetic")
        }
        assertUntouched(file, ReviewedTextWriteResult.RESTORED) { write(file, title, hooks = restorable) }
        val failing = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File): Unit = throw IOException("Synthetic")
            override fun beforeRestore(original: File): Unit = throw IOException("Synthetic")
        }
        var settled: AudioFileBaseline? = null
        assertEquals(ReviewedTextWriteResult.RECOVERY_REQUIRED, write(file, title, hooks = failing) { settled = it })
        assertNull("Nothing is vouched for", settled)
        assertEquals(ReviewedTextWriteResult.RECOVERY_PENDING, write(file, title))
        val item = EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback).pending().single()
        assertEquals("The editors' own journal", JournaledWriteOperation.METADATA, item.operation)
    }
}
