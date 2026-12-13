package io.github.rsgarrido.sazanami.ui.library

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.FolderSelection
import io.github.rsgarrido.sazanami.data.FolderSelectionMode
import io.github.rsgarrido.sazanami.data.LibraryFolder
import io.github.rsgarrido.sazanami.mediaaccess.folderArtworkLocationLabel
import io.github.rsgarrido.sazanami.ui.AppShellIcons
import io.github.rsgarrido.sazanami.ui.readableContentWidth

@Composable
internal fun OnboardingFolderSelectionScreen(
    libraryFolders: List<LibraryFolder>,
    folderSelectionMode: FolderSelectionMode,
    selectedLibraryFolders: Set<String>,
    excludedLibraryFolders: Set<String>,
    onFolderToggle: (String) -> Unit,
    onClearSelectionClick: () -> Unit,
    folderArtworkTreeUri: Uri? = null,
    onChooseFolderArtwork: () -> Unit = {},
    isDiscoveryLoading: Boolean = false,
    isSaving: Boolean = false,
    onContinueClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tree = remember(libraryFolders) { OnboardingFolderTree(libraryFolders) }
    val selection = remember(folderSelectionMode, selectedLibraryFolders, excludedLibraryFolders) {
        FolderSelection(folderSelectionMode, selectedLibraryFolders, excludedLibraryFolders)
    }
    val selectionSummary = remember(tree, selection) { tree.evaluate(selection) }
    var expandedPaths by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val expandedSet = remember(expandedPaths) { expandedPaths.toSet() }
    val visibleFolders = remember(tree, expandedSet) { tree.visibleFolders(expandedSet) }
    val hasSubfolders = remember(libraryFolders) { libraryFolders.any(LibraryFolder::hasChildren) }
    var artworkExpanded by rememberSaveable { mutableStateOf(false) }
    var submissionPending by remember { mutableStateOf(false) }
    LaunchedEffect(submissionPending) {
        // Reject repeat input before the next composition. The controller owns the save state.
        if (submissionPending) submissionPending = false
    }

    val isSubmitting = isSaving || submissionPending
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .readableContentWidth()
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag("onboarding_folder_list"),
                contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 12.dp)
            ) {
                item {
                    Column(
                        modifier = Modifier.padding(bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.onboarding_music_title),
                            style = MaterialTheme.typography.headlineMedium,
                            modifier = Modifier.semantics { heading() }
                        )
                        OnboardingSupportingText(
                            text = stringResource(R.string.onboarding_music_intro),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (hasSubfolders && !isDiscoveryLoading) {
                            OnboardingSupportingText(stringResource(R.string.onboarding_music_parent_note))
                        }
                    }
                }
                if (isDiscoveryLoading) {
                    item {
                        CircularProgressIndicator(
                            modifier = Modifier.padding(vertical = 12.dp).size(20.dp),
                            strokeWidth = 2.dp
                        )
                    }
                } else {
                    if (libraryFolders.isEmpty()) {
                        item {
                            OnboardingSupportingText(
                                text = stringResource(R.string.onboarding_music_no_folders),
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                    }
                    items(visibleFolders, key = LibraryFolder::path) { folder ->
                        OnboardingFolderRow(
                            folder = folder,
                            state = selectionSummary.statesByPath.getValue(folder.path).toToggleableState(),
                            location = tree.locationHints[folder.path]?.displayLabel(),
                            isExpanded = folder.path in expandedSet,
                            enabled = !isSubmitting,
                            onSelect = {
                                if (!isSaving && !submissionPending) onFolderToggle(folder.path)
                            },
                            onExpand = {
                                if (!isSaving && !submissionPending) {
                                    expandedPaths = if (folder.path in expandedPaths) {
                                        expandedPaths - folder.path
                                    } else {
                                        expandedPaths + folder.path
                                    }
                                }
                            }
                        )
                    }
                    item {
                        OnboardingArtworkDisclosure(
                            treeUri = folderArtworkTreeUri,
                            expanded = artworkExpanded,
                            enabled = !isSubmitting,
                            onExpand = {
                                if (!isSaving && !submissionPending) artworkExpanded = !artworkExpanded
                            },
                            onChoose = {
                                if (!isSaving && !submissionPending) onChooseFolderArtwork()
                            },
                            modifier = Modifier.padding(top = 12.dp)
                        )
                    }
                }
            }

            OnboardingFolderFooter(
                selectedSongCount = selectionSummary.selectedSongCount,
                canClear = selectionSummary.selectedSongCount > 0 ||
                    selectedLibraryFolders.isNotEmpty() || excludedLibraryFolders.isNotEmpty(),
                isDiscoveryLoading = isDiscoveryLoading,
                isSubmitting = isSubmitting,
                onClearSelection = {
                    if (!isSaving && !submissionPending) onClearSelectionClick()
                },
                onContinue = {
                    if (!isDiscoveryLoading && !isSaving && !submissionPending) {
                        submissionPending = true
                        onContinueClick()
                    }
                }
            )
        }
    }
}

