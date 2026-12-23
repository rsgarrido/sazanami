package io.github.rsgarrido.sazanami.ui.tageditor

import android.R as AndroidR
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.ui.filterSongsForSearch
import io.github.rsgarrido.sazanami.ui.library.LibrarySearchBar

@Composable
fun BatchSongSelectionScreen(
    songs: List<Song>,
    /** [Song.membershipKey] of each selected track. */
    selectedKeys: Set<String>,
    onSelectionChanged: (Set<String>) -> Unit,
    isPreparing: Boolean,
    onDismiss: () -> Unit,
    onContinue: (List<Song>) -> Unit
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val uniqueSongs = remember(songs) { songs.distinctBy(Song::membershipKey) }
    val filteredSongs = remember(uniqueSongs, searchQuery) {
        filterSongsForSearch(uniqueSongs, searchQuery)
    }
    val selectedSongs = remember(uniqueSongs, selectedKeys) {
        uniqueSongs.filter { song -> song.membershipKey() in selectedKeys }
    }

    Dialog(
        onDismissRequest = { if (!isPreparing) onDismiss() },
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
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss, enabled = !isPreparing) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.metadata_back))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = stringResource(R.string.metadata_select_tracks), style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = pluralStringResource(R.plurals.metadata_selected_for_planning,
                                selectedSongs.size, selectedSongs.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                LibrarySearchBar(
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it }
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = {
                            onSelectionChanged(selectedKeys + filteredSongs.map(Song::membershipKey))
                        },
                        enabled = filteredSongs.isNotEmpty() && !isPreparing
                    ) {
                        Text(stringResource(if (searchQuery.isBlank())
                            R.string.metadata_select_all else R.string.metadata_select_results))
                    }
                    TextButton(
                        onClick = { onSelectionChanged(emptySet()) },
                        enabled = selectedKeys.isNotEmpty() && !isPreparing
                    ) {
                        Text(stringResource(R.string.metadata_clear))
                    }
                }

                if (filteredSongs.isEmpty()) {
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.metadata_no_matching_tracks), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(filteredSongs, key = Song::membershipKey) { song ->
                            val key = song.membershipKey()
                            val isSelected = key in selectedKeys
                            ListItem(
                                leadingContent = {
                                    AsyncImage(
                                        model = song.albumArtUri,
                                        contentDescription = null,
                                        modifier = Modifier
                                            .size(52.dp)
                                            .clip(RoundedCornerShape(8.dp)),
                                        contentScale = ContentScale.Crop,
                                        error = painterResource(AndroidR.drawable.ic_media_play),
                                        placeholder = painterResource(AndroidR.drawable.ic_media_play)
                                    )
                                },
                                headlineContent = {
                                    Text(
                                        song.title.ifBlank { stringResource(R.string.metadata_unknown_title) },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                supportingContent = {
                                    Text(
                                        stringResource(R.string.metadata_artist_album,
                                            song.artist.ifBlank { stringResource(R.string.metadata_unknown_artist) },
                                            song.album.ifBlank { stringResource(R.string.metadata_unknown_album) }),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                trailingContent = {
                                    Checkbox(checked = isSelected, onCheckedChange = null)
                                },
                                modifier = Modifier.clickable(enabled = !isPreparing) {
                                    onSelectionChanged(if (isSelected) selectedKeys - key else selectedKeys + key)
                                }
                            )
                        }
                    }
                }
                Button(
                    onClick = { onContinue(selectedSongs) },
                    enabled = selectedSongs.size >= 2 && !isPreparing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    if (isPreparing) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text(stringResource(R.string.metadata_continue_count, selectedSongs.size))
                    }
                }
            }
        }
    }
}
