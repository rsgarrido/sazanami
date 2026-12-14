package io.github.rsgarrido.sazanami.ui.playlist

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.rsgarrido.sazanami.data.PlaylistAdditionResult
import io.github.rsgarrido.sazanami.data.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal sealed interface PlaylistAdditionSource {
    data object SinglePicker : PlaylistAdditionSource
    data object BulkPicker : PlaylistAdditionSource
    data class Detail(val playlistId: Long) : PlaylistAdditionSource
}

internal class PlaylistAdditionFeedback(val result: PlaylistAdditionResult.Committed)

/** Main-thread state retained by the ViewModel. Pending writes outlive window recreation. */
internal class PlaylistAdditions(
    private val scope: CoroutineScope,
    private val write: suspend (PlaylistAdditionSource, List<Long>, List<Song>) -> PlaylistAdditionResult
) {
    private var source by mutableStateOf<PlaylistAdditionSource?>(null)
    private var result by mutableStateOf<PlaylistAdditionResult?>(null)
    private var feedback by mutableStateOf(emptyList<PlaylistAdditionFeedback>())

    val isSubmitting: Boolean get() = source != null && result == null
    val nextFeedback: PlaylistAdditionFeedback? get() = feedback.firstOrNull()

    fun resultFor(source: PlaylistAdditionSource): PlaylistAdditionResult? =
        result.takeIf { this.source == source }

    fun submit(source: PlaylistAdditionSource, playlistIds: List<Long>, songs: List<Song>) {
        if (isSubmitting || playlistIds.isEmpty() || songs.isEmpty()) return
        val capturedIds = playlistIds.toList()
        val capturedSongs = songs.toList()
        result = null
        this.source = source
        scope.launch {
            try {
                val outcome = write(source, capturedIds, capturedSongs)
                if (outcome is PlaylistAdditionResult.Committed) {
                    feedback = feedback + PlaylistAdditionFeedback(outcome)
                }
                result = outcome
            } catch (cancelled: CancellationException) {
                this@PlaylistAdditions.source = null
                throw cancelled
            }
        }
    }

    fun clearResult(source: PlaylistAdditionSource) {
        if (this.source == source && !isSubmitting) {
            this.source = null
            result = null
        }
    }

    fun acknowledgeFeedback(item: PlaylistAdditionFeedback) {
        if (nextFeedback === item) feedback = feedback.drop(1)
    }
}

internal val LocalPlaylistAdditions = staticCompositionLocalOf<PlaylistAdditions> {
    error("Playlist additions require a lifecycle owner")
}
