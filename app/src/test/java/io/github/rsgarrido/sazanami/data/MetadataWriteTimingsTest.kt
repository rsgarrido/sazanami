package io.github.rsgarrido.sazanami.data

import org.junit.Assert.assertEquals
import org.junit.Test

class MetadataWriteTimingsTest {
    private var nanos = 0L
    private val clock = MetadataWriteClock { nanos }

    private fun spend(phase: MetadataWritePhase?, millis: Long) {
        clock.enter(phase)
        nanos += millis * 1_000_000L
    }

    @Test fun eachPhaseIsAddedUpAndNothingBetweenThemCounts() {
        spend(MetadataWritePhase.PREPARING, 10)
        spend(MetadataWritePhase.COMMITTING, 3)
        spend(MetadataWritePhase.PREPARING, 20)
        spend(MetadataWritePhase.COMMITTING, 4)
        spend(null, 1_000)
        spend(MetadataWritePhase.PUBLISHING, 50)
        assertEquals("The last one has not ended", 0L, clock.timings(files = 2, settled = 2).publishingMillis)
        clock.enter(null)
        val expected = MetadataWriteTimings(files = 2, settled = 1, preparingMillis = 30, committingMillis = 7, publishingMillis = 50)
        assertEquals(expected, clock.timings(files = 2, settled = 1))
    }

    @Test fun whatIsLoggedHasNumbersOnly() {
        assertEquals("files=3 settled=2 preparingMs=1 committingMs=2 publishingMs=3", MetadataWriteTimings(3, 2, 1, 2, 3).toString())
    }
}
