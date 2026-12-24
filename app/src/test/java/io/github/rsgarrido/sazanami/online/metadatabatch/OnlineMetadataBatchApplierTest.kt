package io.github.rsgarrido.sazanami.online.metadatabatch

import io.github.rsgarrido.sazanami.data.AudioContainerKind
import io.github.rsgarrido.sazanami.data.AudioContainerLayout
import io.github.rsgarrido.sazanami.data.BatchPostWriteStageResult
import io.github.rsgarrido.sazanami.data.BatchPostWriteStageStatus
import io.github.rsgarrido.sazanami.data.LyricsAudioFixtures
import io.github.rsgarrido.sazanami.data.MetadataWritePhase
import io.github.rsgarrido.sazanami.data.PlaybackFileUsage
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFeatureAvailability
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.credit
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.release
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.releaseId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome.FAILED
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome.IN_USE
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome.MISSING
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome.NOT_PROCESSED
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome.PERMISSION_DENIED
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome.RECOVERY_REQUIRED
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome.RESTORED
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome.STALE
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome.UNSUPPORTED
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome.WRITTEN
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanFileStatus
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Confirmed batches into real files, and what becomes of each file and of the library. See [OnlineMetadataBatchFixture]. */
class OnlineMetadataBatchApplierTest {
    @get:Rule val temporary = TemporaryFolder()

    private val title = ReviewedMetadataField.TITLE
    private val published = OnlineMetadataBatchPublication(BatchPostWriteStageStatus.SUCCESS, BatchPostWriteStageStatus.SUCCESS)
    private val nothingToPublish = OnlineMetadataBatchPublication.NOT_REQUIRED

    private fun refused(problem: OnlineMetadataBatchProblem) = OnlineMetadataBatchConfirmation.Refused(problem)

    // --- What is written -----------------------------------------------------------------------------------

    @Test fun everyConfirmedFileIsWrittenOnceAndTheLibraryFollowsOnce() = batchTest(temporary.root) {
        plan(song(1), song(2), song(3), song(4))
        select(1, title, ReviewedMetadataField.TRACK_TOTAL)
        select(2, ReviewedMetadataField.ALBUM_ARTIST)
        selectTitles(3)
        val kept = (1..3).associateWith { read(it) }

        val report = apply()

        assertEquals(mapOf(1 to WRITTEN, 2 to WRITTEN, 3 to WRITTEN), outcomes(report))
        assertNull(report.stop)
        assertEquals(listOf("Song 1"), valuesOf(1, title))
        assertEquals(listOf("12"), valuesOf(1, ReviewedMetadataField.TRACK_TOTAL))
        assertEquals("Its own selection only", listOf("song 2"), valuesOf(2, title))
        assertEquals(listOf("Release artist"), valuesOf(2, ReviewedMetadataField.ALBUM_ARTIST))
        val changed = mapOf(1 to setOf(title, ReviewedMetadataField.TRACK_TOTAL), 2 to setOf(ReviewedMetadataField.ALBUM_ARTIST), 3 to setOf(title))
        changed.forEach { (number, fields) ->
            (ReviewedMetadataField.entries - fields).forEach { field ->
                assertEquals("$number $field", kept.getValue(number).valuesOf(field), valuesOf(number, field))
            }
        }
        assertUntouched(4)
        assertEquals(3, commits.get())

        assertEquals("One scan and one refresh for all of them", listOf(listOf(1, 2, 3)), scanned.toList())
        assertEquals(listOf(listOf(1, 2, 3)), refreshed.toList())
        assertEquals("Favourites, playlists and history", listOf(1, 2, 3), referenced.toList())
        assertEquals(listOf(1, 2, 3), lyricsRead.toList())
        assertEquals(published, report.publication)
        assertEquals("Nothing is left behind", 0, work.list()!!.size)
        assertEquals(listOf(3 to 3), timed.map { it.files to it.settled })

        applier.dismissOutcome()
        assertSame(OnlineMetadataBatchState.Idle, applier.state.value)
    }

