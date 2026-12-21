package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.lyrics.FileEmbeddedLyricsReader
import java.io.File
import java.io.IOException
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
 * Interrupted commits: the durable journal and kept copies survive a simulated process death,
 * are found again by a new [EmbeddedLyricsRecovery] (a simulated restart), and are resolved only
 * as the file's content and identity allow. Generated fixtures in a temporary folder only.
 */
class EmbeddedLyricsRecoveryTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private val reader = FileEmbeddedLyricsReader()

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
    }

    /** Stands in for the process being killed: not an [Exception], so no handler of the writer runs. */
    private class SimulatedProcessDeath : Error()

    private val allow = object : EmbeddedLyricsWriteGuard {
        override fun isCurrent() = true
        override fun beginCommit() = true
    }

    private val identity = EmbeddedLyricsTargetIdentity("content://media/external/audio/media/7", "track-7", "synthetic.mp3")

    /** Runs a write that dies at [hooks]' point; the process's own lock registry dies with it. */
    private fun writeAndDie(file: File, hooks: EmbeddedLyricsWriteHooks) {
        // Its own playback registry: what the dying process remembered in memory is lost with it.
        val writer = EmbeddedLyricsFileWriter(work, MetadataFileWriteLocks(), reader, hooks, PlaybackFileUsage())
        val revision = (writer.inspect(file, false) as EmbeddedLyricsInspection.Writable).revision
        assertThrows(SimulatedProcessDeath::class.java) { writer.write(file, PLAIN, false, revision, allow, identity) }
    }

    /** Dies after the journal, having written part of the new file over the original. */
    private val partialCommit = object : EmbeddedLyricsWriteHooks {
        override fun afterJournal(original: File) {
            val written = File(work.listFiles()!!.single(), "written.mp3").readBytes()
            val bytes = original.readBytes()
            // The first half (which includes the changed tag) is the new file's; the rest the original's.
            for (index in 0 until bytes.size / 2) bytes[index] = written[index]
            original.writeBytes(bytes)
            throw SimulatedProcessDeath()
        }
    }

    /** A new process: fresh locks and playback registry, nothing remembered in memory. */
    private fun restarted(
        hooks: EmbeddedLyricsRecoveryHooks = EmbeddedLyricsRecoveryHooks.NONE,
        playback: PlaybackFileUsage = PlaybackFileUsage()
    ) = EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), hooks, playback)

    /** Whether playback in [usage] may open [file] (the names a player uses, and its path). */
    private fun readable(usage: PlaybackFileUsage, file: File): Boolean = try {
        usage.awaitUnfenced(PlaybackFileUsage.keys(identity.contentUri))
        usage.awaitUnfenced(PlaybackFileUsage.keys(file.toURI().toString()))
        true
    } catch (_: PlaybackFileUsage.UnresolvedFileWriteException) {
        false
    }

    /** No padding: the new file is longer, so a partial commit matches neither file. */
    private fun interrupted(): Pair<File, ByteArray> {
        val file = LyricsAudioFixtures.mp3(music, padding = 0)
        val before = file.readBytes()
        writeAndDie(file, partialCommit)
        assertNotEquals(before.toList(), file.readBytes().toList())
        return file to before
    }

    @Test fun anInterruptedCommitIsFoundAfterARestartWithItsCopiesAndIdentity() {
        val (file, before) = interrupted()

        val item = restarted().pending().single()

        assertEquals(EmbeddedLyricsRecoveryState.INTERRUPTED, item.state)
        assertEquals(file.absolutePath, item.targetPath)
        assertEquals(identity, item.identity)
        assertArrayEquals(before, restarted().backup(item.id)!!.readBytes())
        // Never placed in the music library.
        assertEquals(listOf(file.name), music.list()!!.toList())
    }

    @Test fun anAuthorizedRestoreWritesTheOriginalBackAndVerifiesIt() {
        val (file, before) = interrupted()
        val playback = PlaybackFileUsage()
        val recovery = restarted(playback = playback)
        val item = recovery.pending().single()
        // Found partly written: playback refuses it until it is resolved.
        assertFalse(readable(playback, file))

        assertEquals(EmbeddedLyricsRecoveryResult.Restored, recovery.restore(item.id, verifiedTarget = file))

        assertTrue("Restored and verified: readable again", readable(playback, file))
        assertArrayEquals(before, file.readBytes())
        assertTrue(recovery.pending().isEmpty())
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun aTargetThatCannotBeConfirmedIsNeverRestored() {
        val (file, _) = interrupted()
        val damaged = file.readBytes()
        val other = LyricsAudioFixtures.mp3(music, name = "other.mp3")
        val otherBytes = other.readBytes()
        val recovery = restarted()
        val item = recovery.pending().single()

        for (target in listOf(null, other)) {
            assertEquals(
                EmbeddedLyricsRecoveryResult.NotRestored(EmbeddedLyricsRecoveryProblem.TARGET_UNVERIFIED),
                recovery.restore(item.id, verifiedTarget = target)
            )
        }

        assertArrayEquals(damaged, file.readBytes())
        assertArrayEquals(otherBytes, other.readBytes())
        assertEquals(1, recovery.pending().size)
    }

    @Test fun aFileChangedAfterTheInterruptionIsNotOverwrittenAndItsCopyIsKept() {
        val (file, before) = interrupted()
        // Another app changes a byte to a value neither the original nor the new file has there.
        val position = file.length() - 1
        val written = File(work.listFiles()!!.single(), "written.mp3").readBytes()
        val foreign = (0..255).first { it.toByte() != before[position.toInt()] && it.toByte() != written[position.toInt()] }
        RandomAccessFile(file, "rw").use { it.seek(position); it.write(foreign) }
        val changed = file.readBytes()
        val recovery = restarted()
        val item = recovery.pending().single()

        assertEquals(EmbeddedLyricsRecoveryState.CHANGED, item.state)
        assertEquals(
            EmbeddedLyricsRecoveryResult.NotRestored(EmbeddedLyricsRecoveryProblem.CHANGED),
            recovery.restore(item.id, verifiedTarget = file)
        )

        assertArrayEquals(changed, file.readBytes())
        // Still offered for export.
        assertArrayEquals(before, recovery.backup(item.id)!!.readBytes())
    }

    @Test fun aMissingTargetIsUnavailableAndKeepsItsCopy() {
        val (file, before) = interrupted()
        assertTrue(file.delete())
        val recovery = restarted()
        val item = recovery.pending().single()

        assertEquals(EmbeddedLyricsRecoveryState.UNAVAILABLE, item.state)
        assertArrayEquals(before, recovery.backup(item.id)!!.readBytes())
    }

    @Test fun aDamagedKeptCopyIsReportedAndNeverUsed() {
        val (file, _) = interrupted()
        val damaged = file.readBytes()
        val directory = work.listFiles()!!.single()
        RandomAccessFile(File(directory, "original.mp3"), "rw").use { it.seek(20); it.write(0x55) }
        val recovery = restarted()
        val item = recovery.pending().single()

        assertEquals(EmbeddedLyricsRecoveryState.BACKUP_DAMAGED, item.state)
        assertEquals(
            EmbeddedLyricsRecoveryResult.NotRestored(EmbeddedLyricsRecoveryProblem.BACKUP_DAMAGED),
            recovery.restore(item.id, verifiedTarget = file)
        )
        assertArrayEquals(damaged, file.readBytes())
    }

    @Test fun aRestoreThatDoesNotVerifyIsReportedAsFailedAndKeepsTheCopy() {
        val (file, before) = interrupted()
        val damageAfterRestore = object : EmbeddedLyricsRecoveryHooks {
            override fun afterRestoreWrite(target: File) {
                RandomAccessFile(target, "rw").use { it.seek(it.length() - 1); it.write(0x00); it.write(0x00) }
            }
        }
        val playback = PlaybackFileUsage()
        val recovery = restarted(damageAfterRestore, playback)
        val item = recovery.pending().single()
        // Even if the startup check's mark were cleared, a failed restoration marks it again.
        playback.clearUnresolved(PlaybackFileUsage.keys(identity.contentUri, file))

        assertEquals(EmbeddedLyricsRecoveryResult.Failed, recovery.restore(item.id, verifiedTarget = file))

        assertFalse("A failed restoration never makes the file look safe to read", readable(playback, file))
        assertArrayEquals(before, recovery.backup(item.id)!!.readBytes())
        assertTrue(EmbeddedLyricsWriteJournal.exists(work.listFiles()!!.single()))
    }

    @Test fun aRestoreThatCannotOpenTheFileWritesNothing() {
        val (file, _) = interrupted()
        val damaged = file.readBytes()
        val denied = object : EmbeddedLyricsRecoveryHooks {
            override fun beforeRestoreWrite(target: File) = throw IOException("Synthetic permission failure")
        }
        val recovery = restarted(denied)
        val item = recovery.pending().single()

        assertEquals(
            EmbeddedLyricsRecoveryResult.NotRestored(EmbeddedLyricsRecoveryProblem.PERMISSION_DENIED),
            recovery.restore(item.id, verifiedTarget = file)
        )
        assertArrayEquals(damaged, file.readBytes())
        assertEquals(1, recovery.pending().size)
    }

    // --- Storage that refuses size changes, and sync failures ----------------------------------

    /** Counts truncations of the target and refuses each one, as shared storage did on a device. */
    private class TruncationRefused : EmbeddedLyricsRecoveryHooks {
        var truncations = 0
        override fun beforeTruncate(target: File) {
            truncations++
            throw IOException("ftruncate failed: EPERM (Operation not permitted)")
        }
    }

    /**
     * A write that made the file longer, could not be verified, and could not be undone because
     * truncation was refused: the original bytes followed by the end of the new file.
     */
    private fun grownAndNotUndone(): Pair<File, ByteArray> {
        val file = LyricsAudioFixtures.mp3(music, padding = 0)
        val before = file.readBytes()
        val hooks = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = throw IOException("Synthetic verification failure")
            override fun beforeTruncate(original: File) = throw IOException("ftruncate failed: EPERM (Operation not permitted)")
        }
        val writer = EmbeddedLyricsFileWriter(work, MetadataFileWriteLocks(), reader, hooks, PlaybackFileUsage())
        val revision = (writer.inspect(file, false) as EmbeddedLyricsInspection.Writable).revision
        assertEquals(EmbeddedLyricsWriteResult.RecoveryFailed, writer.write(file, PLAIN, false, revision, allow, identity))
        assertTrue(file.length() > before.size)
        return file to before
    }

    @Test fun aRestoreThatNeedsNoTruncationSucceedsWhereTruncationIsRefused() {
        // A partial commit that kept the original's length.
        val (file, before) = interrupted()
        val refused = TruncationRefused()
        val playback = PlaybackFileUsage()
        val recovery = restarted(refused, playback)
        val item = recovery.pending().single()

        assertEquals(EmbeddedLyricsRecoveryResult.Restored, recovery.restore(item.id, verifiedTarget = file))

        assertEquals(0, refused.truncations)
        assertArrayEquals(before, file.readBytes())
        assertTrue(readable(playback, file))
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun aRestoreThatNeedsARefusedTruncationFailsAndKeepsEveryProtection() {
        val (file, before) = grownAndNotUndone()
        val refused = TruncationRefused()
        val playback = PlaybackFileUsage()
        val recovery = restarted(refused, playback)
        val item = recovery.pending().single()
        assertEquals(EmbeddedLyricsRecoveryState.INTERRUPTED, item.state)

        assertEquals(EmbeddedLyricsRecoveryResult.Failed, recovery.restore(item.id, verifiedTarget = file))

        assertEquals(1, refused.truncations)
        assertFalse(readable(playback, file))
        assertTrue(EmbeddedLyricsWriteJournal.exists(work.listFiles()!!.single()))
        assertArrayEquals("Still offered for export", before, recovery.backup(item.id)!!.readBytes())
        assertEquals(EmbeddedLyricsRecoveryState.INTERRUPTED, recovery.pending().single().state)

        // Where truncation is allowed, the same journal restores the original exactly.
        val allowed = restarted(playback = playback)
        assertEquals(EmbeddedLyricsRecoveryResult.Restored, allowed.restore(item.id, verifiedTarget = file))
        assertArrayEquals(before, file.readBytes())
        assertTrue(readable(playback, file))
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun aRestoreWhoseSyncFailsOnceIsWrittenAgainAndRestored() {
        val (file, before) = interrupted()
        var syncs = 0
        val transient = object : EmbeddedLyricsRecoveryHooks {
            override fun beforeSync(target: File) {
                if (syncs++ == 0) throw IOException("Synthetic sync failure")
            }
        }
        val playback = PlaybackFileUsage()
        val recovery = restarted(transient, playback)
        val item = recovery.pending().single()

        assertEquals(EmbeddedLyricsRecoveryResult.Restored, recovery.restore(item.id, verifiedTarget = file))

        assertEquals("The copy is written and synced once more", 2, syncs)
        assertArrayEquals(before, file.readBytes())
        assertTrue(readable(playback, file))
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun aRestoreWhoseSyncKeepsFailingIsNeverReportedAsRestored() {
        val (file, before) = interrupted()
        var syncs = 0
        val persistent = object : EmbeddedLyricsRecoveryHooks {
            override fun beforeSync(target: File) {
                syncs++
                throw IOException("Synthetic sync failure")
            }
        }
        val playback = PlaybackFileUsage()
        val recovery = restarted(persistent, playback)
        val item = recovery.pending().single()

        assertEquals(EmbeddedLyricsRecoveryResult.Failed, recovery.restore(item.id, verifiedTarget = file))

        assertEquals("Retried once, never more", 2, syncs)
        assertFalse(readable(playback, file))
        assertTrue(EmbeddedLyricsWriteJournal.exists(work.listFiles()!!.single()))
        assertArrayEquals(before, recovery.backup(item.id)!!.readBytes())
        // It reads as the original now, yet the next check does not resolve it by digest.
        assertArrayEquals(before, file.readBytes())
        assertEquals(EmbeddedLyricsRecoveryState.UNCONFIRMED, recovery.pending().single().state)
        assertFalse(readable(playback, file))
    }

    // --- Unconfirmed durability ----------------------------------------------------------------

    /**
     * A write whose restoration wrote every original byte back but could not sync them: the file
     * reads as the original, and the journal (unverified since before the commit) stays.
     */
    private fun unconfirmed(playback: PlaybackFileUsage = PlaybackFileUsage()): Pair<File, ByteArray> {
        val file = LyricsAudioFixtures.mp3(music)
        val before = file.readBytes()
        val hooks = object : EmbeddedLyricsWriteHooks {
            override fun afterFirstCommitChunk(original: File) = throw IOException("Synthetic device failure")
            override fun beforeSync(original: File) = throw IOException("Synthetic sync failure")
        }
        val writer = EmbeddedLyricsFileWriter(work, MetadataFileWriteLocks(), reader, hooks, playback)
        val revision = (writer.inspect(file, false) as EmbeddedLyricsInspection.Writable).revision
        assertEquals(EmbeddedLyricsWriteResult.RecoveryFailed, writer.write(file, PLAIN, false, revision, allow, identity))
        assertArrayEquals(before, file.readBytes())
        assertEquals(EmbeddedLyricsCommitState.UNVERIFIED, EmbeddedLyricsWriteJournal.read(work.listFiles()!!.single())!!.state)
        return file to before
    }

    @Test fun anUnconfirmedWriteIsNotResolvedByTheImmediateCheck() {
        // The same process: the writer's follow-up asks for a recovery check at once.
        val playback = PlaybackFileUsage()
        val (file, before) = unconfirmed(playback)
        val recovery = EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)

        val item = recovery.pending().single()

        assertEquals(EmbeddedLyricsRecoveryState.UNCONFIRMED, item.state)
        assertFalse(readable(playback, file))
        assertArrayEquals("Still offered for export", before, recovery.backup(item.id)!!.readBytes())
        assertTrue(EmbeddedLyricsWriteJournal.exists(work.listFiles()!!.single()))
    }

    @Test fun anUnconfirmedWriteIsNotResolvedAfterARestart() {
        val (file, before) = unconfirmed()
        val playback = restartedPlayback()
        assertFalse("Refused before any check", readable(playback, file))

        val item = restarted(playback = playback).pending().single()

        assertEquals(EmbeddedLyricsRecoveryState.UNCONFIRMED, item.state)
        assertFalse("Still refused once checked", readable(playback, file))
        assertArrayEquals(before, restarted().backup(item.id)!!.readBytes())
    }

    @Test fun anUnconfirmedWriteIsResolvedByASyncedAndVerifiedRestoration() {
        val (file, before) = unconfirmed()
        var syncs = 0
        val counting = object : EmbeddedLyricsRecoveryHooks {
            override fun beforeSync(target: File) { syncs++ }
        }
        val playback = PlaybackFileUsage()
        val recovery = restarted(counting, playback)
        val item = recovery.pending().single()

        assertEquals(EmbeddedLyricsRecoveryResult.Restored, recovery.restore(item.id, verifiedTarget = file))

        assertEquals("Written again and synced, although it already read as the original", 1, syncs)
        assertArrayEquals(before, file.readBytes())
        assertTrue(readable(playback, file))
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun anUnconfirmedRestorationWhoseSyncStillFailsStaysUnconfirmed() {
        val (file, _) = unconfirmed()
        val persistent = object : EmbeddedLyricsRecoveryHooks {
            override fun beforeSync(target: File) = throw IOException("Synthetic sync failure")
        }
        val playback = PlaybackFileUsage()
        val recovery = restarted(persistent, playback)
        val item = recovery.pending().single()

        assertEquals(EmbeddedLyricsRecoveryResult.Failed, recovery.restore(item.id, verifiedTarget = file))

        assertEquals(EmbeddedLyricsRecoveryState.UNCONFIRMED, recovery.pending().single().state)
        assertFalse(readable(playback, file))
    }

    @Test fun anUnconfirmedWriteCanBeDiscardedOnTheUsersChoice() {
        val (file, before) = unconfirmed()
        val playback = PlaybackFileUsage()
        val recovery = restarted(playback = playback)
        val item = recovery.pending().single()

        assertTrue(recovery.discard(item.id))

        assertArrayEquals("The file is kept as it is", before, file.readBytes())
        assertTrue(readable(playback, file))
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun anUnconfirmedFileChangedByAnotherAppIsNeverRestoredOver() {
        val (file, before) = unconfirmed()
        val position = file.length() - 1
        val written = File(work.listFiles()!!.single(), "written.mp3").readBytes()
        val foreign = (0..255).first { it.toByte() != before[position.toInt()] && it.toByte() != written[position.toInt()] }
        RandomAccessFile(file, "rw").use { it.seek(position); it.write(foreign) }
        val changed = file.readBytes()
        val recovery = restarted()
        val item = recovery.pending().single()

        assertEquals(EmbeddedLyricsRecoveryState.CHANGED, item.state)
        assertEquals(
            EmbeddedLyricsRecoveryResult.NotRestored(EmbeddedLyricsRecoveryProblem.CHANGED),
            recovery.restore(item.id, verifiedTarget = file)
        )
        assertArrayEquals(changed, file.readBytes())
    }

    @Test fun anUnconfirmedFileThatIsMissingIsReportedAsUnavailable() {
        val (file, before) = unconfirmed()
        assertTrue(file.delete())
        val recovery = restarted()

        val item = recovery.pending().single()

        assertEquals(EmbeddedLyricsRecoveryState.UNAVAILABLE, item.state)
        assertArrayEquals(before, recovery.backup(item.id)!!.readBytes())
    }

    @Test fun aRestorationThatCannotBeRecordedWritesNothing() {
        // Partly written before the journal could say so: the restoration must record it first.
        val (file, _) = interrupted()
        val damaged = file.readBytes()
        val unrecordable = object : EmbeddedLyricsRecoveryHooks {
            override fun beforeRecording(target: File, state: EmbeddedLyricsCommitState) =
                throw IOException("Synthetic journal failure")
        }
        val recovery = restarted(unrecordable)
        val item = recovery.pending().single()

        assertEquals(
            EmbeddedLyricsRecoveryResult.NotRestored(EmbeddedLyricsRecoveryProblem.NOT_RECORDED),
            recovery.restore(item.id, verifiedTarget = file)
        )
        assertArrayEquals(damaged, file.readBytes())
        assertEquals(EmbeddedLyricsCommitState.PREPARED, EmbeddedLyricsWriteJournal.read(work.listFiles()!!.single())!!.state)
        assertEquals(EmbeddedLyricsRecoveryState.INTERRUPTED, recovery.pending().single().state)
    }

    @Test fun aJournalWithoutARecordedStateIsTreatedAsUnverified() {
        val directory = temporary.newFolder("journal")
        EmbeddedLyricsWriteJournal("/music/a.mp3", identity, 10, "a".repeat(64), 12, "b".repeat(64), 1234,
            EmbeddedLyricsCommitState.SYNCED).write(directory)
        val journalFile = File(directory, EmbeddedLyricsWriteJournal.JOURNAL)
        val written = journalFile.readLines()
        assertEquals(1, written.count { it == "state=SYNCED" })
        for (replacement in listOf("", "state=SOMETHING_ELSE")) {
            journalFile.writeText(written.map { if (it.startsWith("state=")) replacement else it }.joinToString("\n"))
            assertEquals(EmbeddedLyricsCommitState.UNVERIFIED, EmbeddedLyricsWriteJournal.read(directory)!!.state)
        }
    }

    @Test fun recordingAStateReplacesTheJournalCompletely() {
        val directory = temporary.newFolder("journal")
        val prepared = EmbeddedLyricsWriteJournal("/music/a.mp3", identity, 10, "a".repeat(64), 12, "b".repeat(64), 1234,
            EmbeddedLyricsCommitState.PREPARED)
        prepared.write(directory)

        val unverified = prepared.record(directory, EmbeddedLyricsCommitState.UNVERIFIED)

        assertEquals(prepared.copy(state = EmbeddedLyricsCommitState.UNVERIFIED), unverified)
        assertEquals(unverified, EmbeddedLyricsWriteJournal.read(directory))
        assertEquals(listOf(EmbeddedLyricsWriteJournal.JOURNAL), directory.list()!!.toList())
    }

    @Test fun aFileWithAnUnresolvedWriteIsNotWrittenAgainAndOtherWritesKeepTheCopy() {
        val (file, before) = interrupted()
        val writer = EmbeddedLyricsFileWriter(work, MetadataFileWriteLocks(), reader)

        val refused = writer.inspect(file, false) as EmbeddedLyricsInspection.NotWritable
        assertEquals(EmbeddedLyricsWriteProblem.RECOVERY_PENDING, refused.problem)

        // A write to another file sweeps abandoned work but never an unresolved journal.
        val other = LyricsAudioFixtures.mp3(music, name = "other.mp3")
        val revision = (writer.inspect(other, false) as EmbeddedLyricsInspection.Writable).revision
        writer.write(other, PLAIN, false, revision, allow) as EmbeddedLyricsWriteResult.Written
        val item = restarted().pending().single()
        assertArrayEquals(before, restarted().backup(item.id)!!.readBytes())
    }

    @Test fun anInterruptionBeforeAnyByteWasWrittenResolvesQuietly() {
        val file = LyricsAudioFixtures.mp3(music)
        val before = file.readBytes()
        writeAndDie(file, object : EmbeddedLyricsWriteHooks {
            override fun afterJournal(original: File) = throw SimulatedProcessDeath()
        })
        assertEquals(1, work.list()!!.size)

        val completed = mutableListOf<String>()
        assertTrue(restarted().pending { path, _, _ -> completed += path }.isEmpty())

        assertArrayEquals(before, file.readBytes())
        assertTrue(work.list()!!.isEmpty())
        assertTrue(EmbeddedLyricsFileWriter(work, MetadataFileWriteLocks(), reader).inspect(file, false) is EmbeddedLyricsInspection.Writable)
        assertTrue("The original is unchanged: nothing to rescan", completed.isEmpty())
    }

    @Test fun anInterruptionAfterTheCompleteWriteResolvesQuietly() {
        val file = LyricsAudioFixtures.mp3(music)
        writeAndDie(file, object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = throw SimulatedProcessDeath()
        })

        val completed = mutableListOf<Pair<String, EmbeddedLyricsTargetIdentity>>()
        assertTrue(restarted().pending { path, target, _ -> completed += path to target }.isEmpty())

        assertEquals(listOf(PLAIN), reader.read(file, "track").candidates.map { it.text })
        assertTrue(work.list()!!.isEmpty())
        // The dead process never asked MediaStore to rescan the changed file: reported so it is.
        assertEquals(listOf(file.absolutePath to identity), completed)
    }

    // --- Playback started without the interface (no recovery check has run yet) ---------------

    /** A new process's playback registry, given only the journals' targets, as at app start. */
    private fun restartedPlayback() = PlaybackFileUsage().apply {
        installInterruptedWrites { EmbeddedLyricsRecovery.interruptedWriteTargets(work) }
    }

    @Test fun playbackStartedBeforeAnyRecoveryCheckRefusesAPartlyWrittenFile() {
        val (file, _) = interrupted()
        val other = LyricsAudioFixtures.mp3(music, name = "other.mp3")
        val playback = restartedPlayback()

        // A media button or a car starts playback: no recovery check, no digest, yet no torn read.
        assertFalse(readable(playback, file))
        // Other files play (no exception).
        playback.awaitUnfenced(PlaybackFileUsage.keys(other.toURI().toString()))
        playback.awaitUnfenced(PlaybackFileUsage.keys("content://media/external/audio/media/8"))

        // The interface starts later; its check finds the write interrupted, so it stays refused.
        assertEquals(EmbeddedLyricsRecoveryState.INTERRUPTED, restarted(playback = playback).pending().single().state)
        assertFalse(readable(playback, file))
    }

    @Test fun aJournalTargetChangedByAnotherAppIsReadableOnceChecked() {
        val (file, before) = interrupted()
        val position = file.length() - 1
        val written = File(work.listFiles()!!.single(), "written.mp3").readBytes()
        val foreign = (0..255).first { it.toByte() != before[position.toInt()] && it.toByte() != written[position.toInt()] }
        RandomAccessFile(file, "rw").use { it.seek(position); it.write(foreign) }
        val playback = restartedPlayback()
        assertFalse("Not yet checked: refused", readable(playback, file))

        assertEquals(EmbeddedLyricsRecoveryState.CHANGED, restarted(playback = playback).pending().single().state)

        assertTrue("Not this app's partial write: playback is as before", readable(playback, file))
    }

    @Test fun aCompletedWriteIsReadableOnceCheckedAndTargetsComeFromJournalsAlone() {
        val file = LyricsAudioFixtures.mp3(music)
        writeAndDie(file, object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = throw SimulatedProcessDeath()
        })
        // The targets are named by the journal alone: found even while the file cannot be read.
        val hidden = File(music, "moved.mp3")
        assertTrue(file.renameTo(hidden))
        assertEquals(PlaybackFileUsage.keys(identity.contentUri, file), EmbeddedLyricsRecovery.interruptedWriteTargets(work).single())
        assertTrue(hidden.renameTo(file))
        val playback = restartedPlayback()
        assertFalse(readable(playback, file))

        assertTrue(restarted(playback = playback).pending().isEmpty())

        assertTrue(readable(playback, file))
    }

    @Test fun discardingRemovesTheCopyOnlyAndLeavesTheFileAsItIs() {
        val (file, _) = interrupted()
        val damaged = file.readBytes()
        val playback = PlaybackFileUsage()
        val recovery = restarted(playback = playback)
        val item = recovery.pending().single()

        assertTrue(recovery.discard(item.id))

        assertTrue("The user chose to keep the file as it is", readable(playback, file))
        assertArrayEquals(damaged, file.readBytes())
        assertTrue(recovery.pending().isEmpty())
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun aRestoreIsRefusedWhilePlaybackHoldsTheFile() {
        val (file, _) = interrupted()
        val damaged = file.readBytes()
        val playback = PlaybackFileUsage()
        val recovery = EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)
        val item = recovery.pending().single()

        // Held under its content URI, as a player holds it; the journal recorded that identity.
        playback.acquire(PlaybackFileUsage.keys(identity.contentUri)).use {
            assertEquals(
                EmbeddedLyricsRecoveryResult.NotRestored(EmbeddedLyricsRecoveryProblem.PLAYBACK_CONFLICT),
                recovery.restore(item.id, verifiedTarget = file)
            )
        }
        assertArrayEquals(damaged, file.readBytes())

        // Once released, the same authorized restore succeeds.
        assertEquals(EmbeddedLyricsRecoveryResult.Restored, recovery.restore(item.id, verifiedTarget = file))
    }

    @Test fun aTargetBeingWrittenInThisProcessIsLeftAlone() {
        val (file, _) = interrupted()
        val locks = MetadataFileWriteLocks()
        val recovery = EmbeddedLyricsRecovery(work, locks)
        val id = restarted().pending().single().id

        locks.acquire(file).use {
            assertTrue(recovery.pending().isEmpty())
            assertEquals(
                EmbeddedLyricsRecoveryResult.NotRestored(EmbeddedLyricsRecoveryProblem.IN_PROGRESS),
                recovery.restore(id, verifiedTarget = file)
            )
        }
        assertEquals(1, recovery.pending().size)
    }

    @Test fun journalsSurviveBeingReadBackExactly() {
        val directory = temporary.newFolder("journal")
        val journal = EmbeddedLyricsWriteJournal("/music/波.mp3", identity, 10, "a".repeat(64), 12, "b".repeat(64), 1234)
        journal.write(directory)
        assertEquals(journal, EmbeddedLyricsWriteJournal.read(directory))
        assertFalse(File(directory, EmbeddedLyricsWriteJournal.JOURNAL + ".tmp").exists())
    }

    private companion object {
        const val PLAIN = "波の音 wave\nSecond line — «quoted»\n\nAfter a blank line"
    }
}
