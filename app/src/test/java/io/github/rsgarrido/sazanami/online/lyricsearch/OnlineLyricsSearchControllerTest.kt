package io.github.rsgarrido.sazanami.online.lyricsearch

import android.net.Uri
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteProblem
import io.github.rsgarrido.sazanami.data.PlaybackFileUsage
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.lyrics.DefaultLocalLyricsRepository
import io.github.rsgarrido.sazanami.lyrics.EmbeddedLyricsCandidate
import io.github.rsgarrido.sazanami.lyrics.EmbeddedLyricsReadResult
import io.github.rsgarrido.sazanami.lyrics.EmbeddedLyricsReader
import io.github.rsgarrido.sazanami.lyrics.FakeDocumentReader
import io.github.rsgarrido.sazanami.lyrics.FakeTreeDataSource
import io.github.rsgarrido.sazanami.lyrics.LrcParser
import io.github.rsgarrido.sazanami.lyrics.LyricsEditError
import io.github.rsgarrido.sazanami.lyrics.LyricsIndexer
import io.github.rsgarrido.sazanami.lyrics.LyricsInvalidation
import io.github.rsgarrido.sazanami.lyrics.LyricsLookupResult
import io.github.rsgarrido.sazanami.lyrics.LyricsSource
import io.github.rsgarrido.sazanami.lyrics.MemoryIndexStore
import io.github.rsgarrido.sazanami.lyrics.MutableRootStore
import io.github.rsgarrido.sazanami.lyrics.toLyricsIdentity
import io.github.rsgarrido.sazanami.online.FakeOnlineClock
import io.github.rsgarrido.sazanami.online.FakeOnlineConsentPersistence
import io.github.rsgarrido.sazanami.online.FakeOnlineHttpConnector
import io.github.rsgarrido.sazanami.online.FakeOnlineHttpExchange
import io.github.rsgarrido.sazanami.online.OnlineAccessPolicy
import io.github.rsgarrido.sazanami.online.OnlineConnectionRequest
import io.github.rsgarrido.sazanami.online.OnlineConsentRecord
import io.github.rsgarrido.sazanami.online.OnlineDisclosure
import io.github.rsgarrido.sazanami.online.OnlineDownloadStaging
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineHttpTransport
import io.github.rsgarrido.sazanami.online.OnlineJitterSource
import io.github.rsgarrido.sazanami.online.OnlineLyricsSearchHost
import io.github.rsgarrido.sazanami.online.OnlineLyricsSearchVisibility
import io.github.rsgarrido.sazanami.online.OnlineNetworkConditions
import io.github.rsgarrido.sazanami.online.OnlineNetworkState
import io.github.rsgarrido.sazanami.online.OnlineOperationActivity
import io.github.rsgarrido.sazanami.online.OnlineOperationManager
import io.github.rsgarrido.sazanami.online.OnlineProviderThrottle
import io.github.rsgarrido.sazanami.online.OnlineRestoreReset
import io.github.rsgarrido.sazanami.online.OnlineSearchCache
import io.github.rsgarrido.sazanami.online.OperationManagerTemporaryData
import io.github.rsgarrido.sazanami.online.currentDisclosuresOf
import io.github.rsgarrido.sazanami.online.lyrics.LrclibFixtures
import io.github.rsgarrido.sazanami.online.lyrics.LrclibFixtures.array
import io.github.rsgarrido.sazanami.online.lyrics.LrclibFixtures.record
import io.github.rsgarrido.sazanami.online.lyrics.LrclibQueryProblem
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFailureReason
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFormat
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchLevel
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparation
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparationProblem
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsProvenance
import io.github.rsgarrido.sazanami.online.lyrics.PreparedOnlineLyrics
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock

/**
 * Search sessions through the real policy, operation manager, throttle, transport, LRCLIB client,
 * matcher, preparer and local lyrics repository, with a scripted connector, a manual clock and
 * in-memory override storage. No request leaves the machine; every value is synthetic.
 *
 * Synchronization is by observed conditions only: state predicates, latches the fakes count
 * down at known points, gates that hold a commit, and joining the controller's own jobs.
 */
class OnlineLyricsSearchControllerTest {
    @get:Rule val folder = TemporaryFolder()

    private fun consented(
        features: Set<OnlineFeature> = setOf(OnlineFeature.LYRICS),
        unmeteredOnly: Boolean = false,
        master: Boolean = true
    ) = OnlineConsentRecord(
        masterEnabled = master,
        enabledFeatures = features,
        acknowledgedDisclosureVersion = OnlineDisclosure.CURRENT_VERSION,
        unmeteredOnly = unmeteredOnly,
        revision = 1L,
        acknowledgedFeatureDisclosures = currentDisclosuresOf(features)
    )

    private class Env(
        val policy: OnlineAccessPolicy,
        val manager: OnlineOperationManager,
        val connector: FakeOnlineHttpConnector,
        val clock: FakeOnlineClock,
        val network: AtomicReference<OnlineNetworkState>,
        private val responses: ConcurrentLinkedQueue<() -> FakeOnlineHttpExchange>,
        val storage: FakeOnlineLyricsPersistence,
        val embedded: AtomicReference<EmbeddedLyricsReadResult>,
        val repository: DefaultLocalLyricsRepository,
        val invalidations: CopyOnWriteArrayList<LyricsInvalidation>,
        val controllerJob: Job,
        val controller: OnlineLyricsSearchController
    ) {
        fun respond(vararg exchanges: () -> FakeOnlineHttpExchange) {
            exchanges.forEach { responses += it }
        }

        val state: OnlineLyricsSessionState get() = controller.state.value

        suspend fun awaitState(predicate: (OnlineLyricsSessionState) -> Boolean): OnlineLyricsSessionState =
            withTimeout(5_000) { controller.state.first(predicate) }

        /** Opens a session and waits until its local lyrics have been read. */
        suspend fun open(song: Song): OnlineLyricsSessionState {
            controller.open(song)
            return awaitState { it.target?.trackKey == song.toLyricsIdentity().trackKey && it.existing !is OnlineLyricsExistingLyrics.Loading }
        }

        /**
         * Sends [query] once the previous request has finished: the manual clock is moved past
         * LRCLIB's spacing first, so the throttle never waits.
         */
        fun search(query: OnlineLyricsQuery) {
            clock.advance(120_000L)
            controller.search(query)
        }

        suspend fun results(): OnlineLyricsSearchStatus.Results {
            val state = awaitState { it.search !is OnlineLyricsSearchStatus.Searching }
            val search = state.search
            assertTrue("Expected results, got $search", search is OnlineLyricsSearchStatus.Results)
            return search as OnlineLyricsSearchStatus.Results
        }

        suspend fun finishedSearch(): OnlineLyricsSearchStatus =
            awaitState { it.search !is OnlineLyricsSearchStatus.Searching }.search

        suspend fun select(ref: OnlineLyricsCandidateRef, format: OnlineLyricsFormat): OnlineLyricsPreparation {
            assertEquals(OnlineLyricsSelectionResult.SELECTED, controller.select(ref, format))
            val selected = controller.state.value.selection!!.id
            return awaitState { state -> state.selection?.let { it.id == selected && it.preparation != null } == true }
                .selection!!.preparation!!
        }

        suspend fun selectReady(ref: OnlineLyricsCandidateRef, format: OnlineLyricsFormat): PreparedOnlineLyrics {
            val preparation = select(ref, format)
            assertTrue("Expected a ready document, got $preparation", preparation is OnlineLyricsPreparation.Ready)
            return (preparation as OnlineLyricsPreparation.Ready).lyrics
        }

        /** Waits for the throttle to hold the next request, then lets it go. */
        suspend fun releaseThrottle() {
            withTimeout(5_000) { clock.waiting.first { it > 0 } }
            clock.advance(120_000L)
        }

        /** Joins every job the controller has started, including searches it no longer tracks. */
        suspend fun joinControllerWork() {
            controllerJob.children.toList().forEach { it.join() }
        }

        suspend fun awaitIdleOperations() {
            withTimeout(5_000) { manager.activity.first { it == OnlineOperationActivity(0, 0) } }
        }
    }

    private fun sessionTest(
        record: OnlineConsentRecord = consented(),
        source: OnlineLyricsSource = LrclibLyricsSource,
        fileWriting: OnlineLyricsFileWriting = OnlineLyricsFileWriting.Unavailable,
        fileWriteFollowUp: OnlineLyricsFileWriteFollowUp = OnlineLyricsFileWriteFollowUp.NONE,
        /** Receives what escapes the controller's coroutines; by default the platform's handling. */
        uncaught: CoroutineExceptionHandler? = null,
        block: suspend CoroutineScope.(Env) -> Unit
    ) = runBlocking {
        val job = SupervisorJob()
        try {
            val policy = OnlineAccessPolicy(FakeOnlineConsentPersistence(record), CoroutineScope(job + Dispatchers.Default))
            withTimeout(5_000) { policy.awaitLoadAttempt() }
            val responses = ConcurrentLinkedQueue<() -> FakeOnlineHttpExchange>()
            val connector = FakeOnlineHttpConnector { _: OnlineConnectionRequest ->
                val next = responses.poll() ?: throw AssertionError("Unexpected request: nothing scripted")
                next()
            }
            val network = AtomicReference(OnlineNetworkState(connected = true, unmetered = true))
            val transport = OnlineHttpTransport(
                policy,
                connector,
                OnlineNetworkConditions { network.get() },
                ioDispatcher = Dispatchers.IO
            ) { NOW }
            val clock = FakeOnlineClock()
            val stagingRoot = File(folder.root, OnlineDownloadStaging.DIRECTORY_NAME)
            val manager = OnlineOperationManager(
                policy = policy,
                transport = transport,
                throttle = OnlineProviderThrottle(clock, jitter = OnlineJitterSource { 0.5 }),
                searchCache = OnlineSearchCache(policy::isValid, clock),
                stagingFactory = { OnlineDownloadStaging(stagingRoot, policy::isValid, clock) },
                scope = CoroutineScope(job + Dispatchers.Default)
            )
            val storage = FakeOnlineLyricsPersistence()
            val embedded = AtomicReference(EmbeddedLyricsReadResult())
            val roots = MutableRootStore(emptyList())
            val index = MemoryIndexStore()
            val repository = DefaultLocalLyricsRepository(
                rootStore = roots,
                indexStore = index,
                indexer = LyricsIndexer(roots, FakeTreeDataSource(), index, Dispatchers.IO),
                documentReader = FakeDocumentReader(),
                parser = LrcParser(),
                ioDispatcher = Dispatchers.IO,
                embeddedReader = EmbeddedLyricsReader { embedded.get() },
                // Cached results never expire by themselves, so only invalidation can refresh them.
                cacheClockMs = { 0L },
                localOverrides = storage
            )
            val invalidations = CopyOnWriteArrayList<LyricsInvalidation>()
            // Undispatched, so the collector has subscribed before anything can be emitted.
            CoroutineScope(job + Dispatchers.Default).launch(start = CoroutineStart.UNDISPATCHED) {
                repository.invalidations.collect { invalidations += it }
            }
            val controllerJob = SupervisorJob(job)
            val controllerContext = controllerJob + Dispatchers.Default
            val controller = OnlineLyricsSearchController(
                manager = manager,
                repository = repository,
                persistence = storage,
                scope = CoroutineScope(if (uncaught != null) controllerContext + uncaught else controllerContext),
                source = source,
                fileWriting = fileWriting,
                fileWriteFollowUp = fileWriteFollowUp
            )
            withTimeout(20_000) {
                block(Env(policy, manager, connector, clock, network, responses, storage, embedded, repository,
                    invalidations, controllerJob, controller))
            }
        } finally {
            job.cancelAndJoin()
        }
    }

    // --- Fixtures ------------------------------------------------------------------------------

    private fun song(
        id: Long = 1L,
        volume: String = "primary",
        title: String = "Tide",
        artist: String = "Sazanami Test Ensemble",
        album: String = "Shoreline",
        duration: Long = 215_000L,
        displayName: String = "01 Tide.flac",
        relativePath: String = "Music/Library/"
    ): Song {
        val uri = mock(Uri::class.java).also { doReturn("content://media/$volume/audio/media/$id").`when`(it).toString() }
        return Song(id, title, artist, album, 1, duration, uri, "", "", null,
            volumeName = volume, relativePath = relativePath, displayName = displayName, fileSizeBytes = 100)
    }

    private fun json(body: String, status: Int = 200, headers: Map<String, String> = emptyMap()): () -> FakeOnlineHttpExchange = {
        FakeOnlineHttpExchange(
            statusCode = status,
            headers = mapOf("Content-Type" to "application/json") + headers,
            body = body.toByteArray(Charsets.UTF_8)
        )
    }

    private fun embeddedLyrics(song: Song, text: String, complete: Boolean = true) = EmbeddedLyricsReadResult(
        candidates = listOf(EmbeddedLyricsCandidate(LyricsSource.Embedded(song.toLyricsIdentity().trackKey, "LYRICS"), text)),
        selectionComplete = complete
    )

    /** A body that is withheld until [gate] opens, even if the exchange is cancelled meanwhile. */
    private class GatedInputStream(bytes: ByteArray, private val gate: CountDownLatch) : InputStream() {
        private val data = ByteArrayInputStream(bytes)
        val reading = CountDownLatch(1)

