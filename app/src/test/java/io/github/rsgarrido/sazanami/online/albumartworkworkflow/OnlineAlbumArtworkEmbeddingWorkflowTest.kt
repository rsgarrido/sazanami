package io.github.rsgarrido.sazanami.online.albumartworkworkflow

import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.BACK
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.FRONT
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.albumartwork.FakeOnlineAlbumArtworkSource
import io.github.rsgarrido.sazanami.online.albumartworkembedding.FakeFrontArtworkFiles
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_BACK
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_FRONT
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingAcknowledgement.SIDE_NOT_REPORTED
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingAcknowledgement.SYNTHETIC_BECOMES_PART_OF_FILES
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingProblem
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkPreviewStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSearchController
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.AlbumArtworkWorkflowFixture.Companion.BACK_IMAGE
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.AlbumArtworkWorkflowFixture.Companion.FRONT_IMAGE
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.AlbumArtworkWorkflowFixture.Companion.SONGS
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Embedding the shown image in the album's music files, as the interface drives it, beside saving it. */
class OnlineAlbumArtworkEmbeddingWorkflowTest {
    @get:Rule val folder = TemporaryFolder()

    private fun workflowTest(block: suspend AlbumArtworkWorkflowFixture.(FakeOnlineAlbumArtworkSource) -> Unit) {
        val source = AlbumArtworkWorkflowFixture.scriptedSource()
        albumArtworkWorkflowTest(folder.root, source) { block(source) }
    }

    private val first = SONGS[0].membershipKey()
    private val second = SONGS[1].membershipKey()

    private suspend fun AlbumArtworkWorkflowFixture.reviewEmbedding(): OnlineAlbumArtworkEmbedStatus.Confirming {
        host.reviewEmbedding()
        return until { it.embed is OnlineAlbumArtworkEmbedStatus.Confirming }.embed as OnlineAlbumArtworkEmbedStatus.Confirming
    }

    /** Accepts everything the current choice asks for and confirms it. */
    private fun AlbumArtworkWorkflowFixture.acceptAndConfirm(confirming: OnlineAlbumArtworkEmbedStatus.Confirming): OnlineAlbumArtworkFileAccess {
        val review = confirming.review
        (current?.embed as OnlineAlbumArtworkEmbedStatus.Confirming).required.forEach { host.acknowledgeEmbedding(review, it, true) }
        val access = host.confirmEmbedding(review)
        assertNotNull("Everything was accepted", access)
        return access!!
    }

    private suspend fun AlbumArtworkWorkflowFixture.finished(): OnlineAlbumArtworkEmbedStatus =
        until { it.embed is OnlineAlbumArtworkEmbedStatus.Finished || it.embed is OnlineAlbumArtworkEmbedStatus.NotEmbedded }.embed

    private fun OnlineAlbumArtworkEmbedStatus.results() =
        (this as OnlineAlbumArtworkEmbedStatus.Finished).outcome.results.map { it.result }

    @Test fun embeddingChangesTheChosenFilesAndNoSavedArtwork() = workflowTest { source ->
        val saved = given(FRONT, "manual-front.image")
        list(FRONT)
        assertTrue(show(FRONT_IMAGE).canReviewEmbedding)
        val confirming = reviewEmbedding()
        assertEquals("Every file that can be changed is suggested", setOf(first, second), confirming.chosen)
        assertFalse(confirming.canConfirm)

        host.chooseTracks(confirming.review, setOf(second, "unknown"))
        assertEquals(setOf(second), (current?.embed as OnlineAlbumArtworkEmbedStatus.Confirming).chosen)
        val access = acceptAndConfirm(confirming)
        assertEquals("Only the chosen files are asked for", listOf(SONGS[1]), access.songs)
        assertTrue("Nothing is written before access is granted", files.asked.isEmpty())
        assertTrue(current?.embed is OnlineAlbumArtworkEmbedStatus.AwaitingAccess)

        host.onFileAccess(access.id, granted = true)
        assertEquals(listOf(FrontArtworkEmbedResult.WRITTEN), finished().results())
        assertEquals(listOf(SONGS[1].id), files.committed.map { it.first })
        assertEquals("Saved artwork is as it was", listOf(saved), repository.getAll())
        assertTrue(assets.imported.isEmpty() && assets.deleted.isEmpty())
        assertEquals(OnlineAlbumArtworkSaveStatus.Idle, current?.save)
        assertEquals(1, source.staged.size)
        env.eventually { env.manager.staging().stagedCount == 0 }
    }

