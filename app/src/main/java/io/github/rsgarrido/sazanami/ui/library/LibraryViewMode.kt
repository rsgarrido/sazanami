package io.github.rsgarrido.sazanami.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.ui.AppShellIconButton
import io.github.rsgarrido.sazanami.ui.AppShellAccent
import io.github.rsgarrido.sazanami.ui.AppShellIcons
import io.github.rsgarrido.sazanami.ui.AppShellTypography

enum class LibraryViewMode(val storageValue: String) {
    LIST("list"),
    GRID("grid");

    fun toggled(): LibraryViewMode {
        return if (this == LIST) GRID else LIST
    }

    companion object {
        fun fromStorageValue(value: String?): LibraryViewMode {
            return entries.firstOrNull { mode -> mode.storageValue == value } ?: LIST
        }
    }
}

enum class LibraryViewCategory(val storageKey: String) {
    SONGS("songs_view_mode"),
    ALBUMS("albums_view_mode"),
    ARTISTS("artists_view_mode"),
    PLAYLISTS("playlists_view_mode")
}

object LibraryGridColumns {
    const val DEFAULT = 2
    val supported = 2..5

    fun normalize(value: Int): Int {
        return if (value in supported) value else DEFAULT
    }
}

enum class LibraryViewOption(
    val viewMode: LibraryViewMode,
    val gridColumnCount: Int?
) {
    LIST(LibraryViewMode.LIST, null),
    GRID_2(LibraryViewMode.GRID, 2),
    GRID_3(LibraryViewMode.GRID, 3),
    GRID_4(LibraryViewMode.GRID, 4),
    GRID_5(LibraryViewMode.GRID, 5),
    COMPACT_LIST(LibraryViewMode.LIST, null),
    ADAPTIVE_GRID(LibraryViewMode.GRID, null);

    val storageValue: String get() = when (this) {
        LIST -> "list"
        COMPACT_LIST -> "compact_list"
        ADAPTIVE_GRID -> "adaptive_grid"
        else -> "grid_$gridColumnCount"
    }

    companion object {
        fun storedPlaylistOption(value: String?): LibraryViewOption? =
            playlistViewOptions.firstOrNull { it.storageValue == value }

        fun storedPlaylistGridOption(value: String?): LibraryViewOption? =
            playlistGridViewOptions.firstOrNull { it.storageValue == value }

        fun playlistFromStorage(value: String?, legacyMode: LibraryViewMode): LibraryViewOption =
            storedPlaylistOption(value)
                ?: if (legacyMode == LibraryViewMode.GRID) ADAPTIVE_GRID else LIST
    }
}

internal val playlistViewOptions = listOf(
    LibraryViewOption.LIST, LibraryViewOption.COMPACT_LIST, LibraryViewOption.ADAPTIVE_GRID,
    LibraryViewOption.GRID_2, LibraryViewOption.GRID_3, LibraryViewOption.GRID_4
)
private val playlistGridViewOptions = playlistViewOptions.filter { it.viewMode == LibraryViewMode.GRID }

private val standardLibraryViewOptions =
    LibraryViewOption.entries.filter { it == LibraryViewOption.LIST || it.gridColumnCount != null }

internal fun libraryViewOptions(playlists: Boolean): List<LibraryViewOption> =
    if (playlists) playlistViewOptions else standardLibraryViewOptions

@Composable
internal fun LibraryViewOption.displayLabel(): String = when (this) {
    LibraryViewOption.ADAPTIVE_GRID -> stringResource(R.string.library_view_grid_responsive)
    LibraryViewOption.LIST -> stringResource(R.string.library_view_list)
    LibraryViewOption.COMPACT_LIST -> stringResource(R.string.library_view_compact_list)
    else -> stringResource(R.string.library_view_grid_columns, gridColumnCount ?: 0)
}

fun LibraryTab.viewCategory(): LibraryViewCategory? {
    return when (this) {
        LibraryTab.SONGS,
        LibraryTab.FAVORITES,
        LibraryTab.RATED,
        LibraryTab.RECENTLY_ADDED -> LibraryViewCategory.SONGS
        LibraryTab.ALBUMS -> LibraryViewCategory.ALBUMS
        LibraryTab.ARTISTS -> LibraryViewCategory.ARTISTS
        LibraryTab.PLAYLISTS -> LibraryViewCategory.PLAYLISTS
        LibraryTab.FOLDERS,
        LibraryTab.GENRES -> null
        else -> null
    }
}

