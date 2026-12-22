package io.github.rsgarrido.sazanami.online.albumartworkworkflow

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.BACK
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.FRONT
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.albumartwork.FakeOnlineAlbumArtworkSource
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAcknowledgement.REPLACES_ANOTHER_ALBUMS_ARTWORK
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAcknowledgement.REPLACES_SAVED_ARTWORK
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAcknowledgement.SIDE_NOT_REPORTED
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAssignmentProblem
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkPreviewStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSearchController
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseArtworkStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseSearchStatus
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.AlbumArtworkWorkflowFixture.Companion.BACK_IMAGE
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.AlbumArtworkWorkflowFixture.Companion.EDITION
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.AlbumArtworkWorkflowFixture.Companion.FOLDER
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.AlbumArtworkWorkflowFixture.Companion.FRONT_IMAGE
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Going from a search to saved artwork, and everything that ends a decision on the way. */
class OnlineAlbumArtworkWorkflowTest {
    @get:Rule val folder = TemporaryFolder()

    private fun workflowTest(
        source: FakeOnlineAlbumArtworkSource = AlbumArtworkWorkflowFixture.scriptedSource(),
        block: suspend AlbumArtworkWorkflowFixture.(FakeOnlineAlbumArtworkSource) -> Unit
    ) = albumArtworkWorkflowTest(folder.root, source) { block(source) }

    private suspend fun AlbumArtworkWorkflowFixture.references() = repository.getAll().associate { it.side to it.assetReference }

    private fun AlbumArtworkWorkflowFixture.nothingIsHeld() = env.manager.staging().stagedCount == 0

    // --- Steps ------------------------------------------------------------------------------------

    @Test fun nothingIsAskedForOrChosenUntilTheUserDoes() = workflowTest { source ->
        assertTrue(host.open(album, FRONT))
        val opened = until { it.session.search is OnlineReleaseSearchStatus.Idle }
        assertEquals("The library's own title is suggested", album.descriptor.displayTitle, opened.target.suggested.title)
        assertTrue(source.calls.isEmpty())

        host.search("Synthetic Tides", null)
        val found = until { it.session.search is OnlineReleaseSearchStatus.Results }
        assertNull("A single result is not chosen either", found.session.selectedRelease)
        assertEquals(listOf("search"), source.calls.toList())

        host.selectRelease(EDITION)
        val listed = until { it.session.artwork is OnlineReleaseArtworkStatus.Found }
        assertNull(listed.session.selection)
        assertTrue("Listing downloads no image", source.staged.isEmpty())
    }

    @Test fun returningToWhatIsAlreadyHereAsksForNothingAgain() = workflowTest { source ->
        list(FRONT)
        val shown = show(FRONT_IMAGE)
        host.selectArtwork(FRONT_IMAGE)
        assertEquals(shown.image, current?.image)
        // Choosing the same release returns to its artwork.
        host.selectRelease(EDITION)
        until { it.session.selection == null }
        assertTrue(current?.session?.artwork is OnlineReleaseArtworkStatus.Found)
        assertEquals(1, source.listed.size)
        assertEquals(1, source.staged.size)
        env.eventually { nothingIsHeld() }
    }

    @Test fun aCancelledSearchCanBeStartedAgain() {
        val source = AlbumArtworkWorkflowFixture.scriptedSource()
        val answer = source.search
        source.search = { awaitCancellation() }
        workflowTest(source) {
            host.open(album, FRONT)
            host.search("Synthetic Tides", null)
            until { it.session.search is OnlineReleaseSearchStatus.Searching }
            host.cancelSearch()
            until { it.session.search is OnlineReleaseSearchStatus.Cancelled }
            source.search = answer
            host.search("Synthetic Tides", null)
            until { it.session.search is OnlineReleaseSearchStatus.Results }
        }
    }

    // --- Saving -----------------------------------------------------------------------------------

    @Test fun aFrontIsSavedOnceItIsReviewedAndConfirmed() = workflowTest {
        list(FRONT)
        assertTrue(show(FRONT_IMAGE).canReview)
        val confirming = review()
        assertTrue("Nothing is replaced and the side matches", confirming.review.required.isEmpty())
        assertTrue("Reviewing saves nothing", repository.getAll().isEmpty())

        assertEquals(OnlineAlbumArtworkSaveStatus.Saved(FRONT), acceptAndConfirm(confirming))
        val saved = repository.getAll().single()
        assertEquals(FRONT, saved.side)
        assertEquals(EDITION.value, saved.provenance?.musicBrainzReleaseId)
        assertEquals(FRONT_IMAGE.value, saved.provenance?.imageId)
        assertTrue("The saved picture stays on screen", current?.image is OnlineAlbumArtworkImageStatus.Shown)
        env.eventually { nothingIsHeld() }
    }

    @Test fun aBackIsSavedWithoutTouchingTheFront() = workflowTest {
        given(FRONT, "manual-front.image")
        list(BACK)
        show(BACK_IMAGE)
        assertEquals(OnlineAlbumArtworkSaveStatus.Saved(BACK), acceptAndConfirm(review()))
        assertEquals(setOf(FRONT, BACK), references().keys)
        assertEquals("manual-front.image", references()[FRONT])
    }

