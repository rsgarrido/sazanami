package io.github.rsgarrido.sazanami.online.artistpictureassignment

import io.github.rsgarrido.sazanami.data.ArtistPictureAssignment
import io.github.rsgarrido.sazanami.data.ArtistPictureBaseline
import io.github.rsgarrido.sazanami.data.ArtistPictureReplacementState
import io.github.rsgarrido.sazanami.data.ArtistPictureRepository
import io.github.rsgarrido.sazanami.data.ArtistPictureWriteResult
import io.github.rsgarrido.sazanami.data.FakeArtistPictureStorage
import io.github.rsgarrido.sazanami.data.SavedArtistPictureLicenseFamily
import io.github.rsgarrido.sazanami.data.SavedArtistPictureTransformation
import io.github.rsgarrido.sazanami.data.artistIdentity
import io.github.rsgarrido.sazanami.data.visual.ImportedVisualAsset
import io.github.rsgarrido.sazanami.data.visual.VisualAssetIdentity
import io.github.rsgarrido.sazanami.data.visual.VisualAssetOwnerType
import io.github.rsgarrido.sazanami.data.visual.VisualAssetReplacementCoordinator
import io.github.rsgarrido.sazanami.online.FakeOnlineHttpExchange
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureAssetStore
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureEligibility
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureOption
import io.github.rsgarrido.sazanami.online.artistpictures.MusicBrainzWikimediaArtistPictureSource
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.ARTIST
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.ENTITY
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.file
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.info
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.png
import io.github.rsgarrido.sazanami.online.onlineClientTest
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OnlineArtistPictureAssignerTest {
    @get:Rule val folder = TemporaryFolder()

    private val target = artistIdentity("Synthetic Artist")
    private val key = target.key
    private val manualReference = "artist-$key-manual.image"

    /** Records imports and deletions like the visual asset store, without decoding. */
    private inner class RecordingStore : ArtistPictureAssetStore {
        val imported = CopyOnWriteArrayList<String>()
        val deleted = CopyOnWriteArrayList<String>()
        var onImport: () -> Unit = {}

        override fun importFile(ownerKey: String, source: File): ImportedVisualAsset {
            val reference = "artist-$ownerKey-online-${imported.size + 1}.image"
            imported += reference
            onImport()
            return ImportedVisualAsset(
                VisualAssetIdentity(VisualAssetOwnerType.ARTIST_IMAGE, ownerKey, reference),
                reference,
                File(folder.root, "thumbnail.webp"),
                File(folder.root, "display.webp")
            )
        }

        override fun delete(ownerKey: String, reference: String) {
            deleted += reference
        }
    }

    /** The real repository's guarded commit, with hooks around it. */
    private class HookedAssignments(private val repository: ArtistPictureRepository) : ArtistPictureAssignments {
        private val delegate = RepositoryArtistPictureAssignments(repository)
        var beforeCommit: suspend () -> Unit = {}
        var afterCommit: suspend () -> Unit = {}

        override suspend fun read(artistKey: String): ArtistPictureReplacementState = delegate.read(artistKey)

        override suspend fun commit(
            assignment: ArtistPictureAssignment,
            baseline: ArtistPictureBaseline,
            guard: () -> Boolean
        ): ArtistPictureWriteResult {
            beforeCommit()
            return delegate.commit(assignment, baseline, guard).also { afterCommit() }
        }
    }

    private class Fixture(
        val env: OnlineClientTestEnvironment,
        val storage: FakeArtistPictureStorage,
        val repository: ArtistPictureRepository,
        val assignments: HookedAssignments,
        val replacements: VisualAssetReplacementCoordinator,
        val assigner: OnlineArtistPictureAssigner
    ) {
        @Volatile var folderArtwork: String? = null
        val requests: Int get() = env.connector.requests.size
    }

    private val option: ArtistPictureOption = (ArtistPictureEligibility.evaluate(
        MusicBrainzWikimediaArtistPictureSource.SOURCE_ID, ARTIST, ENTITY, info(file("Synthetic portrait.jpg"))
    ) as ArtistPictureEligibility.Decision.Eligible).option

    private val store = RecordingStore()

    private fun assignerTest(block: suspend Fixture.() -> Unit) = onlineClientTest(folder.root) { env ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val storage = FakeArtistPictureStorage()
            val repository = ArtistPictureRepository(storage, storage)
            val assignments = HookedAssignments(repository)
            val replacements = VisualAssetReplacementCoordinator()
            lateinit var fixture: Fixture
            val assigner = OnlineArtistPictureAssigner(
                manager = env.manager,
                source = MusicBrainzWikimediaArtistPictureSource,
                assignments = assignments,
                assets = store,
                folderArtwork = { fixture.folderArtwork },
                scope = scope,
                replacements = replacements,
                clock = { OnlineClientTestEnvironment.NOW },
                ioDispatcher = Dispatchers.IO
            )
            fixture = Fixture(env, storage, repository, assignments, replacements, assigner)
            fixture.block()
        } finally {
            scope.cancel()
        }
    }

    private fun Fixture.respondWithImage() =
        env.respond({ FakeOnlineHttpExchange(headers = mapOf("Content-Type" to "image/png"), body = png(1280, 960)) })

    private suspend fun Fixture.assignManualPicture() =
        repository.upsert(ArtistPictureAssignment(key, target.normalizedName, manualReference, 1L))

    private fun ArtistPictureAssignmentOutcome.problem(): ArtistPictureAssignmentProblem? =
        (this as? ArtistPictureAssignmentOutcome.NotAssigned)?.problem

    private fun ArtistPictureAssignmentOutcome.confirmation(): ArtistPictureReplacementConfirmation {
        assertTrue("Expected a confirmation, got $this", this is ArtistPictureAssignmentOutcome.ConfirmationRequired)
        return (this as ArtistPictureAssignmentOutcome.ConfirmationRequired).confirmation
    }

    private fun ArtistPictureAssignmentOutcome.assigned(): ArtistPictureAssignmentOutcome.Assigned {
        assertTrue("Expected an assignment, got $this", this is ArtistPictureAssignmentOutcome.Assigned)
        return this as ArtistPictureAssignmentOutcome.Assigned
    }

    // --- Assignment and persistence ------------------------------------------------------------

    @Test fun anArtistWithoutAPictureIsAssignedWithItsCompleteProvenance() = assignerTest {
        respondWithImage()
        val assigned = assigner.assign(target, option).await().assigned()

        assertEquals(1, requests)
        val saved = repository.get(key)!!
        assertEquals(assigned.assetReference, saved.assetReference)
        assertEquals(store.imported.single(), saved.assetReference)
        assertEquals(assigned.provenance, saved.provenance)
        val provenance = saved.provenance!!
        assertEquals(SavedArtistPictureLicenseFamily.CC_BY_SA, provenance.licenseFamily)
        assertEquals("4.0", provenance.licenseVersion)
        assertEquals("Synthetic Photographer", provenance.author)
        assertTrue(provenance.attributionRequired)
        assertEquals(ARTIST.value, provenance.musicBrainzArtistId)
        assertEquals(ENTITY.value, provenance.wikidataEntityId)
        assertEquals("image/png", provenance.retrievedMediaType)
        assertEquals(SavedArtistPictureTransformation.REENCODED_BY_APP, provenance.transformations.last())
        assertTrue(store.deleted.isEmpty())
        assertEquals(0, env.manager.staging().stagedCount)
    }

    @Test fun unknownArtistsAndForeignOptionsAreRefusedWithoutRequests() = assignerTest {
        val unknown = artistIdentity("")
        assertEquals(ArtistPictureAssignmentProblem.UNSUPPORTED_ARTIST, assigner.assign(unknown, option).await().problem())
        val synthetic = (ArtistPictureEligibility.evaluate("synthetic", ARTIST, ENTITY, info(file("Synthetic portrait.jpg")))
            as ArtistPictureEligibility.Decision.Eligible).option
        assertEquals(ArtistPictureAssignmentProblem.OPTION_FROM_ANOTHER_SOURCE, assigner.assign(target, synthetic).await().problem())
        assertEquals(0, requests)
        assertNull(repository.get(key))
    }

    @Test fun withoutAuthorizationNothingIsRequestedOrStored() = assignerTest {
        env.policy.setFeatureEnabled(OnlineFeature.ARTIST_PICTURES, false)
        assertEquals(ArtistPictureAssignmentProblem.NOT_AUTHORIZED, assigner.assign(target, option).await().problem())
        assertEquals(0, requests)
        assertTrue(store.imported.isEmpty())
    }

    // --- Confirmation --------------------------------------------------------------------------

    @Test fun replacingAManualPictureNeedsConfirmationBeforeAnyRequest() = assignerTest {
        assignManualPicture()
        val confirmation = assigner.assign(target, option).await().confirmation()
        assertEquals(setOf(ExistingArtistPicture.MANUAL_PICTURE), confirmation.existing)
        assertEquals(0, requests)
        assertTrue(store.imported.isEmpty())

        respondWithImage()
        val assigned = assigner.confirm(confirmation).await().assigned()
        assertEquals(1, requests)
        assertEquals(assigned.assetReference, repository.get(key)!!.assetReference)
        // Only the replaced app-owned copy is deleted.
        assertEquals(listOf(manualReference), store.deleted)
    }

    @Test fun replacingAnOnlinePictureNeedsConfirmationToo() = assignerTest {
        respondWithImage()
        val first = assigner.assign(target, option).await().assigned()
        val confirmation = assigner.assign(target, option).await().confirmation()
        assertEquals(setOf(ExistingArtistPicture.ONLINE_PICTURE), confirmation.existing)
        // Past the provider's minimum request interval.
        env.clock.advance(60_000L)
        respondWithImage()
        val second = assigner.confirm(confirmation).await().assigned()
        assertEquals(second.assetReference, repository.get(key)!!.assetReference)
        assertEquals(listOf(first.assetReference), store.deleted)
    }

    @Test fun folderArtworkIsAnExistingPictureAndIsNeverDeleted() = assignerTest {
        folderArtwork = "folder-artwork:revision-1"
        val confirmation = assigner.assign(target, option).await().confirmation()
        assertEquals(setOf(ExistingArtistPicture.FOLDER_ARTWORK), confirmation.existing)
        assertEquals(0, requests)

        respondWithImage()
        assigner.confirm(confirmation).await().assigned()
        assertTrue("Folder artwork is the user's file", store.deleted.isEmpty())
        assertEquals("folder-artwork:revision-1", folderArtwork)
    }

    @Test fun confirmationsAreSingleUseAndEndWithDismissalOrANewSelection() = assignerTest {
        assignManualPicture()
        val dismissed = assigner.assign(target, option).await().confirmation()
        assigner.dismiss(dismissed)
        assertEquals(ArtistPictureAssignmentProblem.STALE_CONFIRMATION, assigner.confirm(dismissed).await().problem())

        val superseded = assigner.assign(target, option).await().confirmation()
        val current = assigner.assign(target, option).await().confirmation()
        assertEquals(ArtistPictureAssignmentProblem.STALE_CONFIRMATION, assigner.confirm(superseded).await().problem())
        assertEquals(0, requests)

        respondWithImage()
        assigner.confirm(current).await().assigned()
        assertEquals(ArtistPictureAssignmentProblem.STALE_CONFIRMATION, assigner.confirm(current).await().problem())
        assertEquals(1, requests)
    }

    @Test fun aPictureChangedSinceTheConfirmationMakesItStale() = assignerTest {
        assignManualPicture()
        val confirmation = assigner.assign(target, option).await().confirmation()
        repository.upsert(ArtistPictureAssignment(key, target.normalizedName, "artist-$key-other.image", 2L))
        assertEquals(ArtistPictureAssignmentProblem.EXISTING_PICTURE_CHANGED, assigner.confirm(confirmation).await().problem())

        val again = assigner.assign(target, option).await().confirmation()
        folderArtwork = "folder-artwork:revision-2"
        assertEquals(ArtistPictureAssignmentProblem.EXISTING_PICTURE_CHANGED, assigner.confirm(again).await().problem())

        assertEquals(0, requests)
        assertEquals("artist-$key-other.image", repository.get(key)!!.assetReference)
        assertTrue(store.deleted.isEmpty())
    }

    @Test fun aRestoreSinceTheConfirmationMakesItStale() = assignerTest {
        assignManualPicture()
        val confirmation = assigner.assign(target, option).await().confirmation()
        storage.epoch = "restored"
        assertEquals(ArtistPictureAssignmentProblem.BACKUP_RESTORED, assigner.confirm(confirmation).await().problem())
        assertEquals(0, requests)
    }

    @Test fun revocationMakesAConfirmationStaleEvenIfAccessReturns() = assignerTest {
        assignManualPicture()
        val confirmation = assigner.assign(target, option).await().confirmation()
        env.policy.setFeatureEnabled(OnlineFeature.ARTIST_PICTURES, false)
        env.policy.setFeatureEnabled(OnlineFeature.ARTIST_PICTURES, true)
        val problem = assigner.confirm(confirmation).await().problem()
        assertTrue(
            "Expected a stale or unauthorized confirmation, got $problem",
            problem == ArtistPictureAssignmentProblem.STALE_CONFIRMATION || problem == ArtistPictureAssignmentProblem.NOT_AUTHORIZED
        )
        assertEquals(0, requests)
        assertEquals(manualReference, repository.get(key)!!.assetReference)
    }

    // --- Cancellation, revocation and concurrency ---------------------------------------------

    @Test fun cancellingBeforeTheCommitDeletesOnlyTheNewAsset() = assignerTest {
        assignManualPicture()
        val confirmation = assigner.assign(target, option).await().confirmation()
        respondWithImage()
        store.onImport = { assigner.cancel() }
        assertEquals(ArtistPictureAssignmentProblem.CANCELLED, assigner.confirm(confirmation).await().problem())
        // The outcome is reported only after the cancelled operation has cleaned up after itself.
        assertEquals(1, store.imported.size)
        assertEquals(store.imported, store.deleted)
        assertTrue(manualReference !in store.deleted)
        val kept = repository.get(key)!!
        assertEquals(manualReference, kept.assetReference)
        assertNull(kept.provenance)
        assertEquals(0, env.manager.staging().stagedCount)
    }

    @Test fun cancellingAtTheCommitBoundaryDeletesOnlyTheNewAsset() = assignerTest {
        assignManualPicture()
        val confirmation = assigner.assign(target, option).await().confirmation()
        respondWithImage()
        // Cancelled after the import, while the commit is about to check its guard.
        assignments.beforeCommit = { assigner.cancel() }
        assertEquals(ArtistPictureAssignmentProblem.CANCELLED, assigner.confirm(confirmation).await().problem())
        assertEquals(1, store.imported.size)
        assertEquals(store.imported, store.deleted)
        assertTrue(manualReference !in store.deleted)
        val kept = repository.get(key)!!
        assertEquals(manualReference, kept.assetReference)
        assertNull(kept.provenance)
        assertEquals(0, env.manager.staging().stagedCount)
    }

    @Test fun cancellingAfterTheCommitKeepsAndReportsTheSavedPicture() = assignerTest {
        assignManualPicture()
        val confirmation = assigner.assign(target, option).await().confirmation()
        respondWithImage()
        // Cancelled once the write has happened, before the attempt has recorded it.
        assignments.afterCommit = { assigner.cancel() }
        val assigned = assigner.confirm(confirmation).await().assigned()
        val saved = repository.get(key)!!
        assertEquals(store.imported.single(), saved.assetReference)
        assertEquals(assigned.assetReference, saved.assetReference)
        assertEquals(assigned.provenance, saved.provenance)
        // Only the replaced manual picture is deleted, never the committed one.
        assertEquals(listOf(manualReference), store.deleted.toList())
        assertEquals(0, env.manager.staging().stagedCount)
    }

    @Test fun revocationBeforeTheCommitAssignsNothing() = assignerTest {
        respondWithImage()
        store.onImport = { runBlocking { env.policy.disableOnlineFeatures() } }
        assertEquals(ArtistPictureAssignmentProblem.NOT_AUTHORIZED, assigner.assign(target, option).await().problem())
        assertNull(repository.get(key))
        assertEquals(store.imported, store.deleted)
    }

    @Test fun revocationAtTheCommitBoundaryAssignsNothing() = assignerTest {
        respondWithImage()
        assignments.beforeCommit = { env.policy.disableOnlineFeatures() }
        assertEquals(ArtistPictureAssignmentProblem.NOT_AUTHORIZED, assigner.assign(target, option).await().problem())
        assertNull(repository.get(key))
        assertEquals(store.imported, store.deleted)
    }

    @Test fun aSavedPictureStaysAvailableAfterOnlineAccessIsDisabled() = assignerTest {
        respondWithImage()
        assignments.afterCommit = { env.policy.disableOnlineFeatures() }
        val assigned = assigner.assign(target, option).await().assigned()
        val saved = repository.get(key)!!
        assertEquals(assigned.assetReference, saved.assetReference)
        assertNotNull(saved.provenance)
        assertTrue("A committed picture is never cleaned up", store.deleted.isEmpty())
        // Clearing temporary online data does not touch saved pictures either.
        env.manager.clearTemporaryData()
        assertEquals(assigned.assetReference, repository.get(key)!!.assetReference)
        assertTrue(store.deleted.isEmpty())
    }

    @Test fun aConcurrentManualReplacementWinsAndKeepsItsPicture() = assignerTest {
        respondWithImage()
        // The manual picker replaces the picture while the online one is being imported.
        store.onImport = {
            replacements.begin(key)
            runBlocking { assignManualPicture() }
        }
        assertEquals(ArtistPictureAssignmentProblem.REPLACED_CONCURRENTLY, assigner.assign(target, option).await().problem())
        assertEquals(manualReference, repository.get(key)!!.assetReference)
        assertNull(repository.get(key)!!.provenance)
        assertEquals(store.imported, store.deleted)
        assertTrue(manualReference !in store.deleted)
    }

    @Test fun aNewerReplacementOfTheSameArtistSupersedesTheCommit() = assignerTest {
        respondWithImage()
        // A removal or newer change started, but has not written anything yet.
        assignments.beforeCommit = { replacements.invalidate(key) }
        assertEquals(ArtistPictureAssignmentProblem.REPLACED_CONCURRENTLY, assigner.assign(target, option).await().problem())
        assertNull(repository.get(key))
        assertEquals(store.imported, store.deleted)
    }

    @Test fun aRestoreDuringTheDownloadIsDetectedAtTheCommit() = assignerTest {
        respondWithImage()
        store.onImport = { storage.epoch = "restored" }
        assertEquals(ArtistPictureAssignmentProblem.BACKUP_RESTORED, assigner.assign(target, option).await().problem())
        assertNull(repository.get(key))
        assertEquals(store.imported, store.deleted)
    }

    @Test fun onlyOneAssignmentRunsAtATime() = assignerTest {
        respondWithImage()
        var second: ArtistPictureAssignmentOutcome? = null
        store.onImport = { second = runBlocking { assigner.assign(target, option).await() } }
        assigner.assign(target, option).await().assigned()
        assertEquals(ArtistPictureAssignmentProblem.ASSIGNMENT_IN_PROGRESS, second?.problem())
        assertEquals(1, requests)
    }

    @Test fun storedProvenanceMatchesTheDownloadedPicture() = assignerTest {
        respondWithImage()
        val assigned = assigner.assign(target, option).await().assigned()
        val provenance = assigned.provenance
        assertEquals(option.provenance.descriptionPageUrl, provenance.sourcePageUrl)
        assertEquals(option.file.value, provenance.commonsFileName)
        assertEquals(1280, provenance.retrievedWidth)
        assertEquals(960, provenance.retrievedHeight)
        assertEquals(OnlineClientTestEnvironment.NOW, provenance.retrievedAtEpochMillis)
        assertEquals(64, provenance.retrievedSha256.length)
    }
}
