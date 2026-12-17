package io.github.rsgarrido.sazanami.ui.settings

import android.content.Context
import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.preferences.DefaultPlayerPresetStorage
import io.github.rsgarrido.sazanami.data.preferences.DefaultPlayerPresetWriteResult
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerBuiltInPreset
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerPresetConstraints
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerPresetIdentity
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerPresetIdentity.User
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPreset
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPresetError
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPresetState
import io.github.rsgarrido.sazanami.ui.readableContentWidth
import java.util.UUID
import kotlinx.coroutines.launch

private enum class NameOperation(@get:StringRes val label: Int, @get:StringRes val confirmation: Int) {
    CREATE(R.string.default_player_presets_create, R.string.default_player_presets_create),
    DUPLICATE(R.string.default_player_presets_duplicate, R.string.default_player_presets_duplicate),
    RENAME(R.string.default_player_presets_rename, R.string.default_player_presets_save)
}

private sealed interface PresetDialog {
    val target: DefaultPlayerPresetIdentity

    data class Name(
        override val target: DefaultPlayerPresetIdentity,
        val operation: NameOperation,
        val initialName: String
    ) : PresetDialog

    data class Delete(override val target: User, val name: String) : PresetDialog
}

/** The observed catalog is authoritative. Dialogs retain only an identity, epoch, and local input. */
@Composable
internal fun DefaultPlayerPresetManagementScreen(
    storage: DefaultPlayerPresetStorage?,
    onOperation: suspend (DefaultPlayerPresetManagementAction, replacementEpoch: Long) -> DefaultPlayerPresetWriteResult,
    onCustomize: (DefaultPlayerPresetIdentity, replacementEpoch: Long) -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    onRetryInitialization: (() -> Unit)? = null
) {
    val writable = storage as? DefaultPlayerPresetStorage.Writable
    val epoch = writable?.replacementEpoch
    val latestEpoch by rememberUpdatedState(epoch)
    val catalog = writable?.catalog?.state ?: (storage as? DefaultPlayerPresetStorage.ReadOnly)?.safeState
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var dialog by remember(epoch) { mutableStateOf<PresetDialog?>(null) }
    var name by remember(epoch, dialog) { mutableStateOf((dialog as? PresetDialog.Name)?.initialName.orEmpty()) }
    var pending by remember(epoch) { mutableStateOf(false) }
    var dialogError by remember(epoch, dialog) { mutableStateOf<Int?>(null) }
    var pageError by remember(epoch) { mutableStateOf<Int?>(null) }
    val enabled = epoch != null && !pending
    val builtInNames = displayedBuiltInPresetNames()

    LaunchedEffect(catalog, dialog) {
        val target = dialog?.target
        if (target != null && catalog?.resolve(target) == null) {
            dialog = null
            pageError = R.string.default_player_presets_missing
        }
    }
    fun submit(action: DefaultPlayerPresetManagementAction) {
        val expectedEpoch = epoch ?: return
        if (pending) return
        pending = true
        pageError = null
        scope.launch {
            try {
                val result = onOperation(action, expectedEpoch)
                if (latestEpoch != expectedEpoch) return@launch
                when (result) {
                    is DefaultPlayerPresetWriteResult.Success -> dialog = null
                    else -> {
                        val message = result.errorMessageRes()
                        if (dialog == null) pageError = message else dialogError = message
                    }
                }
            } finally {
                pending = false
            }
        }
    }

    val navigateBack = { if (!pending) onBackClick() }
    BackHandler(onBack = navigateBack)
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).readableContentWidth()) {
        SettingsSubpageHeader(stringResource(R.string.default_player_presets_title), navigateBack)
        val status = when (storage) {
            null, DefaultPlayerPresetStorage.Uninitialized -> R.string.default_player_presets_loading
            is DefaultPlayerPresetStorage.ReadFailed -> R.string.default_player_presets_read_failed
            is DefaultPlayerPresetStorage.ReadOnly -> R.string.default_player_presets_read_only
            is DefaultPlayerPresetStorage.Writable -> null
        }
        status?.let {
            SettingsFooterNote(
                stringResource(it),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
        if (storage is DefaultPlayerPresetStorage.ReadFailed && onRetryInitialization != null) {
            TextButton(onClick = onRetryInitialization, modifier = Modifier.padding(horizontal = 12.dp)) {
                Text(stringResource(R.string.default_player_presets_retry))
            }
        }
        pageError?.let { PresetPageError(it) }
        if (catalog != null) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag("defaultPlayerPresetList").selectableGroup(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)
            ) {
                val builtIns = DefaultPlayerPresetState.builtInPresets
                item {
                    PresetGroupTitle(R.string.default_player_presets_built_in,
                        Modifier.padding(start = 4.dp, top = 12.dp, bottom = 8.dp))
                }
                itemsIndexed(builtIns, key = { _, preset -> presetRowKey(preset.identity) }) { index, preset ->
                    val presetName = preset.displayName()
                    PresetRow(
                        preset = preset,
                        selected = writable != null && catalog.selectedIdentity == preset.identity,
                        enabled = enabled,
                        firstInGroup = index == 0,
                        lastInGroup = index == builtIns.lastIndex,
                        onSelect = { submit(DefaultPlayerPresetManagementAction.Select(preset.identity)) },
                        onCustomize = epoch?.let { expectedEpoch -> { onCustomize(preset.identity, expectedEpoch) } },
                        onDuplicate = {
                            dialog = PresetDialog.Name(preset.identity, NameOperation.DUPLICATE,
                                suggestedCopyName(context, presetName, catalog, builtInNames))
                        }
                    )
                }
                item {
                    CustomPresetGroupHeader(
                        enabled = enabled,
                        onCreate = { dialog = PresetDialog.Name(catalog.selectedIdentity, NameOperation.CREATE, "") }
                    )
                }
                val customPresets = catalog.customPresets
                if (customPresets.isEmpty() && writable != null) {
                    item {
                        PresetGroupSurface(first = true, last = true) {
                            SettingsFooterNote(stringResource(R.string.default_player_presets_empty))
                        }
                    }
                }
                itemsIndexed(customPresets, key = { _, preset -> presetRowKey(preset.identity) }) { index, preset ->
                    PresetRow(
                        preset = preset,
                        selected = writable != null && catalog.selectedIdentity == preset.identity,
                        enabled = enabled,
                        firstInGroup = index == 0,
                        lastInGroup = index == customPresets.lastIndex,
                        onSelect = { submit(DefaultPlayerPresetManagementAction.Select(preset.identity)) },
                        onCustomize = epoch?.let { expectedEpoch -> { onCustomize(preset.identity, expectedEpoch) } },
                        onDuplicate = {
                            dialog = PresetDialog.Name(preset.identity, NameOperation.DUPLICATE,
                                suggestedCopyName(context, preset.name, catalog, builtInNames))
                        },
                        onRename = { dialog = PresetDialog.Name(preset.identity, NameOperation.RENAME, preset.name) },
                        onDelete = { dialog = PresetDialog.Delete(preset.identity, preset.name) }
                    )
                }
            }
        }
    }

    val dismiss = { if (!pending) dialog = null }
    val properties = DialogProperties(dismissOnBackPress = !pending, dismissOnClickOutside = !pending)
    when (val prompt = dialog) {
        is PresetDialog.Name -> DefaultPlayerPresetNameDialog(
            titleRes = prompt.operation.label,
            confirmRes = prompt.operation.confirmation,
            name = name,
            errorRes = dialogError,
            pending = pending,
            onNameChange = {
                name = it
                dialogError = null
            },
            onConfirm = {
                if (prompt.operation == NameOperation.RENAME) {
                    submit(DefaultPlayerPresetManagementAction.Rename(prompt.target as User, name))
                } else {
                    submit(DefaultPlayerPresetManagementAction.Copy(
                        prompt.target, User(UUID.randomUUID().toString()), name,
                        selectAfterSave = prompt.operation == NameOperation.CREATE
                    ))
                }
            },
            onDismiss = dismiss,
            retainedName = if (prompt.operation == NameOperation.RENAME) {
                (catalog?.resolve(prompt.target) as? DefaultPlayerPreset.Custom)?.name
            } else null
        )
        is PresetDialog.Delete -> AlertDialog(
            onDismissRequest = dismiss,
            properties = properties,
            title = { Text(stringResource(R.string.default_player_presets_delete)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (catalog?.selectedIdentity == prompt.target) stringResource(
                            R.string.default_player_presets_delete_active_message, prompt.name,
                            stringResource(R.string.modern_choice_default)
                        ) else stringResource(R.string.default_player_presets_delete_message, prompt.name)
                    )
                    dialogError?.let { PresetPageError(it, padded = false) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !pending,
                    modifier = Modifier.testTag("defaultPlayerPresetConfirm"),
                    onClick = { submit(DefaultPlayerPresetManagementAction.Delete(prompt.target)) }
                ) {
                    Text(stringResource(R.string.default_player_presets_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(enabled = !pending, onClick = dismiss) { Text(stringResource(R.string.settings_cancel)) } }
        )
        null -> Unit
    }
}

@Composable
internal fun DefaultPlayerPresetNameDialog(
    @StringRes titleRes: Int,
    @StringRes confirmRes: Int,
    name: String,
    @StringRes errorRes: Int?,
    pending: Boolean,
    onNameChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmEnabled: Boolean = true,
    @StringRes progressRes: Int? = null,
    retainedName: String? = null
) {
    val builtInNames = displayedBuiltInPresetNames()
    var builtInCollision by remember(name) { mutableStateOf(false) }
    val displayedError = if (builtInCollision) R.string.default_player_presets_name_builtin else errorRes
    AlertDialog(
        onDismissRequest = { if (!pending) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = !pending, dismissOnClickOutside = !pending),
        title = { Text(stringResource(titleRes)) },
        text = {
            // Keep the dialog actions outside the field's scroll area when the IME limits height.
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = onNameChange,
                    modifier = Modifier.fillMaxWidth().testTag("defaultPlayerPresetName"),
                    label = { Text(stringResource(R.string.default_player_presets_name)) },
                    singleLine = true,
                    enabled = !pending,
                    isError = displayedError != null,
                    supportingText = displayedError?.let { error -> { PresetPageError(error, padded = false) } }
                )
                if (pending && progressRes != null) {
                    SettingsFooterNote(
                        stringResource(progressRes),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !pending && confirmEnabled,
                modifier = Modifier.testTag("defaultPlayerPresetConfirm"),
                onClick = {
                    builtInCollision = name.trim() != retainedName && hasBuiltInName(name, builtInNames)
                    if (!builtInCollision) onConfirm()
                }
            ) {
                Text(stringResource(confirmRes))
            }
        },
        dismissButton = {
            TextButton(enabled = !pending, onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) }
        }
    )
}

@Composable
private fun displayedBuiltInPresetNames(): List<String> =
    DefaultPlayerPresetState.builtInPresets.map { preset -> preset.displayName() }

@Composable
private fun PresetGroupTitle(@StringRes title: Int, modifier: Modifier = Modifier) {
    Text(
        stringResource(title),
        modifier = modifier.semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomPresetGroupHeader(enabled: Boolean, onCreate: () -> Unit) {
    val createDescription = stringResource(R.string.default_player_presets_create)
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier.heightIn(min = 48.dp).padding(start = 4.dp, end = 8.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            PresetGroupTitle(R.string.default_player_presets_custom)
        }
        FilledTonalButton(
            enabled = enabled,
            onClick = onCreate,
            modifier = Modifier.testTag("defaultPlayerPresetCreate")
                .semantics { contentDescription = createDescription }
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                stringResource(R.string.default_player_presets_create_short),
                modifier = Modifier.padding(start = 6.dp).clearAndSetSemantics {}
            )
        }
    }
}

/** Shape the ends of each group while keeping every preset independently lazy and keyed. */
@Composable
private fun PresetGroupSurface(first: Boolean, last: Boolean, content: @Composable () -> Unit) {
    val top = if (first) 16.dp else 0.dp
    val bottom = if (last) 16.dp else 0.dp
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
    ) {
        Column {
            content()
            if (!last) HorizontalDivider(
                modifier = Modifier.padding(horizontal = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f)
            )
        }
    }
}

