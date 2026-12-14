package io.github.rsgarrido.sazanami.data

data class PlaylistOrderChange(
    val expectedIds: List<Long>,
    val reorderedIds: List<Long>
)

enum class PlaylistOrderResult {
    Changed,
    Unchanged,
    Conflict
}
