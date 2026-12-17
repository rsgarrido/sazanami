package io.github.rsgarrido.sazanami.ui.player.modern

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.player.RepeatMode
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerElement
import io.github.rsgarrido.sazanami.player.audioquality.AudioQualityInfo
import io.github.rsgarrido.sazanami.player.waveform.WaveformData
import io.github.rsgarrido.sazanami.ui.state.LocalDirectSeekGestureEnvironment
import io.github.rsgarrido.sazanami.ui.state.LocalDirectSeekPreview
import io.github.rsgarrido.sazanami.ui.state.LocalPlaybackPlayPauseIntent
import io.github.rsgarrido.sazanami.ui.state.LocalPlaybackStatus

/** Display inputs only. No live controller, carousel, repository, callbacks, or morph measurements. */
internal data class DefaultPlayerPreviewData(
    val song: Song,
    val currentPosition: Int,
    val duration: Int,
    val isPlaying: Boolean = true,
    val isShuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val audioQualityInfo: AudioQualityInfo? = null,
    val waveformData: WaveformData? = null,
    val artworkPalette: ModernArtworkPalette? = null
)

/** Defense at the adapter boundary, including when hosted below MusicRoute's live providers. */
@Composable
internal fun DefaultPlayerPreviewEnvironment(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalDirectSeekGestureEnvironment provides null,
        LocalDirectSeekPreview provides null,
        LocalPlaybackPlayPauseIntent provides null,
        LocalPlaybackStatus provides null,
        content = content
    )
}

/**
 * Internal full-player fixture for the future editor, not a replacement settings screen.
 * Uses the live foreground arrangement and visual leaves with independent display-only inputs.
 * Quality/waveform/palette data is supplied; only ordinary artwork image rendering may load an image.
 * No component here publishes live endpoint bounds or constructs a live carousel/seek owner.
 * An editor selection overlay can sit above this inert render subtree in a later session.
 * The editor host must also stay outside MusicRoute's global pointer-cancellation observer:
 * consuming child input cannot suppress an ancestor that deliberately observes consumed events.
 * An optional [runtimePlan] must come from the same appearance snapshot as [appearance] and
 * the resolved [layout] arrangement. Resolve sizing before deriving the arrangement-specific plan.
 */
@Composable
internal fun DefaultPlayerPreview(
    data: DefaultPlayerPreviewData,
    appearance: ModernPlayerAppearance,
    layout: DefaultPlayerLayout? = null,
    modifier: Modifier = Modifier,
    style: ModernPlayerStyle = ModernPlayerDefaults.style(),
    runtimePlan: DefaultPlayerRuntimePlan? = null,
    statusBarInset: Dp = 0.dp
) {
    val resolvedStyle = remember(style, appearance.background) { style.withBackground(appearance.background) }
    DefaultPlayerPreviewEnvironment {
        BoxWithConstraints(
            modifier = modifier.fillMaxSize()
                .background(resolvedStyle.backgroundColor)
                .clearAndSetSemantics { }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                        }
                    }
                }
        ) {
            val artworkSize = layout?.artworkSize
                ?: verticalDefaultArtworkSize(maxWidth, maxHeight, appearance)
            val palette = data.artworkPalette ?: ModernArtworkPalette.fallback(resolvedStyle.accentColor)
            val immersiveHeight = layout?.immersiveArtworkHeight
            val verticalUtilityHeight = layout?.verticalUtilityHeight
            ModernPlayerBackground(data.song, resolvedStyle, appearance, palette,
                if (immersiveHeight != null) 0.dp else statusBarInset)
            DefaultPlayerPresentation(
                appearance = appearance,
                layout = layout,
                runtimePlan = runtimePlan,
                artwork = {
                    ModernPlayerArtworkSurface(
                        song = data.song,
                        contentDescription = null,
                        artworkSize = artworkSize,
                        style = resolvedStyle,
                        appearance = appearance.artwork,
                        elevation = appearance.artwork.shadow.elevationDp.dp,
                        modifier = Modifier.testTag("default_player_preview_artwork"),
                        immersiveHeight = immersiveHeight,
                        immersiveTrackDetailsInset = layout?.immersiveTrackDetailsInset ?: 0.dp
                    )
                },
                metadata = {
                    ModernPlayerMetadataContent(data.song, data.audioQualityInfo, resolvedStyle, appearance.layout,
                        runtimePlan = runtimePlan, metadataAppearance = appearance.metadata,
                        verticalMetadata = verticalUtilityHeight != null)
                },
                utilityActions = {
                    if (verticalUtilityHeight != null) {
                        DefaultPlayerVerticalUtilityRow(
                            verticalUtilityHeight, resolvedStyle, {}, {},
                            moreEnabled = false, queueEnabled = false
                        )
                    } else {
                        ModernPlayerUtilityActions(onOpenMoreClick = {}, onOpenQueueClick = {}, tint = resolvedStyle.contentColor)
                    }
                },
                progress = {
                    ModernPlayerSeekBarContent(
                        currentPosition = data.currentPosition,
                        duration = data.duration,
                        appearance = appearance.seekbar,
                        waveformSeed = "${data.song.id}|${data.song.filePath}|${data.song.title}",
                        waveformData = data.waveformData,
                        artworkPalette = palette,
                        style = resolvedStyle,
                        modifier = Modifier.testTag("default_player_preview_progress"),
                        showElapsedTime = runtimePlan?.isVisible(DefaultPlayerElement.ELAPSED_TIME) ?: true,
                        showTotalTime = runtimePlan?.isVisible(DefaultPlayerElement.TOTAL_TIME) ?: true
                    )
                },
                controls = {
                    ModernPlayerControlsContent(
                        isPlaying = data.isPlaying,
                        isShuffleEnabled = data.isShuffleEnabled,
                        repeatMode = data.repeatMode,
                        onPlayPauseClick = {},
                        onPreviousClick = {},
                        onNextClick = {},
                        onShuffleClick = {},
                        onRepeatClick = {},
                        style = resolvedStyle,
                        appearance = appearance.controls,
                        artworkPalette = palette
                    )
                }
            )
            DefaultPlayerImmersiveStatusScrim(appearance, layout?.immersiveStatusBarInset ?: 0.dp)
        }
    }
}
