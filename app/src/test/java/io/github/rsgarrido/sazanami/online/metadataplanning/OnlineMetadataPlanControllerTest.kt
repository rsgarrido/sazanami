package io.github.rsgarrido.sazanami.online.metadataplanning

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures
import io.github.rsgarrido.sazanami.data.BatchMetadataTargetId
import io.github.rsgarrido.sazanami.data.BatchTargetResolution
import io.github.rsgarrido.sazanami.data.BatchTargetResolver
import io.github.rsgarrido.sazanami.data.EmbeddedMetadataReview
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.data.resolveLibraryAlbums
import io.github.rsgarrido.sazanami.online.OnlineAuthorizationTicket
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineConsentRecord
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.metadata.FakeOnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.albums
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.baseline
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.credit
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.lookup
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.medium
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.release
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.releaseId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.reviewed
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.track
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.trackId
import io.github.rsgarrido.sazanami.online.metadata.OnlineReleaseMatch
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataFinding
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataMismatch
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataResults
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseTracksLookup
import io.github.rsgarrido.sazanami.online.onlineClientTest
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Planning sessions through the real operation manager, with a scripted source, files and library. No network, no music files. */
class OnlineMetadataPlanControllerTest {
    @get:Rule val folder = TemporaryFolder()

    private val metadata = OnlineFeature.METADATA

    /** Library song [number], whose file holds "Song [number]" at that place; the library itself says something else. */
    private fun song(number: Int, folder: String = "Music/One", album: String = "Library album") =
        AlbumArtworkFixtures.song(number.toLong(), folder, album = album, title = "Library title $number", duration = 180_000L)

    private inner class Fixture(val env: OnlineClientTestEnvironment, val source: FakeOnlineMetadataSource, val scope: CoroutineScope) {
        val reads = CopyOnWriteArrayList<Long>()

        /** What the next read of a file finds. */
        @Volatile var file: (Song) -> EmbeddedMetadataReview = { song -> held(song.id) }

        /** Whether a file is still the one it was. */
        @Volatile var resolve: (BatchMetadataTargetId, List<Song>) -> BatchTargetResolution = { target, songs ->
            val song = songs.firstOrNull { it.membershipKey() == target.referenceKey }
            when {
                song == null -> BatchTargetResolution.Missing("gone")
                song.title != target.title -> BatchTargetResolution.Mismatch("changed")
                else -> BatchTargetResolution.Resolved(song)
            }
        }
        val controller = OnlineMetadataPlanController(
            env.manager, source, scope, Dispatchers.IO,
            reviewTrack = { song ->
                reads += song.id
                file(song)
            },
            resolver = BatchTargetResolver { target, songs -> resolve(target, songs) }
        )

        init {
            source.lookup = { id -> tracksOf(id) }
        }

        val groups: List<OnlinePlanGroup> get() = controller.state.value.groups
        val group: OnlinePlanGroup get() = groups.first()
        val releases: OnlineMetadataResults<OnlineReleaseMatch> get() = done(group.releases)
        val matching: OnlineAlbumMatching get() = done(group.matching)
        val plan: OnlineMetadataPlan get() = (group.plan as OnlineMetadataPlanStatus.Ready).plan

        fun key(number: Int): String = group.files.single { it.target.mediaStoreId == number.toLong() }.key

        fun held(id: Long, digest: String = "file $id") = EmbeddedMetadataReview.Read(
            reviewed(
                ReviewedMetadataField.TITLE to listOf("Song $id"), ReviewedMetadataField.ARTIST to listOf("Artist"),
                ReviewedMetadataField.ALBUM to listOf("Album"), ReviewedMetadataField.TRACK_NUMBER to listOf("$id"),
                baseline = baseline(digest)
            )
        )

        /** Four tracks, "Song 1" to "Song 4". */
        fun tracksOf(id: MusicBrainzId, vararg titles: String = arrayOf("Song 1", "Song 2", "Song 3", "Song 4")) = lookup(
            medium(
                1,
                *titles.mapIndexed { index, title ->
                    track(index + 1, title = title, credit = credit("Artist"), lengthMillis = 180_000L)
                }.toTypedArray()
            ),
            release = release((1..9).single { releaseId(it) == id })
        )

        fun <T> done(step: OnlineMetadataStep<T>): T {
            assertTrue("Expected a result, got $step", step is OnlineMetadataStep.Done)
            return (step as OnlineMetadataStep.Done).value
        }

        fun places(of: OnlinePlanGroup = group): Map<Long, MusicBrainzId?> =
            done(of.matching).files.associate { it.target.mediaStoreId to it.mapping?.track }

        fun statuses() = group.files.associate { it.target.mediaStoreId to it.status }

        suspend fun awaitRead() = env.eventually { groups.none { group -> group.files.any { it.status == OnlinePlanFileStatus.READING } } }

        suspend fun openAlbum(vararg songs: Song = arrayOf(song(1), song(2), song(3))) {
            assertEquals(OnlinePlanOpening.OPENED, controller.openAlbum(resolveLibraryAlbums(songs.toList()).single()))
            awaitRead()
        }

        suspend fun search(of: OnlinePlanGroup = group, title: String = "Album", artist: String? = "Artist") {
            assertTrue(controller.search(of.id, title, artist))
            env.eventually { groups.single { it.id == of.id }.releases != OnlineMetadataStep.Running }
        }

        suspend fun choose(number: Int = 1, of: OnlinePlanGroup = group) {
            assertTrue(controller.selectRelease(of.id, releaseId(number)))
            env.eventually { groups.single { it.id == of.id }.matching != OnlineMetadataStep.Running }
        }

        suspend fun match(vararg songs: Song = arrayOf(song(1), song(2), song(3))) {
            openAlbum(*songs)
            search()
            choose()
        }

        suspend fun preparePlan(of: OnlinePlanGroup = group) {
            assertTrue(controller.preparePlan(of.id))
            env.eventually { groups.single { it.id == of.id }.plan != OnlineMetadataPlanStatus.Preparing }
        }

        fun assertNothingChosen(of: OnlinePlanGroup = group) {
            assertNull(of.selectedRelease)
            assertSame(OnlineMetadataStep.Idle, of.matching)
            assertSame(OnlineMetadataPlanStatus.None, of.plan)
        }
    }