    /** Two albums in six formats. What is not selected stays: audio, pictures, lyrics and every other field. */
    @Test fun formatsAndAlbumsMayBeMixedAndKeepEverythingElse() {
        val source = batchSource()
        source.lookup = { id ->
            if (id == releaseId(2)) {
                val inOtherCase = statedTrack(4, "Synthetic Wave 波", credit("Synthetic Artist"))
                stated(statedTrack(11), statedTrack(12), inOtherCase, release = release(2, "Other title"))
            } else {
                stated(statedTrack(1), statedTrack(2), statedTrack(3))
            }
        }
        batchTest(temporary.root, source) {
            plan(
                song(1), song(2, mp3(2)), song(3, ogg(3)),
                song(11, wav(11), folder = "Two"), song(12, aiff(12), folder = "Two"), song(13, m4a(13), folder = "Two")
            )
            val all = intArrayOf(1, 2, 3, 11, 12, 13)
            selector.setIncluded(keys(*all), true)
            assertTrue(selector.selectFields(keys(1, 2, 3, 13), OnlineMetadataSelectionShortcut.ALL_AVAILABLE))
            select(11, title)
            select(12, title, ReviewedMetadataField.ALBUM)
            val before = all.associateWith { read(it) }
            val copies = all.associateWith { number -> File(songOf(number).filePath).let { it.copyTo(File(temporary.root, "copy-${it.name}")) } }
            val review = review()
            assertEquals(listOf(releaseId(1), releaseId(2)), review.albums.map { it.plan.release.id })

            confirm(review)
            val report = report()

            assertEquals(all.associateWith { WRITTEN }, outcomes(report))
            review.items.forEach { item ->
                val number = item.song.id.toInt()
                val after = read(number)
                item.changes.forEach { assertEquals("$number ${it.field}", listOf(it.value), after.valuesOf(it.field)) }
                (ReviewedMetadataField.entries - item.changes.map { it.field }.toSet()).forEach { field ->
                    assertEquals("$number $field", before.getValue(number).valuesOf(field), after.valuesOf(field))
                }
                val file = File(item.song.filePath)
                assertEquals("$number", before.getValue(number).baseline.picturesDigest, after.baseline.picturesDigest)
                assertTrue(
                    "$number keeps its audio",
                    AudioContainerLayout.contentPreserved(copies.getValue(number), file, AudioContainerKind.forExtension(file.extension)!!)
                )
                assertTrue("$number keeps its lyrics", listOf(Charsets.UTF_8, Charsets.UTF_16LE).any {
                    String("Kept lyrics".toByteArray(it), Charsets.ISO_8859_1) in String(file.readBytes(), Charsets.ISO_8859_1)
                })
            }
            assertEquals(listOf("Release title"), valuesOf(1, ReviewedMetadataField.ALBUM))
            assertEquals(listOf("Other title"), valuesOf(12, ReviewedMetadataField.ALBUM))
            assertEquals("Both albums at once", listOf(all.toList()), scanned.toList())
            assertEquals(1, refreshed.size)
        }
    }

    // --- Files that are refused by themselves ----------------------------------------------------------------

    @Test fun aRefusedFileDoesNotKeepTheOthersFromBeingWritten() = batchTest(temporary.root) {
        val unsettled = song(4)
        leaveUnsettled(unsettled)
        plan(song(1), song(2), song(3), unsettled, song(11, folder = "Two"), song(12, folder = "Two"))
        selectTitles(1, 2, 3, 4, 11, 12)
        val review = review()
        changeUnnoticed(1)
        assertTrue(File(songOf(3).filePath).delete())
        playback.acquire(PlaybackFileUsage.keys(null, File(songOf(2).filePath))).use {
            confirm(review)
            val report = report()
            assertEquals(
                mapOf(1 to STALE, 2 to IN_USE, 3 to MISSING, 4 to RECOVERY_REQUIRED, 11 to WRITTEN, 12 to WRITTEN), outcomes(report)
            )
            assertNull("Every file had its turn", report.stop)
        }
        assertUntouched(1, 2, 4)
        assertEquals("Only what was written", listOf(listOf(11, 12)), scanned.toList())
        assertEquals("The unsettled one is offered for recovery", 1, shown.recoveries.get())
    }