    @Test fun savingChangesNoMusicFile() = workflowTest {
        list(FRONT)
        show(FRONT_IMAGE)
        assertEquals(OnlineAlbumArtworkSaveStatus.Saved(FRONT), acceptAndConfirm(review()))
        assertTrue(files.asked.isEmpty())
        assertEquals(OnlineAlbumArtworkEmbedStatus.Idle, current?.embed)
        // The preview was used up by saving it.
        assertFalse(current!!.canReviewEmbedding)
        host.reviewEmbedding()
        assertEquals(OnlineAlbumArtworkEmbedStatus.Idle, current?.embed)
    }

    @Test fun aBackCoverIsEmbeddedAsTheSideThatWasSearchedFor() = workflowTest {
        val saved = given(BACK, "manual-back.image")
        list(BACK)
        assertTrue(show(BACK_IMAGE).canReviewEmbedding)
        val confirming = reviewEmbedding()
        assertEquals(BACK, confirming.review.side)
        assertEquals(setOf(SYNTHETIC_BECOMES_PART_OF_FILES), confirming.required)
        host.onFileAccess(acceptAndConfirm(confirming).id, granted = true)
        assertEquals(List(2) { FrontArtworkEmbedResult.WRITTEN }, finished().results())
        assertEquals(List(2) { BACK }, files.sides.toList())
        assertEquals("Saved artwork is as it was", listOf(saved), repository.getAll())
        assertTrue(assets.imported.isEmpty() && assets.deleted.isEmpty())
    }

    @Test fun replacingMoreBackCoversIsAskedAgain() = workflowTest {
        SONGS.forEach { files.inspections[it.id] = FakeFrontArtworkFiles.writable(hasFrontCover = true, hasBackCover = true) }
        list(BACK)
        show(FRONT_IMAGE)
        val review = reviewEmbedding().review
        fun confirming() = current?.embed as OnlineAlbumArtworkEmbedStatus.Confirming
        val all = setOf(REPLACES_EMBEDDED_BACK, SIDE_NOT_REPORTED, SYNTHETIC_BECOMES_PART_OF_FILES)
        assertEquals(all, confirming().required)
        host.chooseTracks(review, setOf(first))
        all.forEach { host.acknowledgeEmbedding(review, it, true) }
        assertTrue(confirming().canConfirm)
        host.chooseTracks(review, setOf(first, second))
        assertEquals(all - REPLACES_EMBEDDED_BACK, confirming().accepted)
        assertNull(host.confirmEmbedding(review))
        assertTrue(files.asked.isEmpty())
    }

    @Test fun backCoverResultsOutliveARevocation() = workflowTest {
        files.whileCommitting = { revoke() }
        list(BACK)
        show(BACK_IMAGE)
        host.onFileAccess(acceptAndConfirm(reviewEmbedding()).id, granted = true)
        assertEquals(listOf(FrontArtworkEmbedResult.WRITTEN, FrontArtworkEmbedResult.CANCELLED), leftResults().status.results())
        untilClosed()
        assertEquals(0, env.manager.staging().stagedCount)
    }

    @Test fun eachPointIsAcceptedAndAWiderChoiceAsksAgain() = workflowTest {
        files.inspections[SONGS[0].id] = FakeFrontArtworkFiles.writable(hasFrontCover = true)
        files.inspections[SONGS[1].id] = FakeFrontArtworkFiles.writable(hasFrontCover = true)
        list(FRONT)
        show(BACK_IMAGE)
        val review = reviewEmbedding().review
        fun confirming() = current?.embed as OnlineAlbumArtworkEmbedStatus.Confirming
        assertEquals(setOf(REPLACES_EMBEDDED_FRONT, SIDE_NOT_REPORTED, SYNTHETIC_BECOMES_PART_OF_FILES), confirming().required)

        host.chooseTracks(review, setOf(first))
        host.acknowledgeEmbedding(review, REPLACES_EMBEDDED_FRONT, true)
        host.acknowledgeEmbedding(review, SIDE_NOT_REPORTED, true)
        assertNull("The synthetic warning is still open", host.confirmEmbedding(review))
        host.acknowledgeEmbedding(review, SYNTHETIC_BECOMES_PART_OF_FILES, true)
        assertTrue(confirming().canConfirm)

        host.chooseTracks(review, setOf(first, second))
        assertEquals("Replacing was accepted for one file only", setOf(SIDE_NOT_REPORTED, SYNTHETIC_BECOMES_PART_OF_FILES), confirming().accepted)
        assertNull(host.confirmEmbedding(review))
        host.chooseTracks(review, emptySet())
        assertFalse("Nothing chosen, nothing to confirm", confirming().canConfirm)
        assertNull(host.confirmEmbedding(review))
        assertTrue(files.asked.isEmpty())
    }

