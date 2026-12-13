package io.github.rsgarrido.sazanami.widget

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.layout.ContentScale
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.PlayerTheme
import io.github.rsgarrido.sazanami.player.RepeatMode
import kotlin.math.ceil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito

class ArtworkPlayerWidgetTest {
    @Test
    fun artworkLayoutUsesSizeThresholdsAndKeepsThreeControlsInItsSmallFallback() {
        assertEquals(ArtworkPlayerLayout.SMALL, artworkPlayerLayoutFor(DpSize(159.dp, 111.dp)))
        assertEquals(ArtworkPlayerLayout.SMALL, artworkPlayerLayoutFor(DpSize(207.dp, 500.dp)))
        assertEquals(ArtworkPlayerLayout.NARROW, artworkPlayerLayoutFor(DpSize(208.dp, 208.dp)))
        assertEquals(ArtworkPlayerLayout.NARROW, artworkPlayerLayoutFor(DpSize(271.dp, 500.dp)))
        assertEquals(ArtworkPlayerLayout.SHORT, artworkPlayerLayoutFor(DpSize(272.dp, 176.dp)))
        assertEquals(ArtworkPlayerLayout.SHORT, artworkPlayerLayoutFor(DpSize(272.dp, 299.dp)))
        assertEquals(ArtworkPlayerLayout.STACKED, artworkPlayerLayoutFor(DpSize(272.dp, 300.dp)))
        assertEquals(ArtworkPlayerLayout.SHORT, artworkPlayerLayoutFor(DpSize(456.dp, 191.dp)))
        assertEquals(ArtworkPlayerLayout.WIDE, artworkPlayerLayoutFor(DpSize(456.dp, 192.dp)))
        assertFalse(ArtworkPlayerLayout.SMALL.hasPolicyControls)
        assertTrue(ArtworkPlayerLayout.NARROW.hasPolicyControls)
        assertFalse(ArtworkPlayerLayout.NARROW.hasInlinePolicyControls)
        assertTrue(ArtworkPlayerLayout.SHORT.hasInlinePolicyControls)
        assertEquals(ContentScale.Fit, artworkPlayerContentScale)
        assertEquals(2, artworkPlayerTitleLines(ArtworkPlayerLayout.STACKED, 1f))
        assertEquals(1, artworkPlayerTitleLines(ArtworkPlayerLayout.STACKED, 2f))
        assertEquals(1, artworkPlayerTitleLines(ArtworkPlayerLayout.SHORT, 1f))
    }

    @Test
    fun allProvidersPreserveRetroAndDynamicChoicesAndFollowThePlayerTheme() {
        val retro = WidgetAppearanceMode.POCKET_DISC
        for (provider in PlaybackWidgetProvider.entries) {
            assertEquals(WidgetAppearanceMode.entries, provider.appearanceModes)
            assertEquals(retro, provider.compatibleAppearance(retro))
            assertEquals(WidgetAppearanceMode.SYSTEM_DYNAMIC, provider.compatibleAppearance(WidgetAppearanceMode.SYSTEM_DYNAMIC))
            val unknown = provider.compatibleAppearance(WidgetAppearanceMode.fromStorageValue("obsolete"))
            assertEquals(WidgetAppearanceMode.FOLLOW_PLAYER_THEME, unknown)
            assertEquals(WidgetAppearanceRenderer.POCKET_DISC, widgetAppearanceRendererFor(unknown, PlayerTheme.POCKET_DISC))
            assertEquals(WidgetAppearanceRenderer.SAZANAMI_DEFAULT, widgetAppearanceRendererFor(unknown, PlayerTheme.DEFAULT))
        }
    }

    @Test
    fun onlyTheLargerWidgetFamiliesRequestLargerArtworkDerivatives() {
        assertEquals(null, PlaybackWidgetProvider.NOW_PLAYING.artworkTier)
        assertEquals(512, PlaybackWidgetProvider.EXPANDED_PLAYER.artworkTier?.maximumDimensionPx)
        assertEquals(960, PlaybackWidgetProvider.ARTWORK_PLAYER.artworkTier?.maximumDimensionPx)
    }

