package io.github.rsgarrido.sazanami.online

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/**
 * App-private holding area for downloaded assets (e.g. artwork previews) until the user decides
 * what to keep. It owns exactly one directory, [root], and only ever creates, lists or deletes
 * files that it named itself inside it, so clearing it cannot touch library content, visual
 * assets, other caches or music files. Imports into persistent stores happen elsewhere, from a
 * copy, in later milestones.
 *
 * Ownership: a download first belongs to the operation that started it. If the operation fails,
 * is cancelled or loses authorization, the file is deleted. Otherwise it is handed to the caller
 * as an [OnlineStagedFile], which stays available until [OnlineStagedFile.release], until its
 * authorization ends, or until it is older than [maxAgeMillis] (abandoned).
 *
 * Limits: one file may not exceed [maxFileBytes]; reserved plus stored bytes may not exceed
 * [maxTotalBytes]. A download reserves its full size limit before any request is sent.
 */
class OnlineDownloadStaging internal constructor(
    val root: File,
    private val isValid: (OnlineAuthorizationTicket) -> Boolean,
    private val clock: OnlineClock = MonotonicOnlineClock,
    val maxFileBytes: Long = DEFAULT_MAX_FILE_BYTES,
    val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    val maxAgeMillis: Long = DEFAULT_MAX_AGE_MILLIS
) {
    private val lock = Any()
    private val canonicalRoot: File
    private val files = LinkedHashMap<String, OnlineStagedFile>()
    private var reservedBytes = 0L
    private var storedBytes = 0L

    init {
        require(maxFileBytes in 1..maxTotalBytes && maxAgeMillis > 0L)
        if (!root.isDirectory && !root.mkdirs()) throw IOException("Cannot create the staging directory")
        canonicalRoot = root.canonicalFile
        // Nothing from an earlier process can still be owned: remove it all.
        deleteUnregisteredFiles()
    }

    /** Space for one download of up to [maxBytes]; must be closed. Null if there is no room. */
    internal fun reserve(ticket: OnlineAuthorizationTicket, maxBytes: Long): Reservation? {
        if (maxBytes !in 1..maxFileBytes) return null
        synchronized(lock) {
            if (reservedBytes + storedBytes + maxBytes > maxTotalBytes) {
                cleanupLocked()
                if (reservedBytes + storedBytes + maxBytes > maxTotalBytes) return null
            }
            reservedBytes += maxBytes
        }
        return Reservation(ticket, maxBytes)
    }

    /** One pending download. Its reader writes to a fresh partial file; [close] frees the reservation. */
    internal inner class Reservation(val ticket: OnlineAuthorizationTicket, val maxBytes: Long) : AutoCloseable {
        private var closed = false

        val reader: OnlineBodyReader<OnlineStagedFile> = object : OnlineBodyReader<OnlineStagedFile> {
            override fun read(body: InputStream, contentType: OnlineContentType): OnlineStagedFile =
                write(this@Reservation, body, contentType)

            override fun discard(result: OnlineStagedFile) = result.release()
        }

        override fun close() {
            synchronized(lock) {
                if (closed) return
                closed = true
                reservedBytes -= maxBytes
            }
        }
    }

    private fun write(reservation: Reservation, body: InputStream, contentType: OnlineContentType): OnlineStagedFile {
        val id = UUID.randomUUID().toString()
        val partial = fileFor(id, PARTIAL_SUFFIX)
        val complete = fileFor(id, COMPLETE_SUFFIX)
        // The system may clear the cache directory at any time.
        root.mkdirs()
        // createNewFile is atomic and fails if the name exists, so nothing is ever replaced.
        if (!partial.createNewFile()) throw IOException("Staging name collision")
        var size = 0L
        try {
            partial.outputStream().use { output ->
                val buffer = ByteArray(BUFFER_BYTES)
                while (true) {
                    val read = body.read(buffer)
                    if (read == -1) break
                    size += read
                    if (size > reservation.maxBytes) throw IOException("Staged file exceeded its limit")
                    output.write(buffer, 0, read)
                }
                output.flush()
            }
            // Rename and register together, so a concurrent clear never sees an unowned file.
            return synchronized(lock) {
                if (complete.exists() || !partial.renameTo(complete)) throw IOException("Could not finish staging")
                OnlineStagedFile(this, id, complete, size, contentType.mediaType, reservation.ticket, clock.nowMillis())
                    .also { staged ->
                        files[id] = staged
                        storedBytes += size
                    }
            }
        } catch (failure: Throwable) {
            partial.delete()
            throw failure
        }
    }

    internal fun release(staged: OnlineStagedFile) {
        synchronized(lock) {
            if (files.remove(staged.id) != null) storedBytes -= staged.sizeBytes
        }
        staged.file.delete()
    }

    /** Deletes abandoned (expired) and no-longer-authorized files, and unknown leftovers. */
    fun cleanup() = synchronized(lock) { cleanupLocked() }

    /**
     * Deletes every staged file, e.g. when online access is disabled. Returns false if a completed
     * staged file could not be deleted. Partial files of in-flight downloads are left to their
     * owners, which delete them when they finish.
     */
    fun clearAll(): Boolean {
        val all = synchronized(lock) { files.values.toList() }
        all.forEach(::release)
        deleteUnregisteredFiles()
        return synchronized(lock) {
            root.listFiles().orEmpty().none { file ->
                file.isFile && NAME_PATTERN.matchEntire(file.name)?.groupValues?.get(2) == COMPLETE_SUFFIX
            }
        }
    }

    /** Deletes the staged files of [feature]. */
    fun clear(feature: OnlineFeature) {
        synchronized(lock) { files.values.filter { it.ticket.feature == feature } }.forEach(::release)
    }

    val stagedBytes: Long get() = synchronized(lock) { storedBytes }

    val stagedCount: Int get() = synchronized(lock) { files.size }

    private fun cleanupLocked() {
        val now = clock.nowMillis()
        files.values
            .filter { now - it.createdAt >= maxAgeMillis || !isValid(it.ticket) }
            .forEach(::release)
        deleteUnregisteredFiles()
    }

    /** Only regular files with names this class generates; nothing else in or outside [root]. */
    private fun deleteUnregisteredFiles() = synchronized(lock) {
        val known = files.keys.toSet()
        root.listFiles().orEmpty().forEach { file ->
            val match = NAME_PATTERN.matchEntire(file.name) ?: return@forEach
            val id = match.groupValues[1]
            val isOwnedComplete = id in known && match.groupValues[2] == COMPLETE_SUFFIX
            // Partial files of in-flight downloads are protected by their reservation's owner,
            // which deletes them on failure; leftovers are only possible from an earlier process,
            // which this class removes at construction and when clearing everything.
            if (!isOwnedComplete && (match.groupValues[2] == COMPLETE_SUFFIX || reservedBytes == 0L)) {
                if (file.isFile) file.delete()
            }
        }
    }

    private fun fileFor(id: String, suffix: String): File {
        val file = File(root, "$id$suffix")
        check(NAME_PATTERN.matches(file.name) && file.canonicalFile.parentFile == canonicalRoot) {
            "Staging file outside the staging directory"
        }
        return file
    }

    companion object {
        const val DIRECTORY_NAME = "online_staging"
        const val DEFAULT_MAX_FILE_BYTES = 16L * 1024L * 1024L
        const val DEFAULT_MAX_TOTAL_BYTES = 64L * 1024L * 1024L
        const val DEFAULT_MAX_AGE_MILLIS = 60L * 60L * 1000L
        private const val PARTIAL_SUFFIX = ".part"
        private const val COMPLETE_SUFFIX = ".stage"
        private const val BUFFER_BYTES = 16 * 1024
        private val NAME_PATTERN =
            Regex("^([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})(\\.part|\\.stage)$")

        internal fun create(context: Context, isValid: (OnlineAuthorizationTicket) -> Boolean) =
            OnlineDownloadStaging(File(context.applicationContext.cacheDir, DIRECTORY_NAME), isValid)
    }
}

/**
 * A downloaded file awaiting a decision. Read it, or copy it into a persistent store, and then
 * [release] it. It is deleted automatically if its authorization ends or it is abandoned.
 */
class OnlineStagedFile internal constructor(
    private val staging: OnlineDownloadStaging,
    internal val id: String,
    val file: File,
    val sizeBytes: Long,
    val mediaType: String,
    internal val ticket: OnlineAuthorizationTicket,
    internal val createdAt: Long
) {
    val feature: OnlineFeature get() = ticket.feature

    /** False once released, cleaned up, or deleted with its authorization. */
    val isAvailable: Boolean get() = file.isFile

    fun release() = staging.release(this)

    override fun toString(): String = "OnlineStagedFile($sizeBytes bytes, $mediaType)"
}
