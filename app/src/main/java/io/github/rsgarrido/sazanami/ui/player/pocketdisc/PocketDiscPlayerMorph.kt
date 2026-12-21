package io.github.rsgarrido.sazanami.ui.player.pocketdisc

import io.github.rsgarrido.sazanami.ui.state.playbackPlayPauseShowsPause
import androidx.compose.ui.res.stringResource
import io.github.rsgarrido.sazanami.R

import android.R as AndroidR
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.rsgarrido.sazanami.ui.player.RetainedArtworkImage
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.ui.player.theme.PlayerThemeTokens
import io.github.rsgarrido.sazanami.ui.player.theme.darken
import kotlin.math.roundToInt

@Composable
internal fun PocketDiscPlayerMorph(
    progress: Float,
    geometry: PocketDiscMorphGeometry?,
    sharedGeometry: PocketDiscSharedGeometry?,
    currentSong: Song?,
    isPlaying: Boolean,
    currentPosition: Int,
    duration: Int,
    onPlayPauseClick: () -> Unit,
    tokens: PlayerThemeTokens,
    content: @Composable (
        headerReveal: Float,
        mediaReveal: Float,
        panelReveal: Float,
        controlsReveal: Float,
        inputEnabled: Boolean
    ) -> Unit
) {
    val palette = remember(tokens) { PocketDiscPalette.from(tokens) }
    val density = LocalDensity.current
    val p = progress.coerceIn(0f, 1f)

    CompositionLocalProvider(LocalPocketDiscPalette provides palette) {
        Box(modifier = Modifier.fillMaxSize()) {
            geometry?.shell?.let { shell ->
                Box(
                    modifier = Modifier
                        .offset { IntOffset(shell.left.roundToInt(), shell.top.roundToInt()) }
                        .size(
                            width = with(density) { shell.width.toDp() },
                            height = with(density) { shell.height.toDp() }
                        )
                        .clip(RoundedCornerShape((9f * (1f - p)).dp))
                        .background(PocketDiscColors.shell)
                        .border(
                            1.dp,
                            PocketDiscColors.edge.copy(alpha = 0.72f),
                            RoundedCornerShape((9f * (1f - p)).dp)
                        )
                )
            }

            // Only the endpoint hardware is clipped to the morphing shell. Shared elements are
            // drawn in the overlay below so they remain visibly "floating" as the shell closes.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipPocketDiscShell(geometry, p)
            ) {
                content(
                    pocketDiscHeaderReveal(p),
                    pocketDiscMediaReveal(p),
                    pocketDiscPanelReveal(p),
                    pocketDiscControlsReveal(p),
                    pocketDiscExpandedInputEnabled(p)
                )
            }

            if (
                p > 0f &&
                p < 1f &&
                sharedGeometry != null &&
                currentSong != null
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(10f)
                ) {
                    PocketDiscSharedContent(
                        geometry = sharedGeometry,
                        progress = p,
                        song = currentSong,
                        isPlaying = isPlaying,
                        currentPosition = currentPosition,
                        duration = duration,
                        onPlayPauseClick = onPlayPauseClick,
                        tokens = tokens
                    )
                }
            }
        }
    }
}

@Composable
private fun PocketDiscSharedContent(
    geometry: PocketDiscSharedGeometry,
    progress: Float,
    song: Song,
    isPlaying: Boolean,
    currentPosition: Int,
    duration: Int,
    onPlayPauseClick: () -> Unit,
    tokens: PlayerThemeTokens
) {
    geometry.artwork?.let { artwork ->
        SharedPocketDiscArtwork(
            rect = artwork,
            song = song,
            progress = progress
        )
    }
    SharedPocketDiscForeground(
        geometry = geometry,
        progress = progress,
        song = song,
        isPlaying = isPlaying,
        currentPosition = currentPosition,
        duration = duration,
        onPlayPauseClick = onPlayPauseClick,
        tokens = tokens
    )
}