    @Test fun aFileThatCannotBeWrittenSafelyIsReportedAsUnsupported() = batchTest(temporary.root) {
        // The tag reader skips a picture of an undefined type, so writing the file could lose it.
        val picture = LyricsAudioFixtures.ARTWORK
        val file = LyricsAudioFixtures.flac(
            music, "1.flac", comments = listOf("TITLE" to "song 1", "ARTIST" to "Artist", "ALBUM" to "Album", "TRACKNUMBER" to "1"),
            pictures = listOf(LyricsAudioFixtures.flacPicture(picture), LyricsAudioFixtures.flacPicture(picture, 99, "Undefined"))
        )
        plan(song(1, file), song(2))
        selectTitles(1, 2)
        val report = apply()
        assertEquals(mapOf(1 to UNSUPPORTED, 2 to WRITTEN), outcomes(report))
        assertNull(report.stop)
        assertUntouched(1)
    }

    @Test fun aFileThatChangesWhileItIsPreparedIsNotWritten() = batchTest(temporary.root) {
        plan(song(1), song(2))
        selectTitles(1, 2)
        beforeCommit = { if (numberOf(it) == 1) assertTrue(it.setLastModified(it.lastModified() + 60_000L)) }
        assertEquals("Another revision at the commit boundary", mapOf(1 to STALE, 2 to WRITTEN), outcomes(apply()))
        assertUntouched(1)
        assertEquals("Nothing is left behind", 0, work.list()!!.size)
    }

    @Test fun aFailedWriteIsRestoredPublishedAndDoesNotEndTheBatch() = batchTest(temporary.root) {
        plan(song(1), song(2), song(3))
        selectTitles(1, 2, 3)
        failWrites(restores = true) { numberOf(it) == 2 }
        val report = apply()
        assertEquals(mapOf(1 to WRITTEN, 2 to RESTORED, 3 to WRITTEN), outcomes(report))
        assertNull(report.stop)
        assertUntouched(2)
        assertEquals("Its modification time may have changed", listOf(listOf(1, 2, 3)), scanned.toList())
        assertEquals(listOf(3 to 3), timed.map { it.files to it.settled })
    }

    @Test fun aFileThatCouldNotBeRestoredEndsTheBatch() = batchTest(temporary.root) {
        plan(song(1), song(2), song(3))
        selectTitles(1, 2, 3)
        failWrites { numberOf(it) == 2 }
        val report = apply()
        assertEquals(mapOf(1 to WRITTEN, 2 to RECOVERY_REQUIRED, 3 to NOT_PROCESSED), outcomes(report))
        assertEquals(OnlineMetadataBatchStop.RECOVERY_REQUIRED, report.stop)
        assertUntouched(3)
        assertEquals("Not published before it is recovered", listOf(listOf(1)), scanned.toList())
        assertEquals(1, shown.recoveries.get())
    }

    @Test fun anUnexpectedErrorEndsTheBatchWithEveryFileAccountedFor() = batchTest(temporary.root) {
        plan(song(1), song(2), song(3))
        selectTitles(1, 2, 3)
        beforeCommit = { if (numberOf(it) == 2) throw StackOverflowError("Synthetic") }
        val report = apply()
        assertEquals(mapOf(1 to WRITTEN, 2 to FAILED, 3 to NOT_PROCESSED), outcomes(report))
        assertEquals(OnlineMetadataBatchStop.FAILED, report.stop)
        assertUntouched(2, 3)
        assertEquals("What was written is published all the same", listOf(listOf(1)), refreshed.toList())
    }

    // --- Changes meanwhile -------------------------------------------------------------------------------------

    @Test fun theBatchsOwnWritesDoNotInvalidateTheOtherFiles() = batchTest(temporary.root) {
        plan(song(1), song(2), song(3))
        selectTitles(1, 2, 3)
        beforeCommit = { file ->
            if (numberOf(file) == 2) {
                // As after a refresh of the library by anything else: the session finds the first file changed.
                discovery.onLibraryChanged(library.toList())
                waitFor { groups.single().files.first().status == OnlinePlanFileStatus.CHANGED }
            }
        }
        val report = apply()
        assertEquals(mapOf(1 to WRITTEN, 2 to WRITTEN, 3 to WRITTEN), outcomes(report))
        assertEquals("The session keeps it out", listOf(2L, 3L), selector.current().songs.map { it.entry.target.mediaStoreId })
    }

