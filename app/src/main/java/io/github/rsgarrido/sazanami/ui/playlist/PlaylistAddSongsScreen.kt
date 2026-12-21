package io.github.rsgarrido.sazanami.ui.playlist

import android.R
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import io.github.rsgarrido.sazanami.R as AppR
import io.github.rsgarrido.sazanami.data.PlaylistAdditionResult
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.ui.AppShellAccent
import io.github.rsgarrido.sazanami.ui.AppShellTypography
import io.github.rsgarrido.sazanami.ui.filterSongsForSearch
import io.github.rsgarrido.sazanami.ui.library.LibrarySearchBar

@Composable
internal fun PlaylistAddSongsScreen(
    playlistId: Long,
    playlistName: String,
    allSongs: List<Song>,
    existingMembershipKeys: Set<String>,
    onDismiss: () -> Unit,
    onAddSongs: (List<Song>) -> Unit
) {
    val additions = LocalPlaylistAdditions.current
    val source = remember(playlistId) { PlaylistAdditionSource.Detail(playlistId) }
    val submitting = additions.isSubmitting
    val result = additions.resultFor(source)
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedKeys by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val selectedKeySet = remember(selectedKeys) { selectedKeys.toSet() }
    val dismiss = {
        if (!submitting) {
            additions.clearResult(source)
            onDismiss()
        }
    }
    LaunchedEffect(result) {
        if (result is PlaylistAdditionResult.Committed) {
            additions.clearResult(source)
            onDismiss()
        }
    }
    val uniqueSongs = remember(allSongs) {
        allSongs.distinctBy { song -> song.membershipKey() }
    }
    val filteredSongs = remember(uniqueSongs, searchQuery) {
        filterSongsForSearch(uniqueSongs, searchQuery)
    }
    val selectedSongs = remember(
        uniqueSongs,
        selectedKeySet,
        existingMembershipKeys
    ) {
        uniqueSongs.filter { song ->
            song.membershipKey() in selectedKeySet && song.membershipKey() !in existingMembershipKeys
        }
    }

    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = dismiss, enabled = !submitting) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(AppR.string.common_back))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(AppR.string.playlist_add_songs_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = playlistName,
                            style = AppShellTypography.SongSubtitle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                LibrarySearchBar(
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    enabled = !submitting
                )

                if (filteredSongs.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(AppR.string.playlist_add_no_matching),
                            modifier = Modifier.padding(24.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(
                            items = filteredSongs,
                            key = { song -> song.membershipKey() }
                        ) { song ->
                            val membershipKey = song.membershipKey()
                            val alreadyInPlaylist = membershipKey in existingMembershipKeys
                            val isSelected = membershipKey in selectedKeySet
                            ListItem(
                                leadingContent = {
                                    AsyncImage(
                                        model = song.displayArtworkUri,
                                        contentDescription = null,
                                        modifier = Modifier
                                            .size(52.dp)
                                            .clip(RoundedCornerShape(8.dp)),
                                        contentScale = ContentScale.Crop,
                                        error = painterResource(R.drawable.ic_media_play),
                                        placeholder = painterResource(R.drawable.ic_media_play)
                                    )
                                },
                                headlineContent = {
                                    Text(
                                        text = song.title.ifBlank { stringResource(AppR.string.playlist_unknown_title) },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                supportingContent = {
                                    Text(
                                        text = if (alreadyInPlaylist) {
                                            stringResource(AppR.string.playlist_already_in)
                                        } else {
                                            listOf(
                                                song.artist.ifBlank { stringResource(AppR.string.playlist_unknown_artist) },
                                                song.album.ifBlank { stringResource(AppR.string.playlist_unknown_album) }
                                            ).joinToString(" \u2022 ")
                                        },
                                        color = if (alreadyInPlaylist) {
                                            AppShellAccent
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                trailingContent = {
                                    if (alreadyInPlaylist) {
                                        Icon(
                                            Icons.Filled.CheckCircle,
                                            contentDescription = stringResource(AppR.string.playlist_already_in),
                                            tint = AppShellAccent
                                        )
                                    } else {
                                        Checkbox(
                                            checked = isSelected,
                                            onCheckedChange = null
                                        )
                                    }
                                },
                                modifier = Modifier.toggleable(
                                    value = isSelected && !alreadyInPlaylist,
                                    enabled = !alreadyInPlaylist && !submitting,
                                    role = Role.Checkbox
                                ) { checked ->
                                    selectedKeys = if (!checked) {
                                        selectedKeys - membershipKey
                                    } else {
                                        selectedKeys + membershipKey
                                    }
                                }
                            )
                        }
                    }
                }

                PlaylistAdditionProblem(result)
                if (submitting) LinearProgressIndicator(Modifier.fillMaxWidth())
                Button(
                    onClick = { onAddSongs(selectedSongs) },
                    enabled = !submitting && result !is PlaylistAdditionResult.Unavailable && selectedSongs.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Text(
                        if (submitting) stringResource(AppR.string.playlist_addition_in_progress)
                        else stringResource(AppR.string.playlist_add_selected, selectedSongs.size)
                    )
                }
            }
        }
    }
}
