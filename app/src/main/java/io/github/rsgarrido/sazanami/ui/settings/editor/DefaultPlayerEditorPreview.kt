package io.github.rsgarrido.sazanami.ui.settings.editor

import android.net.Uri
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.player.audioquality.AudioQualityInfo
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerArrangement
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerConfigurationSnapshot
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPreview
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPreviewData
import io.github.rsgarrido.sazanami.ui.player.modern.ModernBackgroundAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.defaultPlayerUsesDarkStatusBarIcons
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkPalette
import io.github.rsgarrido.sazanami.ui.player.modern.ModernLandscapeLayout
import io.github.rsgarrido.sazanami.ui.player.modern.localizedLabel
import kotlin.math.roundToInt

@Composable
internal fun DefaultPlayerEditorPreview(
    session: DefaultPlayerEditorSession,
    working: DefaultPlayerConfigurationSnapshot,
    shell: DefaultPlayerEditorShell,
    modifier: Modifier = Modifier,
    canvasHeight: Dp? = null
) {
    val choice = session.previewArrangement
    val expanded = session.isPreviewExpanded(shell)
    Column(modifier) {
        EditorPreviewHeader(session, shell, expanded)
        if (expanded) {
            val profile = choice.rememberProfile(working)
            val contentSize = if (canvasHeight == null) Modifier.weight(1f) else Modifier
            Column(contentSize.fillMaxWidth().testTag("default_player_editor_preview")) {
                if (profile.layout.arrangement != choice.arrangement) {
                    EditorPreviewFallback(profile.layout.arrangement)
                }
                EditorPreviewCanvas(
                    session, working, choice, profile,
                    modifier = if (canvasHeight != null) Modifier.height(canvasHeight) else Modifier.weight(1f)
                )
                EditorSampleControls(session)
            }
        }
    }
}

@Composable
internal fun EditorPreviewHeader(
    session: DefaultPlayerEditorSession,
    shell: DefaultPlayerEditorShell,
    expanded: Boolean
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (expanded) {
            PreviewArrangementMenu(session.previewArrangement, Modifier.weight(1f)) { session.previewArrangement = it }
        } else {
            Text(
                stringResource(R.string.modern_preview),
                modifier = Modifier.weight(1f).padding(start = 8.dp),
                style = MaterialTheme.typography.labelLarge
            )
        }
        if (shell != DefaultPlayerEditorShell.Expanded) {
            IconButton(
                onClick = { session.togglePreview(shell) },
                modifier = Modifier.testTag("default_player_editor_toggle_preview")
            ) {
                Icon(
                    if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    stringResource(if (expanded) R.string.default_player_editor_hide_preview
                        else R.string.default_player_editor_show_preview)
                )
            }
        }
    }
}

@Composable
internal fun EditorPreviewFallback(arrangement: DefaultPlayerArrangement) {
    Text(
        stringResource(R.string.default_player_editor_preview_fallback, arrangement.label()),
        modifier = Modifier.padding(horizontal = editorPreviewCanvasInset),
        style = MaterialTheme.typography.bodySmall
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorSampleControls(session: DefaultPlayerEditorSession) {
    val interaction = remember { MutableInteractionSource() }
    val seekDescription = stringResource(R.string.default_player_editor_sample_seek)
    Row(
        Modifier.fillMaxWidth().padding(start = 8.dp, end = editorPreviewCanvasInset),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = session::toggleSamplePlayback) {
            Icon(
                if (session.isSamplePlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                stringResource(if (session.isSamplePlaying) R.string.default_player_editor_sample_pause
                    else R.string.default_player_editor_sample_play),
                modifier = Modifier.size(18.dp)
            )
        }
        Slider(
            value = session.samplePositionMs.toFloat(),
            onValueChange = { session.seekSample(it.roundToInt()) },
            valueRange = 0f..EDITOR_SAMPLE_DURATION_MS.toFloat(),
            interactionSource = interaction,
            thumb = { SliderDefaults.Thumb(interaction, thumbSize = DpSize(10.dp, 10.dp)) },
            track = { SliderDefaults.Track(it, Modifier.height(4.dp), drawStopIndicator = null, thumbTrackGapSize = 3.dp) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                .testTag("default_player_editor_sample_seek")
                .semantics { contentDescription = seekDescription }
        )
    }
}

@Composable
private fun PreviewArrangementMenu(
    choice: DefaultPlayerEditorPreviewArrangement,
    modifier: Modifier,
    onChange: (DefaultPlayerEditorPreviewArrangement) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        TextButton(
            onClick = { open = true },
            modifier = Modifier.testTag("default_player_editor_preview_arrangement")
        ) {
            Text(
                stringResource(R.string.default_player_editor_preview_choice, choice.arrangement.label()),
                modifier = Modifier.weight(1f, fill = false)
            )
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DefaultPlayerEditorPreviewArrangement.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.arrangement.label()) },
                    onClick = {
                        open = false
                        onChange(option)
                    },
                    modifier = Modifier.testTag("default_player_editor_arrangement_${option.name}")
                        .semantics { selected = choice == option }
                )
            }
        }
    }
}

