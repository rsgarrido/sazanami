package io.github.rsgarrido.sazanami.ui.playlist

import androidx.compose.foundation.lazy.LazyListItemInfo

/** A single occurrence moving through an otherwise unchanged sequence. */
internal class PlaylistDragOrder(
    private val occurrenceIds: List<Long>,
    val startIndex: Int
) {
    private val originalIndices = occurrenceIds.withIndex().associate { (index, id) -> id to index }

    fun sourceIndex(index: Int, target: Int): Int = when {
        index == target -> startIndex
        startIndex < target && index in startIndex until target -> index + 1
        startIndex > target && index in (target + 1)..startIndex -> index - 1
        else -> index
    }

    fun indexOf(id: Long, target: Int): Int {
        val index = originalIndices[id] ?: return -1
        return when {
            index == startIndex -> target
            startIndex < target && index in (startIndex + 1)..target -> index - 1
            startIndex > target && index in target until startIndex -> index + 1
            else -> index
        }
    }

    fun crossVisibleItems(
        target: Int,
        direction: Int,
        draggedCenter: Float,
        viewportStartOffset: Int,
        visibleItems: List<LazyListItemInfo>,
        hysteresis: Float
    ): Int {
        var next = target
        for (item in visibleItems) {
            val id = item.key as? Long ?: continue
            val index = indexOf(id, target)
            if (index < 0 || (index - next) * direction <= 0) continue
            val center = item.offset - viewportStartOffset + item.size / 2f
            if ((draggedCenter - center) * direction >= hysteresis) next = index
        }
        return next
    }

    fun occurrenceOrder(target: Int): List<Long> =
        occurrenceIds.indices.map { occurrenceIds[sourceIndex(it, target)] }
}