        override fun read(): Int {
            awaitGate()
            return data.read()
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            awaitGate()
            return data.read(b, off, len)
        }

        private fun awaitGate() {
            reading.countDown()
            gate.await(30, TimeUnit.SECONDS)
        }
    }

    private fun gated(body: String, gate: CountDownLatch): Pair<GatedInputStream, () -> FakeOnlineHttpExchange> {
        val stream = GatedInputStream(body.toByteArray(Charsets.UTF_8), gate)
        return stream to { FakeOnlineHttpExchange(bodyStream = { stream }) }
    }

    private suspend fun CountDownLatch.awaitOnIo() {
        assertTrue("Timed out waiting for the exchange", withContext(Dispatchers.IO) { await(5, TimeUnit.SECONDS) })
    }

    private suspend fun Deferred<OnlineLyricsSaveOutcome>.outcome(): OnlineLyricsSaveOutcome = withTimeout(5_000) { await() }

    private suspend fun Deferred<OnlineLyricsSaveOutcome>.notSaved(): OnlineLyricsSaveOutcome.NotSaved {
        val outcome = outcome()
        assertTrue("Expected nothing saved, got $outcome", outcome is OnlineLyricsSaveOutcome.NotSaved)
        return outcome as OnlineLyricsSaveOutcome.NotSaved
    }

    private suspend fun Deferred<OnlineLyricsSaveOutcome>.saved(): OnlineLyricsSavedLyrics {
        val outcome = outcome()
        assertTrue("Expected a save, got $outcome", outcome is OnlineLyricsSaveOutcome.Saved)
        return (outcome as OnlineLyricsSaveOutcome.Saved).saved
    }

    private suspend fun Deferred<OnlineLyricsSaveOutcome>.confirmation(): OnlineLyricsSaveConfirmation {
        val outcome = outcome()
        assertTrue("Expected a confirmation, got $outcome", outcome is OnlineLyricsSaveOutcome.ConfirmationRequired)
        return (outcome as OnlineLyricsSaveOutcome.ConfirmationRequired).confirmation
    }

    /** Opens [song], looks up the default record and selects [format]. */
    private suspend fun Env.prepared(song: Song = song(), format: OnlineLyricsFormat = OnlineLyricsFormat.SYNCED): PreparedOnlineLyrics {
        open(song)
        respond(json(record().toString()))
        search(state.target!!.suggestedParameters.lookup())
        return selectReady(results().results.single().ref, format)
    }

    // --- Search lifecycle -----------------------------------------------------------------------

    @Test fun openingASessionReadsLocalLyricsOnlyAndSendsNothing() = sessionTest { env ->
        val state = env.open(song())
        assertTrue(state.existing is OnlineLyricsExistingLyrics.Absent)
        assertEquals(OnlineLyricsSearchStatus.Idle, state.search)
        assertNull(state.selection)
        assertEquals(OnlineLyricsSaveStatus.Idle, state.save)
        // Reopening the same track, as restored UI state would, keeps the session and sends nothing.
        env.controller.open(song())
        assertSame(state.target, env.state.target)
        env.joinControllerWork()
        assertTrue(env.connector.requests.isEmpty())
        assertEquals(OnlineOperationActivity(0, 0), env.manager.activity.value)
    }

    @Test fun enablingOnlineAccessDuringASessionSendsNothing() = sessionTest(consented(features = emptySet(), master = false)) { env ->
        env.open(song())
        env.policy.enableOnlineFeatures(OnlineDisclosure.CURRENT_VERSION)
        env.policy.setFeatureEnabled(OnlineFeature.LYRICS, true)
        assertTrue(env.policy.isAuthorized(OnlineFeature.LYRICS))
        env.joinControllerWork()
        assertEquals(OnlineLyricsSearchStatus.Idle, env.state.search)
        assertTrue(env.connector.requests.isEmpty())
    }

    // --- Suggested parameters ------------------------------------------------------------------

    private fun suggested(
        title: String,
        artist: String,
        album: String,
        relativePath: String,
        displayName: String = "01 Track.flac"
    ) = OnlineLyricsSearchParameters.from(song(title = title, artist = artist, album = album,
        displayName = displayName, relativePath = relativePath))

    @Test fun tagsMatchingAnArtistAlbumFolderLayoutAreSuggested() {
        // Music/Artist/Album/Track: the folders are named after the tags they hold.
        val pantera = suggested("Mouth for War", "Pantera", "Vulgar Display of Power",
            "Music/Pantera/Vulgar Display of Power/", "01 Mouth for War.flac")
        assertEquals("Mouth for War", pantera.title)
        assertEquals("Pantera", pantera.artist)
        assertEquals("Vulgar Display of Power", pantera.album)
        // A file kept directly in the artist folder keeps its artist.
        assertEquals("Pantera", suggested("Walk", "Pantera", "Vulgar Display of Power", "Music/Pantera/").artist)
        val sum41 = suggested("All Messed Up", "Sum 41", "Does This Look Infected?", "Music/Sum 41/Does This Look Infected/")
        assertEquals(OnlineLyricsSearchParameters("All Messed Up", "Sum 41", "Does This Look Infected?", 215_000L), sum41)
    }

    @Test fun selfTitledAlbumsKeepBothArtistAndAlbum() {
        val seventeen = suggested("17", "Avril Lavigne", "Avril Lavigne", "Music/Avril Lavigne/Avril Lavigne/", "03 17.flac")
        assertEquals(OnlineLyricsSearchParameters("17", "Avril Lavigne", "Avril Lavigne", 215_000L), seventeen)
        val fourReal = suggested("4 Real", "Avril Lavigne", "Head Above Water", "Music/Avril Lavigne/Head Above Water/", "07 4 Real.flac")
        assertEquals("Avril Lavigne", fourReal.artist)
        assertEquals("Head Above Water", fourReal.album)
    }

    @Test fun internationalTagsAreSuggestedUnchanged() {
        val params = suggested("波の音", "サザナミ・テスト", "Ólafur's Shoreline", "Music/サザナミ・テスト/Ólafur's Shoreline/", "01 波の音.flac")
        assertEquals(OnlineLyricsSearchParameters("波の音", "サザナミ・テスト", "Ólafur's Shoreline", 215_000L), params)
    }

    @Test fun missingPlaceholderAndFallbackValuesAreNeverSuggested() {
        // MediaStore's fallbacks for an untagged file kept directly in a storage collection.
        val untagged = song(title = "01 Tide", artist = "<unknown>", album = "Music", displayName = "01 Tide.flac",
            relativePath = "Music/", duration = 0L)
        assertEquals(OnlineLyricsSearchParameters(), OnlineLyricsSearchParameters.from(untagged))
        val downloaded = song(title = "voice_note_0412", artist = "<unknown>", album = "Download",
            displayName = "voice_note_0412.m4a", relativePath = "")
            .copy(folderPath = "/storage/emulated/0/Download")
        assertEquals(OnlineLyricsSearchParameters(durationMillis = 215_000L), OnlineLyricsSearchParameters.from(downloaded))
        val placeholder = song(title = "Unknown Title", artist = "Unknown Artist", album = "Unknown Album")
        assertEquals(OnlineLyricsSearchParameters(durationMillis = 215_000L), OnlineLyricsSearchParameters.from(placeholder))
        val blank = song(title = " ", artist = "", album = "  ")
        assertEquals(OnlineLyricsSearchParameters(durationMillis = 215_000L), OnlineLyricsSearchParameters.from(blank))
        // A title equal to the file name is MediaStore's fallback for a missing title tag.
        assertNull(suggested("Track", "Pantera", "Album", "Music/Pantera/Album/", "Track.flac").title)
    }

    @Test fun suggestedParametersNeverCarryPathsOrIdentifiers() {
        val tagged = OnlineLyricsSearchParameters.from(song())
        assertEquals(OnlineLyricsSearchParameters("Tide", "Sazanami Test Ensemble", "Shoreline", 215_000L), tagged)
        listOfNotNull(tagged.title, tagged.artist, tagged.album).forEach { value ->
            assertFalse(value, value.contains('/') || value.contains("content://") || value.contains(".flac"))
        }
        // LRCLIB accepts 1..3600 s; an unusable duration is left out rather than invalidating the lookup.
        assertNull(OnlineLyricsSearchParameters.from(song(duration = 4_000_000L)).durationMillis)
        assertFalse(tagged.toString().contains("Tide"))
    }

    @Test fun invalidParametersAreReportedLocallyWithoutARequest() = sessionTest { env ->
        val state = env.open(song(title = "01 Tide", displayName = "01 Tide.flac"))
        val parameters = state.target!!.suggestedParameters
        assertNull(parameters.title)
        env.controller.search(parameters.lookup())
        assertEquals(LrclibQueryProblem.MISSING_TRACK_NAME, (env.state.search as OnlineLyricsSearchStatus.InvalidRequest).problem)
        env.controller.search(parameters.fieldSearch())
        assertEquals(LrclibQueryProblem.MISSING_TRACK_NAME, (env.state.search as OnlineLyricsSearchStatus.InvalidRequest).problem)
        env.controller.search(OnlineLyricsQuery.keywords("   "))
        assertEquals(LrclibQueryProblem.MISSING_SEARCH_TEXT, (env.state.search as OnlineLyricsSearchStatus.InvalidRequest).problem)
        env.controller.search(OnlineLyricsQuery.keywords("Tide\u0000"))
        assertEquals(LrclibQueryProblem.INVALID_CHARACTERS, (env.state.search as OnlineLyricsSearchStatus.InvalidRequest).problem)
        env.joinControllerWork()
        assertTrue(env.connector.requests.isEmpty())
        assertEquals(OnlineOperationActivity(0, 0), env.manager.activity.value)
    }

    @Test fun anUnauthorizedSearchSendsNothing() = sessionTest(consented(features = setOf(OnlineFeature.METADATA))) { env ->
        env.open(song())
        env.search(env.state.target!!.suggestedParameters.lookup())
        assertTrue(env.finishedSearch() is OnlineLyricsSearchStatus.NotAuthorized)
        assertTrue(env.connector.requests.isEmpty())
    }

    @Test fun anExplicitLookupSendsOneRequestFromTheSongsMetadataAndSelectsNothing() = sessionTest { env ->
        env.open(song())
        env.respond(json(record().toString()))
        env.search(env.state.target!!.suggestedParameters.lookup())
        val results = env.results()
        val only = results.results.single()
        assertEquals("3141", only.ref.recordId)
        assertEquals(results.request.id, only.ref.searchId)
        assertEquals(OnlineLyricsMatchLevel.LIKELY, only.assessment.level)
        assertNull(env.state.selection)
        assertEquals(OnlineLyricsSaveStatus.Idle, env.state.save)
        val sent = LrclibFixtures.parameters(env.connector.requests.single().url.toString())
        assertEquals(
            listOf("track_name" to "Tide", "artist_name" to "Sazanami Test Ensemble", "album_name" to "Shoreline", "duration" to "215"),
            sent
        )
        assertEquals(0, env.storage.commits.get())
    }

    @Test fun searchResultsAreRankedButNeverSelected() = sessionTest { env ->
        env.open(song())
        env.respond(json(array(
            record(id = 2_718L, trackName = "Tide (Live)", duration = 260.0),
            record(id = 3_141L)
        )))
        env.search(env.state.target!!.suggestedParameters.fieldSearch())
        val results = env.results()
        assertEquals(listOf("3141", "2718"), results.results.map { it.ref.recordId })
        assertEquals(OnlineLyricsMatchLevel.UNLIKELY, results.results.last().assessment.level)
        assertNull(env.state.selection)
        assertEquals(1, env.connector.requests.size)
    }

    @Test fun emptyNotFoundTruncatedAndMalformedResponsesStayDistinct() = sessionTest { env ->
        env.open(song())
        env.respond(json("[]"))
        env.search(OnlineLyricsQuery.keywords("Tide"))
        val empty = env.finishedSearch() as OnlineLyricsSearchStatus.NoResults
        assertEquals(0, empty.skippedRecords)

        env.respond(json("Not found", status = 404))
        env.search(env.state.target!!.suggestedParameters.lookup())
        assertTrue(env.finishedSearch() is OnlineLyricsSearchStatus.NoResults)

        env.respond(json(array(record(), record(id = null))))
        env.search(OnlineLyricsQuery.keywords("Tide"))
        val partial = env.results()
        assertEquals(1, partial.skippedRecords)
        assertEquals(1, partial.results.size)

        val many = (1..21).map { record(id = it.toLong()) }.toTypedArray()
        env.respond(json(array(*many)))
        env.search(OnlineLyricsQuery.keywords("Tide"))
        val truncated = env.results()
        assertTrue(truncated.truncated)
        assertEquals(20, truncated.results.size)

        env.respond(json("{ not json"))
        env.search(OnlineLyricsQuery.keywords("Tide"))
        val malformed = env.finishedSearch() as OnlineLyricsSearchStatus.Failed
        assertEquals(OnlineLyricsFailureReason.MALFORMED_RESPONSE, malformed.failure?.reason)
        assertEquals(OnlineLyricsSearchFailureKind.RESPONSE_FAILURE, malformed.kind)
        assertNull(env.state.selection)
    }