@Composable
internal fun EditorPreviewCanvas(
    session: DefaultPlayerEditorSession,
    working: DefaultPlayerConfigurationSnapshot,
    choice: DefaultPlayerEditorPreviewArrangement,
    profile: DefaultPlayerEditorPreviewProfile,
    modifier: Modifier
) {
    val data = rememberEditorSample().copy(
        currentPosition = session.samplePositionMs, isPlaying = session.isSamplePlaying
    )
    val description = stringResource(R.string.default_player_editor_preview_image, profile.layout.arrangement.label())
    // Fit a representative logical viewport into the canvas. Children see scaled dp/sp, so
    // horizontal geometry is resolved before the visual scale and never uses the editor pane size.
    BoxWithConstraints(
        modifier.fillMaxWidth().padding(horizontal = editorPreviewCanvasInset)
            .testTag("default_player_editor_preview_canvas"),
        contentAlignment = Alignment.Center
    ) {
        val scale = minOf(maxWidth / choice.viewport.width, maxHeight / choice.viewport.height, 1f)
        if (scale <= 0f) return@BoxWithConstraints
        val density = LocalDensity.current
        Box(
            Modifier.size(choice.viewport.width * scale, choice.viewport.height * scale)
                .clip(RoundedCornerShape(16.dp))
                .testTag("default_player_editor_preview_${profile.layout.arrangement.name}")
                .semantics {
                    role = Role.Image
                    contentDescription = description
                }
        ) {
            CompositionLocalProvider(LocalDensity provides Density(density.density * scale, fontScale = 1f)) {
                DefaultPlayerPreview(
                    data = data,
                    appearance = working.appearance,
                    layout = profile.layout,
                    modifier = Modifier.fillMaxSize(),
                    runtimePlan = profile.plan,
                    statusBarInset = editorPreviewStatusBarHeight
                )
                if (working.appearance.showStatusBar) {
                    EditorSampleStatusBar(working.appearance.background, profile.plan.hasImmersiveArtwork)
                }
            }
        }
    }
}

@Composable
private fun EditorSampleStatusBar(background: ModernBackgroundAppearance, immersiveArtwork: Boolean) {
    val foreground = if (!immersiveArtwork && defaultPlayerUsesDarkStatusBarIcons(background)) Color.Black else Color.White
    Row(
        Modifier.fillMaxWidth().height(editorPreviewStatusBarHeight)
            .testTag("default_player_editor_sample_status_bar")
            .clearAndSetSemantics {}
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("9:41", color = foreground, style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            for (icon in listOf(Icons.Filled.SignalCellularAlt, Icons.Filled.Wifi, Icons.Filled.BatteryFull)) {
                Icon(icon, contentDescription = null, tint = foreground, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun DefaultPlayerArrangement.label(): String = when (this) {
    DefaultPlayerArrangement.Vertical -> stringResource(R.string.default_player_editor_vertical)
    DefaultPlayerArrangement.Balanced -> ModernLandscapeLayout.BALANCED.localizedLabel()
    DefaultPlayerArrangement.WideWaveform -> ModernLandscapeLayout.WIDE_WAVEFORM.localizedLabel()
}

@Composable
internal fun rememberEditorSample(): DefaultPlayerPreviewData {
    val packageName = LocalContext.current.packageName
    val title = stringResource(R.string.default_player_editor_sample_track)
    val album = stringResource(R.string.default_player_editor_sample_album)
    return remember(packageName, title, album) {
        DefaultPlayerPreviewData(
            song = Song(
                id = -1,
                title = title,
                artist = "Sazanami",
                album = album,
                trackNumber = 1,
                duration = EDITOR_SAMPLE_DURATION_MS.toLong(),
                uri = Uri.EMPTY,
                filePath = "default-player-editor-sample",
                folderPath = "",
                albumArtUri = Uri.parse("android.resource://$packageName/${R.drawable.editor_sample_quiet_tide}")
            ),
            currentPosition = 0,
            duration = EDITOR_SAMPLE_DURATION_MS,
            audioQualityInfo = AudioQualityInfo("FLAC", 24, 48_000, null),
            artworkPalette = ModernArtworkPalette(
                dominant = Color(0xFF142E3C),
                primary = Color(0xFF347C80),
                secondary = Color(0xFF774E52),
                accent = Color(0xFFFFC8A1),
                readableForeground = Color.White
            )
        )
    }
}
