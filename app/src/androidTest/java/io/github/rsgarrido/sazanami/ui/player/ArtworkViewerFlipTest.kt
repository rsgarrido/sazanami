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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.platform.app.InstrumentationRegistry
import coil.request.ImageRequest
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Turning the shared artwork viewer over like an album sleeve: committed gestures settle flat on
 * the other side in both directions, anything less settles back, the side drawn is always the one
 * facing the viewer (never a mirrored back), and nothing is loaded again during a gesture.
 *
 * Gestures use injected event times, so velocities are deterministic: a single large move is a
 * fling, and many small moves spaced 100 ms apart are a slow drag.
 */
class ArtworkViewerFlipTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private val visible = mutableStateOf(true)
    private val flip = ArtworkViewerFlipState()
    private val loads = mutableListOf<Uri>()
    private val models = mutableMapOf<Uri, MutableSet<ImageRequest>>()
    private val sides = mutableListOf<AlbumArtworkSide>()
    private var dismissals = 0

    private val frontUri = Uri.parse("content://test/front")
    private val backUri = Uri.parse("content://test/back")

    private fun string(id: Int) = composeRule.activity.getString(id)

    private fun viewer(
        back: ArtworkViewerSideContent = ArtworkViewerSideContent.Available(backUri),
        initialSide: AlbumArtworkSide = AlbumArtworkSide.FRONT,
        motion: ArtworkViewerMotionPolicy = ArtworkViewerMotionPolicy(animationsEnabled = true, touchExploration = false),
        status: (Uri) -> ArtworkViewerLoadStatus = { ArtworkViewerLoadStatus.READY }
    ) {
        val opening = Any()
        composeRule.setContent {
            MaterialTheme {
                if (visible.value) ArtworkViewerDialog(
                    opening = opening,
                    front = ArtworkViewerSideContent.Available(frontUri),
                    back = back,
                    frontDescription = "Front of Album",
                    backDescription = "Back of Album",
                    onDismiss = { dismissals++; visible.value = false },
                    initialSide = initialSide,
                    motionPolicy = motion,
                    flipState = flip,
                    onSideChange = { sides += it },
                    imageContent = { model, modifier, description, onStatus ->
                        val uri = model.data as Uri
                        Box(modifier.background(Color.Blue).semantics { contentDescription = description })
                        DisposableEffect(model) {
                            loads += uri
                            onDispose { }
                        }
                        SideEffect {
                            models.getOrPut(uri) { mutableSetOf() } += model
                            onStatus(status(uri))
                        }
                    }
                )
            }
        }
    }

    private fun drag(block: TouchInjectionScope.() -> Unit) =
        composeRule.onNodeWithTag(ArtworkViewerInputTag).performTouchInput(block)

    /** A slow drag by [fraction] of the frame's width: below fling speed whatever its length. */
    private fun TouchInjectionScope.slowly(fraction: Float) {
        val steps = 30
        repeat(steps) { moveBy(Offset(width * fraction / steps, 0f), delayMillis = 100) }
    }

    /** A fast drag by [fraction] of the width, in several moves so its velocity can be measured. */
    private fun TouchInjectionScope.quickly(fraction: Float) {
        val steps = 6
        repeat(steps) { moveBy(Offset(width * fraction / steps, 0f), delayMillis = 8) }
    }

    private fun assertShows(side: AlbumArtworkSide) {
        val (shown, hidden) = if (side == AlbumArtworkSide.FRONT) "Front of Album" to "Back of Album" else "Back of Album" to "Front of Album"
        composeRule.onNodeWithContentDescription(shown).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(hidden).assertDoesNotExist()
    }

    private fun assertSettledOn(side: AlbumArtworkSide) {
        composeRule.onNodeWithTag(artworkViewerSideTag(side)).assertIsSelected()
        assertShows(side)
        composeRule.runOnIdle {
            assertFalse(flip.dragging)
            assertEquals("Settled flat", 0f, flip.rotation, 0f)
        }
    }

    @Test fun aCommittedDragTurnsFrontToBackAndTheOtherWayBack() {
        viewer()
        drag { down(center); slowly(0.75f); up() }
        assertSettledOn(AlbumArtworkSide.BACK)
        drag { down(center); slowly(-0.75f); up() }
        assertSettledOn(AlbumArtworkSide.FRONT)
        composeRule.runOnIdle { assertEquals(listOf(AlbumArtworkSide.BACK, AlbumArtworkSide.FRONT), sides) }
    }

    @Test fun bothDirectionsWorkFromEitherSide() {
        viewer(initialSide = AlbumArtworkSide.BACK)
        assertSettledOn(AlbumArtworkSide.BACK)
        drag { down(center); slowly(-0.75f); up() }
        assertSettledOn(AlbumArtworkSide.FRONT)
        drag { down(center); slowly(-0.75f); up() }
        assertSettledOn(AlbumArtworkSide.BACK)
    }

    @Test fun aFlingOnwardCompletesAFlipThatHasStarted() {
        viewer()
        drag { down(center); quickly(0.3f); up() }
        assertSettledOn(AlbumArtworkSide.BACK)
    }

    @Test fun anIncompleteDragSettlesBackOnTheCurrentSide() {
        viewer()
        drag { down(center); slowly(0.35f); up() }
        assertSettledOn(AlbumArtworkSide.FRONT)
        // Turned past edge-on, then flung back: abandoned as well.
        drag { down(center); slowly(0.7f); quickly(-0.2f); up() }
        assertSettledOn(AlbumArtworkSide.FRONT)
        composeRule.runOnIdle { assertTrue(sides.isEmpty()) }
    }

    @Test fun aCancelledGestureReturnsToTheCurrentSideEvenPastEdgeOn() {
        viewer()
        drag { down(center); slowly(0.8f); cancel() }
        assertSettledOn(AlbumArtworkSide.FRONT)
        composeRule.runOnIdle { assertTrue(sides.isEmpty()) }
    }

    @Test fun pastEdgeOnTheOtherSideFacesTheViewerUnmirrored() {
        viewer()
        drag { down(center); slowly(0.75f) }
        composeRule.runOnIdle {
            assertTrue(flip.dragging)
            assertTrue("Turned past edge-on: ${flip.rotation}", flip.rotation > ArtworkViewerFlipEdgeOn)
            val face = artworkViewerFace(flip.rotation)
            assertTrue(face.showsOtherSide)
            assertTrue("Drawn within ±90°, never from behind", kotlin.math.abs(face.rotationY) <= ArtworkViewerFlipEdgeOn)
        }
        // The back is what faces the viewer, while the selection is still the front until settled.
        assertShows(AlbumArtworkSide.BACK)
        composeRule.onNodeWithTag(artworkViewerSideTag(AlbumArtworkSide.FRONT)).assertIsSelected()
        drag { up() }
        assertSettledOn(AlbumArtworkSide.BACK)
    }

    @Test fun gesturesNeverLoadArtworkAgain() {
        viewer()
        repeat(3) {
            drag { down(center); slowly(0.75f); up() }
            drag { down(center); slowly(0.6f); quickly(-0.5f); up() }
        }
        composeRule.runOnIdle {
            assertEquals("Each side requested once per opening", listOf(frontUri, backUri), loads)
            assertEquals(1, models.getValue(frontUri).size)
            assertEquals(1, models.getValue(backUri).size)
        }
    }

    @Test fun aMissingBackIsSaidSoAndNeverShownAsAnImage() {
        viewer(back = ArtworkViewerSideContent.Missing)
        drag { down(center); slowly(0.75f); up() }
        composeRule.onNodeWithTag(artworkViewerSideTag(AlbumArtworkSide.BACK)).assertIsSelected()
        composeRule.onNodeWithText(string(R.string.artwork_viewer_no_back_cover)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Back of Album").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Front of Album").assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(listOf(frontUri), loads) }
        // And it can be turned back from.
        drag { down(center); slowly(-0.75f); up() }
        assertSettledOn(AlbumArtworkSide.FRONT)
    }

    @Test fun aBackStillLoadingOrUnreadableIsSaidSoOnlyWhenShown() {
        viewer(back = ArtworkViewerSideContent.Loading)
        composeRule.onNodeWithContentDescription(string(R.string.player_artwork_loading)).assertDoesNotExist()
        drag { down(center); slowly(0.75f); up() }
        composeRule.onNodeWithTag(artworkViewerSideTag(AlbumArtworkSide.BACK)).assertIsSelected()
        composeRule.onNodeWithContentDescription(string(R.string.player_artwork_loading)).assertIsDisplayed()
    }

    @Test fun anUnreadableBackShowsItsErrorOnlyWhenTurnedOver() {
        viewer(status = { uri -> if (uri == backUri) ArtworkViewerLoadStatus.ERROR else ArtworkViewerLoadStatus.READY })
        composeRule.onNodeWithText(string(R.string.player_artwork_unavailable)).assertDoesNotExist()
        drag { down(center); slowly(0.75f); up() }
        composeRule.onNodeWithText(string(R.string.player_artwork_unavailable)).assertIsDisplayed()
        drag { down(center); slowly(-0.75f); up() }
        composeRule.onNodeWithText(string(R.string.player_artwork_unavailable)).assertDoesNotExist()
    }

    @Test fun theSelectorSwitchesSidesWithoutDragging() {
        viewer()
        composeRule.onNodeWithTag(artworkViewerSideTag(AlbumArtworkSide.BACK)).performClick()
        assertSettledOn(AlbumArtworkSide.BACK)
        composeRule.onNodeWithTag(artworkViewerSideTag(AlbumArtworkSide.FRONT)).performClick()
        assertSettledOn(AlbumArtworkSide.FRONT)
    }

    @Test fun withReducedMotionASwipeChangesSidesAtOnceWithoutTurning() {
        viewer(motion = ArtworkViewerMotionPolicy(animationsEnabled = false, touchExploration = false))
        drag { down(center); slowly(0.75f) }
        // Nothing turns while the finger moves: the front stays as it is.
        assertShows(AlbumArtworkSide.FRONT)
        composeRule.mainClock.autoAdvance = false
        drag { up() }
        // One frame later it is already there: nothing animates.
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag(artworkViewerSideTag(AlbumArtworkSide.BACK)).assertIsSelected()
        composeRule.mainClock.autoAdvance = true
        assertSettledOn(AlbumArtworkSide.BACK)
    }

    @Test fun withTouchExplorationOnlyTheSelectorSwitchesSidesAndAtOnce() {
        viewer(motion = ArtworkViewerMotionPolicy(animationsEnabled = true, touchExploration = true))
        drag { down(center); slowly(0.75f); up() }
        composeRule.runOnIdle { assertFalse(flip.dragging); assertEquals(0f, flip.rotation, 0f) }
        assertSettledOn(AlbumArtworkSide.FRONT)
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithTag(artworkViewerSideTag(AlbumArtworkSide.BACK)).performClick()
        composeRule.mainClock.advanceTimeByFrame()
        assertShows(AlbumArtworkSide.BACK)
        composeRule.mainClock.autoAdvance = true
        assertSettledOn(AlbumArtworkSide.BACK)
    }

    @Test fun closeAndSystemBackStillDismissAfterTurningOver() {
        viewer()
        drag { down(center); slowly(0.75f); up() }
        assertSettledOn(AlbumArtworkSide.BACK)
        composeRule.onNodeWithContentDescription(string(R.string.common_close)).performClick()
        composeRule.waitUntil(5_000) { !visible.value }
        composeRule.onNodeWithTag(ArtworkViewerDialogTag).assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(1, dismissals) }

        // Reopened mid-gesture: system Back still closes it, and the turn is abandoned.
        composeRule.runOnIdle { visible.value = true }
        composeRule.onNodeWithTag(ArtworkViewerDialogTag).assertExists()
        drag { down(center); slowly(0.4f) }
        composeRule.waitForIdle()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        composeRule.waitUntil(5_000) { !visible.value }
        composeRule.runOnIdle {
            assertEquals(2, dismissals)
            assertFalse("The abandoned gesture does not stay in progress", flip.dragging)
        }
    }
}
