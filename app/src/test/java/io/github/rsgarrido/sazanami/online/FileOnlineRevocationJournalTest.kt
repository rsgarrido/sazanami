package io.github.rsgarrido.sazanami.online

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileOnlineRevocationJournalTest {
    @get:Rule val folder = TemporaryFolder()

    private val directory get() = File(folder.root, FileOnlineRevocationJournal.DIRECTORY_NAME)

    @Test fun aMissingDirectoryMeansNothingIsMarkedAndReadingCreatesNothing() {
        val journal = FileOnlineRevocationJournal(directory)
        assertEquals(OnlineRevocationMarks(), journal.read())
        assertFalse(directory.exists())
    }

    @Test fun marksSurviveANewJournalInstanceUntilCleared() {
        FileOnlineRevocationJournal(directory).apply {
            recordMaster()
            recordFeatures(setOf(OnlineFeature.LYRICS, OnlineFeature.METADATA))
            recordMaster()
        }
        val reopened = FileOnlineRevocationJournal(directory)
        assertEquals(
            OnlineRevocationMarks(master = true, features = setOf(OnlineFeature.LYRICS, OnlineFeature.METADATA)),
            reopened.read()
        )
        reopened.clearFeature(OnlineFeature.LYRICS)
        reopened.clearMaster()
        assertEquals(OnlineRevocationMarks(features = setOf(OnlineFeature.METADATA)), reopened.read())
        reopened.clearMaster()
        reopened.clearFeature(OnlineFeature.ALBUM_ARTWORK)
    }

    @Test fun unknownMarksGrantNothingAndClearAllRemovesOnlyMarks() {
        val journal = FileOnlineRevocationJournal(directory)
        journal.recordMaster()
        File(directory, "feature_from_a_newer_version").writeText("1")
        val unrelated = File(directory, "unrelated.txt").apply { writeText("keep") }

        assertEquals(OnlineRevocationMarks(master = true), journal.read())
        journal.clearAll()
        assertEquals(OnlineRevocationMarks(), journal.read())
        assertFalse(File(directory, "feature_from_a_newer_version").exists())
        assertTrue("Only files the journal names are removed", unrelated.exists())
    }

    @Test fun unusableStorageFailsInsteadOfReportingSuccess() {
        directory.writeText("a file where the directory should be")
        val journal = FileOnlineRevocationJournal(directory)
        listOf<() -> Unit>({ journal.read() }, { journal.recordMaster() }, { journal.clearAll() }).forEach { action ->
            try {
                action()
                fail("Expected an IOException")
            } catch (_: IOException) {
            }
        }
    }

    @Test fun theUnavailableJournalNeverClaimsAMarkWasRecorded() {
        val journal = OnlineRevocationJournal.Unavailable
        assertEquals(OnlineRevocationMarks(), journal.read())
        try {
            journal.recordMaster()
            fail("Recording must fail without durable storage")
        } catch (_: IOException) {
        }
    }
}
