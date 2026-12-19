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
 * Files are matched by every name they may be read under: content URI, MediaStore id and path.
 */
internal class PlaybackFileUsage {
    private val lock = ReentrantLock()
    private val unfenced = lock.newCondition()
    // Guarded by [lock].
    private val holders = HashMap<String, Int>()
    private val fenced = HashMap<String, Int>()
    private val unresolved = HashSet<String>()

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
     * fenced, then refuses a file left unresolved. Interruption (a cancelled load) ends the wait.
     */
    fun awaitUnfenced(keys: Set<String>) {
        if (keys.isEmpty()) return
        lock.withLock {
            while (keys.any { it in fenced }) {
                try {
                    unfenced.await()
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw InterruptedIOException("Interrupted while a file was being written")
                }
            }
            if (keys.any { it in unresolved }) throw UnresolvedFileWriteException()
        }
    }

    /** Marks a file left damaged by an in-app write; call before closing the write's fence. */
    fun markUnresolved(keys: Set<String>) = lock.withLock { unresolved += keys; Unit }

    /** The file was restored, found intact or explicitly discarded: it may be read again. */
    fun clearUnresolved(keys: Set<String>) = lock.withLock { unresolved -= keys; Unit }

    /** Whether any source is waiting for a fence to close; lets tests synchronize without sleeping. */
    internal fun hasWaiters(): Boolean = lock.withLock { lock.hasWaiters(unfenced) }

    fun isHeld(keys: Set<String>): Boolean = lock.withLock { keys.any { it in holders } }

    /** A fence on [keys], or null when playback holds the file (or another fence covers it). */
    fun tryFence(keys: Set<String>): Fence? = lock.withLock {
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
