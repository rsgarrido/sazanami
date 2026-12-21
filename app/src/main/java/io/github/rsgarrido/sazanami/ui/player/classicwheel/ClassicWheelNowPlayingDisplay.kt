package io.github.rsgarrido.sazanami.ui.player.classicwheel

import androidx.compose.foundation.Canvas
import io.github.rsgarrido.sazanami.ui.state.rememberDirectSeekGestureControl
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.ui.player.RetainedArtworkImage
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.player.RepeatMode
import io.github.rsgarrido.sazanami.R
import kotlin.math.roundToInt

@Composable
fun ClassicWheelNowPlayingDisplay(
    currentSong: Song?,
    currentPosition: Int,
    duration: Int,
    isCurrentSongFavorite: Boolean,
    isShuffleEnabled: Boolean,
    repeatMode: RepeatMode,
    musicVolume: Int,
    maxMusicVolume: Int,
    isVolumeIndicatorVisible: Boolean,
    onSeekChange: (Int) -> Unit,
    onShuffleClick: () -> Unit,
    onRepeatClick: () -> Unit,
    onOpenUpNextClick: () -> Unit,
    onToggleFavoriteClick: (Song) -> Unit
    ,morphBounds: ClassicWheelMorphBounds? = null
    ,sharedContentVisible: Boolean = true
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.Top
        ) {
            RetainedArtworkImage(
                model = currentSong?.displayArtworkUri,
                contentDescription = currentSong?.let { song ->
                    stringResource(R.string.player_album_art_for, song.title)
                },
                modifier = Modifier
                    .weight(0.95f)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(3.dp))
                    .onGloballyPositioned { morphBounds?.updateExpandedArtwork(it.boundsInRoot()) }
                    .sharedClassicContentVisibility(sharedContentVisible),
                contentScale = ContentScale.Crop,
                error = painterResource(android.R.drawable.ic_media_play),
                placeholder = painterResource(android.R.drawable.ic_media_play)
            )

            Column(
                modifier = Modifier.weight(1.15f)
            ) {
                Text(
                    text = currentSong?.title?.ifBlank { stringResource(R.string.player_unknown_title) }
                        ?: stringResource(R.string.player_wheel_no_song_selected),
                    color = ClassicWheelColors.screenText,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .onGloballyPositioned { morphBounds?.updateExpandedTitle(it.boundsInRoot()) }
                        .sharedClassicContentVisibility(sharedContentVisible)
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = currentSong?.artist?.ifBlank { stringResource(R.string.player_unknown_artist) }
                        ?: stringResource(R.string.player_wheel_choose_song),
                    color = ClassicWheelColors.screenText,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .onGloballyPositioned { morphBounds?.updateExpandedArtist(it.boundsInRoot()) }
                        .sharedClassicContentVisibility(sharedContentVisible)
                )

                Text(
                    text = currentSong?.album?.ifBlank { stringResource(R.string.player_unknown_album) }
                        ?: "",
                    color = ClassicWheelColors.screenTextMuted,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onShuffleClick,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Shuffle,
                            contentDescription = stringResource(if (isShuffleEnabled) R.string.player_disable_shuffle else R.string.player_enable_shuffle),
                            tint = if (isShuffleEnabled) {
                                ClassicWheelColors.selectionAccent
                            } else {
                                ClassicWheelColors.screenText
                            },
                            modifier = Modifier.size(28.dp)
                        )
                    }

                    IconButton(
                        onClick = onRepeatClick,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = if (repeatMode == RepeatMode.ONE) {
                                Icons.Filled.RepeatOne
                            } else {
                                Icons.Filled.Repeat
                            },
                            contentDescription = stringResource(when (repeatMode) {
                                RepeatMode.OFF -> R.string.player_enable_repeat_all
                                RepeatMode.ALL -> R.string.player_enable_repeat_one
                                RepeatMode.ONE -> R.string.player_disable_repeat
                            }),
                            tint = if (repeatMode == RepeatMode.OFF) {
                                ClassicWheelColors.screenText
                            } else {
                                ClassicWheelColors.selectionAccent
                            },
                            modifier = Modifier.size(28.dp)
                        )
                    }

                    IconButton(
                        onClick = {
                            currentSong?.let { song ->
                                onToggleFavoriteClick(song)
                            }
                        },
                        modifier = Modifier.size(38.dp),
                        enabled = currentSong != null
                    ) {
                        Icon(
                            imageVector = if (isCurrentSongFavorite) {
                                Icons.Filled.Favorite
                            } else {
                                Icons.Filled.FavoriteBorder
                            },
                            contentDescription = stringResource(if (isCurrentSongFavorite) R.string.player_remove_favorite else R.string.player_add_favorite),
                            tint = if (isCurrentSongFavorite) {
                                ClassicWheelColors.selectionAccent
                            } else {
                                ClassicWheelColors.screenText
                            },
                            modifier = Modifier.size(28.dp)
                        )
                    }

                    IconButton(
                        onClick = onOpenUpNextClick,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.QueueMusic,
                            contentDescription = stringResource(R.string.player_open_queues),
                            tint = ClassicWheelColors.screenText,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                Text(
                    text = buildPlaybackModeText(
                        isShuffleEnabled = isShuffleEnabled,
                        repeatMode = repeatMode
                    ),
                    color = ClassicWheelColors.screenTextMuted,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (isVolumeIndicatorVisible) {
            ClassicWheelVolumeProgress(
                volume = musicVolume,
                maxVolume = maxMusicVolume
            )
        } else {
            ClassicWheelProgress(
                currentPosition = currentPosition,
                duration = duration,
                onSeekChange = onSeekChange
            )
        }
    }
}

