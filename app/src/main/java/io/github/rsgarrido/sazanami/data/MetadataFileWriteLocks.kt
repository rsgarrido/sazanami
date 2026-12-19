package io.github.rsgarrido.sazanami.data

import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Process-wide exclusion for metadata writes to one audio file. Each in-app writer holds it for
 * its whole read-modify-write, so two writes to the same file never interleave: the tag editors
 * wait for it, and an embedded lyrics write, which is bound to a confirmed file revision, refuses
 * instead of waiting. Other apps are not covered; writers detect their changes through revision
 * checks.
 */
internal class MetadataFileWriteLocks {
    private val lock = ReentrantLock()
    private val released = lock.newCondition()
    // Guarded by [lock].
    private val held = HashSet<String>()

    /** Null when another write to [file] is in progress. */
    fun tryAcquire(file: File): Lease? = lock.withLock {
        val key = key(file)
        if (held.add(key)) Lease(key) else null
    }

    /** Waits until no other write to [file] is in progress; close the lease when done. */
    fun acquire(file: File): Lease {
        val key = key(file)
        lock.withLock {
            while (!held.add(key)) released.awaitUninterruptibly()
        }
        return Lease(key)
    }

    fun isHeld(file: File): Boolean = lock.withLock { key(file) in held }

    private fun release(key: String) = lock.withLock {
        held.remove(key)
        released.signalAll()
    }

    private fun key(file: File): String = try {
        file.canonicalPath
    } catch (_: Exception) {
        file.absolutePath
    }

    inner class Lease internal constructor(private val key: String) : AutoCloseable {
        private var closed = false

        override fun close() {
            if (closed) return
            closed = true
            release(key)
        }
    }

    companion object {
        val shared = MetadataFileWriteLocks()
    }
}
