package io.github.rsgarrido.sazanami.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Properties
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Identifies a write's target beyond its path, so it can be verified again (through MediaStore)
 * before anything is restored into it, and named to the user.
 */
data class EmbeddedLyricsTargetIdentity(val contentUri: String, val trackKey: String, val displayName: String) {
    companion object {
        val UNKNOWN = EmbeddedLyricsTargetIdentity("", "", "")
    }
}

/**
 * The durable record of one in-place commit, written and synced (with the pre-write copy and the
 * verified new file beside it) before the original is modified. It stays until the commit is
 * verified, the original is restored and verified, or the user explicitly discards it.
 */
internal data class EmbeddedLyricsWriteJournal(
    val targetPath: String,
    val identity: EmbeddedLyricsTargetIdentity,
    val originalSize: Long,
    val originalSha256: String,
    val writtenSize: Long,
    val writtenSha256: String,
    val createdAtMillis: Long
) {
    /** Written to a temporary name, synced, then renamed, so a journal is never half-written. */
    fun write(directory: File) {
        val properties = Properties().apply {
            setProperty("version", "1")
            setProperty("targetPath", targetPath)
            setProperty("contentUri", identity.contentUri)
            setProperty("trackKey", identity.trackKey)
            setProperty("displayName", identity.displayName)
            setProperty("originalSize", originalSize.toString())
            setProperty("originalSha256", originalSha256)
            setProperty("writtenSize", writtenSize.toString())
            setProperty("writtenSha256", writtenSha256)
            setProperty("createdAtMillis", createdAtMillis.toString())
        }
        val temporary = File(directory, "$JOURNAL.tmp")
        FileOutputStream(temporary).use { output ->
            output.writer(Charsets.UTF_8).let { writer ->
                properties.store(writer, null)
                writer.flush()
            }
            output.fd.sync()
        }
        if (!temporary.renameTo(File(directory, JOURNAL))) throw IOException("Could not record the write")
    }

    companion object {
        const val JOURNAL = "journal.properties"
        const val BACKUP_NAME = "original"
        const val WRITTEN_NAME = "written"

        fun exists(directory: File): Boolean = File(directory, JOURNAL).isFile

        /** Null when there is no journal or it cannot be parsed. */
        fun read(directory: File): EmbeddedLyricsWriteJournal? = try {
            val properties = Properties()
            File(directory, JOURNAL).reader(Charsets.UTF_8).use(properties::load)
            if (properties.getProperty("version") != "1") null
            else EmbeddedLyricsWriteJournal(
                targetPath = properties.getProperty("targetPath")!!,
                identity = EmbeddedLyricsTargetIdentity(
                    properties.getProperty("contentUri").orEmpty(),
                    properties.getProperty("trackKey").orEmpty(),
                    properties.getProperty("displayName").orEmpty()
                ),
                originalSize = properties.getProperty("originalSize")!!.toLong(),
                originalSha256 = properties.getProperty("originalSha256")!!,
                writtenSize = properties.getProperty("writtenSize")!!.toLong(),
                writtenSha256 = properties.getProperty("writtenSha256")!!,
                createdAtMillis = properties.getProperty("createdAtMillis")!!.toLong()
            )
        } catch (_: Exception) {
            null
        }

        fun backup(directory: File): File? = named(directory, BACKUP_NAME)

        fun written(directory: File): File? = named(directory, WRITTEN_NAME)

        private fun named(directory: File, name: String): File? =
            directory.listFiles()?.singleOrNull { it.isFile && it.nameWithoutExtension == name }
    }
}

/** Small file helpers shared by the writer and recovery. */
internal object EmbeddedLyricsFileDigests {
    private const val CHUNK_BYTES = 64 * 1024
    private const val CANCEL_CHECK_CHUNKS = 16

