package io.github.rsgarrido.sazanami.ui.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FastScrollMetricsTest {
    @Test
    fun gridJumpsAlignToRowsAndCanReachTheLastPartialRow() {
        for (count in listOf(10, 200, 500, 1_000)) {
            for (columns in 1..4) {
                val rows = (count + columns - 1) / columns
                val metrics = FastScrollMetrics(count, rows, 2.5f, 0, 0f, atEnd = false, canScroll = true)
                val middle = metrics.targetIndex(0.5f, columns)
                assertEquals(0, metrics.targetIndex(0f, columns))
                assertEquals(0, middle % columns)
                assertTrue(middle < count - 1)
                assertEquals(count - 1, metrics.targetIndex(1f, columns))
            }
        }
    }

    @Test
    fun progressUsesMeasuredFractionalRowsAndRecognizesTheEnd() {
        val metrics = FastScrollMetrics(200, 50, 4.5f, 13, 0.65f, atEnd = false, canScroll = true)
        assertEquals(0.3f, metrics.progress, 0.0001f)
        assertEquals(0.09f, metrics.visibleFraction, 0.0001f)
        assertEquals(1f, metrics.copy(atEnd = true).progress, 0f)
        assertEquals(0f, metrics.copy(canScroll = false).progress, 0f)
    }
}
