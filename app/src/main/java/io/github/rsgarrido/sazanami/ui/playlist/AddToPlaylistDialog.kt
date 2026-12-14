package io.github.rsgarrido.sazanami.ui.playlist

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.Playlist
import io.github.rsgarrido.sazanami.data.PlaylistFolder
import io.github.rsgarrido.sazanami.data.PlaylistPickerSort
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.ui.library.ResetLazyListOnSortChange
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun AddToPlaylistDialog(
    playlists: List<Playlist>,
    songsToAdd: List<Song>,
    onDismiss: () -> Unit,
    onPlaylistSelected: (Playlist, List<Song>) -> Unit,
    onCreatePlaylist: (String, List<Song>, Long?) -> Unit,
    folders: List<PlaylistFolder> = emptyList(),
    sort: PlaylistPickerSort = PlaylistPickerSort.RECENTLY_MODIFIED,
    onSortSelected: (PlaylistPickerSort) -> Unit = {}
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selectedFolderId by rememberSaveable { mutableStateOf<Long?>(null) }
    var isCreatingPlaylist by rememberSaveable { mutableStateOf(false) }
    var creationFolderId by rememberSaveable { mutableStateOf<Long?>(null) }
    val rootListState = rememberLazyListState()
    val folderListState = key(selectedFolderId) { rememberLazyListState() }
    val searchListState = rememberLazyListState()
    ResetLazyListOnSortChange(sort, rootListState)
    ResetLazyListOnSortChange(sort, folderListState)
    ResetLazyListOnSortChange(sort, searchListState)
    val folder = remember(folders, selectedFolderId) { folders.firstOrNull { it.folderId == selectedFolderId } }
    val distinctSongs = remember(songsToAdd) { songsToAdd.distinctBy(Song::membershipKey) }
    val isSearching = query.isNotBlank()
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()

    LaunchedEffect(selectedFolderId, folder) {
        if (selectedFolderId != null && folder == null) selectedFolderId = null
    }

    // The token keeps an older asynchronous result from displaying after the source changes.
    val catalogToken = remember(playlists, folders, distinctSongs, locale) { Any() }
    val catalog by key(catalogToken) {
        produceState<PlaylistPickerCatalog?>(null) {
            value = withContext(Dispatchers.Default) {
                PlaylistPickerCatalog(
                    playlists, folders, distinctSongs.mapTo(hashSetOf(), Song::membershipKey),
                    locale, playlistPickerNameComparator(locale)
                )
            }
        }
    }
    if (isCreatingPlaylist) {
        PlaylistNameDialog(
            title = stringResource(R.string.playlist_create_title),
            existingPlaylistNames = remember(playlists) { playlists.map(Playlist::name) },
            onDismiss = { isCreatingPlaylist = false },
            onConfirmClick = { name ->
                // Keep the captured folder even if the library changed while the name was edited.
                onCreatePlaylist(name, distinctSongs, creationFolderId)
                onDismiss()
            }
        )
        return
    }

    val selectedCount = catalog?.selectedCount ?: distinctSongs.size
    val visibleDestinations = remember(catalog, folder?.folderId, query, sort) {
        catalog?.visibleDestinations(folder?.folderId, query, sort).orEmpty()
    }
    val visibleFolders = if (!isSearching && folder == null) catalog?.folders.orEmpty() else emptyList()
    val updateQuery: (String) -> Unit = { value ->
        if (query != value) {
            query = value
            searchListState.requestScrollToItem(0)
        }
    }
    val createPlaylist = {
        creationFolderId = selectedFolderId
        isCreatingPlaylist = true
    }
    val goBack = {
        when {
            query.isNotEmpty() -> updateQuery("")
            selectedFolderId != null -> selectedFolderId = null
            else -> onDismiss()
        }
    }

    Dialog(
        onDismissRequest = goBack,
        properties = DialogProperties(
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().imePadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            val shortWindow = maxHeight < 340.dp
            Surface(
                modifier = Modifier.sizeIn(maxWidth = 560.dp, maxHeight = 720.dp).fillMaxSize(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = if (folder == null) 16.dp else 4.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (folder != null) {
                            IconButton(onClick = {
                                updateQuery("")
                                selectedFolderId = null
                            }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.playlist_folder_back))
                            }
                        }
                        Column(modifier = Modifier.weight(1f).padding(vertical = 6.dp)) {
                            Text(
                                text = folder?.name ?: stringResource(R.string.playlist_add_to_title),
                                modifier = Modifier.semantics { heading() },
                                style = if (shortWindow) MaterialTheme.typography.titleMedium
                                else MaterialTheme.typography.titleLarge,
                                maxLines = if (shortWindow) 1 else 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = pluralStringResource(
                                    R.plurals.playlist_picker_selected_songs, selectedCount, selectedCount
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = if (shortWindow) 1 else 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        PlaylistPickerSortMenu(sort, onSortSelected)
                        if (shortWindow) {
                            IconButton(onClick = createPlaylist) {
                                Icon(Icons.Filled.Add, stringResource(R.string.playlist_create_new))
                            }
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Filled.Close, stringResource(R.string.settings_cancel))
                            }
                        }
                    }

                    OutlinedTextField(
                        value = query,
                        onValueChange = updateQuery,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        label = { Text(stringResource(R.string.playlist_picker_search)) },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        trailingIcon = if (query.isNotEmpty()) {
                            {
                                IconButton(onClick = { updateQuery("") }) {
                                    Icon(Icons.Filled.Close, stringResource(R.string.library_search_clear))
                                }
                            }
                        } else null
                    )

                    if (catalog == null) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            state = when {
                                isSearching -> searchListState
                                folder != null -> folderListState
                                else -> rootListState
                            }
                        ) {
                            items(visibleFolders, key = { playlistFolderLazyListKey(it.folder.folderId) }) { entry ->
                                ListItem(
                                    leadingContent = { Icon(Icons.Filled.Folder, contentDescription = null) },
                                    headlineContent = { Text(entry.folder.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                    supportingContent = {
                                        Text(pluralStringResource(
                                            R.plurals.playlist_picker_folder_destinations, entry.eligibleCount, entry.eligibleCount
                                        ))
                                    },
                                    modifier = Modifier.clickable { selectedFolderId = entry.folder.folderId },
                                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                                )
                            }
                            items(visibleDestinations, key = { playlistLazyListKey(it.playlist.playlistId) }) { entry ->
                                PlaylistPickerRow(entry, selectedCount, showFolder = isSearching) {
                                    val missing = distinctSongs.filter { it.membershipKey() !in entry.playlist.songMembershipKeys }
                                    if (missing.isNotEmpty()) onPlaylistSelected(entry.playlist, missing)
                                }
                            }
                            if (visibleFolders.isEmpty() && visibleDestinations.isEmpty()) {
                                item(key = EMPTY_PLAYLISTS_LAZY_LIST_KEY) {
                                    Text(
                                        text = stringResource(
                                            when {
                                                isSearching -> R.string.playlist_picker_no_results
                                                folder != null -> R.string.playlist_picker_folder_empty
                                                else -> R.string.playlist_no_manual_yet
                                            }
                                        ),
                                        modifier = Modifier.padding(16.dp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    if (!shortWindow) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) }
                            Button(onClick = createPlaylist, modifier = Modifier.weight(1f, fill = false)) {
                                Text(stringResource(R.string.playlist_create_new))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistPickerRow(
    entry: PlaylistPickerDestination,
    selectedCount: Int,
    showFolder: Boolean,
    onClick: () -> Unit
) {
    val playlist = entry.playlist
    val alreadyContainsAll = selectedCount > 0 && entry.matchedCount == selectedCount
    val songCountText = when {
        alreadyContainsAll -> pluralStringResource(R.plurals.playlist_song_count_all_added, playlist.songCount, playlist.songCount)
        entry.matchedCount > 0 -> pluralStringResource(
            R.plurals.playlist_song_count_part_added, playlist.songCount, playlist.songCount, entry.matchedCount
        )
        else -> pluralStringResource(R.plurals.song_count, playlist.songCount, playlist.songCount)
    }
    ListItem(
        leadingContent = {
            Icon(
                if (alreadyContainsAll) Icons.Filled.Check else Icons.AutoMirrored.Filled.QueueMusic,
                contentDescription = null
            )
        },
        headlineContent = { Text(playlist.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text(songCountText)
                if (showFolder) {
                    Text(
                        entry.folderName ?: stringResource(R.string.playlist_picker_root),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        modifier = Modifier.clickable(enabled = selectedCount > 0 && !alreadyContainsAll, onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    )
}

@Composable
private fun PlaylistPickerSortMenu(sort: PlaylistPickerSort, onSortSelected: (PlaylistPickerSort) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                Icons.Filled.Sort,
                contentDescription = stringResource(R.string.playlist_picker_sort, stringResource(sort.label))
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            PlaylistPickerSort.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(option.label)) },
                    modifier = Modifier.semantics { selected = option == sort },
                    leadingIcon = if (option == sort) {
                        { Icon(Icons.Filled.Check, contentDescription = null) }
                    } else null,
                    onClick = {
                        expanded = false
                        onSortSelected(option)
                    }
                )
            }
        }
    }
}

private val PlaylistPickerSort.label: Int
    get() = when (this) {
        PlaylistPickerSort.RECENTLY_MODIFIED -> R.string.playlist_picker_sort_recent
        PlaylistPickerSort.NAME_ASCENDING -> R.string.playlist_picker_sort_ascending
        PlaylistPickerSort.NAME_DESCENDING -> R.string.playlist_picker_sort_descending
    }
