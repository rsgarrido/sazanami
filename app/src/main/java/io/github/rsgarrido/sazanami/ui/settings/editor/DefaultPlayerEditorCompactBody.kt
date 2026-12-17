package io.github.rsgarrido.sazanami.ui.settings.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerConfigurationSnapshot
import kotlin.math.roundToInt

private enum class CompactEditorSlot {
    Header, Categories, Fallback, Canvas, SampleControls, ResizeGrip, InsufficientSpace, Controls
}

/** Measured inside the space left by the editor header, status, and bottom actions. */
@Composable
internal fun DefaultPlayerEditorCompactBody(
    session: DefaultPlayerEditorSession,
    working: DefaultPlayerConfigurationSnapshot,
    modifier: Modifier,
    categories: @Composable () -> Unit,
    controls: @Composable () -> Unit
) {
    val choice = session.previewArrangement
    val expanded = session.isPreviewExpanded(DefaultPlayerEditorShell.Compact)
    val profile = if (expanded) choice.rememberProfile(working) else null

    SubcomposeLayout(modifier) { constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val chromeConstraints = constraints.copy(minHeight = 0)
        val header = subcompose(CompactEditorSlot.Header) {
            EditorPreviewHeader(session, DefaultPlayerEditorShell.Compact, expanded)
        }.single().measure(chromeConstraints)
        val categoryBar = subcompose(CompactEditorSlot.Categories, categories).single()
            .measure(chromeConstraints.copy(maxHeight = height - header.height))
        val bodyHeight = height - header.height - categoryBar.height
        val fallback = if (profile != null && profile.layout.arrangement != choice.arrangement) {
            subcompose(CompactEditorSlot.Fallback) { EditorPreviewFallback(profile.layout.arrangement) }
                .single().measure(chromeConstraints)
        } else null

        // The sample row and grip each use a 48 dp interaction target. The flexible part is the canvas.
        val touchHeight = 48.dp.roundToPx()
        val settingsReserve = compactEditorMinimumControlsHeight(fontScale).roundToPx()
        val canvasBudget = bodyHeight - (fallback?.height ?: 0) - 2 * touchHeight - settingsReserve
        val range = if (profile != null) choice.compactPreviewScaleRange(width.toDp(), canvasBudget.toDp()) else null
        // At a tight fit keep the header available so the user can collapse or choose a different profile.
        val previewItems = if (profile != null && range != null) {
            val scale = session.preferredPreviewScale.coerceIn(range)
            val canvasHeight = (choice.viewport.height * scale).roundToPx().coerceAtMost(canvasBudget)
            val canvas = subcompose(CompactEditorSlot.Canvas) {
                Box(Modifier.testTag("default_player_editor_preview")) {
                    EditorPreviewCanvas(session, working, choice, profile, Modifier.fillMaxSize())
                }
            }.single().measure(Constraints.fixed(width, canvasHeight))
            val sample = subcompose(CompactEditorSlot.SampleControls) { EditorSampleControls(session) }
                .single().measure(Constraints.fixed(width, touchHeight))
            val grip = subcompose(CompactEditorSlot.ResizeGrip) {
                key(session.category, choice) {
                    CompactPreviewResizeGrip(session, range, choice.viewport.height)
                }
            }.single().measure(Constraints.fixed(width, touchHeight))
            listOfNotNull(fallback, canvas, sample, grip)
        } else if (expanded && bodyHeight > settingsReserve) {
            val message = subcompose(CompactEditorSlot.InsufficientSpace) {
                Text(
                    stringResource(R.string.default_player_editor_preview_needs_space),
                    modifier = Modifier.padding(horizontal = editorPreviewCanvasInset),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }.single().measure(chromeConstraints.copy(maxHeight = bodyHeight - settingsReserve))
            listOf(message)
        } else emptyList()

        val settingsHeight = bodyHeight - previewItems.sumOf { it.height }
        val settings = subcompose(CompactEditorSlot.Controls, controls)
            .single().measure(Constraints.fixed(width, settingsHeight))
        layout(width, height) {
            var y = 0
            val items = listOf(header) + previewItems + listOf(categoryBar, settings)
            for (item in items) {
                item.placeRelative(0, y)
                y += item.height
            }
        }
    }
}

@Composable
private fun CompactPreviewResizeGrip(
    session: DefaultPlayerEditorSession,
    range: ClosedFloatingPointRange<Float>,
    simulatedHeight: Dp
) {
    val simulatedHeightPx = with(LocalDensity.current) { simulatedHeight.toPx() }
    val scale = session.preferredPreviewScale.coerceIn(range)
    val label = stringResource(R.string.default_player_editor_resize_preview)
    val sizeLabel = stringResource(R.string.default_player_editor_preview_scale, (scale * 100f).roundToInt())

    fun resizeBy(delta: Float): Boolean =
        session.resizePreview(session.preferredPreviewScale.coerceIn(range) + delta, range)

    val dragState = rememberDraggableState { resizeBy(it / simulatedHeightPx) }
    DisposableEffect(session) {
        onDispose { session.isResizingPreview = false }
    }
    Box(
        Modifier.fillMaxSize().testTag("default_player_editor_resize_preview")
            .semantics {
                contentDescription = label
                stateDescription = sizeLabel
                progressBarRangeInfo = ProgressBarRangeInfo(scale, range)
                setProgress(label) { session.resizePreview(it, range) }
            }
            .onKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (it.key) {
                    Key.DirectionUp -> resizeBy(.05f)
                    Key.DirectionDown -> resizeBy(-.05f)
                    else -> false
                }
            }
            .focusable()
            .draggable(
                state = dragState,
                orientation = Orientation.Vertical,
                onDragStarted = { session.isResizingPreview = true },
                onDragStopped = { session.isResizingPreview = false }
            )
    ) {
        HorizontalDivider(
            Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = editorPreviewCanvasInset),
            color = MaterialTheme.colorScheme.outlineVariant
        )
        Box(
            Modifier.align(Alignment.Center).size(36.dp, 4.dp)
                .background(MaterialTheme.colorScheme.onSurfaceVariant, RoundedCornerShape(2.dp))
        )
    }
}
