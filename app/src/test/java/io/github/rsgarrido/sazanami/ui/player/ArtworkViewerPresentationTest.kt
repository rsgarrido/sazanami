package io.github.rsgarrido.sazanami.ui.player

import android.net.Uri
import androidx.compose.ui.unit.IntSize
import io.github.rsgarrido.sazanami.data.PlayerTheme
import io.github.rsgarrido.sazanami.data.Song
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.mock

class ArtworkViewerPresentationTest {
    @Test fun eachOpeningHasIsolatedLoadingStateEvenForTheSameSong() {
        val song = Song(1, "Song", "Artist", "Album", 1, 120_000, mock(Uri::class.java),
            "/music/1.flac", "/music", mock(Uri::class.java))
        val first = NowPlayingArtworkViewerRequest(song, requireNotNull(song.albumArtUri))
        val second = NowPlayingArtworkViewerRequest(song, requireNotNull(song.albumArtUri))
        val old = ArtworkViewerImageState(first)
        val current = ArtworkViewerImageState(second)
        old.update(first, ArtworkViewerLoadStatus.READY)
        current.update(first, ArtworkViewerLoadStatus.READY)
        assertEquals(ArtworkViewerLoadStatus.LOADING, current.status)
        current.update(second, ArtworkViewerLoadStatus.ERROR)
        old.update(first, ArtworkViewerLoadStatus.ERROR)
        assertEquals(ArtworkViewerLoadStatus.ERROR, current.status)
        assertNotSame(first, second)
    }

    @Test fun aFaceIsNeverDrawnPastEdgeOnSoNeitherSideIsMirrored() {
        var degrees = -180f
        while (degrees <= 180f) {
            val face = artworkViewerFace(degrees)
            assertTrue("$degrees", kotlin.math.abs(face.rotationY) <= ArtworkViewerFlipEdgeOn)
            assertEquals("$degrees", kotlin.math.abs(degrees) > ArtworkViewerFlipEdgeOn, face.showsOtherSide)
            degrees += 0.5f
        }
        assertEquals(ArtworkViewerFace(false, 0f), artworkViewerFace(0f))
        assertEquals(ArtworkViewerFace(false, 90f), artworkViewerFace(90f))
        assertEquals(ArtworkViewerFace(true, -45f), artworkViewerFace(135f))
        assertEquals(ArtworkViewerFace(true, 45f), artworkViewerFace(-135f))
        // Settled on the other side, in either direction, it is flat and readable.
        assertEquals(ArtworkViewerFace(true, 0f), artworkViewerFace(180f))
        assertEquals(ArtworkViewerFace(true, 0f), artworkViewerFace(-180f))
    }

    @Test fun aReleaseCompletesPastEdgeOnOrWhenFlungOnwardInBothDirections() {
        // Slow releases decide by angle.
        assertEquals(0f, artworkViewerFlipTarget(0f, 0f), 0f)
        assertEquals(0f, artworkViewerFlipTarget(60f, 0f), 0f)
        assertEquals(0f, artworkViewerFlipTarget(-90f, 10f), 0f)
        assertEquals(180f, artworkViewerFlipTarget(91f, 0f), 0f)
        assertEquals(-180f, artworkViewerFlipTarget(-120f, -100f), 0f)
        // A fling onward completes once the turn has visibly started.
        assertEquals(180f, artworkViewerFlipTarget(30f, 900f), 0f)
        assertEquals(-180f, artworkViewerFlipTarget(-25f, -900f), 0f)
        assertEquals(0f, artworkViewerFlipTarget(10f, 2_000f), 0f)
        // A fling back abandons it, whatever the angle.
        assertEquals(0f, artworkViewerFlipTarget(150f, -900f), 0f)
        assertEquals(0f, artworkViewerFlipTarget(-150f, 900f), 0f)
    }

    @Test fun dragFollowsThePaintedWidthAndIsBoundedToOneHalfTurn() {
        val flip = ArtworkViewerFlipState()
        flip.dragBy(100f, 200) // Not started: ignored.
        assertEquals(0f, flip.rotation, 0f)
        flip.begin()
        flip.dragBy(50f, 200) // A quarter of the width: a quarter of a half turn.
        assertEquals(45f, flip.rotation, 0.001f)
        flip.dragBy(10_000f, 200)
        assertEquals(180f, flip.rotation, 0f)
        flip.dragBy(-20_000f, 200)
        assertEquals(-180f, flip.rotation, 0f)
        flip.dragBy(50f, 0) // No width: ignored.
        assertEquals(-180f, flip.rotation, 0f)
    }

    @Test fun releaseAndCancellationEndTheGestureWithTheirTargets() = runBlocking {
        val flip = ArtworkViewerFlipState()
        assertNull("Nothing to release", flip.release(0f, 200))
        flip.begin()
        flip.dragBy(60f, 200) // 54 degrees, slowly: back to the current side.
        assertEquals(0f, flip.release(0f, 200)!!, 0f)
        assertFalse(flip.dragging)
        flip.reset()
        flip.begin()
        flip.dragBy(60f, 200)
        // 1,000 px/s across 200 px is 900 degrees per second onward.
        assertEquals(180f, flip.release(1_000f, 200)!!, 0f)
        flip.reset()
        flip.begin()
        flip.dragBy(-200f, 200)
        assertEquals("Cancelled past edge-on still returns", 0f, flip.cancel(), 0f)
        assertFalse(flip.dragging)
        assertEquals(-180f, flip.otherSideTarget(), 0f)
        // Reduced motion settles at once, without a frame clock.
        flip.settle(-180f, spec = null)
        assertEquals(-180f, flip.rotation, 0f)
        flip.completeFlip()
        assertEquals(0f, flip.rotation, 0f)
        assertEquals(180f, flip.otherSideTarget(), 0f)
    }