private fun Modifier.sharedClassicContentVisibility(visible: Boolean): Modifier = if (visible) this else
    graphicsLayer { alpha = 0f }.clearAndSetSemantics { }

@Composable
private fun ClassicWheelProgress(
    currentPosition: Int,
    duration: Int,
    onSeekChange: (Int) -> Unit
) {
    val gesture=rememberDirectSeekGestureControl(onSeekChange)
    val safeDuration = duration.coerceAtLeast(1)
    val clampedPosition = currentPosition.coerceIn(0, safeDuration)
    val progress = clampedPosition.toFloat() / safeDuration.toFloat()

    var progressBarWidthPx by remember {
        mutableStateOf(1)
    }

    fun seekToPositionFromX(x: Float) {
        val seekRatio = (x / progressBarWidthPx.toFloat())
            .coerceIn(0f, 1f)

        gesture.change(
            (seekRatio * safeDuration).roundToInt()
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = formatTime(clampedPosition),
            color = ClassicWheelColors.screenText,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .height(38.dp)
                .padding(horizontal = 10.dp)
                .onSizeChanged { size ->
                    progressBarWidthPx = size.width.coerceAtLeast(1)
                }
                .then(gesture.pointerModifier())
                .pointerInput(safeDuration, progressBarWidthPx) {
                    detectDragGestures(
                        onDragCancel = gesture::cancel,
                        onDragStart = { offset ->
                            seekToPositionFromX(offset.x)
                        },
                        onDrag = { change, _ ->
                            seekToPositionFromX(change.position.x)
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            ClassicWheelProgressBarCanvas(
                progress = progress
            )
        }

        Text(
            text = "-${formatTime((safeDuration - clampedPosition).coerceAtLeast(0))}",
            color = ClassicWheelColors.screenText,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun ClassicWheelVolumeProgress(
    volume: Int,
    maxVolume: Int
) {
    val safeMaxVolume = maxVolume.coerceAtLeast(1)
    val clampedVolume = volume.coerceIn(0, safeMaxVolume)
    val progress = clampedVolume.toFloat() / safeMaxVolume.toFloat()
    val volumePercent = (progress * 100).roundToInt()

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.player_wheel_volume),
            color = ClassicWheelColors.screenText,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .height(38.dp)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            ClassicWheelProgressBarCanvas(
                progress = progress
            )
        }

        Text(
            text = "$volumePercent%",
            color = ClassicWheelColors.screenText,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun ClassicWheelProgressBarCanvas(
    progress: Float
) {
    Canvas(
        modifier = Modifier.fillMaxSize()
    ) {
        val safeProgress = progress.coerceIn(0f, 1f)
        val trackHeight = 6.dp.toPx()
        val trackTop = (size.height - trackHeight) / 2f
        val trackCorner = CornerRadius(trackHeight / 2f, trackHeight / 2f)
        val progressWidth = size.width * safeProgress

        drawRoundRect(
            color = Color(0xFFD8D8D2),
            topLeft = Offset(0f, trackTop),
            size = Size(size.width, trackHeight),
            cornerRadius = trackCorner
        )
        drawRoundRect(
            color = Color(0xFF67AEE7),
            topLeft = Offset(0f, trackTop),
            size = Size(progressWidth, trackHeight),
            cornerRadius = trackCorner
        )

        val indicatorRadius = 3.5.dp.toPx()
        val indicatorCenterX = if (size.width >= indicatorRadius * 2f) {
            progressWidth.coerceIn(indicatorRadius, size.width - indicatorRadius)
        } else {
            size.width / 2f
        }
        val indicatorCenter = Offset(indicatorCenterX, size.height / 2f)
        drawCircle(
            color = Color(0xFFF7F7F2),
            radius = indicatorRadius,
            center = indicatorCenter
        )
        drawCircle(
            color = Color(0xFF67AEE7),
            radius = 2.dp.toPx(),
            center = indicatorCenter
        )
    }
}

private fun formatTime(milliseconds: Int): String {
    val totalSeconds = (milliseconds / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60

    return "$minutes:${seconds.toString().padStart(2, '0')}"
}

@Composable
private fun buildPlaybackModeText(
    isShuffleEnabled: Boolean,
    repeatMode: RepeatMode
): String {
    val resource = when {
        isShuffleEnabled && repeatMode == RepeatMode.OFF -> R.string.player_wheel_shuffle_on_repeat_off
        isShuffleEnabled && repeatMode == RepeatMode.ALL -> R.string.player_wheel_shuffle_on_repeat_all
        isShuffleEnabled -> R.string.player_wheel_shuffle_on_repeat_one
        repeatMode == RepeatMode.OFF -> R.string.player_wheel_shuffle_off_repeat_off
        repeatMode == RepeatMode.ALL -> R.string.player_wheel_shuffle_off_repeat_all
        else -> R.string.player_wheel_shuffle_off_repeat_one
    }
    return stringResource(resource)
}
