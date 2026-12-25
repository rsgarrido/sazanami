package io.github.rsgarrido.sazanami.online.metadatabatch

import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.release
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.releaseId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.trackId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProblem
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMatchSignal
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanWarning
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanFileStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineTrackAssignment
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What is selected in the plans of several songs, and the review that is made of it. Nothing is written here. */
class OnlineMetadataBatchSelectionTest {
    @get:Rule val temporary = TemporaryFolder()

    private val title = ReviewedMetadataField.TITLE
    private val album = ReviewedMetadataField.ALBUM
    private val albumArtist = ReviewedMetadataField.ALBUM_ARTIST
    private val date = ReviewedMetadataField.DATE

    private fun OnlineMetadataBatchFixture.selected(number: Int): Map<ReviewedMetadataField, String> =
        chosen(number).comparison.selected.associate { it.field to it.value }

    // --- Selecting ----------------------------------------------------------------------------------------

    @Test fun nothingIsSelectedOrIncludedToBeginWith() = batchTest(temporary.root) {
        assertEquals("Without a session", OnlineMetadataBatchProblem.NOTHING_SELECTED, problem())
        plan(song(1), song(2), song(3))
        assertEquals(3, selector.current().songs.size)
        assertTrue(selector.current().songs.none { it.isIncluded || it.comparison.selected.isNotEmpty() })
        assertEquals(OnlineMetadataBatchProblem.NOTHING_SELECTED, problem())
        assertTrue(selector.setIncluded(keys(1, 2), true))
        assertEquals("An included song alone changes nothing", OnlineMetadataBatchProblem.NOTHING_SELECTED, problem())
        assertTrue(selector.selectFields(keys(3), OnlineMetadataSelectionShortcut.ALL_AVAILABLE))
        assertEquals("Nor do fields of a song that is not", OnlineMetadataBatchProblem.NOTHING_SELECTED, problem())
        assertUntouched(1, 2, 3)
    }

    @Test fun songsAndTheirFieldsAreSelectedOneByOne() = batchTest(temporary.root) {
        plan(song(1), song(2), song(3))
        select(1, title, album)
        select(2, albumArtist)
        assertEquals(mapOf(title to "Song 1", album to "Release title"), selected(1))
        assertEquals(mapOf(albumArtist to "Release artist"), selected(2))
        assertEquals(emptyMap<ReviewedMetadataField, String>(), selected(3))
        assertEquals(listOf(key(1), key(2)), selector.current().written.map { it.key })

        val before = selector.current()
        assertFalse("Already so", selector.setIncluded(keys(1, 2), true))
        assertFalse(selector.setSelected(key(1), proposals(1, title).single(), true))
        assertFalse("Another file's", selector.setSelected(key(1), proposals(2, title).single(), true))
        assertFalse(selector.setSelected("unknown", proposals(1, title).single(), true))
        assertFalse(selector.setIncluded(setOf("unknown"), true))
        assertSame("Nothing changed", before, selector.current())

        assertTrue(selector.setIncluded(keys(1), false))
        assertEquals("What was selected for it stays", mapOf(title to "Song 1", album to "Release title"), selected(1))
        assertEquals(listOf(key(2)), selector.current().written.map { it.key })
        assertTrue(selector.setSelected(key(2), proposals(2, albumArtist).single(), false))
        assertTrue(selector.current().written.isEmpty())
    }

    @Test fun aShortcutIsAppliedToEachGivenSongByItself() = batchTest(temporary.root) {
        plan(song(1), song(2, flac(2, "ALBUMARTIST" to "Kept album artist")), song(3))
        assertTrue(selector.selectFields(keys(1, 2), OnlineMetadataSelectionShortcut.MISSING))
        assertTrue(albumArtist in selected(1))
        assertFalse("The file holds one", albumArtist in selected(2))
        assertFalse("Not missing", title in selected(1) || album in selected(1))
        assertTrue("Not asked for", selected(3).isEmpty())

        assertTrue(selector.selectFields(keys(2), OnlineMetadataSelectionShortcut.ALL_AVAILABLE))
        assertTrue(selected(2).keys.containsAll(listOf(title, album, albumArtist)))
        assertFalse(title in selected(1))
        assertTrue("No shortcut includes a song", selector.current().songs.none { it.isIncluded })

        assertTrue(selector.selectFields(keys(1, 2, 3), OnlineMetadataSelectionShortcut.NONE))
        assertTrue(selector.current().songs.all { it.comparison.selected.isEmpty() })
        assertFalse(selector.selectFields(keys(1, 2, 3), OnlineMetadataSelectionShortcut.NONE))
    }