    @Test fun whatOthersChangeMeanwhileIsNotWritten() = batchTest(temporary.root) {
        plan(song(1), song(2), song(3), song(4), song(11, folder = "Two"), song(12, folder = "Two"))
        selectTitles(1, 2, 3, 4, 11, 12)
        beforeCommit = { file ->
            when (numberOf(file)) {
                1 -> {
                    changeUnnoticed(2)
                    library = library.map { if (it.id == 3L) it.copy(title = "Another library title") else it }
                    // The user decides otherwise for one that has not had its turn.
                    assertTrue(selector.setIncluded(keys(4), false))
                }
                // Another decision for the very file that is about to be written.
                11 -> assertTrue(selector.setSelected(key(11), proposals(11, title).single(), false))
            }
        }
        assertEquals(mapOf(1 to WRITTEN, 2 to STALE, 3 to STALE, 4 to STALE, 11 to STALE, 12 to WRITTEN), outcomes(apply()))
        assertUntouched(2, 3, 4, 11)
        assertEquals(listOf(listOf(1, 12)), scanned.toList())
    }

    // --- Stopping and revocation -----------------------------------------------------------------------------------

    @Test fun stoppingSettlesTheFileInProgressAndBeginsNoOther() = batchTest(temporary.root) {
        plan(song(1), song(2), song(3))
        selectTitles(1, 2, 3)
        afterCommit = {
            if (numberOf(it) == 2) {
                applier.stop()
                val running = applier.state.value as OnlineMetadataBatchState.Running
                assertTrue(running.progress.isStopping)
                assertEquals(MetadataWritePhase.COMMITTING, running.progress.phase)
            }
        }
        val report = apply()
        assertEquals("Written before it was stopped", mapOf(1 to WRITTEN, 2 to WRITTEN, 3 to NOT_PROCESSED), outcomes(report))
        assertEquals(OnlineMetadataBatchStop.CANCELLED, report.stop)
        assertUntouched(3)
        assertEquals("Published although it was stopped", listOf(listOf(1, 2)), scanned.toList())
        assertEquals(listOf(listOf(1, 2)), refreshed.toList())
    }

    @Test fun stoppingWhileAFileIsPreparedLeavesIt() = batchTest(temporary.root) {
        plan(song(1), song(2), song(3))
        selectTitles(1, 2, 3)
        beforeCommit = { if (numberOf(it) == 2) applier.stop() }
        val report = apply()
        assertEquals(mapOf(1 to WRITTEN, 2 to NOT_PROCESSED, 3 to NOT_PROCESSED), outcomes(report))
        assertUntouched(2, 3)
        assertEquals(listOf(listOf(1)), refreshed.toList())
        assertEquals("Nothing is left behind", 0, work.list()!!.size)
    }

    @Test fun stoppingAfterTheLastFileChangesNothing() = batchTest(temporary.root) {
        plan(song(1), song(2))
        selectTitles(1, 2)
        afterCommit = { if (numberOf(it) == 2) applier.stop() }
        whileScanning = {
            applier.stop()
            BatchPostWriteStageResult.Success
        }
        val report = apply()
        assertEquals(mapOf(1 to WRITTEN, 2 to WRITTEN), outcomes(report))
        assertNull(report.stop)
        assertEquals(published, report.publication)
    }

    @Test fun revocationEndsTheBatchAndTurningItOnAgainDoesNotResumeIt() = batchTest(temporary.root) {
        plan(song(1), song(2), song(3))
        selectTitles(1, 2, 3)
        afterCommit = {
            if (numberOf(it) == 1) {
                setAccess(false)
                setAccess(true)
            }
        }
        val report = apply()
        assertEquals(mapOf(1 to WRITTEN, 2 to NOT_PROCESSED, 3 to NOT_PROCESSED), outcomes(report))
        assertEquals(OnlineMetadataBatchStop.NOT_AUTHORIZED, report.stop)
        assertUntouched(2, 3)
        assertEquals("What was written is local, and published", listOf(listOf(1)), refreshed.toList())
    }