    @Test fun decliningKeepsThePictureAndForgetsWhatWasAccepted() = workflowTest {
        list(FRONT)
        show(FRONT_IMAGE)
        val review = reviewEmbedding().review
        host.acknowledgeEmbedding(review, SYNTHETIC_BECOMES_PART_OF_FILES, true)
        host.dismissEmbedding(review)
        assertEquals(OnlineAlbumArtworkEmbedStatus.Idle, current?.embed)
        assertNull(host.confirmEmbedding(review))
        assertTrue(current!!.canReview && current!!.canReviewEmbedding)
        assertTrue(reviewEmbedding().accepted.isEmpty())
    }

    @Test fun withoutAccessNothingIsWrittenAndItCanBeTriedAgain() = workflowTest { source ->
        list(FRONT)
        show(FRONT_IMAGE)
        val access = acceptAndConfirm(reviewEmbedding())
        host.onFileAccess(access.id + 1, granted = true)
        assertTrue("Another request's answer", current?.embed is OnlineAlbumArtworkEmbedStatus.AwaitingAccess)
        host.onFileAccess(access.id, granted = false)
        assertEquals(
            OnlineAlbumArtworkEmbedStatus.NotEmbedded(OnlineAlbumArtworkEmbeddingProblem.ACCESS_DENIED), current?.embed
        )
        host.onFileAccess(access.id, granted = true)
        assertTrue(files.asked.isEmpty())
        assertTrue("The preview is still here", current!!.canReviewEmbedding)

        host.onFileAccess(acceptAndConfirm(reviewEmbedding()).id, granted = true)
        assertEquals(2, finished().results().count { it == FrontArtworkEmbedResult.WRITTEN })
        assertEquals(1, source.staged.size)
    }

    @Test fun stoppingShowsWhatBecameOfEachFile() = workflowTest { source ->
        list(FRONT)
        show(FRONT_IMAGE)
        val access = acceptAndConfirm(reviewEmbedding())
        val writing = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        files.whileCommitting = {
            writing.complete(Unit)
            runBlocking { proceed.await() }
        }
        host.onFileAccess(access.id, granted = true)
        writing.await()
        assertTrue(current!!.isBusy)
        // Nothing else starts, and the picture stays, while files are changed.
        val before = source.calls.size
        host.selectArtwork(BACK_IMAGE)
        host.clearRelease()
        host.review()
        host.reviewEmbedding()
        assertEquals(before, source.calls.size)
        assertEquals(OnlineAlbumArtworkSaveStatus.Idle, current?.save)

        host.cancelEmbedding()
        assertEquals(OnlineAlbumArtworkEmbedStatus.Embedding(done = 0, total = 2, stopping = true), current?.embed)
        proceed.complete(Unit)
        val ended = finished()
        assertEquals(listOf(FrontArtworkEmbedResult.WRITTEN, FrontArtworkEmbedResult.CANCELLED), ended.results())
        assertEquals(
            OnlineAlbumArtworkEmbeddingProblem.CANCELLED, (ended as OnlineAlbumArtworkEmbedStatus.Finished).outcome.endedBy
        )
        assertFalse(current!!.isBusy)
    }

    @Test fun aUsedPreviewIsDownloadedAgainOnlyWhenAsked() = workflowTest { source ->
        list(FRONT)
        show(FRONT_IMAGE)
        host.onFileAccess(acceptAndConfirm(reviewEmbedding()).id, granted = true)
        finished()
        val used = until { it.session.selection?.preview == OnlineAlbumArtworkPreviewStatus.Claimed }
        assertFalse(used.canReview || used.canReviewEmbedding)
        assertTrue(used.canDownloadAgain)
        assertEquals(1, source.staged.size)

        host.selectArtwork(FRONT_IMAGE)
        val again = until { it.canReview }
        assertEquals("The earlier results are gone with it", OnlineAlbumArtworkEmbedStatus.Idle, again.embed)
        assertEquals(2, source.staged.size)
    }

    @Test fun anExpiredPreviewEndsItsReview() = workflowTest {
        list(FRONT)
        show(FRONT_IMAGE)
        val confirming = reviewEmbedding()
        env.clock.advance(OnlineAlbumArtworkSearchController.PREVIEW_LIFETIME_MILLIS)
        val expired = until { it.session.selection?.preview is OnlineAlbumArtworkPreviewStatus.Expired }
        assertEquals(OnlineAlbumArtworkEmbedStatus.Idle, expired.embed)
        assertNull(host.confirmEmbedding(confirming.review))
        assertTrue(files.asked.isEmpty())
    }