    @Test fun aShortcutDecidesNoAlternativeAndSelectsNoUnsupportedValue() {
        val source = batchSource()
        source.lookup = { stated(statedTrack(1), statedTrack(2), release = release(artistCredit = "One; Two")) }
        batchTest(temporary.root, source) {
            plan(song(1), song(2))
            assertTrue(selector.selectFields(keys(1), OnlineMetadataSelectionShortcut.ALL_AVAILABLE))
            assertFalse("Two dates are stated", date in selected(1))
            assertTrue(chosen(1).leavesChoicesToTheUser)
            assertEquals(OnlineMetadataProblem.CONTAINS_VALUE_SEPARATOR, proposals(1, albumArtist).single().problem)
            assertFalse(albumArtist in selected(1))
            assertFalse("Not by itself either", selector.setSelected(key(1), proposals(1, albumArtist).single(), true))

            val (released, original) = proposals(1, date)
            assertTrue(selector.setSelected(key(1), released, true))
            assertTrue(selector.setSelected(key(1), original, true))
            assertEquals("One takes the place of the other", "1998-10-05", selected(1)[date])
            assertFalse(chosen(1).leavesChoicesToTheUser)
            assertFalse("The user's choice stays", selector.selectFields(keys(1), OnlineMetadataSelectionShortcut.ALL_AVAILABLE))
            assertEquals("1998-10-05", selected(1)[date])
        }
    }

    // --- Following the plans ------------------------------------------------------------------------------

    @Test fun decisionsStayOnlyWithTheComparisonTheyWereMadeIn() = batchTest(temporary.root) {
        plan(song(1), song(2), song(3))
        selectTitles(1, 2, 3)
        val second = chosen(2).comparison
        library = library.map { if (it.id == 1L) it.copy(title = "Another library title") else it }
        discovery.onLibraryChanged(library)
        env.eventually { groups.single().files.first().status == OnlinePlanFileStatus.CHANGED }
        assertEquals("The one that changed is out", listOf(2L, 3L), selector.current().written.map { it.entry.target.mediaStoreId })
        assertSame(second, chosen(2).comparison)

        assertTrue(discovery.unassign(groups.single().id, key(3)))
        assertTrue("There is no plan any more", selector.current().songs.isEmpty())
        preparePlan()
        assertEquals(listOf(2L), selector.current().songs.map { it.entry.target.mediaStoreId })
        assertFalse("Compared anew, and undecided again", chosen(2).isIncluded)
        assertTrue(selected(2).isEmpty())

        discovery.close()
        assertNull(selector.current().sessionId)
        assertTrue(selector.current().songs.isEmpty())
    }

    @Test fun theShownSelectionFollowsThePlansByItself() = batchTest(temporary.root) {
        plan(song(1), song(2))
        env.eventually { selector.state.value.songs.size == 2 }
        discovery.clearRelease(groups.single().id)
        env.eventually { selector.state.value.songs.isEmpty() }
    }

    // --- Review -------------------------------------------------------------------------------------------

