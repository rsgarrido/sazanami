package io.github.rsgarrido.sazanami.data

import java.io.FileNotFoundException
import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Holds and fences: a held file is never fenced, and a source acquired during a fence waits. */
class PlaybackFileUsageTest {
    @get:Rule val temporary = TemporaryFolder()

    private val usage = PlaybackFileUsage()
    private val track = PlaybackFileUsage.keys("content://media/external/audio/media/42")

    /** Waits until a source is blocked in [PlaybackFileUsage.awaitUnfenced]; no fixed sleeps. */
    private fun awaitWaiter() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!usage.hasWaiters()) {
            if (System.nanoTime() > deadline) fail("No source started waiting")
            Thread.yield()
        }
    }

    @Test fun aHeldFileCannotBeFencedUntilEveryHoldIsReleased() {
        val first = usage.acquire(track)
        val second = usage.acquire(track)
        assertTrue(usage.isHeld(track))
        assertNull(usage.tryFence(track))

        first.close()
        first.close()
        assertNull("One release per hold", usage.tryFence(track))
        second.close()

        assertFalse(usage.isHeld(track))
        assertNotNull(usage.tryFence(track))
    }

    @Test fun oneFileIsMatchedUnderEachOfItsNames() {
        val file = temporary.newFile("01 Tide.flac")
        val writerKeys = PlaybackFileUsage.keys("content://media/external/audio/media/42", file)

        // The same MediaStore item under other external volume names, as a media document, and
        // the same path as a file URI.
        for (alias in listOf(
            "content://media/external_primary/audio/media/42",
            "content://media/1234-5678/audio/media/42",
            "content://com.android.providers.media.documents/document/audio%3A42",
            file.toURI().toString()
        )) {
            usage.acquire(PlaybackFileUsage.keys(alias)).use { assertTrue(alias, usage.isHeld(writerKeys)) }
        }
    }

    @Test fun unrelatedFilesAreNeverMatched() {
        val file = temporary.newFile("01 Tide.flac")
        val other = temporary.newFile("02 Other.flac")
        val writerKeys = PlaybackFileUsage.keys("content://media/external/audio/media/42", file)

        for (keys in listOf(
            PlaybackFileUsage.keys("content://media/external/audio/media/43"),
            // The internal volume has its own database: the same number is another file.
            PlaybackFileUsage.keys("content://media/internal/audio/media/42"),
            PlaybackFileUsage.keys("content://com.android.providers.media.documents/document/audio%3A420"),
            PlaybackFileUsage.keys("content://com.example.files/audio/42"),
            PlaybackFileUsage.keys(null, other)
        )) {
            usage.acquire(keys).use {
                assertFalse(keys.toString(), usage.isHeld(writerKeys))
                // A fence on the target never delays the unrelated source.
                usage.tryFence(writerKeys)!!.use { usage.awaitUnfenced(keys) }
            }
        }
    }

    @Test fun aSourceAcquiredDuringAFenceWaitsUntilItCloses() {
        val fence = usage.tryFence(track)!!
        val read = AtomicBoolean(false)
        val done = CountDownLatch(1)
        val reader = Thread {
            usage.acquire(track).use {
                usage.awaitUnfenced(track)
                read.set(true)
                done.countDown()
            }
        }
        reader.start()
        awaitWaiter()
        // Acquisition is registered (so no second fence starts) and the source is blocked.
        assertTrue(usage.isHeld(track))
        assertNull(usage.tryFence(track))
        assertFalse(read.get())

        fence.close()

        assertTrue(done.await(10, TimeUnit.SECONDS))
        reader.join(10_000)
        assertFalse(usage.isHeld(track))
    }

    @Test fun aCancelledLoadStopsWaiting() {
        usage.tryFence(track)!!.use {
            val failure = AtomicReference<Throwable?>()
            val reader = Thread { runCatching { usage.awaitUnfenced(track) }.onFailure(failure::set) }
            reader.start()
            awaitWaiter()
            reader.interrupt()
            reader.join(10_000)
            assertTrue(failure.get() is InterruptedIOException)
        }
    }

    @Test fun aFileLeftUnresolvedIsRefusedEvenToASourceAlreadyWaiting() {
        val fence = usage.tryFence(track)!!
        val failure = AtomicReference<Throwable?>()
        val reader = Thread { runCatching { usage.awaitUnfenced(track) }.onFailure(failure::set) }
        reader.start()
        awaitWaiter()

        // As a failed restoration does: marked before its fence closes.
        usage.markUnresolved(track)
        fence.close()
        reader.join(10_000)

        assertTrue(failure.get() is PlaybackFileUsage.UnresolvedFileWriteException)
        assertTrue("Not retried by the player", failure.get() is FileNotFoundException)
        try {
            usage.awaitUnfenced(PlaybackFileUsage.keys("content://media/external_primary/audio/media/42"))
            fail("Every name of the file is refused")
        } catch (_: PlaybackFileUsage.UnresolvedFileWriteException) {
        }
        // Other files are unaffected, and a restoration may still fence it.
        usage.awaitUnfenced(PlaybackFileUsage.keys("content://media/external/audio/media/43"))
        usage.tryFence(track)!!.close()

        usage.clearUnresolved(track)
        usage.awaitUnfenced(track)
    }

    @Test fun anUnfencedFileIsReadWithoutWaiting() {
        usage.awaitUnfenced(track)
        usage.awaitUnfenced(emptySet())
        assertNull("Nothing to fence without a name", usage.tryFence(emptySet()))
    }
}
