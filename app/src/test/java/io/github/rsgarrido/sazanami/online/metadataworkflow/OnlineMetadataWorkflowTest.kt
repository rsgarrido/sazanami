package io.github.rsgarrido.sazanami.online.metadataworkflow

import io.github.rsgarrido.sazanami.data.PlaybackFileUsage
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.metadata.FakeOnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.recordingId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.releaseId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataAcknowledgement
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationOutcome
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationProblem
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import java.io.IOException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** From the search to what became of the file, as the interface goes through it. */
class OnlineMetadataWorkflowTest {
    @get:Rule val folder = TemporaryFolder()

    private val source = FakeOnlineMetadataSource()

    private fun workflowTest(asksForAccess: Boolean = false, block: suspend OnlineMetadataWorkflowFixture.() -> Unit) =
        metadataWorkflowTest(folder, source, asksForAccess, block = block)

    private fun notApplied(problem: OnlineMetadataApplicationProblem) = OnlineMetadataApplicationOutcome.NotApplied(problem)
    private fun finished(result: ReviewedTextWriteResult) = OnlineMetadataApplicationOutcome.Finished(result, libraryRefreshed = true)
    private val written = finished(ReviewedTextWriteResult.WRITTEN)

    // --- Search and selection ------------------------------------------------------------------------

    @Test fun everyRequestAndEveryChoiceIsTheUsers() {
        source.search = { _, _ -> OnlineMetadataFixtures.recordings(1) }
        source.browse = { _, _ -> OnlineMetadataFixtures.releases(1) }
        workflowTest {
            open()
            delay(50)
            assertTrue("Opening sends nothing", source.calls.isEmpty())
            assertFalse(state!!.canReview)
            host.search("Title", "Artist", null)
            val found = until { it.session.recordings is OnlineMetadataStep.Done }
            delay(50)
            assertNull("The only recording is not chosen", state!!.session.selectedRecording)
            assertEquals(OnlineMetadataStep.Idle, found.session.releases)
            host.selectRecording(recordingId(1))
            until { it.session.releases is OnlineMetadataStep.Done }
            delay(50)
            assertNull("Nor is the only release", state!!.session.selectedRelease)
            host.selectRelease(releaseId(1))
            until { it.session.tracks is OnlineMetadataStep.Done }
            delay(50)
            assertNull("Nor the only place on it", state!!.session.selectedTrack)
            host.selectTrack(OnlineMetadataFixtures.trackId(1))
            until { it.comparison != null }
            assertTrue("No field is selected", comparison.selected.isEmpty())
            assertFalse(state!!.canReview)
            host.review()
            assertEquals(OnlineMetadataWriteStatus.Idle, state!!.write)
            assertEquals(listOf("search 0", "releases 0", "tracks"), source.calls.toList())
        }
    }

    @Test fun returningToWhatWasFoundAsksForNothingAgain() = workflowTest {
        compare()
        val requests = source.calls.size
        host.selectRelease(releaseId(1))
        until { it.session.selectedTrack == null && it.session.tracks is OnlineMetadataStep.Done }
        host.selectRecording(recordingId(1))
        until { it.session.selectedRelease == null && it.session.releases is OnlineMetadataStep.Done }
        assertEquals(requests, source.calls.size)
        host.selectRecording(recordingId(2))
        until { it.session.selectedRecording?.candidate?.recording?.id == recordingId(2) && it.session.releases is OnlineMetadataStep.Done }
        assertEquals("Another one is looked up", requests + 1, source.calls.size)
    }

    // --- Decision ----------------------------------------------------------------------------------------

