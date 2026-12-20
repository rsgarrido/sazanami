package io.github.rsgarrido.sazanami.ui.lyrics

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsFileRevision
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.lyrics.LyricsDocument
import io.github.rsgarrido.sazanami.lyrics.LyricsSource
import io.github.rsgarrido.sazanami.lyrics.SourcedLyrics
import io.github.rsgarrido.sazanami.lyrics.StaticLyricLine
import io.github.rsgarrido.sazanami.lyrics.toLyricsIdentity
import io.github.rsgarrido.sazanami.online.OnlineLyricsSearchVisibility
import io.github.rsgarrido.sazanami.online.lyrics.LrclibQueryProblem
import io.github.rsgarrido.sazanami.online.lyrics.LrclibSearchQuery
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsCandidate
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsContent
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsDocumentPreparer
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFormat
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatcher
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsProvenance
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsTrack
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsCandidateRef
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsDisplayedSource
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsExistingLyrics
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWriteConfirmation
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWriteProblem
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWriteStatus
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWriteSupport
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWritten
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsOverrideRemoval
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsOverrideRemovalOffer
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsLocalBaseline
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsQuery
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsResult
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSaveConfirmation
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSaveOutcome
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSaveProblem
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSearchParameters
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSearchRequest
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSearchStatus
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSelection
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSessionState
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSessionTarget
import io.github.rsgarrido.sazanami.testing.EnglishComposeTestActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The stateless search interface with synthetic sessions: every candidate is made up here and
 * assessed by the real matcher and preparer. Nothing is sent anywhere; session behavior is covered
 * by OnlineLyricsSearchControllerTest.
 */
class OnlineLyricsSearchScreenTest {
    @get:Rule val compose = createAndroidComposeRule<EnglishComposeTestActivity>()

    private val actions = mutableListOf<String>()
    private val searches = mutableListOf<OnlineLyricsQuery>()
    private val confirmations = mutableListOf<OnlineLyricsSaveConfirmation>()
    private val fileConfirmations = mutableListOf<OnlineLyricsFileWriteConfirmation>()
    private val removalOffers = mutableListOf<OnlineLyricsOverrideRemovalOffer>()
    private val state = mutableStateOf(OnlineLyricsSessionState())
    private val visibility = mutableStateOf(OnlineLyricsSearchVisibility.OPEN)

    private fun text(id: Int) = compose.activity.getString(id)

    // --- Synthetic session ------------------------------------------------------------------------

    private val song = Song(
        id = 1,
        title = "Tide",
        artist = "Sazanami Test Ensemble",
        album = "Shoreline",
        trackNumber = 1,
        duration = 215_000,
        uri = Uri.parse("content://media/external/audio/media/1"),
        filePath = "/Music/01 Tide.flac",
        folderPath = "/Music",
        albumArtUri = null,
        displayName = "01 Tide.flac",
        relativePath = "Music/"
    )
    private val track = OnlineLyricsTrack.from(song)
    private val target = OnlineLyricsSessionTarget(1L, song, song.toLyricsIdentity(), track, OnlineLyricsSearchParameters.from(song))
    private val request = OnlineLyricsSearchRequest(1L, 1L, OnlineLyricsQuery.Search(LrclibSearchQuery.Fields("Tide", "Sazanami Test Ensemble", "Shoreline")))

    private val exact = OnlineLyricsCandidate(
        "synthetic", "synthetic-1", "Tide", "Sazanami Test Ensemble", "Shoreline", 215_400L,
        OnlineLyricsContent.Available(plain = "Synthetic wave\nSynthetic shore", synced = "[00:01.00]Synthetic wave\n[00:04.00]Synthetic shore")
    )
    private val live = OnlineLyricsCandidate(
        "synthetic", "synthetic-3", "Tide (Live)", "Sazanami Test Ensemble", "Live at the Pier", 256_000L,
        OnlineLyricsContent.Available(plain = "Synthetic live line", synced = null)
    )
    private val unsyncedTiming = OnlineLyricsCandidate(
        "synthetic", "synthetic-4", "Tide", "Sazanami Test Ensemble", null, 215_000L,
        OnlineLyricsContent.Available(plain = "Plain synthetic line", synced = "No timestamps at all")
    )

    private fun ref(candidate: OnlineLyricsCandidate) = OnlineLyricsCandidateRef(1L, candidate.providerId, candidate.recordId)