    @Test
    fun fixedAppearanceTextFallsBackToAReadableForegroundInEachColorMode() {
        val foreground = WidgetColorToken.Fixed(Color.White, Color.Black)
        val background = WidgetColorToken.Fixed(Color.White, Color.Black)
        assertEquals(
            WidgetColorToken.Fixed(Color.Black, Color.White),
            readableWidgetForeground(foreground, background, minimumContrast = 4.5f)
        )
        assertEquals(
            WidgetColorToken.SystemOnAccent,
            readableWidgetForeground(WidgetColorToken.SystemOnAccent, background, minimumContrast = 4.5f)
        )
    }

    @Test
    fun sizedRemoteViewsKeepNearSquareArtworkStackedAtTheSameWidthAsTheWideVariant() {
        val candidates = ArtworkPlayerLayout.entries.associateBy { it.size }
        assertEquals(ArtworkPlayerLayout.WIDE, atHostSize(candidates, 480, 216))
        assertEquals(ArtworkPlayerLayout.WIDE, atHostSize(candidates, 480, 303))
        assertEquals(ArtworkPlayerLayout.STACKED_WIDE, atHostSize(candidates, 480, 304))
        assertEquals(ArtworkPlayerLayout.STACKED_WIDE, atHostSize(candidates, 480, 385))
        assertEquals(ArtworkPlayerLayout.STACKED_ROOMY, atHostSize(candidates, 408, 400))
        assertEquals(ArtworkPlayerLayout.NARROW, atHostSize(candidates, 232, 310))
        assertEquals(ArtworkPlayerLayout.SMALL, atHostSize(candidates, 199, 151))
    }

    @Test
    fun expandedPlayerFitsFiveTouchTargetsAndDropsAlbumBeforeEssentialContent() {
        val candidates = ExpandedPlayerLayout.entries.associateBy { it.size }
        assertEquals(ExpandedPlayerLayout.SMALL, atHostSize(candidates, 180, 112))
        assertEquals(ExpandedPlayerLayout.NARROW, atHostSize(candidates, 230, 170))
        assertEquals(ExpandedPlayerLayout.COMPACT, atHostSize(candidates, 248, 128))
        assertEquals(ExpandedPlayerLayout.REGULAR, atHostSize(candidates, 280, 152))
        assertEquals(ExpandedPlayerLayout.TALL, atHostSize(candidates, 288, 186))
        assertEquals(ExpandedPlayerLayout.ROOMY, atHostSize(candidates, 420, 205))
        for (layout in ExpandedPlayerLayout.entries) {
            val controlsOnFirstRow = if (layout.controls == PlayerWidgetControlLayout.INLINE) 5 else 3
            assertTrue(layout.style.touchDp >= 48)
            assertTrue(layout.size.width.value - layout.horizontalInsetDp * 2 >= controlsOnFirstRow * layout.style.touchDp)
        }
        assertTrue(expandedPlayerShowsAlbum(ExpandedPlayerLayout.TALL, 1f, showAlbum = true))
        assertFalse(expandedPlayerShowsAlbum(ExpandedPlayerLayout.TALL, 1f, showAlbum = false))
        assertFalse(expandedPlayerShowsAlbum(ExpandedPlayerLayout.TALL, 2f, showAlbum = true))
        assertFalse(expandedPlayerShowsAlbum(ExpandedPlayerLayout.REGULAR, 1f, showAlbum = true))
        assertEquals(2, ExpandedPlayerLayout.TALL.titleLines(1f))
        assertEquals(1, ExpandedPlayerLayout.TALL.titleLines(2f))
    }

    @Test
    fun compactKeepsFullRetroLayoutsAtExistingSizesAndUsesTheTightFallbackBelowThem() {
        for (renderer in WidgetAppearanceRenderer.entries) {
            assertEquals(CompactPlayerGeometry.LEGACY, compactPlayerGeometryFor(DpSize(250.dp, 56.dp), renderer))
            assertEquals(CompactPlayerGeometry.LEGACY, compactPlayerGeometryFor(DpSize(250.dp, 120.dp), renderer))
            assertEquals(CompactPlayerGeometry.TIGHT, compactPlayerGeometryFor(DpSize(180.dp, 40.dp), renderer))
        }
        val roomySize = DpSize(280.dp, 120.dp)
        assertEquals(CompactPlayerGeometry.ROOMY, compactPlayerGeometryFor(roomySize, WidgetAppearanceRenderer.SAZANAMI_DEFAULT))
        assertEquals(CompactPlayerGeometry.LEGACY, compactPlayerGeometryFor(roomySize, WidgetAppearanceRenderer.POCKET_DISC))
    }

