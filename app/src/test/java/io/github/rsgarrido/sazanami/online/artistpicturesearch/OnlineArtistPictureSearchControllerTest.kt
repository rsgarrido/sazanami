package io.github.rsgarrido.sazanami.online.artistpicturesearch

import io.github.rsgarrido.sazanami.data.ArtistPictureAssignment
import io.github.rsgarrido.sazanami.data.ArtistPictureBaseline
import io.github.rsgarrido.sazanami.data.ArtistPictureRepository
import io.github.rsgarrido.sazanami.data.ArtistPictureWriteResult
import io.github.rsgarrido.sazanami.data.FakeArtistPictureStorage
import io.github.rsgarrido.sazanami.data.artistIdentity
import io.github.rsgarrido.sazanami.data.visual.ImportedVisualAsset
import io.github.rsgarrido.sazanami.data.visual.VisualAssetIdentity
import io.github.rsgarrido.sazanami.data.visual.VisualAssetOwnerType
import io.github.rsgarrido.sazanami.data.visual.VisualAssetReplacementCoordinator
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.artistpictureassignment.ArtistPictureAssignmentProblem
import io.github.rsgarrido.sazanami.online.artistpictureassignment.ArtistPictureAssignments
import io.github.rsgarrido.sazanami.online.artistpictureassignment.ExistingArtistPicture
import io.github.rsgarrido.sazanami.online.artistpictureassignment.OnlineArtistPictureAssigner
import io.github.rsgarrido.sazanami.online.artistpictureassignment.RepositoryArtistPictureAssignments
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureAssetStore
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.ARTIST
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.OTHER_ARTIST
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.file
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.info
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.png
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureUnavailability
import io.github.rsgarrido.sazanami.online.artistpictures.FakeArtistPictureSource
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistCandidate
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistSearchPage
import io.github.rsgarrido.sazanami.online.onlineClientTest
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OnlineArtistPictureSearchControllerTest {
    @get:Rule val folder = TemporaryFolder()

    private val target = artistIdentity("Synthetic Artist")
    private val other = artistIdentity("Another Synthetic Artist")
    private val portrait = file("Synthetic portrait.jpg")

    private class RecordingStore(private val root: File) : ArtistPictureAssetStore {
        val imported = CopyOnWriteArrayList<String>()
        val deleted = CopyOnWriteArrayList<String>()

        /** When set, an import signals [importStarted] and then waits for this latch. */
        @Volatile var importGate: CountDownLatch? = null
        val importStarted = CountDownLatch(1)

        override fun importFile(ownerKey: String, source: File): ImportedVisualAsset {
            importGate?.let { gate ->
                importStarted.countDown()
                check(gate.await(10, TimeUnit.SECONDS)) { "Import gate was never opened" }
            }
            val reference = "artist-$ownerKey-online-${imported.size + 1}.image"
            imported += reference
            return ImportedVisualAsset(
                VisualAssetIdentity(VisualAssetOwnerType.ARTIST_IMAGE, ownerKey, reference),
                reference,
                File(root, "thumbnail.webp"),
                File(root, "display.webp")
            )
        }

        override fun delete(ownerKey: String, reference: String) {
            deleted += reference
        }
    }

    private class Fixture(
        val env: OnlineClientTestEnvironment,
        val source: FakeArtistPictureSource,
        val repository: ArtistPictureRepository,
        val store: RecordingStore,
        val controller: OnlineArtistPictureSearchController
    ) {
        @Volatile var folderArtwork: String? = null
        @Volatile var decoder = ArtistPicturePreviewDecoder { _, _ -> ArtistPicturePreview("preview", 640, 480) }

        /** Runs right after the assignment's write transaction, still inside the commit. */
        @Volatile var afterCommit: (suspend () -> Unit)? = null
        val state: ArtistPictureSearchState get() = controller.state.value
        fun count(call: String) = source.calls.count { it == call }
    }

    private fun candidate(id: MusicBrainzId, name: String, disambiguation: String? = null) =
        MusicBrainzArtistCandidate(id, name, null, disambiguation, "Group", "GB", null, "1990", null, false, 100)

    private fun page(vararg candidates: MusicBrainzArtistCandidate, skipped: Int = 0, truncated: Boolean = false) =
        OnlineCatalogResult.Found(MusicBrainzArtistSearchPage(candidates.toList(), candidates.size, skipped, truncated))

    private fun searchTest(block: suspend Fixture.() -> Unit) = onlineClientTest(folder.root) { env ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val source = FakeArtistPictureSource().apply {
                search = { _, _ -> page(candidate(ARTIST, "Synthetic Artist", "synthetic test group"), candidate(OTHER_ARTIST, "Synthetic Artist")) }
                statesFiles(portrait.value)
                infos = listOf(info(portrait))
                download = { operation, _ -> OnlineCatalogResult.Found(operation.stageLocal(png(1280, 960), "image/png")!!) }
            }
            val storage = FakeArtistPictureStorage()
            val repository = ArtistPictureRepository(storage, storage)
            val store = RecordingStore(folder.root)
            lateinit var fixture: Fixture
            val assigner = OnlineArtistPictureAssigner(
                manager = env.manager,
                source = source,
                assignments = object : ArtistPictureAssignments {
                    private val delegate = RepositoryArtistPictureAssignments(repository)

                    override suspend fun read(artistKey: String) = delegate.read(artistKey)

                    override suspend fun commit(
                        assignment: ArtistPictureAssignment,
                        baseline: ArtistPictureBaseline,
                        guard: () -> Boolean
                    ): ArtistPictureWriteResult = delegate.commit(assignment, baseline, guard).also { fixture.afterCommit?.invoke() }
                },
                assets = store,
                folderArtwork = { fixture.folderArtwork },
                scope = scope,
                replacements = VisualAssetReplacementCoordinator(),
                clock = { OnlineClientTestEnvironment.NOW },
                ioDispatcher = Dispatchers.IO
            )
            val controller = OnlineArtistPictureSearchController(
                manager = env.manager,
                source = source,
                assigner = assigner,
                previews = { file, maxDimension -> fixture.decoder.decode(file, maxDimension) },
                scope = scope,
                ioDispatcher = Dispatchers.IO
            )
            fixture = Fixture(env, source, repository, store, controller)
            fixture.block()
        } finally {
            scope.cancel()
        }
    }

    private suspend fun Fixture.searchAndWait(text: String = "Synthetic Artist"): ArtistSearchStatus {
        controller.search(text)
        env.eventually { state.search !is ArtistSearchStatus.Searching && state.search != ArtistSearchStatus.Idle }
        return state.search
    }

    private suspend fun Fixture.selectAndWait(artist: MusicBrainzId = ARTIST): ArtistPicturesStatus {
        assertTrue(controller.selectArtist(artist))
        env.eventually { state.pictures != ArtistPicturesStatus.Loading }
        return state.pictures
    }

    private suspend fun Fixture.inspectAndWait(): ArtistPicturePreviewStatus {
        assertTrue(controller.inspect(portrait))
        env.eventually { state.inspection?.preview !is ArtistPicturePreviewStatus.Loading }
        return state.inspection!!.preview
    }

    private suspend fun Fixture.saveAndWait(start: () -> Boolean = controller::save): ArtistPictureSaveStatus {
        assertTrue(start())
        env.eventually { state.save !is ArtistPictureSaveStatus.Saving }
        return state.save
    }

    private suspend fun Fixture.readyToSave() {
        controller.open(target, "Synthetic Artist")
        searchAndWait()
        selectAndWait()
        assertTrue(inspectAndWait() is ArtistPicturePreviewStatus.Ready)
    }

    // --- Explicit search ---------------------------------------------------------------------

    @Test
    fun openingSendsNothingAndPrefillsTheLocalName() = searchTest {
        assertTrue(controller.open(target, "Synthetic Artist"))
        assertEquals("Synthetic Artist", state.target?.displayName)
        assertEquals(ArtistSearchStatus.Idle, state.search)
        delay(50)
        assertEquals(emptyList<String>(), source.calls.toList())
    }

    @Test
    fun unknownArtistCannotBeOpened() = searchTest {
        assertFalse(controller.open(artistIdentity(""), "Unknown"))
        assertNull(state.target)
    }

    @Test
    fun searchShowsTextOnlyResultsAndNeverSelectsOrLooksUpPictures() = searchTest {
        source.search = { _, _ -> page(candidate(ARTIST, "Synthetic Artist")) }
        controller.open(target, "Synthetic Artist")
        val results = searchAndWait("  Synthetic Artist  ") as ArtistSearchStatus.Results
        assertEquals(listOf(ARTIST), results.candidates.map { it.id })
        // Even a single result is not selected, and nothing is looked up for it.
        delay(50)
        assertNull(state.selectedArtist)
        assertEquals(ArtistPicturesStatus.None, state.pictures)
        assertEquals(listOf("search"), source.calls.toList())
        assertEquals(listOf("Synthetic Artist"), source.searchQueries.toList())
    }

    @Test
    fun invalidSearchTextIsNotSent() = searchTest {
        controller.open(target, "Synthetic Artist")
        controller.search("   ")
        assertEquals(OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT, (state.search as ArtistSearchStatus.InvalidQuery).problem)
        assertEquals(0, count("search"))
    }

    @Test
    fun searchingWithoutASessionSendsNothing() = searchTest {
        controller.search("Synthetic Artist")
        delay(50)
        assertEquals(0, count("search"))
    }

    @Test
    fun emptyAndFailedSearchesAreReported() = searchTest {
        controller.open(target, "Synthetic Artist")
        source.search = { _, _ -> page(skipped = 2) }
        assertEquals(2, (searchAndWait() as ArtistSearchStatus.NoResults).skippedRecords)

        source.search = { _, _ -> OnlineCatalogResult.Failed(OnlineCatalogFailure(OnlineCatalogFailureReason.PROVIDER_COOLDOWN)) }
        assertEquals(ArtistPictureSearchFailureKind.COOLDOWN, (searchAndWait() as ArtistSearchStatus.Failed).failure.kind)

        source.search = { _, _ -> OnlineCatalogResult.Failed(OnlineCatalogFailure(OnlineCatalogFailureReason.MALFORMED_RESPONSE)) }
        assertEquals(ArtistPictureSearchFailureKind.RESPONSE, (searchAndWait() as ArtistSearchStatus.Failed).failure.kind)

        source.search = { _, _ -> OnlineCatalogResult.Failed(OnlineCatalogFailure(OnlineCatalogFailureReason.OFFLINE)) }
        assertEquals(ArtistPictureSearchFailureKind.OFFLINE, (searchAndWait() as ArtistSearchStatus.Failed).failure.kind)

        source.search = { _, _ -> error("Synthetic crash") }
        assertEquals(ArtistPictureSearchFailureKind.INTERNAL, (searchAndWait() as ArtistSearchStatus.Failed).failure.kind)
    }

    // --- Cancellation, superseding and retargeting -------------------------------------------

    @Test
    fun aCancelledSearchDiscardsItsLateAnswer() = searchTest {
        val gate = CompletableDeferred<Unit>()
        source.search = { _, _ -> gate.await(); page(candidate(ARTIST, "Synthetic Artist")) }
        controller.open(target, "Synthetic Artist")
        controller.search("Synthetic Artist")
        env.eventually { count("search") == 1 }
        controller.cancelSearch()
        assertEquals(ArtistSearchStatus.Cancelled, state.search)
        gate.complete(Unit)
        delay(100)
        assertEquals(ArtistSearchStatus.Cancelled, state.search)
        assertFalse(controller.selectArtist(ARTIST))
    }

    @Test
    fun aNewSearchSupersedesTheEarlierOne() = searchTest {
        val gate = CompletableDeferred<Unit>()
        source.search = { _, query ->
            if (query.text == "first") gate.await()
            page(candidate(if (query.text == "first") OTHER_ARTIST else ARTIST, query.text))
        }
        controller.open(target, "Synthetic Artist")
        controller.search("first")
        env.eventually { count("search") == 1 }
        val results = searchAndWait("second") as ArtistSearchStatus.Results
        gate.complete(Unit)
        delay(100)
        assertSame(results, state.search)
        assertEquals(listOf(ARTIST), (state.search as ArtistSearchStatus.Results).candidates.map { it.id })
    }

    @Test
    fun retargetingDiscardsTheEarlierSessionAndItsLateResults() = searchTest {
        val gate = CompletableDeferred<Unit>()
        source.search = { _, _ -> gate.await(); page(candidate(ARTIST, "Synthetic Artist")) }
        controller.open(target, "Synthetic Artist")
        controller.search("Synthetic Artist")
        env.eventually { count("search") == 1 }
        controller.open(other, "Another Synthetic Artist")
        gate.complete(Unit)
        delay(100)
        assertEquals(other.key, state.target?.identity?.key)
        assertEquals(ArtistSearchStatus.Idle, state.search)
        assertFalse(controller.selectArtist(ARTIST))
    }

    @Test
    fun closingEndsTheSessionAndIgnoresLatePictures() = searchTest {
        val gate = CompletableDeferred<Unit>()
        source.beforeDetails = { gate.await() }
        controller.open(target, "Synthetic Artist")
        searchAndWait()
        assertTrue(controller.selectArtist(ARTIST))
        env.eventually { count("details") == 1 }
        controller.close()
        gate.complete(Unit)
        delay(100)
        assertNull(state.target)
        assertNull(state.selectedArtist)
        assertEquals(ArtistPicturesStatus.None, state.pictures)
        // The cancelled lookup went no further than the request it was in.
        assertEquals(0, count("files"))
        assertFalse(controller.inspect(portrait))
    }

    // --- Artist selection --------------------------------------------------------------------

    @Test
    fun picturesAreLookedUpOnlyForTheArtistTheUserSelected() = searchTest {
        controller.open(target, "Synthetic Artist")
        searchAndWait()
        assertEquals(0, count("details"))
        val found = selectAndWait(ARTIST) as ArtistPicturesStatus.Found
        assertEquals(listOf(portrait), found.options.map { it.file })
        assertEquals(ARTIST, state.selectedArtist?.id)
        assertEquals(1, count("details"))
        // Nothing is downloaded, previewed or saved until the user chooses a picture.
        assertEquals(0, count("download"))
        assertNull(state.inspection)
    }

    @Test
    fun onlyAnArtistFromTheCurrentResultsCanBeSelected() = searchTest {
        source.search = { _, _ -> page(candidate(ARTIST, "Synthetic Artist")) }
        controller.open(target, "Synthetic Artist")
        assertFalse("Nothing selectable before a search", controller.selectArtist(ARTIST))
        searchAndWait()
        assertFalse(controller.selectArtist(OTHER_ARTIST))
        assertEquals(0, count("details"))
    }

    @Test
    fun anArtistWithoutPicturesIsReportedAsUnavailable() = searchTest {
        source.details = OnlineCatalogResult.Found(ArtistPictureFixtures.details(entities = emptyList()))
        controller.open(target, "Synthetic Artist")
        searchAndWait()
        val unavailable = selectAndWait() as ArtistPicturesStatus.Unavailable
        assertEquals(ArtistPictureUnavailability.NO_WIKIDATA_LINK, unavailable.reason)
        assertFalse(controller.inspect(portrait))
    }

    @Test
    fun returningToTheArtistsDiscardsThePictures() = searchTest {
        controller.open(target, "Synthetic Artist")
        searchAndWait()
        selectAndWait()
        controller.clearArtist()
        assertNull(state.selectedArtist)
        assertEquals(ArtistPicturesStatus.None, state.pictures)
        assertFalse(controller.inspect(portrait))
        assertTrue(state.search is ArtistSearchStatus.Results)
    }

    // --- Authorization -----------------------------------------------------------------------

    @Test
    fun revocationDiscardsResultsForGood() = searchTest {
        controller.open(target, "Synthetic Artist")
        searchAndWait()
        env.policy.setFeatureEnabled(OnlineFeature.ARTIST_PICTURES, false)
        env.eventually { state.search == ArtistSearchStatus.NotAuthorized }
        assertFalse(controller.selectArtist(ARTIST))
        assertEquals(0, count("details"))
    }

    @Test
    fun searchingWithoutAuthorizationSendsNothing() = searchTest {
        env.policy.setFeatureEnabled(OnlineFeature.ARTIST_PICTURES, false)
        controller.open(target, "Synthetic Artist")
        assertEquals(ArtistSearchStatus.NotAuthorized, searchAndWait())
        assertEquals(0, count("search"))
    }

    @Test
    fun revocationDuringInspectionWithdrawsThePreview() = searchTest {
        readyToSave()
        env.policy.setFeatureEnabled(OnlineFeature.ARTIST_PICTURES, false)
        env.eventually { state.search == ArtistSearchStatus.NotAuthorized }
        assertNull(state.inspection)
        assertFalse(controller.save())
    }

    // --- Preview and saving ------------------------------------------------------------------

    @Test
    fun inspectingDownloadsAPreviewAndReleasesTheFile() = searchTest {
        controller.open(target, "Synthetic Artist")
        searchAndWait()
        selectAndWait()
        assertFalse("Nothing to save before a picture is chosen", controller.save())
        val ready = inspectAndWait() as ArtistPicturePreviewStatus.Ready
        assertEquals(640, ready.preview.width)
        assertEquals(1, count("download"))
        env.eventually { env.manager.staging().stagedCount == 0 }
        assertTrue(state.canSave)
        // Inspecting saves nothing.
        assertNull(repository.get(target.key))
    }

    @Test
    fun anUndecodablePreviewCannotBeSaved() = searchTest {
        controller.open(target, "Synthetic Artist")
        searchAndWait()
        selectAndWait()
        source.download = { _, _ -> OnlineCatalogResult.NotFound }
        assertEquals(ArtistPicturePreviewStatus.NotFound, inspectAndWait())
        assertFalse(state.canSave)
        assertFalse(controller.save())
    }

    @Test
    fun savingAnArtistWithoutAPictureAssignsItWithItsProvenance() = searchTest {
        readyToSave()
        assertEquals(ArtistPictureSaveStatus.Saved, saveAndWait())
        val saved = repository.get(target.key)
        assertNotNull(saved?.provenance)
        assertEquals(portrait.value, saved!!.provenance!!.commonsFileName)
        assertEquals(1, store.imported.size)
    }

    @Test
    fun replacingAManualPictureIsConfirmedBeforeAnythingIsDownloaded() = searchTest {
        repository.upsert(ArtistPictureAssignment(target.key, target.normalizedName, "manual.image", 1L))
        readyToSave()
        val downloads = count("download")
        val confirming = saveAndWait() as ArtistPictureSaveStatus.Confirming
        assertEquals(setOf(ExistingArtistPicture.MANUAL_PICTURE), confirming.confirmation.existing)
        assertEquals("No download before confirmation", downloads, count("download"))
        assertEquals("manual.image", repository.get(target.key)?.assetReference)

        assertEquals(ArtistPictureSaveStatus.Saved, saveAndWait { controller.confirmReplacement(confirming.confirmation) })
        assertNotNull(repository.get(target.key)?.provenance)
    }

    @Test
    fun replacingFolderArtworkIsConfirmedAndDismissingKeepsIt() = searchTest {
        folderArtwork = "content://synthetic/folder.jpg|abc|10:20"
        readyToSave()
        val confirming = saveAndWait() as ArtistPictureSaveStatus.Confirming
        assertEquals(setOf(ExistingArtistPicture.FOLDER_ARTWORK), confirming.confirmation.existing)
        controller.dismissReplacement()
        assertEquals(ArtistPictureSaveStatus.Idle, state.save)
        assertFalse(controller.confirmReplacement(confirming.confirmation))
        assertNull(repository.get(target.key))
    }

    @Test
    fun folderArtworkChangedAfterConfirmationIsNotReplaced() = searchTest {
        folderArtwork = "content://synthetic/folder.jpg|abc|10:20"
        readyToSave()
        val confirming = saveAndWait() as ArtistPictureSaveStatus.Confirming
        folderArtwork = "content://synthetic/folder.jpg|abc|11:30"
        val notSaved = saveAndWait { controller.confirmReplacement(confirming.confirmation) } as ArtistPictureSaveStatus.NotSaved
        assertEquals(ArtistPictureAssignmentProblem.EXISTING_PICTURE_CHANGED, notSaved.problem)
        assertNull(repository.get(target.key))
    }

    @Test
    fun leavingThePreviewWithdrawsAPendingConfirmation() = searchTest {
        repository.upsert(ArtistPictureAssignment(target.key, target.normalizedName, "manual.image", 1L))
        readyToSave()
        val confirming = saveAndWait() as ArtistPictureSaveStatus.Confirming
        controller.clearInspection()
        assertNull(state.inspection)
        assertFalse(controller.confirmReplacement(confirming.confirmation))
        assertEquals("manual.image", repository.get(target.key)?.assetReference)
    }

    @Test
    fun aPreviewThatFailsToDecodeStillReleasesItsDownload() = searchTest {
        controller.open(target, "Synthetic Artist")
        searchAndWait()
        selectAndWait()
        var decodedFile: File? = null
        decoder = ArtistPicturePreviewDecoder { file, _ ->
            decodedFile = file
            assertTrue("The verified download is staged while it is decoded", file.exists())
            throw IllegalStateException("Synthetic decoder failure")
        }
        val failed = inspectAndWait() as ArtistPicturePreviewStatus.Failed
        assertEquals(ArtistPictureSearchFailureKind.INTERNAL, failed.failure.kind)
        assertEquals(1, count("download"))
        // The staged file is released although decoding threw, and nothing was kept or saved.
        env.eventually { env.manager.staging().stagedCount == 0 }
        assertFalse(decodedFile!!.exists())
        assertFalse(state.canSave)
        assertFalse(controller.save())
        assertTrue(store.imported.isEmpty())
        assertNull(repository.get(target.key))

        // The preview may be requested again and then succeeds.
        decoder = ArtistPicturePreviewDecoder { _, _ -> ArtistPicturePreview("preview", 640, 480) }
        assertTrue(inspectAndWait() is ArtistPicturePreviewStatus.Ready)
        env.eventually { env.manager.staging().stagedCount == 0 }
    }

    // --- Closing while saving ----------------------------------------------------------------

    @Test
    fun closingBeforeTheCommitCancelsTheSaveAndDeletesItsImportedAsset() = searchTest {
        readyToSave()
        val gate = CountDownLatch(1)
        store.importGate = gate
        assertTrue(controller.save())
        assertEquals(ArtistPictureSaveStatus.Saving, state.save)
        assertTrue("The save reached its import", store.importStarted.await(10, TimeUnit.SECONDS))

        controller.close()
        assertNull(state.target)
        gate.countDown()

        // The import finished after the session ended: its asset is deleted, nothing is assigned.
        env.eventually { store.imported.size == 1 && store.deleted.toList() == store.imported.toList() }
        env.eventually { env.manager.staging().stagedCount == 0 }
        assertNull(repository.get(target.key))
        // The ended session reports nothing, and a new one starts clean.
        assertEquals(ArtistPictureSearchState(), state)
        assertTrue(controller.open(target, "Synthetic Artist"))
        assertEquals(ArtistPictureSaveStatus.Idle, state.save)
        assertNull(state.inspection)
    }

    @Test
    fun closingAfterTheCommitKeepsTheSavedPicture() = searchTest {
        repository.upsert(ArtistPictureAssignment(target.key, target.normalizedName, "manual.image", 1L))
        readyToSave()
        val confirming = saveAndWait() as ArtistPictureSaveStatus.Confirming
        val committed = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Unit>()
        afterCommit = {
            committed.complete(Unit)
            closed.await()
        }
        assertTrue(controller.confirmReplacement(confirming.confirmation))
        committed.await()

        // The user closes while the committed save has not yet reported back.
        controller.close()
        assertNull(state.target)
        closed.complete(Unit)

        // Past the commit boundary nothing is undone: the picture is the artist's, with its
        // provenance, and only the replaced manual picture's asset is deleted.
        env.eventually { "manual.image" in store.deleted }
        val saved = repository.get(target.key)
        assertNotNull(saved?.provenance)
        assertEquals(store.imported.single(), saved!!.assetReference)
        assertEquals(listOf("manual.image"), store.deleted.toList())
        env.eventually { env.manager.staging().stagedCount == 0 }
        // The ended session shows no outcome.
        assertEquals(ArtistPictureSearchState(), state)
    }
}
