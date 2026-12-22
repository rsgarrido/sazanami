package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.net.Uri
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.BACK
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.FRONT
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.MEDIA
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.REPLACEMENT
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock

/**
 * Artwork-changing metadata edits go through the shared journaled commit: the edit is verified in
 * a private copy before the music file is touched, a failed commit is restored and verified, and
 * a restoration that cannot be verified keeps its journal (marked as an artwork write) for
 * recovery, which blocks every later edit of the file and refuses it to playback. Generated
 * fixtures in a temporary folder only; nothing online is involved.
 */
class JournaledArtworkWriteTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private val locks = MetadataFileWriteLocks()
    private val playback = PlaybackFileUsage()
    private val identity = EmbeddedLyricsTargetIdentity("", "track-1", "synthetic.mp3")

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
    }

    private fun writer(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE) =
        ArtworkMetadataFileWriter(work, hooks, playback)

    private fun replaceFront(
        file: File,
        writer: ArtworkMetadataFileWriter = writer(),
        textEdits: Map<FieldKey, MetadataTextEdit> = emptyMap()
    ): ArtworkWriteResult = writer.write(
        file = file,
        identity = identity,
        textEdits = textEdits,
        change = FrontArtworkChange.Replace(FrontArtworkImageData(REPLACEMENT, "image/jpeg", 1, 1)),
        textEditsMatch = { true }
    )

    /** By default an MP3 with a typed front, a back cover and a disc picture. */
    private fun mp3(
        padding: Int = 2048,
        pictures: List<ByteArray> = listOf(
            LyricsAudioFixtures.id3Apic(4, FRONT, pictureType = 3, description = "Cover"),
            LyricsAudioFixtures.id3Apic(4, BACK, pictureType = 4, description = "Back side"),
            LyricsAudioFixtures.id3Apic(4, MEDIA, pictureType = 6, description = "Disc")
        )
    ): File = LyricsAudioFixtures.mp3(
        music,
        frames = LyricsAudioFixtures.defaultId3Frames(4).dropLast(1) + pictures,
        padding = padding
    )

    private fun pictures(file: File) = EmbeddedPictureInventory.list(requireNotNull(MetadataTagIO.readTag(file)))

    private fun flipLastByte(file: File) = flipByteFromEnd(file, 1)

    private fun flipByteFromEnd(file: File, distance: Long) = RandomAccessFile(file, "rw").use { output ->
        val position = output.length() - distance
        output.seek(position)
        val value = output.read()
        output.seek(position)
        output.write(value xor 0xff)
    }

    private fun assertReadable(file: File) = playback.awaitUnfenced(PlaybackFileUsage.keys(null, file))

    private fun assertRefused(file: File) {
        assertThrows(PlaybackFileUsage.UnresolvedFileWriteException::class.java) {
            playback.awaitUnfenced(PlaybackFileUsage.keys(null, file))
        }
    }

    private fun keptJournal(): EmbeddedLyricsWriteJournal {
        val kept = work.listFiles()!!.single()
        return requireNotNull(EmbeddedLyricsWriteJournal.read(kept))
    }

    // --- Verified commit ------------------------------------------------------------------------

    @Test fun theFrontIsReplacedInPlaceAndEveryOtherPictureIsKeptInOrder() {
        val file = mp3()

        assertEquals(ArtworkWriteResult.Written, replaceFront(file))

        val after = pictures(file)
        assertEquals(listOf(3, 4, 6), after.map { it.pictureType })
        assertArrayEquals(REPLACEMENT, after[0].data)
        assertArrayEquals(BACK, after[1].data)
        assertArrayEquals(MEDIA, after[2].data)
        // No journal, no copies, nothing beside the music file, and playback may read it.
        assertTrue(work.list()!!.isEmpty())
        assertEquals(listOf(file.name), music.list()!!.toList())
        assertReadable(file)
    }

    @Test fun textEditsAreWrittenInTheSameVerifiedCommit() {
        val file = mp3()
        val edits = mapOf(FieldKey.TITLE to MetadataTextEdit(listOf("Edited title")))

        val result = writer().write(
            file, identity, edits,
            FrontArtworkChange.Replace(FrontArtworkImageData(REPLACEMENT, "image/jpeg", 1, 1))
        ) { written -> MetadataTagIO.readTag(written)?.getFirst(FieldKey.TITLE) == "Edited title" }

        assertEquals(ArtworkWriteResult.Written, result)
        val tag = requireNotNull(MetadataTagIO.readTag(file))
        assertEquals("Edited title", tag.getFirst(FieldKey.TITLE))
        assertEquals("Synthetic Artist", tag.getFirst(FieldKey.ARTIST))
    }

    // --- Refused before the music file is modified ----------------------------------------------

    @Test fun aStagedCopyThatLostAnUnrelatedPictureIsNeverCommitted() {
        val file = mp3()
        val before = file.readBytes()
        // The tag writer (simulated) drops the back cover and the disc picture from the copy.
        val dropsPictures = object : EmbeddedLyricsWriteHooks {
            override fun afterStagedWrite(staged: File) {
                val target = MetadataTagIO.openForWrite(staged)
                val tag = target.tag as AbstractID3v2Tag
                tag.setFrame("APIC", listOf(EmbeddedPictureInventory.id3PictureFrames(tag).first()))
                target.write()
            }
        }

        val result = replaceFront(file, writer(dropsPictures)) as ArtworkWriteResult.NotWritten

        assertEquals(ArtworkWriteRefusal.VERIFICATION_FAILED, result.refusal)
        assertFalse("The same edit would fail again", result.refusal.transient)
        assertArrayEquals(before, file.readBytes())
        assertTrue(work.list()!!.isEmpty())
        assertReadable(file)
    }

    @Test fun aStagedCopyWithChangedAudioIsNeverCommitted() {
        val file = mp3()
        val before = file.readBytes()
        // A byte of the MPEG frames, before the trailing 128-byte ID3v1 tag.
        val changesAudio = object : EmbeddedLyricsWriteHooks {
            override fun afterStagedWrite(staged: File) = flipByteFromEnd(staged, 128L + 64L)
        }

        val result = replaceFront(file, writer(changesAudio)) as ArtworkWriteResult.NotWritten

        assertEquals(ArtworkWriteRefusal.VERIFICATION_FAILED, result.refusal)
        assertArrayEquals(before, file.readBytes())
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun anAmbiguousFrontIsRefusedWithoutWriting() {
        // Two untyped pictures: neither can be told to be the front cover, so clearing is refused.
        val file = mp3(
            pictures = listOf(
                LyricsAudioFixtures.id3Apic(4, FRONT, pictureType = 0),
                LyricsAudioFixtures.id3Apic(4, MEDIA, pictureType = 0)
            )
        )
        val before = file.readBytes()

        val result = writer().write(file, identity, emptyMap(), FrontArtworkChange.Clear) { true } as ArtworkWriteResult.NotWritten

        assertEquals(ArtworkWriteRefusal.AMBIGUOUS_FRONT_COVER, result.refusal)
        assertFalse(result.refusal.transient)
        assertArrayEquals(before, file.readBytes())
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun aFileHeldByPlaybackIsNeverWritten() {
        val file = mp3()
        val before = file.readBytes()
        // Playing, paused or preloaded: a held file is not released by pausing.
        playback.acquire(PlaybackFileUsage.keys(null, file)).use {
            val result = replaceFront(file) as ArtworkWriteResult.NotWritten
            assertEquals(ArtworkWriteRefusal.PLAYBACK_CONFLICT, result.refusal)
            assertTrue("Retrying after playback stops may succeed", result.refusal.transient)
        }
        assertArrayEquals(before, file.readBytes())
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun containersWithoutAnAudioPreservationCheckOrAnUnfollowableLayoutAreRefused() {
        // WAV, AIFF and Ogg are supported, but these bytes are not a layout their check can
        // follow; Opus and WMA have no check at all. All are refused before anything is copied.
        listOf("synthetic.ogg", "synthetic.wav", "synthetic.aiff", "synthetic.opus", "synthetic.wma").forEach { name ->
            val file = File(music, name).apply { writeBytes(ByteArray(64) { it.toByte() }) }
            val before = file.readBytes()

            val result = replaceFront(file) as ArtworkWriteResult.NotWritten

            assertEquals(name, ArtworkWriteRefusal.UNSUPPORTED_FORMAT, result.refusal)
            assertFalse(result.refusal.transient)
            assertArrayEquals(before, file.readBytes())
        }
        assertTrue(work.list()!!.isEmpty())
    }

    // --- After the music file was opened for writing --------------------------------------------

    @Test fun aCommitThatFailsVerificationIsRestoredAndVerified() {
        val file = mp3()
        val before = file.readBytes()
        val damagesCommit = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = flipLastByte(original)
        }

        assertEquals(ArtworkWriteResult.Restored, replaceFront(file, writer(damagesCommit)))

        assertArrayEquals(before, file.readBytes())
        assertTrue("Nothing is left for recovery", work.list()!!.isEmpty())
        assertFalse(EmbeddedLyricsRecovery(work, locks, playback = playback).isPending(file))
        assertReadable(file)
    }

    @Test fun aRestorationThatCannotBeWrittenIsKeptForRecoveryAsAnArtworkWrite() {
        val file = mp3()
        val before = file.readBytes()
        val failing = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = throw IOException("Synthetic verification failure")
            override fun beforeRestore(original: File) = throw IOException("Synthetic restore failure")
        }

        assertEquals(ArtworkWriteResult.RecoveryRequired, replaceFront(file, writer(failing)))

        val journal = keptJournal()
        assertEquals(JournaledWriteOperation.ARTWORK, journal.operation)
        assertEquals(file.absolutePath, journal.targetPath)
        val recovery = EmbeddedLyricsRecovery(work, locks, playback = playback)
        assertTrue(recovery.isPending(file))
        assertRefused(file)
        val item = recovery.pending().single()
        assertEquals(JournaledWriteOperation.ARTWORK, item.operation)
        // It reads as the completed write, but that was never confirmed: offered, never resolved alone.
        assertEquals(EmbeddedLyricsRecoveryState.UNCONFIRMED, item.state)
        assertArrayEquals(before, recovery.backup(item.id)!!.readBytes())

        // The user restores it: the original comes back, verified, and nothing is pending.
        assertEquals(EmbeddedLyricsRecoveryResult.Restored, recovery.restore(item.id, verifiedTarget = file))
        assertArrayEquals(before, file.readBytes())
        assertFalse(recovery.isPending(file))
        assertReadable(file)
    }

    @Test fun aWriteThatMakesTheFileLongerNeverTruncatesIt() {
        // Without padding, adding a front cover to a file with only a back cover must grow it.
        val file = mp3(padding = 0, pictures = listOf(LyricsAudioFixtures.id3Apic(4, BACK, pictureType = 4)))
        val sizeBefore = file.length()
        var truncations = 0
        val refusesTruncation = object : EmbeddedLyricsWriteHooks {
            override fun beforeTruncate(original: File) {
                truncations++
                throw IOException("ftruncate failed: EPERM (Operation not permitted)")
            }
        }

        assertEquals(ArtworkWriteResult.Written, replaceFront(file, writer(refusesTruncation)))

        assertTrue(file.length() > sizeBefore)
        assertEquals(0, truncations)
        assertEquals(listOf(3, 4), pictures(file).map { it.pictureType })
    }

    @Test fun undoingAWriteThatMadeTheFileLongerFailsSafelyWhenTruncationIsRefused() {
        val file = mp3(padding = 0, pictures = listOf(LyricsAudioFixtures.id3Apic(4, BACK, pictureType = 4)))
        val before = file.readBytes()
        // Shared storage refuses to shorten a file another app owns: the restoration can't finish.
        val refused = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = throw IOException("Synthetic verification failure")
            override fun beforeTruncate(original: File) = throw IOException("ftruncate failed: EPERM (Operation not permitted)")
        }

        assertEquals(ArtworkWriteResult.RecoveryRequired, replaceFront(file, writer(refused)))

        // The original bytes are back, followed by the end of the longer new file.
        val now = file.readBytes()
        assertTrue(now.size > before.size)
        assertArrayEquals(before, now.copyOf(before.size))
        assertEquals(JournaledWriteOperation.ARTWORK, keptJournal().operation)
        assertRefused(file)
    }

    @Test fun aRestorationWhoseSyncKeepsFailingIsNeverReportedAsRestored() {
        val file = mp3()
        val before = file.readBytes()
        var syncs = 0
        val persistent = object : EmbeddedLyricsWriteHooks {
            override fun afterFirstCommitChunk(original: File) = throw IOException("Synthetic device failure")
            override fun beforeSync(original: File) {
                syncs++
                throw IOException("Synthetic sync failure")
            }
        }

        assertEquals(ArtworkWriteResult.RecoveryRequired, replaceFront(file, writer(persistent)))

        assertEquals("Retried once, never more", 2, syncs)
        // The bytes read back as the original, but they were never known to be durable.
        assertArrayEquals(before, file.readBytes())
        val journal = keptJournal()
        assertEquals(EmbeddedLyricsCommitState.UNVERIFIED, journal.state)
        assertEquals(JournaledWriteOperation.ARTWORK, journal.operation)
        // Never resolved by digest alone: offered as unconfirmed, and still refused to playback.
        val item = EmbeddedLyricsRecovery(work, locks, playback = playback).pending().single()
        assertEquals(EmbeddedLyricsRecoveryState.UNCONFIRMED, item.state)
        assertRefused(file)
    }

    // --- Through the metadata editor -------------------------------------------------------------

    private fun repository(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE) = TagEditorRepository(
        EmbeddedLyricsRecovery(work, locks, playback = playback)::isPending,
        ArtworkMetadataFileWriter(work, hooks, playback)
    )

    private fun song(file: File) = Song(
        id = 1L,
        title = "Synthetic",
        artist = "Synthetic Artist",
        album = "Synthetic Album",
        trackNumber = 0,
        duration = 100L,
        uri = mock(Uri::class.java),
        filePath = file.absolutePath,
        folderPath = file.parent.orEmpty(),
        albumArtUri = null,
        displayName = file.name
    )

    private fun batchReplace(repository: TagEditorRepository, file: File) = repository.writeExplicitMetadataPatch(
        mock(Context::class.java), song(file), emptyMap(),
        BatchArtworkExecutionEdit.Replace(EmbeddedArtworkFixtures.replacementArtwork())
    )

    @Test fun aBatchAttemptThatWasRestoredIsReportedAsRestoredAndMayBeRetried() {
        val file = mp3()
        val before = file.readBytes()
        val damagesCommit = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = flipLastByte(original)
        }

        val result = batchReplace(repository(damagesCommit), file)

        assertFalse(result.wasSuccessful)
        assertEquals(ExplicitPatchFailureKind.RESTORED, result.failureKind)
        assertEquals(BatchTargetStatus.RESTORED, result.failureKind.toTargetStatus())
        assertArrayEquals(before, file.readBytes())
        // The retry starts from the reviewed file's exact bytes, and succeeds.
        assertTrue(batchReplace(repository(), file).wasSuccessful)
        assertEquals(listOf(3, 4, 6), pictures(file).map { it.pictureType })
    }

    @Test fun aBatchAttemptThatCouldNotBeRestoredIsNeverRetriedOrWrittenAgain() {
        val file = mp3()
        val failing = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = flipLastByte(original)
            override fun beforeRestore(original: File) = throw IOException("Synthetic restore failure")
        }

        val result = batchReplace(repository(failing), file)

        assertEquals(ExplicitPatchFailureKind.RECOVERY_REQUIRED, result.failureKind)
        assertEquals(BatchTargetStatus.RECOVERY_PENDING, result.failureKind.toTargetStatus())
        // A later attempt (a retry, another batch or the single editor) never builds on the damaged file.
        val damaged = file.readBytes()
        val again = batchReplace(repository(), file)
        assertEquals(ExplicitPatchFailureKind.RECOVERY_PENDING, again.failureKind)
        assertArrayEquals(damaged, file.readBytes())
    }

    @Test fun aBatchTrackHeldByPlaybackIsRefusedWithoutWriting() {
        val file = mp3()
        val before = file.readBytes()
        playback.acquire(PlaybackFileUsage.keys(null, file)).use {
            val result = batchReplace(repository(), file)
            assertEquals(ExplicitPatchFailureKind.PLAYBACK_CONFLICT, result.failureKind)
            assertEquals(BatchTargetStatus.IN_USE, result.failureKind.toTargetStatus())
        }
        assertArrayEquals(before, file.readBytes())
    }

    @Test fun aBatchArtworkChangeInAnUnsupportedFormatIsAPermanentRefusal() {
        val file = File(music, "synthetic.ogg").apply { writeBytes(ByteArray(64) { it.toByte() }) }

        val result = batchReplace(repository(), file)

        assertEquals(ExplicitPatchFailureKind.ARTWORK_UNSUPPORTED, result.failureKind)
        assertEquals(BatchTargetStatus.UNSUPPORTED, result.failureKind.toTargetStatus())
    }

    @Test fun artworkWritesAreStillJournaledAsArtworkBesideTextOnlyOnes() {
        val file = mp3()
        val dies = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = flipLastByte(original)
            override fun beforeRestore(original: File) = throw IOException("Synthetic restore failure")
        }
        val edits = mapOf(FieldKey.TITLE to MetadataTextEdit(listOf("Edited title")))

        assertEquals(ArtworkWriteResult.RecoveryRequired, replaceFront(file, writer(dies), edits))

        // Text saved together with a cover is an artwork write; text alone is not (JournaledTextWriteTest).
        assertEquals(JournaledWriteOperation.ARTWORK, keptJournal().operation)
    }
}
