package io.github.rsgarrido.sazanami.ui.playlist

import android.content.res.Resources
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalResources
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.Playlist
import io.github.rsgarrido.sazanami.data.PlaylistSong
import io.github.rsgarrido.sazanami.data.Song
import kotlinx.coroutines.launch

data class PlaylistSnackbarActions(
    val addSongToPlaylist: (Playlist, Song) -> Unit,
    val addSongsToPlaylist: (Playlist, List<Song>) -> Unit,
    val removePlaylistSong: (PlaylistSong) -> Unit
)

@Composable
fun rememberPlaylistSnackbarActions(
    snackbarHostState: SnackbarHostState,
    onAddSongToPlaylistClick: (Playlist, Song) -> Unit,
    onAddSongsToPlaylistClick: (Playlist, List<Song>) -> Unit,
    onRemovePlaylistSongClick: (PlaylistSong) -> Unit
): PlaylistSnackbarActions {
    val coroutineScope = rememberCoroutineScope()
    val resources = LocalResources.current

    fun showAddedSnackbar(
        playlist: Playlist,
        songs: List<Song>
    ) {
        coroutineScope.launch {
            snackbarHostState.showSnackbar(
                message = playlistAdditionMessage(resources, playlist.name, songs),
                duration = SnackbarDuration.Short,
                withDismissAction = true
            )
        }
    }

    return PlaylistSnackbarActions(
        addSongToPlaylist = { playlist, song ->
            onAddSongToPlaylistClick(playlist, song)
            showAddedSnackbar(
                playlist = playlist,
                songs = listOf(song)
            )
        },
        addSongsToPlaylist = { playlist, songs ->
            if (songs.isNotEmpty()) {
                onAddSongsToPlaylistClick(playlist, songs)
                showAddedSnackbar(
                    playlist = playlist,
                    songs = songs
                )
            }
        },
        removePlaylistSong = { playlistSong ->
            onRemovePlaylistSongClick(playlistSong)

            coroutineScope.launch {
                snackbarHostState.showSnackbar(
                    message = "\"${playlistSong.title}\" removed from playlist",
                    duration = SnackbarDuration.Short,
                    withDismissAction = true
                )
            }
        }
    )
}

internal fun playlistAdditionMessage(resources: Resources, playlistName: String, songs: List<Song>): String =
    if (songs.size == 1) {
        resources.getString(R.string.playlist_picker_added_song, songs.single().title, playlistName)
    } else {
        resources.getQuantityString(R.plurals.playlist_picker_added_songs, songs.size, songs.size, playlistName)
    }
