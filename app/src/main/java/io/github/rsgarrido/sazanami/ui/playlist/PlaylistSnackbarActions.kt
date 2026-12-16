package io.github.rsgarrido.sazanami.ui.playlist

import android.content.res.Resources
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalResources
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.Playlist
import io.github.rsgarrido.sazanami.data.PlaylistAdditionResult
import io.github.rsgarrido.sazanami.data.PlaylistSong
import io.github.rsgarrido.sazanami.data.Song
import kotlinx.coroutines.launch

data class PlaylistSnackbarActions(
    val addSongsToPlaylist: (Playlist, List<Song>) -> Unit,
    val removePlaylistSong: (PlaylistSong) -> Unit
)

@Composable
fun rememberPlaylistSnackbarActions(
    snackbarHostState: SnackbarHostState,
    onRemovePlaylistSongClick: (PlaylistSong) -> Unit
): PlaylistSnackbarActions {
    val coroutineScope = rememberCoroutineScope()
    val resources = LocalResources.current
    val additions = LocalPlaylistAdditions.current
    val feedback = additions.nextFeedback

    LaunchedEffect(feedback) {
        if (feedback != null) {
            snackbarHostState.showSnackbar(
                message = committedPlaylistAdditionMessage(resources, feedback.result),
                duration = SnackbarDuration.Short,
                withDismissAction = true
            )
            additions.acknowledgeFeedback(feedback)
        }
    }

    return PlaylistSnackbarActions(
        addSongsToPlaylist = { playlist, songs ->
            additions.submit(PlaylistAdditionSource.Detail(playlist.playlistId), listOf(playlist.playlistId), songs)
        },
        removePlaylistSong = { playlistSong ->
            onRemovePlaylistSongClick(playlistSong)

            coroutineScope.launch {
                snackbarHostState.showSnackbar(
                    message = resources.getString(R.string.playlist_song_removed, playlistSong.title),
                    duration = SnackbarDuration.Short,
                    withDismissAction = true
                )
            }
        }
    )
}

internal fun committedPlaylistAdditionMessage(
    resources: Resources,
    result: PlaylistAdditionResult.Committed
): String {
    val changed = result.destinations.filter { it.insertedCount > 0 }
    return when (changed.size) {
        0 -> {
            val count = result.destinations.size
            resources.getQuantityString(R.plurals.playlist_addition_already_present, count, count)
        }
        1 -> changed.single().let { destination ->
            resources.getQuantityString(
                R.plurals.playlist_picker_added_songs, destination.insertedCount,
                destination.insertedCount, destination.playlistName
            )
        }
        else -> {
            val firstCount = changed.first().insertedCount
            if (changed.all { it.insertedCount == firstCount && it.alreadyPresentCount == 0 }) {
                resources.getQuantityString(
                    R.plurals.playlist_addition_same_songs, firstCount, firstCount, changed.size
                )
            } else {
                resources.getString(R.string.playlist_addition_multiple_destinations, changed.size)
            }
        }
    }
}

internal fun playlistAdditionMessage(resources: Resources, playlistName: String, songs: List<Song>): String =
    if (songs.size == 1) {
        resources.getString(R.string.playlist_picker_added_song, songs.single().title, playlistName)
    } else {
        resources.getQuantityString(R.plurals.playlist_picker_added_songs, songs.size, songs.size, playlistName)
    }
