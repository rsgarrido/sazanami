package io.github.rsgarrido.sazanami.data

import android.content.Context
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.BACK
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.FRONT
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.MEDIA
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.concurrent.thread
import kotlin.random.Random
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock

/**
 * Embedding an image's exact bytes as the front cover through [TagEditorRepository.frontArtworkFiles]:
 * the metadata editors' locks, recovery checks and journaled commit, held to a reviewed file.
 * Generated fixtures in a temporary folder only.
 */
class FrontArtworkFilesTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private val playback = PlaybackFileUsage()

    private val jpeg = ArtistPictureFixtures.jpeg(1_200, 1_100).let { FrontArtworkImageData(it, "image/jpeg", 1_200, 1_100) }
    private val png = ArtistPictureFixtures.png(500, 400).let { FrontArtworkImageData(it, "image/png", 500, 400) }

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
    }

    private fun repository(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE) = TagEditorRepository(
        EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)::isPending,
        ArtworkMetadataFileWriter(work, hooks, playback)
    )

    private fun files(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE) = repository(hooks).frontArtworkFiles()

    private fun song(file: File) =
        AlbumArtworkFixtures.song(1, "Music/Album").copy(filePath = file.absolutePath, folderPath = file.parent.orEmpty())

    private fun guard(current: () -> Boolean = { true }, begin: () -> Boolean = { true }) = object : EmbeddedLyricsWriteGuard {
        override fun isCurrent() = current()
        override fun beginCommit() = begin()
    }

    private fun FrontArtworkFiles.reviewed(file: File): FrontArtworkInspection.Writable {
        val inspection = inspect(song(file), AlbumArtworkSide.FRONT)
        assertTrue("Expected ${file.name} to be writable, got $inspection", inspection is FrontArtworkInspection.Writable)
        return inspection as FrontArtworkInspection.Writable
    }

    private fun embed(
        file: File,
        hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE,
        artwork: FrontArtworkImageData = jpeg,
        guard: EmbeddedLyricsWriteGuard = guard(),
        revision: AudioFileRevision = requireNotNull(AudioFileRevision.of(file))
    ): FrontArtworkEmbedResult = files(hooks).embed(song(file), AlbumArtworkSide.FRONT, artwork, revision, guard)

    private fun pictures(file: File) = EmbeddedPictureInventory.list(requireNotNull(MetadataTagIO.readTag(file)))

    private fun text(file: File): List<String> {
        val tag = requireNotNull(MetadataTagIO.readTag(file))
        return listOf(FieldKey.TITLE, FieldKey.ARTIST, FieldKey.COMMENT).map { tag.getFirst(it).trimEnd('\u0000') }
    }

    private fun File.holds(bytes: ByteArray) =
        String(readBytes(), Charsets.ISO_8859_1).contains(String(bytes, Charsets.ISO_8859_1))

    private fun append(file: File) = file.appendBytes(byteArrayOf(0))

    private fun assertUntouched(expected: FrontArtworkEmbedResult, file: File, embed: () -> FrontArtworkEmbedResult) {
        val before = file.readBytes()
        assertEquals(file.name, expected, embed())
        assertArrayEquals(file.name, before, file.readBytes())
        assertTrue("Nothing is left behind", work.list()!!.isEmpty())
    }

    /** With a typed front, a back cover and a disc picture. */
    private fun mp3(name: String = "synthetic.mp3", audio: ByteArray = LyricsAudioFixtures.mpegFrames()) = LyricsAudioFixtures.mp3(
        music, name,
        frames = LyricsAudioFixtures.defaultId3Frames(4).dropLast(1) + listOf(
            LyricsAudioFixtures.id3Apic(4, FRONT, pictureType = 3, description = "Cover"),
            LyricsAudioFixtures.id3Apic(4, BACK, pictureType = 4, description = "Back side"),
            LyricsAudioFixtures.id3Apic(4, MEDIA, pictureType = 6, description = "Disc")
        ),
        audio = audio
    )

    private class Sample(val file: File, val kind: AudioContainerKind, val audio: ByteArray?)

    /** One of every supported container, each with a front first and at least a back cover after it. */
    private fun samples(): List<Sample> {
        val mpeg = LyricsAudioFixtures.mpegFrames()
        val flac = LyricsAudioFixtures.flacFrames()
        val media = Random(3).nextBytes(6000)
        val pcm = ArtworkContainerFixtures.pcm()
        return listOf(
            Sample(mp3(audio = mpeg), AudioContainerKind.MP3, mpeg),
            Sample(
                LyricsAudioFixtures.flac(
                    music, audio = flac,
                    pictures = listOf(
                        LyricsAudioFixtures.flacPicture(FRONT, pictureType = 3),
                        LyricsAudioFixtures.flacPicture(BACK, pictureType = 4, description = "Back"),
                        LyricsAudioFixtures.flacPicture(MEDIA, pictureType = 6, description = "Disc")
                    )
                ),
                AudioContainerKind.FLAC, flac
            ),
            Sample(LyricsAudioFixtures.m4a(music, audio = media, covers = listOf(FRONT, BACK)), AudioContainerKind.MP4, media),
            Sample(ArtworkContainerFixtures.wav(music, audio = pcm), AudioContainerKind.WAV, pcm),
            Sample(ArtworkContainerFixtures.aiff(music, audio = pcm), AudioContainerKind.AIFF, pcm),
            // Its packets are spread over pages, so its audio is compared by the layout alone.
            Sample(ArtworkContainerFixtures.oggVorbis(music), requireNotNull(AudioContainerKind.forExtension("ogg")), null)
        )
    }

    // --- Embedding -----------------------------------------------------------------------------------

    @Test fun everySupportedFormatGetsTheExactImageAndKeepsEverythingElse() {
        listOf(jpeg, png).forEach { artwork ->
            samples().forEach { sample ->
                val file = sample.file
                val name = "${file.name} ${artwork.mimeType}"
                val original = file.copyTo(File(temporary.newFolder(), file.name))
                assertTrue(name, files().reviewed(file).hasFrontCover)

                assertEquals(name, FrontArtworkEmbedResult.WRITTEN, embed(file, artwork = artwork))

                val before = pictures(original)
                val after = pictures(file)
                assertArrayEquals("$name: the downloaded bytes, unconverted", artwork.bytes, after.first().data)
                assertEquals("$name: one front", before.size, after.size)
                assertTrue("$name: the back cover is among the kept pictures", after.any { it.data?.contentEquals(BACK) == true })
                assertEquals("$name: every other picture", before.drop(1).map { it.signature }, after.drop(1).map { it.signature })
                assertEquals("$name: text", text(original), text(file))
                assertTrue("$name: audio and structures", AudioContainerLayout.contentPreserved(original, file, sample.kind))
                sample.audio?.let { assertTrue("$name: audio bytes", file.holds(it)) }
                assertTrue(work.list()!!.isEmpty())
            }
        }
    }

    @Test fun aFileWithoutAFrontGetsOneBesideItsBackCover() {
        val file = LyricsAudioFixtures.flac(
            music, pictures = listOf(LyricsAudioFixtures.flacPicture(BACK, pictureType = 4, description = "Back"))
        )
        assertFalse("A back cover is not a front to replace", files().reviewed(file).hasFrontCover)
        assertEquals(FrontArtworkEmbedResult.WRITTEN, embed(file))
        assertEquals(listOf(3, 4), pictures(file).map { it.pictureType })
        assertArrayEquals(BACK, pictures(file)[1].data)
    }

    @Test fun anImageTheFileAlreadyHoldsIsNotWrittenAgain() {
        samples().forEach { sample ->
            val file = sample.file
            assertEquals(FrontArtworkEmbedResult.WRITTEN, embed(file))
            val modified = file.lastModified()
            assertUntouched(FrontArtworkEmbedResult.UNCHANGED, file) { embed(file) }
            assertEquals(modified, file.lastModified())
        }
    }

    // --- Refused before the file is modified ----------------------------------------------------------

    @Test fun unsupportedFormatsAndUnfollowableLayoutsAreRefused() {
        listOf("synthetic.opus", "synthetic.wma").forEach { name ->
            val file = File(music, name).apply { writeBytes(ByteArray(64) { it.toByte() }) }
            assertEquals(FrontArtworkInspection.UnsupportedFormat, files().inspect(song(file), AlbumArtworkSide.FRONT))
            assertUntouched(FrontArtworkEmbedResult.UNSUPPORTED_FORMAT, file) { embed(file) }
        }
        listOf("damaged.wav", "damaged.aiff", "damaged.ogg").forEach { name ->
            val file = File(music, name).apply { writeBytes(ByteArray(64) { it.toByte() }) }
            assertUntouched(FrontArtworkEmbedResult.UNSUPPORTED_FORMAT, file) { embed(file) }
        }
    }

    @Test fun withoutTheJournaledWriterNothingIsOffered() {
        val file = mp3()
        val plain = TagEditorRepository().frontArtworkFiles()
        assertEquals(FrontArtworkInspection.UnsupportedFormat, plain.inspect(song(file), AlbumArtworkSide.FRONT))
        assertUntouched(FrontArtworkEmbedResult.UNSUPPORTED_FORMAT, file) {
            plain.embed(song(file), AlbumArtworkSide.FRONT, jpeg, AudioFileRevision.of(file)!!, guard())
        }
    }

    @Test fun onlyTheReviewedFileIsWritten() {
        val file = mp3()
        val reviewed = files().reviewed(file).baseline.revision
        append(file)
        assertUntouched(FrontArtworkEmbedResult.FILE_CHANGED, file) { embed(file, revision = reviewed) }

        assertTrue(file.delete())
        assertEquals(FrontArtworkEmbedResult.MISSING, embed(file, revision = reviewed))
        assertEquals(FrontArtworkInspection.Missing, files().inspect(song(file), AlbumArtworkSide.FRONT))
        assertNull(AudioFileRevision.of(file))
        assertFalse(file.exists())
    }

    @Test fun aFileChangedWhileTheWriteIsPreparedIsLeftAsItNowIs() {
        val file = mp3()
        var changed = byteArrayOf()
        val changes = object : EmbeddedLyricsWriteHooks {
            override fun beforePreCommitCheck(original: File) {
                append(original)
                changed = original.readBytes()
            }
        }
        assertEquals(FrontArtworkEmbedResult.FILE_CHANGED, embed(file, changes))
        assertArrayEquals(changed, file.readBytes())
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun itWaitsForAnotherMetadataWriteAndThenSeesItsChange() {
        val file = mp3()
        val reviewed = files().reviewed(file).baseline.revision
        var result: FrontArtworkEmbedResult? = null
        val lock = MetadataFileWriteLocks.shared.acquire(file)
        val embedding = lock.use {
            val started = thread { result = embed(file, revision = reviewed) }
            val deadline = System.nanoTime() + 5_000_000_000L
            while (started.state != Thread.State.WAITING && started.isAlive && System.nanoTime() < deadline) Thread.sleep(2)
            assertNull("Nothing is written while the file is locked", result)
            append(file)
            started
        }
        embedding.join(10_000)
        assertEquals(FrontArtworkEmbedResult.FILE_CHANGED, result)
    }

    @Test fun aFileInUseByPlaybackIsNotWritten() {
        val file = mp3()
        playback.acquire(PlaybackFileUsage.keys(null, file)).use {
            assertUntouched(FrontArtworkEmbedResult.PLAYBACK_CONFLICT, file) { embed(file) }
        }
        assertEquals("Once it is released it can be", FrontArtworkEmbedResult.WRITTEN, embed(file))
    }

    @Test fun deniedAccessLeavesEveryFileUnchangedAndUsable() {
        // As Android and the platform's file API refuse to open a file for writing.
        val refusals = listOf<() -> Exception>(
            { FileNotFoundException("open failed: EACCES (Permission denied)") },
            { SecurityException("Synthetic denial") }
        )
        refusals.forEach { refusal ->
            samples().forEach { sample ->
                val file = sample.file
                val modified = file.lastModified()
                var attempts = 0
                val denied = object : EmbeddedLyricsWriteHooks {
                    override fun beforeOpen(original: File) {
                        attempts++
                        throw refusal()
                    }
                }
                assertUntouched(FrontArtworkEmbedResult.PERMISSION_DENIED, file) { embed(file, denied) }
                assertEquals("${file.name}: asked once, not retried", 1, attempts)
                assertEquals(modified, file.lastModified())

                // Nothing is left to recover, playback may read it, and with access it can be written.
                assertFalse(EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback).isPending(file))
                playback.awaitUnfenced(PlaybackFileUsage.keys(null, file))
                assertEquals(FrontArtworkEmbedResult.WRITTEN, embed(file))
            }
        }
    }

    @Test fun aStagedCopyThatLostAPictureIsNotCommitted() {
        val file = mp3()
        val dropsPictures = object : EmbeddedLyricsWriteHooks {
            override fun afterStagedWrite(staged: File) {
                val target = LibraryTagWriter(staged)
                val tag = target.tag as AbstractID3v2Tag
                tag.setFrame("APIC", listOf(EmbeddedPictureInventory.id3PictureFrames(tag).first()))
                target.write()
            }
        }
        assertUntouched(FrontArtworkEmbedResult.NOT_VERIFIED, file) { embed(file, dropsPictures) }
    }

    // --- Cancellation ----------------------------------------------------------------------------------

    @Test fun aCancelledWriteEndsBeforeItsCommitBoundary() {
        val file = mp3()
        assertUntouched(FrontArtworkEmbedResult.CANCELLED, file) { embed(file, guard = guard(current = { false })) }

        var cancelled = false
        val cancelsWhenPrepared = object : EmbeddedLyricsWriteHooks {
            override fun beforePreCommitCheck(original: File) { cancelled = true }
        }
        assertUntouched(FrontArtworkEmbedResult.CANCELLED, file) {
            embed(file, cancelsWhenPrepared, guard = guard(current = { !cancelled }))
        }
        assertUntouched(FrontArtworkEmbedResult.CANCELLED, file) { embed(file, guard = guard(begin = { false })) }
        assertEquals("Nothing blocks a later decision", FrontArtworkEmbedResult.WRITTEN, embed(file))
    }

    @Test fun oncePastItsCommitBoundaryAWriteIsCompleted() {
        val file = mp3()
        var cancelled = false
        val cancelsWhileWriting = object : EmbeddedLyricsWriteHooks {
            override fun afterFirstCommitChunk(original: File) { cancelled = true }
        }
        assertEquals(FrontArtworkEmbedResult.WRITTEN, embed(file, cancelsWhileWriting, guard = guard(current = { !cancelled })))
        assertTrue(cancelled)
        assertArrayEquals(jpeg.bytes, pictures(file).first().data)
        assertTrue(work.list()!!.isEmpty())
    }

    // --- Failed writes -----------------------------------------------------------------------------------

    @Test fun aWriteThatFailsItsVerificationIsRestored() {
        val file = mp3()
        val damages = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = RandomAccessFile(original, "rw").use { output ->
                output.seek(output.length() - 1)
                val value = output.read()
                output.seek(output.length() - 1)
                output.write(value xor 0xff)
            }
        }
        assertUntouched(FrontArtworkEmbedResult.RESTORED, file) { embed(file, damages) }
        assertTrue(files().inspect(song(file), AlbumArtworkSide.FRONT) is FrontArtworkInspection.Writable)
    }

    @Test fun anUnresolvedWriteIsNeverTriedAgain() {
        val file = mp3()
        val other = mp3("other.mp3")
        val original = file.readBytes()
        val failing = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = throw IOException("Synthetic verification failure")
            override fun beforeRestore(original: File) = throw IOException("Synthetic restore failure")
        }
        assertEquals(FrontArtworkEmbedResult.RECOVERY_REQUIRED, embed(file, failing))
        val left = file.readBytes()
        val kept = work.listFiles()!!.single()
        assertEquals(JournaledWriteOperation.ARTWORK, EmbeddedLyricsWriteJournal.read(kept)?.operation)

        // Neither another embedding nor the metadata editor touches it.
        assertEquals(FrontArtworkInspection.RecoveryPending, files().inspect(song(file), AlbumArtworkSide.FRONT))
        assertEquals(FrontArtworkEmbedResult.RECOVERY_PENDING, embed(file))
        val batch = repository().writeExplicitMetadataPatch(
            mock(Context::class.java), song(file), emptyMap(), BatchArtworkExecutionEdit.Untouched
        )
        assertEquals(ExplicitPatchFailureKind.RECOVERY_PENDING, batch.failureKind)
        assertArrayEquals(left, file.readBytes())
        assertEquals("The kept copy stays", listOf(kept), work.listFiles()!!.toList())
        assertEquals("Other files are not affected", FrontArtworkEmbedResult.WRITTEN, embed(other))

        // Restoring it, as the user is offered, makes it an ordinary file again.
        val recovery = EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)
        assertEquals(EmbeddedLyricsRecoveryResult.Restored, recovery.restore(recovery.pending().single().id, verifiedTarget = file))
        assertArrayEquals(original, file.readBytes())
        assertEquals(FrontArtworkEmbedResult.WRITTEN, embed(file))
    }

    // --- Albums --------------------------------------------------------------------------------------------

    @Test fun anAlbumIsFoundByItsArtworkOwnerWithItsCurrentSongs() {
        val first = listOf(AlbumArtworkFixtures.song(1, "Music/One", album = "One"), AlbumArtworkFixtures.song(2, "Music/One", album = "One"))
        val second = listOf(AlbumArtworkFixtures.song(3, "Music/Two", album = "Two"))
        val found = albumArtworkTracksByOwner(resolveLibraryAlbums(first + second))
        assertEquals(setOf(identityOf(first).ownerKey, identityOf(second).ownerKey), found.keys)
        val album = found[identityOf(first).ownerKey]
        assertNotNull(album)
        assertEquals(setOf(1L, 2L), album!!.songs.map { it.id }.toSet())
        assertEquals(identityOf(first), album.album)
    }
}