    @Test fun onlyWhatWasAcceptedAndConfirmedIsWritten() = workflowTest {
        compare()
        select(ReviewedMetadataField.TITLE, ReviewedMetadataField.TRACK_NUMBER)
        val confirming = review()
        val review = confirming.review
        assertEquals(setOf(OnlineMetadataAcknowledgement.REPLACES_SEVERAL_VALUES), review.required)
        assertTrue("Nothing is accepted beforehand", confirming.accepted.isEmpty())
        assertFalse(confirming.canConfirm)
        host.confirm(review)
        delay(50)
        assertTrue("Not without what it requires", state!!.write is OnlineMetadataWriteStatus.Confirming)
        assertUntouched()

        confirm(review)
        val ended = untilEnded()
        assertEquals(written, ended.outcome)
        assertFalse("The comparison is of the file as it was", ended.canGoBack)
        assertEquals(listOf("Track title"), read().valuesOf(ReviewedMetadataField.TITLE))
        assertEquals(listOf("1"), read().valuesOf(ReviewedMetadataField.TRACK_NUMBER))
        assertEquals("Not selected", listOf("Old artist"), read().valuesOf(ReviewedMetadataField.ARTIST))
        assertEquals(listOf(listOf(song) to false), published.toList())
        env.eventually { settled.toList() == listOf(song) }
        host.requestClose()
        untilClosed()
        assertTrue("Seen already", unseen.isEmpty())
    }

    @Test fun nothingChangesUnderADecisionAndDecliningItKeepsTheSelection() = workflowTest {
        val review = reviewedTitle()
        val calls = source.calls.size
        host.acknowledge(review, OnlineMetadataAcknowledgement.REPLACES_SEVERAL_VALUES, true)
        until { (it.write as? OnlineMetadataWriteStatus.Confirming)?.canConfirm == true }
        host.setSelected(proposal(ReviewedMetadataField.ARTIST), true)
        host.clearTrack()
        host.search("Another", "Artist", null)
        delay(50)
        assertSame(review.comparison, comparison)
        assertEquals(calls, source.calls.size)

        host.dismissReview(review)
        until { it.write == OnlineMetadataWriteStatus.Idle }
        assertEquals(listOf(ReviewedMetadataField.TITLE), comparison.selected.map { it.field })
        host.confirm(review)
        delay(50)
        assertEquals("A declined review is not confirmed", OnlineMetadataWriteStatus.Idle, state!!.write)
        assertTrue("What was accepted belonged to the other review", review().accepted.isEmpty())
        assertUntouched()
    }

    @Test fun selectingSeveralFieldsIsNoDecisionToWriteThem() = workflowTest {
        compare()
        assertTrue("Nothing is selected on entering", comparison.selected.isEmpty())
        host.selectFields(OnlineMetadataSelectionShortcut.ALL_AVAILABLE)
        until { it.comparison?.selected?.isNotEmpty() == true }
        val fields = comparison.selected.map { it.field }
        assertTrue(ReviewedMetadataField.TITLE in fields && ReviewedMetadataField.ALBUM in fields)
        assertFalse("Two dates", ReviewedMetadataField.DATE in fields)
        val confirming = review()
        assertTrue(confirming.accepted.isEmpty() && !confirming.canConfirm)
        assertTrue(OnlineMetadataAcknowledgement.REPLACES_SEVERAL_VALUES in confirming.review.required)

        host.selectFields(OnlineMetadataSelectionShortcut.NONE)
        delay(50)
        assertSame("Not under a decision", confirming.review.comparison, comparison)
        host.dismissReview(confirming.review)
        until { it.write == OnlineMetadataWriteStatus.Idle }
        host.selectFields(OnlineMetadataSelectionShortcut.NONE)
        until { it.comparison?.selected?.isEmpty() == true }
        assertFalse(state!!.canReview)
        confirm(confirming.review)
        delay(50)
        assertUntouched()
    }

    @Test fun confirmingTwiceWritesOnce() = workflowTest(asksForAccess = true) {
        val review = reviewedTitle()
        confirm(review)
        host.confirm(review)
        val request = untilAsked()
        assertSame(song, host.takeAccessRequest(request))
        assertNull("Asked once, also by a recreated screen", host.takeAccessRequest(request))
        host.confirm(review)
        host.onAccessResult(request, granted = true)
        host.onAccessResult(request, granted = true)
        assertEquals(written, untilEnded().outcome)
        assertEquals(1, published.size)
    }

