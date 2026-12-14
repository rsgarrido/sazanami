package io.github.rsgarrido.sazanami.data

data class PlaylistDestinationAddition(
    val playlistId: Long,
    val playlistName: String,
    val insertedCount: Int,
    val alreadyPresentCount: Int
)

sealed interface PlaylistAdditionResult {
    data class Committed(val destinations: List<PlaylistDestinationAddition>) : PlaylistAdditionResult {
        val changedPlaylistIds: Set<Long>
            get() = destinations.filter { it.insertedCount > 0 }.mapTo(linkedSetOf()) { it.playlistId }
    }

    data class Unavailable(val playlistIds: Set<Long>) : PlaylistAdditionResult
    data object Failed : PlaylistAdditionResult
}