    private fun sessionTest(record: OnlineConsentRecord = consented(setOf(metadata)), block: suspend Fixture.() -> Unit) =
        onlineClientTest(folder.root, record = record) { env ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                Fixture(env, FakeOnlineMetadataSource(), scope).block()
            } finally {
                scope.cancel()
            }
        }

    private fun failed(reason: OnlineCatalogFailureReason) = OnlineCatalogResult.Failed(OnlineCatalogFailure(reason))

    // --- Opening and searching --------------------------------------------------------------------------

    @Test fun openingSuggestsWhatTheFilesHoldAndSendsNothing() = sessionTest {
        openAlbum()
        assertEquals("Nothing the library made up", "Album" to "Artist", group.suggested?.title to group.suggested?.artist)
        assertEquals("Library album", group.libraryTitle)
        assertEquals("Each exact file", (1..3).map { baseline("file $it") }, group.files.map { it.target.baseline })
        assertEquals("Any of them could be looked up by itself", 3, group.withoutPlace.size)
        delay(50)
        assertTrue(source.calls.isEmpty())
        assertSame(OnlineMetadataStep.Idle, group.releases)
    }

    @Test fun onlyTheReviewedTextIsSentAndInvalidTextIsNot() = sessionTest {
        openAlbum()
        search(title = " Edited album ", artist = "  ")
        val sent = source.albumQueries.single()
        assertEquals("Edited album" to null, sent.title to sent.artist)
        listOf("  ", "Unknown Album").forEach { title ->
            assertFalse(controller.search(group.id, title, null))
            assertEquals(OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT, (group.releases as OnlineMetadataStep.InvalidQuery).problem)
        }
        assertEquals(listOf("albums 0"), source.calls.toList())
    }

    @Test fun filesThatCannotBeReadAreShownButNotSearchedFor() = sessionTest {
        file = { song -> if (song.id == 1L) held(1) else if (song.id == 2L) EmbeddedMetadataReview.Missing else error("Unexpected") }
        match()
        assertEquals(
            mapOf(1L to OnlinePlanFileStatus.READY, 2L to OnlinePlanFileStatus.MISSING, 3L to OnlinePlanFileStatus.UNREADABLE), statuses()
        )
        assertEquals(mapOf(1L to trackId(1)), places())
        file = { EmbeddedMetadataReview.Unreadable }
        openAlbum()
        assertFalse(controller.search(group.id, "Album", "Artist"))
    }

    @Test fun aSelectionIsRefusedAsAWholeWhenItIsEmptyOrTooLarge() = sessionTest {
        openAlbum()
        val open = controller.state.value
        assertEquals(OnlinePlanOpening.NOTHING_SELECTED, controller.openSongs(emptyList(), emptyList()))
        val many = (1..OnlineMetadataPlanController.MAX_FILES + 1).map { song(it) }
        assertEquals(OnlinePlanOpening.TOO_MANY_FILES, controller.openSongs(many, resolveLibraryAlbums(many)))
        assertEquals(OnlinePlanOpening.TOO_MANY_FILES, controller.openAlbum(resolveLibraryAlbums(many).single()))
        assertSame("The open session is unaffected", open, controller.state.value)
    }

    // --- Choosing a release ---------------------------------------------------------------------------------

    @Test fun evenASingleReleaseIsNotSelectedAndOneLookupServesEveryFile() = sessionTest {
        source.searchAlbums = { _, _ -> albums(1) }
        openAlbum()
        search()
        delay(50)
        assertNothingChosen()
        assertEquals(listOf("albums 0"), source.calls.toList())
        choose()
        assertEquals("No search for each song", listOf("albums 0", "tracks"), source.calls.toList())
        assertEquals(releaseId(1), matching.release.id)
        assertEquals(mapOf(1L to trackId(1), 2L to trackId(2), 3L to trackId(3)), places())
        assertTrue("Only suggested", matching.files.none { it.mapping!!.isChosen })
        assertEquals("What the album is missing here", listOf(trackId(4)), matching.freePlaces.map { it.track.id })
        delay(50)
        assertSame("No plan by itself", OnlineMetadataPlanStatus.None, group.plan)
    }

    @Test fun moreReleasesAreRequestedOnlyExplicitly() = sessionTest {
        source.searchAlbums = { _, offset -> if (offset == 0) albums(1, 2, total = 4, next = 2) else albums(2, 3, total = 4, next = null) }
        openAlbum()
        search()
        delay(50)
        assertEquals(listOf("albums 0"), source.calls.toList())
        assertTrue(releases.hasMore)
        assertTrue(controller.loadMoreReleases(group.id))
        env.eventually { releases.matches.size == 3 }
        assertEquals(1 to false, releases.skippedRecords to releases.hasMore)
        assertFalse(controller.loadMoreReleases(group.id))
        assertEquals(listOf("albums 0", "albums 2"), source.calls.toList())
        assertEquals("The same search", 1, source.albumQueries.map { it.title to it.artist }.distinct().size)
    }

    @Test fun anotherReleaseIsNeverSubstituted() = sessionTest {
        openAlbum()
        search()
        assertFalse("Not one of those shown", controller.selectRelease(group.id, releaseId(7)))
        listOf(
            OnlineCatalogResult.Found(MusicBrainzReleaseTracksLookup.DifferentRelease(releaseId(2))), tracksOf(releaseId(2))
        ).forEach { answer ->
            source.lookup = { answer }
            choose(1)
            assertEquals(OnlineMetadataMismatch.DIFFERENT_RELEASE, (group.matching as OnlineMetadataStep.Rejected).mismatch)
            assertEquals(OnlineTrackAssignment.NOT_AVAILABLE, controller.assign(group.id, key(1), trackId(1)))
            assertFalse(controller.preparePlan(group.id))
        }
        source.lookup = { OnlineCatalogResult.NotFound }
        choose(1)
        assertSame(OnlineMetadataStep.NotFound, group.matching)
        source.lookup = { failed(OnlineCatalogFailureReason.MALFORMED_RESPONSE) }
        choose(1)
        assertEquals(OnlineCatalogFailureReason.MALFORMED_RESPONSE, (group.matching as OnlineMetadataStep.Failed).failure?.reason)
    }

    // --- Several albums ----------------------------------------------------------------------------------------

    @Test fun songsOfSeveralAlbumsAreSeparateGroupsThatShareNothing() = sessionTest {
        val library = listOf(song(1), song(2), song(3, "Music/Two", "Second"), song(4, "Music/Two", "Second"))
        val selected = listOf(library[2], library[0], library[1])
        assertEquals(OnlinePlanOpening.OPENED, controller.openSongs(selected, resolveLibraryAlbums(library)))
        awaitRead()
        assertEquals(listOf(listOf(3L), listOf(1L, 2L)), groups.map { group -> group.files.map { it.target.mediaStoreId } })
        search(groups[1], title = "First")
        assertSame("Not searched for because the other was", OnlineMetadataStep.Idle, groups[0].releases)
        choose(1, groups[1])
        assertNothingChosen(groups[0])
        assertFalse(controller.selectRelease(groups[0].id, releaseId(1)))

        search(groups[0], title = "Second")
        choose(2, groups[0])
        assertEquals(listOf(releaseId(2), releaseId(1)), groups.map { done(it.matching).release.id })
        assertEquals(listOf(mapOf(3L to trackId(3)), mapOf(1L to trackId(1), 2L to trackId(2))), groups.map { places(it) })
        preparePlan(groups[0])
        assertSame(OnlineMetadataPlanStatus.None, groups[1].plan)
        assertTrue("Song 4 of the album was not selected", plan.mayDivideAlbum)
        assertEquals(listOf("First", "Second"), source.albumQueries.map { it.title })
    }

    @Test fun songsOfOneFolderWithDifferentAlbumsAreNotTakenForOneRelease() = sessionTest {
        val library = listOf(song(1, album = "This"), song(2, album = "That"), song(3, album = "this"))
        controller.openSongs(library, resolveLibraryAlbums(library))
        awaitRead()
        assertEquals(listOf(listOf(1L, 3L), listOf(2L)), groups.map { group -> group.files.map { it.target.mediaStoreId } })
        controller.openAlbum(resolveLibraryAlbums(library).single())
        assertEquals("An album that was asked for as such is one", 1, groups.size)
    }

    // --- The user's own mappings ----------------------------------------------------------------------------------

    @Test fun ambiguousAndUnmatchedFilesAreResolvedOnlyByTheUser() = sessionTest {
        source.lookup = { id -> tracksOf(id, "Intro", "Song 2", "Intro") }
        file = { song ->
            if (song.id == 2L) held(2) else EmbeddedMetadataReview.Read(
                reviewed(
                    ReviewedMetadataField.TITLE to listOf(if (song.id == 1L) "Intro" else "Unrelated"), ReviewedMetadataField.ARTIST to listOf("Artist"),
                    baseline = baseline("file ${song.id}")
                )
            )
        }
        match()
        assertEquals(mapOf(1L to null, 2L to trackId(2), 3L to null), places())
        assertEquals(
            listOf(OnlineTrackMatchStatus.AMBIGUOUS, OnlineTrackMatchStatus.STRONG, OnlineTrackMatchStatus.UNMATCHED),
            matching.files.map { it.assessment.status }
        )
        assertEquals(listOf(1L, 3L), group.withoutPlace.map { it.target.mediaStoreId })

        assertEquals(OnlineTrackAssignment.ASSIGNED, controller.assign(group.id, key(1), trackId(3)))
        assertEquals(OnlineTrackAssignment.PLACE_TAKEN, controller.assign(group.id, key(3), trackId(3)))
        assertEquals("Not from a suggestion either", OnlineTrackAssignment.PLACE_TAKEN, controller.assign(group.id, key(3), trackId(2)))
        assertEquals(OnlineTrackAssignment.NOT_AVAILABLE, controller.assign(group.id, key(3), trackId(9)))
        assertEquals(OnlineTrackAssignment.NOT_AVAILABLE, controller.assign(group.id, "no such file", trackId(1)))
        assertEquals(mapOf(1L to trackId(3), 2L to trackId(2), 3L to null), places())
        assertEquals(OnlineTrackAssignment.ASSIGNED, controller.assign(group.id, key(3), trackId(1)))
        assertTrue("What speaks against it is kept", OnlineMatchSignal.TITLE in matching.files[2].mapping!!.evidence.conflicting)

        assertTrue(controller.unassign(group.id, key(2)))
        assertFalse(controller.unassign(group.id, key(2)))
        assertEquals("Free, and given to nobody", listOf(trackId(2)), matching.freePlaces.map { it.track.id })
    }

    @Test fun aSuggestionIsConfirmedLikeAnyChoice() = sessionTest {
        match()
        assertFalse(matching.files[0].mapping!!.isChosen)
        assertEquals(OnlineTrackAssignment.ASSIGNED, controller.assign(group.id, key(1), trackId(1)))
        assertEquals(listOf(true, false, false), matching.files.map { it.mapping!!.isChosen })
        preparePlan()
        assertEquals(
            listOf(false, true, true), plan.entries.map { OnlineMetadataPlanWarning.MATCH_ONLY_SUGGESTED in it.warnings }
        )
        val made = plan
        assertEquals(OnlineTrackAssignment.ASSIGNED, controller.assign(group.id, key(1), trackId(1)))
        assertSame("Nothing changed", made, plan)
        controller.assign(group.id, key(2), trackId(2))
        assertSame("The plan was of other choices", OnlineMetadataPlanStatus.None, group.plan)
        assertNull(controller.authorizationOf(made))
    }

    @Test fun allSuggestionsAreConfirmedAtOnceAndNothingElseIs() = sessionTest {
        source.lookup = { id -> tracksOf(id, "Intro", "Song 2", "Intro") }
        file = { song ->
            if (song.id == 2L) held(2) else EmbeddedMetadataReview.Read(
                reviewed(
                    ReviewedMetadataField.TITLE to listOf(if (song.id == 1L) "Intro" else "Unrelated"), ReviewedMetadataField.ARTIST to listOf("Artist"),
                    baseline = baseline("file ${song.id}")
                )
            )
        }
        match()
        assertEquals(1, controller.confirmSuggestions(group.id))
        assertEquals("Neither what resembles it nor what does not", mapOf(1L to null, 2L to trackId(2), 3L to null), places())
        assertTrue(matching.files[1].mapping!!.isChosen)
        preparePlan()
        val made = plan
        assertEquals("There is nothing left to confirm", 0, controller.confirmSuggestions(group.id))
        assertSame(made, plan)
        assertEquals(0, controller.confirmSuggestions(-1L))
    }

    // --- Songs looked up by themselves ----------------------------------------------------------------------------------

    /** What a search for song [number] alone comes to: the track [place] of release [release]. */
    private fun Fixture.finding(
        number: Int,
        place: Int,
        release: Int,
        target: BatchMetadataTargetId = group.files.single { it.target.mediaStoreId == number.toLong() }.target,
        ticket: OnlineAuthorizationTicket = env.manager.authorize(metadata)!!
    ) = OnlineMetadataFinding(
        target, releases.matches.single { it.release.id == releaseId(release) }, trackId(place),
        tracksOf(releaseId(release)).value.tracks, ticket
    )

    @Test fun aSongFoundOnAnotherReleaseGetsAPlanOfItsOwnAndLeavesTheOthersAsTheyAre() = sessionTest {
        match()
        preparePlan()
        val before = plan
        val calls = source.calls.toList()
        assertEquals(OnlineTrackAssignment.ASSIGNED, controller.adopt(finding(3, place = 4, release = 2)))
        assertEquals(listOf(listOf(1L, 2L), listOf(3L)), groups.map { group -> group.files.map { it.target.mediaStoreId } })
        assertEquals(listOf(releaseId(1), releaseId(2)), groups.map { it.selectedRelease?.release?.id })
        assertEquals(listOf(false, true), groups.map { it.isLookedUpAlone })
        assertTrue("Compared once", plan.comparisons.zip(before.comparisons).all { (now, then) -> now === then })
        assertEquals(2, plan.entries.size)
        assertFalse("Part of the album is elsewhere now", plan.coversAlbum)

        val alone = groups.last()
        assertEquals(mapOf(3L to trackId(4)), places(alone))
        val mapping = done(alone.matching).files.single().mapping!!
        assertTrue("The user's own choice, with what speaks against it", mapping.isChosen && OnlineMatchSignal.TITLE in mapping.evidence.conflicting)
        assertSame(OnlineMetadataPlanStatus.None, alone.plan)
        preparePlan(alone)
        val planned = (groups.last().plan as OnlineMetadataPlanStatus.Ready).plan
        assertTrue(planned.comparisons.single().selected.isEmpty())
        assertNotNull(controller.authorizationOf(planned))
        assertEquals("Nothing is asked for again", calls, source.calls.toList())
    }

    @Test fun aSongFoundOnTheReleaseOfItsAlbumIsAssignedThere() = sessionTest {
        match(song(1), song(2), song(9))
        assertEquals(OnlineTrackAssignment.PLACE_TAKEN, controller.adopt(finding(9, place = 1, release = 1)))
        assertEquals(mapOf(1L to trackId(1), 2L to trackId(2), 9L to null), places())
        assertEquals(OnlineTrackAssignment.ASSIGNED, controller.adopt(finding(9, place = 3, release = 1)))
        assertEquals(1, groups.size)
        assertEquals(trackId(3), places()[9L])
    }

    @Test fun theLastSongOfAnAlbumTakesTheAlbumWithIt() = sessionTest {
        match(song(1))
        assertEquals(OnlineTrackAssignment.ASSIGNED, controller.adopt(finding(1, place = 2, release = 2)))
        assertEquals(listOf(releaseId(2)), groups.map { it.selectedRelease?.release?.id })
        preparePlan()
        assertTrue("It is all of the album still", plan.coversAlbum)
    }

    @Test fun aFindingIsWorthNothingForAnotherFileOrOnceItsAuthorizationEnded() = sessionTest {
        match()
        val read = group.files.last().target
        listOf(read.copy(baseline = baseline("something else")), read.copy(baseline = null), read.copy(referenceKey = "no such file")).forEach {
            assertEquals(OnlineTrackAssignment.NOT_AVAILABLE, controller.adopt(finding(3, place = 4, release = 2, target = it)))
        }
        assertEquals("Not on that release", OnlineTrackAssignment.NOT_AVAILABLE, controller.adopt(finding(3, place = 9, release = 2)))
        val earlier = finding(3, place = 4, release = 2)
        env.policy.setFeatureEnabled(metadata, false)
        env.policy.setFeatureEnabled(metadata, true)
        assertEquals(OnlineTrackAssignment.NOT_AVAILABLE, controller.adopt(earlier))
        assertEquals(1, groups.size)
    }

    // --- Plans -------------------------------------------------------------------------------------------------------

    @Test fun aPlanHasEveryFileAndSelectsNothing() = sessionTest {
        openAlbum(song(1), song(2), song(5))
        search()
        assertFalse("There is nothing to plan yet", controller.preparePlan(group.id))
        choose()
        reads.clear()
        preparePlan()
        assertEquals("Only what is mapped is read again", listOf(1L, 2L), reads.toList())
        assertEquals(listOf(1L, 2L, 5L), plan.entries.map { it.target.mediaStoreId })
        assertEquals(listOf(trackId(1), trackId(2), null), plan.entries.map { it.comparison?.occurrence?.track?.id })
        assertEquals(OnlineTrackMatchStatus.UNMATCHED, plan.entries[2].assessment?.status)
        assertEquals(releaseId(1) to controller.state.value.sessionId, plan.release.id to plan.sessionId)
        assertTrue(plan.comparisons.all { it.selected.isEmpty() && it.release == releaseId(1) })
        assertEquals(listOf("file 1", "file 2"), plan.comparisons.map { it.target.baseline?.metadataDigest })
        assertTrue(plan.entries[0].eligible.isNotEmpty() && plan.entries[2].eligible.isEmpty())
        assertTrue(plan.mayDivideAlbum)
        val ticket = controller.authorizationOf(plan)
        assertTrue(ticket != null && env.manager.ticketIsValid(ticket))
        assertEquals("Nothing was sent for it", listOf("albums 0", "tracks"), source.calls.toList())
        controller.discardPlan(group.id)
        assertEquals("The mappings stay", trackId(1), places()[1L])
    }

    @Test fun aFileThatChangedBeforeThePlanIsNotCompared() = sessionTest {
        match()
        file = { song ->
            when (song.id) {
                1L -> held(1)
                2L -> held(2, digest = "something else")
                else -> EmbeddedMetadataReview.Missing
            }
        }
        preparePlan()
        assertEquals(listOf(1L), plan.comparisons.map { it.target.mediaStoreId })
        assertEquals(
            mapOf(1L to OnlinePlanFileStatus.READY, 2L to OnlinePlanFileStatus.CHANGED, 3L to OnlinePlanFileStatus.MISSING), statuses()
        )
        assertEquals(mapOf(1L to trackId(1)), places())
        file = { song -> held(song.id) }
        assertEquals("Not even when it is back", OnlineTrackAssignment.NOT_AVAILABLE, controller.assign(group.id, key(2), trackId(2)))
    }

    // --- Library changes ----------------------------------------------------------------------------------------------

    @Test fun libraryChangesInvalidateOnlyTheFilesTheyConcern() = sessionTest {
        val songs = listOf(song(1), song(2), song(3))
        match(*songs.toTypedArray())
        preparePlan()
        val before = plan
        controller.onLibraryChanged(songs + song(8, "Music/Elsewhere"))
        delay(50)
        assertSame("Nothing of it changed", before, plan)

        // Song 2 was replaced by another file in the same place, and song 3 is gone.
        controller.onLibraryChanged(listOf(songs[0], songs[1].copy(title = "Another song")))
        env.eventually { statuses()[3L] != OnlinePlanFileStatus.READY }
        assertEquals(
            mapOf(1L to OnlinePlanFileStatus.READY, 2L to OnlinePlanFileStatus.CHANGED, 3L to OnlinePlanFileStatus.MISSING), statuses()
        )
        assertEquals(3, plan.entries.size)
        assertSame("The others stay as they were compared", before.comparisons[0], plan.comparisons.single())
        assertTrue(plan.entries.drop(1).all { it.mapping == null && it.eligible.isEmpty() })
        assertNull("The plan before is no longer vouched for", controller.authorizationOf(before))
        assertNotNull(controller.authorizationOf(plan))
        assertEquals("Its place is given to nobody", listOf(2, 3, 4).map(::trackId), matching.freePlaces.map { it.track.id })

        controller.onLibraryChanged(songs)
        delay(50)
        assertEquals("Out for the rest of the session", OnlinePlanFileStatus.CHANGED, statuses()[2L])
        assertEquals(listOf("albums 0", "tracks"), source.calls.toList())
    }

    @Test fun aLibraryChangeWhileFilesAreReadIsNotMissed() = sessionTest {
        val gate = CompletableDeferred<Unit>()
        val songs = listOf(song(1), song(2))
        file = { song ->
            if (song.id == 2L) runBlocking { gate.await() }
            held(song.id)
        }
        controller.openAlbum(resolveLibraryAlbums(songs).single())
        env.eventually { reads.size == 2 }
        controller.onLibraryChanged(listOf(songs[1]))
        gate.complete(Unit)
        env.eventually { statuses()[1L] == OnlinePlanFileStatus.MISSING }
        assertEquals(OnlinePlanFileStatus.READY, statuses()[2L])
    }

    @Test fun aLibraryChangeWhileAPlanIsPreparedLeavesTheFileOut() = sessionTest {
        val songs = listOf(song(1), song(2))
        match(*songs.toTypedArray())
        val gate = CompletableDeferred<Unit>()
        reads.clear()
        file = { song ->
            if (song.id == 2L) runBlocking { gate.await() }
            held(song.id)
        }
        assertTrue(controller.preparePlan(group.id))
        env.eventually { reads.size == 2 }
        controller.onLibraryChanged(listOf(songs[1]))
        env.eventually { statuses()[1L] == OnlinePlanFileStatus.MISSING }
        gate.complete(Unit)
        env.eventually { group.plan is OnlineMetadataPlanStatus.Ready }
        assertEquals("Although it had been compared", listOf(2L), plan.comparisons.map { it.target.mediaStoreId })
    }

    // --- Superseded and cancelled -----------------------------------------------------------------------------------------

    @Test fun lateResultsOfASupersededSearchAreDropped() = sessionTest {
        val gate = CompletableDeferred<Unit>()
        val answered = CompletableDeferred<Unit>()
        source.searchAlbums = { query, _ ->
            if (query.title == "First") {
                // As if the answer had been on its way already when it was cancelled.
                withContext(NonCancellable) {
                    gate.await()
                    answered.complete(Unit)
                }
                albums(1)
            } else {
                albums(2)
            }
        }
        openAlbum()
        assertTrue(controller.search(group.id, "First", null))
        env.eventually { source.calls.size == 1 }
        search(title = "Second")
        gate.complete(Unit)
        answered.await()
        delay(50)
        assertEquals(listOf(releaseId(2)), releases.matches.map { it.release.id })
    }

    @Test fun anotherChoiceOrSearchDiscardsWhatFollowed() = sessionTest {
        match()
        preparePlan()
        val made = plan
        choose(2)
        assertEquals(releaseId(2), matching.release.id)
        assertSame(OnlineMetadataPlanStatus.None, group.plan)
        assertNull(controller.authorizationOf(made))
        controller.clearRelease(group.id)
        assertNothingChosen()
        assertEquals("The releases are still there", 2, releases.matches.size)
        choose()
        search()
        assertNothingChosen()
    }

    @Test fun eachRunningStepCanBeCancelled() = sessionTest {
        openAlbum()
        source.searchAlbums = { _, _ -> awaitCancellation() }
        controller.search(group.id, "Album", null)
        controller.cancelSearch(group.id)
        assertSame(OnlineMetadataStep.Cancelled, group.releases)
        source.searchAlbums = { _, _ -> albums(1) }
        search()
        source.lookup = { awaitCancellation() }
        controller.selectRelease(group.id, releaseId(1))
        controller.cancelTracks(group.id)
        assertSame(OnlineMetadataStep.Cancelled, group.matching)
        env.eventually { env.manager.activity.value.run { active + pending } == 0 }
        assertSame("Not replaced by a late result", OnlineMetadataStep.Cancelled, group.matching)

        source.lookup = { id -> tracksOf(id) }
        choose()
        val gate = CompletableDeferred<Unit>()
        file = { song -> held(song.id).also { runBlocking { gate.await() } } }
        controller.preparePlan(group.id)
        controller.discardPlan(group.id)
        gate.complete(Unit)
        delay(50)
        assertSame(OnlineMetadataPlanStatus.None, group.plan)
    }

    @Test fun aNewSessionEndsTheOneBefore() = sessionTest {
        match()
        preparePlan()
        val (earlier, made) = group.id to plan
        openAlbum()
        assertTrue(group.id != earlier)
        assertNothingChosen()
        assertFalse(controller.search(earlier, "Album", null))
        assertNull(controller.authorizationOf(made))
        controller.close()
        assertTrue(groups.isEmpty())
        assertNull(controller.state.value.sessionId)
    }

    // --- Consent -----------------------------------------------------------------------------------------------------------

    @Test fun withoutItsOwnConsentNothingIsAsked() =
        sessionTest(consented(setOf(OnlineFeature.ARTIST_PICTURES, OnlineFeature.ALBUM_ARTWORK, OnlineFeature.LYRICS))) {
            openAlbum()
            search()
            assertSame(OnlineMetadataStep.NotAuthorized, group.releases)
            assertTrue(source.calls.isEmpty())
        }

    @Test fun revocationDiscardsEveryPlanAndEnablingRevivesNone() = sessionTest {
        match()
        preparePlan()
        val made = plan
        env.policy.setFeatureEnabled(metadata, false)
        env.eventually { group.releases == OnlineMetadataStep.NotAuthorized }
        assertNothingChosen()
        env.policy.setFeatureEnabled(metadata, true)
        delay(50)
        assertNull(controller.authorizationOf(made))
        assertSame(OnlineMetadataStep.NotAuthorized, group.releases)
        assertFalse(controller.selectRelease(group.id, releaseId(1)) || controller.preparePlan(group.id))
        assertEquals(OnlineTrackAssignment.NOT_AVAILABLE, controller.assign(group.id, key(1), trackId(1)))
        assertEquals("What the files hold is local", "Album", group.suggested?.title)
        match()
        assertEquals(trackId(1), places()[1L])
    }

    @Test fun revocationWhileAPlanIsPreparedLeavesNone() = sessionTest {
        match()
        val gate = CompletableDeferred<Unit>()
        file = { song -> held(song.id).also { runBlocking { gate.await() } } }
        controller.preparePlan(group.id)
        env.policy.setFeatureEnabled(metadata, false)
        env.policy.setFeatureEnabled(metadata, true)
        gate.complete(Unit)
        env.eventually { group.releases == OnlineMetadataStep.NotAuthorized }
        delay(50)
        assertNothingChosen()
    }

    @Test fun revocationDuringTheLookupLeavesNoResult() = sessionTest {
        openAlbum()
        search()
        source.lookup = { awaitCancellation() }
        controller.selectRelease(group.id, releaseId(1))
        env.eventually { source.calls.size == 2 }
        env.policy.setFeatureEnabled(metadata, false)
        env.eventually { group.releases == OnlineMetadataStep.NotAuthorized }
        assertNothingChosen()
    }

    @Test fun clearingTemporaryDataAndTheOwnersEndReleaseEverything() = sessionTest {
        match()
        assertTrue(env.manager.hasTemporaryData)
        env.manager.clearTemporaryData()
        assertSame(OnlineMetadataStep.Idle, group.releases)
        assertNothingChosen()
        assertFalse(env.manager.hasTemporaryData)
        search()
        scope.cancel()
        env.eventually { groups.isEmpty() }
        assertFalse(env.manager.hasTemporaryData)
        assertEquals(OnlinePlanOpening.ENDED, controller.openAlbum(resolveLibraryAlbums(listOf(song(1))).single()))
    }
}