    @Test fun aReviewBindsFilesPlacesAndExactlyTheSelectedChanges() = batchTest(temporary.root) {
        plan(song(1, flac(1, "TITLE" to "Second title")), song(2), song(11, folder = "Two"))
        select(1, title, date)
        select(11, album)
        val review = review()
        assertEquals(selector.current().sessionId, review.sessionId)
        assertEquals("In the order of the plans, and no other file", listOf(1L, 11L), review.items.map { it.song.id })
        assertEquals(listOf(releaseId(1), releaseId(2)), review.items.map { it.release.id })
        assertEquals(listOf(trackId(1), trackId(11)), review.items.map { it.mapping.track })
        review.items.forEach { item ->
            assertEquals("The exact file", read(item.song.id.toInt()).baseline, item.target.baseline)
            assertTrue("Why it is taken for that track", OnlineMatchSignal.TITLE in item.mapping.evidence.agreeing)
            assertFalse("Suggested, and not chosen by the user", item.mapping.isChosen)
            assertTrue(OnlineMetadataPlanWarning.MATCH_ONLY_SUGGESTED in item.warnings)
        }
        val first = review.items.first()
        assertEquals(listOf("Song 1", "2018-10"), first.changes.map { it.value })
        assertEquals("Everything that is replaced", listOf("song 1", "Second title"), first.changes.first().current)
        assertTrue("What the file holds and keeps", first.retained.map { it.field }.containsAll(listOf(album, ReviewedMetadataField.ARTIST)))
        assertFalse(title in first.retained.map { it.field })
        assertTrue(OnlineMetadataPlanWarning.REPLACES_SEVERAL_VALUES in first.warnings)
        assertFalse("Only of what is selected", OnlineMetadataPlanWarning.MAY_REGROUP_ALBUM in first.warnings)
        assertTrue(OnlineMetadataPlanWarning.MAY_REGROUP_ALBUM in review.items.last().warnings)
        assertTrue(OnlineMetadataBatchAcknowledgement.REPLACES_SEVERAL_VALUES in review.required)
        assertFalse(OnlineMetadataBatchAcknowledgement.WRITES_SYNTHETIC_DATA in review.required)
        assertFalse("No values in logs", listOf(review.toString(), review.items.toString(), review.albums.toString()).any { "ong 1" in it })
        assertUntouched(1, 2, 11)
    }

    @Test fun aTrackChosenAgainstTheEvidenceHasToBeAccepted() = batchTest(temporary.root) {
        plan(song(1), song(3))
        val group = groups.single().id
        assertEquals(OnlineTrackAssignment.ASSIGNED, discovery.assign(group, key(1), trackId(2)))
        preparePlan()
        select(1, title)
        val review = review()
        assertEquals("As the user chose", "Song 2", review.items.single().changes.single().value)
        assertTrue(OnlineMetadataPlanWarning.MATCH_CONTRADICTED in review.items.single().warnings)
        assertEquals(setOf(OnlineMetadataBatchAcknowledgement.CONTRADICTED_MATCHES), review.required)
        assertEquals(
            OnlineMetadataBatchConfirmation.AcknowledgementRequired(review.required), applier.confirm(review)
        )
        assertTrue("The review stays open", applier.isCurrent(review))
        assertSame(OnlineMetadataBatchState.Idle, applier.state.value)
        assertUntouched(1, 3)
    }

    @Test fun songsOfTwoAlbumsThatGetTheSameTrackHaveToBeAccepted() = batchTest(temporary.root) {
        val copy = flac(1).copyTo(File(music, "5.flac"))
        plan(song(1), song(2), song(5, copy, folder = "Two"), releases = listOf(releaseId(1), releaseId(1)))
        selectTitles(1, 2)
        assertEquals("Nothing is written to the copy", emptySet<OnlineMetadataBatchAcknowledgement>(), review().required)

        selectTitles(5)
        val review = review()
        assertEquals(listOf(trackId(1), trackId(2), trackId(1)), review.items.map { it.mapping.track })
        assertEquals("Which these are", keys(1, 5), review.sharingTrack)
        assertEquals(setOf(OnlineMetadataBatchAcknowledgement.REPEATS_TRACKS), review.required)
        assertEquals(OnlineMetadataBatchConfirmation.AcknowledgementRequired(review.required), applier.confirm(review))
        assertSame(OnlineMetadataBatchState.Idle, applier.state.value)
        assertUntouched(1, 2, 5)
    }

    @Test fun changingOnlyPartOfAnAlbumIsWarnedOfAsDividingIt() = batchTest(temporary.root) {
        plan(song(1), song(2), song(3), song(4))
        listOf(1, 2, 3).forEach { select(it, album, albumArtist) }
        val part = review()
        assertTrue(part.albums.single().mayBeDivided)
        assertEquals(1, part.albums.single().leftOut)
        assertTrue(part.albums.single().isIncomplete)
        assertEquals(
            setOf(OnlineMetadataBatchAcknowledgement.DIVIDES_ALBUM, OnlineMetadataBatchAcknowledgement.REGROUPS_TRACKS), part.required
        )

        select(4, album, albumArtist)
        val whole = review()
        assertFalse(whole.albums.single().mayBeDivided)
        assertFalse(whole.albums.single().isIncomplete)
        assertEquals(setOf(OnlineMetadataBatchAcknowledgement.REGROUPS_TRACKS), whole.required)

        // Fields that decide no grouping need nothing of this.
        assertTrue(selector.selectFields(keys(1, 2, 3, 4), OnlineMetadataSelectionShortcut.NONE))
        selectTitles(1, 2)
        assertEquals(emptySet<OnlineMetadataBatchAcknowledgement>(), review().required)
    }