    @Test fun providerFailuresAreNotRetriedAndCooldownsAreReported() = sessionTest { env ->
        env.open(song())
        env.respond(json("{}", status = 503))
        env.search(OnlineLyricsQuery.keywords("Tide"))
        val unavailable = env.finishedSearch() as OnlineLyricsSearchStatus.Failed
        assertEquals(OnlineLyricsFailureReason.PROVIDER_UNAVAILABLE, unavailable.failure?.reason)
        assertEquals(OnlineLyricsSearchFailureKind.PROVIDER_FAILURE, unavailable.kind)
        // Within the provider's cooldown: reported without sending, never waited out or retried.
        env.controller.search(OnlineLyricsQuery.keywords("Tide"))
        val cooldown = env.finishedSearch() as OnlineLyricsSearchStatus.Failed
        assertEquals(OnlineLyricsFailureReason.PROVIDER_COOLDOWN, cooldown.failure?.reason)
        assertEquals(OnlineLyricsSearchFailureKind.PROVIDER_COOLDOWN, cooldown.kind)
        assertEquals(1, env.connector.requests.size)
    }

    @Test fun rateLimitingIsACooldown() = sessionTest { env ->
        env.open(song())
        env.respond(json("{}", status = 429, headers = mapOf("Retry-After" to "5")))
        env.search(OnlineLyricsQuery.keywords("Tide"))
        val limited = env.finishedSearch() as OnlineLyricsSearchStatus.Failed
        assertEquals(OnlineLyricsFailureReason.RATE_LIMITED, limited.failure?.reason)
        assertEquals(OnlineLyricsSearchFailureKind.PROVIDER_COOLDOWN, limited.kind)
        assertEquals(1, env.connector.requests.size)
    }

    @Test fun networkRestrictionsAreReportedWithoutARequest() = sessionTest(consented(unmeteredOnly = true)) { env ->
        env.network.set(OnlineNetworkState(connected = true, unmetered = false))
        env.open(song())
        env.search(OnlineLyricsQuery.keywords("Tide"))
        val restricted = env.finishedSearch() as OnlineLyricsSearchStatus.Failed
        assertEquals(OnlineLyricsFailureReason.NETWORK_RESTRICTED, restricted.failure?.reason)
        assertEquals(OnlineLyricsSearchFailureKind.NETWORK_RESTRICTED, restricted.kind)
        assertTrue(env.connector.requests.isEmpty())
    }

    @Test fun aNewSearchSupersedesTheEarlierOneAndItsLateResponse() = sessionTest { env ->
        env.open(song())
        val gate = CountDownLatch(1)
        val (stream, exchange) = gated(array(record(id = 1_111L)), gate)
        env.respond(exchange, json(array(record(id = 2_222L))))
        env.search(OnlineLyricsQuery.keywords("first"))
        val first = (env.state.search as OnlineLyricsSearchStatus.Searching).request
        stream.reading.awaitOnIo()

        // The clock is already past the first request's slot, so the second waits only for the
        // first to finish and then for the provider's completion gap.
        env.search(OnlineLyricsQuery.keywords("second"))
        val second = (env.state.search as OnlineLyricsSearchStatus.Searching).request
        assertNotEquals(first.id, second.id)
        // The earlier response arrives only now; the later search still owns the progress state.
        gate.countDown()
        env.releaseThrottle()
        val results = env.results()
        assertEquals(second.id, results.request.id)
        assertEquals(listOf("2222"), results.results.map { it.ref.recordId })
        env.joinControllerWork()
        assertEquals(listOf("2222"), (env.state.search as OnlineLyricsSearchStatus.Results).results.map { it.ref.recordId })
        assertEquals(2, env.connector.requests.size)
    }

    @Test fun cancellingASearchDiscardsItsLateResponse() = sessionTest { env ->
        env.open(song())
        val gate = CountDownLatch(1)
        val (stream, exchange) = gated(array(record()), gate)
        env.respond(exchange)
        env.search(OnlineLyricsQuery.keywords("Tide"))
        val request = (env.state.search as OnlineLyricsSearchStatus.Searching).request
        stream.reading.awaitOnIo()
        env.controller.cancelSearch()
        assertEquals(request.id, (env.state.search as OnlineLyricsSearchStatus.Cancelled).request.id)
        gate.countDown()
        env.joinControllerWork()
        env.awaitIdleOperations()
        assertTrue(env.state.search is OnlineLyricsSearchStatus.Cancelled)
        assertNull(env.state.selection)
        assertFalse(env.manager.hasTemporaryData)
    }

    @Test fun aResponseForOneSongNeverAppearsForAnother() = sessionTest { env ->
        val first = song(id = 1L, title = "Tide")
        val second = song(id = 2L, title = "Undertow", displayName = "02 Undertow.flac")
        env.open(first)
        val gate = CountDownLatch(1)
        val (stream, exchange) = gated(array(record()), gate)
        env.respond(exchange)
        env.search(env.state.target!!.suggestedParameters.fieldSearch())
        stream.reading.awaitOnIo()

        // Changing the target cancels the search and sends nothing for the new song.
        val opened = env.open(second)
        assertEquals(second.toLyricsIdentity().trackKey, opened.target!!.trackKey)
        assertEquals(OnlineLyricsSearchStatus.Idle, opened.search)
        gate.countDown()
        env.joinControllerWork()
        env.awaitIdleOperations()
        assertEquals(second.toLyricsIdentity().trackKey, env.state.target!!.trackKey)
        assertEquals(OnlineLyricsSearchStatus.Idle, env.state.search)
        assertEquals(1, env.connector.requests.size)
    }

    @Test fun closingTheOwnerCancelsTheSearchAndReleasesEverything() = sessionTest { env ->
        env.open(song())
        val exchange = FakeOnlineHttpExchange(blockConnect = true)
        env.respond({ exchange })
        env.search(OnlineLyricsQuery.keywords("Tide"))
        exchange.blocked.awaitOnIo()
        assertTrue(env.manager.hasTemporaryData)

        env.controllerJob.cancelAndJoin()
        env.awaitIdleOperations()
        assertTrue(exchange.cancelled)
        assertEquals(OnlineLyricsSessionState(), env.state)
        assertFalse(env.manager.hasTemporaryData)
        // A disposed controller starts nothing.
        env.controller.open(song())
        env.controller.search(OnlineLyricsQuery.keywords("Tide"))
        assertEquals(OnlineLyricsSessionState(), env.state)
        assertEquals(1, env.connector.requests.size)
    }

    @Test fun closingTheSessionCancelsItsSearch() = sessionTest { env ->
        env.open(song())
        val exchange = FakeOnlineHttpExchange(blockConnect = true)
        env.respond({ exchange })
        env.search(OnlineLyricsQuery.keywords("Tide"))
        exchange.blocked.awaitOnIo()
        env.controller.close()
        assertEquals(OnlineLyricsSessionState(), env.state)
        env.joinControllerWork()
        env.awaitIdleOperations()
        assertTrue(exchange.cancelled)
        assertEquals(OnlineLyricsSessionState(), env.state)
    }

    @Test fun revocationDiscardsResultsAndReauthorizationNeverRevivesThem() = sessionTest { env ->
        env.open(song())
        env.respond(json(record().toString()))
        env.search(env.state.target!!.suggestedParameters.lookup())
        val ref = env.results().results.single().ref
        env.selectReady(ref, OnlineLyricsFormat.SYNCED)

        env.policy.setFeatureEnabled(OnlineFeature.LYRICS, false)
        val revoked = env.awaitState { it.search is OnlineLyricsSearchStatus.NotAuthorized }
        assertNull(revoked.selection)
        assertTrue(revoked.existing is OnlineLyricsExistingLyrics.Absent)
        assertFalse(env.manager.hasTemporaryData)

        env.policy.setFeatureEnabled(OnlineFeature.LYRICS, true)
        assertTrue(env.policy.isAuthorized(OnlineFeature.LYRICS))
        assertEquals(OnlineLyricsSelectionResult.STALE_REFERENCE, env.controller.select(ref, OnlineLyricsFormat.SYNCED))
        assertTrue(env.state.search is OnlineLyricsSearchStatus.NotAuthorized)
        assertEquals(OnlineLyricsSaveProblem.NO_SELECTION, env.controller.requestSave().notSaved().problem)
        assertEquals(1, env.connector.requests.size)
    }

    @Test fun disablingOnlineAccessDuringASearchEndsIt() = sessionTest { env ->
        env.open(song())
        val exchange = FakeOnlineHttpExchange(blockConnect = true)
        env.respond({ exchange })
        env.search(OnlineLyricsQuery.keywords("Tide"))
        exchange.blocked.awaitOnIo()
        env.policy.disableOnlineFeatures()
        val state = env.awaitState { it.search is OnlineLyricsSearchStatus.NotAuthorized }
        assertNull(state.selection)
        env.awaitIdleOperations()
        assertTrue(exchange.cancelled)
    }

    @Test fun clearingTemporaryDataDiscardsResultsPreviewsAndActiveSearches() = sessionTest { env ->
        env.open(song())
        env.respond(json(record().toString()))
        env.search(env.state.target!!.suggestedParameters.lookup())
        val ref = env.results().results.single().ref
        env.selectReady(ref, OnlineLyricsFormat.PLAIN)
        assertTrue(env.manager.hasTemporaryData)

        assertTrue(env.manager.clearTemporaryData())
        assertEquals(OnlineLyricsSearchStatus.Idle, env.state.search)
        assertNull(env.state.selection)
        assertFalse(env.manager.hasTemporaryData)
        assertEquals(OnlineLyricsSelectionResult.STALE_REFERENCE, env.controller.select(ref, OnlineLyricsFormat.PLAIN))

        val exchange = FakeOnlineHttpExchange(blockConnect = true)
        env.respond({ exchange })
        env.search(OnlineLyricsQuery.keywords("Tide"))
        exchange.blocked.awaitOnIo()
        assertTrue(env.manager.hasTemporaryData)
        assertTrue(env.manager.clearTemporaryData())
        assertEquals(OnlineLyricsSearchStatus.Idle, env.state.search)
        env.joinControllerWork()
        env.awaitIdleOperations()
        assertTrue(exchange.cancelled)
        assertEquals(OnlineLyricsSearchStatus.Idle, env.state.search)
        // The session and its local comparison remain.
        assertTrue(env.state.existing is OnlineLyricsExistingLyrics.Absent)
    }

    // --- Selection and preview ------------------------------------------------------------------

    @Test fun candidatesAndFormatsAreSelectedExplicitlyWithoutSubstitution() = sessionTest { env ->
        env.open(song())
        env.respond(json(record(plainLyrics = null).toString()))
        env.search(env.state.target!!.suggestedParameters.lookup())
        val ref = env.results().results.single().ref

        val synced = env.selectReady(ref, OnlineLyricsFormat.SYNCED)
        assertEquals(OnlineLyricsProvenance("lrclib", "3141", OnlineLyricsFormat.SYNCED), synced.provenance)
        assertEquals(LrclibFixtures.SYNCED, synced.source.originalText)
        // The record offers no plain lyrics: the synchronized text is never offered instead.
        val plain = env.select(ref, OnlineLyricsFormat.PLAIN) as OnlineLyricsPreparation.Rejected
        assertEquals(OnlineLyricsPreparationProblem.FORMAT_UNAVAILABLE, plain.problem)
        assertEquals(OnlineLyricsFormat.PLAIN, env.state.selection!!.format)
        assertFalse(env.state.selection!!.isSaveable)
        assertEquals(1, env.connector.requests.size)
    }

    @Test fun staleCandidateReferencesSelectNothing() = sessionTest { env ->
        env.open(song())
        env.respond(json(array(record(id = 1_111L))), json(array(record(id = 2_222L))))
        env.search(OnlineLyricsQuery.keywords("first"))
        val old = env.results().results.single().ref
        env.search(OnlineLyricsQuery.keywords("second"))
        val current = env.results()
        assertEquals(OnlineLyricsSelectionResult.STALE_REFERENCE, env.controller.select(old, OnlineLyricsFormat.SYNCED))
        // A reference naming the current search but a record it did not return.
        val forged = OnlineLyricsCandidateRef(current.request.id, "lrclib", "1111")
        assertEquals(OnlineLyricsSelectionResult.STALE_REFERENCE, env.controller.select(forged, OnlineLyricsFormat.SYNCED))
        assertNull(env.state.selection)
        assertEquals(OnlineLyricsSelectionResult.SELECTED, env.controller.select(current.results.single().ref, OnlineLyricsFormat.SYNCED))
    }

    @Test fun aNewQueryInvalidatesTheSelectionAndPendingConfirmation() = sessionTest { env ->
        val track = song()
        env.embedded.set(embeddedLyrics(track, "Local words"))
        env.prepared(track)
        val confirmation = env.controller.requestSave().confirmation()
        env.respond(json("[]"))
        env.search(OnlineLyricsQuery.keywords("Tide"))
        assertNull(env.state.selection)
        assertEquals(OnlineLyricsSaveStatus.Idle, env.state.save)
        env.finishedSearch()
        assertEquals(OnlineLyricsSaveProblem.STALE_CONFIRMATION, env.controller.confirmSave(confirmation).notSaved().problem)
        assertEquals(0, env.storage.commits.get())
    }

