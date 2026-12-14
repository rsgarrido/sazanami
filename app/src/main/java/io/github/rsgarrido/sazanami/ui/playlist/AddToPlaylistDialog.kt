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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.Playlist
import io.github.rsgarrido.sazanami.data.PlaylistAdditionResult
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
    source: PlaylistAdditionSource,
    onDismiss: () -> Unit,
    onCreatePlaylist: (String, List<Song>, Long?) -> Unit,
    folders: List<PlaylistFolder> = emptyList(),
    sort: PlaylistPickerSort = PlaylistPickerSort.RECENTLY_MODIFIED,
    onSortSelected: (PlaylistPickerSort) -> Unit = {}
) {
    val additions = LocalPlaylistAdditions.current
    val submitting = additions.isSubmitting
    val result = additions.resultFor(source)
    var query by rememberSaveable { mutableStateOf("") }
    var selectedFolderId by rememberSaveable { mutableStateOf<Long?>(null) }
    var isCreatingPlaylist by rememberSaveable { mutableStateOf(false) }
    var creationFolderId by rememberSaveable { mutableStateOf<Long?>(null) }
    var selectedIds by rememberSaveable { mutableStateOf(longArrayOf()) }
    var rejectedIds by rememberSaveable { mutableStateOf(longArrayOf()) }
    var submittedIds by rememberSaveable { mutableStateOf(longArrayOf()) }
    var submittedNames by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val rootListState = rememberLazyListState()
    val folderListState = key(selectedFolderId) { rememberLazyListState() }
    val searchListState = rememberLazyListState()
    ResetLazyListOnSortChange(sort, rootListState)
    ResetLazyListOnSortChange(sort, folderListState)
    ResetLazyListOnSortChange(sort, searchListState)
    val folder = remember(folders, selectedFolderId) { folders.firstOrNull { it.folderId == selectedFolderId } }
    val distinctSongs = remember(songsToAdd) { songsToAdd.distinctBy(Song::membershipKey) }
    val isSearching = query.isNotBlank()
    val configuration = LocalConfiguration.current
    val locale = configuration.locales[0] ?: Locale.getDefault()

    LaunchedEffect(selectedFolderId, folder) {
        if (selectedFolderId != null && folder == null) selectedFolderId = null
    }

    LaunchedEffect(result) {
        when (result) {
            is PlaylistAdditionResult.Committed -> {
                additions.clearResult(source)
                onDismiss()
            }
            is PlaylistAdditionResult.Unavailable -> {
                rejectedIds = (rejectedIds.asList() + result.playlistIds).distinct().toLongArray()
            }
            else -> Unit
        }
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
            existingPlaylistNames = remember(playlists) { playlists.map(Playlist::name) },
            description = if (selectedIds.isNotEmpty()) {
                stringResource(R.string.playlist_picker_create_separately)
            } else {
                null
            },
            onDismiss = { isCreatingPlaylist = false },
            onConfirmClick = { name ->
                // Keep the captured folder even if the library changed while the name was edited.
                onCreatePlaylist(name, distinctSongs, creationFolderId)
                additions.clearResult(source)
                onDismiss()
            }
        )
        return
    }

    val selectedCount = catalog?.selectedCount ?: distinctSongs.size
    val selected = remember(selectedIds) { selectedIds.toSet() }
    val rejected = remember(rejectedIds, result) {
        rejectedIds.toSet() + (result as? PlaylistAdditionResult.Unavailable)?.playlistIds.orEmpty()
    }
    val eligibleIds = catalog?.eligiblePlaylistIds.orEmpty()
    val eligibleSelection = remember(catalog, selected, rejected) {
        selected.filterTo(linkedSetOf()) { it in eligibleIds && it !in rejected }
    }
    val visibleDestinations = remember(catalog, folder?.folderId, query, sort) {
        catalog?.visibleDestinations(folder?.folderId, query, sort).orEmpty()
    }
    val visibleFolders = if (!isSearching && folder == null) catalog?.folders.orEmpty() else emptyList()
    val namesById = remember(playlists) { playlists.associate { it.playlistId to it.name } }
    val submit = {
        if (!additions.isSubmitting) {
            val ids = selectedIds.filter { it in eligibleIds && it !in rejected }
            if (ids.isNotEmpty()) {
                submittedIds = ids.toLongArray()
                submittedNames = ids.map { namesById[it].orEmpty() }
                additions.submit(source, ids, distinctSongs)
            }
        }
    }
    val updateQuery: (String) -> Unit = { value ->
        if (query != value) {
            query = value
            searchListState.requestScrollToItem(0)
        }
    }
    val createPlaylist = {
        if (!additions.isSubmitting) {
            creationFolderId = selectedFolderId
            isCreatingPlaylist = true
        }
    }
    val dismiss = {
        if (!additions.isSubmitting) {
            additions.clearResult(source)
            onDismiss()
        }
    }
    val goBack = {
        when {
            additions.isSubmitting -> Unit
            query.isNotEmpty() -> updateQuery("")
            selectedFolderId != null -> selectedFolderId = null
            else -> dismiss()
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
            val wideShortWindow = shortWindow && maxWidth >= 440.dp
            // Keep the search field in the same composition when the keyboard reduces the usable height.
            val searchInHeader = maxWidth >= 440.dp && configuration.screenHeightDp < 500
            Surface(
                modifier = Modifier.sizeIn(maxWidth = 560.dp, maxHeight = 720.dp).fillMaxSize(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Column {
                    Column(Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = if (folder == null) 16.dp else 4.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (folder != null) {
                                IconButton(enabled = !submitting, onClick = {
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
                            if (searchInHeader) {
                                PlaylistPickerSearch(
                                    query = query,
                                    onQueryChange = updateQuery,
                                    enabled = !submitting,
                                    modifier = Modifier.weight(1.25f).padding(end = 4.dp),
                                    compact = true
                                )
                            }
                            PlaylistPickerSortMenu(sort, enabled = !submitting, onSortSelected = onSortSelected)
                            if (shortWindow) {
                                IconButton(enabled = !submitting, onClick = createPlaylist) {
                                    Icon(Icons.Filled.Add, stringResource(R.string.playlist_create_new))
                                }
                            }
                        }

                        if (!searchInHeader) {
                            PlaylistPickerSearch(
                                query = query,
                                onQueryChange = updateQuery,
                                enabled = !submitting,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                                compact = false
                            )
                        }

                        if (!shortWindow) {
                            TextButton(
                                enabled = !submitting,
                                onClick = createPlaylist,
                                modifier = Modifier.padding(horizontal = 12.dp)
                            ) {
                                Text(stringResource(R.string.playlist_create_new))
                            }
                        }
                        if (submitting) {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        }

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
                                        trailingContent = {
                                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                                        },
                                        modifier = Modifier.clickable(enabled = !submitting) { selectedFolderId = entry.folder.folderId },
                                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                                    )
                                }
                                items(visibleDestinations, key = { playlistLazyListKey(it.playlist.playlistId) }) { entry ->
                                    val id = entry.playlist.playlistId
                                    PlaylistPickerRow(
                                        entry, selectedCount, showFolder = isSearching,
                                        checked = id in eligibleSelection,
                                        canInteract = !submitting && id !in rejected
                                    ) {
                                        if (!additions.isSubmitting) {
                                            val pending = selectedIds.toSet()
                                            selectedIds = if (id in pending) (pending - id).toLongArray()
                                            else (pending + id).toLongArray()
                                        }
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

                        val unavailableNames = (result as? PlaylistAdditionResult.Unavailable)?.let { unavailable ->
                            submittedIds.indices.mapNotNull { index ->
                                submittedNames.getOrNull(index)?.takeIf {
                                    it.isNotBlank() && submittedIds[index] in unavailable.playlistIds
                                }
                            }
                        }.orEmpty()
                        PlaylistAdditionProblem(result, unavailableNames)
                        if (catalog != null && selected.size > eligibleSelection.size &&
                            result !is PlaylistAdditionResult.Unavailable
                        ) {
                            Text(
                                text = stringResource(R.string.playlist_addition_review_destinations),
                                modifier = Modifier.padding(horizontal = 16.dp),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    PlaylistPickerFooter(
                        count = eligibleSelection.size,
                        submitting = submitting,
                        shortWindow = shortWindow,
                        inlineCount = wideShortWindow,
                        onCancel = dismiss,
                        onConfirm = submit
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaylistPickerSearch(
    query: String,
    onQueryChange: (String) -> Unit,
    enabled: Boolean,
    modifier: Modifier,
    compact: Boolean
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier,
        label = {
            Text(
                stringResource(R.string.playlist_picker_search),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        enabled = enabled,
        singleLine = true,
        leadingIcon = if (!compact) {
            { Icon(Icons.Filled.Search, contentDescription = null) }
        } else null,
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(enabled = enabled, onClick = { onQueryChange("") }) {
                    Icon(Icons.Filled.Close, stringResource(R.string.library_search_clear))
                }
            }
        } else null
    )
}

@Composable
private fun PlaylistPickerFooter(
    count: Int,
    submitting: Boolean,
    shortWindow: Boolean,
    inlineCount: Boolean,
    onCancel: () -> Unit,
    onConfirm: () -> Unit
) {
    val countText = pluralStringResource(R.plurals.playlist_picker_selected_destinations, count, count)
    val countSemantics = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    val confirmLabel = when {
        submitting -> stringResource(R.string.playlist_addition_in_progress)
        count == 0 -> stringResource(R.string.playlist_picker_confirm_empty)
        else -> pluralStringResource(R.plurals.playlist_picker_confirm_destinations, count, count)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        if (!inlineCount) {
            Text(countText, countSemantics.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (inlineCount) {
                Text(countText, Modifier.weight(1f).then(countSemantics), style = MaterialTheme.typography.bodySmall)
            }
            if (shortWindow) {
                IconButton(onClick = onCancel, enabled = !submitting) {
                    Icon(Icons.Filled.Close, stringResource(R.string.settings_cancel))
                }
            } else {
                TextButton(onClick = onCancel, enabled = !submitting) {
                    Text(stringResource(R.string.settings_cancel))
                }
            }
            Button(onClick = onConfirm, enabled = count > 0 && !submitting, modifier = Modifier.weight(2f)) {
                Text(confirmLabel)
            }
        }
    }
}

@Composable
private fun PlaylistPickerRow(
    entry: PlaylistPickerDestination,
    selectedCount: Int,
    showFolder: Boolean,
    checked: Boolean,
    canInteract: Boolean,
    onToggleSelection: () -> Unit
) {
    val playlist = entry.playlist
    val alreadyContainsAll = selectedCount > 0 && entry.matchedCount == selectedCount
    val enabled = canInteract && selectedCount > 0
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
        trailingContent = if (!alreadyContainsAll) {
            { Checkbox(checked = checked, onCheckedChange = null, enabled = enabled) }
        } else null,
        modifier = if (alreadyContainsAll) {
            Modifier.semantics(mergeDescendants = true) { disabled() }
        } else {
            Modifier.toggleable(
                value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggleSelection() }
            )
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    )
}

@Composable
private fun PlaylistPickerSortMenu(
    sort: PlaylistPickerSort,
    enabled: Boolean,
    onSortSelected: (PlaylistPickerSort) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled) {
            Icon(
                Icons.Filled.Sort,
                contentDescription = stringResource(R.string.playlist_picker_sort, stringResource(sort.label))
            )
        }
        DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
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

@Composable
internal fun PlaylistAdditionProblem(result: PlaylistAdditionResult?, unavailableNames: List<String> = emptyList()) {
    val message = when (result) {
        PlaylistAdditionResult.Failed -> stringResource(R.string.playlist_addition_failed)
        is PlaylistAdditionResult.Unavailable -> pluralStringResource(
            R.plurals.playlist_addition_unavailable, result.playlistIds.size, result.playlistIds.size
        )
        else -> return
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        if (unavailableNames.isNotEmpty()) {
            Text(
                text = unavailableNames.joinToString(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private val PlaylistPickerSort.label: Int
    get() = when (this) {
        PlaylistPickerSort.RECENTLY_MODIFIED -> R.string.playlist_picker_sort_recent
        PlaylistPickerSort.NAME_ASCENDING -> R.string.playlist_picker_sort_ascending
        PlaylistPickerSort.NAME_DESCENDING -> R.string.playlist_picker_sort_descending
    }
