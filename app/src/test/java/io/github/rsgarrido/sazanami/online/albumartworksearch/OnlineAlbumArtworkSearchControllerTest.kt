package io.github.rsgarrido.sazanami.online.albumartworksearch

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineConsentRecord
import io.github.rsgarrido.sazanami.online.OnlineDownloadStaging
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.albumartwork.FakeOnlineAlbumArtworkSource
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFeatureAvailability
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.OTHER_RELEASE
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.RELEASE
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.image
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.imageId
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.listing
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.page
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.release
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkPreview
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkUnavailability
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.jpeg
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.coverart.CoverArtSize
import io.github.rsgarrido.sazanami.online.images.OnlineImageFormat
import io.github.rsgarrido.sazanami.online.images.OnlineImageProblem
import io.github.rsgarrido.sazanami.online.onlineClientTest
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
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

/** Sessions through the real operation manager and staging, with a scripted source. No network. */
class OnlineAlbumArtworkSearchControllerTest {
    @get:Rule val folder = TemporaryFolder()

    private val albumFeature = OnlineFeature.ALBUM_ARTWORK
    private val album: AlbumArtworkIdentity = libraryAlbum("Synthetic Tides", "Sazanami Test Ensemble")

    private fun libraryAlbum(title: String, artist: String?): AlbumArtworkIdentity =
        AlbumArtworkIdentity(AlbumArtworkFixtures.ALBUM_KEY, AlbumArtworkFixtures.descriptor(title = title, artist = artist))

    /** Runs the session's own coroutines at once, or keeps them waiting while [held]. */
    private class HoldableDispatcher : CoroutineDispatcher() {
        private val waiting = ConcurrentLinkedQueue<Pair<CoroutineContext, Runnable>>()
        @Volatile private var held = false

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            if (held) waiting += context to block else Dispatchers.Default.dispatch(context, block)
        }

        fun hold() {
            held = true
        }

