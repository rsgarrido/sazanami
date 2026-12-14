package io.github.rsgarrido.sazanami.ui.playlist

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.Playlist
import io.github.rsgarrido.sazanami.data.PlaylistFolder
import io.github.rsgarrido.sazanami.data.PlaylistMembershipBehavior
import io.github.rsgarrido.sazanami.data.PlaylistSong
import io.github.rsgarrido.sazanami.data.PlaylistType
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.ui.library.LibraryViewMode
import io.github.rsgarrido.sazanami.ui.library.LibraryViewOption
import io.github.rsgarrido.sazanami.ui.library.LibraryViewOptionsSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PlaylistPresentationInteractionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun groupedOptionsKeepThePreferredGridWhileTheRenderedCountChanges() {
        val fixture = Fixture()
        val fontScale = mutableStateOf(1f)
        val rememberedGrid = mutableStateOf(LibraryViewOption.ADAPTIVE_GRID)
        fixture.width.value = 360.dp
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(420.dp, 540.dp))) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(fontScale.value)) {
                    // ForcedSize measures its direct children with fixed constraints.
                    Box { fixture.Content() }
                    MaterialTheme {
                        val option = fixture.presentation.value
                        LibraryViewOptionsSheet(
                            viewMode = option.viewMode,
                            gridColumnCount = option.gridColumnCount ?: 2,
                            playlistPresentation = option,
                            rememberedPlaylistGrid = rememberedGrid.value,
                            renderedPlaylistColumns = fixture.renderedColumns.value,
                            onOptionSelected = {
                                fixture.presentation.value = it
                                if (it.viewMode == LibraryViewMode.GRID) rememberedGrid.value = it
                            },
                            onDismissRequest = {}
                        )
                    }
                }
            }
        }

        val resources = compose.activity.resources
        fun choice(resId: Int) = compose.onNode(hasText(resources.getString(resId)) and hasClickAction())
        fun columnChoice(count: Int) =
            compose.onNode(hasText(resources.getString(R.string.playlist_view_column_number, count)) and hasClickAction())
        fun fallback(count: Int) = compose.onNodeWithText(
            resources.getQuantityString(R.plurals.playlist_view_rendered_columns, count, count)
        )

        val list = choice(R.string.library_view_list)
        val compact = choice(R.string.library_view_compact_list)
        val grid = choice(R.string.playlist_view_grid)
        val auto = choice(R.string.playlist_view_columns_auto)
        list.assertIsDisplayed().assertIsSelected()
        compact.assertIsDisplayed().assertIsNotSelected()
        grid.assertIsDisplayed().assertIsNotSelected()
        auto.assertDoesNotExist()
        compact.performClick().assertIsSelected()
        grid.performClick().assertIsSelected()
        auto.assertIsSelected()
        collection().assertWidthIsEqualTo(360.dp)
        compose.runOnIdle { assertEquals(2, fixture.renderedColumns.value) }
        fallback(2).assertDoesNotExist()
        columnChoice(2).performClick().assertIsSelected()
        fallback(2).assertDoesNotExist()
        columnChoice(3).performClick().assertIsSelected()
        compose.runOnIdle { assertEquals(3, fixture.renderedColumns.value) }
        fallback(3).assertDoesNotExist()
        columnChoice(4).performClick().assertIsSelected()
        fallback(3).assertIsDisplayed()

        list.performClick().assertIsSelected()
        columnChoice(4).assertDoesNotExist()
        compact.performClick().assertIsSelected()
        grid.performClick().assertIsSelected()
        columnChoice(4).assertIsSelected()
        fallback(3).assertIsDisplayed()
        compose.runOnIdle { fixture.width.value = 408.dp }
        columnChoice(4).assertIsSelected()
        collection().assertWidthIsEqualTo(408.dp)
        compose.runOnIdle { assertEquals(4, fixture.renderedColumns.value) }
        fallback(3).assertDoesNotExist()

        compose.runOnIdle { fontScale.value = 1.5f }
        columnChoice(4).assertIsSelected()
        fallback(2).performScrollTo().assertIsDisplayed()
        compose.runOnIdle { fontScale.value = 1f }
        columnChoice(4).assertIsSelected()
        compose.runOnIdle { assertEquals(4, fixture.renderedColumns.value) }
        fallback(2).assertDoesNotExist()

        auto.performClick().assertIsSelected()
        compose.runOnIdle { assertEquals(3, fixture.renderedColumns.value) }
        fallback(3).assertDoesNotExist()
    }

    @Test
    fun stableAnchorSurvivesLayoutChangesAndRestorationAndFoldersKeepTheirOwnPosition() {
        val fixture = Fixture()
        val restoration = StateRestorationTester(compose)
        restoration.setContent { fixture.Content() }
        val anchor = "Root 60"
        collection().performScrollToIndex(60)
        val anchoredRow = compose.onNode(hasText(anchor) and hasClickAction()).assertIsDisplayed()
        val standardHeight = anchoredRow.fetchSemanticsNode().boundsInRoot.height
        compose.runOnIdle { fixture.presentation.value = LibraryViewOption.COMPACT_LIST }
        assertTrue(anchoredRow.fetchSemanticsNode().boundsInRoot.height < standardHeight)

        for (option in listOf(LibraryViewOption.GRID_3, LibraryViewOption.ADAPTIVE_GRID)) {
            compose.runOnIdle { fixture.presentation.value = option }
            compose.onNodeWithText(anchor).assertIsDisplayed()
        }
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(anchor).assertIsDisplayed()

        compose.onNode(hasText(anchor) and hasClickAction()).performClick()
        compose.runOnIdle { assertEquals(60L, fixture.selectedPlaylistId) }
        val detailBack = compose.onNodeWithContentDescription(compose.activity.getString(R.string.common_back))
        detailBack.assertIsDisplayed()
        val emptyMessage = compose.activity.getString(R.string.playlist_empty_detail)
        collection().performScrollToNode(hasText(emptyMessage))
        compose.onNodeWithText(emptyMessage).assertIsDisplayed()
        detailBack.performClick()
        anchoredRow.assertIsDisplayed()

        collection().performScrollToIndex(0)
        val travelFolder = compose.onNode(hasText("Travel") and hasClickAction())
        travelFolder.performClick()
        collection().performScrollToIndex(45)
        compose.onNodeWithText("Trip 46").assertIsDisplayed()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.playlist_folder_back)).performClick()
        travelFolder.assertIsDisplayed().performClick()
        compose.onNodeWithText("Trip 46").assertIsDisplayed()
    }

    @Test
    fun thumbDragsThroughPlaylistListsAndGridsAndStaysAboveBottomControls() {
        val fixture = Fixture()
        compose.setContent { fixture.Content() }
        for (option in listOf(
            LibraryViewOption.LIST, LibraryViewOption.COMPACT_LIST,
            LibraryViewOption.ADAPTIVE_GRID, LibraryViewOption.GRID_4
        )) {
            compose.runOnIdle { fixture.presentation.value = option }
            collection().performScrollToIndex(0)
            verifyThumbTraversal("Root 200")
        }
        compose.runOnIdle { fixture.width.value = 360.dp }
        collection().performScrollToIndex(0)
        verifyThumbTraversal("Root 200")

        compose.runOnIdle { fixture.width.value = 400.dp }
        collection().performScrollToIndex(0)
        compose.onNode(hasText("Travel") and hasClickAction()).performClick()
        // Wait for the new folder viewport while Compose can still advance frames.
        compose.onNode(hasText("Trip 1") and hasClickAction()).assertIsDisplayed()
        verifyThumbTraversal("Trip 100")

        compose.runOnIdle { fixture.showLongCollections.value = false }
        compose.onNodeWithText("Trip 1").assertIsDisplayed()
        compose.playlistScrollThumb().assertDoesNotExist()
    }

    @Test
    fun denseGridShowsCountsTypesAndOverflowForManualSmartAndGeneratedPlaylists() {
        val fixture = Fixture()
        fixture.presentation.value = LibraryViewOption.GRID_4
        compose.setContent { fixture.Content() }
        val resources = compose.activity.resources
        for (id in 1..3) {
            compose.onNode(hasText("Root $id") and hasText(resources.getQuantityString(R.plurals.song_count, id, id)))
                .assertIsDisplayed()
            compose.onNodeWithContentDescription(resources.getString(R.string.playlist_more_options_for, "Root $id"))
                .assertIsDisplayed()
        }
        compose.onNode(hasText("Root 2") and hasText(resources.getString(R.string.smart_playlist_collection_smart)))
            .assertIsDisplayed()
        compose.onNode(hasText("Root 3") and hasText(resources.getString(R.string.playlist_collection_generated)))
            .assertIsDisplayed()
    }

    @Test
    fun playlistTrackScrollbarTraversesTheDisplayedOrderWithoutPlayingOrRemovingSongs() {
        val songs = (1L..240L).reversed().map { id ->
            Song(id, "Track $id", "Artist", "Album", 0, 150_000L, Uri.parse("content://track/$id"), "", "", null)
        }
        val rows = songs.mapIndexed { index, song ->
            PlaylistSong(song.id, 1L, "media:${song.id}", index, song.title, song.artist, song.album, song.duration)
        }
        var actions = 0
        compose.setContent {
            MaterialTheme {
                PlaylistSongList(
                    playlistSongs = songs,
                    playlistSongRows = rows,
                    currentSongId = null,
                    recentlyAddedSongIds = emptySet(),
                    favoriteMembershipKeys = emptySet(),
                    onSongClick = { _, _ -> actions++ },
                    onPlayNextClick = { actions++ },
                    onAddToQueueClick = { actions++ },
                    onToggleFavoriteClick = { actions++ },
                    onRemovePlaylistSongClick = { actions++ },
                    onEditSongTagsClick = { actions++ },
                    headerContent = { Text("Playlist header", Modifier.height(100.dp)) },
                    bottomContentPadding = 24.dp,
                    modifier = Modifier.size(360.dp, 500.dp)
                )
            }
        }
        verifyThumbTraversal("Track 1")
        compose.runOnIdle { assertTrue(actions == 0) }
    }

    private fun collection() = compose.onNode(hasScrollToIndexAction())

    private fun verifyThumbTraversal(lastItem: String) {
        val scrollable = collection()
        scrollable.assertIsDisplayed()
        val insetPx = 24f * compose.activity.resources.displayMetrics.density
        compose.mainClock.autoAdvance = false
        try {
            compose.revealPlaylistScrollThumb(scrollable)
            val viewport = scrollable.fetchSemanticsNode().boundsInRoot
            val thumb = compose.playlistScrollThumb().fetchSemanticsNode().boundsInRoot
            assertTrue(thumb.bottom <= viewport.bottom - insetPx + 1f)
            val travel = viewport.height - insetPx - thumb.height
            assertTrue("The scrollbar needs positive travel", travel > 0f)
            compose.dragPlaylistScrollThumb(viewport.top + travel / 2f + thumb.height / 2f)
            val middle = compose.playlistScrollThumb().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
            assertTrue(middle.current in 0.35f..0.65f)
            compose.dragPlaylistScrollThumb(viewport.top + 1f)
            val start = compose.playlistScrollThumb().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
            assertTrue(start.current <= 0.05f)
            compose.dragPlaylistScrollThumb(viewport.bottom - insetPx - 1f)
            compose.onNodeWithText(lastItem).assertIsDisplayed()
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private class Fixture {
        val presentation = mutableStateOf(LibraryViewOption.LIST)
        val width = mutableStateOf(400.dp)
        val renderedColumns = mutableStateOf<Int?>(null)
        val showLongCollections = mutableStateOf(true)
        private val selectedPlaylist = mutableStateOf<Playlist?>(null)
        val selectedPlaylistId: Long? get() = selectedPlaylist.value?.playlistId
        private val playlists = (1L..200L).map {
            Playlist(
                it,
                "Root $it",
                songCount = if (it <= 3L) it.toInt() else 0,
                modifiedAt = 1000 - it,
                type = if (it in 2L..3L) PlaylistType.SMART else PlaylistType.MANUAL,
                membershipBehavior = when (it) {
                    2L -> PlaylistMembershipBehavior.USER_SMART_LIVE
                    3L -> PlaylistMembershipBehavior.GENERATED_SMART_SNAPSHOT
                    else -> PlaylistMembershipBehavior.MANUAL
                }
            )
        } +
            (1L..100L).map { Playlist(it + 200, "Trip $it", 0, folderId = 1L, modifiedAt = 1000 - it) }
        private val folders = listOf(PlaylistFolder(1L, "Travel", 100, 0L, 0L))

        @Composable
        fun Content() {
            MaterialTheme {
                val selected = selectedPlaylist.value
                PlaylistsTabContent(
                    songs = emptyList(),
                    playlists = if (showLongCollections.value) playlists else playlists.filter { it.playlistId in listOf(1L, 201L) },
                    playlistFolders = folders,
                    selectedPlaylistId = selected?.playlistId,
                    selectedPlaylistStateId = selected?.playlistId,
                    selectedPlaylistName = selected?.name.orEmpty(),
                    selectedPlaylistSongs = emptyList(),
                    isSelectedPlaylistLoading = false,
                    currentSong = null,
                    recentlyAddedSongIds = emptySet(),
                    favoriteMembershipKeys = emptySet(),
                    onCreatePlaylistClick = {},
                    onCreateFolderClick = {},
                    onRenameFolderClick = { _, _ -> },
                    onDeleteFolderClick = {},
                    onMovePlaylistClick = { _, _ -> },
                    onPlaylistClick = { selectedPlaylist.value = it },
                    onRenamePlaylistClick = { _, _ -> },
                    onDeletePlaylistClick = {},
                    onExportPlaylistClick = {},
                    onAddPlaylistToQueueClick = {},
                    onImportPlaylistClick = {},
                    onChangePlaylistArtwork = { _, _ -> },
                    onResetPlaylistArtwork = {},
                    onBackFromPlaylist = { selectedPlaylist.value = null },
                    onPlaySongsClick = { _, _ -> },
                    onSongClick = { _, _ -> },
                    onPlayNextClick = {},
                    onAddToQueueClick = {},
                    onToggleFavoriteClick = {},
                    onRemovePlaylistSongClick = {},
                    onReorderPlaylistSongs = { _, _ -> },
                    onAddSongsToCurrentPlaylistClick = { _, _ -> },
                    onEditSongTagsClick = {},
                    presentation = presentation.value,
                    bottomContentPadding = 24.dp,
                    modifier = Modifier.size(width.value, 520.dp),
                    onGridColumnsChanged = { renderedColumns.value = it }
                )
            }
        }
    }
}

internal fun ComposeContentTestRule.playlistScrollThumb() =
    onNodeWithTag("library_fast_scroll_thumb", useUnmergedTree = true)

/** The caller holds the test clock so the shared scrollbar's auto-hide timer is deterministic. */
internal fun ComposeContentTestRule.revealPlaylistScrollThumb(scrollable: SemanticsNodeInteraction, towardStart: Boolean = false) {
    scrollable.performTouchInput {
        down(Offset(center.x, height * if (towardStart) 0.25f else 0.75f))
        moveBy(Offset(0f, height * if (towardStart) 0.4f else -0.4f), delayMillis = 180L)
    }
    mainClock.advanceTimeBy(96L)
    scrollable.performTouchInput {
        advanceEventTime(100L)
        up()
    }
    mainClock.advanceTimeBy(96L)
    playlistScrollThumb().assertIsDisplayed()
}

internal fun ComposeContentTestRule.dragPlaylistScrollThumb(destinationRootY: Float) {
    val thumb = playlistScrollThumb()
    val bounds = thumb.fetchSemanticsNode().boundsInRoot
    thumb.performTouchInput {
        down(center)
        moveTo(Offset(center.x, destinationRootY - bounds.top))
        up()
    }
    mainClock.advanceTimeBy(96L)
    waitForIdle()
}
