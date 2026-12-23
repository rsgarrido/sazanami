package io.github.rsgarrido.sazanami.data

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger

/**
 * What a journaled commit changed, recorded in its journal so recovery can describe it. Journals
 * written before the kind was recorded are lyrics writes.
 */
enum class JournaledWriteOperation(val key: String) {
    LYRICS("lyrics"),
    ARTWORK("artwork"),

    /** A metadata edit that changes text and no artwork. Versions before it read its journals as [LYRICS]. */
    METADATA("metadata");

    companion object {
        /** Missing (an earlier journal) or unknown (a later version's) values read as [LYRICS], the first kind. */
        fun fromKey(key: String?): JournaledWriteOperation = entries.firstOrNull { it.key == key } ?: LYRICS
    }
}

/** Why a journaled commit left the original untouched. */
internal enum class JournaledCommitProblem {
    /** Private work could not be prepared or recorded (directory, free space, a kept copy, the journal). */
    WORK_FAILED,
    /** The original could not be read; see the cause. */
    READ_FAILED,
    FILE_CHANGED,
    CANCELLED,
    PLAYBACK_CONFLICT,
    /** Editing the private copy failed. */
    STAGING_FAILED,
    /** The caller's edit declined to change the private copy; its reason is the caller's. */
    STAGING_REFUSED,
    /** The edited private copy did not verify. */
    VERIFICATION_FAILED,
    /** The original could not be opened for writing; see the cause. */
    OPEN_FAILED
}

internal sealed class JournaledCommitResult {
    /** The original was not modified. */
    class NotWritten(val problem: JournaledCommitProblem, val cause: Throwable? = null) : JournaledCommitResult()

    /** The verified edit produced the original's exact bytes; the original was not opened for writing. */
    data object Unchanged : JournaledCommitResult()

    /** The verified copy was written into the original, compared byte for byte and read back. */
    data object Written : JournaledCommitResult()

    /**
     * Writing the original began but failed, or its result did not verify ([verificationFailed]);
     * the original bytes were written back and verified identical to the pre-write copy.
     */
    class Restored(val verificationFailed: Boolean) : JournaledCommitResult()

    /** The original could not be restored and may be damaged; the journal and both copies were kept. */
    data object RecoveryFailed : JournaledCommitResult()
}

/** The operation-specific part of a journaled commit. */
internal interface JournaledCommitEdit {
    /** Edits the private [staged] copy. False declines without writing anything; throwing fails. */
    fun editStagedCopy(staged: File): Boolean

    /** Whether [staged] holds exactly the intended change of [original] (the kept pre-write copy). */
    fun verifyStaged(original: File, staged: File): Boolean

    /** After the commit and its byte comparison: whether [target] also reads back as intended. */
    fun verifyCommitted(target: File): Boolean
}

/**
 * The guarded, journaled in-place commit shared by embedded lyrics writes and metadata
 * edits. The caller holds the file's metadata write lock and has made its own checks;
 * from there:
 *
 * 1. One read of the original produces two private copies and its digest: the recovery copy
 *    (synced) and a working copy the caller's edit changes, so the tag writer's temporary files
 *    are private too.
 * 2. The edited copy is verified by the caller ([JournaledCommitEdit.verifyStaged]).
 * 3. Immediately before the commit boundary the original must still have the recovery copy's
 *    digest. The write proceeds only if no playback source holds the file, under a
 *    [PlaybackFileUsage] fence. A journal naming the target, both digests, the operation and the
 *    kept copies is written durably ([EmbeddedLyricsWriteJournal]); before the first byte of the
 *    original is written (by the commit or a restoration) it records that its content is not yet
 *    known to be on storage ([EmbeddedLyricsCommitState]); if that cannot be recorded, nothing is written.
 * 4. Only the differing byte range is written into the original, which is then compared byte for
 *    byte with the verified copy and read back ([JournaledCommitEdit.verifyCommitted]).
 * 5. If writing or that check fails, the recovery copy is written back and compared; only if that
 *    fails too is the result [JournaledCommitResult.RecoveryFailed], and the journal survives for
 *    [EmbeddedLyricsRecovery], as it does when the process dies after step 3.
 *
 * The original is truncated only when it must become shorter: shared storage may refuse any size
 * change of a file this app does not own. A write that needed truncating is then restored (no
 * truncation is needed to restore a file that never got shorter), while undoing a write that made
 * the file longer stays [JournaledCommitResult.RecoveryFailed]. A sync that fails is retried once
 * on freshly written data during restoration; a sync that fails again is a failure.
 *
 * The original is modified in place rather than replaced: replacing a shared-storage file gives
 * it a new MediaStore row (identity, ownership and grants), which the library and playlists rely on.
 *
 * Blocking; call off the main thread.
 */
