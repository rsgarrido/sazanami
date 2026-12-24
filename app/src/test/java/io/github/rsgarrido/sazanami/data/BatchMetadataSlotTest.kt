package io.github.rsgarrido.sazanami.data

import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchMetadataSlotTest {
    @Test fun oneOfSeveralStartsAtTheSameTimeTakesIt() {
        val threads = 8
        val executor = Executors.newFixedThreadPool(threads)
        try {
            repeat(500) {
                val slot = BatchMetadataSlot()
                val together = CyclicBarrier(threads)
                val taken = List(threads) { number ->
                    executor.submit(Callable {
                        together.await()
                        slot.take("batch-$number")
                    })
                }.map { it.get() }
                assertEquals(1, taken.count { it })
                assertTrue(slot.isTaken)
            }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test fun onlyTheBatchThatHasItGivesItBack() {
        val slot = BatchMetadataSlot()
        assertTrue(slot.take("one"))
        assertFalse(slot.take("two"))
        assertFalse("Not twice either", slot.take("one"))
        slot.release("two")
        assertTrue(slot.isTaken)
        slot.release("one")
        assertFalse(slot.isTaken)
        assertTrue(slot.take("two"))
        slot.release("one")
        assertTrue("An end that is told late ends nothing else", slot.isTaken)
    }
}
