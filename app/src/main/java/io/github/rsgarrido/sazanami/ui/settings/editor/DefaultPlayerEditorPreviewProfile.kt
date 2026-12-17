package io.github.rsgarrido.sazanami.ui.settings.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerArrangement
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerConfigurationSnapshot
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerInsets
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerLayout
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerRuntimePlan
import io.github.rsgarrido.sazanami.ui.player.modern.ModernLandscapeLayout
import io.github.rsgarrido.sazanami.ui.player.modern.modernAudioQualityPillHeight
import io.github.rsgarrido.sazanami.ui.player.modern.resolveDefaultPlayerLayout

internal val editorPreviewCanvasInset = 16.dp
internal val editorPreviewStatusBarHeight = 24.dp
// Reserve representative system bars inside the simulated window, before fitting it into the editor.
internal val editorPreviewInsets = DefaultPlayerInsets(top = editorPreviewStatusBarHeight, bottom = 24.dp)
// The bundled Quiet Tide image is 640 × 640. The preview never inspects live artwork.
private const val EDITOR_PREVIEW_ARTWORK_ASPECT = 1f
internal const val MIN_COMPACT_EDITOR_PREVIEW_SCALE = .18f
internal const val DEFAULT_COMPACT_EDITOR_PREVIEW_SCALE = .28f

// Leave room for several 48 dp controls, with extra room for wrapping labels at larger text sizes.
internal fun compactEditorMinimumControlsHeight(fontScale: Float): Dp =
    144.dp + 48.dp * (fontScale - 1f).coerceAtLeast(0f)

/** Simulated viewports use representative text sizing, independently of the editor chrome. */
internal enum class DefaultPlayerEditorPreviewArrangement(
    val viewport: DpSize,
    val arrangement: DefaultPlayerArrangement,
    private val preference: ModernLandscapeLayout
) {
    Vertical(DpSize(412.dp, 900.dp), DefaultPlayerArrangement.Vertical, ModernLandscapeLayout.BALANCED),
    Balanced(DpSize(1280.dp, 720.dp), DefaultPlayerArrangement.Balanced, ModernLandscapeLayout.BALANCED),
    WideWaveform(DpSize(1280.dp, 720.dp), DefaultPlayerArrangement.WideWaveform, ModernLandscapeLayout.WIDE_WAVEFORM);

    /** [canvasBudget] is the height left after the measured chrome and the settings reserve. */
    fun compactPreviewScaleRange(paneWidth: Dp, canvasBudget: Dp): ClosedFloatingPointRange<Float>? {
        val maximum = minOf(widthFittedHeight(paneWidth), canvasBudget) / viewport.height
        return if (maximum > MIN_COMPACT_EDITOR_PREVIEW_SCALE) MIN_COMPACT_EDITOR_PREVIEW_SCALE..maximum else null
    }

    fun constrainedCanvasHeight(paneWidth: Dp): Dp = minOf(widthFittedHeight(paneWidth), 180.dp)

    private fun widthFittedHeight(paneWidth: Dp): Dp =
        (paneWidth - editorPreviewCanvasInset * 2).coerceIn(0.dp, viewport.width) *
            (viewport.height / viewport.width)

    fun resolve(
        working: DefaultPlayerConfigurationSnapshot,
        verticalPillHeight: Dp? = null
    ): DefaultPlayerEditorPreviewProfile {
        val layout = resolveDefaultPlayerLayout(
            width = viewport.width,
            height = viewport.height,
            insets = editorPreviewInsets,
            appearance = working.appearance,
            preferredLandscapeLayout = preference,
            layoutConfiguration = working.layout,
            fittedArtworkAspect = EDITOR_PREVIEW_ARTWORK_ASPECT,
            verticalPillHeight = verticalPillHeight
        )
        return DefaultPlayerEditorPreviewProfile(layout, DefaultPlayerRuntimePlan.from(working, layout.arrangement))
    }
}

@Composable
internal fun DefaultPlayerEditorPreviewArrangement.rememberProfile(
    working: DefaultPlayerConfigurationSnapshot
): DefaultPlayerEditorPreviewProfile {
    val pillHeight = modernAudioQualityPillHeight(fontScale = 1f)
    return remember(this, working, pillHeight) { resolve(working, pillHeight) }
}

internal data class DefaultPlayerEditorPreviewProfile(
    val layout: DefaultPlayerLayout,
    val plan: DefaultPlayerRuntimePlan
)