    /** SHA-256 of [file]; null if [isCurrent] answers false (asked first, then every 1 MiB). */
    fun sha256(file: File, isCurrent: () -> Boolean = { true }): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        RandomAccessFile(file, "r").use { input ->
            val buffer = ByteArray(CHUNK_BYTES)
            var chunks = 0
            while (true) {
                if (chunks++ % CANCEL_CHECK_CHUNKS == 0 && !isCurrent()) return null
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return hex(digest.digest())
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun sync(file: File) {
        RandomAccessFile(file, "rw").use { it.fd.sync() }
    }
}

/** What an unresolved journal's target looks like now. */
enum class EmbeddedLyricsRecoveryState {
    /** Every byte is the original's or the new file's: Sazanami's write (or restore) was interrupted. */
    INTERRUPTED,
    /** The file differs in a way Sazanami's write cannot explain; it is never restored over. */
    CHANGED,
    /** The file is missing or unreadable. */
    UNAVAILABLE,
    /** The kept copy does not match what was recorded, so it cannot be used to restore. */
    BACKUP_DAMAGED
}

data class EmbeddedLyricsRecoveryItem(
    val id: String,
    val targetPath: String,
    val identity: EmbeddedLyricsTargetIdentity,
    val state: EmbeddedLyricsRecoveryState,
    val createdAtMillis: Long
)

enum class EmbeddedLyricsRecoveryProblem {
    NOT_FOUND,
    /** The library does not confirm the file is still the same track at the same location. */
    TARGET_UNVERIFIED,
    CHANGED,
    UNAVAILABLE,
    BACKUP_DAMAGED,
    IN_PROGRESS,
    PERMISSION_DENIED,
    /** A playback source holds the file (playing, paused or preloaded); nothing was written. */
    PLAYBACK_CONFLICT
}

sealed class EmbeddedLyricsRecoveryResult {
    /** The original bytes were written back and verified; the kept copies were removed. */
    data object Restored : EmbeddedLyricsRecoveryResult()

    /** Nothing needed restoring: the file is the original, or the completed and verified write. */
    data class Resolved(val writeCompleted: Boolean) : EmbeddedLyricsRecoveryResult()

    /** Nothing was written to the file; the kept copy remains. */
    data class NotRestored(val problem: EmbeddedLyricsRecoveryProblem) : EmbeddedLyricsRecoveryResult()

    /** Restoring was attempted but could not be verified; the file may be damaged; the copy remains. */
    data object Failed : EmbeddedLyricsRecoveryResult()
}

internal interface EmbeddedLyricsRecoveryHooks {
    fun beforeRestoreWrite(target: File) {}
    /** After the kept copy was written back, before the result is verified. */
    fun afterRestoreWrite(target: File) {}

    companion object {
        val NONE = object : EmbeddedLyricsRecoveryHooks {}
    }
}

/**
 * Finds and resolves commits [EmbeddedLyricsFileWriter] could not finish, for example because the
 * process died while the original was being written. A journal is resolved automatically only
 * when the target is byte-identical (by digest) to the recorded original or to the verified new
 * file. Otherwise it stays until the user restores (after the target was verified again and only
 * if every byte is explained by the interrupted write), or explicitly discards it.
 */
internal class EmbeddedLyricsRecovery(
    private val workRoot: File,
    private val locks: MetadataFileWriteLocks = MetadataFileWriteLocks.shared,
    private val hooks: EmbeddedLyricsRecoveryHooks = EmbeddedLyricsRecoveryHooks.NONE,
    private val playback: PlaybackFileUsage = PlaybackFileUsage.shared
) {
    private val logger = Logger.getLogger(EmbeddedLyricsRecovery::class.java.name)

    private enum class Classification { ORIGINAL, WRITTEN, INTERRUPTED, CHANGED, UNAVAILABLE, BACKUP_DAMAGED }

    /** Whether an unresolved journal names [file]; such a file is never written again until resolved. */
    fun isPending(file: File): Boolean {
        val path = canonical(file)
        // An unreadable journal names no target; it is reported by [pending] instead.
        return journaled().any { (_, journal) -> journal != null && canonical(File(journal.targetPath)) == path }
    }

    /**
     * Unresolved journals. Those whose target is exactly the original or the verified new file
     * are resolved (and removed) here; a target another in-app write is using is skipped until
     * the next call.
     */
    fun pending(): List<EmbeddedLyricsRecoveryItem> = journaled().take(MAX_PENDING).mapNotNull { (directory, journal) ->
        if (journal == null) {
            return@mapNotNull EmbeddedLyricsRecoveryItem(directory.name, "", EmbeddedLyricsTargetIdentity.UNKNOWN,
                EmbeddedLyricsRecoveryState.UNAVAILABLE, directory.lastModified())
        }
        val target = File(journal.targetPath)
        val lease = locks.tryAcquire(target) ?: return@mapNotNull null
        val state = lease.use {
            when (classify(directory, journal, target)) {
                Classification.ORIGINAL, Classification.WRITTEN -> {
                    directory.deleteRecursively()
                    playback.clearUnresolved(keysOf(journal, target))
                    return@mapNotNull null
                }
                Classification.INTERRUPTED -> {
                    // Partly written by this app: playback refuses it until it is restored or discarded.
                    playback.markUnresolved(keysOf(journal, target))
                    EmbeddedLyricsRecoveryState.INTERRUPTED
                }
                Classification.CHANGED -> EmbeddedLyricsRecoveryState.CHANGED
                Classification.UNAVAILABLE -> EmbeddedLyricsRecoveryState.UNAVAILABLE
                Classification.BACKUP_DAMAGED -> EmbeddedLyricsRecoveryState.BACKUP_DAMAGED
            }
        }
        EmbeddedLyricsRecoveryItem(directory.name, journal.targetPath, journal.identity, state, journal.createdAtMillis)
    }

    /**
     * Restores the original into [verifiedTarget], which the caller resolved again through the
     * library for this journal's identity (null when it could not be confirmed).
     */
    fun restore(id: String, verifiedTarget: File?): EmbeddedLyricsRecoveryResult {
        val directory = directory(id) ?: return notRestored(EmbeddedLyricsRecoveryProblem.NOT_FOUND)
        val journal = EmbeddedLyricsWriteJournal.read(directory) ?: return notRestored(EmbeddedLyricsRecoveryProblem.UNAVAILABLE)
        val target = File(journal.targetPath)
        if (verifiedTarget == null || canonical(verifiedTarget) != canonical(target)) {
            return notRestored(EmbeddedLyricsRecoveryProblem.TARGET_UNVERIFIED)
        }
        val lease = locks.tryAcquire(target) ?: return notRestored(EmbeddedLyricsRecoveryProblem.IN_PROGRESS)
        lease.use {
            when (classify(directory, journal, target)) {
                Classification.ORIGINAL -> return resolved(directory, journal, target, writeCompleted = false)
                Classification.WRITTEN -> return resolved(directory, journal, target, writeCompleted = true)
                Classification.CHANGED -> return notRestored(EmbeddedLyricsRecoveryProblem.CHANGED)
                Classification.UNAVAILABLE -> return notRestored(EmbeddedLyricsRecoveryProblem.UNAVAILABLE)
                Classification.BACKUP_DAMAGED -> return notRestored(EmbeddedLyricsRecoveryProblem.BACKUP_DAMAGED)
                Classification.INTERRUPTED -> Unit
            }
            val backup = EmbeddedLyricsWriteJournal.backup(directory)
                ?: return notRestored(EmbeddedLyricsRecoveryProblem.BACKUP_DAMAGED)
            // As for a write: never while playback holds the file, and sources acquired meanwhile wait.
            val fence = playback.tryFence(keysOf(journal, target))
                ?: return notRestored(EmbeddedLyricsRecoveryProblem.PLAYBACK_CONFLICT)
            fence.use { return restoreFenced(directory, journal, target, backup) }
        }
    }

    private fun restoreFenced(directory: File, journal: EmbeddedLyricsWriteJournal, target: File, backup: File): EmbeddedLyricsRecoveryResult {
        val output = try {
            hooks.beforeRestoreWrite(target)
            RandomAccessFile(target, "rw")
        } catch (failure: Exception) {
            logger.log(Level.WARNING, "Could not open the file to restore", failure)
            return notRestored(EmbeddedLyricsRecoveryProblem.PERMISSION_DENIED)
        }
        val restored = try {
            output.use { copyWhole(backup, it) }
            hooks.afterRestoreWrite(target)
            EmbeddedLyricsFileDigests.sha256(target) == journal.originalSha256
        } catch (failure: Exception) {
            logger.log(Level.SEVERE, "Could not restore the original file", failure)
            false
        }
        if (!restored) {
            // Marked before the fence closes, so a source waiting on it never reads the damaged file.
            playback.markUnresolved(keysOf(journal, target))
            return EmbeddedLyricsRecoveryResult.Failed
        }
        directory.deleteRecursively()
        playback.clearUnresolved(keysOf(journal, target))
        return EmbeddedLyricsRecoveryResult.Restored
    }

    /** The kept copy of the original, to export elsewhere; null if there is none. */
    fun backup(id: String): File? = directory(id)?.let(EmbeddedLyricsWriteJournal::backup)

    /** Removes an unresolved journal and its copies, on the user's explicit request only. */
    fun discard(id: String): Boolean {
        val directory = directory(id) ?: return true
        val journal = EmbeddedLyricsWriteJournal.read(directory)
        val lease = journal?.let { locks.tryAcquire(File(it.targetPath)) ?: return false }
        return try {
            // The user chose to keep the file as it is now.
            directory.deleteRecursively().also { deleted ->
                if (deleted && journal != null) playback.clearUnresolved(keysOf(journal, File(journal.targetPath)))
            }
        } finally {
            lease?.close()
        }
    }

    /**
     * Compares the target with the recorded digests first (one read); only when it matches
     * neither, checks in one pass that every byte is the original's or the new file's at that
     * offset, with a length between theirs, and that both kept copies are intact.
     */
    private fun classify(directory: File, journal: EmbeddedLyricsWriteJournal, target: File): Classification = try {
        if (!target.isFile || !target.canRead()) {
            Classification.UNAVAILABLE
        } else {
            when (EmbeddedLyricsFileDigests.sha256(target)) {
                journal.originalSha256 -> Classification.ORIGINAL
                journal.writtenSha256 -> Classification.WRITTEN
                else -> {
                    val backup = EmbeddedLyricsWriteJournal.backup(directory)
                    val written = EmbeddedLyricsWriteJournal.written(directory)
                    if (backup == null || written == null) Classification.BACKUP_DAMAGED
                    else explained(target, backup, written, journal)
                }
            }
        }
    } catch (failure: Exception) {
        logger.log(Level.WARNING, "Could not inspect an interrupted write", failure)
        Classification.UNAVAILABLE
    }

    private fun explained(target: File, backup: File, written: File, journal: EmbeddedLyricsWriteJournal): Classification {
        val originalDigest = MessageDigest.getInstance("SHA-256")
        val writtenDigest = MessageDigest.getInstance("SHA-256")
        val length = target.length()
        val shortest = minOf(backup.length(), written.length())
        val longest = maxOf(backup.length(), written.length())
        var consistent = length in shortest..longest
        RandomAccessFile(target, "r").use { t ->
            RandomAccessFile(backup, "r").use { b ->
                RandomAccessFile(written, "r").use { w ->
                    val tb = ByteArray(CHUNK)
                    val bb = ByteArray(CHUNK)
                    val wb = ByteArray(CHUNK)
                    var position = 0L
                    while (position < longest) {
                        val count = minOf(CHUNK.toLong(), longest - position).toInt()
                        val bCount = read(b, position, bb, count)
                        val wCount = read(w, position, wb, count)
                        if (bCount > 0) originalDigest.update(bb, 0, bCount)
                        if (wCount > 0) writtenDigest.update(wb, 0, wCount)
                        if (consistent) {
                            val tCount = read(t, position, tb, count)
                            for (index in 0 until tCount) {
                                val value = tb[index]
                                val fromBackup = index < bCount && bb[index] == value
                                val fromWritten = index < wCount && wb[index] == value
                                if (!fromBackup && !fromWritten) {
                                    consistent = false
                                    break
                                }
                            }
                        }
                        position += count
                    }
                }
            }
        }
        if (EmbeddedLyricsFileDigests.hex(originalDigest.digest()) != journal.originalSha256 ||
            EmbeddedLyricsFileDigests.hex(writtenDigest.digest()) != journal.writtenSha256
        ) {
            return Classification.BACKUP_DAMAGED
        }
        return if (consistent) Classification.INTERRUPTED else Classification.CHANGED
    }

    /** Reads up to [count] bytes at [position], fewer past the end of the file. */
    private fun read(input: RandomAccessFile, position: Long, buffer: ByteArray, count: Int): Int {
        if (position >= input.length()) return 0
        val available = minOf(count.toLong(), input.length() - position).toInt()
        input.seek(position)
        input.readFully(buffer, 0, available)
        return available
    }

    private fun copyWhole(source: File, output: RandomAccessFile) {
        RandomAccessFile(source, "r").use { input ->
            val buffer = ByteArray(CHUNK)
            output.seek(0)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
            }
            output.setLength(input.length())
            output.fd.sync()
        }
    }

    private fun journaled(): List<Pair<File, EmbeddedLyricsWriteJournal?>> =
        workRoot.listFiles().orEmpty()
            .filter { it.isDirectory && EmbeddedLyricsWriteJournal.exists(it) }
            .sortedBy { it.name }
            .map { it to EmbeddedLyricsWriteJournal.read(it) }

    private fun directory(id: String): File? {
        if (id.isBlank() || id.contains('/') || id.contains('\\') || id == "." || id == "..") return null
        return File(workRoot, id).takeIf { it.isDirectory && EmbeddedLyricsWriteJournal.exists(it) }
    }

    private fun resolved(directory: File, journal: EmbeddedLyricsWriteJournal, target: File, writeCompleted: Boolean): EmbeddedLyricsRecoveryResult {
        directory.deleteRecursively()
        playback.clearUnresolved(keysOf(journal, target))
        return EmbeddedLyricsRecoveryResult.Resolved(writeCompleted)
    }

    /** The names playback may read [target] under, as the write that left [journal] fenced it. */
    private fun keysOf(journal: EmbeddedLyricsWriteJournal, target: File) =
        PlaybackFileUsage.keys(journal.identity.contentUri.ifBlank { null }, target)

    private fun notRestored(problem: EmbeddedLyricsRecoveryProblem) = EmbeddedLyricsRecoveryResult.NotRestored(problem)

    private fun canonical(file: File): String = try {
        file.canonicalPath
    } catch (_: Exception) {
        file.absolutePath
    }

    private companion object {
        const val CHUNK = 64 * 1024
        // Bounds the work of one check (each item may read its file once); the rest follow once resolved.
        const val MAX_PENDING = 8
    }
}