    @Test fun instrumentalUnavailableAndMalformedDocumentsAreNotSaveable() = sessionTest { env ->
        env.open(song())
        env.respond(json(array(
            record(id = 1L, instrumental = true, plainLyrics = null, syncedLyrics = null),
            record(id = 2L, plainLyrics = null, syncedLyrics = null),
            record(id = 3L, syncedLyrics = "No timestamps at all", plainLyrics = "Valid plain words")
        )))
        env.search(OnlineLyricsQuery.keywords("Tide"))
        val refs = env.results().results.associateBy({ it.ref.recordId }, { it.ref })

        assertEquals(OnlineLyricsPreparationProblem.INSTRUMENTAL,
            (env.select(refs.getValue("1"), OnlineLyricsFormat.PLAIN) as OnlineLyricsPreparation.Rejected).problem)
        assertEquals(OnlineLyricsSaveProblem.NOT_SAVEABLE, env.controller.requestSave().notSaved().problem)
        assertEquals(OnlineLyricsPreparationProblem.LYRICS_UNAVAILABLE,
            (env.select(refs.getValue("2"), OnlineLyricsFormat.SYNCED) as OnlineLyricsPreparation.Rejected).problem)
        assertEquals(OnlineLyricsSaveProblem.NOT_SAVEABLE, env.controller.requestSave().notSaved().problem)
        assertEquals(OnlineLyricsPreparationProblem.NOT_SYNCHRONIZED,
            (env.select(refs.getValue("3"), OnlineLyricsFormat.SYNCED) as OnlineLyricsPreparation.Rejected).problem)
        // The valid plain version does not make the malformed synchronized one saveable.
        assertEquals(OnlineLyricsSaveProblem.NOT_SAVEABLE, env.controller.requestSave().notSaved().problem)
        assertEquals(0, env.storage.commits.get())

        env.selectReady(refs.getValue("3"), OnlineLyricsFormat.PLAIN)
        env.controller.requestSave().saved()
        assertEquals("Valid plain words", env.storage.allRows().single().sourceBytes.toString(Charsets.UTF_8))
    }

    @Test fun previewingChangesNothingStoredPlayedOrSent() = sessionTest { env ->
        val track = song()
        env.embedded.set(embeddedLyrics(track, "Local words"))
        val opened = env.open(track)
        val before = env.repository.findLyrics(track.toLyricsIdentity()) as LyricsLookupResult.Found
        val invalidationsBefore = env.invalidations.size

        env.prepared(track, OnlineLyricsFormat.SYNCED)
        env.select(env.state.selection!!.ref, OnlineLyricsFormat.PLAIN)
        env.joinControllerWork()

        assertEquals(0, env.storage.commits.get())
        assertTrue(env.storage.allRows().isEmpty())
        assertEquals(invalidationsBefore, env.invalidations.size)
        assertEquals(1, env.connector.requests.size)
        val after = env.repository.findLyrics(track.toLyricsIdentity()) as LyricsLookupResult.Found
        assertEquals(before.lyrics.source, after.lyrics.source)
        assertEquals(before.lyrics.revision, after.lyrics.revision)
        // Existing lyrics stay available for comparison throughout.
        assertSame(opened.existing, env.state.existing)
    }

    // --- Existing lyrics comparison --------------------------------------------------------------

    @Test fun existingLyricsKeepTheirSourceIdentityAndRevision() = sessionTest { env ->
        val track = song()
        env.embedded.set(embeddedLyrics(track, "Embedded words"))
        val embedded = env.open(track).existing as OnlineLyricsExistingLyrics.Present
        assertTrue(embedded.lyrics.source is LyricsSource.Embedded)
        assertFalse(embedded.isAppManaged)
        assertTrue(embedded.lyrics.revision.isNotEmpty())

        val other = song(id = 2L, volume = "card")
        val row = env.storage.put(other.toLyricsIdentity().trackKey, "Edited locally")
        val managed = env.open(other).existing as OnlineLyricsExistingLyrics.Present
        assertTrue(managed.isAppManaged)
        assertEquals(LyricsSource.LocalOverride(row.id), managed.lyrics.source)
        assertEquals(row.revision, managed.lyrics.revision)
    }

    @Test fun ambiguousOrUnreadableLyricsAreNeverTreatedAsAbsent() = sessionTest { env ->
        val track = song()
        env.embedded.set(embeddedLyrics(track, "Embedded words", complete = false))
        val state = env.open(track)
        assertTrue(state.existing is OnlineLyricsExistingLyrics.Indeterminate)
        env.respond(json(record().toString()))
        env.search(state.target!!.suggestedParameters.lookup())
        env.selectReady(env.results().results.single().ref, OnlineLyricsFormat.SYNCED)
        val confirmation = env.controller.requestSave().confirmation()
        assertTrue(confirmation.existing is OnlineLyricsExistingLyrics.Indeterminate)
        assertEquals(0, env.storage.commits.get())

        val key = track.toLyricsIdentity().trackKey
        env.storage.put(key, "One")
        env.storage.put(key, "Two")
        env.controller.refreshExisting()
        val ambiguous = env.awaitState { (it.existing as? OnlineLyricsExistingLyrics.Indeterminate)?.overrideCount == 2 }
        assertNotNull(ambiguous.existing)
        assertEquals(OnlineLyricsSaveProblem.TARGET_AMBIGUOUS, env.controller.requestSave().notSaved().problem)
        assertEquals(0, env.storage.commits.get())
    }

    // --- Persistence -------------------------------------------------------------------------------

    @Test fun anExplicitSaveStoresTheExactDocumentWithItsProvenance() = sessionTest { env ->
        val track = song()
        val identity = track.toLyricsIdentity()
        val prepared = env.prepared(track, OnlineLyricsFormat.SYNCED)
        // The local lookup is cached (and never expires here) before the save.
        assertEquals(LyricsLookupResult.NoRootsConfigured, env.repository.findLyrics(identity))

        val saved = env.controller.requestSave().saved()
        val row = env.storage.rowsFor(identity.trackKey).single()
        assertArrayEquals(LrclibFixtures.SYNCED.toByteArray(Charsets.UTF_8), row.sourceBytes)
        assertEquals(prepared.source.revision, row.checksum)
        assertEquals("lrclib:3141", row.originId)
        assertEquals(row.checksum, row.originRevision)
        assertEquals(prepared.timing.name, row.timing)
        assertEquals(OnlineLyricsSavedOrigin("lrclib", "3141", OnlineLyricsFormat.SYNCED, unchanged = true), OnlineLyricsOrigin.of(row))
        assertEquals(row.id, saved.overrideId)
        assertEquals(prepared.provenance, saved.provenance)

        // Readers see the new lyrics through the existing invalidation, with nothing sent.
        assertTrue(env.invalidations.any { it.trackKey == identity.trackKey })
        val found = env.repository.findLyrics(identity) as LyricsLookupResult.Found
        assertEquals(LyricsSource.LocalOverride(row.id), found.lyrics.source)
        assertEquals(LrclibFixtures.SYNCED, found.lyrics.sourceDocument!!.originalText)
        assertTrue(env.state.save is OnlineLyricsSaveOutcome.Saved)
        val existing = env.awaitState { (it.existing as? OnlineLyricsExistingLyrics.Present)?.isAppManaged == true }
        assertEquals(row.revision, (existing.existing as OnlineLyricsExistingLyrics.Present).lyrics.revision)
        assertEquals(1, env.connector.requests.size)
    }

    @Test fun replacingExistingLyricsNeedsAConfirmationBoundToThatSave() = sessionTest { env ->
        val track = song()
        env.embedded.set(embeddedLyrics(track, "Embedded words"))
        env.prepared(track, OnlineLyricsFormat.PLAIN)
        val confirmation = env.controller.requestSave().confirmation()
        assertTrue(env.state.save is OnlineLyricsSaveOutcome.ConfirmationRequired)
        assertTrue(confirmation.existing is OnlineLyricsExistingLyrics.Present)
        assertEquals(OnlineLyricsProvenance("lrclib", "3141", OnlineLyricsFormat.PLAIN), confirmation.provenance)
        assertEquals(0, env.storage.commits.get())

        env.controller.confirmSave(confirmation).saved()
        val row = env.storage.allRows().single()
        assertEquals(LrclibFixtures.PLAIN, row.sourceBytes.toString(Charsets.UTF_8))
        // An app-managed override takes precedence as for the editor; the tags are untouched.
        val found = env.repository.findLyrics(track.toLyricsIdentity()) as LyricsLookupResult.Found
        assertEquals(LyricsSource.LocalOverride(row.id), found.lyrics.source)
        // One confirmation authorizes one save.
        assertEquals(OnlineLyricsSaveProblem.STALE_CONFIRMATION, env.controller.confirmSave(confirmation).notSaved().problem)
        assertEquals(1, env.storage.commits.get())
    }

    @Test fun aConfirmationCannotSaveAnotherFormatOrTrack() = sessionTest { env ->
        val track = song()
        env.embedded.set(embeddedLyrics(track, "Embedded words"))
        env.prepared(track, OnlineLyricsFormat.SYNCED)
        val forSynced = env.controller.requestSave().confirmation()
        env.selectReady(env.state.selection!!.ref, OnlineLyricsFormat.PLAIN)
        assertEquals(OnlineLyricsSaveProblem.STALE_CONFIRMATION, env.controller.confirmSave(forSynced).notSaved().problem)

        val forPlain = env.controller.requestSave().confirmation()
        env.open(song(id = 2L, volume = "card"))
        assertEquals(OnlineLyricsSaveProblem.STALE_CONFIRMATION, env.controller.confirmSave(forPlain).notSaved().problem)
        assertEquals(0, env.storage.commits.get())
        assertTrue(env.storage.allRows().isEmpty())
    }

    @Test fun lyricsChangedAfterTheyWereShownAreNeverReplacedSilently() = sessionTest { env ->
        val track = song()
        env.prepared(track, OnlineLyricsFormat.SYNCED)
        assertTrue(env.state.existing is OnlineLyricsExistingLyrics.Absent)
        // Lyrics appear locally after the comparison was shown.
        env.embedded.set(embeddedLyrics(track, "New embedded words"))
        val changed = env.controller.requestSave().notSaved()
        assertEquals(OnlineLyricsSaveProblem.LOCAL_LYRICS_CHANGED, changed.problem)
        assertTrue(env.state.existing is OnlineLyricsExistingLyrics.Present)

        val confirmation = env.controller.requestSave().confirmation()
        env.embedded.set(embeddedLyrics(track, "Edited again"))
        assertEquals(OnlineLyricsSaveProblem.LOCAL_LYRICS_CHANGED, env.controller.confirmSave(confirmation).notSaved().problem)
        assertEquals(0, env.storage.commits.get())
    }

    @Test fun aRevisionConflictAtCommitPreservesTheNewerLyrics() = sessionTest { env ->
        val track = song()
        val key = track.toLyricsIdentity().trackKey
        val original = env.storage.put(key, "Saved in the editor")
        env.prepared(track, OnlineLyricsFormat.SYNCED)
        val confirmation = env.controller.requestSave().confirmation()

        val gate = CompletableDeferred<Unit>()
        env.storage.beforeTransaction = gate
        val pending = env.controller.confirmSave(confirmation)
        withTimeout(5_000) { env.storage.commitStarted.await() }
        // The editor saves a newer revision after the session's final check.
        env.storage.put(key, "Newer editor text", id = original.id)
        gate.complete(Unit)

        val refused = pending.notSaved()
        assertEquals(OnlineLyricsSaveProblem.LOCAL_LYRICS_CHANGED, refused.problem)
        assertEquals(LyricsEditError.REVISION_CONFLICT, refused.storageError)
        assertEquals("Newer editor text", env.storage.rowsFor(key).single().sourceBytes.toString(Charsets.UTF_8))
        assertEquals(0, env.storage.writes.get())
    }

    @Test fun missingAndAmbiguousTargetsAreRejected() = sessionTest { env ->
        val track = song()
        val key = track.toLyricsIdentity().trackKey
        env.prepared(track, OnlineLyricsFormat.SYNCED)
        env.storage.missing += key
        val missing = env.controller.requestSave().notSaved()
        assertEquals(OnlineLyricsSaveProblem.TARGET_MISSING, missing.problem)
        assertEquals(LyricsEditError.TARGET_MISSING, missing.storageError)
        env.storage.missing -= key
        env.storage.ambiguous += key
        assertEquals(OnlineLyricsSaveProblem.TARGET_AMBIGUOUS, env.controller.requestSave().notSaved().problem)
        assertEquals(0, env.storage.writes.get())
    }

    @Test fun duplicateTracksKeepIndependentIdentities() = sessionTest { env ->
        val primary = song(id = 1L, volume = "primary")
        val card = song(id = 1L, volume = "card")
        assertNotEquals(primary.toLyricsIdentity().trackKey, card.toLyricsIdentity().trackKey)
        env.prepared(primary, OnlineLyricsFormat.SYNCED)
        env.controller.requestSave().saved()
        assertEquals(1, env.storage.rowsFor(primary.toLyricsIdentity().trackKey).size)
        assertTrue(env.storage.rowsFor(card.toLyricsIdentity().trackKey).isEmpty())
        assertEquals(LyricsLookupResult.NoRootsConfigured, env.repository.findLyrics(card.toLyricsIdentity()))
        assertTrue(env.open(card).existing is OnlineLyricsExistingLyrics.Absent)
    }

