package io.github.rsgarrido.sazanami.ui.tageditor

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.LeadingTag
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.data.StoredMetadataField
import io.github.rsgarrido.sazanami.data.StoredMetadataValue
import io.github.rsgarrido.sazanami.data.StoredValuePlace
import io.github.rsgarrido.sazanami.data.toBatchMetadataTargetId
import io.github.rsgarrido.sazanami.online.OnlineAuthorizationTicket
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.metadata.MusicBrainzMetadataSource
import io.github.rsgarrido.sazanami.online.metadata.OnlineDurationEvidence
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparer
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataOrigin
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadata.OnlineRecordingMatch
import io.github.rsgarrido.sazanami.online.metadata.OnlineReleaseMatch
import io.github.rsgarrido.sazanami.online.metadata.OnlineTrackMatch
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationOutcome
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationProblem
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationReview
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineLocalTrackStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataComparisonStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataMismatch
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataResults
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataSearchState
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataWorkflowState
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataWriteStatus
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingSearchQuery
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackKind
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackOccurrence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The wording and the back steps of the online metadata search, without composing anything. */
class OnlineMetadataSearchPresentationTest {
    private val origin = OnlineMetadataOrigin(MusicBrainzMetadataSource.SOURCE_ID, isSynthetic = false)
    private val song = OnlineMetadataFixtures.song()
    private val local = OnlineMetadataFixtures.reviewed(ReviewedMetadataField.TITLE to listOf("Old title"))
    private val occurrence = OnlineMetadataFixtures.medium(1, OnlineMetadataFixtures.track(1)).let { MusicBrainzTrackOccurrence(it, it.tracks.single()) }
    private val match = OnlineTrackMatch(occurrence, OnlineDurationEvidence(200_500L, 201_000L))
    private val ready = OnlineLocalTrackStatus.Ready(local, MusicBrainzRecordingSearchQuery("Old title", "Artist"))

    private val comparison: OnlineMetadataComparison = OnlineMetadataComparer.compare(
        origin, song.toBatchMetadataTargetId(local.baseline), local, OnlineMetadataFixtures.tracks(occurrence.medium), match
    ).let { it.withSelection(it.fields.single { field -> field.field == ReviewedMetadataField.TITLE }.proposals.single(), true)!! }
    private val review = OnlineMetadataApplicationReview(comparison, song, OnlineAuthorizationTicket(OnlineFeature.METADATA, Any(), 1L, 1L))

    private val recording = OnlineRecordingMatch(OnlineMetadataFixtures.candidate(), OnlineDurationEvidence(200_500L, 200_000L))
    private val atRecordings = OnlineMetadataSearchState(origin, local = ready)
    private val atReleases = atRecordings.copy(selectedRecording = recording)
    private val atTracks = atReleases.copy(selectedRelease = OnlineReleaseMatch(OnlineMetadataFixtures.release()))
    private val atComparison = atTracks.copy(selectedTrack = match, comparison = OnlineMetadataComparisonStatus.Ready(comparison))

    private fun notApplied(problem: OnlineMetadataApplicationProblem) = OnlineMetadataApplicationOutcome.NotApplied(problem)
    private fun finished(result: ReviewedTextWriteResult, refreshed: Boolean = true) = OnlineMetadataApplicationOutcome.Finished(result, refreshed)
    private fun <T> results(vararg matches: T, more: OnlineMetadataStep<Nothing> = OnlineMetadataStep.Idle) =
        OnlineMetadataStep.Done(OnlineMetadataResults(matches.toList(), matches.size, null, 0, more))

    @Test fun backGoesOneStepAndNeverAwayFromAWrite() {
        fun back(session: OnlineMetadataSearchState, write: OnlineMetadataWriteStatus = OnlineMetadataWriteStatus.Idle) =
            onlineMetadataBack(OnlineMetadataWorkflowState(song, session, write))
        assertEquals(
            listOf(OnlineMetadataBack.CLOSE, OnlineMetadataBack.TO_RECORDINGS, OnlineMetadataBack.TO_RELEASES, OnlineMetadataBack.TO_TRACKS),
            listOf(atRecordings, atReleases, atTracks, atComparison).map { back(it) }
        )
        assertEquals(OnlineMetadataBack.STAY, back(atComparison, OnlineMetadataWriteStatus.Writing(review)))
        assertEquals(OnlineMetadataBack.STOP_WAITING, back(atComparison, OnlineMetadataWriteStatus.AwaitingAccess(review, "request", 1L)))
        assertEquals(
            OnlineMetadataBack.TO_COMPARISON,
            back(atComparison, OnlineMetadataWriteStatus.Ended(review, notApplied(OnlineMetadataApplicationProblem.PERMISSION_DECLINED)))
        )
        assertEquals(
            "What was compared is not in the file any more", OnlineMetadataBack.CLOSE,
            back(atComparison, OnlineMetadataWriteStatus.Ended(review, finished(ReviewedTextWriteResult.WRITTEN)))
        )
    }

