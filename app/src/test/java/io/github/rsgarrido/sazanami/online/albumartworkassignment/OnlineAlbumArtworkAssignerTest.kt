package io.github.rsgarrido.sazanami.online.albumartworkassignment

import io.github.rsgarrido.sazanami.data.AlbumArtworkAssetLeases
import io.github.rsgarrido.sazanami.data.AlbumArtworkAssignment
import io.github.rsgarrido.sazanami.data.AlbumArtworkChange
import io.github.rsgarrido.sazanami.data.AlbumArtworkChangeOutcome
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identities
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkReplacements
import io.github.rsgarrido.sazanami.data.AlbumArtworkRepository
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.BACK
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.FRONT
import io.github.rsgarrido.sazanami.data.FakeAlbumArtworkStorage
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenance
import io.github.rsgarrido.sazanami.data.appliedAlbumArtworkAssignments
import io.github.rsgarrido.sazanami.data.managedFrontArtworkByMembership
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.data.visual.VisualAssetReplacementCoordinator
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.NOW
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineDownloadStaging
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.albumartwork.FakeOnlineAlbumArtworkSource
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFeatureAvailability
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.image
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.imageId
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.listing
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.page
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.release
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkPreview
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAcknowledgement.REPLACES_ANOTHER_ALBUMS_ARTWORK
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAcknowledgement.REPLACES_SAVED_ARTWORK
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAcknowledgement.SIDE_NOT_REPORTED
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkPreviewStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSearchController
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseArtworkStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseSearchStatus
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.jpeg
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.onlineClientTest
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Saving a session's verified preview, through the real session, operation manager, staging,
 * repository and guarded change. The source, asset store and database are fakes; no network.
 */
class OnlineAlbumArtworkAssignerTest {
    @get:Rule val folder = TemporaryFolder()

    private val feature = OnlineFeature.ALBUM_ARTWORK
    private val edition = MusicBrainzId.parse("00000000-0000-4000-9000-000000000001")!!
    private val nothing = emptySet<OnlineAlbumArtworkAcknowledgement>()
    private val acquired = NOW - 60_000L
    private val songs = listOf(song(1, FOLDER), song(2, FOLDER))
    private val album = identityOf(songs)

    private class Fixture(
        val env: OnlineClientTestEnvironment,
        val source: FakeOnlineAlbumArtworkSource,
        val session: OnlineAlbumArtworkSearchController,
        val storage: FakeAlbumArtworkStorage,
        val transactions: HookedAlbumArtworkTransactions,
        val repository: AlbumArtworkRepository,
        val assets: FakeAlbumArtworkFileAssets,
        val replacements: VisualAssetReplacementCoordinator,
        val scope: CoroutineScope,
        private val stagingRoot: File
    ) {
        lateinit var assigner: OnlineAlbumArtworkAssigner
        @Volatile var library: Collection<AlbumArtworkIdentity> = emptyList()

        /** What is really on disk, partial files included. */
        fun stagedFiles(): List<File> = stagingRoot.listFiles().orEmpty().toList()
    }

    private fun syntheticSource() =
        FakeOnlineAlbumArtworkSource(OnlineAlbumArtworkFeatureAvailability.SYNTHETIC_SOURCE_ID, isSynthetic = true)

