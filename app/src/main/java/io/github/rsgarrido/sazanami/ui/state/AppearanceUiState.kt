package io.github.rsgarrido.sazanami.ui.state

import io.github.rsgarrido.sazanami.data.PocketHorizonAppearance
import io.github.rsgarrido.sazanami.data.PlayerTheme
import io.github.rsgarrido.sazanami.data.TabletLandscapeTheme
import io.github.rsgarrido.sazanami.data.PocketAdvanceAppearance
import io.github.rsgarrido.sazanami.player.replaygain.ReplayGainMode
import io.github.rsgarrido.sazanami.ui.library.LibraryGridColumns
import io.github.rsgarrido.sazanami.ui.library.LibraryViewMode
import io.github.rsgarrido.sazanami.ui.library.LibraryViewOption
import io.github.rsgarrido.sazanami.ui.library.LibraryViewCategory
import io.github.rsgarrido.sazanami.ui.library.LibraryTab
import io.github.rsgarrido.sazanami.ui.library.viewCategory
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkTransitionStyle
import io.github.rsgarrido.sazanami.ui.player.modern.ModernPlayerAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.ModernLandscapeLayout
import io.github.rsgarrido.sazanami.ui.player.theme.PlayerThemeTokens
import io.github.rsgarrido.sazanami.ui.player.theme.defaultTokens

data class PlayerAppearanceUiState(
    val selectedTheme: PlayerTheme = PlayerTheme.DEFAULT,
    val tabletLandscapeTheme: TabletLandscapeTheme = TabletLandscapeTheme.NORMAL_PLAYER,
    val pocketAdvanceAppearance: PocketAdvanceAppearance = PocketAdvanceAppearance.Default,
    val pocketHorizonAppearance: PocketHorizonAppearance = PocketHorizonAppearance.Default,
    val themeTokens: PlayerThemeTokens = PlayerTheme.DEFAULT.defaultTokens(),
    val modernArtworkTransitionStyle: ModernArtworkTransitionStyle =
        ModernArtworkTransitionStyle.SLIDE,
    val legacyModernPlayerAppearance: ModernPlayerAppearance = ModernPlayerAppearance.Default,
    val modernLandscapeLayout: ModernLandscapeLayout = ModernLandscapeLayout.BALANCED,
    val replayGainMode: ReplayGainMode = ReplayGainMode.OFF,
    val isLoaded: Boolean = false
)

data class LibraryCategoryAppearance(
    val viewMode: LibraryViewMode = LibraryViewMode.LIST,
    val gridColumnCount: Int = LibraryGridColumns.DEFAULT,
    private val playlistOption: LibraryViewOption? = null,
    private val playlistGridOption: LibraryViewOption? = null
) {
    val playlistPresentation: LibraryViewOption
        get() = playlistOption ?: LibraryViewOption.playlistFromStorage(null, viewMode)

    val rememberedPlaylistGrid: LibraryViewOption
        get() = playlistPresentation.takeIf { it.viewMode == LibraryViewMode.GRID }
            ?: playlistGridOption ?: LibraryViewOption.ADAPTIVE_GRID
}

data class LibraryAppearanceUiState(
    val songs: LibraryCategoryAppearance = LibraryCategoryAppearance(),
    val albums: LibraryCategoryAppearance = LibraryCategoryAppearance(),
    val artists: LibraryCategoryAppearance = LibraryCategoryAppearance(),
    val playlists: LibraryCategoryAppearance = LibraryCategoryAppearance(),
    val isLoaded: Boolean = false
)

fun LibraryAppearanceUiState.category(category: LibraryViewCategory): LibraryCategoryAppearance =
    when (category) {
        LibraryViewCategory.SONGS -> songs
        LibraryViewCategory.ALBUMS -> albums
        LibraryViewCategory.ARTISTS -> artists
        LibraryViewCategory.PLAYLISTS -> playlists
    }

fun LibraryAppearanceUiState.modeFor(tab: LibraryTab): LibraryViewMode =
    tab.viewCategory()?.let(::category)?.viewMode ?: LibraryViewMode.LIST

fun LibraryAppearanceUiState.gridColumnCountFor(tab: LibraryTab): Int =
    tab.viewCategory()?.let(::category)?.gridColumnCount ?: LibraryGridColumns.DEFAULT
