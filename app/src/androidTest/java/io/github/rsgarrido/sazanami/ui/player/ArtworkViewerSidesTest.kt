package io.github.rsgarrido.sazanami.ui.player

import android.net.Uri
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.Song
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The shared artwork viewer's Front/Back selection: explicit, always offered when the opener
 * provides a back side (even when the album has none), and absent otherwise, so the Now Playing
 * viewer without back artwork is unchanged.
 */
class ArtworkViewerSidesTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private val visible = mutableStateOf(true)
    private val shownUris = mutableListOf<Uri>()
    private var dismissals = 0

    private val frontUri = Uri.parse("content://test/front")
    private val backUri = Uri.parse("content://test/back")

    private fun string(id: Int, vararg args: Any) = composeRule.activity.getString(id, *args)

    private fun viewer(
        front: ArtworkViewerSideContent = ArtworkViewerSideContent.Available(frontUri),
        back: ArtworkViewerSideContent?,
        initialSide: AlbumArtworkSide = AlbumArtworkSide.FRONT
    ) {
        val opening = Any()
        composeRule.setContent {
            MaterialTheme {
                if (visible.value) ArtworkViewerDialog(
                    opening = opening,
                    front = front,
                    back = back,
                    frontDescription = "Front of Album",
                    backDescription = "Back of Album",
                    onDismiss = { dismissals++; visible.value = false },
                    initialSide = initialSide,
                    motionPolicy = ArtworkViewerMotionPolicy(animationsEnabled = false, touchExploration = false),
                    imageContent = { model, modifier, description, onStatus ->
                        Box(modifier.background(Color.Blue).semantics { contentDescription = description })
                        // One entry per distinct image request handed to the image composable:
                        // exactly what the production image (Coil's AsyncImage) executes as a
                        // load. Recomposition does not re-run it; a new request does.
                        DisposableEffect(model) {
                            (model.data as? Uri)?.let { shownUris += it }
                            onDispose { }
                        }
                        SideEffect { onStatus(ArtworkViewerLoadStatus.READY) }
                    }
                )
            }
        }
    }

    @Test fun withoutABackSideThereIsNoSelectorAndTheFrontShowsAsBefore() {
        viewer(back = null)
        composeRule.onNodeWithTag(ArtworkViewerSideSelectorTag).assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Front of Album").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(listOf(frontUri), shownUris) }
    }

    @Test fun aMissingBackCoverCanStillBeChosenAndSaysSo() {
        viewer(back = ArtworkViewerSideContent.Missing)
        composeRule.onNodeWithTag(artworkViewerSideTag(AlbumArtworkSide.FRONT)).assertIsSelected()
        composeRule.onNodeWithTag(artworkViewerSideTag(AlbumArtworkSide.BACK)).assertIsNotSelected().performClick()

        composeRule.onNodeWithTag(artworkViewerSideTag(AlbumArtworkSide.BACK)).assertIsSelected()
        composeRule.onNodeWithText(string(R.string.artwork_viewer_no_back_cover)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Front of Album").assertDoesNotExist()

        composeRule.onNodeWithTag(artworkViewerSideTag(AlbumArtworkSide.FRONT)).performClick()
        composeRule.onNodeWithContentDescription("Front of Album").assertIsDisplayed()
        composeRule.onNodeWithTag(ArtworkViewerMissingTag).assertDoesNotExist()
    }

    @Test fun eachSideShowsItsOwnImageAndDescriptionAndSwitchingNeverLoadsAgain() {
        viewer(back = ArtworkViewerSideContent.Available(backUri))
        composeRule.onNodeWithContentDescription("Front of Album").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Back of Album").assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.artwork_viewer_side_back)).performClick()
        composeRule.onNodeWithContentDescription("Back of Album").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Front of Album").assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.artwork_viewer_side_front)).performClick()
        composeRule.onNodeWithContentDescription("Front of Album").assertIsDisplayed()
        // Each side is requested once per opening, whichever side is shown or how often it changes.
        composeRule.runOnIdle { assertEquals(listOf(frontUri, backUri), shownUris) }
    }

    @Test fun aChangedArtworkUriIsRequestedOnceAndTheOtherSideIsNot() {
        val front = mutableStateOf<ArtworkViewerSideContent>(ArtworkViewerSideContent.Available(frontUri))
        val opening = Any()
        composeRule.setContent {
            MaterialTheme {
                ArtworkViewerDialog(
                    opening = opening,
                    front = front.value,
                    back = ArtworkViewerSideContent.Available(backUri),
                    frontDescription = "Front of Album",
                    backDescription = "Back of Album",
                    onDismiss = {},
                    motionPolicy = ArtworkViewerMotionPolicy(animationsEnabled = false, touchExploration = false),
                    imageContent = { model, modifier, description, onStatus ->
                        Box(modifier.semantics { contentDescription = description })
                        DisposableEffect(model) {
                            (model.data as? Uri)?.let { shownUris += it }
                            onDispose { }
                        }
                        SideEffect { onStatus(ArtworkViewerLoadStatus.READY) }
                    }
                )
            }
        }
        composeRule.runOnIdle { assertEquals(listOf(frontUri, backUri), shownUris) }
        // As when the album's resolved front replaces the one the page showed.
        val resolvedFront = Uri.parse("content://test/resolved-front")
        composeRule.runOnIdle { front.value = ArtworkViewerSideContent.Available(resolvedFront) }
        composeRule.onNodeWithContentDescription("Front of Album").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(listOf(frontUri, backUri, resolvedFront), shownUris) }
    }

    @Test fun aBackCoverStillBeingResolvedShowsProgress() {
        viewer(back = ArtworkViewerSideContent.Loading, initialSide = AlbumArtworkSide.BACK)
        composeRule.onNodeWithTag(artworkViewerSideTag(AlbumArtworkSide.BACK)).assertIsSelected()
        composeRule.onNodeWithContentDescription(string(R.string.player_artwork_loading)).assertIsDisplayed()
    }

    @Test fun anAlbumWithOnlyABackCoverOpensOnAMissingFront() {
        viewer(front = ArtworkViewerSideContent.Missing, back = ArtworkViewerSideContent.Available(backUri))
        composeRule.onNodeWithText(string(R.string.artwork_viewer_no_front_cover)).assertIsDisplayed()
        composeRule.onNodeWithTag(artworkViewerSideTag(AlbumArtworkSide.BACK)).performClick()
        composeRule.onNodeWithContentDescription("Back of Album").assertIsDisplayed()
    }

    @Test fun systemBackClosesTheViewerWhicheverSideIsShown() {
        viewer(back = ArtworkViewerSideContent.Missing)
        composeRule.onNodeWithTag(artworkViewerSideTag(AlbumArtworkSide.BACK)).performClick()
        composeRule.waitForIdle()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        composeRule.waitUntil(5_000) { !visible.value }
        composeRule.onNodeWithTag(ArtworkViewerDialogTag).assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(1, dismissals) }
    }

    @Test fun theNowPlayingViewerOffersTheAlbumsBackCoverWhenGivenOne() {
        val song = Song(1, "Song 1", "Artist", "Album", 1, 120_000, Uri.parse("content://test/song"),
            "/music/1.flac", "/music", frontUri)
        val request = NowPlayingArtworkViewerRequest(song, frontUri)
        composeRule.setContent {
            MaterialTheme {
                NowPlayingArtworkViewerDialog(request, onDismiss = {},
                    motionPolicy = ArtworkViewerMotionPolicy(false, false),
                    imageContent = { _, modifier, description, onStatus ->
                        Box(modifier.semantics { contentDescription = description })
                        SideEffect { onStatus(ArtworkViewerLoadStatus.READY) }
                    },
                    back = ArtworkViewerSideContent.Available(backUri))
            }
        }
        composeRule.onNodeWithContentDescription(string(R.string.player_album_art_for, "Song 1")).assertIsDisplayed()
        composeRule.onNodeWithTag(artworkViewerSideTag(AlbumArtworkSide.BACK)).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.artwork_viewer_back_cover_for, "Song 1")).assertIsDisplayed()
    }
}