@Composable
private fun OnboardingFolderRow(
    folder: LibraryFolder,
    state: ToggleableState,
    location: String?,
    isExpanded: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    onExpand: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (folder.depth.coerceAtMost(3) * 12).dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("onboarding_folder_row:${folder.path}")
                .triStateToggleable(state, enabled = enabled, role = Role.Checkbox, onClick = onSelect)
                .padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = AppShellIcons.Folder,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(Modifier.weight(1f)) {
                Text(text = folder.name, style = MaterialTheme.typography.titleMedium)
                OnboardingSupportingText(
                    text = pluralStringResource(
                        R.plurals.onboarding_folder_song_count, folder.songCount, folder.songCount
                    )
                )
                if (location != null) {
                    OnboardingSupportingText(text = location)
                }
            }
            TriStateCheckbox(state = state, onClick = null, enabled = enabled)
        }
        if (folder.hasChildren) {
            val folderLabel = if (location == null) {
                folder.name
            } else {
                stringResource(R.string.onboarding_music_location_hint, folder.name, location)
            }
            val disclosureState = disclosureStateLabel(isExpanded)
            IconButton(
                onClick = onExpand,
                enabled = enabled,
                modifier = Modifier
                    .size(FolderDisclosureSize)
                    .testTag("onboarding_folder_expand:${folder.path}")
                    .semantics { stateDescription = disclosureState }
            ) {
                Icon(
                    imageVector = if (isExpanded) Icons.Filled.ExpandMore else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = stringResource(
                        if (isExpanded) R.string.folder_selection_collapse else R.string.folder_selection_expand,
                        folderLabel
                    )
                )
            }
        } else {
            Spacer(Modifier.width(FolderDisclosureSize))
        }
    }
}

private val FolderDisclosureSize = 48.dp

@Composable
private fun OnboardingFolderLocationHint.displayLabel(): String? {
    val storageLabel = when (storage) {
        OnboardingFolderStorage.INTERNAL -> stringResource(R.string.library_folder_internal_storage)
        OnboardingFolderStorage.REMOVABLE -> stringResource(R.string.onboarding_music_removable_storage)
        null -> null
    }
    val volume = volumeLabel
    val location = when {
        storageLabel != null && volume != null ->
            stringResource(R.string.onboarding_music_storage_volume, storageLabel, volume)
        else -> storageLabel ?: volume
    }
    val parent = parentLabel
    return if (parent != null && location != null) {
        stringResource(R.string.onboarding_music_location_hint, parent, location)
    } else {
        parent ?: location
    }
}

@Composable
private fun OnboardingArtworkDisclosure(
    treeUri: Uri?,
    expanded: Boolean,
    enabled: Boolean,
    onExpand: () -> Unit,
    onChoose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val disclosureState = disclosureStateLabel(expanded)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("onboarding_folder_artwork")
                    .clickable(enabled = enabled, role = Role.Button, onClick = onExpand)
                    .semantics { stateDescription = disclosureState }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.folder_selection_artwork_optional),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandMore else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null
                )
            }
            if (expanded) {
                Column(
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OnboardingSupportingText(stringResource(R.string.onboarding_music_artwork_explanation))
                    if (treeUri != null) {
                        OnboardingSupportingText(folderArtworkLocationLabel(LocalResources.current, treeUri))
                    }
                    OutlinedButton(
                        onClick = onChoose,
                        enabled = enabled,
                        modifier = Modifier.testTag("onboarding_folder_artwork_choose")
                    ) {
                        Text(
                            text = stringResource(
                                if (treeUri == null) {
                                    R.string.folder_selection_allow_artwork
                                } else {
                                    R.string.folder_selection_change_artwork
                                }
                            )
                        )
                    }
                    OnboardingSupportingText(stringResource(R.string.onboarding_music_artwork_settings_later))
                }
            }
        }
    }
}

@Composable
private fun OnboardingFolderFooter(
    selectedSongCount: Int,
    canClear: Boolean,
    isDiscoveryLoading: Boolean,
    isSubmitting: Boolean,
    onClearSelection: () -> Unit,
    onContinue: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("onboarding_folder_footer"),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column {
            HorizontalDivider()
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                if (!isDiscoveryLoading) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = pluralStringResource(
                                R.plurals.onboarding_music_selected_songs,
                                selectedSongCount,
                                selectedSongCount
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = onClearSelection,
                            enabled = canClear && !isSubmitting,
                            modifier = Modifier.testTag("onboarding_folder_clear")
                        ) {
                            Text(text = stringResource(R.string.folder_selection_clear))
                        }
                    }
                }
                Button(
                    onClick = onContinue,
                    enabled = !isDiscoveryLoading && !isSubmitting,
                    modifier = Modifier.fillMaxWidth().testTag("onboarding_folder_continue")
                ) {
                    Text(
                        text = stringResource(
                            when {
                                isSubmitting -> R.string.onboarding_music_preparing
                                isDiscoveryLoading -> R.string.onboarding_music_finding
                                selectedSongCount > 0 -> R.string.onboarding_music_build
                                else -> R.string.onboarding_music_continue_empty
                            }
                        ),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
            }
        }
    }
}

@Composable
private fun disclosureStateLabel(expanded: Boolean): String = stringResource(
    if (expanded) R.string.onboarding_music_artwork_expanded else R.string.onboarding_music_artwork_collapsed
)

@Composable
private fun OnboardingSupportingText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
