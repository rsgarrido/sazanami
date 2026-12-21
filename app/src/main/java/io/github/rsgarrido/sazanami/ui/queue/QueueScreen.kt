package io.github.rsgarrido.sazanami.ui.queue
import androidx.compose.ui.res.stringResource
import io.github.rsgarrido.sazanami.R

import android.R as AndroidR
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import coil.compose.AsyncImage
import io.github.rsgarrido.sazanami.data.Song

@Composable
fun QueueScreen(
    queuedSongs: List<Song>,
    upcomingSongs: List<Song>,
    isShuffleEnabled: Boolean,
    onBackClick: () -> Unit,
    onRemoveFromQueueClick: (Int) -> Unit,
    onMoveQueueItemUpClick: (Int) -> Unit,
    onMoveQueueItemDownClick: (Int) -> Unit,
    onClearQueueClick: () -> Unit,
    bottomContentPadding: Dp = 0.dp,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxSize()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBackClick) {
                Icon(
                    imageVector = Icons.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.queue_back)
                )
            }

            Text(
                text = stringResource(R.string.queue_up_next),
                style = MaterialTheme.typography.titleLarge
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottomContentPadding)
        ) {
            item {
                QueueSectionHeader(
                    title = stringResource(R.string.queue_title),
                    subtitle = if (queuedSongs.isEmpty()) {
                        stringResource(R.string.queue_no_manual_songs)
                    } else {
                        "${queuedSongs.size} queued song(s)"
                    },
                    actionContent = {
                        if (queuedSongs.isNotEmpty()) {
                            Button(
                                onClick = onClearQueueClick
                            ) {
                                Text(text = stringResource(R.string.queue_clear))
                            }
                        }
                    }
                )
            }

            if (queuedSongs.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.queue_add_hint),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                itemsIndexed(
                    items = queuedSongs,
                    key = { index, song -> "${song.id}-$index" }
                ) { index, song ->
                    QueuedSongRow(
                        song = song,
                        index = index,
                        canMoveUp = index > 0,
                        canMoveDown = index < queuedSongs.lastIndex,
                        onMoveUpClick = {
                            onMoveQueueItemUpClick(index)
                        },
                        onMoveDownClick = {
                            onMoveQueueItemDownClick(index)
                        },
                        onRemoveClick = {
                            onRemoveFromQueueClick(index)
                        }
                    )
                }
            }

            item {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }

            item {
                QueueSectionHeader(
                    title = stringResource(R.string.queue_coming_up),
                    subtitle = if (isShuffleEnabled) {
                        stringResource(R.string.queue_exact_shuffle)
                    } else {
                        stringResource(R.string.queue_based_on_context)
                    }
                )
            }

            if (upcomingSongs.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.queue_nothing_coming),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                itemsIndexed(
                    items = upcomingSongs,
                    key = { index, song -> "upcoming-${song.id}-$index" }
                ) { index, song ->
                    UpcomingSongRow(
                        song = song,
                        number = index + 1
                    )
                }
            }
        }
    }
}

@Composable
private fun QueueSectionHeader(
    title: String,
    subtitle: String,
    actionContent: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall
            )
        }

        actionContent?.invoke()
    }
}

@Composable
private fun QueuedSongRow(
    song: Song,
    index: Int,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUpClick: () -> Unit,
    onMoveDownClick: () -> Unit,
    onRemoveClick: () -> Unit
) {
    val title = song.title.ifBlank { stringResource(R.string.queue_unknown_title) }
    val artist = song.artist.ifBlank { stringResource(R.string.queue_unknown_artist) }
    ListItem(
        leadingContent = {
            AsyncImage(
                model = song.displayArtworkUri,
                contentDescription = stringResource(R.string.core_artwork_for, title),
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop,
                error = painterResource(AndroidR.drawable.ic_media_play),
                placeholder = painterResource(AndroidR.drawable.ic_media_play)
            )
        },
        headlineContent = {
            Text(text = title)
        },
        supportingContent = {
            Text(text = artist)
        },
        trailingContent = {
            Row {
                IconButton(
                    onClick = onMoveUpClick,
                    enabled = canMoveUp
                ) {
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowUp,
                        contentDescription = stringResource(R.string.queue_move_up, title)
                    )
                }

                IconButton(
                    onClick = onMoveDownClick,
                    enabled = canMoveDown
                ) {
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.queue_move_down, title)
                    )
                }

                IconButton(
                    onClick = onRemoveClick
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = stringResource(R.string.queue_remove_named, title)
                    )
                }
            }
        }
    )
}

@Composable
private fun UpcomingSongRow(
    song: Song,
    number: Int
) {
    val title = song.title.ifBlank { stringResource(R.string.queue_unknown_title) }
    val artist = song.artist.ifBlank { stringResource(R.string.queue_unknown_artist) }
    val album = song.album.ifBlank { stringResource(R.string.library_song_unknown_album) }
    ListItem(
        leadingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = number.toString(),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.width(28.dp)
                )

                Spacer(modifier = Modifier.width(8.dp))

                AsyncImage(
                    model = song.displayArtworkUri,
                    contentDescription = stringResource(R.string.core_artwork_for, title),
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(8.dp)),
                    contentScale = ContentScale.Crop,
                    error = painterResource(AndroidR.drawable.ic_media_play),
                    placeholder = painterResource(AndroidR.drawable.ic_media_play)
                )
            }
        },
        headlineContent = {
            Text(text = title)
        },
        supportingContent = {
            Text(text = "$artist • $album")
        }
    )
}
