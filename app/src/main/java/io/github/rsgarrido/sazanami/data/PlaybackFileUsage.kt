package io.github.rsgarrido.sazanami.data

import java.io.File
import java.io.FileNotFoundException
import java.io.InterruptedIOException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Which audio files playback holds, and the short fences in-app file mutations take.
 *
 * A playback source *holds* a file from the moment it may start reading it until it can no longer
 * read it again: an ExoPlayer media period from creation to release (paused, preloaded and
 * crossfade-standby periods included; see [io.github.rsgarrido.sazanami.localonly.PlaybackFileTrackingMediaSourceFactory]),
 * and the USB Direct FLAC input while its descriptor is open.
 *
 * A mutation takes a [Fence] only while nothing holds the file. A source acquired during a fence
 * is registered but waits in [awaitUnfenced] before its first read, so it never parses a file
 * that is being rewritten. Fences are held only around the irreversible write and its
 * verification or restoration.
 *
 * A file an in-app write left damaged (its restoration failed, or an interrupted write was found)
 * is marked *unresolved* in this process until it is restored, resolved or discarded: sources
 * then fail to open it with [UnresolvedFileWriteException] instead of reading it.
 *
 * A write journal left by an earlier process (see [EmbeddedLyricsRecovery]) is not classified
 * until recovery checks it, which needs the file's digest and runs only with the app's interface.
 * So that playback started without it (a media button, a car, a resumed session) never reads a
 * file that may be half written, the targets journals name are read once, from the journals
 * alone, the first time a source opens a file ([installInterruptedWrites]), and refused like
 * unresolved files until recovery classifies them ([settleInterruptedWrite]).
 *
 * Only playback sources wait for a fence. Other in-app readers (artwork, tag and embedded-lyrics
 * reads) are not fenced: they may read a file while a write commits and see a transient state;
 * they never write, and lyrics readers are invalidated (and the library refreshed) afterwards.
 *
 * Files are matched by every name they may be read under: content URI, MediaStore id and path.
 * Other providers' URIs (for example a document picked through the system file picker) cannot be
 * related to a library file reliably without querying their provider, which may resolve them
 * differently or not at all; they match only themselves, so a write to a library file is not
 * refused while a player reads the same file through such a URI.
 */
internal class PlaybackFileUsage {
    private val lock = ReentrantLock()
    private val unfenced = lock.newCondition()
    // Guarded by [lock].
    private val holders = HashMap<String, Int>()
    private val fenced = HashMap<String, Int>()
    private val unresolved = HashSet<String>()
    // Journal targets of earlier processes not yet classified, and keys classified since.
    private val unclassified = HashSet<String>()
    private val classified = HashSet<String>()

    @Volatile private var interruptedSource: (() -> Collection<Set<String>>)? = null
    @Volatile private var interruptedLoaded = false

    /** Opening a file whose interrupted in-app write is unresolved; not retried by the player. */
    class UnresolvedFileWriteException : FileNotFoundException("An interrupted in-app write to this file is not resolved")

    /** One playback source's hold on a file; close it when the source can no longer read the file. */
    inner class Holder internal constructor(private val keys: Set<String>) : AutoCloseable {
        private var closed = false

        override fun close() = lock.withLock {
            if (closed) return@withLock
            closed = true
            keys.forEach { key -> holders[key]?.let { if (it <= 1) holders.remove(key) else holders[key] = it - 1 } }
        }
    }

    /** A mutation's exclusive window on a file; sources acquired meanwhile wait until it closes. */
    inner class Fence internal constructor(private val keys: Set<String>) : AutoCloseable {
        private var closed = false

        override fun close() = lock.withLock {
            if (closed) return@withLock
            closed = true
            keys.forEach { key -> fenced[key]?.let { if (it <= 1) fenced.remove(key) else fenced[key] = it - 1 } }
            unfenced.signalAll()
        }
    }

    /** Registers a hold; never blocks, so it is safe on a playback thread. */
    fun acquire(keys: Set<String>): Holder = lock.withLock {
        keys.forEach { holders[it] = (holders[it] ?: 0) + 1 }
        Holder(keys)
    }

    /**
     * Waits (on a loading thread, never the main or playback thread) while any of [keys] is
     * fenced, then refuses a file left unresolved. Interruption (a cancelled load) ends the wait;
     * coroutine cancellation does not interrupt the thread, so a caller on a coroutine (the USB
     * Direct input) waits until the fence closes, which is bounded by one write's commit.
     */
    fun awaitUnfenced(keys: Set<String>) {
        if (keys.isEmpty()) return
        loadInterruptedWrites()
        lock.withLock {
            while (keys.any { it in fenced }) {
                try {
                    unfenced.await()
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw InterruptedIOException("Interrupted while a file was being written")
                }
            }
            if (keys.any { it in unresolved || it in unclassified }) throw UnresolvedFileWriteException()
        }
    }

