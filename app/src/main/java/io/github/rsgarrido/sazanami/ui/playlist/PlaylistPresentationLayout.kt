package io.github.rsgarrido.sazanami.ui.playlist

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.ui.centeredContentWidth
import io.github.rsgarrido.sazanami.ui.library.LibraryFastScrollOptions
import io.github.rsgarrido.sazanami.ui.library.LibraryFastScrollViewport
import io.github.rsgarrido.sazanami.ui.library.LibraryViewMode
import io.github.rsgarrido.sazanami.ui.library.LibraryViewOption
import io.github.rsgarrido.sazanami.ui.library.exactLibraryGridMaximumWidth
import io.github.rsgarrido.sazanami.ui.readableContentWidth
import kotlinx.coroutines.flow.collect

internal val PlaylistGridPadding = 8.dp
internal val PlaylistGridSpacing = 8.dp

internal data class PlaylistGridSizing(val columns: Int, val dense: Boolean)

internal fun Density.resolvePlaylistGrid(availableWidth: Dp, preferredColumns: Int?): PlaylistGridSizing {
    if (!availableWidth.value.isFinite() || availableWidth <= 0.dp) {
        return PlaylistGridSizing(1, dense = preferredColumns != null)
    }
    val fontFactor = fontScale.coerceAtLeast(1f)
    val standardTile = PlaylistGridLayout.minimumTileWidth * fontFactor
    val width = (availableWidth.roundToPx() - PlaylistGridPadding.roundToPx() * 2).coerceAtLeast(0)
    val spacing = PlaylistGridSpacing.roundToPx()
    fun fitting(minTile: Dp): Int =
        ((width + spacing) / (minTile.roundToPx() + spacing).coerceAtLeast(1)).coerceAtLeast(1)

    val columns = if (preferredColumns != null) {
        preferredColumns.coerceIn(1, fitting(88.dp * fontFactor))
    } else {
        // Allow compact tiles up to three columns and use standard sizing for higher densities.
        maxOf(fitting(standardTile), fitting(116.dp * fontFactor).coerceAtMost(3))
    }
    val tileWidth = (width - spacing * (columns - 1)) / columns
    return PlaylistGridSizing(columns, dense = tileWidth < standardTile.roundToPx())
}

internal fun playlistAnchorIndex(keys: List<String>, anchor: String?, previousIndex: Int): Int =
    anchor?.let(keys::indexOf)?.takeIf { it >= 0 } ?: previousIndex.coerceIn(0, keys.lastIndex.coerceAtLeast(0))

@Composable
internal fun PlaylistCollectionViewport(
    presentation: LibraryViewOption,
    sortKey: String,
    itemKeys: List<String>,
    bottomInset: Dp,
    modifier: Modifier,
    onGridColumnsChanged: (Int?) -> Unit,
    list: @Composable (LazyListState) -> Unit,
    grid: @Composable (LazyGridState, PlaylistGridSizing) -> Unit
) {
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val density = LocalDensity.current
    val gridMode = presentation.viewMode == LibraryViewMode.GRID
    val options = LibraryFastScrollOptions(bottomInset, stringResource(R.string.playlist_fast_scroll))
    var anchorKey by rememberSaveable { mutableStateOf<String?>(null) }
    var anchorIndex by rememberSaveable { mutableIntStateOf(0) }
    var previousSort by rememberSaveable { mutableStateOf(sortKey) }
    var previousLayout by rememberSaveable { mutableStateOf<String?>(null) }
    val reportGridColumns by rememberUpdatedState(onGridColumnsChanged)
    DisposableEffect(Unit) { onDispose { reportGridColumns(null) } }

    BoxWithConstraints(modifier) {
        val configuredWidth = presentation.gridColumnCount?.let {
            exactLibraryGridMaximumWidth(it, PlaylistGridSpacing, PlaylistGridPadding)
        }
        val sizing = density.resolvePlaylistGrid(
            configuredWidth?.coerceAtMost(maxWidth) ?: maxWidth, presentation.gridColumnCount
        )
        SideEffect { reportGridColumns(sizing.columns.takeIf { gridMode }) }
        val layoutKey = if (gridMode) "${presentation.storageValue}:${sizing.columns}" else presentation.storageValue
        LaunchedEffect(layoutKey, sortKey) {
            if (sortKey != previousSort || previousLayout != null && previousLayout != layoutKey) {
                val index = if (sortKey != previousSort) 0 else playlistAnchorIndex(itemKeys, anchorKey, anchorIndex)
                if (gridMode) gridState.scrollToItem(index) else listState.scrollToItem(index)
            }
            previousSort = sortKey
            previousLayout = layoutKey
            snapshotFlow {
                if (gridMode) {
                    val index = gridState.firstVisibleItemIndex
                    gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.key to index
                } else {
                    val index = listState.firstVisibleItemIndex
                    listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.key to index
                }
            }.collect { (key, index) ->
                if (key is String) {
                    anchorKey = key
                    anchorIndex = index
                }
            }
        }
        if (gridMode) {
            LibraryFastScrollViewport(
                state = gridState, columns = sizing.columns, enabled = true,
                modifier = (configuredWidth?.let { Modifier.centeredContentWidth(it) } ?: Modifier).fillMaxSize(),
                sessionKey = sortKey, options = options
            ) { grid(gridState, sizing) }
        } else {
            LibraryFastScrollViewport(
                state = listState, enabled = true, modifier = Modifier.readableContentWidth().fillMaxSize(),
                sessionKey = sortKey, options = options
            ) { list(listState) }
        }
    }
}