        fun release() {
            held = false
            while (true) {
                val (context, block) = waiting.poll() ?: return
                Dispatchers.Default.dispatch(context, block)
            }
        }
    }

    private class Fixture(
        val env: OnlineClientTestEnvironment,
        val source: FakeOnlineAlbumArtworkSource,
        val controller: OnlineAlbumArtworkSearchController,
        val scope: CoroutineScope,
        val dispatcher: HoldableDispatcher,
        private val stagingRoot: File
    ) {
        val state: OnlineAlbumArtworkSearchState get() = controller.state.value
        val preview: OnlineAlbumArtworkPreviewStatus? get() = state.selection?.preview
        fun count(call: String) = source.calls.count { it == call }

        /** What is really on disk, partial files included. */
        fun stagedFiles(): List<File> = stagingRoot.listFiles().orEmpty().toList()
    }

    private fun sessionTest(
        source: FakeOnlineAlbumArtworkSource = FakeOnlineAlbumArtworkSource(),
        record: OnlineConsentRecord = consented(setOf(albumFeature)),
        block: suspend Fixture.() -> Unit
    ) = onlineClientTest(folder.root, record = record) { env ->
        val dispatcher = HoldableDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            source.search = { page(release(), release(OTHER_RELEASE)) }
            source.listing = { chosen ->
                if (chosen == RELEASE) {
                    listing(image(1), image(2, listOf("Back")))
                } else {
                    listing(image(3, release = OTHER_RELEASE), release = OTHER_RELEASE)
                }
            }
            val controller = OnlineAlbumArtworkSearchController(env.manager, source, scope, Dispatchers.IO, env.clock)
            Fixture(env, source, controller, scope, dispatcher, File(folder.root, OnlineDownloadStaging.DIRECTORY_NAME)).block()
        } finally {
            dispatcher.release()
            scope.cancel()
        }
    }

    private suspend fun Fixture.searchAndWait(title: String = "Synthetic Tides", artist: String? = null): OnlineReleaseSearchStatus {
        controller.search(title, artist)
        env.eventually { state.search != OnlineReleaseSearchStatus.Searching }
        return state.search
    }

    private suspend fun Fixture.selectReleaseAndWait(release: MusicBrainzId = RELEASE): OnlineReleaseArtworkStatus {
        assertTrue(controller.selectRelease(release))
        env.eventually { state.artwork != OnlineReleaseArtworkStatus.Loading }
        return state.artwork
    }

    private suspend fun Fixture.selectArtworkAndWait(number: Int = 1, size: CoverArtSize? = null): OnlineAlbumArtworkPreviewStatus {
        assertTrue(controller.selectArtwork(imageId(number), size))
        env.eventually { preview != OnlineAlbumArtworkPreviewStatus.Loading }
        return preview!!
    }

    private suspend fun Fixture.showArtwork() {
        controller.open(album)
        assertTrue(searchAndWait() is OnlineReleaseSearchStatus.Results)
        assertTrue(selectReleaseAndWait() is OnlineReleaseArtworkStatus.Found)
    }

    private suspend fun Fixture.readyPreview(number: Int = 1, size: CoverArtSize? = null): OnlineAlbumArtworkPreview {
        val status = selectArtworkAndWait(number, size)
        assertTrue("Expected a preview, got $status", status is OnlineAlbumArtworkPreviewStatus.Ready)
        return (status as OnlineAlbumArtworkPreviewStatus.Ready).preview
    }

    // --- Release search --------------------------------------------------------------------------

    @Test fun openingSendsNothingAndSuggestsTheAlbumsOwnText() = sessionTest {
        assertTrue(controller.open(album))
        assertEquals("Synthetic Tides", state.target?.suggested?.title)
        assertEquals("Sazanami Test Ensemble", state.target?.suggested?.artist)
        controller.open(libraryAlbum("Unknown Album", artist = null))
        assertEquals("Placeholders are left for the user to fill in", "", state.target?.suggested?.title)
        assertNull(state.target?.suggested?.artist)
        delay(50)
        assertTrue(source.calls.isEmpty())
    }

    @Test fun theEditedTextIsSentOnceExactlyAsConfirmed() = sessionTest {
        controller.search("Synthetic Tides", null)
        assertTrue("There is no session yet", source.calls.isEmpty())
        controller.open(album)
        searchAndWait("  Edited Title ", " Edited Artist ")
        searchAndWait("Edited Title", "  ")
        assertEquals(listOf("Edited Title" to "Edited Artist", "Edited Title" to null), source.queries.map { it.title to it.artist })
    }

    @Test fun evenASingleReleaseIsNeverSelected() = sessionTest {
        source.search = { page(release()) }
        controller.open(album)
        val results = searchAndWait() as OnlineReleaseSearchStatus.Results
        assertEquals(listOf(RELEASE), results.candidates.map { it.release.id })
        delay(50)
        assertNull(state.selectedRelease)
        assertEquals(OnlineReleaseArtworkStatus.None, state.artwork)
        assertEquals(listOf("search"), source.calls.toList())
    }

    @Test fun editionsWithTheSameTitleStayApartAndUnknownDetailsStayUnknown() = sessionTest {
        source.search = { page(release(date = "2004"), release(OTHER_RELEASE), skipped = 1, truncated = true) }
        controller.open(album)
        val results = searchAndWait() as OnlineReleaseSearchStatus.Results
        assertEquals(listOf(RELEASE, OTHER_RELEASE), results.candidates.map { it.release.id })
        assertEquals(listOf("2004", null), results.candidates.map { it.release.date })
        assertTrue(results.candidates.all { it.release.country == null && it.release.trackCount == null && it.release.labels.isEmpty() })
        assertTrue(results.truncated)
        assertEquals(1, results.skippedRecords)
    }

    @Test fun emptyInvalidAndFailedSearchesAreReportedAndNotBroadened() = sessionTest {
        controller.open(album)
        controller.search("  ", "Artist")
        assertEquals(OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT, (state.search as OnlineReleaseSearchStatus.InvalidQuery).problem)
        assertEquals(0, count("search"))

        source.search = { page(skipped = 2) }
        assertEquals(2, (searchAndWait("Title", "Artist") as OnlineReleaseSearchStatus.NoResults).skippedRecords)
        assertEquals("No second search without the artist", 1, count("search"))

        source.search = { OnlineCatalogResult.Failed(OnlineCatalogFailure(OnlineCatalogFailureReason.PROVIDER_COOLDOWN)) }
        assertEquals(OnlineCatalogFailureReason.PROVIDER_COOLDOWN, (searchAndWait() as OnlineReleaseSearchStatus.Failed).failure?.reason)
        source.search = { error("Synthetic crash") }
        assertNull((searchAndWait() as OnlineReleaseSearchStatus.Failed).failure)
    }

    @Test fun supersededAndCancelledSearchesDiscardTheirLateAnswers() = sessionTest {
        val gate = CompletableDeferred<Unit>()
        source.search = { query ->
            if (query.title == "first") gate.await()
            page(release(if (query.title == "first") OTHER_RELEASE else RELEASE))
        }
        controller.open(album)
        controller.search("first", null)
        env.eventually { count("search") == 1 }
        val results = searchAndWait("second")
        controller.search("first", null)
        env.eventually { count("search") == 3 }
        controller.cancelSearch()
        assertEquals(OnlineReleaseSearchStatus.Cancelled, state.search)
        gate.complete(Unit)
        delay(100)
        assertEquals(OnlineReleaseSearchStatus.Cancelled, state.search)
        assertEquals(listOf(RELEASE), (results as OnlineReleaseSearchStatus.Results).candidates.map { it.release.id })
        assertFalse("Cancelled results cannot be selected", controller.selectRelease(OTHER_RELEASE))
    }

    // --- Release selection ------------------------------------------------------------------------

    @Test fun onlyAReleaseFromTheCurrentResultsCanBeSelected() = sessionTest {
        source.search = { page(release()) }
        controller.open(album)
        assertFalse(controller.selectRelease(RELEASE))
        searchAndWait()
        assertFalse(controller.selectRelease(OTHER_RELEASE))
        val found = selectReleaseAndWait() as OnlineReleaseArtworkStatus.Found
        assertEquals(RELEASE, state.selectedRelease?.release?.id)
        assertEquals(RELEASE, found.discovery.release.id)
        assertEquals(listOf(RELEASE), source.lookedUp.toList())
        assertEquals(listOf(RELEASE), source.listed.toList())
        // Nothing is downloaded or chosen for the user.
        delay(50)
        assertNull(state.selection)
        assertEquals(0, count("stage"))
    }

    @Test fun aReleaseWithoutArtworkIsReported() = sessionTest {
        source.listing = { OnlineCatalogResult.NotFound }
        controller.open(album)
        searchAndWait()
        val status = selectReleaseAndWait() as OnlineReleaseArtworkStatus.Unavailable
        assertEquals(OnlineAlbumArtworkUnavailability.NO_ARTWORK, status.discovery.reason)
        assertEquals("No other edition is tried", listOf(RELEASE), source.listed.toList())
        assertFalse(controller.selectArtwork(imageId(1)))
    }

    @Test fun lateArtworkOfAnEarlierReleaseNeverReplacesTheCurrentOne() = sessionTest {
        val gate = CompletableDeferred<Unit>()
        val answers = source.listing
        source.listing = { chosen ->
            if (chosen == RELEASE) gate.await()
            answers(chosen)
        }
        controller.open(album)
        searchAndWait()
        assertTrue(controller.selectRelease(RELEASE))
        env.eventually { count("listing") == 1 }
        val current = selectReleaseAndWait(OTHER_RELEASE)
        gate.complete(Unit)
        delay(100)
        assertSame(current, state.artwork)
        assertEquals(OTHER_RELEASE, state.selectedRelease?.release?.id)
        assertFalse("Only the selected release's images can be chosen", controller.selectArtwork(imageId(1)))
        assertTrue(controller.selectArtwork(imageId(3)))
    }

    // --- Previews -----------------------------------------------------------------------------------

    @Test fun theLargestAdvertisedSizeIsUsedUnlessASmallerOneIsChosen() = sessionTest {
        source.listing = { listing(image(1), image(2, sizes = setOf(CoverArtSize.SMALL, CoverArtSize.MEDIUM))) }
        showArtwork()
        val large = readyPreview(1)
        assertEquals(CoverArtSize.LARGE, large.requestedSize)
        assertEquals(OnlineImageFormat.JPEG to 1_200, large.image.format to large.image.width)
        readyPreview(1, CoverArtSize.SMALL)
        readyPreview(2)
        assertFalse("Not advertised", controller.selectArtwork(imageId(2), CoverArtSize.LARGE))
        assertEquals(
            listOf(imageId(1) to CoverArtSize.LARGE, imageId(1) to CoverArtSize.SMALL, imageId(2) to CoverArtSize.MEDIUM),
            source.staged.toList()
        )
    }

    @Test fun anotherPreviewReplacesTheOneHeld() = sessionTest {
        showArtwork()
        val first = readyPreview(1)
        assertTrue(first.isAvailable)
        val second = readyPreview(2)
        assertFalse(first.isAvailable)
        assertEquals(listOf(second.file), stagedFiles())
        assertEquals(imageId(2), state.selection?.candidate?.id)
        assertFalse("A replaced preview cannot be claimed", controller.claimPreview(first))
        assertTrue(second.isAvailable)
    }

    @Test fun aSupersededDownloadIsDeletedAndNeverShown() = sessionTest {
        val gate = CompletableDeferred<Unit>()
        val answers = source.stage
        source.stage = { operation, image, size -> answers(operation, image, size).also { if (image.id == imageId(1)) gate.await() } }
        showArtwork()
        assertTrue(controller.selectArtwork(imageId(1)))
        env.eventually { stagedFiles().size == 1 }
        val second = readyPreview(2)
        gate.complete(Unit)
        env.eventually { stagedFiles() == listOf(second.file) }
        assertSame(second, (preview as OnlineAlbumArtworkPreviewStatus.Ready).preview)
    }

    @Test fun leavingThePreviewInAnyWayDeletesIt() = sessionTest {
        fun exit(name: String, leave: () -> Unit) = name to leave
        val exits = listOf(
            exit("clearing the image") { controller.clearArtwork() },
            exit("clearing the release") { controller.clearRelease() },
            exit("selecting another release") { controller.selectRelease(OTHER_RELEASE) },
            exit("another search") { controller.search("Other", null) },
            exit("an invalid search") { controller.search("", null) },
            exit("another album") { controller.open(libraryAlbum("Other", "Other")) },
            exit("closing") { controller.close() },
            exit("clearing temporary data") { assertTrue(env.manager.clearTemporaryData()) }
        )
        exits.forEach { (name, leave) ->
            showArtwork()
            val held = readyPreview()
            leave()
            assertFalse("After $name", held.isAvailable)
            assertTrue("After $name", stagedFiles().isEmpty())
            assertNull("After $name", state.selection)
            assertFalse("After $name", controller.claimPreview(held))
        }
    }

    @Test fun cancellingADownloadKeepsNothing() = sessionTest {
        val answers = source.stage
        source.stage = { operation, image, size -> answers(operation, image, size).also { CompletableDeferred<Unit>().await() } }
        showArtwork()
        assertTrue(controller.selectArtwork(imageId(1)))
        env.eventually { stagedFiles().size == 1 }
        controller.clearArtwork()
        env.eventually { stagedFiles().isEmpty() }
        assertNull(state.selection)
        assertTrue("The candidates are still there", state.artwork is OnlineReleaseArtworkStatus.Found)
    }

    @Test fun aFinishedDownloadNobodyReceivesIsDeleted() = sessionTest {
        // The operation has completed and handed its file over, but the session has not taken it.
        suspend fun finishedButNotReceived() {
            showArtwork()
            dispatcher.hold()
            assertTrue(controller.selectArtwork(imageId(1)))
            env.eventually { stagedFiles().size == 1 && env.manager.activity.value.run { active + pending } == 0 }
            assertEquals(OnlineAlbumArtworkPreviewStatus.Loading, preview)
        }
        finishedButNotReceived()
        controller.clearArtwork()
        assertTrue(stagedFiles().isEmpty())
        dispatcher.release()
        delay(50)
        assertNull("The late result is not shown", state.selection)

        // Its owner ends instead: the coroutine that would have received the result never runs.
        finishedButNotReceived()
        scope.cancel()
        dispatcher.release()
        env.eventually { stagedFiles().isEmpty() }
    }

    @Test fun theOwnersEndDeletesThePreviewAndEndsTheSession() = sessionTest {
        showArtwork()
        readyPreview()
        scope.cancel()
        env.eventually { stagedFiles().isEmpty() && state.target == null }
        assertFalse(controller.open(album))
    }

    @Test fun anUnclaimedPreviewExpires() = sessionTest {
        showArtwork()
        val held = readyPreview()
        env.clock.advance(OnlineAlbumArtworkSearchController.PREVIEW_LIFETIME_MILLIS - 1)
        delay(50)
        assertTrue(held.isAvailable)
        env.clock.advance(1)
        env.eventually { preview == OnlineAlbumArtworkPreviewStatus.Expired }
        assertTrue(stagedFiles().isEmpty())
        assertFalse(controller.claimPreview(held))
        assertEquals("Nothing is downloaded again by itself", 1, count("stage"))
        // The candidates remain, so the user can choose the image again.
        assertTrue(readyPreview().isAvailable)
    }

    @Test fun aPreviewTheSystemDeletedCannotBeClaimed() = sessionTest {
        showArtwork()
        val held = readyPreview()
        assertTrue(held.file.delete())
        assertFalse(controller.claimPreview(held))
        assertEquals(OnlineAlbumArtworkPreviewStatus.Expired, preview)
        assertEquals(0, env.manager.staging().stagedCount)
    }

    @Test fun missingAndInvalidImagesAreReportedAndNotKept() = sessionTest {
        showArtwork()
        fun delivers(bytes: ByteArray, type: String = "image/jpeg") {
            source.stage = { operation, _, _ -> OnlineCatalogResult.Found(operation.stageLocal(bytes, type)!!) }
        }
        listOf(
            { delivers("<html>".toByteArray()) } to OnlineImageProblem.UNSUPPORTED_FORMAT,
            { delivers(jpeg(500, 500), type = "image/png") } to OnlineImageProblem.TYPE_MISMATCH,
            { delivers(jpeg(500, 500, endOfImage = false)) } to OnlineImageProblem.MALFORMED,
            { delivers(jpeg(20_000, 20_000)) } to OnlineImageProblem.UNSAFE_DIMENSIONS
        ).forEach { (deliver, problem) ->
            deliver()
            assertEquals(problem, (selectArtworkAndWait() as OnlineAlbumArtworkPreviewStatus.Rejected).problem)
            assertTrue(stagedFiles().isEmpty())
        }
        source.stage = { _, _, _ -> OnlineCatalogResult.NotFound }
        assertEquals(OnlineAlbumArtworkPreviewStatus.NotFound, selectArtworkAndWait())
        source.stage = { _, _, _ -> OnlineCatalogResult.Failed(OnlineCatalogFailure(OnlineCatalogFailureReason.STORAGE_LIMIT)) }
        assertEquals(
            OnlineCatalogFailureReason.STORAGE_LIMIT,
            (selectArtworkAndWait() as OnlineAlbumArtworkPreviewStatus.Failed).failure?.reason
        )
        assertEquals("No other size is tried", 6, count("stage"))
    }

    // --- Claiming -------------------------------------------------------------------------------------

    @Test fun aClaimedPreviewIsUsedWithoutAnotherDownloadAndBelongsToItsClaimant() = sessionTest {
        val bytes = jpeg(1200, 1180)
        source.stage = { operation, _, _ -> OnlineCatalogResult.Found(operation.stageLocal(bytes, "image/jpeg")!!) }
        showArtwork()
        val claimed = readyPreview()
        assertTrue(controller.claimPreview(claimed))
        assertEquals(OnlineAlbumArtworkPreviewStatus.Claimed, preview)
        assertFalse("It can be claimed once", controller.claimPreview(claimed))

        // Neither the session's lifetime for previews, another preview nor its end affects it.
        env.clock.advance(OnlineAlbumArtworkSearchController.PREVIEW_LIFETIME_MILLIS)
        readyPreview(2)
        controller.close()
        assertEquals(listOf(claimed.file), stagedFiles())
        assertArrayEquals(bytes, claimed.file.readBytes())
        assertEquals(RELEASE to imageId(1), claimed.candidate.release to claimed.candidate.id)
        assertEquals(listOf(imageId(1), imageId(2)), source.staged.map { it.first })

        claimed.release()
        assertTrue(stagedFiles().isEmpty())
    }

    @Test fun onlyThePreviewItHoldsBelongsToTheSessionsAlbum() = sessionTest {
        showArtwork()
        val first = readyPreview(1)
        assertSame(album, controller.albumOf(first))
        assertEquals("Asking changes nothing", OnlineAlbumArtworkPreviewStatus.Ready::class, preview!!::class)
        val second = readyPreview(2)
        assertNull(controller.albumOf(first))
        assertSame(album, controller.albumOf(second))
        assertTrue(controller.claimPreview(second))
        assertNull("Claimed", controller.albumOf(second))
        second.release()

        val third = readyPreview(1)
        env.clock.advance(OnlineAlbumArtworkSearchController.PREVIEW_LIFETIME_MILLIS)
        assertNull("Expired", controller.albumOf(third))
        val fourth = readyPreview(1)
        env.policy.setFeatureEnabled(albumFeature, false)
        assertNull("Revoked", controller.albumOf(fourth))
    }

    @Test fun aClaimedPreviewStillEndsWithItsAuthorization() = sessionTest {
        showArtwork()
        val claimed = readyPreview()
        assertTrue(controller.claimPreview(claimed))
        env.policy.setFeatureEnabled(albumFeature, false)
        env.eventually { !claimed.isAvailable }
    }

    // --- Authorization ----------------------------------------------------------------------------------

    @Test fun otherFeaturesConsentAuthorizesNothing() =
        sessionTest(record = consented(setOf(OnlineFeature.LYRICS, OnlineFeature.ARTIST_PICTURES))) {
            controller.open(album)
            assertEquals(OnlineReleaseSearchStatus.NotAuthorized, searchAndWait())
            assertTrue(source.calls.isEmpty())
        }

    @Test fun revocationDiscardsEverythingForGood() = sessionTest {
        showArtwork()
        val held = readyPreview()
        env.policy.setFeatureEnabled(albumFeature, false)
        assertFalse("Refused even before the session has been told", controller.claimPreview(held))
        env.eventually { state.search == OnlineReleaseSearchStatus.NotAuthorized && stagedFiles().isEmpty() }
        assertNull(state.selectedRelease)
        assertNull(state.selection)
        assertEquals(OnlineReleaseArtworkStatus.None, state.artwork)

        env.policy.setFeatureEnabled(albumFeature, true)
        assertFalse(controller.selectRelease(RELEASE))
        assertFalse(controller.selectArtwork(imageId(1)))
        assertFalse(env.manager.hasTemporaryData)
    }

    @Test fun revocationDuringADownloadKeepsNothing() = sessionTest {
        val answers = source.stage
        source.stage = { operation, image, size -> answers(operation, image, size).also { CompletableDeferred<Unit>().await() } }
        showArtwork()
        assertTrue(controller.selectArtwork(imageId(1)))
        env.eventually { stagedFiles().size == 1 }
        env.policy.setFeatureEnabled(albumFeature, false)
        env.eventually { stagedFiles().isEmpty() && state.search == OnlineReleaseSearchStatus.NotAuthorized }
        assertNull(state.selection)
    }

    @Test fun otherFeaturesRevocationChangesNothing() =
        sessionTest(record = consented(setOf(albumFeature, OnlineFeature.LYRICS))) {
            showArtwork()
            val held = readyPreview()
            env.policy.setFeatureEnabled(OnlineFeature.LYRICS, false)
            delay(100)
            assertSame(held, (preview as OnlineAlbumArtworkPreviewStatus.Ready).preview)
            assertTrue(held.isAvailable)
        }

    // --- Synthetic identification -------------------------------------------------------------------------

    @Test fun syntheticResultsAreIdentifiedThroughoutTheSessionAndAfterIt() {
        val synthetic = FakeOnlineAlbumArtworkSource(OnlineAlbumArtworkFeatureAvailability.SYNTHETIC_SOURCE_ID, isSynthetic = true)
        sessionTest(source = synthetic) {
            assertTrue(state.origin.isSynthetic)
            showArtwork()
            assertTrue(state.origin.isSynthetic)
            assertTrue((state.artwork as OnlineReleaseArtworkStatus.Found).discovery.candidates.all { it.origin.isSynthetic })
            val claimed = readyPreview()
            assertTrue(controller.claimPreview(claimed))
            controller.close()
            assertTrue(claimed.origin.isSynthetic)
            assertTrue(state.origin.isSynthetic)
            claimed.release()
        }
    }
}
