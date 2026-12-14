package io.github.rsgarrido.sazanami.ui.library

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.Playlist
import io.github.rsgarrido.sazanami.data.PlaylistOrderChange
import io.github.rsgarrido.sazanami.data.PlaylistFolder
import io.github.rsgarrido.sazanami.data.PlaylistSong
import io.github.rsgarrido.sazanami.data.FolderBrowseIndex
import io.github.rsgarrido.sazanami.data.FolderId
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.player.PlaybackShuffleMode
import io.github.rsgarrido.sazanami.ui.playlist.PlaylistsTabContent
import io.github.rsgarrido.sazanami.ui.queue.QueueScreen
import io.github.rsgarrido.sazanami.ui.state.LibrarySelectionEntity

@Composable
internal fun MusicLibraryContent(
    selectedLibraryTab: LibraryTab,
    folderBrowseIndex: FolderBrowseIndex,
    folderBrowseScrollStateHolder: FolderBrowseScrollStateHolder,
    selectedFolderId: FolderId?,
    songs: List<Song>,
    searchQuery: String,
    selectedSongFilterState: LibrarySongFilterState,
    selectedSongSortState: LibrarySortState,
    selectedRatedFilter: RatedSongFilter,
    selectedArtistSortState: LibrarySortState,
    selectedAlbumSortState: LibrarySortState,
    selectedFavoriteSortState: LibrarySortState,
    viewMode: LibraryViewMode,
    gridColumnCount: Int,
    playlistPresentation: LibraryViewOption = LibraryViewOption.playlistFromStorage(null, viewMode),
    onPlaylistGridColumnsChanged: (Int?) -> Unit = {},
    selectedArtistName: String?,
    selectedAlbumKey: String?,
    selectedGenreKey: String?,
    selectedPlaylistId: Long?,
    playlists: List<Playlist>,
    playlistFolders: List<PlaylistFolder>,
    selectedPlaylistStateId: Long?,
    selectedPlaylistName: String,
    selectedPlaylistSongs: List<PlaylistSong>,
    isSelectedPlaylistLoading: Boolean,
    currentSong: Song?,
    recentlyAddedSongIds: Set<Long>,
    favoriteMembershipKeys: Set<String>,
    queuedSongs: List<Song>,
    upcomingSongs: List<Song>,
    isShuffleEnabled: Boolean,
    onSongClick: (Song, List<Song>) -> Unit,
    onPlaySongsClick: (List<Song>, PlaybackShuffleMode) -> Unit,
    onPlayNextClick: (Song) -> Unit,
    onAddToQueueClick: (Song) -> Unit,
    onPlayNextSongsClick: (String, List<Song>) -> Unit,
    onAddSongsToQueueClick: (String, List<Song>) -> Unit,
    onToggleFavoriteClick: (Song) -> Unit,
    onAddToPlaylistClick: (Song) -> Unit,
    onFolderSelected: (FolderId) -> Unit,
    onBackFromFolder: () -> Unit,
    onArtistSelected: (String) -> Unit,
    onBackFromArtist: () -> Unit,
    onAlbumSelected: (String) -> Unit,
    onBackFromAlbum: () -> Unit,
    onGenreSelected: (String) -> Unit,
    onBackFromGenre: () -> Unit,
    onBackFromQueue: () -> Unit,
    onRemoveFromQueueClick: (Int) -> Unit,
    onMoveQueueItemUpClick: (Int) -> Unit,
    onMoveQueueItemDownClick: (Int) -> Unit,
    onClearQueueClick: () -> Unit,
    onCreatePlaylistClick: (Long?) -> Unit,
    onCreatePlaylistFolderClick: (String) -> Unit,
    onRenamePlaylistFolderClick: (PlaylistFolder, String) -> Unit,
    onDeletePlaylistFolderClick: (PlaylistFolder) -> Unit,
    onMovePlaylistToFolderClick: (Playlist, Long?) -> Unit,
    onRenamePlaylistClick: (Playlist, String) -> Unit,
    onPlaylistClick: (Playlist) -> Unit,
    onDeletePlaylistClick: (Playlist) -> Unit,
    onExportPlaylistClick: (Playlist) -> Unit,
    onAddPlaylistToQueueClick: (Playlist) -> Unit,
    onImportPlaylistClick: () -> Unit,
    onChangePlaylistArtwork: (Playlist, Uri) -> Unit,
    onResetPlaylistArtwork: (Playlist) -> Unit,
    onBackFromPlaylist: () -> Unit,
    onRemovePlaylistSongClick: (PlaylistSong) -> Unit,
    onAddSongsToPlaylistClick: (List<Song>) -> Unit,
    onReorderPlaylistSongs: (Long, PlaylistOrderChange) -> Unit,
    onAddSongsToCurrentPlaylistClick: (Playlist, List<Song>) -> Unit,
    onEditAlbumMetadataClick: (LibraryAlbumGroup) -> Unit,
    onEditSongTagsClick: (Song) -> Unit,
    onClearSongFilters: () -> Unit,
    recentlyPlayedSongs: List<Song>,
    recentlyAddedSongs: List<Song>,
    mostPlayedSongs: List<Song>,
    ratingFeaturesEnabled: Boolean = true,
    collectionContentTopPadding: Dp = 0.dp,
    bottomContentPadding: Dp = 0.dp,
    modifier: Modifier = Modifier
) {
    when (selectedLibraryTab) {
        LibraryTab.SONGS -> {
            SongsTabContent(
                songs = songs,
                searchQuery = searchQuery,
                filterState = selectedSongFilterState,
                sortState = selectedSongSortState,
                currentSong = currentSong,
                viewMode = viewMode,
                gridColumnCount = gridColumnCount,
                recentlyAddedSongIds = recentlyAddedSongIds,
                onSongClick = onSongClick,
                onPlayNextClick = onPlayNextClick,
                onAddToQueueClick = onAddToQueueClick,
                favoriteMembershipKeys = favoriteMembershipKeys,
                onToggleFavoriteClick = onToggleFavoriteClick,
                onAddToPlaylistClick = onAddToPlaylistClick,
                onAddSongsToPlaylistClick = onAddSongsToPlaylistClick,
                onEditSongTagsClick = onEditSongTagsClick,
                onClearFilters = onClearSongFilters,
                ratingFeaturesEnabled = ratingFeaturesEnabled,
                bottomContentPadding = bottomContentPadding,
                modifier = modifier
            )
        }

        LibraryTab.RATED -> {
            RatedSongsTabContent(
                songs = songs,
                searchQuery = searchQuery,
                sortState = selectedSongSortState,
                selectedFilter = selectedRatedFilter,
                currentSong = currentSong,
                viewMode = viewMode,
                gridColumnCount = gridColumnCount,
                recentlyAddedSongIds = recentlyAddedSongIds,
                favoriteMembershipKeys = favoriteMembershipKeys,
                onSongClick = onSongClick,
                onPlayNextClick = onPlayNextClick,
                onAddToQueueClick = onAddToQueueClick,
                onToggleFavoriteClick = onToggleFavoriteClick,
                onAddToPlaylistClick = onAddToPlaylistClick,
                onAddSongsToPlaylistClick = onAddSongsToPlaylistClick,
                onEditSongTagsClick = onEditSongTagsClick,
                ratingFeaturesEnabled = ratingFeaturesEnabled,
                bottomContentPadding = bottomContentPadding,
                modifier = modifier
            )
        }

        LibraryTab.ARTISTS -> {
            ArtistsTabContent(
                songs = songs,
                searchQuery = searchQuery,
                selectedArtistName = selectedArtistName,
                sortState = selectedArtistSortState,
                currentSong = currentSong,
                viewMode = viewMode,
                gridColumnCount = gridColumnCount,
                recentlyAddedSongIds = recentlyAddedSongIds,
                onArtistSelected = onArtistSelected,
                onAlbumSelected = onAlbumSelected,
                onBackFromArtist = onBackFromArtist,
                onPlaySongsClick = onPlaySongsClick,
                onPlayNextClick = onPlayNextClick,
                onSongClick = onSongClick,
                onAddToQueueClick = onAddToQueueClick,
                onPlayNextSongsClick = onPlayNextSongsClick,
                onAddSongsToQueueClick = onAddSongsToQueueClick,
                favoriteMembershipKeys = favoriteMembershipKeys,
                onToggleFavoriteClick = onToggleFavoriteClick,
                onAddToPlaylistClick = onAddToPlaylistClick,
                onAddSongsToPlaylistClick = onAddSongsToPlaylistClick,
                onEditSongTagsClick = onEditSongTagsClick,
                collectionContentTopPadding = collectionContentTopPadding,
                bottomContentPadding = bottomContentPadding,
                modifier = modifier
            )
        }

        LibraryTab.FOLDERS -> {
            FoldersTabContent(
                index = folderBrowseIndex,
                selectedFolderId = selectedFolderId,
                scrollStateHolder = folderBrowseScrollStateHolder,
                currentSong = currentSong,
                recentlyAddedSongIds = recentlyAddedSongIds,
                favoriteMembershipKeys = favoriteMembershipKeys,
                onFolderSelected = onFolderSelected,
                onBackFromFolder = onBackFromFolder,
                onSongClick = onSongClick,
                onPlayNextClick = onPlayNextClick,
                onAddToQueueClick = onAddToQueueClick,
                onToggleFavoriteClick = onToggleFavoriteClick,
                onAddToPlaylistClick = onAddToPlaylistClick,
                onAddSongsToPlaylistClick = onAddSongsToPlaylistClick,
                onEditSongTagsClick = onEditSongTagsClick,
                bottomContentPadding = bottomContentPadding,
                modifier = modifier
            )
        }

        LibraryTab.ALBUMS -> {
            AlbumsTabContent(
                songs = songs,
                searchQuery = searchQuery,
                selectedAlbumKey = selectedAlbumKey,
                currentSong = currentSong,
                viewMode = viewMode,
                gridColumnCount = gridColumnCount,
                sortState = selectedAlbumSortState,
                recentlyAddedSongIds = recentlyAddedSongIds,
                onAlbumSelected = onAlbumSelected,
                onBackFromAlbum = onBackFromAlbum,
                onPlaySongsClick = onPlaySongsClick,
                onPlayNextClick = onPlayNextClick,
                onSongClick = onSongClick,
                onAddToQueueClick = onAddToQueueClick,
                onPlayNextSongsClick = onPlayNextSongsClick,
                onAddSongsToQueueClick = onAddSongsToQueueClick,
                favoriteMembershipKeys = favoriteMembershipKeys,
                onToggleFavoriteClick = onToggleFavoriteClick,
                onAddToPlaylistClick = onAddToPlaylistClick,
                onAddSongsToPlaylistClick = onAddSongsToPlaylistClick,
                onEditAlbumMetadataClick = onEditAlbumMetadataClick,
                onEditSongTagsClick = onEditSongTagsClick,
                collectionContentTopPadding = collectionContentTopPadding,
                bottomContentPadding = bottomContentPadding,
                modifier = modifier
            )
        }

        LibraryTab.GENRES -> {
            GenresTabContent(
                songs = songs,
                searchQuery = searchQuery,
                selectedGenreKey = selectedGenreKey,
                currentSong = currentSong,
                recentlyAddedSongIds = recentlyAddedSongIds,
                favoriteMembershipKeys = favoriteMembershipKeys,
                onGenreSelected = onGenreSelected,
                onBackFromGenre = onBackFromGenre,
                onSongClick = onSongClick,
                onPlaySongsClick = onPlaySongsClick,
                onPlayNextClick = onPlayNextClick,
                onAddToQueueClick = onAddToQueueClick,
                onToggleFavoriteClick = onToggleFavoriteClick,
                onAddToPlaylistClick = onAddToPlaylistClick,
                onAddSongsToPlaylistClick = onAddSongsToPlaylistClick,
                onEditSongTagsClick = onEditSongTagsClick,
                bottomContentPadding = bottomContentPadding,
                modifier = modifier
            )
        }

        LibraryTab.FAVORITES -> {
            FavoritesTabContent(
                songs = songs,
                favoriteMembershipKeys = favoriteMembershipKeys,
                searchQuery = searchQuery,
                sortState = selectedFavoriteSortState,
                currentSong = currentSong,
                viewMode = viewMode,
                gridColumnCount = gridColumnCount,
                recentlyAddedSongIds = recentlyAddedSongIds,
                onSongClick = onSongClick,
                onPlayNextClick = onPlayNextClick,
                onAddToQueueClick = onAddToQueueClick,
                onToggleFavoriteClick = onToggleFavoriteClick,
                onAddToPlaylistClick = onAddToPlaylistClick,
                onAddSongsToPlaylistClick = onAddSongsToPlaylistClick,
                onEditSongTagsClick = onEditSongTagsClick,
                bottomContentPadding = bottomContentPadding,
                modifier = modifier
            )
        }

        LibraryTab.QUEUE -> {
            QueueScreen(
                queuedSongs = queuedSongs,
                upcomingSongs = upcomingSongs,
                isShuffleEnabled = isShuffleEnabled,
                onBackClick = onBackFromQueue,
                onRemoveFromQueueClick = onRemoveFromQueueClick,
                onMoveQueueItemUpClick = onMoveQueueItemUpClick,
                onMoveQueueItemDownClick = onMoveQueueItemDownClick,
                onClearQueueClick = onClearQueueClick,
                bottomContentPadding = bottomContentPadding,
                modifier = modifier
            )
        }

        LibraryTab.PLAYLISTS -> {
            PlaylistsTabContent(
                songs = songs,
                playlists = playlists,
                playlistFolders = playlistFolders,
                selectedPlaylistId = selectedPlaylistId,
                selectedPlaylistStateId = selectedPlaylistStateId,
                selectedPlaylistName = selectedPlaylistName,
                selectedPlaylistSongs = selectedPlaylistSongs,
                isSelectedPlaylistLoading = isSelectedPlaylistLoading,
                currentSong = currentSong,
                recentlyAddedSongIds = recentlyAddedSongIds,
                favoriteMembershipKeys = favoriteMembershipKeys,
                presentation = playlistPresentation,
                onGridColumnsChanged = onPlaylistGridColumnsChanged,
                onCreatePlaylistClick = onCreatePlaylistClick,
                onCreateFolderClick = onCreatePlaylistFolderClick,
                onRenameFolderClick = onRenamePlaylistFolderClick,
                onDeleteFolderClick = onDeletePlaylistFolderClick,
                onMovePlaylistClick = onMovePlaylistToFolderClick,
                onRenamePlaylistClick = onRenamePlaylistClick,
                onPlaylistClick = onPlaylistClick,
                onDeletePlaylistClick = onDeletePlaylistClick,
                onExportPlaylistClick = onExportPlaylistClick,
                onAddPlaylistToQueueClick = onAddPlaylistToQueueClick,
                onImportPlaylistClick = onImportPlaylistClick,
                onChangePlaylistArtwork = onChangePlaylistArtwork,
                onResetPlaylistArtwork = onResetPlaylistArtwork,
                onBackFromPlaylist = onBackFromPlaylist,
                onPlaySongsClick = onPlaySongsClick,
                onReorderPlaylistSongs = onReorderPlaylistSongs,
                onAddSongsToCurrentPlaylistClick = onAddSongsToCurrentPlaylistClick,
                onSongClick = onSongClick,
                onPlayNextClick = onPlayNextClick,
                onAddToQueueClick = onAddToQueueClick,
                onToggleFavoriteClick = onToggleFavoriteClick,
                onRemovePlaylistSongClick = onRemovePlaylistSongClick,
                onEditSongTagsClick = onEditSongTagsClick,
                collectionContentTopPadding = collectionContentTopPadding,
                bottomContentPadding = bottomContentPadding,
                modifier = modifier
            )
        }

        LibraryTab.RECENTLY_PLAYED -> {
            if (recentlyPlayedSongs.isEmpty()) {
                LibrarySelectionHeader(
                    LibrarySelectionEntity.SONG,
                    emptyList(),
                    searchActive = false,
                    selectionActionTarget = null
                )
                EmptyHistoryMessage(
                    message = stringResource(R.string.library_recently_played_empty),
                    modifier = modifier
                )
            } else {
                SongList(
                    songs = recentlyPlayedSongs,
                    neutralArtworkWhileLoading = true,
                    fastScrollEnabled = true,
                    fastScrollSessionKey = LibraryTab.RECENTLY_PLAYED,
                    currentSongId = currentSong?.id,
                    recentlyAddedSongIds = recentlyAddedSongIds,
                    favoriteMembershipKeys = favoriteMembershipKeys,
                    onSongClick = onSongClick,
                    onPlayNextClick = onPlayNextClick,
                    onAddToQueueClick = onAddToQueueClick,
                    onToggleFavoriteClick = onToggleFavoriteClick,
                    onAddToPlaylistClick = onAddToPlaylistClick,
                    onAddSongsToPlaylistClick = onAddSongsToPlaylistClick,
                    selectionEnabled = true,
                    onEditSongTagsClick = onEditSongTagsClick,
                    bottomContentPadding = bottomContentPadding,
                    modifier = modifier
                )
            }
        }

        LibraryTab.RECENTLY_ADDED -> {
            val searchedSongs = remember(recentlyAddedSongs, searchQuery) {
                io.github.rsgarrido.sazanami.ui.filterSongsForSearch(
                    recentlyAddedSongs,
                    searchQuery
                )
            }
            val displayedSongs = remember(searchedSongs, selectedSongSortState) {
                io.github.rsgarrido.sazanami.ui.sortSongsForLibrary(
                    searchedSongs,
                    selectedSongSortState.option,
                    selectedSongSortState.direction,
                    keepDateAddedInputOrderOnExactTies = true
                )
            }
            val scrollStates = rememberLibrarySortScrollStates(selectedSongSortState)
            if (displayedSongs.isEmpty()) {
                LibrarySelectionHeader(
                    LibrarySelectionEntity.SONG,
                    emptyList(),
                    searchActive = searchQuery.isNotBlank(),
                    selectionActionTarget = null
                )
                EmptyHistoryMessage(
                    message = stringResource(R.string.recently_added_empty),
                    modifier = modifier
                )
            } else {
                LibraryLayoutTransition(
                    viewMode = viewMode,
                    modifier = modifier,
                    listContent = {
                        SongList(
                            songs = displayedSongs,
                            neutralArtworkWhileLoading = true,
                            listState = scrollStates.list,
                            fastScrollEnabled = true,
                            fastScrollSessionKey = selectedSongSortState to searchQuery,
                            currentSongId = currentSong?.id,
                            recentlyAddedSongIds = recentlyAddedSongIds,
                            favoriteMembershipKeys = favoriteMembershipKeys,
                            onSongClick = onSongClick,
                            onPlayNextClick = onPlayNextClick,
                            onAddToQueueClick = onAddToQueueClick,
                            onToggleFavoriteClick = onToggleFavoriteClick,
                            onAddToPlaylistClick = onAddToPlaylistClick,
                            onAddSongsToPlaylistClick = onAddSongsToPlaylistClick,
                            selectionEnabled = true,
                            searchActive = searchQuery.isNotBlank(),
                            onEditSongTagsClick = onEditSongTagsClick,
                            bottomContentPadding = bottomContentPadding,
                            modifier = Modifier.fillMaxSize()
                        )
                    },
                    gridContent = {
                        SongGrid(
                            songs = displayedSongs,
                            gridState = scrollStates.grid,
                            fastScrollEnabled = true,
                            fastScrollSessionKey = selectedSongSortState to searchQuery,
                            currentSongId = currentSong?.id,
                            gridColumnCount = gridColumnCount,
                            recentlyAddedSongIds = recentlyAddedSongIds,
                            favoriteMembershipKeys = favoriteMembershipKeys,
                            onSongClick = onSongClick,
                            onPlayNextClick = onPlayNextClick,
                            onAddToQueueClick = onAddToQueueClick,
                            onToggleFavoriteClick = onToggleFavoriteClick,
                            onAddToPlaylistClick = onAddToPlaylistClick,
                            onAddSongsToPlaylistClick = onAddSongsToPlaylistClick,
                            selectionEnabled = true,
                            searchActive = searchQuery.isNotBlank(),
                            onEditSongTagsClick = onEditSongTagsClick,
                            bottomContentPadding = bottomContentPadding,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                )
            }
        }

        LibraryTab.MOST_PLAYED -> {
            if (mostPlayedSongs.isEmpty()) {
                LibrarySelectionHeader(
                    LibrarySelectionEntity.SONG,
                    emptyList(),
                    searchActive = false,
                    selectionActionTarget = null
                )
                EmptyHistoryMessage(
                    message = stringResource(R.string.library_most_played_empty),
                    modifier = modifier
                )
            } else {
                SongList(
                    songs = mostPlayedSongs,
                    neutralArtworkWhileLoading = true,
                    fastScrollEnabled = true,
                    fastScrollSessionKey = LibraryTab.MOST_PLAYED,
                    currentSongId = currentSong?.id,
                    recentlyAddedSongIds = recentlyAddedSongIds,
                    favoriteMembershipKeys = favoriteMembershipKeys,
                    onSongClick = onSongClick,
                    onPlayNextClick = onPlayNextClick,
                    onAddToQueueClick = onAddToQueueClick,
                    onToggleFavoriteClick = onToggleFavoriteClick,
                    onAddToPlaylistClick = onAddToPlaylistClick,
                    onAddSongsToPlaylistClick = onAddSongsToPlaylistClick,
                    selectionEnabled = true,
                    onEditSongTagsClick = onEditSongTagsClick,
                    bottomContentPadding = bottomContentPadding,
                    modifier = modifier
                )
            }
        }
    }
}

@Composable
private fun EmptyHistoryMessage(
    message: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