    @Test fun cancellationBeforeTheCommitBoundaryWritesNothing() = sessionTest { env ->
        env.prepared()
        val gate = CompletableDeferred<Unit>()
        env.storage.beforeTransaction = gate
        val pending = env.controller.requestSave()
        withTimeout(5_000) { env.storage.commitStarted.await() }
        env.controller.close()
        assertEquals(OnlineLyricsSaveProblem.CANCELLED, pending.notSaved().problem)
        gate.complete(Unit)
        assertFalse(withTimeout(5_000) { env.storage.guardAnswered.await() })
        env.joinControllerWork()
        assertEquals(0, env.storage.writes.get())
        assertTrue(env.storage.allRows().isEmpty())
    }

    @Test fun aSaveCommittedBeforeCancellationIsReportedAsSaved() = sessionTest { env ->
        env.prepared()
        val gate = CompletableDeferred<Unit>()
        env.storage.afterGuard = gate
        val pending = env.controller.requestSave()
        assertTrue(withTimeout(5_000) { env.storage.guardAnswered.await() })
        // Past the boundary: closing the session and ending the owner cannot undo or hide it.
        env.controller.close()
        env.controllerJob.cancel()
        gate.complete(Unit)
        val saved = pending.saved()
        assertEquals(1, env.storage.writes.get())
        assertEquals(saved.overrideId, env.storage.allRows().single().id)
        env.controllerJob.join()
    }

    @Test fun revocationBeforeTheSaveCommitBoundarySavesNothing() = sessionTest { env ->
        env.prepared()
        val gate = CompletableDeferred<Unit>()
        env.storage.beforeTransaction = gate
        val pending = env.controller.requestSave()
        withTimeout(5_000) { env.storage.commitStarted.await() }
        env.policy.setFeatureEnabled(OnlineFeature.LYRICS, false)
        assertEquals(OnlineLyricsSaveProblem.NOT_AUTHORIZED, pending.notSaved().problem)
        gate.complete(Unit)
        assertFalse(withTimeout(5_000) { env.storage.guardAnswered.await() })
        assertEquals(0, env.storage.writes.get())
        // Re-enabling does not let the stale selection save.
        env.policy.setFeatureEnabled(OnlineFeature.LYRICS, true)
        assertEquals(OnlineLyricsSaveProblem.NO_SELECTION, env.controller.requestSave().notSaved().problem)
        assertEquals(1, env.storage.commits.get())
    }

    @Test fun duplicateSaveRequestsCommitOnce() = sessionTest { env ->
        env.prepared()
        val gate = CompletableDeferred<Unit>()
        env.storage.beforeTransaction = gate
        val first = env.controller.requestSave()
        withTimeout(5_000) { env.storage.commitStarted.await() }
        assertEquals(OnlineLyricsSaveProblem.SAVE_IN_PROGRESS, env.controller.requestSave().notSaved().problem)
        assertTrue(env.state.save is OnlineLyricsSaveStatus.Saving)
        gate.complete(Unit)
        first.saved()
        assertEquals(1, env.storage.commits.get())
        assertEquals(1, env.storage.writes.get())
    }

    @Test fun aRestoreBeforeTheCommitInvalidatesThePendingSave() = sessionTest { env ->
        val track = song()
        env.prepared(track)
        val gate = CompletableDeferred<Unit>()
        env.storage.beforeTransaction = gate
        val pending = env.controller.requestSave()
        withTimeout(5_000) { env.storage.commitStarted.await() }
        env.storage.restore()
        gate.complete(Unit)
        val refused = pending.notSaved()
        assertEquals(OnlineLyricsSaveProblem.LOCAL_LYRICS_CHANGED, refused.problem)
        assertEquals(LyricsEditError.RESTORE_CONFLICT, refused.storageError)
        assertEquals(0, env.storage.writes.get())
    }

    @Test fun anInAppRestoreResetsConsentAndEndsSearchesAndPendingSaves() = sessionTest { env ->
        val track = song()
        val key = track.toLyricsIdentity().trackKey
        val kept = env.storage.put(key, "Previously saved")
        env.prepared(track)
        val confirmation = env.controller.requestSave().confirmation()

        val reset = OnlineRestoreReset(policy = { env.policy }, temporaryData = OperationManagerTemporaryData { env.manager })
        reset.reset()
        assertFalse(env.policy.isAuthorized(OnlineFeature.LYRICS))
        assertFalse(env.policy.access.value.isMasterAuthorized)
        val state = env.awaitState { it.search is OnlineLyricsSearchStatus.NotAuthorized || it.search == OnlineLyricsSearchStatus.Idle }
        assertNull(state.selection)
        assertFalse(env.manager.hasTemporaryData)
        assertEquals(OnlineLyricsSaveProblem.STALE_CONFIRMATION, env.controller.confirmSave(confirmation).notSaved().problem)
        // Local lyrics are not part of the online reset.
        assertEquals(listOf(kept), env.storage.rowsFor(key))
    }

    @Test fun aStorageFailureAfterTheBoundaryIsNotReportedAsSaved() = sessionTest { env ->
        env.prepared()
        env.storage.failWrite = true
        val failed = env.controller.requestSave().notSaved()
        assertEquals(OnlineLyricsSaveProblem.STORAGE_REJECTED, failed.problem)
        assertEquals(LyricsEditError.STORAGE, failed.storageError)
        assertTrue(env.storage.allRows().isEmpty())
    }

    @Test fun savedLyricsStayAvailableOfflineAfterRevocationAndClearing() = sessionTest { env ->
        val track = song()
        val identity = track.toLyricsIdentity()
        env.prepared(track, OnlineLyricsFormat.PLAIN)
        val saved = env.controller.requestSave().saved()

        env.policy.disableOnlineFeatures()
        env.awaitState { it.search is OnlineLyricsSearchStatus.NotAuthorized }
        assertTrue(env.manager.clearTemporaryData())
        env.controller.close()
        env.repository.invalidate(LyricsInvalidation())

        val row = env.storage.rowsFor(identity.trackKey).single()
        assertEquals(saved.overrideId, row.id)
        val found = env.repository.findLyrics(identity) as LyricsLookupResult.Found
        assertEquals(LyricsSource.LocalOverride(row.id), found.lyrics.source)
        assertEquals(LrclibFixtures.PLAIN, found.lyrics.sourceDocument!!.originalText)
        assertEquals(1, env.connector.requests.size)
    }

    @Test fun savedLyricsReportTheirOriginAsTheCurrentLyrics() = sessionTest { env ->
        env.prepared()
        env.controller.requestSave().saved()
        val present = env.awaitState { (it.existing as? OnlineLyricsExistingLyrics.Present)?.isAppManaged == true }
            .existing as OnlineLyricsExistingLyrics.Present
        assertEquals(OnlineLyricsSavedOrigin("lrclib", "3141", OnlineLyricsFormat.SYNCED, unchanged = true), present.savedOrigin)

        // Lyrics read from the music file have no saved origin.
        val other = song(id = 2L, displayName = "02 Other.flac")
        env.embedded.set(embeddedLyrics(other, "Embedded synthetic line"))
        val embedded = env.open(other).existing as OnlineLyricsExistingLyrics.Present
        assertNull(embedded.savedOrigin)
    }

    // --- Editor handoff ---------------------------------------------------------------------------

    @Test fun theEditorReceivesTheExactSelectedDocumentWithoutSavingIt() = sessionTest { env ->
        val track = song()
        val prepared = env.prepared(track, OnlineLyricsFormat.SYNCED)
        val handoff = env.controller.editorHandoff()
        assertNotNull(handoff)
        assertArrayEquals(LrclibFixtures.SYNCED.toByteArray(Charsets.UTF_8), handoff!!.bytes)
        assertEquals(track.toLyricsIdentity().trackKey, handoff.song.toLyricsIdentity().trackKey)
        assertEquals(prepared.provenance, handoff.provenance)
        assertNull("No current lyrics existed", handoff.current)
        // Handing over writes nothing and sends nothing more.
        assertEquals(0, env.storage.commits.get())
        assertEquals(1, env.connector.requests.size)
    }

    @Test fun nothingIsHandedOverWithoutAReadySelectionOrAfterRevocation() = sessionTest { env ->
        assertNull(env.controller.editorHandoff())
        env.open(song())
        assertNull(env.controller.editorHandoff())

        // An instrumental record has nothing to hand over.
        env.respond(json(record(instrumental = true, plainLyrics = null, syncedLyrics = null).toString()))
        env.search(env.state.target!!.suggestedParameters.lookup())
        val instrumental = env.select(env.results().results.single().ref, OnlineLyricsFormat.PLAIN)
        assertFalse(instrumental is OnlineLyricsPreparation.Ready)
        assertNull(env.controller.editorHandoff())

        env.respond(json(record().toString()))
        env.search(env.state.target!!.suggestedParameters.lookup())
        env.selectReady(env.results().results.single().ref, OnlineLyricsFormat.SYNCED)
        assertNotNull(env.controller.editorHandoff())
        env.policy.setFeatureEnabled(OnlineFeature.LYRICS, false)
        assertNull(env.controller.editorHandoff())
        env.policy.setFeatureEnabled(OnlineFeature.LYRICS, true)
        assertNull("Reauthorization never revives a discarded selection", env.controller.editorHandoff())
    }

    @Test fun closingTheSessionLeavesNothingToHandOver() = sessionTest { env ->
        env.prepared()
        env.controller.close()
        assertNull(env.controller.editorHandoff())
    }

    // --- Sources ----------------------------------------------------------------------------------

    @Test fun aSessionAsksOnlyItsOwnSourceInsideAnAuthorizedOperation() {
        val fake = FakeOnlineLyricsSource()
        sessionTest(source = fake) { env ->
            env.open(song())
            assertEquals("Opening asks nothing", 0, fake.calls.get())
            env.search(env.state.target!!.suggestedParameters.lookup())
            assertTrue(env.finishedSearch() is OnlineLyricsSearchStatus.NoResults)
            env.search(OnlineLyricsQuery.keywords("Tide"))
            env.finishedSearch()
            assertEquals(2, fake.calls.get())
            assertTrue("Nothing reached the network", env.connector.requests.isEmpty())

            // NoResults holds no provider data, so revocation has nothing to discard and the
            // status stays as it is; the next search is the one refused.
            env.policy.setFeatureEnabled(OnlineFeature.LYRICS, false)
            env.search(OnlineLyricsQuery.keywords("Tide"))
            assertTrue(env.finishedSearch() is OnlineLyricsSearchStatus.NotAuthorized)
            env.joinControllerWork()
            assertEquals("An unauthorized search asks nothing", 2, fake.calls.get())
        }
    }

    // --- Search interface host ----------------------------------------------------------------------

    private class HostEnv(
        val host: OnlineLyricsSearchHost,
        val playing: MutableStateFlow<String?>,
        var created: Int,
        val usage: PlaybackFileUsage
    )

    private suspend fun Env.withHost(
        availability: OnlineLyricsFeatureAvailability = OnlineLyricsFeatureAvailability.Available(LrclibLyricsSource),
        block: suspend (HostEnv) -> Unit
    ) {
        val usage = PlaybackFileUsage()
        val hostJob = SupervisorJob()
        try {
            val playing = MutableStateFlow<String?>(null)
            lateinit var hostEnv: HostEnv
            val host = OnlineLyricsSearchHost(
                availability = availability,
                policy = { policy },
                createController = { hostEnv.created++; controller },
                currentTrackKey = playing,
                scope = CoroutineScope(hostJob + Dispatchers.Default),
                playbackUsage = usage
            )
            hostEnv = HostEnv(host, playing, created = 0, usage = usage)
            block(hostEnv)
        } finally {
            hostJob.cancelAndJoin()
        }
    }

    private suspend fun OnlineLyricsSearchHost.awaitVisibility(expected: OnlineLyricsSearchVisibility) {
        withTimeout(5_000) { visibility.first { it == expected } }
    }