    @Test
    fun snapshotProjectsLivePolicyAndDeduplicatesOnlyEqualStates() {
        val player = Mockito.mock(Player::class.java)
        val item = MediaItem.Builder().setMediaId("song-a").build()
        Mockito.`when`(player.currentMediaItem).thenReturn(item)
        Mockito.`when`(player.mediaMetadata).thenReturn(
            MediaMetadata.Builder().setAlbumTitle("  Session album  ").build()
        )
        val deduplicator = WidgetSnapshotDeduplicator()

        assertTrue(deduplicator.shouldPublish(player.toNowPlayingWidgetSnapshot()))
        assertFalse(deduplicator.shouldPublish(player.toNowPlayingWidgetSnapshot()))
        Mockito.`when`(player.shuffleModeEnabled).thenReturn(true)
        Mockito.`when`(player.repeatMode).thenReturn(Player.REPEAT_MODE_ALL)
        val all = player.toNowPlayingWidgetSnapshot { command -> command == Player.COMMAND_SET_SHUFFLE_MODE }
        assertTrue(all.shuffleEnabled)
        assertTrue(all.canShuffle)
        assertFalse(all.canRepeat)
        assertEquals(RepeatMode.ALL, all.repeatMode)
        assertEquals("", all.title)
        assertEquals("", all.artist)
        assertEquals("Session album", all.album)
        assertTrue(deduplicator.shouldPublish(all))
        assertTrue(deduplicator.shouldPublish(all.copy(album = "Another album")))
        assertFalse(deduplicator.shouldPublish(all.copy(album = "Another album")))

        Mockito.`when`(player.repeatMode).thenReturn(Player.REPEAT_MODE_ONE)
        val one = player.toNowPlayingWidgetSnapshot { true }
        assertEquals(RepeatMode.ONE, one.repeatMode)
        assertTrue(one.canRepeat)
        assertTrue(deduplicator.shouldPublish(one))
        assertFalse(deduplicator.shouldPublish(one.copy()))
        assertTrue(deduplicator.shouldPublish(one.copy(canRepeat = false)))
    }

    @Test
    fun repeatAndShuffleUseDifferentIconsAndStateDescriptions() {
        assertEquals(RepeatMode.ALL, RepeatMode.OFF.next())
        assertEquals(RepeatMode.ONE, RepeatMode.ALL.next())
        assertEquals(RepeatMode.OFF, RepeatMode.ONE.next())
        assertEquals(3, RepeatMode.entries.map(::widgetRepeatIcon).distinct().size)
        assertEquals(3, RepeatMode.entries.map(::widgetRepeatDescription).distinct().size)
        assertEquals(R.drawable.ic_widget_shuffle, widgetShuffleIcon(false))
        assertEquals(R.drawable.ic_widget_shuffle_on, widgetShuffleIcon(true))
        assertEquals(R.string.widget_shuffle_on_action, widgetShuffleDescription(true))
        assertEquals(R.string.widget_shuffle_off_action, widgetShuffleDescription(false))
    }

    @Test
    fun navigationWaitsForRestorationOrFallsBackToTheLibraryForAnEmptySession() {
        val media = NowPlayingWidgetSnapshot.EMPTY.copy(mediaIdentity = "track|occurrence")
        assertEquals(WidgetPlayerDestination.WAIT, widgetPlayerDestination(false, null))
        assertEquals(WidgetPlayerDestination.WAIT, widgetPlayerDestination(false, media))
        assertEquals(WidgetPlayerDestination.PLAYER, widgetPlayerDestination(true, media))
        assertEquals(WidgetPlayerDestination.LIBRARY, widgetPlayerDestination(false, NowPlayingWidgetSnapshot.EMPTY))
    }

    // RemoteViews and Glance 1.2 choose the closest fitting anchor by squared distance.
    private fun <T> atHostSize(layouts: Map<DpSize, T>, width: Int, height: Int): T {
        val bestFit = layouts.keys.filter { ceil(width.toFloat()) + 1 > it.width.value &&
            ceil(height.toFloat()) + 1 > it.height.value
        }.minByOrNull {
            val dx = width - it.width.value
            val dy = height - it.height.value
            dx * dx + dy * dy
        }
        val fallback = layouts.keys.minBy { it.width.value * it.height.value }
        return layouts.getValue(bestFit ?: fallback)
    }
}