    @Test fun revocationWhileAFileIsPreparedLeavesIt() = batchTest(temporary.root) {
        plan(song(1), song(2))
        selectTitles(1, 2)
        beforeCommit = { setAccess(false) }
        val report = apply()
        assertEquals(mapOf(1 to NOT_PROCESSED, 2 to NOT_PROCESSED), outcomes(report))
        assertEquals(OnlineMetadataBatchStop.NOT_AUTHORIZED, report.stop)
        assertUntouched(1, 2)
        assertEquals(nothingToPublish, report.publication)
        assertTrue(scanned.isEmpty() && refreshed.isEmpty())
    }

    @Test fun anAuthorizationThatEndedDoesNotConfirmAnything() = batchTest(temporary.root) {
        plan(song(1))
        selectTitles(1)
        val review = review()
        setAccess(false)
        assertEquals(OnlineMetadataBatchProblem.NOT_AUTHORIZED, problem())
        setAccess(true)
        assertEquals(refused(OnlineMetadataBatchProblem.NOT_AUTHORIZED), applier.confirm(review, review.required))
        assertUntouched(1)
    }

    @Test fun clearingWhatWasFoundOnlineEndsABatchAndItsReview() = batchTest(temporary.root) {
        plan(song(1), song(2))
        selectTitles(1, 2)
        val review = review()
        assertTrue(env.manager.hasTemporaryData)
        assertTrue(env.manager.clearTemporaryData())
        assertFalse(applier.isCurrent(review))
        assertEquals(refused(OnlineMetadataBatchProblem.STALE_REVIEW), applier.confirm(review, review.required))
        assertUntouched(1, 2)
    }

    // --- One at a time ---------------------------------------------------------------------------------------------

    @Test fun aConfirmationIsUsedOnceAndNoOtherBatchRunsBesideIt() = batchTest(temporary.root) {
        plan(song(1), song(2))
        selectTitles(1, 2)
        val review = review()
        val second = CopyOnWriteArrayList<OnlineMetadataBatchConfirmation>()
        beforeCommit = { second += applier.confirm(review, review.required) }
        whileScanning = {
            assertEquals(OnlineMetadataBatchProblem.IN_PROGRESS, problem())
            BatchPostWriteStageResult.Success
        }
        confirm(review)
        val report = report()
        assertEquals(List(2) { refused(OnlineMetadataBatchProblem.IN_PROGRESS) }, second.toList())
        assertEquals(published, report.publication)
        assertEquals(refused(OnlineMetadataBatchProblem.STALE_REVIEW), applier.confirm(review, review.required))
        assertEquals("Each file once", 2, commits.get())
        assertEquals("They are other files now, and are not proposed for again", OnlineMetadataBatchProblem.TRACKS_CHANGED, problem())
    }

    @Test fun progressCountsEachFileOnceAndNamesTheCurrentOne() = batchTest(temporary.root) {
        plan(song(1), song(2), song(3))
        selectTitles(1, 2, 3)
        val seen = CopyOnWriteArrayList<OnlineMetadataBatchProgress>()
        fun note() {
            seen += (applier.state.value as OnlineMetadataBatchState.Running).progress
        }
        beforeCommit = { note() }
        afterCommit = { note() }
        whileScanning = {
            note()
            BatchPostWriteStageResult.Success
        }
        apply()
        assertEquals(listOf(0, 0, 1, 1, 2, 2, 3), seen.map { it.completed })
        assertEquals(listOf(1L, 1L, 2L, 2L, 3L, 3L, null), seen.map { it.current?.id })
        assertEquals(
            List(3) { listOf(MetadataWritePhase.PREPARING, MetadataWritePhase.COMMITTING) }.flatten() + MetadataWritePhase.PUBLISHING,
            seen.map { it.phase }
        )
        assertTrue(seen.all { it.total == 3 && !it.isStopping })
        assertEquals(mapOf(WRITTEN to 3), seen.last().outcomes)
        assertFalse("No titles in logs", seen.any { "Library title" in it.toString() })
    }

    // --- Access to the files ---------------------------------------------------------------------------------------------

    private fun OnlineMetadataBatchFixture.awaiting(): OnlineMetadataBatchAccess =
        (applier.state.value as OnlineMetadataBatchState.AwaitingAccess).access