    // --- Access to the file ---------------------------------------------------------------------------------

    @Test fun onlyTheAnswerToItsOwnRequestCounts() = workflowTest(asksForAccess = true) {
        val review = reviewedTitle()
        confirm(review)
        val request = untilAsked()
        // As from a screen that an earlier process or ViewModel had: its identifier may well be the same.
        val another = "another-process/" + request.substringAfter('/')
        assertNull(host.takeAccessRequest(another))
        host.takeAccessRequest(request)
        host.onAccessResult(another, granted = true)
        delay(50)
        assertUntouched()
        host.onAccessResult(request, granted = false)
        val declined = untilEnded()
        assertEquals(notApplied(OnlineMetadataApplicationProblem.PERMISSION_DECLINED), declined.outcome)
        assertTrue(declined.canGoBack)
        host.onAccessResult(request, granted = true)
        host.goBack()
        until { it.write == OnlineMetadataWriteStatus.Idle && it.canReview }
        assertUntouched()

        val again = review()
        confirm(again.review)
        val second = untilAsked()
        host.takeAccessRequest(second)
        host.onAccessRequestFailed(second)
        assertEquals(notApplied(OnlineMetadataApplicationProblem.PERMISSION_REQUEST_FAILED), untilEnded().outcome)
        assertUntouched()
    }

    @Test fun waitingForAccessCanBeGivenUp() = workflowTest(asksForAccess = true) {
        confirm(reviewedTitle())
        val request = untilAsked()
        host.takeAccessRequest(request)
        host.cancelWrite()
        assertEquals(notApplied(OnlineMetadataApplicationProblem.CANCELLED), untilEnded().outcome)
        host.onAccessResult(request, granted = true)
        delay(50)
        assertUntouched()
    }

    // --- Outcomes -------------------------------------------------------------------------------------------

    @Test fun aFileThatChangedIsNotWrittenAndNeedsAnotherComparison() = workflowTest {
        val review = reviewedTitle()
        val content = String(file.readBytes(), Charsets.ISO_8859_1).replace("Older title", "Other title").toByteArray(Charsets.ISO_8859_1)
        file.writeBytes(content)
        confirm(review)
        val ended = untilEnded()
        assertTrue(
            "${ended.outcome}",
            ended.outcome == notApplied(OnlineMetadataApplicationProblem.TRACK_CHANGED) ||
                ended.outcome == finished(ReviewedTextWriteResult.FILE_CHANGED)
        )
        assertFalse(ended.canGoBack)
        assertArrayEquals(content, file.readBytes())
        assertTrue(published.isEmpty())
    }

    @Test fun aFileThatPlaysIsLeftAloneAndNothingIsTriedAgainByItself() = workflowTest {
        val review = reviewedTitle()
        playback.acquire(PlaybackFileUsage.keys(null, file)).use {
            confirm(review)
            val ended = untilEnded()
            assertEquals(finished(ReviewedTextWriteResult.PLAYBACK_CONFLICT), ended.outcome)
            assertTrue(ended.canGoBack)
        }
        delay(50)
        assertUntouched()
        host.goBack()
        until { it.canReview }
        confirm(review().review)
        assertEquals(written, untilEnded().outcome)
    }

    @Test fun aRestoredFileAndOneThatNeedsRecoveryAreReportedAsSuch() = workflowTest {
        afterCommit = { throw IOException("Synthetic") }
        confirm(reviewedTitle())
        assertEquals(finished(ReviewedTextWriteResult.RESTORED), untilEnded().outcome)
        assertArrayEquals(original, file.readBytes())
        env.eventually { settled.toList() == listOf(song) }

        beforeRestore = { throw IOException("Synthetic") }
        confirm(reviewedTitle())
        assertEquals(finished(ReviewedTextWriteResult.RECOVERY_REQUIRED), untilEnded().outcome)
        assertEquals("Offered for recovery", emptyList<Song>() to true, published.last())
        delay(50)
        assertEquals("The editor is not given a file that is not settled", 1, settled.size)
    }

