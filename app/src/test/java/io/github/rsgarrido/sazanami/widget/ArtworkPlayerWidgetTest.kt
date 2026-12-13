package io.github.rsgarrido.sazanami.widget

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.layout.ContentScale
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.player.RepeatMode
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
    fun artworkAppearanceFallsBackWithoutChangingTheLegacyRetroChoice() {
        val retro = WidgetAppearanceMode.POCKET_DISC
        val artwork = PlaybackWidgetProvider.ARTWORK_PLAYER
        val legacy = PlaybackWidgetProvider.NOW_PLAYING

        assertEquals(WidgetAppearanceMode.FOLLOW_PLAYER_THEME, artwork.compatibleAppearance(retro))
        assertEquals(WidgetAppearanceMode.SAZANAMI_DEFAULT, artwork.renderAppearance(retro))
        assertEquals(WidgetAppearanceMode.SYSTEM_DYNAMIC, artwork.renderAppearance(WidgetAppearanceMode.SYSTEM_DYNAMIC))
        assertEquals(retro, legacy.renderAppearance(retro))
        assertEquals(WidgetAppearanceMode.entries, legacy.appearanceModes)
    }

    @Test
    fun snapshotProjectsLivePolicyAndDeduplicatesOnlyEqualStates() {
        val player = Mockito.mock(Player::class.java)
        val item = MediaItem.Builder().setMediaId("song-a").build()
        Mockito.`when`(player.currentMediaItem).thenReturn(item)
        Mockito.`when`(player.mediaMetadata).thenReturn(MediaMetadata.EMPTY)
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
        assertTrue(deduplicator.shouldPublish(all))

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
}