    private fun OnlineMetadataBatchFixture.answer(granted: Boolean) {
        val access = awaiting()
        assertEquals(access.songs, applier.takeAccessRequest(access.id, access.group))
        applier.onAccessResult(access.id, access.group, granted)
    }

    @Test fun accessIsAskedForExactlyTheConfirmedFilesThatNeedItInGroups() =
        batchTest(temporary.root, accessGroupSize = 2, needsAccess = { it.id != 2L }) {
            plan(song(1), song(2), song(3), song(4), song(11, folder = "Two"), song(12, folder = "Two"))
            selectTitles(1, 2, 3, 11, 12)
            val review = review()
            assertEquals(listOf(true, false, true, true, true), review.items.map { it.needsAccess })
            assertSame("Reviewing asks for nothing", OnlineMetadataBatchState.Idle, applier.state.value)
            confirm(review)
            assertEquals(listOf(1L, 3L), awaiting().songs.map { it.id })
            assertEquals(0 to 2, awaiting().group to awaiting().groups)
            answer(granted = true)
            assertEquals("One answer is not enough", 0, commits.get())
            assertEquals(listOf(11L, 12L), awaiting().songs.map { it.id })
            answer(granted = false)
            val report = report()
            assertEquals(
                "Only the declined ones are left out",
                mapOf(1 to WRITTEN, 2 to WRITTEN, 3 to WRITTEN, 11 to PERMISSION_DENIED, 12 to PERMISSION_DENIED), outcomes(report)
            )
            assertNull(report.stop)
            assertUntouched(4, 11, 12)
            assertEquals(listOf(listOf(1, 2, 3)), scanned.toList())
        }

    @Test fun nothingBeginsWhenEveryFileIsDeclined() = batchTest(temporary.root, needsAccess = { true }) {
        plan(song(1), song(2))
        selectTitles(1, 2)
        confirm(review())
        answer(granted = false)
        val report = report()
        assertEquals(mapOf(1 to PERMISSION_DENIED, 2 to PERMISSION_DENIED), outcomes(report))
        assertEquals(nothingToPublish, report.publication)
        assertTrue("There was no batch to interrupt", marks.log.isEmpty())
        assertUntouched(1, 2)
    }

    @Test fun onlyTheAnswerToTheOpenRequestCountsAndOnlyOnce() = batchTest(temporary.root, accessGroupSize = 1, needsAccess = { true }) {
        plan(song(1), song(2))
        selectTitles(1, 2)
        applier.onAccessResult("batch-1", 0, granted = true)
        assertSame("Access alone starts nothing", OnlineMetadataBatchState.Idle, applier.state.value)
        val id = confirm(review())
        applier.onAccessResult(id, 0, granted = true)
        assertEquals("Nobody was asked yet", 0, awaiting().group)
        assertNull("Of another process", applier.takeAccessRequest("batch-0", 0))
        assertNull("Not yet", applier.takeAccessRequest(id, 1))
        assertEquals(1, applier.takeAccessRequest(id, 0)?.size)
        assertNull("Handed out once, however often the screen is made", applier.takeAccessRequest(id, 0))
        assertTrue((applier.state.value as OnlineMetadataBatchState.AwaitingAccess).wasRequested)
        applier.onAccessResult("batch-0", 0, granted = true)
        applier.onAccessResult(id, 1, granted = true)
        assertEquals(0, awaiting().group)
        applier.onAccessResult(id, 0, granted = true)
        applier.onAccessResult(id, 0, granted = true)
        assertEquals("The second answer is not one to the next request", 1, awaiting().group)
        assertUntouched(1, 2)
        answer(granted = true)
        assertEquals(mapOf(1 to WRITTEN, 2 to WRITTEN), outcomes(report()))
        applier.onAccessResult(id, 1, granted = true)
        assertEquals(2, commits.get())
    }