    @Test fun theEditorIsToldTheResultOfEveryConfirmedWrite() = workflowTest(asksForAccess = true) {
        val declined = reviewedTitle()
        host.dismissReview(declined)
        until { it.write == OnlineMetadataWriteStatus.Idle }
        delay(50)
        assertTrue("Nothing was confirmed", ended.isEmpty())

        confirm(review().review)
        host.takeAccessRequest(untilAsked())
        host.cancelWrite()
        untilEnded()
        env.eventually { ended.toList() == listOf(song to null) }

        host.goBack()
        until { it.canReview }
        afterCommit = { throw IOException("Synthetic") }
        confirm(review().review)
        untilAsked().let { host.takeAccessRequest(it); host.onAccessResult(it, granted = true) }
        untilEnded()
        env.eventually { ended.last() == song to ReviewedTextWriteResult.RESTORED }

        afterCommit = {}
        confirm(reviewedTitle())
        untilAsked().let { host.takeAccessRequest(it); host.onAccessResult(it, granted = true) }
        assertEquals(written, untilEnded().outcome)
        env.eventually { ended.last() == song to ReviewedTextWriteResult.WRITTEN }
        assertEquals("Each once", 3, ended.size)
    }

    // --- Without the screen -----------------------------------------------------------------------------------

    /** Whatever [interrupt] does once the file was written, its outcome is published and told. */
    private fun assertTold(interrupt: OnlineMetadataWorkflowFixture.() -> Unit, then: suspend OnlineMetadataWorkflowFixture.() -> Unit = {}) =
        workflowTest {
            val review = reviewedTitle()
            afterCommit = { interrupt() }
            confirm(review)
            env.eventually { unseen.isNotEmpty() }
            val told = unseen.single()
            assertEquals(written, told.outcome)
            assertEquals(song.title, told.songTitle)
            assertFalse("No title in logs", song.title in told.toString())
            assertEquals(listOf(listOf(song) to false), published.toList())
            env.eventually { settled.toList() == listOf(song) }
            assertEquals(listOf("Track title"), read().valuesOf(ReviewedMetadataField.TITLE))
            then()
        }

    @Test fun aWriteIsToldAlsoWhenOnlineAccessEndedMeanwhile() = assertTold({ setAccess(false) }) {
        untilClosed()
        setAccess(true)
        delay(50)
        assertNull("Turning it on again brings nothing back", state)
        host.onWriteSeen(unseen.single())
        assertTrue(unseen.isEmpty())
    }

    @Test fun aWriteIsToldAlsoWhenItsViewModelIsGone() = assertTold({ scope.cancel() })

    @Test fun aWriteIsToldAlsoWhenTheScreenIsGone() = assertTold({ host.leave() })

    @Test fun theUserStaysForTheOutcomeOfAWrite() = workflowTest {
        val review = reviewedTitle()
        whilePreparing = { host.requestClose() }
        confirm(review)
        assertEquals(written, untilEnded().outcome)
        host.leave()
        assertEquals("Shown, but perhaps not seen", written, unseen.single().outcome)
    }

    @Test fun whatWasGivenUpIsToldOnlyWhenTheUserDidNotDoIt() = workflowTest(asksForAccess = true) {
        confirm(reviewedTitle())
        host.takeAccessRequest(untilAsked())
        host.requestClose()
        untilClosed()
        delay(50)
        assertTrue(unseen.isEmpty())

        confirm(reviewedTitle())
        host.takeAccessRequest(untilAsked())
        host.leave()
        env.eventually { unseen.isNotEmpty() }
        assertEquals(notApplied(OnlineMetadataApplicationProblem.CANCELLED), unseen.single().outcome)
        assertUntouched()
    }

    @Test fun aReviewEndsWithItsAuthorization() = workflowTest {
        val review = reviewedTitle()
        setAccess(false)
        untilClosed()
        setAccess(true)
        confirm(review)
        delay(50)
        assertNull(state)
        assertTrue("Nothing had been confirmed", unseen.isEmpty())
        assertUntouched()
    }
}