    @Test fun closingOrRevokingWhileAccessIsAskedForWritesNothing() {
        listOf(true, false).forEach { closes ->
            workflowTest {
                list(FRONT)
                show(FRONT_IMAGE)
                val access = acceptAndConfirm(reviewEmbedding())
                if (closes) host.close() else env.policy.setFeatureEnabled(OnlineFeature.ALBUM_ARTWORK, false)
                untilClosed()
                host.onFileAccess(access.id, granted = true)
                env.eventually { env.manager.staging().stagedCount == 0 }
                assertTrue(files.asked.isEmpty())
                assertNull("Nothing was started, so there are no results", closedEmbedding)
            }
        }
    }

    // --- Results that outlive the search ---------------------------------------------------------------

    private suspend fun AlbumArtworkWorkflowFixture.startEmbedding() {
        list(FRONT)
        show(FRONT_IMAGE)
        host.onFileAccess(acceptAndConfirm(reviewEmbedding()).id, granted = true)
    }

    private suspend fun AlbumArtworkWorkflowFixture.leftResults(): OnlineAlbumArtworkClosedEmbedding =
        host.closedEmbedding.filterNotNull().first()

    private fun AlbumArtworkWorkflowFixture.revoke() =
        runBlocking { env.policy.setFeatureEnabled(OnlineFeature.ALBUM_ARTWORK, false) }

    @Test fun revocationClosesTheSearchButTheResultOfEveryFileIsShown() {
        listOf(FrontArtworkEmbedResult.WRITTEN, FrontArtworkEmbedResult.RESTORED, FrontArtworkEmbedResult.RECOVERY_REQUIRED).forEach { settled ->
            workflowTest { source ->
                files.results[SONGS[0].id] = settled
                files.whileCommitting = { revoke() }
                startEmbedding()

                val left = leftResults()
                assertEquals(
                    "The write in progress settled and the next was never started",
                    listOf(settled, FrontArtworkEmbedResult.CANCELLED), left.status.results()
                )
                val outcome = (left.status as OnlineAlbumArtworkEmbedStatus.Finished).outcome
                assertEquals(SONGS, outcome.results.map { it.track.song })
                assertEquals(OnlineAlbumArtworkEmbeddingProblem.NOT_AUTHORIZED, outcome.endedBy)
                assertEquals(listOf(SONGS[0].id), files.asked.toList())
                assertEquals(album.descriptor.displayTitle to album.descriptor.displayArtist, left.albumTitle to left.albumArtist)

                // No way back to the search or its preview comes with them.
                untilClosed()
                assertNull(current)
                assertEquals(0, env.manager.staging().stagedCount)
                val calls = source.calls.size
                host.selectArtwork(FRONT_IMAGE)
                host.reviewEmbedding()
                assertFalse(host.open(album, FRONT))
                assertNull(current)
                assertEquals(calls, source.calls.size)

                host.dismissClosedEmbedding(left)
                assertNull("Seen once, kept nowhere", closedEmbedding)
            }
        }
    }

    @Test fun revocationDuringTheLastFileLosesNoResult() = workflowTest {
        files.whileCommitting = { if (it.id == SONGS[1].id) revoke() }
        startEmbedding()
        val left = leftResults()
        assertEquals(List(2) { FrontArtworkEmbedResult.WRITTEN }, left.status.results())
        untilClosed()
        // A later search neither hides nor discards them.
        env.policy.setFeatureEnabled(OnlineFeature.ALBUM_ARTWORK, true)
        assertTrue(host.open(album, FRONT))
        host.close()
        assertSame(left, closedEmbedding)
    }

    @Test fun revocationJustAfterTheLastFileKeepsTheResults() = workflowTest {
        startEmbedding()
        finished()
        assertNull("The search still shows them", closedEmbedding)
        revoke()
        assertEquals(List(2) { FrontArtworkEmbedResult.WRITTEN }, leftResults().status.results())
        untilClosed()
    }

    @Test fun revocationBeforeAnythingIsWrittenSaysSo() = workflowTest {
        files.whilePreparing = { revoke() }
        startEmbedding()
        assertEquals(
            OnlineAlbumArtworkEmbedStatus.NotEmbedded(OnlineAlbumArtworkEmbeddingProblem.NOT_AUTHORIZED), leftResults().status
        )
        assertTrue(files.committed.isEmpty())
        untilClosed()
    }

    @Test fun resultsTheUserClosedAreNotShownAgain() {
        listOf<AlbumArtworkWorkflowFixture.() -> Unit>({ host.close() }, { host.clearArtwork() }).forEach { leave ->
            workflowTest {
                startEmbedding()
                finished()
                leave()
                revoke()
                untilClosed()
                assertNull(closedEmbedding)
            }
        }
    }
}
