package io.github.rsgarrido.sazanami.ui.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.ArtistPictureAssignment
import io.github.rsgarrido.sazanami.data.artistIdentity
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPictureSearchState
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPictureSearchTarget
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistSearchStatus
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistCandidate
import io.github.rsgarrido.sazanami.testing.EnglishComposeTestActivity
import io.github.rsgarrido.sazanami.ui.lyrics.OnlineLyricsSearchLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class OnlineArtistPictureSearchScreenTest {
    @get:Rule val compose = createAndroidComposeRule<EnglishComposeTestActivity>()

    private fun text(id: Int) = compose.activity.getString(id)

    private val identity = artistIdentity("Synthetic Artist")
    private val target = ArtistPictureSearchTarget(1L, identity, "Synthetic Artist")
    private val first = MusicBrainzId.parse("0b30a7c9-3d47-4f5a-a6c6-5b5c0c0e7b88")!!
    private val second = MusicBrainzId.parse("6a2b6d3e-1f0c-4e9a-9d1b-2c3d4e5f6a7b")!!

    private fun candidate(id: MusicBrainzId, disambiguation: String?) =
        MusicBrainzArtistCandidate(id, "Synthetic Artist", null, disambiguation, "Group", "GB", null, "1990", null, false, 100)

    private val calls = mutableListOf<String>()

    private val actions = OnlineArtistPictureSearchActions(
        onClose = { calls += "close" },
        onSearch = { calls += "search:$it" },
        onCancelSearch = { calls += "cancel" },
        onSelectArtist = { calls += "select:${it.value}" },
        onBackToArtists = { calls += "back" },
        onInspect = { calls += "inspect" },
        onBackToPictures = { calls += "backToPictures" },
        onSave = { calls += "save" },
        onConfirmReplacement = { calls += "confirm" },
        onDismissReplacement = { calls += "dismiss" },
        onOpenLink = { calls += "link" }
    )

    private fun show(state: ArtistPictureSearchState, notice: Int? = null) {
        compose.setContent {
            MaterialTheme {
                OnlineArtistPictureSearchContent(state, OnlineLyricsSearchLayout.COMPACT, notice, actions)
            }
        }
    }

    @Test
    fun theLocalNameIsSuggestedAndNothingIsSearchedUntilAsked() {
        show(ArtistPictureSearchState(target = target))
        compose.onNodeWithTag(OnlineArtistPictureFieldTag).assertIsDisplayed().assertTextContains("Synthetic Artist")
        compose.onNodeWithText(text(R.string.online_artist_picture_idle)).assertIsDisplayed()
        compose.runOnIdle { assertTrue(calls.isEmpty()) }

        compose.onNodeWithText(text(R.string.online_artist_picture_search_action)).performClick()
        compose.runOnIdle { assertEquals(listOf("search:Synthetic Artist"), calls) }
    }

    @Test
    fun resultsAreTextOnlyAndAnArtistIsChosenOnlyByTheUser() {
        val results = ArtistSearchStatus.Results(
            1L,
            listOf(candidate(first, "synthetic test group"), candidate(second, "another synthetic group")),
            truncated = false,
            skippedRecords = 0
        )
        show(ArtistPictureSearchState(target = target, search = results))
        compose.onNodeWithText("synthetic test group").assertIsDisplayed()
        compose.onNodeWithText("another synthetic group").assertIsDisplayed()
        compose.runOnIdle { assertTrue("Nothing is selected for the user", calls.isEmpty()) }

        compose.onNodeWithTag(onlineArtistPictureArtistTag(1)).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("select:${second.value}"), calls) }
    }

    @Test
    fun syntheticResultsAreMarked() {
        show(ArtistPictureSearchState(target = target), notice = R.string.online_artist_pictures_synthetic_notice)
        compose.onNodeWithTag(OnlineArtistPictureSyntheticNoticeTag).assertIsDisplayed()
    }

    @Test
    fun aRevokedSearchSaysSoInsteadOfShowingResults() {
        show(ArtistPictureSearchState(target = target, search = ArtistSearchStatus.NotAuthorized))
        compose.onNodeWithText(text(R.string.online_artist_picture_not_authorized)).assertIsDisplayed()
        compose.onNodeWithTag(onlineArtistPictureArtistTag(0)).assertDoesNotExist()
    }

    // --- Picture info ------------------------------------------------------------------------

    private fun showInfo(assignment: ArtistPictureAssignment?) {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalArtistPictureUi provides ArtistPictureUiEnvironment(
                        assignments = listOfNotNull(assignment).associateBy { it.artistKey }
                    )
                ) {
                    ArtistPictureInfoDialog(identity, onDismiss = { calls += "dismissInfo" })
                }
            }
        }
    }

    @Test
    fun aManualPictureIsDescribedAsChosenFromFiles() {
        showInfo(ArtistPictureAssignment(identity.key, identity.normalizedName, "manual.image", 1L))
        compose.onNodeWithText(text(R.string.artist_picture_info_manual)).assertIsDisplayed()
    }

    @Test
    fun unreadableProvenanceIsStatedAndNeverShownAsManual() {
        showInfo(ArtistPictureAssignment(identity.key, identity.normalizedName, "online.image", 1L, hasUnreadableProvenance = true))
        compose.onNodeWithText(text(R.string.artist_picture_info_unreadable)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.artist_picture_info_manual)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.common_close)).performClick()
        compose.runOnIdle { assertEquals(listOf("dismissInfo"), calls) }
    }
}