    /** Access that is granted after [change] begins nothing. */
    private fun assertNotBegun(stop: OnlineMetadataBatchStop, change: suspend OnlineMetadataBatchFixture.() -> Unit) =
        batchTest(temporary.root, needsAccess = { true }) {
            plan(song(1), song(2), song(3))
            selectTitles(1, 2)
            val id = confirm(review())
            applier.takeAccessRequest(id, 0)
            change()
            applier.onAccessResult(id, 0, granted = true)
            val report = report()
            assertEquals(mapOf(1 to NOT_PROCESSED, 2 to NOT_PROCESSED), outcomes(report))
            assertEquals(stop, report.stop)
            assertUntouched(1, 2, 3)
            assertTrue(marks.log.isEmpty() && scanned.isEmpty())
        }

    @Test fun accessForAnOutdatedConfirmationBeginsNothing() =
        assertNotBegun(OnlineMetadataBatchStop.STALE_REVIEW) { selectTitles(3) }

    @Test fun accessAfterTheSessionEndedBeginsNothing() = assertNotBegun(OnlineMetadataBatchStop.STALE_REVIEW) { discovery.close() }

    @Test fun accessAfterARevocationBeginsNothing() = assertNotBegun(OnlineMetadataBatchStop.NOT_AUTHORIZED) {
        setAccess(false)
        setAccess(true)
    }

    @Test fun accessAfterStoppingBeginsNothing() = assertNotBegun(OnlineMetadataBatchStop.CANCELLED) { applier.stop() }

    @Test fun accessForAConfirmationThatAnotherReviewSupersededBeginsNothing() =
        assertNotBegun(OnlineMetadataBatchStop.STALE_REVIEW) { review() }

    @Test fun aBatchThatHasNotBegunIsGivenUpWithTheInterface() = assertNotBegun(OnlineMetadataBatchStop.CANCELLED) {
        screen.cancel()
        env.eventually { applier.state.value is OnlineMetadataBatchState.Ended }
    }

    // --- Without the interface, and without the process -----------------------------------------------------------------------

    @Test fun aBatchThatBeganGoesOnWithoutTheInterfaceAndKeepsItsResults() = batchTest(temporary.root) {
        plan(song(1), song(2), song(3))
        selectTitles(1, 2, 3)
        afterCommit = {
            if (numberOf(it) == 1) {
                screen.cancel()
                shown.isOpen = false
                waitFor { discovery.state.value.sessionId == null }
            }
        }
        val report = apply()
        assertEquals(mapOf(1 to WRITTEN, 2 to WRITTEN, 3 to WRITTEN), outcomes(report))
        assertEquals(published, report.publication)
        assertEquals("The stored library is brought up to date instead", 1, storedRefreshes.get())
        assertTrue(refreshed.isEmpty())
        assertEquals(listOf(listOf(1, 2, 3)), scanned.toList())
        assertSame("For the next interface", report, (applier.state.value as OnlineMetadataBatchState.Ended).report)
    }

    @Test fun aBatchIsMarkedFromBeforeItsFirstWriteUntilItWasPublished() = batchTest(temporary.root) {
        plan(song(1), song(2))
        selectTitles(1, 2)
        val marked = CopyOnWriteArrayList<String?>()
        beforeCommit = { marked += marks.active }
        whileRefreshing = { marked += marks.active }
        apply()
        env.eventually { marks.active == null }
        assertEquals(List(3) { "batch-1" }, marked.toList())
        assertEquals(listOf("mark batch-1", "clear batch-1"), marks.log.toList())
    }

    @Test fun nothingIsBegunAgainForABatchOfAnEarlierProcess() = batchTest(temporary.root) {
        marks.active = "batch-0"
        plan(song(1))
        selectTitles(1)
        // A screen that was restored may still have the answer to a request of that process.
        assertNull(applier.takeAccessRequest("batch-0", 0))
        applier.onAccessResult("batch-0", 0, granted = true)
        assertSame(OnlineMetadataBatchState.Idle, applier.state.value)
        assertUntouched(1)
        assertEquals("Left for whoever tells the user of it", "batch-0", marks.active)
        assertTrue(marks.log.isEmpty())
    }

    @Test fun aBatchWhoseMarkCannotBeSetWritesNothing() = batchTest(temporary.root) {
        plan(song(1))
        selectTitles(1)
        marks.refuses = true
        val report = apply()
        assertEquals(mapOf(1 to NOT_PROCESSED), outcomes(report))
        assertEquals(OnlineMetadataBatchStop.FAILED, report.stop)
        assertUntouched(1)
    }