@Composable
private fun SharedPocketDiscArtwork(
    rect: Rect,
    song: Song,
    progress: Float
) {
    val density = LocalDensity.current
    Box(
        modifier = Modifier
            .atPocketDiscRect(rect, density)
            .clip(RoundedCornerShape((4f + progress * 3f).dp))
            .background(PocketDiscColors.panelDeep)
            .border(1.dp, PocketDiscColors.edge, RoundedCornerShape((4f + progress * 3f).dp))
    ) {
        RetainedArtworkImage(
            model = song.displayArtworkUri,
            contentDescription = stringResource(R.string.player_current_album_artwork),
            contentScale = ContentScale.Fit,
            error = painterResource(AndroidR.drawable.ic_media_play),
            placeholder = painterResource(AndroidR.drawable.ic_media_play),
            modifier = Modifier
                .fillMaxSize()
                .padding((4f * progress).dp)
        )
    }
}

@Composable
private fun SharedPocketDiscForeground(
    geometry: PocketDiscSharedGeometry,
    progress: Float,
    song: Song,
    isPlaying: Boolean,
    currentPosition: Int,
    duration: Int,
    onPlayPauseClick: () -> Unit,
    tokens: PlayerThemeTokens
) {
    val density = LocalDensity.current
    val colors = PocketDiscColors

    geometry.title?.let { titleRect ->
        Text(
            text = song.title.ifBlank { stringResource(R.string.player_unknown_title) },
            color = lerp(tokens.displayTextColor, colors.lcdText, progress),
            style = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = (10f + 7f * progress).sp,
                lineHeight = (12f + 8f * progress).sp
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.atPocketDiscRect(titleRect, density)
        )
    }

    geometry.artist?.let { artistRect ->
        Text(
            text = song.artist.ifBlank { stringResource(R.string.player_unknown_artist) },
            color = lerp(tokens.displayTextColor.copy(alpha = 0.66f), colors.lcdTextMuted, progress),
            fontFamily = FontFamily.Monospace,
            fontSize = (8f + 2f * progress).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.atPocketDiscRect(artistRect, density)
        )
    }

    geometry.progress?.let { progressRect ->
        PocketDiscSegmentedProgress(
            progress = normalizedPocketDiscProgress(currentPosition, duration),
            segmentCount = (18 + 12 * progress).roundToInt(),
            activeColor = colors.lcdGlow,
            inactiveColor = colors.lcdGlowDim.copy(alpha = 0.16f),
            modifier = Modifier.atPocketDiscRect(progressRect, density)
        )
    }

    geometry.play?.let { playRect ->
        Box(
            modifier = Modifier
                .atPocketDiscRect(playRect, density)
                .clip(RoundedCornerShape((4f + progress).dp))
                .background(
                    lerp(
                        tokens.secondaryAccentColor ?: tokens.accentColor.darken(0.25f),
                        colors.activeDim,
                        progress
                    )
                )
                .border(1.dp, colors.active, RoundedCornerShape((4f + progress).dp))
                .clickable(onClick = onPlayPauseClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (playbackPlayPauseShowsPause(isPlaying)) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = stringResource(if (playbackPlayPauseShowsPause(isPlaying)) R.string.player_pause else R.string.player_play),
                tint = colors.lcdText,
                modifier = Modifier.fillMaxSize(0.48f)
            )
        }
    }
}

private fun Modifier.atPocketDiscRect(
    rect: Rect,
    density: androidx.compose.ui.unit.Density
): Modifier = this
    .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
    .size(
        width = with(density) { rect.width.toDp() },
        height = with(density) { rect.height.toDp() }
    )

private fun Modifier.clipPocketDiscShell(
    geometry: PocketDiscMorphGeometry?,
    progress: Float
): Modifier = drawWithContent {
    val shell = geometry?.shell
    if (shell == null) {
        drawContent()
        return@drawWithContent
    }
    val radius = 9.dp.toPx() * (1f - progress.coerceIn(0f, 1f))
    val path = Path().apply { addRoundRect(RoundRect(shell, CornerRadius(radius, radius))) }
    clipPath(path) { this@drawWithContent.drawContent() }
}