    @Test fun emptyFailedAndUnusableAnswersAreToldApart() {
        fun searched(step: OnlineMetadataStep<OnlineMetadataResults<OnlineRecordingMatch>>) = recordingsMessage(atRecordings.copy(recordings = step))
        val messages = listOf(
            searched(OnlineMetadataStep.Idle), searched(OnlineMetadataStep.Running), searched(results()),
            searched(OnlineMetadataStep.InvalidQuery(OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT)),
            searched(OnlineMetadataStep.NotAuthorized), searched(OnlineMetadataStep.Cancelled),
            searched(OnlineMetadataStep.Failed(OnlineCatalogFailure(OnlineCatalogFailureReason.OFFLINE))),
            searched(OnlineMetadataStep.Failed(OnlineCatalogFailure(OnlineCatalogFailureReason.MALFORMED_RESPONSE)))
        )
        messages.forEach { assertNotNull(it) }
        assertEquals(messages.size, messages.map { it!!.res }.distinct().size)
        assertEquals(R.plurals.online_metadata_recordings_found, searched(results(recording))!!.plural)
        assertEquals(R.string.online_metadata_reading, recordingsMessage(atRecordings.copy(local = OnlineLocalTrackStatus.Reading))!!.res)
        assertTrue(recordingsMessage(atRecordings.copy(local = OnlineLocalTrackStatus.Unreadable))!!.error)

        // Neither of these is replaced with another release.
        fun looked(step: OnlineMetadataStep<Nothing>) = tracksMessage(atTracks.copy(tracks = step))!!
        assertEquals(R.string.online_metadata_release_replaced, looked(OnlineMetadataStep.Rejected(OnlineMetadataMismatch.DIFFERENT_RELEASE)).res)
        assertEquals(
            R.string.online_metadata_recording_not_on_release,
            looked(OnlineMetadataStep.Rejected(OnlineMetadataMismatch.RECORDING_NOT_ON_RELEASE)).res
        )
        assertEquals(R.string.online_metadata_release_gone, looked(OnlineMetadataStep.NotFound).res)
        assertNull(moreMessage(OnlineMetadataStep.Idle))
        assertTrue(moreMessage(OnlineMetadataStep.Failed(null))!!.error)
    }

    @Test fun aRequestIsOfferedAgainOnlyWhereThatMayHelp() {
        assertTrue(stepCanRetry(OnlineMetadataStep.Failed(null)))
        assertTrue(stepCanRetry(OnlineMetadataStep.Cancelled))
        listOf(
            OnlineMetadataStep.Idle, OnlineMetadataStep.Running, OnlineMetadataStep.NotFound, OnlineMetadataStep.NotAuthorized,
            OnlineMetadataStep.Rejected(OnlineMetadataMismatch.DIFFERENT_RELEASE), results(recording)
        ).forEach { assertFalse("$it", stepCanRetry(it)) }
    }

    @Test fun lengthsAndPlacesAreEvidenceInWords() {
        assertEquals(R.string.online_metadata_length_unknown, durationRes(OnlineDurationEvidence(200_000L, null)))
        assertEquals(R.string.online_metadata_length, durationRes(OnlineDurationEvidence(null, 200_000L)))
        assertEquals(R.string.online_metadata_length_close, durationRes(OnlineDurationEvidence(200_000L, 201_000L)))
        assertEquals(R.string.online_metadata_length_far, durationRes(OnlineDurationEvidence(200_000L, 900_000L)))

        fun place(position: Int?, printed: String?, kind: MusicBrainzTrackKind = MusicBrainzTrackKind.REGULAR) =
            OnlineMetadataFixtures.track(1, position = position, printed = printed, kind = kind)
                .let { trackPlace(MusicBrainzTrackOccurrence(OnlineMetadataFixtures.medium(2, it), it)) }
        assertEquals(TrackPlace(2, 3, null, "A3"), place(3, "A3"))
        assertEquals("Said once", TrackPlace(2, 3, null, null), place(3, "3"))
        assertEquals(TrackPlace(2, null, R.string.online_metadata_track_pregap, null), place(0, null, MusicBrainzTrackKind.PREGAP))
    }