    @Test fun withoutAvailabilityTheHostCreatesAndOffersNothing() = runBlocking {
        val job = SupervisorJob()
        try {
            var policies = 0
            var controllers = 0
            val host = OnlineLyricsSearchHost(
                availability = OnlineLyricsFeatureAvailability.Unavailable,
                policy = { policies++; error("The policy is never needed") },
                createController = { controllers++; error("No controller is ever created") },
                currentTrackKey = MutableStateFlow("track"),
                scope = CoroutineScope(job + Dispatchers.Default)
            )
            assertNull(host.source)
            assertFalse(host.entryAvailable.value)
            assertFalse(host.open(song()))
            assertFalse(host.openFromLibrary(song()))
            host.search(OnlineLyricsSearchParameters.from(song()).lookup())
            assertNull(host.takeEditorHandoff())
            assertEquals(OnlineLyricsSearchVisibility.HIDDEN, host.visibility.value)
            assertEquals(0, policies)
            assertEquals(0, controllers)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun openingTheInterfaceStartsANewSessionAndSendsNothing() = sessionTest { env ->
        env.withHost { h ->
            assertTrue(h.host.open(song()))
            assertEquals(OnlineLyricsSearchVisibility.OPEN, h.host.visibility.value)
            val first = env.awaitState { it.target != null }.target!!
            h.host.close()
            assertEquals(OnlineLyricsSearchVisibility.HIDDEN, h.host.visibility.value)
            assertNull(env.state.target)
            assertTrue(h.host.open(song()))
            val second = env.awaitState { it.target != null }.target!!
            assertNotEquals("Reopening never shows an earlier session", first.sessionId, second.sessionId)
            assertEquals("One controller for the ViewModel's lifetime", 1, h.created)
            env.joinControllerWork()
            assertTrue(env.connector.requests.isEmpty())
        }
    }

    @Test fun theInterfaceOpensOnlyWhileLyricsAreAuthorized() = sessionTest(consented(features = emptySet())) { env ->
        env.withHost { h ->
            assertFalse(h.host.open(song()))
            assertFalse(h.host.openFromLibrary(song()))
            assertEquals(0, h.created)
            assertEquals(OnlineLyricsSearchVisibility.HIDDEN, h.host.visibility.value)
        }
    }

    @Test fun closingTheInterfaceCancelsItsSearch() = sessionTest { env ->
        env.withHost { h ->
            val track = song()
            h.playing.value = track.toLyricsIdentity().trackKey
            h.host.open(track)
            env.awaitState { it.existing !is OnlineLyricsExistingLyrics.Loading }
            val gate = CountDownLatch(1)
            val (stream, exchange) = gated(record().toString(), gate)
            env.respond(exchange)
            env.clock.advance(120_000L)
            h.host.search(env.state.target!!.suggestedParameters.lookup())
            stream.reading.awaitOnIo()
            h.host.close()
            gate.countDown()
            env.awaitIdleOperations()
            env.joinControllerWork()
            assertEquals(OnlineLyricsSessionState(), env.state)
            assertFalse(env.manager.hasTemporaryData)
        }
    }

    @Test fun aSongChangeEndsTheOpenSession() = sessionTest { env ->
        env.withHost { h ->
            val track = song()
            h.playing.value = track.toLyricsIdentity().trackKey
            h.host.open(track)
            env.awaitState { it.existing !is OnlineLyricsExistingLyrics.Loading }
            env.respond(json(record().toString()))
            env.clock.advance(120_000L)
            h.host.search(env.state.target!!.suggestedParameters.lookup())
            env.results()

            h.playing.value = song(id = 2L, displayName = "02 Other.flac").toLyricsIdentity().trackKey
            h.host.awaitVisibility(OnlineLyricsSearchVisibility.SONG_CHANGED)
            assertEquals(OnlineLyricsSessionState(), env.state)
            assertFalse(env.manager.hasTemporaryData)
            // Searches are refused until the user opens a new session.
            h.host.search(OnlineLyricsSearchParameters.from(track).lookup())
            env.joinControllerWork()
            assertEquals(1, env.connector.requests.size)
        }
    }

    // --- Library-bound sessions --------------------------------------------------------------------

    private fun playbackKeys(song: Song) = PlaybackFileUsage.keys(song.uri.toString())

    /** Loads [song] (or nothing) in the fake player and waits until the host has handled it. */
    private suspend fun HostEnv.load(song: Song?) {
        val key = song?.toLyricsIdentity()?.trackKey
        playing.value = key
        withTimeout(5_000) { host.handledTrackKey.first { it == key } }
    }

    @Test fun aLibrarySessionTargetsTheChosenSongAndSendsNothing() = sessionTest { env ->
        env.withHost { h ->
            val playing = song(id = 1L, displayName = "01 Tide.flac")
            val chosen = song(id = 2L, title = "Undertow", displayName = "02 Undertow.flac")
            h.playing.value = playing.toLyricsIdentity().trackKey

            assertTrue(h.host.openFromLibrary(chosen))

            val target = env.awaitState { it.target != null }.target!!
            assertEquals(chosen.toLyricsIdentity().trackKey, target.trackKey)
            assertEquals("Undertow", target.suggestedParameters.title)
            assertEquals(OnlineLyricsSearchVisibility.OPEN, h.host.visibility.value)
            // Playback is only observed: the loaded track is unchanged, and nothing was requested.
            assertEquals(playing.toLyricsIdentity().trackKey, h.playing.value)
            env.joinControllerWork()
            assertTrue(env.connector.requests.isEmpty())
        }
    }

    @Test fun aLibrarySessionSurvivesUnrelatedTrackChanges() = sessionTest { env ->
        env.withHost { h ->
            val chosen = song(id = 2L, displayName = "02 Undertow.flac")
            h.playing.value = song(id = 1L).toLyricsIdentity().trackKey
            h.host.openFromLibrary(chosen)
            env.awaitState { it.existing !is OnlineLyricsExistingLyrics.Loading }
            env.respond(json(record().toString()))
            env.clock.advance(120_000L)
            h.host.search(env.state.target!!.suggestedParameters.lookup())
            env.results()

            h.load(song(id = 3L, displayName = "03 Other.flac"))
            h.load(null)
            h.load(chosen)
            h.load(song(id = 4L, displayName = "04 Another.flac"))
            env.joinControllerWork()

            assertEquals(OnlineLyricsSearchVisibility.OPEN, h.host.visibility.value)
            assertEquals(chosen.toLyricsIdentity().trackKey, env.state.target?.trackKey)
            assertTrue("The results are kept", env.state.search is OnlineLyricsSearchStatus.Results)
        }
    }

    @Test fun aNowPlayingSessionStillEndsWhenTheTrackChangesAfterALibrarySession() = sessionTest { env ->
        env.withHost { h ->
            h.host.openFromLibrary(song(id = 2L, displayName = "02 Undertow.flac"))
            env.awaitState { it.target != null }
            val track = song(id = 1L)
            h.load(track)
            h.host.open(track)
            env.awaitState { it.target?.trackKey == track.toLyricsIdentity().trackKey }

            h.load(song(id = 3L, displayName = "03 Other.flac"))

            h.host.awaitVisibility(OnlineLyricsSearchVisibility.SONG_CHANGED)
            assertEquals(OnlineLyricsSessionState(), env.state)
        }
    }

    @Test fun aLibrarySessionSavesAndHandsOffItsOwnTarget() = sessionTest { env ->
        env.withHost { h ->
            val playing = song(id = 1L)
            val chosen = song(id = 2L, displayName = "02 Undertow.flac")
            h.playing.value = playing.toLyricsIdentity().trackKey
            h.host.openFromLibrary(chosen)
            env.awaitState { it.existing !is OnlineLyricsExistingLyrics.Loading }
            env.respond(json(record().toString()))
            env.clock.advance(120_000L)
            h.host.search(env.state.target!!.suggestedParameters.lookup())
            env.selectReady(env.results().results.single().ref, OnlineLyricsFormat.SYNCED)

            // The chosen song has no lyrics yet, so nothing is replaced and no confirmation is asked.
            env.controller.requestSave().saved()
            assertEquals(1, env.storage.rowsFor(chosen.toLyricsIdentity().trackKey).size)
            assertTrue(env.storage.rowsFor(playing.toLyricsIdentity().trackKey).isEmpty())

            val handoff = h.host.takeEditorHandoff()!!
            assertEquals(chosen.toLyricsIdentity().trackKey, handoff.song.toLyricsIdentity().trackKey)
        }
    }

    @Test fun aNowPlayingSessionShowsWritingAsInUse() = fileWriteTest { env, files, track ->
        env.withHost { h ->
            h.playing.value = track.toLyricsIdentity().trackKey
            h.host.open(track)
            env.awaitState { it.target != null }
            assertEquals(OnlineLyricsFileWriteSupport.IN_USE, env.state.fileWriteSupport)
            h.host.close()

            h.host.openFromLibrary(song(id = 2L, displayName = "02 Undertow.flac"))
            env.awaitState { it.target != null }
            assertEquals(OnlineLyricsFileWriteSupport.SUPPORTED, env.state.fileWriteSupport)
            assertEquals(0, files.inspections.get())
        }
    }

    /** A library session for [chosen] with a ready selection; [chosen] is not the loaded track. */
    private suspend fun Env.libraryReady(h: HostEnv, chosen: Song) {
        h.load(song(id = 9L, displayName = "09 Elsewhere.flac"))
        h.host.openFromLibrary(chosen)
        awaitState { it.existing !is OnlineLyricsExistingLyrics.Loading }
        respond(json(record().toString()))
        clock.advance(120_000L)
        h.host.search(state.target!!.suggestedParameters.lookup())
        selectReady(results().results.single().ref, OnlineLyricsFormat.SYNCED)
    }

    @Test fun anInactiveLibrarySongIsWrittenAfterConfirmationAndPermission() = fileWriteTest { env, files, track ->
        env.withHost { h ->
            env.libraryReady(h, track)
            h.host.requestFileWrite()
            val confirmation = (env.fileWrite { it is OnlineLyricsFileWriteStatus.ConfirmationRequired }
                as OnlineLyricsFileWriteStatus.ConfirmationRequired).confirmation
            assertEquals(track.toLyricsIdentity().trackKey, confirmation.song.toLyricsIdentity().trackKey)
            h.host.onFileWritePermissionResult(h.host.confirmFileWrite(confirmation)!!.id, granted = true)
            assertTrue(env.fileWritten().changed)
            assertEquals(1, files.writes.get())
        }
    }

    @Test fun aLibrarySongHeldByPlaybackIsNotWritten() = fileWriteTest { env, files, track ->
        env.withHost { h ->
            env.libraryReady(h, track)
            // For example a paused, preloaded or crossfade-standby period of another player.
            h.usage.acquire(playbackKeys(track)).use {
                h.host.requestFileWrite()
                assertEquals(OnlineLyricsFileWriteProblem.PLAYBACK_CONFLICT, env.fileNotWritten())
            }
            assertEquals(0, files.inspections.get())
            assertEquals(0, files.writeCalls.get())
        }
    }

    @Test fun aSongThatBecomesHeldBeforeThePermissionAnswerIsNotWritten() = fileWriteTest { env, files, track ->
        env.withHost { h ->
            env.libraryReady(h, track)
            h.host.requestFileWrite()
            val confirmation = (env.fileWrite { it is OnlineLyricsFileWriteStatus.ConfirmationRequired }
                as OnlineLyricsFileWriteStatus.ConfirmationRequired).confirmation
            val authorization = h.host.confirmFileWrite(confirmation)!!
            h.usage.acquire(playbackKeys(track)).use {
                h.host.onFileWritePermissionResult(authorization.id, granted = true)
                assertEquals(OnlineLyricsFileWriteProblem.PLAYBACK_CONFLICT, env.fileNotWritten())
            }
            assertEquals(0, files.writeCalls.get())
        }
    }

    @Test fun aLibrarySongThatBecomesTheLoadedTrackIsNotWritten() = fileWriteTest { env, files, track ->
        env.withHost { h ->
            env.libraryReady(h, track)
            h.load(track)
            // Still the same library session, with its target unchanged.
            assertEquals(OnlineLyricsSearchVisibility.OPEN, h.host.visibility.value)
            assertEquals(track.toLyricsIdentity().trackKey, env.state.target?.trackKey)

            h.host.requestFileWrite()

            assertEquals(OnlineLyricsFileWriteProblem.PLAYBACK_CONFLICT, env.fileNotWritten())
            assertEquals(0, files.writeCalls.get())
        }
    }

    @Test fun openingNowPlayingDuringALibraryWriteNeitherCancelsNorShowsIt() = fileWriteTest { env, files, track ->
        env.withHost { h ->
            env.libraryReady(h, track)
            val gate = CompletableDeferred<Unit>()
            files.afterBoundary = gate
            h.host.requestFileWrite()
            val confirmation = (env.fileWrite { it is OnlineLyricsFileWriteStatus.ConfirmationRequired }
                as OnlineLyricsFileWriteStatus.ConfirmationRequired).confirmation
            h.host.onFileWritePermissionResult(h.host.confirmFileWrite(confirmation)!!.id, granted = true)
            assertTrue(withTimeout(5_000) { files.boundaryAnswered.await() })

            // The user opens Now Playing's search for the loaded track while the library write commits.
            val nowPlaying = song(id = 9L, displayName = "09 Elsewhere.flac")
            assertTrue(h.host.open(nowPlaying))
            env.awaitState { it.target?.trackKey == nowPlaying.toLyricsIdentity().trackKey }
            assertEquals(OnlineLyricsFileWriteSupport.IN_USE, env.state.fileWriteSupport)
            // A new write cannot start for the loaded track, and the committing one is not shown here.
            h.host.requestFileWrite()
            assertEquals(OnlineLyricsFileWriteStatus.Idle, env.state.fileWrite)

            gate.complete(Unit)
            env.joinControllerWork()

            assertEquals(1, files.writeCalls.get())
            assertEquals(1, files.writes.get())
            assertEquals(nowPlaying.toLyricsIdentity().trackKey, env.state.target?.trackKey)
            assertEquals(OnlineLyricsFileWriteStatus.Idle, env.state.fileWrite)
            assertEquals(OnlineLyricsSearchVisibility.OPEN, h.host.visibility.value)
            // The library song's write is followed up even though its session is gone.
            assertEquals(track.id, files.settled.single().first.id)
            assertTrue(files.settled.single().second is OnlineLyricsFileWriteStatus.Written)
        }
    }

    @Test fun revokingLyricsClosesTheInterface() = sessionTest { env ->
        env.withHost { h ->
            h.host.open(song())
            env.awaitState { it.target != null }
            env.policy.setFeatureEnabled(OnlineFeature.LYRICS, false)
            h.host.awaitVisibility(OnlineLyricsSearchVisibility.HIDDEN)
            assertNull(env.state.target)
        }
    }

    @Test fun handingOverToTheEditorClosesTheInterface() = sessionTest { env ->
        env.withHost { h ->
            val track = song()
            h.host.open(track)
            env.awaitState { it.existing !is OnlineLyricsExistingLyrics.Loading }
            assertNull("Nothing selected: the interface stays open", h.host.takeEditorHandoff())
            assertEquals(OnlineLyricsSearchVisibility.OPEN, h.host.visibility.value)
            env.respond(json(record().toString()))
            env.search(env.state.target!!.suggestedParameters.lookup())
            env.selectReady(env.results().results.single().ref, OnlineLyricsFormat.SYNCED)
            val handoff = h.host.takeEditorHandoff()
            assertNotNull(handoff)
            assertEquals(OnlineLyricsSearchVisibility.HIDDEN, h.host.visibility.value)
            assertEquals(OnlineLyricsSessionState(), env.state)
            assertEquals(0, env.storage.commits.get())
        }
    }

    @Test fun aSessionCannotSaveWithoutASelectionOrSession() = sessionTest { env ->
        assertEquals(OnlineLyricsSaveProblem.NO_SESSION, env.controller.requestSave().notSaved().problem)
        env.open(song())
        assertEquals(OnlineLyricsSaveProblem.NO_SELECTION, env.controller.requestSave().notSaved().problem)
        assertEquals(0, env.storage.commits.get())
    }

    // --- Writing to the music file -------------------------------------------------------------

    /** A session whose music file is [FakeOnlineLyricsFileWriting]; what it writes, the repository reads. */
    private fun fileWriteTest(
        uncaught: CoroutineExceptionHandler? = null,
        block: suspend CoroutineScope.(Env, FakeOnlineLyricsFileWriting, Song) -> Unit
    ) {
        val files = FakeOnlineLyricsFileWriting()
        val track = song()
        sessionTest(fileWriting = files, fileWriteFollowUp = files.followUp, uncaught = uncaught) { env ->
            files.onWritten = { text -> env.embedded.set(embeddedLyrics(track, text)) }
            this.block(env, files, track)
        }
    }

    private suspend fun Env.fileWrite(predicate: (OnlineLyricsFileWriteStatus) -> Boolean): OnlineLyricsFileWriteStatus =
        awaitState { predicate(it.fileWrite) }.fileWrite

    private suspend fun Env.fileWriteConfirmation(): OnlineLyricsFileWriteConfirmation {
        controller.requestFileWrite()
        val status = fileWrite { it !is OnlineLyricsFileWriteStatus.Checking && it != OnlineLyricsFileWriteStatus.Idle }
        assertTrue("Expected a confirmation, got $status", status is OnlineLyricsFileWriteStatus.ConfirmationRequired)
        return (status as OnlineLyricsFileWriteStatus.ConfirmationRequired).confirmation
    }

    private suspend fun Env.fileWriteAuthorization(): OnlineLyricsFileWriteAuthorization {
        val authorization = controller.confirmFileWrite(fileWriteConfirmation())
        assertNotNull(authorization)
        return authorization!!
    }

    private fun OnlineLyricsFileWriteStatus.finished() = this is OnlineLyricsFileWriteStatus.Written ||
        this is OnlineLyricsFileWriteStatus.NotWritten || this is OnlineLyricsFileWriteStatus.Restored ||
        this == OnlineLyricsFileWriteStatus.RecoveryFailed

    private suspend fun Env.fileWritten(): OnlineLyricsFileWritten {
        val status = fileWrite { it.finished() }
        assertTrue("Expected a verified write, got $status", status is OnlineLyricsFileWriteStatus.Written)
        return (status as OnlineLyricsFileWriteStatus.Written).written
    }

    private suspend fun Env.fileNotWritten(): OnlineLyricsFileWriteProblem {
        val status = fileWrite { it.finished() }
        assertTrue("Expected nothing written, got $status", status is OnlineLyricsFileWriteStatus.NotWritten)
        return (status as OnlineLyricsFileWriteStatus.NotWritten).problem
    }

    @Test fun writingToTheFileNeedsAnInspectedConfirmationAndThenPermission() = fileWriteTest { env, files, track ->
        val prepared = env.prepared(track)
        assertEquals(OnlineLyricsFileWriteSupport.SUPPORTED, env.state.fileWriteSupport)
        assertEquals(OnlineLyricsFileWriteStatus.Idle, env.state.fileWrite)

        val confirmation = env.fileWriteConfirmation()
        assertEquals(track.id, confirmation.song.id)
        assertEquals(prepared.provenance, confirmation.provenance)
        assertEquals(prepared.source.revision, confirmation.documentRevision)
        assertFalse(confirmation.replacesEmbedded)
        assertFalse(confirmation.appManagedShown)
        assertFalse(confirmation.synthetic)
        assertEquals(1, files.inspections.get())

        val authorization = env.controller.confirmFileWrite(confirmation)!!
        assertTrue(env.state.fileWrite is OnlineLyricsFileWriteStatus.AwaitingPermission)
        // One confirmation leads to one permission request.
        assertNull(env.controller.confirmFileWrite(confirmation))
        assertEquals(0, files.writeCalls.get())
        val invalidationsBefore = env.invalidations.size

        env.controller.onFileWritePermissionResult(authorization.id, granted = true, targetInUse = false)
        val written = env.fileWritten()

        assertTrue(written.changed)
        assertEquals(prepared.source.originalText, files.writtenText)
        assertEquals(1, files.published.get())
        assertTrue(env.invalidations.drop(invalidationsBefore).any { it.trackKey == track.toLyricsIdentity().trackKey })
        assertEquals(OnlineLyricsDisplayedSource.EMBEDDED, written.displayed)
        assertEquals(OnlineLyricsOverrideRemoval.NotApplicable, written.removal)
        // Nothing saved in the app and nothing more sent.
        assertEquals(0, env.storage.commits.get())
        assertEquals(1, env.connector.requests.size)
        // Followed up once (the library is refreshed), after the rescan.
        env.joinControllerWork()
        assertEquals(track.id, files.settled.single().first.id)
        assertTrue(files.settled.single().second is OnlineLyricsFileWriteStatus.Written)
    }

    @Test fun replacingEmbeddedLyricsIsStatedInTheConfirmation() = fileWriteTest { env, files, track ->
        files.embeddedText = "Embedded words"
        env.embedded.set(embeddedLyrics(track, "Embedded words"))
        env.prepared(track)
        assertTrue(env.fileWriteConfirmation().replacesEmbedded)
    }

    @Test fun aWriteToTheTrackLoadedInThePlayerIsRefusedBeforeAnythingIsInspected() = fileWriteTest { env, files, track ->
        env.prepared(track)
        // Loaded, playing or paused: the player may hold the file open either way.
        env.controller.requestFileWrite(targetInUse = true)
        assertEquals(OnlineLyricsFileWriteProblem.PLAYBACK_CONFLICT, env.fileNotWritten())
        assertEquals(0, files.inspections.get())
        assertEquals(0, files.writeCalls.get())
        // The selection is kept; once the track is no longer loaded, the write can be requested.
        assertNotNull(env.state.selection)
        env.fileWriteConfirmation()
    }

    @Test fun aTrackLoadedWhenPermissionIsAnsweredRefusesTheWrite() = fileWriteTest { env, files, track ->
        env.prepared(track)
        val authorization = env.fileWriteAuthorization()
        env.controller.onFileWritePermissionResult(authorization.id, granted = true, targetInUse = true)
        assertEquals(OnlineLyricsFileWriteProblem.PLAYBACK_CONFLICT, env.fileNotWritten())
        assertEquals(0, files.writeCalls.get())
        assertNull(files.writtenText)
    }

    @Test fun aWriteRefusedForAPendingRecoveryIsReportedAsSuch() = fileWriteTest { env, files, track ->
        files.inspectionProblem = EmbeddedLyricsWriteProblem.RECOVERY_PENDING
        env.prepared(track)
        env.controller.requestFileWrite()
        assertEquals(OnlineLyricsFileWriteProblem.RECOVERY_PENDING, env.fileNotWritten())
        assertEquals(0, files.writeCalls.get())
    }

    @Test fun aDeniedPermissionWritesNothing() = fileWriteTest { env, files, track ->
        env.prepared(track)
        val authorization = env.fileWriteAuthorization()
        env.controller.onFileWritePermissionResult(authorization.id, granted = false, targetInUse = false)
        assertEquals(OnlineLyricsFileWriteProblem.PERMISSION_DENIED, env.fileNotWritten())
        assertEquals(0, files.writeCalls.get())
    }

    @Test fun aLatePermissionResultNeverAuthorizesAnotherWrite() = fileWriteTest { env, files, track ->
        env.prepared(track)
        val first = env.fileWriteAuthorization()
        env.controller.onFileWritePermissionResult(first.id, granted = false, targetInUse = false)
        env.fileNotWritten()

        val second = env.fileWriteAuthorization()
        // The first request's result arriving again (e.g. after recreation) is ignored.
        env.controller.onFileWritePermissionResult(first.id, granted = true, targetInUse = false)
        assertTrue(env.state.fileWrite is OnlineLyricsFileWriteStatus.AwaitingPermission)
        assertEquals(0, files.writeCalls.get())

        env.controller.onFileWritePermissionResult(second.id, granted = true, targetInUse = false)
        env.fileWritten()
        assertEquals(1, files.writes.get())
    }

    @Test fun aConfirmationIsBoundToItsSelection() = fileWriteTest { env, files, track ->
        env.prepared(track, OnlineLyricsFormat.SYNCED)
        val confirmation = env.fileWriteConfirmation()
        env.selectReady(env.state.selection!!.ref, OnlineLyricsFormat.PLAIN)
        assertEquals(OnlineLyricsFileWriteStatus.Idle, env.state.fileWrite)

        assertNull(env.controller.confirmFileWrite(confirmation))
        assertEquals(OnlineLyricsFileWriteProblem.STALE_CONFIRMATION, env.fileNotWritten())
        assertEquals(0, files.writeCalls.get())
    }

    @Test fun aFileChangedAfterConfirmationIsNotWritten() = fileWriteTest { env, files, track ->
        env.prepared(track)
        val authorization = env.fileWriteAuthorization()
        files.revision = files.revision.copy(sizeBytes = 2000L)
        env.controller.onFileWritePermissionResult(authorization.id, granted = true, targetInUse = false)
        assertEquals(OnlineLyricsFileWriteProblem.FILE_CHANGED, env.fileNotWritten())
        assertEquals(0, files.writes.get())
    }

    @Test fun cancellingBeforeTheCommitBoundaryWritesNothing() = fileWriteTest { env, files, track ->
        env.prepared(track)
        val gate = CompletableDeferred<Unit>()
        files.beforeBoundary = gate
        val authorization = env.fileWriteAuthorization()
        env.controller.onFileWritePermissionResult(authorization.id, granted = true, targetInUse = false)
        withTimeout(5_000) { files.writeStarted.await() }

        env.controller.clearSelection()
        assertEquals(OnlineLyricsFileWriteProblem.CANCELLED, env.fileNotWritten())
        gate.complete(Unit)
        assertFalse(withTimeout(5_000) { files.boundaryAnswered.await() })
        env.joinControllerWork()
        assertEquals(0, files.writes.get())
        // The cancelled write's own late outcome does not replace what was reported.
        assertEquals(OnlineLyricsFileWriteProblem.CANCELLED, env.fileNotWritten())
        assertTrue("Nothing changed, so nothing is followed up", files.settled.isEmpty())
    }

    @Test fun aWriteCommittedBeforeCancellationIsReportedAsWritten() = fileWriteTest { env, files, track ->
        env.prepared(track)
        val gate = CompletableDeferred<Unit>()
        files.afterBoundary = gate
        val authorization = env.fileWriteAuthorization()
        env.controller.onFileWritePermissionResult(authorization.id, granted = true, targetInUse = false)
        assertTrue(withTimeout(5_000) { files.boundaryAnswered.await() })

        // Past the boundary: changing the selection cannot undo or hide the write.
        env.controller.clearSelection()
        assertEquals(OnlineLyricsFileWriteStatus.Writing, env.state.fileWrite)
        gate.complete(Unit)
        assertTrue(env.fileWritten().changed)
        assertEquals(1, files.writes.get())
    }

    @Test fun revocationBeforeTheFileWriteCommitBoundaryWritesNothingToTheFile() = fileWriteTest { env, files, track ->
        env.prepared(track)
        val gate = CompletableDeferred<Unit>()
        files.beforeBoundary = gate
        val authorization = env.fileWriteAuthorization()
        env.controller.onFileWritePermissionResult(authorization.id, granted = true, targetInUse = false)
        withTimeout(5_000) { files.writeStarted.await() }

        env.policy.setFeatureEnabled(OnlineFeature.LYRICS, false)
        assertEquals(OnlineLyricsFileWriteProblem.NOT_AUTHORIZED, env.fileNotWritten())
        gate.complete(Unit)
        assertFalse(withTimeout(5_000) { files.boundaryAnswered.await() })
        assertEquals(0, files.writes.get())
    }

    @Test fun clearingTemporaryDataWhileAwaitingPermissionWritesNothing() = fileWriteTest { env, files, track ->
        env.prepared(track)
        val authorization = env.fileWriteAuthorization()
        assertTrue(env.manager.clearTemporaryData())
        assertEquals(OnlineLyricsFileWriteProblem.CANCELLED, env.fileNotWritten())

        env.controller.onFileWritePermissionResult(authorization.id, granted = true, targetInUse = false)
        env.joinControllerWork()
        assertEquals(0, files.writeCalls.get())
    }

    @Test fun closingTheSessionWhileAwaitingPermissionWritesNothing() = fileWriteTest { env, files, track ->
        env.prepared(track)
        val authorization = env.fileWriteAuthorization()
        env.controller.close()
        env.controller.onFileWritePermissionResult(authorization.id, granted = true, targetInUse = false)
        env.joinControllerWork()
        assertEquals(0, files.writeCalls.get())
        assertEquals(OnlineLyricsSessionState(), env.state)
    }

    @Test fun duplicateRequestsInspectAndWriteOnce() = fileWriteTest { env, files, track ->
        env.prepared(track)
        val gate = CompletableDeferred<Unit>()
        files.afterBoundary = gate
        val confirmation = env.fileWriteConfirmation()
        env.controller.requestFileWrite()
        val authorization = env.controller.confirmFileWrite(confirmation)!!
        env.controller.onFileWritePermissionResult(authorization.id, granted = true, targetInUse = false)
        env.controller.onFileWritePermissionResult(authorization.id, granted = true, targetInUse = false)
        env.controller.requestFileWrite()
        gate.complete(Unit)
        env.fileWritten()
        env.joinControllerWork()
        assertEquals(1, files.inspections.get())
        assertEquals(1, files.writeCalls.get())
    }

    @Test fun unsupportedFilesAndRefusedInspectionsAreExplained() = fileWriteTest { env, files, track ->
        files.support = OnlineLyricsFileWriteSupport.UNSUPPORTED_FORMAT
        env.prepared(track)
        assertEquals(OnlineLyricsFileWriteSupport.UNSUPPORTED_FORMAT, env.state.fileWriteSupport)
        env.controller.requestFileWrite()
        assertEquals(OnlineLyricsFileWriteProblem.UNSUPPORTED_FORMAT, env.fileNotWritten())
        assertEquals(0, files.inspections.get())

        env.controller.close()
        files.support = OnlineLyricsFileWriteSupport.SUPPORTED
        files.inspectionProblem = io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteProblem.AMBIGUOUS_EXISTING_LYRICS
        env.prepared(track)
        env.controller.requestFileWrite()
        assertEquals(OnlineLyricsFileWriteProblem.AMBIGUOUS_EXISTING_LYRICS, env.fileNotWritten())
        assertEquals(0, files.writeCalls.get())
    }

    @Test fun lyricsAlreadyInTheFileNeedNoWrite() = fileWriteTest { env, files, track ->
        val prepared = env.prepared(track)
        files.embeddedText = prepared.source.originalText
        env.controller.requestFileWrite()
        assertFalse(env.fileWritten().changed)
        assertEquals(0, files.writeCalls.get())
        assertEquals(0, files.published.get())
        env.joinControllerWork()
        assertTrue("The file is unchanged: no library refresh", files.settled.isEmpty())
    }

    @Test fun aRestoredOrUnrecoverableWriteIsNeverReportedAsWritten() = fileWriteTest { env, files, track ->
        env.prepared(track)
        files.outcome = io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteResult.Restored(verificationFailed = true)
        env.controller.onFileWritePermissionResult(env.fileWriteAuthorization().id, granted = true, targetInUse = false)
        val restored = env.fileWrite { it.finished() }
        assertTrue((restored as OnlineLyricsFileWriteStatus.Restored).verificationFailed)

        files.outcome = io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteResult.RecoveryFailed
        env.controller.onFileWritePermissionResult(env.fileWriteAuthorization().id, granted = true, targetInUse = false)
        assertEquals(OnlineLyricsFileWriteStatus.RecoveryFailed, env.fileWrite { it == OnlineLyricsFileWriteStatus.RecoveryFailed })
        assertEquals(0, files.published.get())
        env.joinControllerWork()
        assertEquals(2, files.settled.size)
        assertTrue(files.settled[0].second is OnlineLyricsFileWriteStatus.Restored)
        assertEquals(OnlineLyricsFileWriteStatus.RecoveryFailed, files.settled[1].second)
    }

    // --- Committed writes outlive their session (M1) and release their state (L6) ---------------

    /** A write of [track] held just past its commit boundary, ending as [outcome] once [gate] opens. */
    private suspend fun Env.committedWrite(
        files: FakeOnlineLyricsFileWriting,
        track: Song,
        outcome: io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteResult? = null
    ): CompletableDeferred<Unit> {
        prepared(track)
        val gate = CompletableDeferred<Unit>()
        files.afterBoundary = gate
        files.outcome = outcome
        controller.onFileWritePermissionResult(fileWriteAuthorization().id, granted = true, targetInUse = false)
        assertTrue(withTimeout(5_000) { files.boundaryAnswered.await() })
        return gate
    }

    @Test fun anUnrecoverableWriteIsFollowedUpAfterItsSessionWasClosed() = fileWriteTest { env, files, track ->
        val gate = env.committedWrite(files, track, io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteResult.RecoveryFailed)

        // The header's close button, Back on a wide layout, or losing authorization.
        env.controller.close()
        assertEquals(OnlineLyricsSessionState(), env.state)
        gate.complete(Unit)
        env.joinControllerWork()

        // Nothing appears in a session that no longer exists...
        assertEquals(OnlineLyricsSessionState(), env.state)
        // ...but the damaged file is still handed on, so recovery is offered at once.
        assertEquals(listOf(track.id to OnlineLyricsFileWriteStatus.RecoveryFailed), files.settled.map { it.first.id to it.second })
    }

    @Test fun aVerifiedWriteIsFollowedUpAfterItsSessionWasRetargeted() = fileWriteTest { env, files, track ->
        val gate = env.committedWrite(files, track)
        val other = song(id = 2L, title = "Undertow", displayName = "02 Undertow.flac")

        env.open(other)
        gate.complete(Unit)
        env.joinControllerWork()

        assertEquals(1, files.writes.get())
        assertEquals("The rescan still happens", 1, files.published.get())
        // The other song's session never shows the earlier write...
        assertEquals(other.toLyricsIdentity().trackKey, env.state.target?.trackKey)
        assertEquals(OnlineLyricsFileWriteStatus.Idle, env.state.fileWrite)
        // ...while the written song is followed up (the library refreshed) all the same.
        val (song, status) = files.settled.single()
        assertEquals(track.id, song.id)
        assertTrue((status as OnlineLyricsFileWriteStatus.Written).written.changed)
    }

    @Test fun aWriteCancelledBeforeItsBoundaryByClosingIsNeverFollowedUp() = fileWriteTest { env, files, track ->
        env.prepared(track)
        val gate = CompletableDeferred<Unit>()
        files.beforeBoundary = gate
        env.controller.onFileWritePermissionResult(env.fileWriteAuthorization().id, granted = true, targetInUse = false)
        withTimeout(5_000) { files.writeStarted.await() }

        env.controller.close()
        gate.complete(Unit)
        assertFalse(withTimeout(5_000) { files.boundaryAnswered.await() })
        env.joinControllerWork()

        assertEquals(0, files.writes.get())
        assertTrue(files.settled.isEmpty())
    }

    /** A fatal error a write may raise; the controller must let it propagate. */
    private class SimulatedFatalError : Error("Simulated fatal error")

    @Test fun anErrorPastTheBoundaryStillReleasesTheWriteAndIsNotSwallowed() {
        val escaped = CopyOnWriteArrayList<Throwable>()
        fileWriteTest(uncaught = CoroutineExceptionHandler { _, failure -> escaped += failure }) { env, files, track ->
            files.commitFailure = SimulatedFatalError()
            val gate = env.committedWrite(files, track)
            gate.complete(Unit)

            // The file may be damaged: reported, and offered for recovery, as a failed restoration.
            assertEquals(OnlineLyricsFileWriteStatus.RecoveryFailed, env.fileWrite { it.finished() })
            env.joinControllerWork()
            assertEquals(OnlineLyricsFileWriteStatus.RecoveryFailed, files.settled.single().second)
            assertTrue("The error itself still propagates", escaped.single() is SimulatedFatalError)

            // The session is not left writing: a new write can be requested and confirmed.
            files.commitFailure = null
            env.fileWriteConfirmation()
        }
    }

    @Test fun anErrorWhileInspectingReleasesTheRequestAndIsNotSwallowed() {
        val escaped = CopyOnWriteArrayList<Throwable>()
        fileWriteTest(uncaught = CoroutineExceptionHandler { _, failure -> escaped += failure }) { env, files, track ->
            env.prepared(track)
            files.inspectionFailure = SimulatedFatalError()

            env.controller.requestFileWrite()

            assertEquals(OnlineLyricsFileWriteProblem.UNREADABLE_METADATA, env.fileNotWritten())
            env.joinControllerWork()
            assertTrue(escaped.single() is SimulatedFatalError)
            assertEquals(0, files.writeCalls.get())
            assertTrue(files.settled.isEmpty())

            files.inspectionFailure = null
            env.fileWriteConfirmation()
        }
    }

    @Test fun anIdenticalOverrideStillShownIsOfferedForRemovalOnRequest() = fileWriteTest { env, files, track ->
        val prepared = env.prepared(track)
        env.controller.requestSave().saved()
        val confirmation = env.fileWriteConfirmation()
        assertTrue(confirmation.appManagedShown)
        env.controller.onFileWritePermissionResult(env.controller.confirmFileWrite(confirmation)!!.id, granted = true, targetInUse = false)

        val written = env.fileWritten()
        // The override keeps precedence over the embedded lyrics just written.
        assertEquals(OnlineLyricsDisplayedSource.APP_MANAGED, written.displayed)
        val offer = (written.removal as OnlineLyricsOverrideRemoval.Offered).offer
        assertEquals(1, env.storage.allRows().size)
        assertEquals(0, env.storage.removals.get())

        env.controller.removeRedundantOverride(offer)
        val removed = env.fileWrite { (it as? OnlineLyricsFileWriteStatus.Written)?.written?.removal is OnlineLyricsOverrideRemoval.Removed }
        assertEquals(OnlineLyricsDisplayedSource.EMBEDDED,
            ((removed as OnlineLyricsFileWriteStatus.Written).written.removal as OnlineLyricsOverrideRemoval.Removed).displayed)
        assertTrue(env.storage.allRows().isEmpty())
        val found = env.repository.findLyrics(track.toLyricsIdentity()) as LyricsLookupResult.Found
        assertEquals(prepared.source.originalText, files.writtenText)
        assertTrue(found.lyrics.source is LyricsSource.Embedded)
    }

    @Test fun aDifferentOverrideIsNeverOfferedForRemoval() = fileWriteTest { env, files, track ->
        env.storage.put(track.toLyricsIdentity().trackKey, "Words the user edited")
        env.prepared(track)
        env.controller.onFileWritePermissionResult(env.fileWriteAuthorization().id, granted = true, targetInUse = false)
        val written = env.fileWritten()
        assertEquals(OnlineLyricsDisplayedSource.APP_MANAGED, written.displayed)
        assertEquals(OnlineLyricsOverrideRemoval.Differs, written.removal)
    }

    @Test fun anOverrideChangedAfterTheOfferIsNotRemoved() = fileWriteTest { env, files, track ->
        env.prepared(track)
        env.controller.requestSave().saved()
        env.controller.onFileWritePermissionResult(env.fileWriteAuthorization().id, granted = true, targetInUse = false)
        val offer = (env.fileWritten().removal as OnlineLyricsOverrideRemoval.Offered).offer
        val row = env.storage.allRows().single()
        env.storage.put(track.toLyricsIdentity().trackKey, "Edited meanwhile", id = row.id)

        env.controller.removeRedundantOverride(offer)
        val status = env.fileWrite { (it as? OnlineLyricsFileWriteStatus.Written)?.written?.removal is OnlineLyricsOverrideRemoval.NotRemoved }
        assertTrue(((status as OnlineLyricsFileWriteStatus.Written).written.removal as OnlineLyricsOverrideRemoval.NotRemoved).changed)
        assertEquals("Edited meanwhile", env.storage.allRows().single().sourceBytes.toString(Charsets.UTF_8))
    }

    @Test fun theHostRefusesToWriteTheTrackLoadedInThePlayerEvenWhilePaused() = fileWriteTest { env, files, track ->
        env.withHost { h ->
            // Loaded (the host cannot tell playing from paused, and need not: both may hold the file open).
            h.playing.value = track.toLyricsIdentity().trackKey
            h.host.open(track)
            env.awaitState { it.existing !is OnlineLyricsExistingLyrics.Loading }
            env.respond(json(record().toString()))
            env.clock.advance(120_000L)
            h.host.search(env.state.target!!.suggestedParameters.lookup())
            env.selectReady(env.results().results.single().ref, OnlineLyricsFormat.SYNCED)

            h.host.requestFileWrite()

            assertEquals(OnlineLyricsFileWriteProblem.PLAYBACK_CONFLICT, env.fileNotWritten())
            assertEquals(0, files.inspections.get())
            assertEquals(0, files.writeCalls.get())
            // Nothing about playback was changed: the session (and the loaded track) remain.
            assertEquals(track.toLyricsIdentity().trackKey, h.playing.value)
            assertNotNull(env.state.selection)
        }
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