@Composable
fun LibraryViewOptionsButton(
    viewMode: LibraryViewMode,
    gridColumnCount: Int,
    playlistPresentation: LibraryViewOption? = null,
    onClick: () -> Unit
) {
    val preferredColumns = playlistPresentation?.gridColumnCount
    val description = when (playlistPresentation) {
        LibraryViewOption.COMPACT_LIST -> stringResource(R.string.library_view_current_compact_list)
        LibraryViewOption.ADAPTIVE_GRID -> stringResource(R.string.library_view_current_responsive_grid)
        else -> when {
            preferredColumns != null -> stringResource(R.string.playlist_grid_preferred_columns, preferredColumns)
            viewMode == LibraryViewMode.LIST -> stringResource(R.string.library_view_current_list)
            else -> stringResource(R.string.library_view_current_grid_columns, gridColumnCount)
        }
    }
    AppShellIconButton(
        onClick = onClick,
        imageVector = if (viewMode == LibraryViewMode.LIST) {
            AppShellIcons.ListView
        } else {
            AppShellIcons.GridView
        },
        contentDescription = description,
        accented = true
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryViewOptionsSheet(
    viewMode: LibraryViewMode,
    gridColumnCount: Int,
    playlistPresentation: LibraryViewOption? = null,
    rememberedPlaylistGrid: LibraryViewOption = LibraryViewOption.ADAPTIVE_GRID,
    renderedPlaylistColumns: Int? = null,
    onOptionSelected: (LibraryViewOption) -> Unit,
    onDismissRequest: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 10.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .then(if (playlistPresentation != null) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(start = 16.dp, end = 16.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text(
                text = stringResource(R.string.library_view_options),
                style = AppShellTypography.Eyebrow,
                color = AppShellAccent,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
            )

            if (playlistPresentation != null) {
                PlaylistViewOptions(
                    presentation = playlistPresentation,
                    rememberedGrid = rememberedPlaylistGrid,
                    renderedColumns = renderedPlaylistColumns,
                    onOptionSelected = onOptionSelected
                )
            } else {
                standardLibraryViewOptions.forEach { option ->
                    LibraryViewOptionRow(
                        option = option,
                        label = option.displayLabel(),
                        isSelected = option.viewMode == viewMode &&
                            (option.gridColumnCount == null || option.gridColumnCount == gridColumnCount),
                        onClick = { onOptionSelected(option) }
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaylistViewOptions(
    presentation: LibraryViewOption,
    rememberedGrid: LibraryViewOption,
    renderedColumns: Int?,
    onOptionSelected: (LibraryViewOption) -> Unit
) {
    val isGrid = presentation.viewMode == LibraryViewMode.GRID
    FlowRow(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        PlaylistViewChoice(
            label = stringResource(R.string.library_view_list),
            isSelected = presentation == LibraryViewOption.LIST,
            icon = AppShellIcons.ListView
        ) { onOptionSelected(LibraryViewOption.LIST) }
        PlaylistViewChoice(
            label = stringResource(R.string.library_view_compact_list),
            isSelected = presentation == LibraryViewOption.COMPACT_LIST,
            icon = Icons.AutoMirrored.Filled.FormatListBulleted
        ) { onOptionSelected(LibraryViewOption.COMPACT_LIST) }
        PlaylistViewChoice(
            label = stringResource(R.string.playlist_view_grid),
            isSelected = isGrid,
            icon = AppShellIcons.GridView
        ) {
            if (!isGrid) onOptionSelected(rememberedGrid)
        }
    }
    if (isGrid) {
        Text(
            stringResource(R.string.playlist_view_columns),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(start = 4.dp, top = 5.dp).semantics { heading() }
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            playlistGridViewOptions.forEach { option ->
                val label = option.gridColumnCount?.let { stringResource(R.string.playlist_view_column_number, it) }
                    ?: stringResource(R.string.playlist_view_columns_auto)
                PlaylistViewChoice(label, presentation == option) { onOptionSelected(option) }
            }
        }
        val preferred = presentation.gridColumnCount
        if (preferred != null && renderedColumns != null && preferred != renderedColumns) {
            Text(
                pluralStringResource(R.plurals.playlist_view_rendered_columns, renderedColumns, renderedColumns),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
    }
}

@Composable
private fun PlaylistViewChoice(
    label: String,
    isSelected: Boolean,
    icon: ImageVector? = null,
    onClick: () -> Unit
) {
    Surface(
        selected = isSelected,
        onClick = onClick,
        modifier = Modifier.sizeIn(minWidth = if (icon == null) 56.dp else 76.dp, minHeight = 48.dp)
            .semantics { role = Role.RadioButton },
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) AppShellAccent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            if (isSelected) 2.dp else 1.dp,
            if (isSelected) AppShellAccent else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
        ) {
            icon?.let {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = if (isSelected) AppShellAccent else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
            )
        }
    }
}

@Composable
private fun LibraryViewOptionRow(
    option: LibraryViewOption,
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val icon: ImageVector = if (option.viewMode == LibraryViewMode.LIST) {
        AppShellIcons.ListView
    } else {
        AppShellIcons.GridView
    }

    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().semantics { selected = isSelected },
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) {
            AppShellAccent.copy(alpha = 0.14f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            1.dp,
            if (isSelected) {
                AppShellAccent.copy(alpha = 0.62f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.54f)
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = if (isSelected) {
                    AppShellAccent
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            Text(
                text = label,
                style = AppShellTypography.SongTitle,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (isSelected) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = stringResource(R.string.core_selected),
                    modifier = Modifier.size(20.dp),
                    tint = AppShellAccent
                )
            }
        }
    }
}