internal class JournaledFileCommit(
    private val workRoot: File,
    private val hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE,
    private val playback: PlaybackFileUsage = PlaybackFileUsage.shared
) {
    private val logger = Logger.getLogger(JournaledFileCommit::class.java.name)

    /**
     * Commits [edit] into [file]. [stillExpected] is the caller's cheap check that the original is
     * still the one it inspected (size and modification time); it is asked after the copies are
     * made and again before the final digest check. [identity] and [operation] are journaled.
     *
     * [isReviewed] is asked once whether the recovery copy, with its digest, holds what the edit was
     * decided for; as the original must still equal that copy at the commit boundary, the answer
     * holds for the original too. [onSettled] receives the file as the verified write or restoration
     * left it, before playback may read it again. Its digest is that of the verified bytes, so a
     * change made since by anything else is noticed by comparing with it.
     */
    fun commit(
        file: File,
        identity: EmbeddedLyricsTargetIdentity,
        operation: JournaledWriteOperation,
        guard: EmbeddedLyricsWriteGuard,
        stillExpected: () -> Boolean,
        edit: JournaledCommitEdit,
        isReviewed: (copy: File, sha256: String) -> Boolean = { _, _ -> true },
        onSettled: (AudioFileBaseline) -> Unit = {}
    ): JournaledCommitResult {
        var work: File? = null
        var keepWork = false
        var fence: PlaybackFileUsage.Fence? = null
        val playbackKeys = PlaybackFileUsage.keys(identity.contentUri.ifBlank { null }, file)
        try {
            val directory = File(workRoot, UUID.randomUUID().toString())
            beginWork(directory)
            work = directory
            sweepAbandonedWork()
            val stagedDirectory = File(directory, "staged")
            if (!stagedDirectory.mkdirs()) return notWritten(JournaledCommitProblem.WORK_FAILED)
            // Two private copies (recovery and working) plus the tag writer's own temporary file.
            if (directory.usableSpace < file.length() * 3 + SPACE_MARGIN_BYTES) return notWritten(JournaledCommitProblem.WORK_FAILED)

            val extension = file.extension.lowercase(java.util.Locale.ROOT)
            val backup = File(directory, "${EmbeddedLyricsWriteJournal.BACKUP_NAME}.$extension")
            val staged = File(stagedDirectory, "staged.$extension")
            val originalSha256 = try {
                copyTwice(file, backup, staged)
            } catch (failure: Exception) {
                return notWritten(JournaledCommitProblem.READ_FAILED, failure)
            }
            if (!stillExpected() || !isReviewed(backup, originalSha256)) return notWritten(JournaledCommitProblem.FILE_CHANGED)

            val staging = try {
                edit.editStagedCopy(staged)
            } catch (failure: Exception) {
                logger.log(Level.WARNING, "Could not prepare the ${operation.key} edit", failure)
                return notWritten(JournaledCommitProblem.STAGING_FAILED, failure)
            } catch (failure: LinkageError) {
                logger.log(Level.WARNING, "Could not prepare the ${operation.key} edit", failure)
                return notWritten(JournaledCommitProblem.STAGING_FAILED, failure)
            }
            if (!staging) return notWritten(JournaledCommitProblem.STAGING_REFUSED)
            hooks.afterStagedWrite(staged)
            val stagedVerified = try {
                edit.verifyStaged(backup, staged)
            } catch (failure: Exception) {
                logger.log(Level.WARNING, "The ${operation.key} edit could not be verified", failure)
                false
            } catch (_: LinkageError) {
                false
            }
            if (!stagedVerified) return notWritten(JournaledCommitProblem.VERIFICATION_FAILED)
            if (!guard.isCurrent()) return notWritten(JournaledCommitProblem.CANCELLED)

            val firstDifference = firstDifference(backup, staged) ?: return JournaledCommitResult.Unchanged
            // Kept beside the recovery copy, so an interrupted commit can be told apart from a later change.
            val written = File(directory, "${EmbeddedLyricsWriteJournal.WRITTEN_NAME}.$extension")
            if (!staged.renameTo(written)) return notWritten(JournaledCommitProblem.WORK_FAILED)
            EmbeddedLyricsFileDigests.sync(written)
            val writtenSha256 = EmbeddedLyricsFileDigests.sha256(written)!!

            // The last check before the boundary: the original is still exactly the recovery copy.
            hooks.beforePreCommitCheck(file)
            if (!stillExpected()) return notWritten(JournaledCommitProblem.FILE_CHANGED)
            val current = try {
                EmbeddedLyricsFileDigests.sha256(file, guard::isCurrent) ?: return notWritten(JournaledCommitProblem.CANCELLED)
            } catch (failure: Exception) {
                return notWritten(JournaledCommitProblem.READ_FAILED, failure)
            }
            if (current != originalSha256) return notWritten(JournaledCommitProblem.FILE_CHANGED)
            // Only if no playback source holds the file; one acquired from here on waits before reading.
            fence = playback.tryFence(playbackKeys) ?: return notWritten(JournaledCommitProblem.PLAYBACK_CONFLICT)
            if (!guard.beginCommit()) return notWritten(JournaledCommitProblem.CANCELLED)

            // Past the commit boundary. The journal is durable before the first byte is written.
            var journal = EmbeddedLyricsWriteJournal(file.absolutePath, identity, backup.length(), originalSha256,
                written.length(), writtenSha256, System.currentTimeMillis(), EmbeddedLyricsCommitState.PREPARED, operation)
            try {
                journal.write(directory)
            } catch (failure: Exception) {
                logger.log(Level.WARNING, "Could not record the write", failure)
                return notWritten(JournaledCommitProblem.WORK_FAILED, failure)
            }
            keepWork = true
            hooks.afterJournal(file)
            val opened = try {
                hooks.beforeOpen(file)
                RandomAccessFile(file, "rw")
            } catch (failure: Exception) {
                // Opening for writing changes nothing; the original is untouched.
                keepWork = false
                return notWritten(JournaledCommitProblem.OPEN_FAILED, failure)
            }
            // From here the original may differ from both copies and is not known to be on storage
            // until it is synced. That is recorded first; if it cannot be, nothing is written.
            journal = record(journal, directory, file, EmbeddedLyricsCommitState.UNVERIFIED) ?: run {
                opened.close()
                keepWork = false
                return notWritten(JournaledCommitProblem.WORK_FAILED)
            }
            val committed = try {
                opened.use { output -> copyRange(written, output, file, firstDifference) { hooks.afterFirstCommitChunk(file) } }
                true
            } catch (failure: Exception) {
                logger.log(Level.WARNING, "Could not write the ${operation.key} edit", failure)
                false
            }
            // The complete new file is synced: a later recovery may trust a target that matches it.
            // If this cannot be recorded, the journal stays unverified, which only asks more of recovery.
            if (committed) journal = record(journal, directory, file, EmbeddedLyricsCommitState.SYNCED) ?: journal
            val verified = committed && try {
                hooks.afterCommit(file)
                sameFile(file, written) && edit.verifyCommitted(file)
            } catch (failure: Exception) {
                logger.log(Level.WARNING, "Could not verify the ${operation.key} edit", failure)
                false
            }
            if (verified) {
                keepWork = false
                settledBaseline(file, writtenSha256)?.let(onSettled)
                return JournaledCommitResult.Written
            }
            // Restoring writes again: recorded first, or not attempted (the journal and copies stay).
            if (journal.state != EmbeddedLyricsCommitState.UNVERIFIED &&
                record(journal, directory, file, EmbeddedLyricsCommitState.UNVERIFIED) == null
            ) {
                return JournaledCommitResult.RecoveryFailed
            }
            val restored = restore(file, backup)
            keepWork = !restored
            if (restored) settledBaseline(file, originalSha256)?.let(onSettled)
            return if (restored) JournaledCommitResult.Restored(verificationFailed = committed) else JournaledCommitResult.RecoveryFailed
        } catch (failure: Exception) {
            logger.log(Level.WARNING, "The ${operation.key} write failed", failure)
            // Before the journal, the original was never opened for writing.
            return if (keepWork) JournaledCommitResult.RecoveryFailed else notWritten(JournaledCommitProblem.WORK_FAILED, failure)
        } finally {
            // An unresolved commit keeps its journal and both copies; everything else goes.
            val directory = work
            if (directory != null) {
                if (keepWork) File(directory, "staged").deleteRecursively() else directory.deleteRecursively()
                endWork(directory)
            }
            // A kept journal means the file may be damaged: sources waiting on the fence, and later
            // ones in this process, refuse it until recovery resolves it.
            if (keepWork) playback.markUnresolved(playbackKeys)
            // After the write, its verification and any restoration: only then may playback read.
            fence?.close()
        }
    }

    /** [journal] durably rewritten in [state] for [target], or null (logged) if it could not be. */
    private fun record(
        journal: EmbeddedLyricsWriteJournal,
        directory: File,
        target: File,
        state: EmbeddedLyricsCommitState
    ): EmbeddedLyricsWriteJournal? = try {
        hooks.beforeRecording(target, state)
        journal.record(directory, state)
    } catch (failure: Exception) {
        logger.log(Level.WARNING, "Could not record the write as $state", failure)
        null
    }

    /** One read of [source] into two synced copies; returns its SHA-256. */
    private fun copyTwice(source: File, first: File, second: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(source).use { input ->
            FileOutputStream(first).use { a ->
                FileOutputStream(second).use { b ->
                    val buffer = ByteArray(COPY_CHUNK_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                        a.write(buffer, 0, read)
                        b.write(buffer, 0, read)
                    }
                    a.fd.sync()
                }
            }
        }
        return EmbeddedLyricsFileDigests.hex(digest.digest())
    }

    /**
     * Rewrites the whole original from the recovery copy, so damage anywhere is undone. Restored
     * only when the file is then byte-identical to the copy and its sync succeeded. A failure is
     * judged by the file's content: if every byte is back (only the sync failed), the copy is
     * written and synced once more, so the retried sync covers freshly written data; a sync that
     * fails again, or a file that differs (a truncation it needed was refused), is a failure.
     */
    private fun restore(file: File, backup: File): Boolean = try {
        val completed = try {
            hooks.beforeRestore(file)
            RandomAccessFile(file, "rw").use { output -> copyRange(backup, output, file, 0L) {} }
            true
        } catch (failure: Exception) {
            logger.log(Level.SEVERE, "Could not restore the original audio file", failure)
            false
        }
        when {
            completed -> sameFile(file, backup)
            sameFile(file, backup) -> {
                RandomAccessFile(file, "rw").use { output -> copyRange(backup, output, file, 0L) {} }
                sameFile(file, backup)
            }
            else -> false
        }
    } catch (failure: Exception) {
        logger.log(Level.SEVERE, "Could not restore the original audio file", failure)
        false
    }

    /**
     * Copies [source] from [from] to its end into [output] (the open [target]) at the same offset,
     * sized to match, then syncs it. Writing to the end already extends a shorter file, so it is
     * truncated only when it is longer: some shared storage refuses any size change of a file this
     * app does not own (ftruncate fails with EPERM) even when the size would stay the same.
     */
    private fun copyRange(source: File, output: RandomAccessFile, target: File, from: Long, afterFirstChunk: () -> Unit) {
        RandomAccessFile(source, "r").use { input ->
            val buffer = ByteArray(COPY_CHUNK_BYTES)
            var position = from
            var first = true
            input.seek(position)
            output.seek(position)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                position += read
                if (first) {
                    first = false
                    afterFirstChunk()
                }
            }
            val required = input.length()
            if (output.length() > required) {
                hooks.beforeTruncate(target)
                output.setLength(required)
            }
            hooks.beforeSync(target)
            output.fd.sync()
        }
    }

    private fun firstDifference(a: File, b: File): Long? = RandomAccessFile(a, "r").use { left ->
        RandomAccessFile(b, "r").use { right ->
            val leftBuffer = ByteArray(COPY_CHUNK_BYTES)
            val rightBuffer = ByteArray(COPY_CHUNK_BYTES)
            val common = minOf(left.length(), right.length())
            var position = 0L
            while (position < common) {
                val count = minOf(leftBuffer.size.toLong(), common - position).toInt()
                left.readFully(leftBuffer, 0, count)
                right.readFully(rightBuffer, 0, count)
                for (index in 0 until count) if (leftBuffer[index] != rightBuffer[index]) return@use position + index
                position += count
            }
            if (left.length() == right.length()) null else common
        }
    }

    private fun sameFile(a: File, b: File): Boolean = a.length() == b.length() && firstDifference(a, b) == null

    /**
     * Removes work left by a write that never reached its journal (the original was never
     * modified). Journaled work may hold the only intact copy of a file and is only removed by
     * [EmbeddedLyricsRecovery]; work another write in this process is still using is skipped.
     */
    private fun sweepAbandonedWork() {
        workRoot.listFiles()?.forEach { directory ->
            if (directory.isDirectory && !EmbeddedLyricsWriteJournal.exists(directory) && !isActive(directory)) {
                directory.deleteRecursively()
            }
        }
    }

    private fun notWritten(problem: JournaledCommitProblem, cause: Throwable? = null) = JournaledCommitResult.NotWritten(problem, cause)

    companion object {
        // Shared by every commit in this process, whichever operation, as they share the work root.
        private val active = HashSet<String>()

        private fun beginWork(directory: File) = synchronized(active) { active += directory.absolutePath }

        private fun endWork(directory: File) = synchronized(active) { active -= directory.absolutePath }

        private fun isActive(directory: File) = synchronized(active) { directory.absolutePath in active }

        private const val COPY_CHUNK_BYTES = 64 * 1024
        private const val SPACE_MARGIN_BYTES = 8L * 1024 * 1024
    }
}