    @Test fun oneOfTheDiscFieldsOnPartOfAnAlbumMayDivideItToo() = batchTest(temporary.root) {
        plan(song(1), song(2, flac(2, "DISCNUMBER" to "1")))
        select(1, ReviewedMetadataField.DISC_NUMBER)
        assertFalse("The other file holds the release's own already", review().albums.single().mayBeDivided)
        assertTrue(selector.selectFields(keys(1), OnlineMetadataSelectionShortcut.NONE))
        select(2, ReviewedMetadataField.DISC_TOTAL)
        assertTrue(review().albums.single().mayBeDivided)
    }

    @Test fun anAlbumWithSongsMissingIsMarkedIncomplete() = batchTest(temporary.root) {
        plan(song(1), song(2), song(3))
        selectTitles(1, 2, 3)
        val planned = review().albums.single()
        assertEquals(0, planned.leftOut)
        assertEquals("The release has a fourth track", 1, planned.plan.unfilledPlaces)
        assertTrue(planned.isIncomplete)
    }

    @Test fun aChangedFileIsNamedAndNotLeftOut() = batchTest(temporary.root) {
        plan(song(1), song(2), song(3))
        selectTitles(1, 2, 3)
        library = library.filterNot { it.id == 2L }
        val outcome = applier.review(selector) as OnlineMetadataBatchReviewOutcome.NotReviewed
        assertEquals(OnlineMetadataBatchProblem.TRACKS_CHANGED, outcome.problem)
        assertEquals(keys(2), outcome.files)
    }

    // --- What invalidates a review --------------------------------------------------------------------------

    /** Whatever [change] does after the review, what was reviewed is not written. */
    private fun assertInvalidates(change: suspend OnlineMetadataBatchFixture.() -> Unit) = batchTest(temporary.root) {
        plan(song(1), song(2), song(3))
        select(1, title, date)
        selectTitles(2)
        val review = review()
        assertTrue(applier.isCurrent(review))
        change()
        assertFalse(applier.isCurrent(review))
        assertEquals(
            OnlineMetadataBatchConfirmation.Refused(OnlineMetadataBatchProblem.STALE_REVIEW), applier.confirm(review, review.required)
        )
        assertSame(OnlineMetadataBatchState.Idle, applier.state.value)
        assertUntouched(1, 2, 3)
    }

    @Test fun anotherFieldInvalidatesAReview() = assertInvalidates { select(2, album) }

    @Test fun selectingTheSameAgainDoesNotRenewAReview() = assertInvalidates {
        assertTrue(selector.setSelected(key(1), proposals(1, title).single(), false))
        assertTrue(selector.setSelected(key(1), proposals(1, title).single(), true))
    }

    @Test fun anotherAlternativeInvalidatesAReview() = assertInvalidates {
        assertTrue(selector.setSelected(key(1), proposals(1, date).last(), true))
    }

    @Test fun leavingOutASongInvalidatesAReview() = assertInvalidates { assertTrue(selector.setIncluded(keys(2), false)) }

    @Test fun includingAnotherSongInvalidatesAReview() = assertInvalidates { assertTrue(selector.setIncluded(keys(3), true)) }

    @Test fun anotherMappingInvalidatesAReview() = assertInvalidates {
        assertEquals(OnlineTrackAssignment.ASSIGNED, discovery.assign(groups.single().id, key(3), trackId(4)))
    }

    @Test fun aNewPlanInvalidatesAReview() = assertInvalidates { preparePlan() }

    @Test fun aFileThatChangedInvalidatesAReview() = assertInvalidates {
        discovery.onLibraryChanged(library.filterNot { it.id == 2L })
        env.eventually { groups.single().files[1].status == OnlinePlanFileStatus.MISSING }
    }

    @Test fun theEndOfTheSessionInvalidatesAReview() = assertInvalidates { discovery.close() }

    @Test fun aLaterReviewOrADismissalInvalidatesAReview() = assertInvalidates {
        val later = review()
        applier.dismiss(later)
        assertFalse(applier.isCurrent(later))
    }
}