    // --- Publication -----------------------------------------------------------------------------------------------------------

    @Test fun aFailedRefreshIsRetriedWithoutWritingAgain() = batchTest(temporary.root) {
        plan(song(1), song(2), song(3))
        selectTitles(1, 2, 3)
        failWrites { numberOf(it) == 3 }
        whileRefreshing = { error("Synthetic") }
        val report = apply()
        assertEquals("What was written is not a failure", mapOf(1 to WRITTEN, 2 to WRITTEN, 3 to RECOVERY_REQUIRED), outcomes(report))
        assertEquals(OnlineMetadataBatchPublication(BatchPostWriteStageStatus.SUCCESS, BatchPostWriteStageStatus.FAILED), report.publication)
        assertTrue(report.publication.isIncomplete)
        val written = commits.get()
        val bytes = listOf(1, 2).map { File(songOf(it).filePath).readBytes().toList() }

        val refresh = CompletableDeferred<Unit>()
        whileRefreshing = { refresh.await() }
        assertTrue(applier.retryLibraryRefresh())
        assertFalse("One at a time", applier.retryLibraryRefresh())
        applier.dismissOutcome()
        assertTrue("Not while it is retried", (applier.state.value as OnlineMetadataBatchState.Ended).isRefreshing)
        refresh.complete(Unit)

        val retried = report()
        assertEquals(published, retried.publication)
        assertEquals(outcomes(report), outcomes(retried))
        assertEquals("Only the settled files, each time", List(2) { listOf(1, 2) }, scanned.toList())
        assertEquals("No file was written for it", written, commits.get())
        assertEquals(bytes, listOf(1, 2).map { File(songOf(it).filePath).readBytes().toList() })
        assertFalse("There is nothing left to retry", applier.retryLibraryRefresh())
        assertEquals("Timed once", 1, timed.size)
    }

    @Test fun aFailedScanDoesNotKeepTheLibraryFromFollowing() = batchTest(temporary.root) {
        plan(song(1))
        selectTitles(1)
        whileScanning = { error("Synthetic") }
        val report = apply()
        assertEquals(mapOf(1 to WRITTEN), outcomes(report))
        assertEquals(OnlineMetadataBatchPublication(BatchPostWriteStageStatus.FAILED, BatchPostWriteStageStatus.SUCCESS), report.publication)
        assertEquals(listOf(listOf(1)), refreshed.toList())
    }

    // --- Synthetic values ------------------------------------------------------------------------------------------------------------

    private fun synthetic() = batchSource(OnlineMetadataFeatureAvailability.SYNTHETIC_SOURCE_ID)

    @Test fun syntheticValuesNeedTheirOwnAcknowledgement() = batchTest(temporary.root, synthetic(), allowsSynthetic = true) {
        plan(song(1), song(2))
        selectTitles(1, 2)
        val review = review()
        val required = setOf(OnlineMetadataBatchAcknowledgement.WRITES_SYNTHETIC_DATA)
        assertEquals(required, review.required)
        assertEquals(OnlineMetadataBatchConfirmation.AcknowledgementRequired(required), applier.confirm(review))
        assertUntouched(1, 2)
        confirm(review)
        assertEquals(mapOf(1 to WRITTEN, 2 to WRITTEN), outcomes(report()))
    }

    @Test fun otherBuildsNeverWriteSyntheticValues() = batchTest(temporary.root, synthetic(), allowsSynthetic = false) {
        plan(song(1))
        selectTitles(1)
        assertEquals(OnlineMetadataBatchProblem.SOURCE_NOT_AVAILABLE, problem())
        // Nor when a review reaches the backend in some other way.
        val selection = selector.current()
        val forged = OnlineMetadataBatchReview(
            selection, selection.written.map { OnlineMetadataBatchItem(it, songOf(1), needsAccess = false) },
            requireNotNull(selector.authorizationOf(selection)), selector
        )
        assertEquals(songOf(1).membershipKey(), forged.items.single().key)
        assertEquals(
            refused(OnlineMetadataBatchProblem.SOURCE_NOT_AVAILABLE),
            applier.confirm(forged, OnlineMetadataBatchAcknowledgement.entries.toSet())
        )
        assertUntouched(1)
    }
}
