package io.github.rsgarrido.sazanami.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Journals record which kind of write they belong to without changing their format version, so
 * journals written before artwork writes existed stay readable as lyrics writes, and an artwork
 * journal still names its target to builds (and checks) that only know lyrics writes.
 */
class JournaledWriteOperationTest {
    @get:Rule val temporary = TemporaryFolder()

    private val identity = EmbeddedLyricsTargetIdentity("content://media/external/audio/media/7", "track-7", "synthetic.mp3")

    private fun journal(targetPath: String = "/music/a.mp3", operation: JournaledWriteOperation = JournaledWriteOperation.LYRICS) =
        EmbeddedLyricsWriteJournal(targetPath, identity, 10, "a".repeat(64), 12, "b".repeat(64), 1234,
            EmbeddedLyricsCommitState.SYNCED, operation)

    @Test fun aJournalWrittenBeforeOperationsWereRecordedIsALyricsWrite() {
        val directory = temporary.newFolder("journal")
        journal().write(directory)
        val journalFile = File(directory, EmbeddedLyricsWriteJournal.JOURNAL)
        // Exactly as an earlier build wrote it: no operation property at all.
        journalFile.writeText(journalFile.readLines().filterNot { it.startsWith("operation=") }.joinToString("\n"))

        val read = EmbeddedLyricsWriteJournal.read(directory)!!

        assertEquals(JournaledWriteOperation.LYRICS, read.operation)
        assertEquals(EmbeddedLyricsCommitState.SYNCED, read.state)
    }

    @Test fun anUnknownOperationIsReadAsALyricsWriteAndStillNamesItsTarget() {
        val directory = temporary.newFolder("journal")
        journal().write(directory)
        val journalFile = File(directory, EmbeddedLyricsWriteJournal.JOURNAL)
        journalFile.writeText(journalFile.readLines().map { if (it.startsWith("operation=")) "operation=future" else it }.joinToString("\n"))

        val read = EmbeddedLyricsWriteJournal.read(directory)!!

        assertEquals(JournaledWriteOperation.LYRICS, read.operation)
        assertEquals("/music/a.mp3", read.targetPath)
    }

    @Test fun anArtworkJournalKeepsTheSameFormatVersionAndReadsBackExactly() {
        val directory = temporary.newFolder("journal")
        val artwork = journal(operation = JournaledWriteOperation.ARTWORK)
        artwork.write(directory)

        val lines = File(directory, EmbeddedLyricsWriteJournal.JOURNAL).readLines()
        assertTrue("Readable by builds that predate artwork writes", "version=1" in lines)
        assertTrue("operation=artwork" in lines)
        assertEquals(artwork, EmbeddedLyricsWriteJournal.read(directory))
        // Recording a later state keeps the operation.
        assertEquals(JournaledWriteOperation.ARTWORK,
            artwork.record(directory, EmbeddedLyricsCommitState.UNVERIFIED).operation)
        assertEquals(JournaledWriteOperation.ARTWORK, EmbeddedLyricsWriteJournal.read(directory)!!.operation)
    }

    @Test fun aMetadataJournalKeepsTheSameFormatVersionAndIsToldApartFromTheOthers() {
        val directory = temporary.newFolder("journal")
        val metadata = journal(operation = JournaledWriteOperation.METADATA)
        metadata.write(directory)

        val lines = File(directory, EmbeddedLyricsWriteJournal.JOURNAL).readLines()
        assertTrue("Readable by builds that predate metadata journals", "version=1" in lines)
        assertTrue("operation=metadata" in lines)
        assertEquals(metadata, EmbeddedLyricsWriteJournal.read(directory))
        assertEquals(JournaledWriteOperation.METADATA,
            metadata.record(directory, EmbeddedLyricsCommitState.UNVERIFIED).operation)
        // The keys earlier builds wrote still mean what they did.
        assertEquals(JournaledWriteOperation.LYRICS, JournaledWriteOperation.fromKey("lyrics"))
        assertEquals(JournaledWriteOperation.ARTWORK, JournaledWriteOperation.fromKey("artwork"))
    }

    @Test fun anArtworkJournalBlocksLyricsWritesAndIsRefusedToPlaybackAtStartup() {
        val music = temporary.newFolder("music")
        val work = temporary.newFolder("work")
        val file = LyricsAudioFixtures.mp3(music)
        val directory = File(work, "journal").apply { mkdirs() }
        file.copyTo(File(directory, "original.mp3"))
        journal(file.absolutePath, JournaledWriteOperation.ARTWORK).write(directory)

        // Every journaled writer shares the work root: lyrics writes refuse the file too.
        val inspection = EmbeddedLyricsFileWriter(work, MetadataFileWriteLocks(), playback = PlaybackFileUsage())
            .inspect(file, synchronized = false) as EmbeddedLyricsInspection.NotWritable
        assertEquals(EmbeddedLyricsWriteProblem.RECOVERY_PENDING, inspection.problem)
        assertTrue(EmbeddedLyricsRecovery(work, MetadataFileWriteLocks()).isPending(file))
        // The startup lookup (journals only) names the artwork write's target as well.
        assertEquals(
            listOf(PlaybackFileUsage.keys(identity.contentUri, file)),
            EmbeddedLyricsRecovery.interruptedWriteTargets(work)
        )
    }
}