@Composable
private fun PresetRow(
    preset: DefaultPlayerPreset,
    selected: Boolean,
    enabled: Boolean,
    firstInGroup: Boolean,
    lastInGroup: Boolean,
    onSelect: () -> Unit,
    onCustomize: (() -> Unit)?,
    onDuplicate: () -> Unit,
    onRename: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null
) {
    val name = preset.displayName()
    val builtIn = preset is DefaultPlayerPreset.BuiltIn
    val rowKey = presetRowKey(preset.identity)
    var menuOpen by remember(enabled) { mutableStateOf(false) }
    PresetGroupSurface(firstInGroup, lastInGroup) {
        Row(
            Modifier.fillMaxWidth().then(
                if (selected) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = .09f))
                else Modifier
            ).padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier.weight(1f)
                    .testTag(rowKey)
                    .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                RadioButton(selected = selected, onClick = null, enabled = enabled)
                Text(
                    name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    overflow = TextOverflow.Ellipsis, maxLines = 2
                )
            }
            if (!builtIn && onCustomize != null) {
                IconButton(
                    onClick = onCustomize,
                    enabled = enabled,
                    modifier = Modifier.size(48.dp).testTag("$rowKey-customize")
                ) {
                    Icon(Icons.Default.Tune, contentDescription = stringResource(R.string.default_player_presets_customize))
                }
            }
            Box {
                IconButton(enabled = enabled, onClick = { menuOpen = true }, modifier = Modifier.testTag(
                    "$rowKey-actions"
                )) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = stringResource(
                            if (builtIn) R.string.default_player_presets_builtin_actions else R.string.default_player_presets_custom_actions,
                            name
                        )
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (builtIn && onCustomize != null) {
                        PresetMenuItem(R.string.default_player_presets_customize_copy) {
                            menuOpen = false
                            onCustomize()
                        }
                    }
                    PresetMenuItem(R.string.default_player_presets_duplicate) {
                        menuOpen = false
                        onDuplicate()
                    }
                    onRename?.let {
                        PresetMenuItem(R.string.default_player_presets_rename) {
                            menuOpen = false
                            it()
                        }
                    }
                    onDelete?.let {
                        PresetMenuItem(R.string.default_player_presets_delete) {
                            menuOpen = false
                            it()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetMenuItem(@StringRes title: Int, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(stringResource(title)) }, onClick = onClick)
}

@Composable
private fun PresetPageError(@StringRes error: Int, padded: Boolean = true) {
    Text(
        stringResource(error),
        modifier = Modifier.then(if (padded) Modifier.padding(horizontal = 16.dp, vertical = 8.dp) else Modifier)
            .semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall
    )
}

@Composable
internal fun DefaultPlayerPreset.displayName(): String = when (this) {
    is DefaultPlayerPreset.Custom -> name
    is DefaultPlayerPreset.BuiltIn -> stringResource(identity.preset.displayNameRes())
}

internal fun DefaultPlayerPreset.displayName(resources: Resources): String = when (this) {
    is DefaultPlayerPreset.Custom -> name
    is DefaultPlayerPreset.BuiltIn -> resources.getString(identity.preset.displayNameRes())
}

@StringRes
private fun DefaultPlayerBuiltInPreset.displayNameRes(): Int = when (this) {
    DefaultPlayerBuiltInPreset.DEFAULT -> R.string.modern_choice_default
    DefaultPlayerBuiltInPreset.ARTWORK_FOCUS -> R.string.modern_preset_artwork_focus
    DefaultPlayerBuiltInPreset.MINIMAL -> R.string.modern_preset_minimal
    DefaultPlayerBuiltInPreset.COLORFUL -> R.string.modern_preset_colorful
    DefaultPlayerBuiltInPreset.IMMERSIVE -> R.string.modern_preset_immersive
}

@StringRes
internal fun DefaultPlayerPresetWriteResult.errorMessageRes(): Int = when (this) {
    is DefaultPlayerPresetWriteResult.Success -> error("A successful preset operation has no error message")
    is DefaultPlayerPresetWriteResult.Blocked -> R.string.default_player_presets_unavailable
    is DefaultPlayerPresetWriteResult.SerializationFailed,
    is DefaultPlayerPresetWriteResult.StorageFailed -> R.string.default_player_presets_write_failed
    is DefaultPlayerPresetWriteResult.Rejected -> when (reason) {
        DefaultPlayerPresetError.BLANK_NAME -> R.string.default_player_presets_name_blank
        DefaultPlayerPresetError.NAME_TOO_LONG -> R.string.default_player_presets_name_too_long
        DefaultPlayerPresetError.DUPLICATE_NAME -> R.string.default_player_presets_name_duplicate
        DefaultPlayerPresetError.UNKNOWN_PRESET -> R.string.default_player_presets_missing
        DefaultPlayerPresetError.CATALOG_REPLACED -> R.string.default_player_presets_replaced
        DefaultPlayerPresetError.SOURCE_CHANGED -> R.string.default_player_presets_source_changed
        DefaultPlayerPresetError.NO_CHANGES -> R.string.default_player_editor_clean_apply
        DefaultPlayerPresetError.IMMUTABLE_PRESET -> R.string.default_player_presets_builtin_immutable
        DefaultPlayerPresetError.INVALID_IDENTIFIER,
        DefaultPlayerPresetError.DUPLICATE_IDENTIFIER -> R.string.default_player_presets_identity_failed
        DefaultPlayerPresetError.UNSUPPORTED_LAYOUT_SCHEMA -> R.string.default_player_presets_read_only
    }
}

private fun hasBuiltInName(name: String, builtInNames: List<String>): Boolean {
    val key = DefaultPlayerPresetConstraints.nameComparisonKey(name)
    return DefaultPlayerPresetConstraints.isImmersiveFactoryName(key) ||
        builtInNames.any { DefaultPlayerPresetConstraints.nameComparisonKey(it) == key }
}

private fun suggestedCopyName(
    context: Context,
    source: String,
    catalog: DefaultPlayerPresetState,
    builtInNames: List<String>
): String {
    val reserved = builtInNames + catalog.customPresets.map { it.name }
    fun format(name: String, index: Int): String = if (index == 1) {
        context.getString(R.string.default_player_presets_copy_name, name)
    } else {
        context.getString(R.string.default_player_presets_copy_name_numbered, name, index)
    }
    return generateSequence(1) { it + 1 }.map { index ->
        val affixes = format("", index)
        val capacity = DefaultPlayerPresetConstraints.MAX_NAME_CHARACTERS - affixes.codePointCount(0, affixes.length)
        val safeCount = source.codePointCount(0, source.length).coerceIn(0, capacity.coerceAtLeast(0))
        val base = source.substring(0, source.offsetByCodePoints(0, safeCount)).trim()
        format(base, index)
    }.first { DefaultPlayerPresetConstraints.isNameAvailable(it, reserved) }
}

private fun presetRowKey(identity: DefaultPlayerPresetIdentity): String = when (identity) {
    is DefaultPlayerPresetIdentity.BuiltIn -> "defaultPlayerPreset-builtIn-${identity.preset.id}"
    is User -> "defaultPlayerPreset-user-${identity.id}"
    DefaultPlayerPresetIdentity.MyPlayer -> error("Legacy My Player is not a catalog row")
}
