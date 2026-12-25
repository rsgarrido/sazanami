package io.github.rsgarrido.sazanami.ui.tageditor

import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AudioFileBaseline
import io.github.rsgarrido.sazanami.data.AudioFileRevision
import io.github.rsgarrido.sazanami.data.AudioMetadataFormat
import io.github.rsgarrido.sazanami.data.EditableSongTags
import io.github.rsgarrido.sazanami.data.LeadingTag
import io.github.rsgarrido.sazanami.data.ReviewedEmbeddedMetadata
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.ReviewedSongTags
import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.StoredFieldProblem
import io.github.rsgarrido.sazanami.data.StoredMetadataField
import io.github.rsgarrido.sazanami.data.StoredMetadataValue
import io.github.rsgarrido.sazanami.data.StoredValuePlace
import io.github.rsgarrido.sazanami.data.toBatchMetadataTargetId
import io.github.rsgarrido.sazanami.online.OnlineAccessPolicy
import io.github.rsgarrido.sazanami.online.OnlineAuthorizationTicket
import io.github.rsgarrido.sazanami.online.OnlineConsentPersistence
import io.github.rsgarrido.sazanami.online.OnlineConsentRecord
import io.github.rsgarrido.sazanami.online.OnlineDisclosure
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineMetadataSearchHost
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.metadata.MusicBrainzMetadataSource
import io.github.rsgarrido.sazanami.online.metadata.OnlineDurationEvidence
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparer
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFeatureAvailability
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataOrigin
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposal
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadata.OnlineRecordingMatch
import io.github.rsgarrido.sazanami.online.metadata.OnlineReleaseMatch
import io.github.rsgarrido.sazanami.online.metadata.OnlineTrackMatch
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataAcknowledgement
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationOutcome
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationProblem
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationReview
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineLocalTrackStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataComparisonStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataResults
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataSearchState
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataSearchTarget
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineReleaseTracks
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataClosedWrite
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataClosedWrites
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataWorkflowState
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataWriteStatus
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistCredit
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecording
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingCandidate
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingSearchQuery
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRelease
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseGroup
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseLabel
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseTracks
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrack
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackKind
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackMedium
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackOccurrence
import io.github.rsgarrido.sazanami.testing.EnglishComposeTestActivity
import io.github.rsgarrido.sazanami.ui.lyrics.OnlineLyricsSearchLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The online metadata search as shown: every state is given, and nothing is requested or written. */
class OnlineMetadataSearchScreenTest {
    @get:Rule val compose = createAndroidComposeRule<EnglishComposeTestActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun closeScope() = scope.cancel()