    private fun assignerTest(
        source: FakeOnlineAlbumArtworkSource = syntheticSource(),
        availability: OnlineAlbumArtworkFeatureAvailability =
            OnlineAlbumArtworkFeatureAvailability.decide(providerApproved = false, development = source),
        block: suspend Fixture.() -> Unit
    ) = onlineClientTest(folder.root, record = consented(setOf(feature))) { env ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            source.search = { page(release(edition)) }
            source.listing = {
                listing(
                    image(1, release = edition),
                    image(2, listOf("Back"), comment = "Synthetic remark", release = edition),
                    image(3, listOf("Booklet"), release = edition),
                    image(4, listOf("Front", "Back", "Spine"), release = edition),
                    image(5, emptyList(), release = edition),
                    release = edition
                )
            }
            val session = OnlineAlbumArtworkSearchController(
                env.manager, source, scope, Dispatchers.IO, env.clock, wallClock = { acquired }
            )
            val storage = FakeAlbumArtworkStorage()
            val assets = FakeAlbumArtworkFileAssets()
            val transactions = HookedAlbumArtworkTransactions(storage, assets)
            val repository = AlbumArtworkRepository(storage, transactions)
            val replacements = VisualAssetReplacementCoordinator()
            val fixture = Fixture(
                env, source, session, storage, transactions, repository, assets, replacements, scope,
                File(folder.root, OnlineDownloadStaging.DIRECTORY_NAME)
            )
            fixture.library = listOf(album)
            fixture.assigner = OnlineAlbumArtworkAssigner(
                env.manager, session, availability, repository, assets, { fixture.library }, scope, replacements,
                clock = { NOW }, ioDispatcher = Dispatchers.IO
            )
            fixture.block()
            assertTrue("Nothing is ever requested to save an image", env.connector.requests.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    // --- Steps ---------------------------------------------------------------------------------------

    /** A new session for [album], with [number] downloaded and verified. */
    private suspend fun Fixture.preview(number: Int = 1): OnlineAlbumArtworkPreview {
        assertTrue(session.open(album))
        session.search("Synthetic Tides", null)
        session.state.first { it.search is OnlineReleaseSearchStatus.Results }
        assertTrue(session.selectRelease(edition))
        session.state.first { it.artwork is OnlineReleaseArtworkStatus.Found }
        return select(number)
    }

    /** Another image of the same release, in the same session. */
    private suspend fun Fixture.select(number: Int): OnlineAlbumArtworkPreview {
        assertTrue(session.selectArtwork(imageId(number)))
        return session.state.mapNotNull { (it.selection?.preview as? OnlineAlbumArtworkPreviewStatus.Ready)?.preview }.first()
    }

    private suspend fun Fixture.review(preview: OnlineAlbumArtworkPreview, side: AlbumArtworkSide = FRONT): OnlineAlbumArtworkReview {
        val outcome = assigner.review(preview, side)
        assertTrue("Expected a review, got $outcome", outcome is OnlineAlbumArtworkReviewOutcome.Ready)
        return (outcome as OnlineAlbumArtworkReviewOutcome.Ready).review
    }

    /** A review of [number], fresh from its own session. */
    private suspend fun Fixture.reviewed(number: Int = 1, side: AlbumArtworkSide = FRONT) = review(preview(number), side)

    /** Confirms [review], accepting whatever it asks for. */
    private fun Fixture.accept(review: OnlineAlbumArtworkReview): Deferred<OnlineAlbumArtworkSaveOutcome> =
        assigner.confirm(review, review.required)

    private fun OnlineAlbumArtworkSaveOutcome.saved(): AlbumArtworkAssignment {
        assertTrue("Expected it to be saved, got $this", this is OnlineAlbumArtworkSaveOutcome.Saved)
        return (this as OnlineAlbumArtworkSaveOutcome.Saved).assignment
    }

    private fun OnlineAlbumArtworkSaveOutcome.problem() = (this as? OnlineAlbumArtworkSaveOutcome.NotSaved)?.problem

    private fun OnlineAlbumArtworkReviewOutcome.problem() = (this as? OnlineAlbumArtworkReviewOutcome.NotReviewed)?.problem

    private fun row(side: AlbumArtworkSide, reference: String, owner: AlbumArtworkIdentity = album, updatedAt: Long = 1L) =
        AlbumArtworkAssignment(owner.ownerKey, side, reference, updatedAt, owner.descriptor)

    private suspend fun Fixture.given(vararg rows: AlbumArtworkAssignment) = rows.forEach { row ->
        repository.upsert(row)
        assets.files[assets.name(row)] = ByteArray(0)
    }

    private suspend fun Fixture.assertStored(vararg rows: AlbumArtworkAssignment) {
        assertEquals(rows.toSet(), repository.getAll().toSet())
        assertEquals("Exactly the assigned assets exist", rows.map(assets::name).toSet(), assets.files.keys.toSet())
    }

    private fun Fixture.assertPreviewReleased() {
        assertTrue(stagedFiles().isEmpty())
        assertEquals(0, env.manager.staging().stagedCount)
    }

    private fun Fixture.key(side: AlbumArtworkSide) = AlbumArtworkReplacements.key(album.ownerKey, side)

    /** A change made from a file the user picked, as the library controller makes it. */
    private suspend fun Fixture.changeManually(side: AlbumArtworkSide, generation: Long = replacements.begin(key(side))) =
        AlbumArtworkChange.replace(
            repository, assets, replacements, album, side, generation,
            importAsset = { reference -> assets.files[assets.name(side, reference)] = ByteArray(1) },
            now = { 7L }, ioDispatcher = Dispatchers.Unconfined
        )

    /** Holds an import where it is until [release]. */
    private class ImportGate(assets: FakeAlbumArtworkFileAssets) {
        val entered = CompletableDeferred<Unit>()
        private val proceed = CountDownLatch(1)

        init {
            assets.duringImport = {
                entered.complete(Unit)
                check(proceed.await(10, TimeUnit.SECONDS)) { "The import was never released" }
            }
        }

        fun release() = proceed.countDown()
    }

    // --- Saving ----------------------------------------------------------------------------------------

    @Test fun aFrontIsSavedFromTheVerifiedBytesWithItsProvenance() = assignerTest {
        val preview = preview(1)
        val verified = preview.file.readBytes()
        val review = review(preview, FRONT)
        assertEquals(album, review.album)
        assertEquals(Triple(FRONT, edition, imageId(1)), Triple(review.side, review.release, review.image))
        assertSame(preview, review.preview)
        assertTrue(review.required.isEmpty() && review.replaced.isEmpty() && review.occupant == null)

        val saved = accept(review).await().saved()
        assertEquals(
            AlbumArtworkAssignment(
                album.ownerKey, FRONT, "front-new-1.image", NOW, album.descriptor,
                SavedAlbumArtworkProvenance(
                    sourceId = "synthetic", musicBrainzReleaseId = edition.value, imageId = "1", reportedTypes = listOf("Front"),
                    communityApproved = true, comment = null, requestedSizePixels = 1_200, retrievedMediaType = "image/jpeg",
                    retrievedWidth = 1_200, retrievedHeight = 1_200, acquiredAtEpochMillis = acquired
                )
            ),
            saved
        )
        assertStored(saved)
        assertArrayEquals(verified, assets.files.getValue("FRONT:front-new-1.image"))
        assertEquals("The image was downloaded once, for its preview", 1, source.staged.size)
        assertTrue(assets.deleted.isEmpty())
        assertPreviewReleased()
        assertEquals(OnlineAlbumArtworkPreviewStatus.Claimed, session.state.value.selection?.preview)
    }

    @Test fun bothSidesAreSavedIndependently() = assignerTest {
        val front = accept(reviewed(1, FRONT)).await().saved()
        val back = accept(review(select(2), BACK)).await().saved()
        assertEquals("BACK:back-new-2.image", assets.imported.last())
        assertEquals(listOf("Back") to "Synthetic remark", back.provenance?.run { reportedTypes to comment })
        assertStored(front, back)
        assertPreviewReleased()
    }

    @Test fun savedArtworkIsWhatTheLibraryShows() = assignerTest {
        val front = accept(reviewed(1, FRONT)).await().saved()
        val back = accept(review(select(2), BACK)).await().saved()
        val stored = repository.getAll()
        assertEquals(mapOf(FRONT to front, BACK to back), appliedAlbumArtworkAssignments(album.ownerKey, stored, library))
        val shown = managedFrontArtworkByMembership(songs, stored) { songs.first().uri }
        assertEquals(songs.map { it.membershipKey() }.toSet(), shown.keys)
    }

    @Test fun reviewingAloneChangesNothing() = assignerTest {
        given(row(FRONT, "old.image"))
        val review = reviewed()
        assertStored(row(FRONT, "old.image"))
        assertTrue(assets.imported.isEmpty() && assets.deleted.isEmpty())
        assertEquals("The session still holds the preview", album, session.albumOf(review.preview))
        assigner.dismiss(review)
        assertEquals(OnlineAlbumArtworkAssignmentProblem.STALE_REVIEW, accept(review).await().problem())
        assertTrue(review.preview.isAvailable)
        assertStored(row(FRONT, "old.image"))
    }

    // --- Previews --------------------------------------------------------------------------------------

    @Test fun anExpiredReplacedOrDeletedPreviewIsNotSaved() = assignerTest {
        val expired = reviewed()
        env.clock.advance(OnlineAlbumArtworkSearchController.PREVIEW_LIFETIME_MILLIS)
        assertEquals(OnlineAlbumArtworkAssignmentProblem.PREVIEW_UNAVAILABLE, accept(expired).await().problem())
        assertEquals(OnlineAlbumArtworkAssignmentProblem.PREVIEW_UNAVAILABLE, assigner.review(expired.preview, FRONT).problem())
        assertPreviewReleased()

        val replaced = review(select(1))
        val current = select(2)
        assertEquals(OnlineAlbumArtworkAssignmentProblem.PREVIEW_UNAVAILABLE, accept(replaced).await().problem())
        assertTrue("The session keeps the image chosen since", current.isAvailable)

        val deleted = review(current)
        assertTrue(deleted.preview.file.delete())
        assertEquals(OnlineAlbumArtworkAssignmentProblem.PREVIEW_UNAVAILABLE, accept(deleted).await().problem())
        assertPreviewReleased()
        assertStored()
        assertTrue(assets.imported.isEmpty())
    }

    @Test fun onlyTheVerifiedBytesAreStored() = assignerTest {
        listOf(jpeg(900, 900), "not an image".toByteArray(), ByteArray(0)).forEach { other ->
            val review = reviewed()
            review.preview.file.writeBytes(other)
            assertEquals(OnlineAlbumArtworkAssignmentProblem.PREVIEW_ALTERED, accept(review).await().problem())
            assertTrue(assets.imported.isEmpty())
            assertStored()
            assertPreviewReleased()
        }
    }

    @Test fun anImageThatCannotBeDecodedOrStoredLeavesThePreviousArtwork() = assignerTest {
        given(row(FRONT, "old.image"))
        assets.duringImport = { throw IOException("The selected image could not be decoded.") }
        assertEquals(OnlineAlbumArtworkAssignmentProblem.IMAGE_NOT_IMPORTED, accept(reviewed()).await().problem())
        assertEquals(listOf("FRONT:front-new-1.image"), assets.deleted.toList())
        assertStored(row(FRONT, "old.image"))
        assertPreviewReleased()

        assets.duringImport = { throw OutOfMemoryError("synthetic") }
        assertEquals(OnlineAlbumArtworkAssignmentProblem.IMAGE_NOT_IMPORTED, accept(reviewed()).await().problem())
        assertStored(row(FRONT, "old.image"))
        assertPreviewReleased()
    }

    // --- Acknowledgements -------------------------------------------------------------------------------

    @Test fun replacingSavedArtworkNeedsItsAcknowledgement() = assignerTest {
        given(row(FRONT, "old.image"), row(BACK, "back.image"))
        val review = reviewed()
        assertEquals(setOf(REPLACES_SAVED_ARTWORK), review.required)
        assertEquals(listOf(row(FRONT, "old.image")), review.replaced)

        // Not enough, and not about this: nothing starts, and the decision stays open.
        listOf(nothing, setOf(SIDE_NOT_REPORTED)).forEach { acknowledged ->
            val asked = assigner.confirm(review, acknowledged).await() as OnlineAlbumArtworkSaveOutcome.AcknowledgementRequired
            assertEquals(setOf(REPLACES_SAVED_ARTWORK), asked.missing)
            assertSame(review, asked.review)
        }
        assertTrue(assets.imported.isEmpty())
        assertTrue(review.preview.isAvailable)

        assets.onDelete = { assertEquals("Only after the commit", "front-new-1.image", currentReference(FRONT)) }
        val saved = assigner.confirm(review, setOf(REPLACES_SAVED_ARTWORK)).await().saved()
        assertEquals(listOf("FRONT:old.image"), assets.deleted.toList())
        assertStored(saved, row(BACK, "back.image"))
    }

    private fun Fixture.currentReference(side: AlbumArtworkSide): String? =
        runBlocking { repository.get(album.ownerKey, side)?.assetReference }

    @Test fun savingAsASideTheImageIsNotReportedToShowNeedsItsAcknowledgement() = assignerTest {
        val mismatch = setOf(SIDE_NOT_REPORTED)
        preview()
        listOf(
            Triple(1, FRONT, nothing), Triple(1, BACK, mismatch), Triple(2, FRONT, mismatch), Triple(3, FRONT, mismatch),
            Triple(4, FRONT, nothing), Triple(4, BACK, nothing), Triple(5, BACK, mismatch)
        ).forEach { (number, side, required) ->
            assertEquals("Image $number as $side", required, review(select(number), side).required)
        }
        val review = review(select(3), BACK)
        assertEquals(mismatch, (assigner.confirm(review).await() as OnlineAlbumArtworkSaveOutcome.AcknowledgementRequired).missing)
        val saved = assigner.confirm(review, mismatch).await().saved()
        assertEquals("What was reported is recorded unchanged", listOf("Booklet"), saved.provenance?.reportedTypes)
        assertStored(saved)
    }

    @Test fun anotherAlbumsDormantArtworkIsReplacedOnlyWhenThatIsAcknowledged() = assignerTest {
        val earlier = identityOf(listOf(song(31, FOLDER, album = "Earlier Album", artist = "Someone Else", title = "Other")))
        assertEquals("The same folder", album.ownerKey, earlier.ownerKey)
        given(row(FRONT, "dormant-front.image", earlier), row(BACK, "dormant-back.image", earlier))
        val review = reviewed()
        assertEquals(setOf(REPLACES_ANOTHER_ALBUMS_ARTWORK), review.required)
        assertEquals("Earlier Album" to "dormant-front.image", review.occupant?.run { previousTitle to assetReference })
        assertTrue(assigner.confirm(review, setOf(REPLACES_SAVED_ARTWORK)).await() is OnlineAlbumArtworkSaveOutcome.AcknowledgementRequired)

        // Another row takes its place: what was accepted was never this one.
        given(row(FRONT, "dormant-newer.image", earlier, updatedAt = 2L))
        assets.files -= "FRONT:dormant-front.image"
        assertEquals(OnlineAlbumArtworkAssignmentProblem.EXISTING_ARTWORK_CHANGED, accept(review).await().problem())
        assertStored(row(FRONT, "dormant-newer.image", earlier, updatedAt = 2L), row(BACK, "dormant-back.image", earlier))

        val saved = accept(review(review.preview)).await().saved()
        assertStored(saved, row(BACK, "dormant-back.image", earlier))
    }

    @Test fun artworkKeptFromAnEarlierLocationIsReplacedWithIt() = assignerTest {
        val before = identityOf(listOf(song(1, "Music/Old/Album"), song(2, "Music/Old/Album")))
        given(row(FRONT, "moved.image", before), row(BACK, "moved-back.image", before))
        val review = reviewed()
        assertEquals(setOf(REPLACES_SAVED_ARTWORK), review.required)
        assertEquals(listOf(row(FRONT, "moved.image", before)), review.replaced)
        val saved = accept(review).await().saved()
        assertEquals(listOf("FRONT:moved.image"), assets.deleted.toList())
        assertStored(saved, row(BACK, "moved-back.image", before))
    }

    // --- Stale reviews ------------------------------------------------------------------------------------

    @Test fun onlyTheLatestReviewCanBeConfirmed() = assignerTest {
        val preview = preview(4)
        val front = review(preview, FRONT)
        val back = review(preview, BACK)
        assertEquals(OnlineAlbumArtworkAssignmentProblem.STALE_REVIEW, accept(front).await().problem())
        assertTrue(assets.imported.isEmpty())
        val saved = accept(back).await().saved()
        assertEquals(BACK, saved.side)
        assertEquals("It is used once", OnlineAlbumArtworkAssignmentProblem.STALE_REVIEW, accept(back).await().problem())
        assertStored(saved)
    }

    @Test fun artworkSavedSinceTheReviewIsNeverReplaced() = assignerTest {
        val review = reviewed()
        assertTrue("Nothing was there to replace", review.required.isEmpty())
        val manual = (changeManually(FRONT) as AlbumArtworkChangeOutcome.Assigned).assignment
        assertEquals(OnlineAlbumArtworkAssignmentProblem.EXISTING_ARTWORK_CHANGED, accept(review).await().problem())
        assertTrue(assets.imported.isEmpty())
        assertStored(manual)

        // The preview was not used up: the user can decide again, now about what is there.
        val again = review(review.preview)
        assertEquals(listOf(manual), again.replaced)
        assertStored(accept(again).await().saved())
    }

    @Test fun aBackupRestoredSinceTheReviewMakesItStale() = assignerTest {
        given(row(FRONT, "old.image"))
        val review = reviewed()
        storage.epoch = "restored" // Even with the same row in place.
        assertEquals(OnlineAlbumArtworkAssignmentProblem.BACKUP_RESTORED, accept(review).await().problem())
        assertTrue(assets.imported.isEmpty())
        assertStored(row(FRONT, "old.image"))
        assertTrue(review.preview.isAvailable)
    }

    @Test fun aBackupRestoredDuringTheImportWins() = assignerTest {
        given(row(FRONT, "old.image"))
        assets.duringImport = { storage.epoch = "restored" }
        assertEquals(OnlineAlbumArtworkAssignmentProblem.BACKUP_RESTORED, accept(reviewed()).await().problem())
        assertEquals(listOf("FRONT:front-new-1.image"), assets.deleted.toList())
        assertStored(row(FRONT, "old.image"))
        assertPreviewReleased()
    }

    @Test fun aChangedAlbumIsNotGivenTheArtwork() = assignerTest {
        val review = reviewed()
        library = identities(songs + song(3, FOLDER))
        assertEquals(OnlineAlbumArtworkAssignmentProblem.ALBUM_CHANGED, accept(review).await().problem())
        assertTrue(assets.imported.isEmpty())

        // Still the same album by the usual rules: it can be reviewed again as it is now.
        val again = review(review.preview)
        assertEquals(library.single(), again.album)
        assets.duringImport = { library = emptyList() }
        assertEquals(OnlineAlbumArtworkAssignmentProblem.ALBUM_CHANGED, accept(again).await().problem())
        assertEquals(1, assets.imported.size)
        assertStored()
        assertPreviewReleased()
    }

    @Test fun anotherAlbumInTheSamePlaceCannotBeReviewed() = assignerTest {
        val preview = preview()
        library = identities(listOf(song(31, FOLDER, album = "Another Album", artist = "Someone Else", title = "Other")))
        assertEquals(OnlineAlbumArtworkAssignmentProblem.ALBUM_CHANGED, assigner.review(preview, FRONT).problem())
        library = emptyList()
        assertEquals(OnlineAlbumArtworkAssignmentProblem.ALBUM_CHANGED, assigner.review(preview, FRONT).problem())
    }

    // --- Manual changes ---------------------------------------------------------------------------------------

    @Test fun aManualChangeMadeDuringTheImportWins() = assignerTest {
        lateinit var manual: AlbumArtworkAssignment
        assets.duringImport = { runBlocking { manual = (changeManually(FRONT) as AlbumArtworkChangeOutcome.Assigned).assignment } }
        assertEquals(OnlineAlbumArtworkAssignmentProblem.EXISTING_ARTWORK_CHANGED, accept(reviewed()).await().problem())
        assertStored(manual)
        assertPreviewReleased()
    }

    @Test fun aLaterChoiceForTheSideSupersedesTheSaveBeforeItHasWrittenAnything() = assignerTest {
        given(row(FRONT, "old.image"))
        transactions.beforeCommit = { replacements.begin(key(FRONT)) }
        assertEquals(OnlineAlbumArtworkAssignmentProblem.REPLACED_CONCURRENTLY, accept(reviewed()).await().problem())
        assertEquals(listOf("FRONT:front-new-1.image"), assets.deleted.toList())
        assertStored(row(FRONT, "old.image"))
        assertPreviewReleased()
    }

    @Test fun confirmingSupersedesAnEarlierManualChangeStillInProgress() = assignerTest {
        val earlier = replacements.begin(key(FRONT))
        val saved = accept(reviewed()).await().saved()
        assertEquals(AlbumArtworkChangeOutcome.Superseded, changeManually(FRONT, earlier))
        assertStored(saved)
    }

    @Test fun changesOfTheOtherSideDoNotInterfere() = assignerTest {
        given(row(BACK, "old-back.image"))
        lateinit var back: AlbumArtworkAssignment
        assets.duringImport = { runBlocking { back = (changeManually(BACK) as AlbumArtworkChangeOutcome.Assigned).assignment } }
        assertStored(accept(reviewed()).await().saved(), back)
    }

    // --- Authorization ------------------------------------------------------------------------------------------

    @Test fun revocationEndsAReviewForGood() = assignerTest {
        given(row(FRONT, "old.image"))
        val review = reviewed()
        env.policy.setFeatureEnabled(feature, false)
        env.policy.setFeatureEnabled(feature, true)
        assertEquals(OnlineAlbumArtworkAssignmentProblem.NOT_AUTHORIZED, accept(review).await().problem())
        assertEquals(OnlineAlbumArtworkAssignmentProblem.NOT_AUTHORIZED, assigner.review(review.preview, FRONT).problem())
        assertTrue(assets.imported.isEmpty())
        assertStored(row(FRONT, "old.image"))
        assertPreviewReleased()
    }

    @Test fun revocationDuringTheImportSavesNothingEvenIfAccessReturns() {
        listOf(false, true).forEach { returns ->
            assignerTest {
                given(row(FRONT, "old.image"))
                assets.duringImport = {
                    runBlocking {
                        env.policy.setFeatureEnabled(feature, false)
                        if (returns) env.policy.setFeatureEnabled(feature, true)
                    }
                }
                assertEquals(OnlineAlbumArtworkAssignmentProblem.NOT_AUTHORIZED, accept(reviewed()).await().problem())
                assertEquals(listOf("FRONT:front-new-1.image"), assets.deleted.toList())
                assertStored(row(FRONT, "old.image"))
                assertPreviewReleased()
            }
        }
    }

    @Test fun revocationAtTheCommitBoundarySavesNothing() = assignerTest {
        given(row(FRONT, "old.image"))
        transactions.beforeCommit = { env.policy.disableOnlineFeatures() }
        assertEquals(OnlineAlbumArtworkAssignmentProblem.NOT_AUTHORIZED, accept(reviewed()).await().problem())
        assertEquals(listOf("FRONT:front-new-1.image"), assets.deleted.toList())
        assertStored(row(FRONT, "old.image"))
        assertPreviewReleased()
    }

    @Test fun revocationAfterTheCommitKeepsAndReportsTheSavedArtwork() = assignerTest {
        given(row(FRONT, "old.image"))
        transactions.afterCommit = { env.policy.disableOnlineFeatures() }
        val saved = accept(reviewed()).await().saved()
        assertEquals(listOf("FRONT:old.image"), assets.deleted.toList())
        assertStored(saved)
        assertPreviewReleased()
    }

    // --- Cancellation ---------------------------------------------------------------------------------------------

    @Test fun aCancelledImportIsReportedOnlyAfterItsCleanup() = assignerTest {
        given(row(FRONT, "old.image"))
        val gate = ImportGate(assets)
        val saving = accept(reviewed())
        gate.entered.await()
        val reportedEarly = CompletableDeferred<Boolean>()
        assets.onDelete = { reportedEarly.complete(saving.isCompleted) }
        assigner.cancel()
        assertFalse("The import is still running", saving.isCompleted)
        gate.release()

        assertEquals(OnlineAlbumArtworkAssignmentProblem.CANCELLED, saving.await().problem())
        assertPreviewReleased()
        assertFalse(reportedEarly.await())
        assertEquals(listOf("FRONT:front-new-1.image"), assets.deleted.toList())
        assertStored(row(FRONT, "old.image"))
    }

    @Test fun cancellingAtTheCommitBoundarySavesNothing() = assignerTest {
        given(row(FRONT, "old.image"))
        transactions.beforeCommit = { assigner.cancel() }
        assertEquals(OnlineAlbumArtworkAssignmentProblem.CANCELLED, accept(reviewed()).await().problem())
        assertEquals(listOf("FRONT:front-new-1.image"), assets.deleted.toList())
        assertStored(row(FRONT, "old.image"))
        assertPreviewReleased()
    }

    @Test fun cancellingAfterTheCommitKeepsAndReportsTheSavedArtwork() = assignerTest {
        given(row(FRONT, "old.image"))
        transactions.afterCommit = { assigner.cancel() }
        val saved = accept(reviewed()).await().saved()
        assertEquals(listOf("FRONT:old.image"), assets.deleted.toList())
        assertStored(saved)
        assertPreviewReleased()
    }

    @Test fun theOwnersEndCountsAsACancellationOnlyBeforeTheCommit() {
        assignerTest {
            transactions.beforeCommit = { scope.cancel() }
            assertEquals(OnlineAlbumArtworkAssignmentProblem.CANCELLED, accept(reviewed()).await().problem())
            assertStored()
            assertPreviewReleased()
        }
        assignerTest {
            transactions.afterCommit = { scope.cancel() }
            assertStored(accept(reviewed()).await().saved())
            assertPreviewReleased()
        }
    }

    @Test fun clearingTemporaryDataEndsTheReviewOrTheSave() = assignerTest {
        val review = reviewed()
        assertTrue(env.manager.hasTemporaryData)
        assertTrue(env.manager.clearTemporaryData())
        assertEquals(OnlineAlbumArtworkAssignmentProblem.STALE_REVIEW, accept(review).await().problem())

        assets.duringImport = { env.manager.clearTemporaryData() }
        assertEquals(OnlineAlbumArtworkAssignmentProblem.CANCELLED, accept(reviewed()).await().problem())
        assertEquals(assets.imported.toList(), assets.deleted.toList())
        assertStored()
        assertPreviewReleased()
        assertFalse(env.manager.hasTemporaryData)
    }

    // --- Duplicates and storage --------------------------------------------------------------------------------------

    @Test fun aRepeatedConfirmationNeverSavesTwice() = assignerTest {
        val gate = ImportGate(assets)
        val review = reviewed()
        val first = accept(review)
        gate.entered.await()
        assertEquals(OnlineAlbumArtworkAssignmentProblem.SAVE_IN_PROGRESS, accept(review).await().problem())
        assertEquals(OnlineAlbumArtworkAssignmentProblem.SAVE_IN_PROGRESS, assigner.review(review.preview, BACK).problem())
        gate.release()
        val saved = first.await().saved()
        assertEquals(OnlineAlbumArtworkAssignmentProblem.STALE_REVIEW, accept(review).await().problem())
        assertEquals(1, assets.imported.size)
        assertStored(saved)
    }

    @Test fun simultaneousConfirmationsSaveOnce() = assignerTest {
        val review = reviewed()
        val outcomes = coroutineScope { List(8) { async(Dispatchers.Default) { accept(review).await() } }.awaitAll() }
        val saved = outcomes.filterIsInstance<OnlineAlbumArtworkSaveOutcome.Saved>().single()
        assertEquals(1, assets.imported.size)
        assertStored(saved.assignment)
    }

    @Test fun aFailedWriteKeepsThePreviousArtwork() = assignerTest {
        given(row(FRONT, "old.image"))
        transactions.beforeCommit = { throw IOException("disk full") }
        assertEquals(OnlineAlbumArtworkAssignmentProblem.STORAGE_FAILED, accept(reviewed()).await().problem())
        assertEquals(listOf("FRONT:front-new-1.image"), assets.deleted.toList())
        assertStored(row(FRONT, "old.image"))
        assertPreviewReleased()
    }

    @Test fun savedArtworkThatCannotBeReadIsNeverAssumedAbsent() = assignerTest {
        val preview = preview()
        transactions.unavailable = true
        assertEquals(OnlineAlbumArtworkAssignmentProblem.STORAGE_FAILED, assigner.review(preview, FRONT).problem())
        transactions.unavailable = false
        val review = review(preview)
        transactions.unavailable = true
        assertEquals(OnlineAlbumArtworkAssignmentProblem.STORAGE_FAILED, accept(review).await().problem())
        assertTrue(assets.imported.isEmpty())
        assertTrue("Nothing was claimed for it", preview.isAvailable)
    }

    @Test fun theNewAssetIsLeasedUntilItIsCommitted() = assignerTest {
        val leased = CompletableDeferred<Boolean>()
        assets.duringImport = { leased.complete(AlbumArtworkAssetLeases.isLeased(it)) }
        val saved = accept(reviewed()).await().saved()
        assertTrue(leased.await())
        assertFalse(AlbumArtworkAssetLeases.isLeased(saved.assetReference))
    }

    // --- Sources ------------------------------------------------------------------------------------------------------

    @Test fun imagesOfASourceThisBuildDoesNotOfferCannotBeSaved() {
        assertFalse(OnlineAlbumArtworkFeatureAvailability.PROVIDER_APPROVED_FOR_RELEASE)
        // A real provider's image: neither named as the development source nor beside a synthetic one.
        val real = FakeOnlineAlbumArtworkSource()
        listOf(real, syntheticSource()).forEach { development ->
            val availability = OnlineAlbumArtworkFeatureAvailability.decide(providerApproved = false, development = development)
            assignerTest(FakeOnlineAlbumArtworkSource(), availability) {
                assertEquals(OnlineAlbumArtworkAssignmentProblem.SOURCE_NOT_AVAILABLE, assigner.review(preview(), FRONT).problem())
                assertStored()
            }
        }
        // A synthetic image in a build without a development source.
        assignerTest(availability = OnlineAlbumArtworkFeatureAvailability.Unavailable) {
            assertEquals(OnlineAlbumArtworkAssignmentProblem.SOURCE_NOT_AVAILABLE, assigner.review(preview(), FRONT).problem())
        }
    }

    @Test fun savedSyntheticArtworkStaysMarkedAsSynthetic() = assignerTest {
        val provenance = accept(reviewed()).await().saved().provenance!!
        assertTrue(provenance.isSynthetic)
        assertNull("It has no catalog entry to link to", provenance.catalogReference)
    }

    private companion object {
        const val FOLDER = "Music/Artist/Album"
    }
}
