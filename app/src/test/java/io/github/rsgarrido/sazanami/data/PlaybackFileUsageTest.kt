package io.github.rsgarrido.sazanami.data

import java.io.FileNotFoundException
import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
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

    /** Whether a source may open [keys] in [usage]. */
    private fun readable(keys: Set<String>, usage: PlaybackFileUsage = this.usage): Boolean = try {
        usage.awaitUnfenced(keys)
        true
    } catch (_: PlaybackFileUsage.UnresolvedFileWriteException) {
        false
    }

    @Test fun journalTargetsOfAnEarlierProcessAreRefusedUntilClassified() {
        var loads = 0
        usage.installInterruptedWrites { loads++; listOf(track) }
        assertEquals("Installing reads nothing", 0, loads)

        // A source opening any file loads the targets once, then refuses only theirs, by every name.
        assertTrue(readable(PlaybackFileUsage.keys("content://media/external/audio/media/43")))
        assertEquals(1, loads)
        assertFalse(readable(track))
        assertFalse(readable(PlaybackFileUsage.keys("content://media/external_primary/audio/media/42")))
        // Holding and fencing are unaffected: a restoration may still fence it.
        usage.tryFence(track)!!.close()
        assertEquals(1, loads)

        // Recovery found it changed by something else: playback goes on as before the journal.
        usage.settleInterruptedWrite(track)
        assertTrue(readable(track))
        assertEquals(1, loads)
    }

    @Test fun aJournalTargetFoundPartlyWrittenStaysRefusedUntilRestored() {
        usage.installInterruptedWrites { listOf(track) }
        assertFalse(readable(track))

        usage.markUnresolved(track)
        assertFalse(readable(track))
        usage.clearUnresolved(track)

        assertTrue(readable(track))
    }

    @Test fun aClassificationBeforeTheTargetsAreLoadedIsNotUndone() {
        usage.installInterruptedWrites { listOf(track) }
        // Recovery resolved the journal (the file was intact) before any source opened a file.
        usage.clearUnresolved(track)

        assertTrue(readable(track))
        assertFalse(usage.isInterrupted(track))
    }

    @Test fun targetsAreLoadedBeforeTheFirstFenceSoThisProcessJournalsAreNeverRefused() {
        var journalExists = false
        usage.installInterruptedWrites { if (journalExists) listOf(track) else emptyList() }

        // A write in this process: the fence comes first, then its journal, which it removes when verified.
        val fence = usage.tryFence(track)!!
        journalExists = true
        fence.close()
        journalExists = false

        assertTrue("Only journals of earlier processes are refused", readable(track))
    }

    @Test fun journalsThatCannotBeListedRefuseNothing() {
        usage.installInterruptedWrites { throw java.io.IOException("Synthetic failure") }
        assertTrue(readable(track))
    }

    @Test fun otherProvidersUrisAreNotRelatedToLibraryFiles() {
        // A documented limitation: a picked document cannot be related to its library file without
        // asking its provider, so its hold does not prevent a write to that file.
        val file = temporary.newFile("01 Tide.flac")
        val writerKeys = PlaybackFileUsage.keys("content://media/external/audio/media/42", file)
        for (uri in listOf(
            "content://com.android.externalstorage.documents/document/primary%3AMusic%2F01%20Tide.flac",
            "content://io.github.rsgarrido.sazanami.fileprovider/music/01%20Tide.flac"
        )) {
            usage.acquire(PlaybackFileUsage.keys(uri)).use { assertFalse(uri, usage.isHeld(writerKeys)) }
        }
    }

    @Test fun anUnfencedFileIsReadWithoutWaiting() {
        usage.awaitUnfenced(track)
        usage.awaitUnfenced(emptySet())
        assertNull("Nothing to fence without a name", usage.tryFence(emptySet()))
    }
}
