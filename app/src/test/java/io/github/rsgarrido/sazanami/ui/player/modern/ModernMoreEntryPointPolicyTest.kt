package io.github.rsgarrido.sazanami.ui.player.modern

import io.github.rsgarrido.sazanami.ui.player.PlayerLyricsTransitionState
import io.github.rsgarrido.sazanami.ui.player.PlayerMorphState
import io.github.rsgarrido.sazanami.ui.player.PlayerPresentation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModernMoreEntryPointPolicyTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @Test
    fun horizontalMotionKeepsMoreVisibleAndPreventsTrackActionsUntilIdle() {
        val player = PlayerMorphState(PlayerPresentation.Expanded, scope)
        val lyrics = PlayerLyricsTransitionState(false, scope) {}
        val carousel = ModernArtworkCarouselState(scope, {}, {})
        carousel.updateArtworkWidth(300)
        for (delta in listOf(-50f, 50f)) {
            carousel.startDrag()
            carousel.dragBy(delta)
            assertEquals(1f, modernMoreVisualAlpha(player.progress, lyrics, true), 0f)
            assertFalse(canUseModernTrackAction(player, lyrics, carousel.isIdle, true, true))
            // Reversing to zero still has an active pointer.
            carousel.dragBy(-delta)
            assertFalse(canUseModernTrackAction(player, lyrics, carousel.isIdle, true, true))
            carousel.resetForSongChange()
            assertTrue(canUseModernTrackAction(player, lyrics, carousel.isIdle, true, true))
        }
        assertFalse(canUseModernTrackAction(player, lyrics, true, true, false))
    }

    @Test
    fun moreActionsRequireSettledExpandedContentEvenAtFullVisualOpacity() {
        val player = PlayerMorphState(PlayerPresentation.Expanded, scope)
        val lyrics = PlayerLyricsTransitionState(false, scope) {}
        assertTrue(canUseModernTrackAction(player, lyrics, true, true, true))
        assertEquals(0f, modernMoreVisualAlpha(1f, lyrics, false), 0f)
        assertFalse(canUseModernTrackAction(player, lyrics, true, false, true))
        val collapsed = PlayerMorphState(PlayerPresentation.Collapsed, scope)
        assertEquals(0f, modernMoreVisualAlpha(collapsed.progress, lyrics, true), 0f)
        assertFalse(canUseModernTrackAction(collapsed, lyrics, true, true, true))
        player.beginDrag(1_000f)
        assertEquals(1f, modernMoreVisualAlpha(player.progress, lyrics, true), 0f)
        assertFalse(canUseModernTrackAction(player, lyrics, true, true, true))
    }

    @Test
    fun moreOpacityFollowsTheTransportRevealInBothDirections() {
        val lyrics = PlayerLyricsTransitionState(false, scope) {}
        val start = DefaultPlayerMorphSpec.ControlsRevealStart
        val end = DefaultPlayerMorphSpec.ControlsRevealEnd
        val travel = listOf(1f, end, (start + end) / 2f, start, 0f)
        val expected = listOf(1f, 1f, 0.5f, 0f, 0f)
        for ((progress, alpha) in (travel.zip(expected) + travel.zip(expected).asReversed())) {
            assertEquals(alpha, modernMoreVisualAlpha(progress, lyrics, true), .0001f)
        }
    }

    @Test
    fun lyricsDraggingOrOwningInputSuppressesMore() {
        val player = PlayerMorphState(PlayerPresentation.Expanded, scope)
        val lyrics = PlayerLyricsTransitionState(false, scope) {}
        lyrics.beginOpeningDrag()
        assertEquals(0f, modernMoreVisualAlpha(player.progress, lyrics, true), 0f)
        assertFalse(canUseModernTrackAction(player, lyrics, true, true, true))
        val showingLyrics = PlayerLyricsTransitionState(true, scope) {}
        assertEquals(0f, modernMoreVisualAlpha(player.progress, showingLyrics, true), 0f)
        assertFalse(canUseModernTrackAction(player, showingLyrics, true, true, true))
    }
}