    @Test fun replacingAndAnotherSideAreEachAcceptedExplicitly() = workflowTest {
        given(FRONT, "manual-front.image")
        list(FRONT)
        show(BACK_IMAGE)
        val confirming = review()
        val review = confirming.review
        assertEquals(setOf(REPLACES_SAVED_ARTWORK, SIDE_NOT_REPORTED), review.required)

        host.confirm(review)
        host.acknowledge(review, REPLACES_SAVED_ARTWORK, true)
        host.confirm(review)
        val partly = current?.save as OnlineAlbumArtworkSaveStatus.Confirming
        assertFalse(partly.canConfirm)
        assertEquals(mapOf(FRONT to "manual-front.image"), references())

        // Declining forgets what was accepted.
        host.dismissReview(review)
        assertEquals(OnlineAlbumArtworkSaveStatus.Idle, current?.save)
        val again = review()
        assertTrue(again.accepted.isEmpty())
        assertEquals(OnlineAlbumArtworkSaveStatus.Saved(FRONT), acceptAndConfirm(again))
        assertFalse(references()[FRONT] == "manual-front.image")
    }

    @Test fun anotherAlbumsDormantArtworkIsNamedAndKeptUntilAccepted() = workflowTest {
        val earlier = identityOf(listOf(song(31, FOLDER, album = "Earlier Album", artist = "Someone Else", title = "Other")))
        given(FRONT, "dormant-front.image", earlier)
        list(FRONT)
        show(FRONT_IMAGE)
        val confirming = review()
        assertEquals(setOf(REPLACES_ANOTHER_ALBUMS_ARTWORK), confirming.review.required)
        assertEquals("Earlier Album", confirming.review.occupant?.previousTitle)
        host.confirm(confirming.review)
        assertEquals(mapOf(FRONT to "dormant-front.image"), references())
        assertEquals(OnlineAlbumArtworkSaveStatus.Saved(FRONT), acceptAndConfirm(confirming))
    }

    @Test fun aConfirmationSavesOnceAndNothingElseStartsMeanwhile() = workflowTest { source ->
        list(FRONT)
        show(FRONT_IMAGE)
        val review = review().review
        val entered = CompletableDeferred<Unit>()
        val proceed = CountDownLatch(1)
        assets.duringImport = {
            entered.complete(Unit)
            check(proceed.await(10, TimeUnit.SECONDS)) { "The import was never released" }
        }
        host.confirm(review)
        host.confirm(review)
        entered.await()
        val before = source.calls.size
        host.search("Something else", null)
        host.selectArtwork(BACK_IMAGE)
        host.clearRelease()
        host.review()
        assertTrue(current?.isSaving == true)
        proceed.countDown()
        assertEquals(OnlineAlbumArtworkSaveStatus.Saved(FRONT), settled())
        host.confirm(review)
        assertEquals(before, source.calls.size)
        assertEquals(1, assets.imported.size)
    }

    // --- What ends a decision ------------------------------------------------------------------------

    @Test fun anImageThatCannotBeDisplayedCannotBeSaved() = workflowTest {
        decodes = false
        list(FRONT)
        host.selectArtwork(FRONT_IMAGE)
        val shown = until { it.image is OnlineAlbumArtworkImageStatus.Unreadable }
        assertFalse(shown.canReview)
        host.review()
        assertEquals(OnlineAlbumArtworkSaveStatus.Idle, current?.save)
        // Another one can still be chosen.
        decodes = true
        assertTrue(show(BACK_IMAGE).canReview)
    }

    @Test fun anExpiredPreviewEndsItsReviewAndCanBeDownloadedAgain() = workflowTest { source ->
        list(FRONT)
        show(FRONT_IMAGE)
        val review = review().review
        env.clock.advance(OnlineAlbumArtworkSearchController.PREVIEW_LIFETIME_MILLIS)
        val expired = until { it.session.selection?.preview is OnlineAlbumArtworkPreviewStatus.Expired }
        assertEquals(OnlineAlbumArtworkSaveStatus.Idle, expired.save)
        assertEquals(OnlineAlbumArtworkImageStatus.None, expired.image)
        assertTrue(expired.canDownloadAgain)
        host.confirm(review)
        assertTrue(repository.getAll().isEmpty())

        assertTrue(show(FRONT_IMAGE).canReview)
        assertEquals("Only because it was asked for", 2, source.staged.size)
    }

    @Test fun aReviewMadeBeforeABackupWasRestoredIsNotSaved() = workflowTest {
        list(FRONT)
        show(FRONT_IMAGE)
        val confirming = review()
        storage.epoch = "restored"
        assertEquals(
            OnlineAlbumArtworkSaveStatus.NotSaved(OnlineAlbumArtworkAssignmentProblem.BACKUP_RESTORED),
            acceptAndConfirm(confirming)
        )
        assertTrue(repository.getAll().isEmpty())
        assertTrue(assets.files.isEmpty())
    }

    @Test fun artworkChangedSinceTheReviewStands() = workflowTest {
        list(FRONT)
        show(FRONT_IMAGE)
        val confirming = review()
        given(FRONT, "picked-meanwhile.image")
        assertTrue(acceptAndConfirm(confirming) is OnlineAlbumArtworkSaveStatus.NotSaved)
        assertEquals(mapOf(FRONT to "picked-meanwhile.image"), references())
    }

    @Test fun closingReleasesThePreviewAndItsReview() = workflowTest {
        list(FRONT)
        show(FRONT_IMAGE)
        val review = review().review
        host.close()
        untilClosed()
        env.eventually { nothingIsHeld() }
        host.confirm(review)
        assertTrue(repository.getAll().isEmpty())
    }

    @Test fun revocationEndsTheSessionWithoutSaving() = workflowTest {
        list(FRONT)
        show(FRONT_IMAGE)
        val review = review().review
        env.policy.setFeatureEnabled(OnlineFeature.ALBUM_ARTWORK, false)
        untilClosed()
        env.eventually { nothingIsHeld() }
        host.confirm(review)
        assertTrue(repository.getAll().isEmpty())
        assertFalse(host.open(album, FRONT))
    }
}