    /** Marks a file left damaged by an in-app write; call before closing the write's fence. */
    fun markUnresolved(keys: Set<String>) = lock.withLock {
        settleLocked(keys)
        unresolved += keys
        Unit
    }

    /** The file was restored, found intact or explicitly discarded: it may be read again. */
    fun clearUnresolved(keys: Set<String>) = lock.withLock {
        settleLocked(keys)
        unresolved -= keys
        Unit
    }

    /**
     * Installs how the targets of journals left by an earlier process are found: [source] returns
     * each target's names, reading journals only (never the music files). It runs at most once,
     * on the first loading thread that opens a file, or before the first fence (every journal is
     * written under a fence, so one this process writes is never mistaken for an earlier one).
     */
    fun installInterruptedWrites(source: () -> Collection<Set<String>>) {
        interruptedSource = source
    }

    /**
     * Recovery classified the journal naming [keys] without marking or clearing the file (it was
     * changed, unavailable, or its copy damaged), so playback treats it as before such a journal
     * existed. [markUnresolved] and [clearUnresolved] settle a file the same way.
     */
    fun settleInterruptedWrite(keys: Set<String>) = lock.withLock { settleLocked(keys) }

    // A load that finishes later skips classified keys, so the order of the two never matters.
    private fun settleLocked(keys: Set<String>) {
        classified += keys
        unclassified -= keys
    }

    /** Whether [keys] name a journal target not yet classified; lets tests observe the seed. */
    internal fun isInterrupted(keys: Set<String>): Boolean {
        loadInterruptedWrites()
        return lock.withLock { keys.any { it in unclassified } }
    }

    /** Reads the journal targets outside the lock (sources acquire holds without blocking). */
    private fun loadInterruptedWrites() {
        if (interruptedLoaded) return
        val source = interruptedSource ?: return
        // An unreadable journal directory names no target, as for [EmbeddedLyricsRecovery.isPending].
        val found = try {
            source()
        } catch (_: Exception) {
            emptyList()
        }
        lock.withLock {
            if (interruptedLoaded) return
            interruptedLoaded = true
            found.forEach { keys -> keys.filterNotTo(unclassified) { it in classified } }
        }
    }

    /** Whether any source is waiting for a fence to close; lets tests synchronize without sleeping. */
    internal fun hasWaiters(): Boolean = lock.withLock { lock.hasWaiters(unfenced) }

    fun isHeld(keys: Set<String>): Boolean = lock.withLock { keys.any { it in holders } }

    /** A fence on [keys], or null when playback holds the file (or another fence covers it). */
    fun tryFence(keys: Set<String>): Fence? = loadInterruptedWrites().let { tryFenceLocked(keys) }

    private fun tryFenceLocked(keys: Set<String>): Fence? = lock.withLock {
        if (keys.isEmpty() || keys.any { it in holders || it in fenced }) return@withLock null
        keys.forEach { fenced[it] = (fenced[it] ?: 0) + 1 }
        Fence(keys)
    }

    companion object {
        val shared = PlaybackFileUsage()

        /**
         * The names a file may be read under. [uri] is a string so this stays free of Android
         * types: MediaStore item URIs also match by id, which is shared by every external volume
         * name (`external`, `external_primary`, an SD card) but not by the separate `internal`
         * database; media-document URIs map to the same external id; `file:` URIs and [file]
         * match by canonical path. Other providers' URIs match only themselves.
         */
        fun keys(uri: String?, file: File? = null): Set<String> {
            val keys = LinkedHashSet<String>()
            if (!uri.isNullOrBlank()) {
                when {
                    uri.startsWith("file:") -> runCatching { pathKey(File(java.net.URI(uri).path)) }.getOrNull()?.let { keys += it }
                    uri.startsWith("/") -> keys += pathKey(File(uri))
                    else -> {
                        keys += "uri:$uri"
                        MEDIA_ID.find(uri)?.let { match ->
                            val database = if (match.groupValues[1] == "internal") "internal" else "external"
                            keys += "media:$database:" + match.groupValues[2]
                        }
                        MEDIA_DOCUMENT.find(uri)?.let { keys += "media:external:" + it.groupValues[1] }
                    }
                }
            }
            if (file != null) keys += pathKey(file)
            return keys
        }

        private val MEDIA_ID = Regex("""^content://media/([^/]+)/audio/media/(\d+)$""")
        private val MEDIA_DOCUMENT = Regex(
            """^content://com\.android\.providers\.media\.documents/document/audio(?:%3A|:)(\d+)$""",
            RegexOption.IGNORE_CASE
        )

        private fun pathKey(file: File): String = "path:" + try {
            file.canonicalPath
        } catch (_: Exception) {
            file.absolutePath
        }
    }
}
