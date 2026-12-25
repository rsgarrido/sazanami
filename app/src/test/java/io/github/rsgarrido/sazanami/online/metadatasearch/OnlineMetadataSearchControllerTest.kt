package io.github.rsgarrido.sazanami.online.metadatasearch

import io.github.rsgarrido.sazanami.data.EmbeddedMetadataReview
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineConsentRecord
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.metadata.FakeOnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadata.OnlineDurationAgreement
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.baseline
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.candidate
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.lookup
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.medium
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.recordingId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.recordings
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.release
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.releaseId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.releases
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.reviewed
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.song
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.track
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.trackId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadata.OnlineRecordingMatch
import io.github.rsgarrido.sazanami.online.metadata.OnlineReleaseMatch
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseTracksLookup
import io.github.rsgarrido.sazanami.online.onlineClientTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Sessions through the real operation manager, with a scripted source and file. No network, no music files. */
class OnlineMetadataSearchControllerTest {
    @get:Rule val folder = TemporaryFolder()

    private val metadata = OnlineFeature.METADATA

    private class Fixture(
        val env: OnlineClientTestEnvironment,
        val source: FakeOnlineMetadataSource,
        val scope: CoroutineScope
    ) {
        /** What the next read of the file finds. */
        @Volatile var file: (Song) -> EmbeddedMetadataReview = {
            EmbeddedMetadataReview.Read(
                reviewed(ReviewedMetadataField.TITLE to listOf("Embedded title"), ReviewedMetadataField.ARTIST to listOf("First", "Second"))
            )
        }
        val controller = OnlineMetadataSearchController(env.manager, source, scope, Dispatchers.IO, reviewTrack = { file(it) })
        val state: OnlineMetadataSearchState get() = controller.state.value
        val recordings: OnlineMetadataResults<OnlineRecordingMatch> get() = done(state.recordings)
        val releases: OnlineMetadataResults<OnlineReleaseMatch> get() = done(state.releases)
        val comparison: OnlineMetadataComparison get() = (state.comparison as OnlineMetadataComparisonStatus.Ready).comparison

        fun <T> done(step: OnlineMetadataStep<T>): T {
            assertTrue("Expected a result, got $step", step is OnlineMetadataStep.Done)
            return (step as OnlineMetadataStep.Done).value
        }

        suspend fun open() {
            assertTrue(controller.open(song()))
            env.eventually { state.local != OnlineLocalTrackStatus.Reading }
        }

        suspend fun search(title: String = "Title", artist: String = "Artist", album: String? = null) {
            assertTrue(controller.search(title, artist, album))
            env.eventually { state.recordings != OnlineMetadataStep.Running }
        }

        suspend fun chooseRecording(number: Int = 1) {
            assertTrue(controller.selectRecording(recordingId(number)))
            env.eventually { state.releases != OnlineMetadataStep.Running }
        }

        suspend fun chooseRelease(number: Int = 1) {
            assertTrue(controller.selectRelease(releaseId(number)))
            env.eventually { state.tracks != OnlineMetadataStep.Running }
        }

        suspend fun chooseTrack(number: Int = 1) {
            assertTrue(controller.selectTrack(trackId(number)))
            env.eventually { state.comparison != OnlineMetadataComparisonStatus.Comparing }
        }

        suspend fun compare() {
            open()
            search()
            chooseRecording()
            chooseRelease()
            chooseTrack()
            assertTrue(state.comparison is OnlineMetadataComparisonStatus.Ready)
        }

        fun assertNothingFound() {
            assertNull(state.selectedRecording)
            assertSame(OnlineMetadataStep.Idle, state.releases)
            assertNull(state.selectedRelease)
            assertSame(OnlineMetadataStep.Idle, state.tracks)
            assertNull(state.selectedTrack)
            assertSame(OnlineMetadataComparisonStatus.None, state.comparison)
        }
    }

