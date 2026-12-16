package io.github.rsgarrido.sazanami.ui.home

import androidx.annotation.PluralsRes
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.Playlist
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.recentlyAddedShelfSongs
import io.github.rsgarrido.sazanami.ui.AppShellTypography
import io.github.rsgarrido.sazanami.ui.AppShellIconButton
import io.github.rsgarrido.sazanami.ui.MusicScreenHeader
import io.github.rsgarrido.sazanami.ui.library.LibraryTab
import io.github.rsgarrido.sazanami.mediaaccess.MediaAccessState
import io.github.rsgarrido.sazanami.ui.EmptyLibraryNotice
import io.github.rsgarrido.sazanami.ui.LibraryErrorNotice
import io.github.rsgarrido.sazanami.ui.LibraryLoadingNotice
import io.github.rsgarrido.sazanami.ui.MediaAccessNotice

private const val HomeSectionFadeDurationMillis = 180
private const val HomeSectionPlacementDurationMillis = 220

@Composable
internal fun HomeScreen(
    mediaAccessState: MediaAccessState,
    isLibraryLoading: Boolean,
    libraryErrorMessage: String?,
    onRequestAudioAccess: () -> Unit,
    onRequestArtworkAccess: () -> Unit,
    onOpenAppSettings: () -> Unit,
    recentlyPlayedSongs: List<Song>,
    recentlyAddedSongs: List<Song>,
    favoriteSongs: List<Song>,
    currentSongId: Long?,
    songCount: Int,
    albumCount: Int,
    artistCount: Int,
    playlistCount: Int,
    onSettingsClick: () -> Unit,
    onStatisticsClick: () -> Unit,
    onOpenLibrary: (LibraryTab) -> Unit,
    onPinnedSongClick: (Song) -> Unit,
    onPinnedAlbumClick: (String) -> Unit,
    onPinnedArtistClick: (String) -> Unit,
    onPinnedPlaylistClick: (Playlist) -> Unit,
    onRecentlyPlayedSongClick: (Song) -> Unit,
    onRecentlyAddedSongClick: (Song) -> Unit,
    onFavoriteSongClick: (Song) -> Unit,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    bottomContentPadding: Dp = 24.dp
) {
    val visibleRecentlyPlayedSongs = recentlyPlayedSongs
        .filterNot { song -> song.id == currentSongId }
        .ifEmpty { recentlyPlayedSongs }
    val homePinUi = LocalHomePinUi.current
    val showRecentlyAdded = homePinUi.showRecentlyAddedOnHome
    val visibleRecentlyAddedSongs = remember(recentlyAddedSongs, showRecentlyAdded) {
        if (showRecentlyAdded) recentlyAddedShelfSongs(recentlyAddedSongs) else emptyList()
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomContentPadding),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item(key = "home-header") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HomeHeader(
                    onStatisticsClick = onStatisticsClick,
                    onSettingsClick = onSettingsClick,
                    modifier = Modifier.statusBarsPadding()
                )

                HomeStatistics(songCount, albumCount, artistCount, playlistCount)
            }
        }

        if (!mediaAccessState.hasAudioAccess) {
            item(key = "home-library-status") {
                MediaAccessNotice(
                    state = mediaAccessState,
                    onRequestAudioAccess = onRequestAudioAccess,
                    onRequestArtworkAccess = onRequestArtworkAccess,
                    onOpenAppSettings = onOpenAppSettings,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
        } else if (isLibraryLoading) {
            item(key = "home-library-status") {
                LibraryLoadingNotice(modifier = Modifier.padding(horizontal = 16.dp))
            }
        } else if (libraryErrorMessage != null) {
            item(key = "home-library-status") {
                LibraryErrorNotice(
                    message = libraryErrorMessage,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
        } else if (songCount == 0) {
            item(key = "home-library-status") {
                EmptyLibraryNotice(modifier = Modifier.padding(horizontal = 16.dp))
            }
        } else if (!mediaAccessState.hasArtworkAccess) {
            item(key = "home-library-status") {
                MediaAccessNotice(
                    state = mediaAccessState,
                    onRequestAudioAccess = onRequestAudioAccess,
                    onRequestArtworkAccess = onRequestArtworkAccess,
                    onOpenAppSettings = onOpenAppSettings,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
        }

        if (homePinUi.pins.isNotEmpty()) {
            item(key = "home-pinned") {
                HomePinnedShelf(
                    pins = homePinUi.pins,
                    onSongClick = onPinnedSongClick,
                    onAlbumClick = onPinnedAlbumClick,
                    onArtistClick = onPinnedArtistClick,
                    onPlaylistClick = onPinnedPlaylistClick,
                    modifier = homeSectionItemMotion()
                )
            }
        }

        if (visibleRecentlyPlayedSongs.isNotEmpty()) {
            item(key = "home-recently-played") {
                HomeRecentlyPlayedShelf(
                    songs = visibleRecentlyPlayedSongs.take(8),
                    onSeeAllClick = {
                        onOpenLibrary(LibraryTab.RECENTLY_PLAYED)
                    },
                    onSongClick = onRecentlyPlayedSongClick,
                    modifier = homeSectionItemMotion()
                )
            }
        }

        if (visibleRecentlyAddedSongs.isNotEmpty()) {
            item(key = "home-recently-added") {
                HomeRecentlyAddedShelf(
                    songs = visibleRecentlyAddedSongs,
                    onSeeAllClick = { onOpenLibrary(LibraryTab.RECENTLY_ADDED) },
                    onSongClick = onRecentlyAddedSongClick,
                    modifier = homeSectionItemMotion()
                )
            }
        }

        if (favoriteSongs.isNotEmpty()) {
            item(key = "home-favorites") {
                HomeFavoritesShelf(
                    songs = favoriteSongs.take(8),
                    onSeeAllClick = {
                        onOpenLibrary(LibraryTab.FAVORITES)
                    },
                    onSongClick = onFavoriteSongClick,
                    modifier = homeSectionItemMotion()
                )
            }
        }

        if (mediaAccessState.hasAudioAccess && songCount > 0 && recentlyPlayedSongs.isEmpty() &&
            visibleRecentlyAddedSongs.isEmpty() &&
            favoriteSongs.isEmpty() && homePinUi.pins.isEmpty()
        ) {
            item(key = "home-empty-history") {
                Text(
                    text = stringResource(R.string.home_empty_history),
                    modifier = homeSectionItemMotion()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun LazyItemScope.homeSectionItemMotion(): Modifier = Modifier.animateItem(
    fadeInSpec = tween(durationMillis = HomeSectionFadeDurationMillis),
    placementSpec = tween(
        durationMillis = HomeSectionPlacementDurationMillis,
        easing = FastOutSlowInEasing
    ),
    fadeOutSpec = tween(durationMillis = HomeSectionFadeDurationMillis)
)

@Composable
internal fun HomeHeader(
    onStatisticsClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    MusicScreenHeader(
        title = stringResource(R.string.app_name),
        onSettingsClick = onSettingsClick,
        modifier = modifier,
        viewModeAction = {
            AppShellIconButton(
                onClick = onStatisticsClick,
                imageVector = Icons.Rounded.QueryStats,
                contentDescription = stringResource(
                    R.string.statistics_home_button_description
                ),
                accented = true
            )
        }
    )
}

@Composable
internal fun HomeStatistics(songCount: Int, albumCount: Int, artistCount: Int, playlistCount: Int) {
    val statistics = listOf(
        R.plurals.song_label to songCount,
        R.plurals.album_label to albumCount,
        R.plurals.artist_label to artistCount,
        R.plurals.playlist_label to playlistCount
    )
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val columns = homeStatisticsColumns(maxWidth, fontScale)
        Column(
            Modifier.widthIn(max = homeStatisticsMaximumWidth(fontScale)).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            statistics.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { (label, count) ->
                        HomeStatBadge(label, count, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeStatBadge(
    @PluralsRes labelResource: Int,
    count: Int,
    modifier: Modifier = Modifier
) {
    // Use plural category labels for empty collections while displaying the actual count.
    val quantity = if (count == 0) 2 else count
    val (number, label) = pluralStringResource(labelResource, quantity, count).split('\n', limit = 2)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Text(
                text = number,
                style = AppShellTypography.StatNumber,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = label.uppercase(),
                style = AppShellTypography.StatLabel,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