    @Test fun conflictingAndRetainedValuesNameTheirPlace() {
        fun value(text: String, place: StoredValuePlace, replaced: Boolean = true) = StoredMetadataValue(text, place, replaced)
        val plain = StoredMetadataField(listOf(value("Same", StoredValuePlace.ID3V2), value("Same", StoredValuePlace.RIFF_INFO)))
        assertEquals(listOf(StoredValueLine("Same", emptyList())), replacedLines(plain))
        assertTrue(remainingLines(plain).isEmpty())

        val several = StoredMetadataField(listOf(value("First", StoredValuePlace.TAG), value("Second", StoredValuePlace.TAG)))
        assertEquals(
            listOf("First", "Second").map { StoredValueLine(it, listOf(R.string.online_metadata_place_tag)) }, replacedLines(several)
        )

        val conflicting = StoredMetadataField(
            listOf(
                value("Tag", StoredValuePlace.ID3V2), value("Info", StoredValuePlace.RIFF_INFO), value("Old", StoredValuePlace.ID3V1, replaced = false),
                value("Leading", StoredValuePlace.LEADING_ID3, replaced = false)
            )
        )
        assertEquals(
            listOf(
                StoredValueLine("Tag", listOf(R.string.online_metadata_place_id3)),
                StoredValueLine("Info", listOf(R.string.online_metadata_place_info))
            ),
            replacedLines(conflicting)
        )
        assertEquals(
            listOf(
                StoredValueLine("Old", listOf(R.string.online_metadata_place_id3v1)),
                StoredValueLine("Leading", listOf(R.string.online_metadata_place_leading))
            ),
            remainingLines(conflicting)
        )
    }

    @Test fun everyShortcutHasItsOwnName() {
        val names = OnlineMetadataSelectionShortcut.entries.map(::shortcutRes)
        assertEquals(names.size, names.distinct().size)
        assertEquals(R.string.online_metadata_select_missing, shortcutRes(OnlineMetadataSelectionShortcut.MISSING))
    }

    @Test fun aLeadingTagIsAlwaysDisclosed() {
        assertNull(leadingTagRes(LeadingTag.NONE))
        assertEquals(R.string.online_metadata_leading_tag, leadingTagRes(LeadingTag.READ))
        assertEquals(R.string.online_metadata_leading_tag_unreadable, leadingTagRes(LeadingTag.NOT_ALL_READABLE))
    }

    @Test fun everyOutcomeSaysWhatBecameOfTheFile() {
        OnlineMetadataApplicationProblem.entries.forEach { assertTrue("$it", outcomeMessage(notApplied(it))!!.error) }
        val outcomes = ReviewedTextWriteResult.entries.associateWith { outcomeMessage(finished(it))!! }
        assertEquals(
            setOf(ReviewedTextWriteResult.WRITTEN, ReviewedTextWriteResult.UNCHANGED), outcomes.filterValues { !it.error }.keys
        )
        listOf(
            ReviewedTextWriteResult.WRITTEN, ReviewedTextWriteResult.UNCHANGED, ReviewedTextWriteResult.FILE_CHANGED,
            ReviewedTextWriteResult.PLAYBACK_CONFLICT, ReviewedTextWriteResult.PERMISSION_DENIED, ReviewedTextWriteResult.UNSUPPORTED_FORMAT,
            ReviewedTextWriteResult.RESTORED, ReviewedTextWriteResult.RECOVERY_REQUIRED
        ).map { outcomes.getValue(it).res }.let { assertEquals(it.size, it.distinct().size) }

        assertEquals(listOf(R.string.online_metadata_written_note), outcomeNotes(finished(ReviewedTextWriteResult.WRITTEN)))
        assertEquals(
            listOf(R.string.online_metadata_written_note, R.string.online_metadata_library_pending),
            outcomeNotes(finished(ReviewedTextWriteResult.WRITTEN, refreshed = false))
        )
        assertTrue(outcomeNotes(notApplied(OnlineMetadataApplicationProblem.CANCELLED)).isEmpty())
    }
}