    private fun result(candidate: OnlineLyricsCandidate) = OnlineLyricsResult(ref(candidate), OnlineLyricsMatcher.assess(track, candidate))

    private val results = OnlineLyricsSearchStatus.Results(request, listOf(result(exact), result(live), result(unsyncedTiming)),
        duplicatesRemoved = 0, skippedRecords = 0, truncated = false)

    private fun selection(candidate: OnlineLyricsCandidate, format: OnlineLyricsFormat) = OnlineLyricsSelection(
        id = 7L, ref = ref(candidate), format = format,
        assessment = OnlineLyricsMatcher.assess(track, candidate),
        preparation = OnlineLyricsDocumentPreparer().prepare(candidate, format)
    )

    private val baseline = OnlineLyricsLocalBaseline("epoch", null, null, 0, "embedded", "revision", null)
    private val embedded = OnlineLyricsExistingLyrics.Present(
        SourcedLyrics(LyricsDocument.Unsynced(listOf(StaticLyricLine("Embedded synthetic line"))),
            LyricsSource.Embedded(target.trackKey, "LYRICS")),
        baseline
    )

    // --- Rendering ----------------------------------------------------------------------------------

    private fun show(
        layout: OnlineLyricsSearchLayout = OnlineLyricsSearchLayout.COMPACT,
        width: Int = 400,
        height: Int = 800,
        fontScale: Float = 1f,
        notice: Int? = null,
        canOpenEditor: Boolean = true,
        canSearchCurrentSong: Boolean = true
    ) {
        val content = OnlineLyricsSearchActions(
            onClose = { actions += "close" },
            onSearch = { searches += it },
            onCancelSearch = { actions += "cancel" },
            onSelect = { ref, format -> actions += "select:${ref.recordId}:$format" },
            onBackToResults = { actions += "back" },
            onSave = { actions += "save" },
            onConfirmSave = { confirmations += it },
            onDismissConfirmation = { actions += "dismiss" },
            onReviewCurrent = { actions += "review" },
            onOpenInEditor = if (canOpenEditor) ({ actions += "editor" }) else null,
            onSearchCurrentSong = if (canSearchCurrentSong) ({ actions += "current" }) else null,
            onWriteToFile = { actions += "write" },
            onConfirmFileWrite = { fileConfirmations += it },
            onDismissFileWrite = { actions += "dismissWrite" },
            onRemoveOverride = { removalOffers += it }
        )
        compose.setContent {
            MaterialTheme {
                // Logical window sizes larger than the test device are scaled down, as in SettingsAdaptiveLayoutTest.
                val scale = if (width > 600) 0.25f else LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(scale, fontScale)) {
                    Box(Modifier.requiredSize(width.dp, height.dp)) {
                        OnlineLyricsSearchContent(state.value, visibility.value, layout, "Synthetic", notice, content)
                    }
                }
            }
        }
    }

    private fun inDialog(id: Int) = compose.onNode(hasText(text(id)) and hasAnyAncestor(isDialog()))

    // --- Search -------------------------------------------------------------------------------------

    @Test fun openingShowsTheSongsOwnTagsAndSendsNothing() {
        state.value = OnlineLyricsSessionState(target = target, existing = OnlineLyricsExistingLyrics.Unreadable)
        show(notice = R.string.online_lyrics_search_title)
        compose.onNodeWithTag(OnlineLyricsTitleFieldTag).assertTextContains("Tide")
        compose.onNodeWithTag(OnlineLyricsArtistFieldTag).assertTextContains("Sazanami Test Ensemble")
        compose.onNodeWithTag(OnlineLyricsAlbumFieldTag).assertTextContains("Shoreline")
        compose.onNodeWithTag(OnlineLyricsSyntheticNoticeTag).assertIsDisplayed()
        compose.onNodeWithTag(OnlineLyricsStatusTag).assertTextContains(text(R.string.online_lyrics_idle))
        compose.onNodeWithTag(OnlineLyricsResultsTag).performScrollToNode(hasText(text(R.string.online_lyrics_attribution).format("Synthetic")))
        compose.runOnIdle {
            assertTrue("Nothing is searched until the user asks", searches.isEmpty())
            assertTrue(actions.isEmpty())
        }
    }

    @Test fun searchingSendsTheEditedFieldsOnceAndCanBeCancelled() {
        state.value = OnlineLyricsSessionState(target = target, existing = OnlineLyricsExistingLyrics.Unreadable)
        show()
        compose.onNodeWithTag(OnlineLyricsTitleFieldTag).performTextReplacement("Tide (Remastered)")
        compose.onNodeWithTag(OnlineLyricsAlbumFieldTag).performTextReplacement("")
        compose.onNodeWithText(text(R.string.online_lyrics_search_action)).performClick()
        compose.runOnIdle {
            val query = (searches.single() as OnlineLyricsQuery.Search).query as LrclibSearchQuery.Fields
            assertEquals("Tide (Remastered)", query.trackName)
            assertEquals("Sazanami Test Ensemble", query.artistName)
            assertEquals(null, query.albumName)
            state.value = state.value.copy(search = OnlineLyricsSearchStatus.Searching(request))
        }
        compose.onNodeWithText(text(R.string.online_lyrics_search_action)).assertDoesNotExist()
        compose.onNodeWithTag(OnlineLyricsTitleFieldTag).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.online_lyrics_cancel_search)).performClick()
        compose.runOnIdle {
            assertEquals(listOf("cancel"), actions)
            assertEquals("Searching never sends again", 1, searches.size)
        }
    }

    @Test fun aBlankTitleCannotBeSearched() {
        state.value = OnlineLyricsSessionState(target = target, existing = OnlineLyricsExistingLyrics.Unreadable)
        show()
        compose.onNodeWithTag(OnlineLyricsTitleFieldTag).performTextReplacement("  ")
        compose.onNodeWithText(text(R.string.online_lyrics_search_action)).assertIsNotEnabled()
    }

    @Test fun resultsShowMatchLevelsWithoutPercentagesAndSelectNothingByThemselves() {
        state.value = OnlineLyricsSessionState(target = target, search = results, existing = OnlineLyricsExistingLyrics.Unreadable)
        show()
        compose.onNodeWithTag(OnlineLyricsStatusTag).assertIsDisplayed()
        compose.onNodeWithTag(OnlineLyricsResultsTag).performScrollToNode(hasText(text(R.string.online_lyrics_match_likely)))
        compose.onAllNodesWithText("%", substring = true).assertCountEquals(0)
        compose.onNodeWithTag(OnlineLyricsPreviewTag).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.online_lyrics_edit_search)).performClick()
        compose.onNodeWithTag(OnlineLyricsResultsTag).performScrollToNode(hasText(text(R.string.online_lyrics_broader_search)))
        compose.onNodeWithText(text(R.string.online_lyrics_broader_search)).performClick()
        compose.onNodeWithTag(OnlineLyricsResultsTag).performScrollToNode(hasText("Tide (Live)"))
        compose.onNodeWithText("Tide (Live)").performClick()
        compose.runOnIdle {
            val broader = (searches.single() as OnlineLyricsQuery.Search).query as LrclibSearchQuery.Keywords
            assertEquals("Tide Sazanami Test Ensemble", broader.text)
            assertEquals(listOf("select:synthetic-3:PLAIN"), actions)
        }
    }

    @Test fun failuresAndNoResultsAreExplained() {
        state.value = OnlineLyricsSessionState(target = target, search = OnlineLyricsSearchStatus.NoResults(request, 0, false),
            existing = OnlineLyricsExistingLyrics.Unreadable)
        show()
        compose.onNodeWithTag(OnlineLyricsStatusTag).assertTextContains(text(R.string.online_lyrics_no_results))
        compose.runOnIdle { state.value = state.value.copy(search = OnlineLyricsSearchStatus.NotAuthorized(request)) }
        compose.onNodeWithTag(OnlineLyricsStatusTag).assertTextContains(text(R.string.online_lyrics_not_authorized))
        compose.runOnIdle { state.value = state.value.copy(search = OnlineLyricsSearchStatus.Cancelled(request)) }
        compose.onNodeWithTag(OnlineLyricsStatusTag).assertTextContains(text(R.string.online_lyrics_cancelled))
    }

    // --- Collapsible search form --------------------------------------------------------------------

    private fun editSearch() = compose.onNodeWithText(text(R.string.online_lyrics_edit_search))

    private fun hideSearch() = compose.onNodeWithText(text(R.string.online_lyrics_hide_search))

    @Test fun resultsCollapseTheFormIntoTheSubmittedQueryAndEditingKeepsTheTypedValues() {
        state.value = OnlineLyricsSessionState(target = target, existing = OnlineLyricsExistingLyrics.Unreadable)
        show()
        compose.onNodeWithTag(OnlineLyricsSearchFormTag).assertExists()
        compose.onNodeWithTag(OnlineLyricsTitleFieldTag).performTextReplacement("Tide (Edited)")
        compose.runOnIdle { state.value = state.value.copy(search = results) }

        compose.onNodeWithTag(OnlineLyricsSearchFormTag).assertDoesNotExist()
        compose.onNodeWithTag(OnlineLyricsSearchSummaryTag).assertExists()
        compose.onNodeWithText("Tide \u00b7 Sazanami Test Ensemble \u00b7 Shoreline").assertIsDisplayed()
        editSearch().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
            text(R.string.online_lyrics_search_details_hidden)))
        editSearch().assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Expand))

        editSearch().performClick()
        compose.onNodeWithTag(OnlineLyricsTitleFieldTag).assertTextContains("Tide (Edited)")
        hideSearch().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
            text(R.string.online_lyrics_search_details_shown)))
        hideSearch().assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse))
        hideSearch().performClick()
        compose.onNodeWithTag(OnlineLyricsSearchSummaryTag).assertExists()
        editSearch().performClick()
        compose.onNodeWithTag(OnlineLyricsTitleFieldTag).assertTextContains("Tide (Edited)")
        compose.runOnIdle {
            assertTrue("Collapsing and expanding never searches", searches.isEmpty())
            assertTrue(actions.isEmpty())
        }
    }

    @Test fun unsuccessfulSearchesKeepTheFormOpenForCorrection() {
        state.value = OnlineLyricsSessionState(target = target, search = OnlineLyricsSearchStatus.NoResults(request, 0, false),
            existing = OnlineLyricsExistingLyrics.Unreadable)
        show()
        compose.onNodeWithTag(OnlineLyricsSearchFormTag).assertExists()
        compose.onNodeWithTag(OnlineLyricsSearchSummaryTag).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.online_lyrics_hide_search)).assertDoesNotExist()
        compose.runOnIdle {
            state.value = state.value.copy(search = OnlineLyricsSearchStatus.InvalidRequest(request, LrclibQueryProblem.MISSING_TRACK_NAME))
        }
        compose.onNodeWithTag(OnlineLyricsSearchFormTag).assertExists()
        compose.onNodeWithTag(OnlineLyricsSearchSummaryTag).assertDoesNotExist()
    }

    @Test fun returningFromACompactPreviewKeepsTheQueryAsTheUserLeftIt() {
        state.value = OnlineLyricsSessionState(target = target, search = results, existing = OnlineLyricsExistingLyrics.Unreadable)
        show()
        editSearch().performClick()
        compose.onNodeWithTag(OnlineLyricsArtistFieldTag).performTextReplacement("Edited Ensemble")
        compose.runOnIdle { state.value = state.value.copy(selection = selection(exact, OnlineLyricsFormat.SYNCED)) }
        compose.onNodeWithTag(OnlineLyricsResultsTag).assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(selection = null) }
        compose.onNodeWithTag(OnlineLyricsArtistFieldTag).assertTextContains("Edited Ensemble")
        compose.runOnIdle { assertTrue(searches.isEmpty()) }
    }

    @Test fun expandedLayoutsToggleTheFormWithoutTouchingThePreview() {
        state.value = OnlineLyricsSessionState(target = target, search = results,
            selection = selection(exact, OnlineLyricsFormat.SYNCED), existing = OnlineLyricsExistingLyrics.Unreadable)
        show(layout = OnlineLyricsSearchLayout.EXPANDED, width = 1280, height = 800)
        compose.onNodeWithTag(OnlineLyricsSearchSummaryTag).assertExists()
        compose.onNodeWithTag(OnlineLyricsPreviewTag).assertExists()
        editSearch().performClick()
        compose.onNodeWithTag(OnlineLyricsSearchFormTag).assertExists()
        compose.onNodeWithTag(OnlineLyricsPreviewTag).assertExists()
        hideSearch().performClick()
        compose.onNodeWithTag(OnlineLyricsSearchSummaryTag).assertExists()
        compose.onNodeWithTag(OnlineLyricsPreviewTag).assertExists()
        compose.runOnIdle {
            assertTrue("The selection and preview are untouched", actions.isEmpty())
            assertTrue(searches.isEmpty())
        }
    }

    // --- Preview ------------------------------------------------------------------------------------

    @Test fun compactPreviewShowsTheSelectedFormatAndOffersSavingOnlyExplicitly() {
        state.value = OnlineLyricsSessionState(target = target, search = results,
            selection = selection(exact, OnlineLyricsFormat.SYNCED), existing = OnlineLyricsExistingLyrics.Unreadable)
        show()
        compose.onNodeWithTag(OnlineLyricsResultsTag).assertDoesNotExist()
        compose.onNodeWithTag(OnlineLyricsPreviewLinesTag).assertIsDisplayed()
        compose.onNodeWithText("Synthetic wave").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_lyrics_format_synced)).assertIsSelected()
        compose.onNodeWithText(text(R.string.online_lyrics_existing_unknown)).assertIsDisplayed()
        compose.runOnIdle { assertTrue("Previewing saves nothing", actions.isEmpty()) }

        compose.onNodeWithText(text(R.string.online_lyrics_format_plain)).performClick()
        compose.onNodeWithText(text(R.string.online_lyrics_save_offline)).assertIsEnabled().performClick()
        compose.onNodeWithText(text(R.string.online_lyrics_open_in_editor)).assertIsEnabled().performClick()
        compose.onNodeWithContentDescription(text(R.string.online_lyrics_back_to_results)).performClick()
        compose.runOnIdle {
            assertEquals(listOf("select:synthetic-1:PLAIN", "save", "editor", "back"), actions)
        }
    }

    @Test fun aMalformedSyncedVersionIsExplainedAndNeverReplacedByThePlainOne() {
        state.value = OnlineLyricsSessionState(target = target, search = results,
            selection = selection(unsyncedTiming, OnlineLyricsFormat.SYNCED), existing = OnlineLyricsExistingLyrics.Unreadable)
        show()
        compose.onNodeWithText(text(R.string.online_lyrics_preview_not_synced)).assertIsDisplayed()
        compose.onNodeWithText("Plain synthetic line").assertDoesNotExist()
        compose.onNodeWithText(text(R.string.online_lyrics_save_offline)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.online_lyrics_open_in_editor)).assertIsNotEnabled()
    }

    @Test fun currentLyricsCanBeComparedWithTheirSource() {
        state.value = OnlineLyricsSessionState(target = target, search = results,
            selection = selection(exact, OnlineLyricsFormat.SYNCED), existing = embedded)
        show()
        compose.onNodeWithText("Embedded synthetic line").assertDoesNotExist()
        compose.onNodeWithText(text(R.string.online_lyrics_compare_current)).performClick()
        compose.onNodeWithText("Embedded synthetic line").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_lyrics_current_embedded)).assertIsDisplayed()
        compose.onNodeWithText("Synthetic wave").assertDoesNotExist()
        compose.onNodeWithText(text(R.string.online_lyrics_format_synced)).performClick()
        compose.onNodeWithText("Synthetic wave").assertIsDisplayed()
        compose.runOnIdle { assertTrue("Choosing the shown format again selects nothing new", actions.isEmpty()) }
    }

    @Test fun replacingAsksWithTheConfirmationWordingAndBindsTheAnswer() {
        val selected = selection(exact, OnlineLyricsFormat.SYNCED)
        val confirmation = OnlineLyricsSaveConfirmation(
            id = 3L, sessionId = 1L, selectionId = selected.id,
            provenance = OnlineLyricsProvenance("synthetic", "synthetic-1", OnlineLyricsFormat.SYNCED),
            documentRevision = "revision", existing = embedded, baseline = baseline
        )
        state.value = OnlineLyricsSessionState(target = target, search = results, selection = selected, existing = embedded,
            save = OnlineLyricsSaveOutcome.ConfirmationRequired(confirmation))
        show()
        inDialog(R.string.online_lyrics_replace_title).assertIsDisplayed()
        inDialog(R.string.online_lyrics_replace_detail).assertIsDisplayed()
        inDialog(R.string.online_lyrics_cancel).performClick()
        inDialog(R.string.online_lyrics_replace).performClick()
        compose.runOnIdle {
            assertEquals(listOf("dismiss"), actions)
            assertTrue(confirmations.single() === confirmation)
        }
    }

    @Test fun changedLocalLyricsAreReviewedInsteadOfReplaced() {
        state.value = OnlineLyricsSessionState(target = target, search = results,
            selection = selection(exact, OnlineLyricsFormat.SYNCED), existing = embedded,
            save = OnlineLyricsSaveOutcome.NotSaved(OnlineLyricsSaveProblem.LOCAL_LYRICS_CHANGED))
        show()
        compose.onNodeWithTag(OnlineLyricsSaveStatusTag).assertTextContains(text(R.string.online_lyrics_save_changed))
        compose.onNodeWithText(text(R.string.online_lyrics_review_current)).performClick()
        compose.onNodeWithText("Embedded synthetic line").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf("review"), actions) }
    }

    @Test fun withoutTheEditorOnlySavingIsOffered() {
        state.value = OnlineLyricsSessionState(target = target, search = results,
            selection = selection(exact, OnlineLyricsFormat.SYNCED), existing = OnlineLyricsExistingLyrics.Unreadable)
        show(canOpenEditor = false)
        compose.onNodeWithText(text(R.string.online_lyrics_open_in_editor)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.online_lyrics_save_offline)).assertIsDisplayed()
    }

    // --- Lifecycle ----------------------------------------------------------------------------------

    @Test fun aSongChangeExplainsTheEndedSession() {
        state.value = OnlineLyricsSessionState()
        visibility.value = OnlineLyricsSearchVisibility.SONG_CHANGED
        show()
        compose.onNodeWithText(text(R.string.online_lyrics_song_changed)).assertIsDisplayed()
        compose.onNodeWithTag(OnlineLyricsResultsTag).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.online_lyrics_search_current_song)).performClick()
        compose.onNodeWithContentDescription(text(R.string.online_lyrics_close)).performClick()
        compose.runOnIdle { assertEquals(listOf("current", "close"), actions) }
    }

    // --- Adaptive layouts ---------------------------------------------------------------------------

    @Test fun expandedLayoutsShowResultsAndPreviewSideBySide() {
        state.value = OnlineLyricsSessionState(target = target, search = results, existing = OnlineLyricsExistingLyrics.Unreadable)
        show(layout = OnlineLyricsSearchLayout.EXPANDED, width = 1280, height = 800)
        compose.onNodeWithTag(OnlineLyricsResultsTag).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_lyrics_select_hint)).assertIsDisplayed()
        compose.runOnIdle { state.value = state.value.copy(selection = selection(exact, OnlineLyricsFormat.SYNCED)) }
        compose.onNodeWithTag(OnlineLyricsResultsTag).assertIsDisplayed()
        compose.onNodeWithTag(OnlineLyricsPreviewTag).assertIsDisplayed()
        // Both panes are visible, so there is no separate back step.
        compose.onNodeWithContentDescription(text(R.string.online_lyrics_back_to_results)).assertDoesNotExist()
    }

    @Test fun mediumLayoutsShowOnePaneAtATime() {
        state.value = OnlineLyricsSessionState(target = target, search = results,
            selection = selection(exact, OnlineLyricsFormat.SYNCED), existing = OnlineLyricsExistingLyrics.Unreadable)
        show(layout = OnlineLyricsSearchLayout.MEDIUM, width = 640, height = 900)
        compose.onNodeWithTag(OnlineLyricsResultsTag).assertDoesNotExist()
        compose.onNodeWithTag(OnlineLyricsPreviewTag).assertIsDisplayed()
        compose.onNodeWithContentDescription(text(R.string.online_lyrics_back_to_results)).assertIsDisplayed()
    }

    @Test fun largeTextKeepsEveryActionReachable() {
        state.value = OnlineLyricsSessionState(target = target, existing = OnlineLyricsExistingLyrics.Unreadable)
        show(fontScale = 2f)
        compose.onNodeWithText(text(R.string.online_lyrics_search_action)).performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            state.value = state.value.copy(search = results, selection = selection(exact, OnlineLyricsFormat.SYNCED))
        }
        compose.onNodeWithText(text(R.string.online_lyrics_save_offline)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_lyrics_open_in_editor)).assertIsDisplayed()
        compose.runOnIdle { state.value = state.value.copy(fileWriteSupport = OnlineLyricsFileWriteSupport.SUPPORTED) }
        compose.onNodeWithTag(OnlineLyricsWriteToFileTag).performScrollTo().assertIsDisplayed().assertIsEnabled()
    }

    // --- Writing to the music file ------------------------------------------------------------------

    private fun fileWriteConfirmation(synthetic: Boolean, appManagedShown: Boolean, replacesEmbedded: Boolean) =
        OnlineLyricsFileWriteConfirmation(
            id = 5L, sessionId = 1L, selectionId = 7L, song = song,
            provenance = OnlineLyricsProvenance("synthetic", "synthetic-1", OnlineLyricsFormat.SYNCED),
            documentRevision = "revision", replacesEmbedded = replacesEmbedded, appManagedShown = appManagedShown,
            synthetic = synthetic, revision = EmbeddedLyricsFileRevision(100L, 1L, "lyrics")
        )

    private fun ready(fileWrite: OnlineLyricsFileWriteStatus = OnlineLyricsFileWriteStatus.Idle,
                      support: OnlineLyricsFileWriteSupport = OnlineLyricsFileWriteSupport.SUPPORTED) =
        OnlineLyricsSessionState(target = target, search = results, selection = selection(exact, OnlineLyricsFormat.SYNCED),
            existing = OnlineLyricsExistingLyrics.Unreadable, fileWriteSupport = support, fileWrite = fileWrite)

    @Test fun writingToTheFileIsASeparateSecondaryAction() {
        state.value = ready()
        show()
        compose.onNodeWithText(text(R.string.online_lyrics_save_offline)).assertIsEnabled()
        compose.onNodeWithTag(OnlineLyricsWriteToFileTag).performScrollTo().assertIsEnabled()
            .assertTextContains(text(R.string.online_lyrics_write_to_file)).performClick()
        compose.runOnIdle { assertEquals("Writing only starts a check; nothing else happens", listOf("write"), actions) }
    }

    @Test fun unsupportedFilesExplainWhyTheyCannotBeWritten() {
        state.value = ready(support = OnlineLyricsFileWriteSupport.UNSUPPORTED_FORMAT)
        show()
        compose.onNodeWithTag(OnlineLyricsWriteToFileTag).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.online_lyrics_write_unsupported_format)).performScrollTo().assertIsDisplayed()
    }

    @Test fun aFileInUseIsExplainedAndTheActionCannotBeUsed() {
        state.value = ready(support = OnlineLyricsFileWriteSupport.IN_USE)
        show()
        compose.onNodeWithTag(OnlineLyricsWriteToFileTag).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.online_lyrics_write_in_use)).performScrollTo().assertIsDisplayed()
        // Saving in Sazanami stays available for the loaded song.
        compose.onNodeWithText(text(R.string.online_lyrics_save_offline)).performScrollTo().assertIsEnabled()
        compose.runOnIdle { assertTrue(actions.none { it == "write" }) }
    }

    @Test fun theActionIsOmittedWithoutFileWritingOrAWritableDocument() {
        state.value = ready(support = OnlineLyricsFileWriteSupport.UNAVAILABLE)
        show()
        compose.onNodeWithTag(OnlineLyricsWriteToFileTag).assertDoesNotExist()
        compose.runOnIdle {
            state.value = ready().copy(selection = selection(unsyncedTiming, OnlineLyricsFormat.SYNCED))
        }
        compose.onNodeWithTag(OnlineLyricsWriteToFileTag).assertDoesNotExist()
    }

    @Test fun writingAsksForConfirmationNamingTheSongTheFileAndWhatChanges() {
        val confirmation = fileWriteConfirmation(synthetic = true, appManagedShown = true, replacesEmbedded = true)
        state.value = ready(OnlineLyricsFileWriteStatus.ConfirmationRequired(confirmation))
        show()
        inDialog(R.string.online_lyrics_write_confirm_title).assertIsDisplayed()
        compose.onNode(hasText(compose.activity.getString(R.string.online_lyrics_write_confirm_detail, "Tide", "01 Tide.flac"))
            and hasAnyAncestor(isDialog())).assertExists()
        inDialog(R.string.online_lyrics_write_confirm_replace).assertExists()
        inDialog(R.string.online_lyrics_write_confirm_app_managed).assertExists()
        inDialog(R.string.online_lyrics_write_confirm_synthetic).assertExists()
        // While asking, nothing else can be started.
        compose.onNodeWithTag(OnlineLyricsWriteToFileTag).assertIsNotEnabled()
        inDialog(R.string.online_lyrics_cancel).performClick()
        inDialog(R.string.online_lyrics_write_confirm).performClick()
        compose.runOnIdle {
            assertEquals(listOf("dismissWrite"), actions)
            assertTrue(fileConfirmations.single() === confirmation)
        }
    }

    @Test fun addingLyricsToAFileWithoutThemIsWordedAsAnAddition() {
        state.value = ready(OnlineLyricsFileWriteStatus.ConfirmationRequired(
            fileWriteConfirmation(synthetic = false, appManagedShown = false, replacesEmbedded = false)))
        show()
        inDialog(R.string.online_lyrics_write_confirm_add).assertExists()
        compose.onNode(hasText(text(R.string.online_lyrics_write_confirm_replace))).assertDoesNotExist()
        compose.onNode(hasText(text(R.string.online_lyrics_write_confirm_synthetic))).assertDoesNotExist()
    }

    @Test fun progressBlocksDuplicateActionsAndOutcomesAreAnnounced() {
        state.value = ready(OnlineLyricsFileWriteStatus.Writing)
        show()
        compose.onNodeWithTag(OnlineLyricsFileWriteStatusTag).assertTextContains(text(R.string.online_lyrics_write_writing))
        compose.onNodeWithTag(OnlineLyricsWriteToFileTag).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.online_lyrics_save_offline)).assertIsNotEnabled()

        compose.runOnIdle {
            state.value = ready(OnlineLyricsFileWriteStatus.NotWritten(OnlineLyricsFileWriteProblem.PERMISSION_DENIED))
        }
        compose.onNodeWithTag(OnlineLyricsFileWriteStatusTag).assertTextContains(text(R.string.online_lyrics_write_permission_denied))
        compose.onNodeWithTag(OnlineLyricsWriteToFileTag).performScrollTo().assertIsEnabled()

        compose.runOnIdle { state.value = ready(OnlineLyricsFileWriteStatus.Restored(verificationFailed = true)) }
        compose.onNodeWithTag(OnlineLyricsFileWriteStatusTag).assertTextContains(text(R.string.online_lyrics_write_restored_unverified))
    }

    @Test fun aWriteShadowedByAnOverrideSaysSoAndOffersRemovalSeparately() {
        val offer = OnlineLyricsOverrideRemovalOffer(1L, "override", "revision", "epoch")
        state.value = ready(OnlineLyricsFileWriteStatus.Written(OnlineLyricsFileWritten(
            changed = true, replacedEmbedded = false, displayed = OnlineLyricsDisplayedSource.APP_MANAGED,
            removal = OnlineLyricsOverrideRemoval.Offered(offer))))
        show()
        compose.onNodeWithTag(OnlineLyricsFileWriteStatusTag).assertTextContains(text(R.string.online_lyrics_write_done))
        compose.onNodeWithTag(OnlineLyricsFileWriteStatusTag).assertTextContains(text(R.string.online_lyrics_write_shown_app_managed))
        compose.onNodeWithText(text(R.string.online_lyrics_remove_override)).performScrollTo().performClick()
        inDialog(R.string.online_lyrics_remove_override_detail).assertExists()
        compose.runOnIdle { assertTrue("Removal needs its own approval", removalOffers.isEmpty()) }
        inDialog(R.string.online_lyrics_remove).performClick()
        compose.runOnIdle { assertTrue(removalOffers.single() === offer) }
    }

    @Test fun anExternalFileStillShownIsExplainedAndNothingIsOffered() {
        state.value = ready(OnlineLyricsFileWriteStatus.Written(OnlineLyricsFileWritten(
            changed = true, replacedEmbedded = true, displayed = OnlineLyricsDisplayedSource.EXTERNAL_FILE,
            removal = OnlineLyricsOverrideRemoval.NotApplicable)))
        show()
        compose.onNodeWithTag(OnlineLyricsFileWriteStatusTag).assertTextContains(text(R.string.online_lyrics_write_shown_external))
        compose.onNodeWithText(text(R.string.online_lyrics_remove_override)).assertDoesNotExist()
    }

    @Test fun theWriteActionStaysReachableOnExpandedLayouts() {
        state.value = ready()
        show(layout = OnlineLyricsSearchLayout.EXPANDED, width = 1280, height = 800)
        compose.onNodeWithTag(OnlineLyricsWriteToFileTag).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_lyrics_save_offline)).assertIsDisplayed()
    }
}
