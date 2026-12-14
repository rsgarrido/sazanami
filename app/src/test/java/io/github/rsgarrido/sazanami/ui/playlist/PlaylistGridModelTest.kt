package io.github.rsgarrido.sazanami.ui.playlist

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.data.Playlist
import io.github.rsgarrido.sazanami.data.PlaylistMembershipBehavior
import io.github.rsgarrido.sazanami.data.PlaylistType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistGridModelTest {
    @Test
    fun generatedPlaylistMetadataUsesCompactRelativeTime() {
        val now = 10_000_000L
        val playlist = Playlist(
            playlistId = 1L,
            name = "Heavy Rotation",
            songCount = 20,
            type = PlaylistType.SMART,
            membershipBehavior = PlaylistMembershipBehavior.GENERATED_SMART_SNAPSHOT,
            generatedLastRefreshedAt = now - 61_000L
        )

        assertEquals(RelativePlaylistAge(PlaylistAgeUnit.MINUTE, 1), relativePlaylistAge(playlist.generatedLastRefreshedAt!!, now))
    }

    @Test
    fun gridTilesHaveOneSharedFootprintModel() {
        assertTrue(PlaylistGridLayout.minimumTileWidth.value >= 148f)
        assertTrue(PlaylistGridLayout.metadataHeight.value > 0f)
        assertEquals(2, PlaylistGridLayout.titleMaxLines)
        assertEquals(1, PlaylistGridLayout.secondaryMaxLines)
    }

    @Test
    fun autoAllowsReadablePhoneThreeUpAndRetainsTheStandardTabletLadder() {
        val density = Density(1f)
        assertEquals(2, density.resolvePlaylistGrid(360.dp, null).columns)
        assertEquals(2, density.resolvePlaylistGrid(379.dp, null).columns)
        assertEquals(PlaylistGridSizing(3, dense = true), density.resolvePlaylistGrid(380.dp, null))
        assertEquals(PlaylistGridSizing(3, dense = false), density.resolvePlaylistGrid(476.dp, null))
        assertEquals(4, density.resolvePlaylistGrid(680.dp, null).columns)
        assertEquals(5, density.resolvePlaylistGrid(800.dp, null).columns)
        assertEquals(7, density.resolvePlaylistGrid(1100.dp, null).columns)
    }

    @Test
    fun compactExplicitTilesAllowFourOnWiderPhonesWithoutTakingSpaceFromText() {
        val density = Density(1f)
        assertEquals(PlaylistGridSizing(3, dense = true), density.resolvePlaylistGrid(320.dp, 3))
        assertEquals(PlaylistGridSizing(3, dense = true), density.resolvePlaylistGrid(360.dp, 4))
        assertEquals(PlaylistGridSizing(3, dense = true), density.resolvePlaylistGrid(391.dp, 4))
        assertEquals(PlaylistGridSizing(4, dense = true), density.resolvePlaylistGrid(392.dp, 4))
        assertEquals(PlaylistGridSizing(4, dense = true), density.resolvePlaylistGrid(400.dp, 4))
        assertEquals(PlaylistGridSizing(4, dense = false), density.resolvePlaylistGrid(800.dp, 4))
    }

    @Test
    fun narrowerWindowsAndLargeTextFallBackWhileTheOriginalPreferenceCanReturn() {
        val preferred = 4
        val largeText = Density(2.5f, fontScale = 1.5f)
        assertEquals(1, largeText.resolvePlaylistGrid(240.dp, preferred).columns)
        assertEquals(2, largeText.resolvePlaylistGrid(360.dp, preferred).columns)
        assertEquals(3, largeText.resolvePlaylistGrid(452.dp, preferred).columns)
        assertEquals(4, largeText.resolvePlaylistGrid(600.dp, preferred).columns)
        assertEquals(4, Density(2.5f).resolvePlaylistGrid(412.dp, preferred).columns)
        assertEquals(2, largeText.resolvePlaylistGrid(412.dp, null).columns)
        assertEquals(3, largeText.resolvePlaylistGrid(680.dp, null).columns)
    }

    @Test
    fun anchorFollowsStableFolderAndPlaylistKeysAcrossLayoutChanges() {
        for (size in listOf(10, 200, 500, 1_000)) {
            val playlistKeys = (1L..size.toLong()).map(::playlistLazyListKey)
            val folder = playlistFolderLazyListKey(1L)
            val visible = listOf(folder) + playlistKeys
            val anchor = playlistKeys[size / 2]
            assertEquals(size / 2 + 1, playlistAnchorIndex(visible, anchor, 0))
            assertEquals(size / 2, playlistAnchorIndex(playlistKeys, anchor, size / 2 + 1))
            assertEquals(0, playlistAnchorIndex(visible, folder, size / 2))
            assertEquals(2, playlistAnchorIndex(visible.take(3), anchor, size / 2))
        }
    }
}