    private fun sessionTest(
        record: OnlineConsentRecord = consented(setOf(metadata)),
        block: suspend Fixture.() -> Unit
    ) = onlineClientTest(folder.root, record = record) { env ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            Fixture(env, FakeOnlineMetadataSource(), scope).block()
        } finally {
            scope.cancel()
        }
    }

    private fun failed(reason: OnlineCatalogFailureReason) = OnlineCatalogResult.Failed(OnlineCatalogFailure(reason))

    // --- Opening and searching -----------------------------------------------------------------------

    @Test fun openingSuggestsOnlyWhatTheFileHoldsAndSendsNothing() = sessionTest {
        open()
        val ready = state.local as OnlineLocalTrackStatus.Ready
        assertEquals("Embedded title" to "First", ready.suggested.title to ready.suggested.artist)
        assertEquals(baseline(), state.target?.track?.baseline)
        file = { EmbeddedMetadataReview.Read(reviewed()) }
        open()
        val suggested = (state.local as OnlineLocalTrackStatus.Ready).suggested
        assertEquals("No file or folder name", listOf("", "", null), listOf(suggested.title, suggested.artist, suggested.album))
        delay(50)
        assertTrue(source.calls.isEmpty())
        assertSame(OnlineMetadataStep.Idle, state.recordings)
    }

    @Test fun aFileThatCannotBeReadIsNotSearchedFor() = sessionTest {
        assertFalse("There is no session yet", controller.search("Title", "Artist", null))
        file = { EmbeddedMetadataReview.Missing }
        open()
        assertSame(OnlineLocalTrackStatus.Missing, state.local)
        file = { error("Unexpected") }
        open()
        assertSame(OnlineLocalTrackStatus.Unreadable, state.local)
        assertFalse(controller.search("Title", "Artist", null))
        assertTrue(source.calls.isEmpty())
    }

    @Test fun onlyTheReviewedTextIsSentOncePerSubmission() = sessionTest {
        open()
        search(" Edited title ", " Edited artist ", "  ")
        search("Edited title", "Edited artist", "Edited album")
        assertEquals(
            listOf(listOf("Edited title", "Edited artist", null), listOf("Edited title", "Edited artist", "Edited album")),
            source.queries.map { listOf(it.title, it.artist, it.album) }
        )
        assertFalse(controller.search("Title", " ", null))
        assertEquals(OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT, (state.recordings as OnlineMetadataStep.InvalidQuery).problem)
        assertEquals("Sent nothing, and shows no earlier results", 2, source.calls.size)
    }

    // --- Nothing is selected for the user ---------------------------------------------------------------

    @Test fun evenSingleCandidatesAreNeverSelected() = sessionTest {
        source.search = { _, _ -> recordings(1) }
        source.browse = { _, _ -> releases(1) }
        open()
        search()
        delay(50)
        assertNothingFound()
        chooseRecording()
        delay(50)
        assertNull(state.selectedRelease)
        assertSame(OnlineMetadataStep.Idle, state.tracks)
        chooseRelease()
        delay(50)
        assertEquals(1, done(state.tracks).matches.size)
        assertNull(state.selectedTrack)
        assertSame(OnlineMetadataComparisonStatus.None, state.comparison)
        chooseTrack()
        assertTrue(comparison.selected.isEmpty())
        assertEquals("One request for each choice", listOf("search 0", "releases 0", "tracks"), source.calls.toList())
    }

    @Test fun onlyShownCandidatesCanBeSelected() = sessionTest {
        open()
        assertFalse(controller.selectRecording(recordingId(1)))
        search()
        assertFalse(controller.selectRecording(recordingId(9)))
        assertFalse(controller.selectRelease(releaseId(1)))
        chooseRecording()
        assertFalse(controller.selectRelease(releaseId(9)))
        assertFalse(controller.selectTrack(trackId(1)))
        chooseRelease()
        assertFalse(controller.selectTrack(trackId(9)))
        assertEquals(3, source.calls.size)
    }

    @Test fun lengthsAreShownAsEvidenceAndExcludeNothing() = sessionTest {
        source.search = { _, _ ->
            val found = listOf(candidate(1, 200_000L), candidate(2, 480_000L), candidate(3, null))
            OnlineCatalogResult.Found(MusicBrainzRecordingSearchPage(found, 3, null, 0))
        }
        source.lookup = { lookup(medium(1, track(1, recording = 2, lengthMillis = null))) }
        open()
        search()
        assertEquals(
            listOf(OnlineDurationAgreement.CLOSE, OnlineDurationAgreement.FAR_APART, OnlineDurationAgreement.UNKNOWN),
            recordings.matches.map { it.duration.agreement }
        )
        chooseRecording(2)
        chooseRelease()
        assertEquals("The recording's own, as the track states none", 200_000L, done(state.tracks).matches.single().duration.statedMillis)
    }

    // --- Pages --------------------------------------------------------------------------------------------

    @Test fun furtherPagesAreRequestedOnlyExplicitlyAndContinueTheList() = sessionTest {
        source.browse = { _, offset -> if (offset == 0) releases(1, 2, total = 5, next = 2) else releases(2, 3, total = 5, next = null) }
        source.search = { _, offset -> if (offset == 0) recordings(1, total = 2, next = 1) else recordings(2, total = 2) }
        open()
        search("Title", "Artist", "Album")
        delay(50)
        assertEquals(listOf("search 0"), source.calls.toList())
        assertTrue(recordings.hasMore)
        assertTrue(controller.loadMoreRecordings())
        env.eventually { recordings.matches.size == 2 }
        assertFalse("That was all", recordings.hasMore || controller.loadMoreRecordings())
        assertEquals("The same search", listOf("Album", "Album"), source.queries.map { it.album })

        chooseRecording()
        assertTrue(controller.loadMoreReleases())
        env.eventually { releases.matches.size == 3 }
        assertEquals(listOf(1, 2, 3).map(::releaseId), releases.matches.map { it.release.id })
        assertEquals("The repeated one", 1, releases.skippedRecords)
        assertEquals(listOf("releases 0", "releases 2"), source.calls.filter { it.startsWith("releases") })
        assertNull(state.selectedRelease)
    }

    @Test fun aFailedPageKeepsWhatWasFoundAndCanBeRequestedAgain() = sessionTest {
        source.search = { _, offset ->
            if (offset == 0) recordings(1, total = 2, next = 1) else failed(OnlineCatalogFailureReason.OFFLINE)
        }
        open()
        search()
        controller.loadMoreRecordings()
        env.eventually { recordings.more is OnlineMetadataStep.Failed }
        assertEquals(1, recordings.matches.size)
        source.search = { _, _ -> awaitCancellation() }
        assertTrue(controller.loadMoreRecordings())
        assertSame(OnlineMetadataStep.Running, recordings.more)
        assertFalse("One at a time", controller.loadMoreRecordings())
        controller.cancelSearch()
        assertSame(OnlineMetadataStep.Cancelled, recordings.more)
        source.search = { _, _ -> recordings(2, total = 2) }
        assertTrue(controller.loadMoreRecordings())
        env.eventually { recordings.matches.size == 2 }
    }

    // --- The chosen release and its tracks --------------------------------------------------------------------

    @Test fun anotherReleaseOrRecordingIsNeverSubstituted() = sessionTest {
        open()
        search()
        chooseRecording()
        listOf(
            OnlineCatalogResult.Found(MusicBrainzReleaseTracksLookup.DifferentRelease(releaseId(7))) to OnlineMetadataMismatch.DIFFERENT_RELEASE,
            lookup(medium(1, track(1)), release = release(7)) to OnlineMetadataMismatch.DIFFERENT_RELEASE,
            lookup(medium(1, track(1, recording = 2))) to OnlineMetadataMismatch.RECORDING_NOT_ON_RELEASE
        ).forEach { (answer, mismatch) ->
            source.lookup = { answer }
            chooseRelease()
            assertEquals(mismatch, (state.tracks as OnlineMetadataStep.Rejected).mismatch)
            assertFalse(controller.selectTrack(trackId(1)))
        }
        source.lookup = { OnlineCatalogResult.NotFound }
        chooseRelease()
        assertSame(OnlineMetadataStep.NotFound, state.tracks)
    }

    @Test fun everyPlaceOfARepeatedRecordingIsOffered() = sessionTest {
        source.lookup = {
            lookup(medium(1, track(1), track(2, recording = 2)), medium(2, track(3, position = 1), complete = false))
        }
        open()
        search()
        chooseRecording()
        chooseRelease()
        val tracks = done(state.tracks)
        assertEquals(listOf(1 to 1, 2 to 1), tracks.matches.map { it.occurrence.medium.position to it.occurrence.track.position })
        assertTrue(tracks.mayBeIncomplete)
        chooseTrack(3)
        assertEquals(trackId(3), comparison.occurrence.track.id)
        assertEquals("2", comparison.fields.single { it.field == ReviewedMetadataField.DISC_NUMBER }.proposals.single().value)
    }

    // --- Comparison -------------------------------------------------------------------------------------------

    @Test fun theComparisonIsOfTheFileAndSelectionsAreExplicit() = sessionTest {
        compare()
        assertEquals(recordingId(1) to releaseId(1), comparison.recording to comparison.release)
        assertEquals(song().filePath to baseline(), comparison.target.filePath to comparison.target.baseline)
        val artist = comparison.fields.single { it.field == ReviewedMetadataField.ARTIST }
        assertEquals(listOf("First", "Second"), artist.current)
        val proposal = artist.proposals.single()
        assertTrue(controller.setSelected(proposal, true))
        assertEquals(listOf(proposal), comparison.selected)
        assertTrue(controller.setSelected(proposal, false))
        assertTrue(comparison.selected.isEmpty())
        chooseTrack()
        assertFalse("Of the comparison before", controller.setSelected(proposal, true))
    }

    @Test fun severalFieldsAreSelectedOnlyWhenAskedAndOnlyInWhatIsShown() = sessionTest {
        assertFalse("Nothing is compared yet", controller.selectFields(OnlineMetadataSelectionShortcut.ALL_AVAILABLE))
        compare()
        assertTrue(comparison.selected.isEmpty())
        val before = comparison
        assertFalse("Changes nothing", controller.selectFields(OnlineMetadataSelectionShortcut.NONE))
        assertSame(before, comparison)
        assertTrue(controller.selectFields(OnlineMetadataSelectionShortcut.MISSING))
        assertTrue(comparison.selected.isNotEmpty() && comparison.selected.all { it.current.isEmpty() })
        assertNull("Another selection is another comparison", controller.authorizationOf(before))
        assertTrue(controller.selectFields(OnlineMetadataSelectionShortcut.ALL_AVAILABLE))
        assertTrue(comparison.selected.any { it.field == ReviewedMetadataField.ARTIST })
        assertTrue(controller.selectFields(OnlineMetadataSelectionShortcut.NONE))
        assertTrue(comparison.selected.isEmpty())
        env.policy.setFeatureEnabled(metadata, false)
        assertFalse(controller.selectFields(OnlineMetadataSelectionShortcut.ALL_AVAILABLE))
    }

    @Test fun aFileThatChangedSinceOpeningIsNotCompared() = sessionTest {
        compare()
        listOf<(Song) -> EmbeddedMetadataReview>(
            { EmbeddedMetadataReview.Read(reviewed(baseline = baseline("changed"))) },
            { EmbeddedMetadataReview.Missing },
            { EmbeddedMetadataReview.Unreadable }
        ).forEach { changed ->
            file = changed
            chooseTrack()
            assertSame(OnlineMetadataComparisonStatus.FileChanged, state.comparison)
        }
    }

    // --- Superseded, cancelled and revoked -----------------------------------------------------------------------

    @Test fun lateResultsOfASupersededSearchAreDropped() = sessionTest {
        val gate = CompletableDeferred<Unit>()
        val answered = CompletableDeferred<Unit>()
        source.search = { query, _ ->
            if (query.title == "First") {
                // As if the answer had been on its way already when it was cancelled.
                withContext(NonCancellable) {
                    gate.await()
                    answered.complete(Unit)
                }
                recordings(1)
            } else {
                recordings(2)
            }
        }
        open()
        assertTrue(controller.search("First", "Artist", null))
        env.eventually { source.calls.size == 1 }
        search("Second")
        gate.complete(Unit)
        answered.await()
        delay(50)
        assertEquals(listOf(recordingId(2)), recordings.matches.map { it.candidate.recording.id })
    }

    @Test fun anotherChoiceDiscardsWhatFollowedTheEarlierOne() = sessionTest {
        compare()
        chooseRelease(2)
        assertNull(state.selectedTrack)
        assertSame(OnlineMetadataComparisonStatus.None, state.comparison)
        chooseRecording(2)
        assertNull(state.selectedRelease)
        assertSame(OnlineMetadataStep.Idle, state.tracks)
        controller.clearRecording()
        assertNothingFound()
        assertEquals("The recordings are still there", 2, recordings.matches.size)
        search()
        assertNothingFound()
    }

    @Test fun aNewSessionEndsTheOneBefore() = sessionTest {
        compare()
        val first = state.target?.sessionId
        val gate = CompletableDeferred<Unit>()
        source.browse = { _, _ ->
            withContext(NonCancellable) { gate.await() }
            releases(1)
        }
        assertTrue(controller.selectRecording(recordingId(2)))
        open()
        gate.complete(Unit)
        delay(50)
        assertTrue(state.target?.sessionId != first)
        assertSame(OnlineMetadataStep.Idle, state.recordings)
        assertNothingFound()
        controller.close()
        assertNull(state.target)
        assertFalse(controller.search("Title", "Artist", null))
    }

    @Test fun eachRunningStepCanBeCancelled() = sessionTest {
        open()
        source.search = { _, _ -> awaitCancellation() }
        controller.search("Title", "Artist", null)
        controller.cancelSearch()
        assertSame(OnlineMetadataStep.Cancelled, state.recordings)
        source.search = { _, _ -> recordings(1) }
        search()
        source.browse = { _, _ -> awaitCancellation() }
        controller.selectRecording(recordingId(1))
        controller.cancelReleases()
        assertSame(OnlineMetadataStep.Cancelled, state.releases)
        source.browse = { _, _ -> releases(1) }
        chooseRecording()
        source.lookup = { awaitCancellation() }
        controller.selectRelease(releaseId(1))
        controller.cancelTracks()
        assertSame(OnlineMetadataStep.Cancelled, state.tracks)
        env.eventually { env.manager.activity.value.run { active + pending } == 0 }
        assertSame("Not replaced by a late result", OnlineMetadataStep.Cancelled, state.tracks)
    }

    @Test fun failuresAreReportedAsTheyAre() = sessionTest {
        open()
        source.search = { _, _ -> failed(OnlineCatalogFailureReason.MALFORMED_RESPONSE) }
        search()
        assertEquals(OnlineCatalogFailureReason.MALFORMED_RESPONSE, (state.recordings as OnlineMetadataStep.Failed).failure?.reason)
        source.search = { _, _ -> error("Unexpected") }
        search()
        assertNull((state.recordings as OnlineMetadataStep.Failed).failure)
    }

    @Test fun withoutItsOwnConsentNothingIsAsked() =
        sessionTest(consented(setOf(OnlineFeature.ARTIST_PICTURES, OnlineFeature.ALBUM_ARTWORK, OnlineFeature.LYRICS))) {
            open()
            search()
            assertSame(OnlineMetadataStep.NotAuthorized, state.recordings)
            assertTrue(source.calls.isEmpty())
        }

    @Test fun revocationDiscardsEverythingAndEnablingRevivesNothing() = sessionTest {
        compare()
        val proposal = comparison.fields.first().proposals.single()
        env.policy.setFeatureEnabled(metadata, false)
        env.eventually { state.recordings == OnlineMetadataStep.NotAuthorized }
        assertNothingFound()
        env.policy.setFeatureEnabled(metadata, true)
        delay(50)
        assertSame(OnlineMetadataStep.NotAuthorized, state.recordings)
        assertFalse(controller.selectRecording(recordingId(1)))
        assertFalse(controller.setSelected(proposal, true))
        assertNothingFound()
        search()
        assertEquals(2, recordings.matches.size)
    }

    @Test fun aComparisonIsVouchedForOnlyWhileItIsTheOneShown() = sessionTest {
        compare()
        val shown = comparison
        val ticket = controller.authorizationOf(shown)
        assertTrue(ticket != null && env.manager.ticketIsValid(ticket))
        assertTrue(controller.setSelected(shown.fields.first().proposals.single(), true))
        assertNull("Another selection is another comparison", controller.authorizationOf(shown))
        val changed = comparison
        assertSame(ticket, controller.authorizationOf(changed))
        env.policy.setFeatureEnabled(metadata, false)
        env.policy.setFeatureEnabled(metadata, true)
        assertNull("Not revived", controller.authorizationOf(changed))
    }

    @Test fun whatWasFoundCanBeTakenOverOnlyOnceItWasComparedAndWhileItIsAuthorized() = sessionTest {
        open()
        search()
        chooseRecording()
        chooseRelease()
        assertNull("No track is chosen", controller.finding())
        chooseTrack()
        assertTrue(controller.setSelected(comparison.fields.first().proposals.single(), true))
        val finding = controller.finding()!!
        assertEquals("The file that was read", comparison.target, finding.target)
        assertEquals(releaseId(1) to trackId(1), finding.release.release.id to finding.track)
        assertEquals(releaseId(1), finding.tracks.release.id)
        assertSame(controller.authorizationOf(comparison), finding.ticket)

        assertTrue(controller.selectRelease(releaseId(2)))
        assertNull("Another release is being looked at", controller.finding())
        env.eventually { state.tracks != OnlineMetadataStep.Running }
        chooseTrack(1)
        assertEquals(releaseId(2), controller.finding()!!.release.release.id)
        env.policy.setFeatureEnabled(metadata, false)
        env.policy.setFeatureEnabled(metadata, true)
        assertNull("Not revived", controller.finding())
    }

    @Test fun revocationDuringARequestLeavesNoResult() = sessionTest {
        open()
        search()
        source.browse = { _, _ -> awaitCancellation() }
        controller.selectRecording(recordingId(1))
        env.eventually { source.calls.size == 2 }
        env.policy.setFeatureEnabled(metadata, false)
        env.eventually { state.recordings == OnlineMetadataStep.NotAuthorized }
        assertNothingFound()
    }

    @Test fun clearingTemporaryDataAndTheOwnersEndReleaseEverything() = sessionTest {
        compare()
        assertTrue(env.manager.hasTemporaryData)
        env.manager.clearTemporaryData()
        assertSame(OnlineMetadataStep.Idle, state.recordings)
        assertNothingFound()
        assertFalse(env.manager.hasTemporaryData)
        search()
        scope.cancel()
        env.eventually { state.target == null }
        assertSame(OnlineMetadataStep.Idle, state.recordings)
        assertFalse(env.manager.hasTemporaryData)
        assertFalse(controller.open(song()))
    }
}