    private fun text(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

    private fun id(kind: Int, number: Int) = MusicBrainzId.parse("%08d-0000-4000-8000-%012d".format(kind, number))!!
    private val origin = OnlineMetadataOrigin("synthetic", isSynthetic = true)
    private val song = Song(
        id = 1, title = "Library title", artist = "Library artist", album = "Library album", trackNumber = 1, duration = 200_000L,
        uri = Uri.parse("content://song"), filePath = "/Music/01 Tide.flac", folderPath = "/Music", albumArtUri = null
    )
    private val baseline = AudioFileBaseline(AudioFileRevision(1_000L, 5_000L), metadataDigest = "reviewed")

    private fun stored(vararg texts: String) = StoredMetadataField(texts.map { StoredMetadataValue(it, StoredValuePlace.TAG) })
    private val local = ReviewedEmbeddedMetadata(
        mapOf(
            ReviewedMetadataField.TITLE to StoredMetadataField(
                listOf(
                    StoredMetadataValue("First title", StoredValuePlace.TAG), StoredMetadataValue("Second title", StoredValuePlace.TAG),
                    StoredMetadataValue("Leading title", StoredValuePlace.LEADING_ID3, isReplaced = false)
                )
            ),
            ReviewedMetadataField.ARTIST to stored("Synthetic Artist"),
            ReviewedMetadataField.TRACK_NUMBER to StoredMetadataField(
                listOf(StoredMetadataValue("7", StoredValuePlace.TAG)), StoredFieldProblem.NOT_ALL_READABLE
            )
        ),
        AudioMetadataFormat.FLAC, baseline, null, leadingTag = LeadingTag.READ
    )

    private val credit = MusicBrainzArtistCredit("Synthetic Artist", listOf("Synthetic Artist"))
    private fun recording(number: Int) =
        MusicBrainzRecording(id(1, number), "Synthetic Song", credit, 201_000L, "take $number", null, "1998-10-05")
    private fun recordingMatch(number: Int) =
        OnlineRecordingMatch(MusicBrainzRecordingCandidate(recording(number), emptyList(), 100), OnlineDurationEvidence(200_000L, 201_000L))
    private fun release(number: Int, date: String, vararg secondary: String) = MusicBrainzRelease(
        id = id(2, number), releaseGroupId = null, title = "Synthetic Album", artistCredit = null, date = date, country = "JP",
        status = "Official", disambiguation = "edition $number",
        labels = listOf(MusicBrainzReleaseLabel("Label one", "SYN-1"), MusicBrainzReleaseLabel("Label two", "SYN-2")), barcode = null,
        media = emptyList(), mediaCount = 2, trackCount = null, artwork = null,
        group = MusicBrainzReleaseGroup("Album", secondary.toList(), "1998-10-05")
    )
    private fun medium(position: Int, trackPosition: Int) = MusicBrainzTrackMedium(
        position, null, "CD", 12,
        listOf(
            MusicBrainzTrack(
                id(3, position), MusicBrainzTrackKind.REGULAR, "$trackPosition", trackPosition, "New title", credit, 201_000L, recording(1)
            )
        ),
        listsEveryTrack = true
    )
    private val media = listOf(medium(1, 3), medium(2, 5))
    private val places = media.map { OnlineTrackMatch(MusicBrainzTrackOccurrence(it, it.tracks.single()), OnlineDurationEvidence(200_000L, 201_000L)) }
    private val chosenRelease = release(1, "2018-10")

    private val comparison = OnlineMetadataComparer.compare(
        origin, song.toBatchMetadataTargetId(baseline), local, MusicBrainzReleaseTracks(chosenRelease, media), places.first()
    )

    private fun OnlineMetadataComparison.proposals(field: ReviewedMetadataField) = fields.single { it.field == field }.proposals
    private fun OnlineMetadataComparison.with(field: ReviewedMetadataField): OnlineMetadataComparison =
        withSelection(proposals(field).first(), true)!!

    private fun <T> done(matches: List<T>, next: Int? = null) =
        OnlineMetadataStep.Done(OnlineMetadataResults(matches, if (next == null) matches.size else 9, next, skippedRecords = 0))

    private val ready = OnlineLocalTrackStatus.Ready(local, MusicBrainzRecordingSearchQuery("First title", "Synthetic Artist", null))
    private val target = OnlineMetadataSearchTarget(1L, song.toBatchMetadataTargetId(baseline))
    private val atForm = OnlineMetadataSearchState(origin, target, ready)
    private val atRecordings = atForm.copy(recordings = done(listOf(recordingMatch(1), recordingMatch(2)), next = 2))
    private val atReleases = atRecordings.copy(
        selectedRecording = recordingMatch(1),
        releases = done(listOf(OnlineReleaseMatch(chosenRelease), OnlineReleaseMatch(release(2, "2003", "Compilation"))))
    )
    private val atTracks = atReleases.copy(
        selectedRelease = OnlineReleaseMatch(chosenRelease), tracks = OnlineMetadataStep.Done(OnlineReleaseTracks(places, mayBeIncomplete = false))
    )

    private fun compared(comparison: OnlineMetadataComparison = this.comparison) =
        atTracks.copy(selectedTrack = places.first(), comparison = OnlineMetadataComparisonStatus.Ready(comparison))

    private fun review(comparison: OnlineMetadataComparison) =
        OnlineMetadataApplicationReview(comparison, song, OnlineAuthorizationTicket(OnlineFeature.METADATA, Any(), 1L, 1L))

    private val calls = mutableListOf<String>()
    private val actions = OnlineMetadataSearchActions(
        onClose = { calls += "close" },
        onSearch = { title, artist, album -> calls += "search:$title|$artist|$album" },
        onCancelSearch = { calls += "cancelSearch" },
        onMoreRecordings = { calls += "moreRecordings" },
        onSelectRecording = { calls += "recording:${it.value}" },
        onBackToRecordings = { calls += "toRecordings" },
        onCancelReleases = { calls += "cancelReleases" },
        onMoreReleases = { calls += "moreReleases" },
        onSelectRelease = { calls += "release:${it.value}" },
        onBackToReleases = { calls += "toReleases" },
        onCancelTracks = { calls += "cancelTracks" },
        onSelectTrack = { calls += "track:${it.value}" },
        onBackToTracks = { calls += "toTracks" },
        onSetSelected = { proposal, selected -> calls += "select:${proposal.kind}:$selected" },
        onSelectFields = { calls += "fields:$it" },
        onReview = { calls += "review" },
        onAcknowledge = { _, acknowledgement, accepted -> calls += "accept:$acknowledgement:$accepted" },
        onConfirm = { calls += "confirm" },
        onDismissReview = { calls += "dismiss" },
        onCancelWrite = { calls += "stop" },
        onBackToComparison = { calls += "toComparison" }
    )

    private fun expectCalls(vararg expected: String) = compose.runOnIdle { assertEquals(expected.toList(), calls) }

    private fun show(
        session: OnlineMetadataSearchState,
        write: OnlineMetadataWriteStatus = OnlineMetadataWriteStatus.Idle,
        layout: OnlineLyricsSearchLayout = OnlineLyricsSearchLayout.COMPACT,
        notice: Int? = null,
        fontScale: Float = 1f
    ) = compose.setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            MaterialTheme { OnlineMetadataSearchContent(OnlineMetadataWorkflowState(song, session, write), layout, notice, actions) }
        }
    }

    /** An item of one of the lists, which composes only what is on screen. */
    private fun listed(list: String, item: String): SemanticsNodeInteraction {
        compose.onNodeWithTag(list).performScrollToNode(hasTestTag(item))
        return compose.onNodeWithTag(item)
    }

    private fun detail(item: String) = listed(OnlineMetadataDetailTag, item).performScrollTo()

    private fun assertDetailSays(text: String) {
        compose.onNodeWithTag(OnlineMetadataDetailTag).performScrollToNode(hasText(text, substring = true))
    }

    /** One of several values the file has for a field, which is always shown with its place. */
    private fun oneOfSeveral(value: String) =
        text(R.string.online_metadata_value_in_place, value, text(R.string.online_metadata_place_tag))

    private fun retained(value: String) =
        text(R.string.online_metadata_value_stays, value, text(R.string.online_metadata_place_leading))

    private fun tag(proposal: OnlineMetadataProposal) =
        onlineMetadataProposalTag(proposal, comparison.proposals(proposal.field).indexOf(proposal))

    // --- Search -----------------------------------------------------------------------------------------

    @Test fun theFilesValuesAreSuggestedEditableAndSearchedOnlyWhenAsked() {
        show(atForm)
        compose.onNodeWithTag(OnlineMetadataTitleFieldTag).assertTextContains("First title")
        compose.onNodeWithTag(OnlineMetadataArtistFieldTag).assertTextContains("Synthetic Artist")
        compose.onNodeWithTag(OnlineMetadataTitleFieldTag).performTextReplacement("Edited")
        compose.onNodeWithTag(OnlineMetadataAlbumFieldTag).performTextReplacement("Album")
        expectCalls()
        compose.onNodeWithTag(OnlineMetadataSearchButtonTag).performScrollTo().performClick()
        expectCalls("search:Edited|Synthetic Artist|Album")
    }

    @Test fun editedTextSurvivesRecreationWithoutSearching() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            MaterialTheme {
                OnlineMetadataSearchContent(OnlineMetadataWorkflowState(song, atForm), OnlineLyricsSearchLayout.COMPACT, null, actions)
            }
        }
        compose.onNodeWithTag(OnlineMetadataTitleFieldTag).performTextReplacement("Edited")
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag(OnlineMetadataTitleFieldTag).assertTextContains("Edited")
        expectCalls()
    }

    @Test fun withoutTheFileNothingCanBeSearched() {
        show(OnlineMetadataSearchState(origin, target, OnlineLocalTrackStatus.Unreadable))
        compose.onNodeWithText(text(R.string.online_metadata_local_unreadable)).assertIsDisplayed()
        compose.onNodeWithTag(OnlineMetadataSearchButtonTag).performScrollTo().assertIsNotEnabled()
    }

    @Test fun recordingsAreChosenAndContinuedOnlyByTheUser() {
        show(atRecordings)
        listed(OnlineMetadataRecordingsTag, onlineMetadataRecordingTag(0))
        compose.onNodeWithText("take 1", useUnmergedTree = true).assertExists()
        listed(OnlineMetadataRecordingsTag, OnlineMetadataMoreTag)
        expectCalls()
        compose.onNodeWithTag(OnlineMetadataMoreTag).performClick()
        listed(OnlineMetadataRecordingsTag, onlineMetadataRecordingTag(1)).performClick()
        expectCalls("moreRecordings", "recording:${id(1, 2).value}")
    }

    @Test fun editionsAndCompilationsAreToldApart() {
        show(atReleases)
        detail(onlineMetadataReleaseTag(0))
        compose.onNodeWithText("2018-10 · Japan · Official", useUnmergedTree = true).assertExists()
        detail(onlineMetadataReleaseTag(1)).assertTextContains(text(R.string.online_metadata_variant_compilation), substring = true)
        expectCalls()
        compose.onNodeWithTag(onlineMetadataReleaseTag(1)).performClick()
        expectCalls("release:${id(2, 2).value}")
    }

    @Test fun eachPlaceOfARepeatedRecordingIsItsOwnChoice() {
        show(atTracks)
        detail(onlineMetadataTrackTag(0)).assertTextContains(text(R.string.online_metadata_track_place, 1, 3), substring = true)
        detail(onlineMetadataTrackTag(1)).assertTextContains(text(R.string.online_metadata_track_place, 2, 5), substring = true)
        expectCalls()
        compose.onNodeWithTag(onlineMetadataTrackTag(1)).performClick()
        expectCalls("track:${id(3, 2).value}")
    }

    // --- Comparison ------------------------------------------------------------------------------------------

    @Test fun nothingIsSelectedAndAlternativesAreSeparateChoices() {
        show(compared())
        val dates = comparison.proposals(ReviewedMetadataField.DATE)
        val labels = comparison.proposals(ReviewedMetadataField.PUBLISHER)
        assertEquals(listOf(2, 2), listOf(dates.size, labels.size))
        assertTrue(comparison.selected.isEmpty())
        (dates + labels + comparison.proposals(ReviewedMetadataField.TITLE)).forEach { detail(tag(it)).assertIsOff() }
        detail(tag(dates[1]))
            .assertContentDescriptionContains(text(R.string.online_metadata_kind_original_date), substring = true)
            .performClick()
        expectCalls("select:${dates[1].kind}:true")
        detail(OnlineMetadataReviewButtonTag).assertIsNotEnabled()
    }

    @Test fun whatIsTheSameOrCannotBeStoredCannotBeSelected() {
        show(compared())
        listOf(ReviewedMetadataField.ARTIST, ReviewedMetadataField.TRACK_NUMBER).forEach { field ->
            val proposal = comparison.proposals(field).single()
            assertFalse(proposal.isSelectable)
            detail(tag(proposal)).assertHasNoClickAction()
        }
        assertDetailSays(text(R.string.online_metadata_status_same))
        assertDetailSays(text(R.string.online_metadata_field_unreadable))
    }

    @Test fun severalMissingAndRetainedValuesAreDescribedFromTheFileOnly() =
        assertFileValuesAreDescribed(OnlineLyricsSearchLayout.COMPACT)

    @Test fun sideBySideEveryValueOfTheFileIsStillDescribed() = assertFileValuesAreDescribed(OnlineLyricsSearchLayout.EXPANDED)

    private fun assertFileValuesAreDescribed(layout: OnlineLyricsSearchLayout) {
        show(compared(), layout = layout)
        assertDetailSays(oneOfSeveral("First title"))
        assertDetailSays(oneOfSeveral("Second title"))
        assertDetailSays(text(R.string.online_metadata_several_values))
        assertDetailSays(retained("Leading title"))
        assertDetailSays(text(R.string.online_metadata_leading_tag))
        detail(tag(comparison.proposals(ReviewedMetadataField.ALBUM).single()))
        assertDetailSays(text(R.string.online_metadata_current_none))
        // What the library shows in place of a missing album is not a value of the file.
        compose.onNodeWithText("Library album", substring = true).assertDoesNotExist()
    }

    @Test fun aSelectionThatMayRegroupTheTrackWarnsBeforeTheReview() {
        show(compared(comparison.with(ReviewedMetadataField.ALBUM)))
        assertDetailSays(text(R.string.online_metadata_note_album))
        detail(OnlineMetadataReviewButtonTag).assertIsEnabled().performClick()
        expectCalls("review")
    }

    private fun shortcut(shortcut: OnlineMetadataSelectionShortcut) = detail(onlineMetadataShortcutTag(shortcut))

    private fun changesSelected(count: Int) =
        compose.activity.resources.getQuantityString(R.plurals.online_metadata_selected, count, count)

    @Test fun severalFieldsAreSelectedOnlyWhenAsked() = assertShortcutsAreOffered(OnlineLyricsSearchLayout.COMPACT)

    @Test fun sideBySideSeveralFieldsAreSelectedOnlyWhenAsked() = assertShortcutsAreOffered(OnlineLyricsSearchLayout.EXPANDED)

    @Test fun withLargeTextSeveralFieldsCanBeSelected() = assertShortcutsAreOffered(OnlineLyricsSearchLayout.COMPACT, fontScale = 2f)

    private fun assertShortcutsAreOffered(layout: OnlineLyricsSearchLayout, fontScale: Float = 1f) {
        show(compared(), layout = layout, fontScale = fontScale)
        expectCalls()
        shortcut(OnlineMetadataSelectionShortcut.NONE).assertIsNotEnabled()
        listOf(OnlineMetadataSelectionShortcut.ALL_AVAILABLE, OnlineMetadataSelectionShortcut.MISSING).forEach {
            shortcut(it).assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()
        }
        expectCalls("fields:ALL_AVAILABLE", "fields:MISSING")
        assertDetailSays(text(R.string.online_metadata_select_left_to_user))
    }

    @Test fun whatWasSelectedAtOnceIsShownCountedAndCanBeCleared() {
        val all = comparison.withShortcut(OnlineMetadataSelectionShortcut.ALL_AVAILABLE)!!
        val shown = mutableStateOf(comparison)
        compose.setContent {
            MaterialTheme {
                OnlineMetadataSearchContent(
                    OnlineMetadataWorkflowState(song, compared(shown.value)), OnlineLyricsSearchLayout.COMPACT, null, actions
                )
            }
        }
        val announced = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        detail(OnlineMetadataSelectedCountTag).assert(announced).assertTextEquals(changesSelected(0))
        compose.runOnIdle { shown.value = all }
        detail(OnlineMetadataSelectedCountTag).assertTextEquals(changesSelected(all.selected.size))
        shortcut(OnlineMetadataSelectionShortcut.ALL_AVAILABLE).assertIsNotEnabled()
        shortcut(OnlineMetadataSelectionShortcut.NONE).assertIsEnabled().performClick()
        expectCalls("fields:NONE")
        detail(tag(comparison.proposals(ReviewedMetadataField.TITLE).single())).assertIsOn()
        (comparison.proposals(ReviewedMetadataField.DATE) + comparison.proposals(ReviewedMetadataField.PUBLISHER)).forEach {
            detail(tag(it)).assertIsOff()
        }
        // The track number cannot be read in full, so its total is not filled in beside it either.
        detail(tag(comparison.proposals(ReviewedMetadataField.TRACK_TOTAL).single())).assertIsOff()
    }

    @Test fun nothingCanBeSelectedAtOnceWhileADecisionIsMade() {
        val review = review(comparison.with(ReviewedMetadataField.TITLE))
        show(compared(review.comparison), OnlineMetadataWriteStatus.Confirming(review))
        OnlineMetadataSelectionShortcut.entries.forEach { shortcut(it).assertIsNotEnabled() }
    }

    // --- Layouts ----------------------------------------------------------------------------------------------

    @Test fun sideBySideTheSyntheticNoticeIsShownOnce() {
        show(compared(), layout = OnlineLyricsSearchLayout.EXPANDED, notice = R.string.online_metadata_synthetic_notice)
        compose.onNodeWithTag(OnlineMetadataTitleFieldTag).assertIsDisplayed()
        compose.onNodeWithTag(OnlineMetadataDetailTag).assertIsDisplayed()
        compose.onAllNodesWithTag(OnlineMetadataSyntheticNoticeTag).assertCountEquals(1)
    }

    @Test fun aloneOnScreenTheComparisonKeepsTheSyntheticNotice() {
        show(compared(), notice = R.string.online_metadata_synthetic_notice)
        compose.onNodeWithTag(OnlineMetadataTitleFieldTag).assertDoesNotExist()
        compose.onNodeWithTag(OnlineMetadataSyntheticNoticeTag).assertIsDisplayed()
    }

    @Test fun largeTextKeepsEveryActionReachable() {
        show(compared(comparison.with(ReviewedMetadataField.TITLE)), fontScale = 2f)
        detail(OnlineMetadataReviewButtonTag).assertIsDisplayed().performClick()
        compose.onNodeWithTag(OnlineMetadataDetailTag).performScrollToNode(hasText(text(R.string.online_metadata_back_to_tracks)))
        compose.onNodeWithText(text(R.string.online_metadata_back_to_tracks)).performClick()
        expectCalls("review", "toTracks")
    }

    @Test fun systemBackReturnsOneStepAndNeverLeavesAWrite() {
        val write = mutableStateOf<OnlineMetadataWriteStatus>(OnlineMetadataWriteStatus.Idle)
        compose.setContent {
            MaterialTheme { OnlineMetadataSearchDialog(OnlineMetadataWorkflowState(song, compared(), write.value), null, actions) }
        }
        compose.onNodeWithTag(OnlineMetadataSearchTag).assertIsDisplayed()
        Espresso.pressBack()
        expectCalls("toTracks")
        compose.runOnIdle { write.value = OnlineMetadataWriteStatus.Writing(review(comparison.with(ReviewedMetadataField.TITLE))) }
        compose.onNodeWithTag(OnlineMetadataCloseTag).assertIsNotEnabled()
        Espresso.pressBack()
        expectCalls("toTracks")
    }

    // --- Review and outcome -------------------------------------------------------------------------------------

    private fun showReview(accepted: (OnlineMetadataApplicationReview) -> Set<OnlineMetadataAcknowledgement>): OnlineMetadataApplicationReview {
        val selected = comparison.with(ReviewedMetadataField.TITLE).with(ReviewedMetadataField.ALBUM)
        val review = review(selected)
        val confirming = OnlineMetadataWriteStatus.Confirming(review, accepted(review))
        compose.setContent {
            MaterialTheme {
                OnlineMetadataReviewDialog(
                    OnlineMetadataWorkflowState(song, compared(selected), confirming), confirming,
                    R.string.online_metadata_synthetic_notice, actions
                )
            }
        }
        return review
    }

    @Test fun theReviewNamesTheFileTheReleaseAndEveryValue() {
        showReview { emptySet() }
        compose.onNodeWithTag(OnlineMetadataSyntheticNoticeTag).assertExists()
        listOf(
            text(R.string.online_metadata_review_file, "/Music/01 Tide.flac"),
            text(R.string.online_metadata_review_release), "Synthetic Album", "2018-10 · Japan · Official",
            text(R.string.online_metadata_track_place, 1, 3) + " · CD",
            text(R.string.online_metadata_review_body),
            text(R.string.online_metadata_review_now, oneOfSeveral("First title")),
            text(R.string.online_metadata_review_now, oneOfSeveral("Second title")),
            text(R.string.online_metadata_review_new, "New title"), text(R.string.online_metadata_review_several),
            retained("Leading title"),
            text(R.string.online_metadata_review_now, text(R.string.online_metadata_current_none)),
            text(R.string.online_metadata_review_new, "Synthetic Album"), text(R.string.online_metadata_leading_tag),
            text(R.string.online_metadata_note_album)
        ).forEach { compose.onNodeWithText(it, useUnmergedTree = true).performScrollTo().assertIsDisplayed() }
    }

    @Test fun everyPointIsAcceptedOnItsOwnBeforeWriting() {
        val synthetic = OnlineMetadataAcknowledgement.WRITES_SYNTHETIC_DATA
        val review = showReview { it.required - synthetic }
        assertEquals(OnlineMetadataAcknowledgement.entries.toSet(), review.required)
        compose.onNodeWithTag(onlineMetadataAcceptTag(OnlineMetadataAcknowledgement.REGROUPS_TRACK)).performScrollTo().assertIsOn()
        compose.onNodeWithTag(OnlineMetadataConfirmTag).assertIsNotEnabled()
        compose.onNodeWithTag(onlineMetadataAcceptTag(synthetic)).performScrollTo().assertIsOff().performClick()
        expectCalls("accept:$synthetic:true")
    }

    @Test fun onceEverythingIsAcceptedTheWriteCanBeConfirmed() {
        showReview { it.required }
        compose.onNodeWithTag(OnlineMetadataConfirmTag).assertIsEnabled().performClick()
        expectCalls("confirm")
    }

    @Test fun aWriteCanBeStoppedAndItsOutcomeIsShown() {
        val review = review(comparison.with(ReviewedMetadataField.TITLE))
        val write = mutableStateOf<OnlineMetadataWriteStatus>(OnlineMetadataWriteStatus.AwaitingAccess(review, "request", 1L))
        compose.setContent {
            MaterialTheme {
                OnlineMetadataSearchContent(
                    OnlineMetadataWorkflowState(song, compared(), write.value), OnlineLyricsSearchLayout.COMPACT, null, actions
                )
            }
        }
        compose.onNodeWithText(text(R.string.online_metadata_awaiting_access)).assertIsDisplayed()
        compose.onNodeWithTag(OnlineMetadataStopTag).performClick()
        compose.runOnIdle { write.value = OnlineMetadataWriteStatus.Writing(review, stopping = true) }
        compose.onNodeWithTag(OnlineMetadataStopTag).assertIsNotEnabled()
        compose.runOnIdle {
            write.value = OnlineMetadataWriteStatus.Ended(
                review, OnlineMetadataApplicationOutcome.NotApplied(OnlineMetadataApplicationProblem.PERMISSION_DECLINED)
            )
        }
        compose.onNodeWithText(text(R.string.online_metadata_problem_declined)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_metadata_back_to_comparison)).performClick()
        compose.runOnIdle {
            write.value = OnlineMetadataWriteStatus.Ended(
                review, OnlineMetadataApplicationOutcome.Finished(ReviewedTextWriteResult.WRITTEN, libraryRefreshed = true)
            )
        }
        compose.onNodeWithText(text(R.string.online_metadata_written)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_metadata_back_to_comparison)).assertDoesNotExist()
        expectCalls("stop", "toComparison")
    }

    @Test fun anOutcomeIsToldWithoutTheSearchItCameFrom() {
        val closed = OnlineMetadataClosedWrite(
            "Library title", isSynthetic = true,
            OnlineMetadataApplicationOutcome.Finished(ReviewedTextWriteResult.WRITTEN, libraryRefreshed = true)
        )
        compose.setContent { MaterialTheme { ClosedOnlineMetadataWriteDialog(closed) { calls += "seen" } } }
        compose.onNodeWithText(text(R.string.online_metadata_review_song, "Library title")).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_metadata_written)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_metadata_closed_synthetic)).assertExists()
        compose.onNodeWithTag(ClosedOnlineMetadataWriteDoneTag).performClick()
        expectCalls("seen")
    }

    // --- Entry point ----------------------------------------------------------------------------------------------

    private class MemoryConsent(initial: OnlineConsentRecord) : OnlineConsentPersistence {
        private val stored = MutableStateFlow(initial)
        override val records = stored
        override suspend fun update(transform: (OnlineConsentRecord) -> OnlineConsentRecord): OnlineConsentRecord =
            transform(stored.value).let { it.copy(revision = stored.value.revision + 1) }.also { stored.value = it }
        override suspend fun reset(): OnlineConsentRecord = OnlineConsentRecord(revision = stored.value.revision + 1).also { stored.value = it }
    }

    private fun policy(metadata: Boolean): OnlineAccessPolicy {
        val record = OnlineConsentRecord(
            masterEnabled = true, enabledFeatures = if (metadata) setOf(OnlineFeature.METADATA) else emptySet(),
            acknowledgedDisclosureVersion = OnlineDisclosure.CURRENT_VERSION, revision = 1L,
            acknowledgedFeatureDisclosures = mapOf(OnlineFeature.METADATA to OnlineFeature.METADATA.disclosureVersion)
        )
        return OnlineAccessPolicy(MemoryConsent(record), scope).also { runBlocking { withTimeout(5_000) { it.awaitLoadAttempt() } } }
    }

    private val editor = SongTagEditorController(
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        read = { ReviewedSongTags(EditableSongTags("First title", "Artist", "Album", "1", "2001"), baseline) to null },
        write = { _, _, _, _ -> error("Nothing is saved") },
        publish = { _, _, _ -> },
        asksForAccess = false,
        ioDispatcher = Dispatchers.Main.immediate
    )

    /** Any session would be an error: these tests never get past the entry point. */
    private fun showEntry(availability: OnlineMetadataFeatureAvailability, access: OnlineAccessPolicy?) {
        val host = OnlineMetadataSearchHost(
            availability = availability,
            policy = { access ?: error("The policy is never needed") },
            createWorkflow = { error("No search is opened") },
            library = { emptyList() },
            libraryChanges = flowOf(Unit),
            hasUnsavedEdits = { editor.state?.hasUnsavedChanges == true },
            closedWrites = OnlineMetadataClosedWrites(),
            scope = scope
        )
        compose.runOnUiThread { editor.open(song) }
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalOnlineMetadataSearch provides host) { OnlineMetadataSearchEntry(editor, enabled = true) }
            }
        }
    }

    private val available = OnlineMetadataFeatureAvailability.Available(MusicBrainzMetadataSource)

    private fun awaitEntry(count: Int) =
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(OnlineMetadataEntryTag).fetchSemanticsNodes().size == count }

    @Test fun nothingIsOfferedWhereTheFeatureIsUnavailable() {
        showEntry(OnlineMetadataFeatureAvailability.decide(false, null), access = null)
        compose.onNodeWithTag(OnlineMetadataEntryTag).assertDoesNotExist()
    }

    @Test fun nothingIsOfferedUntilMetadataIsAuthorizedOrOnceItNoLongerIs() {
        val access = policy(metadata = false)
        showEntry(available, access)
        compose.onNodeWithTag(OnlineMetadataEntryTag).assertDoesNotExist()
        runBlocking { access.setFeatureEnabled(OnlineFeature.METADATA, true) }
        awaitEntry(1)
        runBlocking { access.setFeatureEnabled(OnlineFeature.METADATA, false) }
        awaitEntry(0)
    }

    @Test fun unsavedChangesAreKeptUnlessTheUserDiscardsThem() {
        showEntry(available, policy(metadata = true))
        awaitEntry(1)
        compose.runOnIdle { editor.edit(editor.state!!.draft!!.copy(title = "Edited")) }
        compose.onNodeWithTag(OnlineMetadataEntryTag).performClick()
        compose.onNodeWithTag(OnlineMetadataUnsavedTag).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.metadata_keep_editing)).performClick()
        compose.runOnIdle { assertEquals("Edited", editor.state!!.draft!!.title) }

        compose.onNodeWithTag(OnlineMetadataEntryTag).performClick()
        compose.onNodeWithTag(OnlineMetadataUnsavedDiscardTag).performClick()
        compose.runOnIdle { assertEquals("First title", editor.state!!.draft!!.title) }
        // The library of this test has no such song, which is said and opens nothing.
        compose.onNodeWithText(text(R.string.online_metadata_open_failed)).assertExists()
    }
}