    @Test fun aGestureResumesFromTheAngleShownAndResetIsNeutral() = runBlocking {
        val flip = ArtworkViewerFlipState()
        flip.settle(120f, spec = null) // As if interrupted part-way through settling.
        flip.begin()
        flip.dragBy(-20f, 200)
        assertEquals(102f, flip.rotation, 0.001f)
        flip.reset()
        assertFalse(flip.dragging)
        assertEquals(0f, flip.rotation, 0f)
        assertNull(flip.settling)
    }

    @Test fun decodeBoundsPreserveNonSquareRatioAndCameraDistanceGivesModeratePerspective() {
        assertEquals(IntSize(800, 400), artworkViewerDecodeSize(IntSize(800, 400)))
        assertEquals(IntSize(2048, 1024), artworkViewerDecodeSize(IntSize(4000, 2000)))
        assertEquals(IntSize(1, 1), artworkViewerDecodeSize(IntSize.Zero))
        // Four frame sizes away, in Compose units (pixels per dpi): 3,600 px at 440 dpi.
        assertEquals(3_600f / 440f, artworkViewerCameraDistance(IntSize(900, 600), 2.75f), 0.001f)
        // Never closer than the platform default, even for a small frame or a degenerate size.
        assertEquals(8f, artworkViewerCameraDistance(IntSize(100, 100), 3f), 0f)
        assertEquals(8f, artworkViewerCameraDistance(IntSize.Zero, 0f), 0f)
        // Proportional to the frame, independent of density in physical terms.
        assertEquals(
            artworkViewerCameraDistance(IntSize(2_400, 2_400), 2f),
            artworkViewerCameraDistance(IntSize(3_600, 3_600), 3f),
            0.001f
        )
    }

    @Test fun decodeBoundsFollowTheScreenNotTheSettlingFrame() {
        // A 411 x 914 dp phone at 2.625: 1079 x 2399 px, bounded to 2048 on the long side.
        assertEquals(IntSize(921, 2048), artworkViewerScreenDecodeSize(411, 914, 2.625f))
        assertEquals(IntSize(800, 600), artworkViewerScreenDecodeSize(400, 300, 2f))
        // The same configuration always gives the same bounds, whatever the frame's insets.
        assertEquals(artworkViewerScreenDecodeSize(411, 914, 2.625f), artworkViewerScreenDecodeSize(411, 914, 2.625f))
        // A real configuration change (rotation) gives new bounds, and so a legitimate reload.
        assertEquals(IntSize(2048, 921), artworkViewerScreenDecodeSize(914, 411, 2.625f))
        assertEquals(IntSize(1, 1), artworkViewerScreenDecodeSize(0, 0, 2f))
    }

    @Test fun fitLetterboxingDoesNotDiluteFlipSensitivityOrCrossRequests() {
        assertEquals(IntSize(300, 300), artworkViewerPaintedBounds(IntSize(300, 600), IntSize(400, 400)))
        assertEquals(IntSize(300, 150), artworkViewerPaintedBounds(IntSize(300, 600), IntSize(400, 200)))
        assertEquals(IntSize(300, 600), artworkViewerPaintedBounds(IntSize(300, 600), IntSize.Zero))
        val song = Song(1, "Song", "Artist", "Album", 1, 120_000, mock(Uri::class.java),
            "/music/1.flac", "/music", mock(Uri::class.java))
        val first = NowPlayingArtworkViewerRequest(song, requireNotNull(song.albumArtUri))
        val second = NowPlayingArtworkViewerRequest(song, requireNotNull(song.albumArtUri))
        val image = ArtworkViewerImageState(second)
        image.resolvedSize(first, IntSize(400, 200))
        assertEquals(IntSize.Zero, image.intrinsicSize)
    }

    @Test fun motionAndThemeBoundariesRemainExplicit() {
        assertTrue("Reduced motion still allows a swipe, shown at once", ArtworkViewerMotionPolicy(false, false).flipGestureEnabled)
        assertFalse(ArtworkViewerMotionPolicy(false, false).flipAnimates)
        assertFalse(ArtworkViewerMotionPolicy(true, true).flipGestureEnabled)
        assertFalse(ArtworkViewerMotionPolicy(true, true).flipAnimates)
        assertTrue(ArtworkViewerMotionPolicy(true, false).flipAnimates)
        PlayerTheme.entries.forEach { theme ->
            assertEquals(theme !in setOf(PlayerTheme.POCKET_CASSETTE, PlayerTheme.CLASSIC_WHEEL),
                supportsNowPlayingArtworkViewer(theme))
        }
    }
}
