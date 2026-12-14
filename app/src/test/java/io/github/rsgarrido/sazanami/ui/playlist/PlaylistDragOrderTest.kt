package io.github.rsgarrido.sazanami.ui.playlist

import androidx.compose.foundation.lazy.LazyListItemInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistDragOrderTest {
    @Test
    fun crossesAnAdjacentRowInEitherDirectionUsingItsActualCenterAndContentOffset() {
        val ids = (1L..10L).toList()
        val order = PlaylistDragOrder(ids, startIndex = 4)
        val startOffset = -24
        val items = viewport(ids, 0..9, startOffset)
        val above = items[3].viewportCenter(startOffset)
        val below = items[5].viewportCenter(startOffset)

        assertEquals(4, order.crossVisibleItems(4, -1, above - 5, startOffset, items, 6f))
        assertEquals(3, order.crossVisibleItems(4, -1, above - 7, startOffset, items, 6f))
        assertEquals(4, order.crossVisibleItems(4, 1, below + 5, startOffset, items, 6f))
        assertEquals(5, order.crossVisibleItems(4, 1, below + 7, startOffset, items, 6f))
    }

    @Test
    fun movesAcrossSeveralMeasuredRowsAndCanReverseBeforeLayoutCatchesUp() {
        val ids = (1L..16L).toList()
        val order = PlaylistDragOrder(ids, startIndex = 1)
        val initialLayout = viewport(ids, 0..12)
        val target = order.crossVisibleItems(1, 1, initialLayout[9].viewportCenter(0) + 7, 0, initialLayout, 6f)
        assertEquals(9, target)
        val reverse = order.crossVisibleItems(target, -1, initialLayout[3].viewportCenter(0) - 7, 0, initialLayout, 6f)
        assertEquals(2, reverse)
        assertEquals(ids.toMutableList().apply { add(2, removeAt(1)) }, order.occurrenceOrder(reverse))
    }

    @Test
    fun scrollsInBothDirectionsAcrossRealisticPlaylistSizesAndPreservesEveryOccurrence() {
        for (size in listOf(10, 50, 250, 1_000)) {
            val ids = (1L..size.toLong()).toList()
            val down = PlaylistDragOrder(ids, startIndex = 0)
            var target = 0
            for (first in 0 until size step 5) {
                val items = viewport(down.occurrenceOrder(target), first..minOf(first + 5, size - 1), -12)
                target = down.crossVisibleItems(target, 1, items.last().viewportCenter(-12) + 8, -12, items, 6f)
            }
            assertEquals(size - 1, target)
            val last = down.occurrenceOrder(target)
            assertEquals(ids.drop(1) + ids.first(), last)

            val up = PlaylistDragOrder(last, startIndex = last.lastIndex)
            for (end in last.indices.reversed() step 5) {
                val items = viewport(up.occurrenceOrder(target), maxOf(0, end - 5)..end, 0)
                target = up.crossVisibleItems(target, -1, items.first().viewportCenter(0) - 8, 0, items, 6f)
            }
            assertEquals(0, target)
            assertEquals(ids, up.occurrenceOrder(target))
        }
    }

    private fun viewport(ids: List<Long>, indices: IntRange, startOffset: Int = 0): List<MeasuredItem> {
        var y = startOffset
        return indices.map { index ->
            val height = 38 + (index % 3) * 27
            MeasuredItem(index, ids[index], y, height).also { y += height }
        }
    }

    private data class MeasuredItem(
        override val index: Int,
        override val key: Long,
        override val offset: Int,
        override val size: Int
    ) : LazyListItemInfo {
        override val contentType: Any? = null

        fun viewportCenter(startOffset: Int) = offset - startOffset + size / 2f
    }
}
