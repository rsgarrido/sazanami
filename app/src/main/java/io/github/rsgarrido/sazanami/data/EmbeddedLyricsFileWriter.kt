package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.lyrics.FileEmbeddedLyricsReader
import io.github.rsgarrido.sazanami.lyrics.LyricsMetadataPreflight
import io.github.rsgarrido.sazanami.lyrics.LyricsSourceIssue
import io.github.rsgarrido.sazanami.lyrics.lyricsIdentity
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger

/**
 * What a confirmation is bound to: the file's size and modification time, and a digest of every
 * embedded lyrics field it holds. A tag edit, a replaced file or changed lyrics all differ.
 */
data class EmbeddedLyricsFileRevision(val sizeBytes: Long, val modifiedMillis: Long, val lyricsDigest: String)

internal sealed class EmbeddedLyricsInspection {
    class Writable(
        val format: EmbeddedLyricsFileFormat,
        val field: EmbeddedLyricsField,
        /** The text of the field that would be replaced; null when a field would be created. */
        val existingText: String?,
        val revision: EmbeddedLyricsFileRevision
    ) : EmbeddedLyricsInspection()

    class NotWritable(val problem: EmbeddedLyricsWriteProblem) : EmbeddedLyricsInspection()
}

internal sealed class EmbeddedLyricsWriteResult {
    /** Verified in the original file. [changed] is false when the file already held the text. */
    class Written(val changed: Boolean, val replacedExisting: Boolean) : EmbeddedLyricsWriteResult()

    /** The original file was not modified. */
    class NotWritten(val problem: EmbeddedLyricsWriteProblem) : EmbeddedLyricsWriteResult()

    /**
     * Writing the original began but failed, or its result did not verify ([verificationFailed]);
     * the original bytes were written back and verified identical to the pre-write copy.
     */
    class Restored(val verificationFailed: Boolean) : EmbeddedLyricsWriteResult()

    /**
     * The original could not be restored and may be damaged. The journal, the pre-write copy and
     * the verified new file were kept for [EmbeddedLyricsRecovery].
     */
    data object RecoveryFailed : EmbeddedLyricsWriteResult()
}

/** Decides, from the caller's side, whether the write may still happen. */
internal interface EmbeddedLyricsWriteGuard {
    /** Checked between preparation steps; false stops before the original is modified. */
    fun isCurrent(): Boolean

    /**
     * The commit boundary, called once, immediately before the original is modified. Returning
     * true makes the write no longer cancellable: it then ends written, restored or failed.
     */
    fun beginCommit(): Boolean
}

/** Fault injection points for tests; production uses [NONE]. */
internal interface EmbeddedLyricsWriteHooks {
    fun afterStagedWrite(staged: File) {}
    /** After the staged copy verified, before the original is compared with the kept copy. */
    fun beforePreCommitCheck(original: File) {}
    /** After the journal is durable, before the original is opened for writing. */
    fun afterJournal(original: File) {}
    fun afterFirstCommitChunk(original: File) {}
    fun afterCommit(original: File) {}
    fun beforeRestore(original: File) {}
    /** Before the original is truncated, which happens only when it is longer than the copy written into it. */
    fun beforeTruncate(original: File) {}
    /** Before the original is synced, after a commit or a restoration wrote it. */
    fun beforeSync(original: File) {}
    /** Before the journal is rewritten in [state]. */
    fun beforeRecording(original: File, state: EmbeddedLyricsCommitState) {}

    companion object {
        val NONE = object : EmbeddedLyricsWriteHooks {}
    }
}

/**
 * Writes one validated lyrics document into an audio file's existing lyrics field, as a
 * lyrics-only change made with the existing tag writer ([MetadataTagIO]), never by a second
 * metadata writer. The original file is only modified by copying already-verified bytes:
 *
 * 1. Under the file's metadata write lock, the file is inspected again and must match the
 *    confirmed [EmbeddedLyricsFileRevision]; a file with an unresolved interrupted write is refused.
 * 2. One read of the original produces two private copies and its digest: the recovery copy
 *    (synced) and a working copy the existing tag writer edits, so its temporary files are
 *    private too.
 * 3. The edited copy is verified: the lyrics field reads back exactly through the existing
 *    embedded lyrics reader, every other metadata item and the artwork are unchanged
 *    ([EmbeddedLyricsFields.fingerprint]), and the audio and preserved container structures are
 *    byte-identical ([AudioContainerLayout]).
 * 4. Immediately before the commit boundary the original is read again and must have the same
 *    digest as the recovery copy (cancellable while reading). The write proceeds only if no
 *    playback source holds the file, under a [PlaybackFileUsage] fence that makes any source
 *    acquired meanwhile wait until the write, verification and any restoration are complete.
 *    Then a journal naming the target, both digests and the kept copies is written durably
 *    ([EmbeddedLyricsWriteJournal]). Before the first byte of the original is written (by the
 *    commit or a restoration), the journal records that its content is not yet known to be on
 *    storage ([EmbeddedLyricsCommitState]); if that cannot be recorded, nothing is written.
 * 5. Only the byte range that differs is written into the original, which is then compared byte
 *    for byte with the verified copy and read back again; the journal is then removed.
 * 6. If writing or that final check fails, the recovery copy is written back and compared; only
 *    if that fails too is the result [EmbeddedLyricsWriteResult.RecoveryFailed]. If the process
 *    dies after step 4, the journal survives: [EmbeddedLyricsRecovery] resolves it later. Nothing
 *    is ever placed in the music library.
 *
 * The original is truncated only when it must become shorter. Shared storage may refuse that for
 * a file another app owns; such a write is then restored (no truncation is needed to restore a
 * file that never got shorter), while undoing a write that made the file longer stays
 * [EmbeddedLyricsWriteResult.RecoveryFailed], with its journal and copies kept for recovery.
 *
 * The original is modified in place rather than replaced: replacing a shared-storage file gives
 * it a new MediaStore row (identity, ownership and grants), which the library and playlists rely on.
 *
 * Blocking; call off the main thread.
 */
internal class EmbeddedLyricsFileWriter(
    private val workRoot: File,
    private val locks: MetadataFileWriteLocks = MetadataFileWriteLocks.shared,
    private val reader: FileEmbeddedLyricsReader = FileEmbeddedLyricsReader(),
    private val hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE,
    private val playback: PlaybackFileUsage = PlaybackFileUsage.shared
) {
    private val logger = Logger.getLogger(EmbeddedLyricsFileWriter::class.java.name)
    private val recovery = EmbeddedLyricsRecovery(workRoot, locks, playback = playback)

    fun inspect(file: File, synchronized: Boolean): EmbeddedLyricsInspection {
        val format = EmbeddedLyricsFileFormat.forExtension(file.extension)
            ?: return notWritable(EmbeddedLyricsWriteProblem.UNSUPPORTED_FORMAT)
        if (!file.isFile) return notWritable(EmbeddedLyricsWriteProblem.FILE_UNAVAILABLE)
        if (recovery.isPending(file)) return notWritable(EmbeddedLyricsWriteProblem.RECOVERY_PENDING)
        if (!file.canRead()) return notWritable(EmbeddedLyricsWriteProblem.PERMISSION_DENIED)
        val extension = file.extension.lowercase(java.util.Locale.ROOT)
        val sizeBefore = file.length()
        val modifiedBefore = file.lastModified()
        return try {
            LyricsMetadataPreflight.check(file, extension, checkCancelled = {})
            AudioContainerLayout.read(file, format)
            val tag = MetadataTagIO.readTag(file, extension)
            when (val plan = EmbeddedLyricsFields.plan(tag, format, synchronized)) {
                is EmbeddedLyricsFieldPlan.Rejected -> notWritable(plan.problem)
                is EmbeddedLyricsFieldPlan.Ready -> {
                    val lyrics = reader.extract(tag, REVISION_KEY)
                    if (lyrics.issues.any { it.kind == LyricsSourceIssue.Kind.METADATA_FAILURE || it.kind == LyricsSourceIssue.Kind.INVALID_LYRICS }) {
                        return notWritable(EmbeddedLyricsWriteProblem.UNREADABLE_METADATA)
                    }
                    val digest = lyricsIdentity(*lyrics.candidates.flatMap { listOf(it.source.stableId, it.text) }.toTypedArray(),
                        lyrics.issues.joinToString(",") { it.kind.name })
                    // A change while reading means the revision describes neither state.
                    if (file.length() != sizeBefore || file.lastModified() != modifiedBefore) {
                        return notWritable(EmbeddedLyricsWriteProblem.FILE_CHANGED)
                    }
                    EmbeddedLyricsInspection.Writable(format, plan.field, plan.existingText,
                        EmbeddedLyricsFileRevision(sizeBefore, modifiedBefore, digest))
                }
            }
        } catch (_: AudioContainerMismatchException) {
            notWritable(EmbeddedLyricsWriteProblem.UNSUPPORTED_FORMAT)
        } catch (failure: Exception) {
            notWritable(readProblem(failure))
        } catch (_: LinkageError) {
            notWritable(EmbeddedLyricsWriteProblem.UNREADABLE_METADATA)
        }
    }

    /**
     * Writes [text] into [file] if it still matches [expected]. [identity] is recorded in the
     * journal so an interrupted commit's target can be verified again before any restoration.
     */
    fun write(
        file: File,
        text: String,
        synchronized: Boolean,
        expected: EmbeddedLyricsFileRevision,
        guard: EmbeddedLyricsWriteGuard,
        identity: EmbeddedLyricsTargetIdentity = EmbeddedLyricsTargetIdentity.UNKNOWN
    ): EmbeddedLyricsWriteResult {
        val lease = locks.tryAcquire(file) ?: return notWritten(EmbeddedLyricsWriteProblem.WRITE_IN_PROGRESS)
        var work: File? = null
        var keepWork = false
        var fence: PlaybackFileUsage.Fence? = null
        val playbackKeys = PlaybackFileUsage.keys(identity.contentUri.ifBlank { null }, file)
        try {
            if (playback.isHeld(playbackKeys)) return notWritten(EmbeddedLyricsWriteProblem.PLAYBACK_CONFLICT)
            val inspection = inspect(file, synchronized)
            if (inspection is EmbeddedLyricsInspection.NotWritable) return notWritten(inspection.problem)
            inspection as EmbeddedLyricsInspection.Writable
            if (inspection.revision != expected) return notWritten(EmbeddedLyricsWriteProblem.FILE_CHANGED)
            if (inspection.existingText == text) return EmbeddedLyricsWriteResult.Written(changed = false, replacedExisting = false)
            if (!guard.isCurrent()) return notWritten(EmbeddedLyricsWriteProblem.CANCELLED)

            val directory = File(workRoot, UUID.randomUUID().toString())
            beginWork(directory)
            work = directory
            sweepAbandonedWork()
            val stagedDirectory = File(directory, "staged")
            if (!stagedDirectory.mkdirs()) return notWritten(EmbeddedLyricsWriteProblem.WRITE_FAILED)
            // Two private copies (recovery and working) plus the tag writer's own temporary file.
            if (directory.usableSpace < file.length() * 3 + SPACE_MARGIN_BYTES) return notWritten(EmbeddedLyricsWriteProblem.WRITE_FAILED)

            val extension = file.extension.lowercase(java.util.Locale.ROOT)
            val backup = File(directory, "${EmbeddedLyricsWriteJournal.BACKUP_NAME}.$extension")
            val staged = File(stagedDirectory, "staged.$extension")
            val originalSha256 = try {
                copyTwice(file, backup, staged)
            } catch (failure: Exception) {
                return notWritten(readProblem(failure))
            }
            if (!unchanged(file, expected)) return notWritten(EmbeddedLyricsWriteProblem.FILE_CHANGED)

            try {
                val target = MetadataTagIO.openForWrite(staged)
                EmbeddedLyricsFields.apply(target.tag, inspection.field, text)
                target.write()
            } catch (failure: Exception) {
                logger.log(Level.WARNING, "Could not prepare embedded lyrics", failure)
                return notWritten(EmbeddedLyricsWriteProblem.WRITE_FAILED)
            } catch (failure: LinkageError) {
                logger.log(Level.WARNING, "Could not prepare embedded lyrics", failure)
                return notWritten(EmbeddedLyricsWriteProblem.WRITE_FAILED)
            }
            hooks.afterStagedWrite(staged)
            if (!verifiedEdit(backup, staged, inspection, text)) return notWritten(EmbeddedLyricsWriteProblem.VERIFICATION_FAILED)
            if (!guard.isCurrent()) return notWritten(EmbeddedLyricsWriteProblem.CANCELLED)

            val firstDifference = firstDifference(backup, staged)
                ?: return EmbeddedLyricsWriteResult.Written(changed = false, replacedExisting = false)
            // Kept beside the recovery copy, so an interrupted commit can be told apart from a later change.
            val written = File(directory, "${EmbeddedLyricsWriteJournal.WRITTEN_NAME}.$extension")
            if (!staged.renameTo(written)) return notWritten(EmbeddedLyricsWriteProblem.WRITE_FAILED)
            EmbeddedLyricsFileDigests.sync(written)
            val writtenSha256 = EmbeddedLyricsFileDigests.sha256(written)!!

            // The last check before the boundary: the original is still exactly the recovery copy.
            hooks.beforePreCommitCheck(file)
            if (!unchanged(file, expected)) return notWritten(EmbeddedLyricsWriteProblem.FILE_CHANGED)
            val current = try {
                EmbeddedLyricsFileDigests.sha256(file, guard::isCurrent) ?: return notWritten(EmbeddedLyricsWriteProblem.CANCELLED)
            } catch (failure: Exception) {
                return notWritten(readProblem(failure))
            }
            if (current != originalSha256) return notWritten(EmbeddedLyricsWriteProblem.FILE_CHANGED)
            // Only if no playback source holds the file; one acquired from here on waits before reading.
            fence = playback.tryFence(playbackKeys) ?: return notWritten(EmbeddedLyricsWriteProblem.PLAYBACK_CONFLICT)
            if (!guard.beginCommit()) return notWritten(EmbeddedLyricsWriteProblem.CANCELLED)

            // Past the commit boundary. The journal is durable before the first byte is written.
            var journal = EmbeddedLyricsWriteJournal(file.absolutePath, identity, backup.length(), originalSha256,
                written.length(), writtenSha256, System.currentTimeMillis(), EmbeddedLyricsCommitState.PREPARED)
            try {
                journal.write(directory)
            } catch (failure: Exception) {
                logger.log(Level.WARNING, "Could not record the write", failure)
                return notWritten(EmbeddedLyricsWriteProblem.WRITE_FAILED)
            }
            keepWork = true
            hooks.afterJournal(file)
            val opened = try {
                RandomAccessFile(file, "rw")
            } catch (failure: Exception) {
                // Opening for writing changes nothing; the original is untouched.
                keepWork = false
                return notWritten(writeProblem(failure))
            }
            // From here the original may differ from both copies and is not known to be on storage
            // until it is synced. That is recorded first; if it cannot be, nothing is written.
            journal = record(journal, directory, file, EmbeddedLyricsCommitState.UNVERIFIED) ?: run {
                opened.close()
                keepWork = false
                return notWritten(EmbeddedLyricsWriteProblem.WRITE_FAILED)
            }
            val committed = try {
                opened.use { output -> copyRange(written, output, file, firstDifference) { hooks.afterFirstCommitChunk(file) } }
                true
            } catch (failure: Exception) {
                logger.log(Level.WARNING, "Could not write embedded lyrics", failure)
                false
            }
            // The complete new file is synced: a later recovery may trust a target that matches it.
            // If this cannot be recorded, the journal stays unverified, which only asks more of recovery.
            if (committed) journal = record(journal, directory, file, EmbeddedLyricsCommitState.SYNCED) ?: journal
            val verified = committed && try {
                hooks.afterCommit(file)
                sameFile(file, written) && EmbeddedLyricsFields.textOf(readTagOrNull(file, extension), inspection.field) == text
            } catch (failure: Exception) {
                logger.log(Level.WARNING, "Could not verify embedded lyrics", failure)
                false
            }
            if (verified) {
                keepWork = false
                return EmbeddedLyricsWriteResult.Written(changed = true, replacedExisting = inspection.field.replacesExisting)
            }
            // Restoring writes again: recorded first, or not attempted (the journal and copies stay).
            if (journal.state != EmbeddedLyricsCommitState.UNVERIFIED &&
                record(journal, directory, file, EmbeddedLyricsCommitState.UNVERIFIED) == null
            ) {
                return EmbeddedLyricsWriteResult.RecoveryFailed
            }
            val restored = restore(file, backup)
            keepWork = !restored
            return if (restored) EmbeddedLyricsWriteResult.Restored(verificationFailed = committed) else EmbeddedLyricsWriteResult.RecoveryFailed
        } catch (failure: Exception) {
            logger.log(Level.WARNING, "Embedded lyrics write failed", failure)
            // Before the journal, the original was never opened for writing.
            return if (keepWork) EmbeddedLyricsWriteResult.RecoveryFailed else notWritten(EmbeddedLyricsWriteProblem.WRITE_FAILED)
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
            lease.close()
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

    /** The staged edit changed exactly the designated lyrics field and nothing else. */
    private fun verifiedEdit(original: File, staged: File, inspection: EmbeddedLyricsInspection.Writable, text: String): Boolean = try {
        val extension = staged.extension
        LyricsMetadataPreflight.check(staged, extension, checkCancelled = {})
        val before = reader.read(original, REVISION_KEY, extension)
        val after = reader.read(staged, REVISION_KEY, extension)
        val failed = setOf(LyricsSourceIssue.Kind.READ_FAILURE, LyricsSourceIssue.Kind.METADATA_FAILURE,
            LyricsSourceIssue.Kind.INVALID_LYRICS, LyricsSourceIssue.Kind.INPUT_LIMIT, LyricsSourceIssue.Kind.PERMISSION_DENIED)
        val tag = MetadataTagIO.readTag(staged, extension)
        // The reader skips blank fields, so replacing a blank field adds a candidate.
        val replacesVisible = inspection.field.replacesExisting && !inspection.existingText.isNullOrBlank()
        val expectedCount = before.candidates.size + if (replacesVisible) 0 else 1
        after.issues.none { it.kind in failed } &&
            EmbeddedLyricsFields.textOf(tag, inspection.field) == text &&
            // Read back exactly through the existing reader, and the only field that changed.
            after.candidates.any { it.text == text } &&
            after.candidates.size == expectedCount &&
            EmbeddedLyricsFields.fingerprint(original, inspection.format, inspection.field) ==
            EmbeddedLyricsFields.fingerprint(staged, inspection.format, inspection.field) &&
            AudioContainerLayout.contentPreserved(original, staged, inspection.format)
    } catch (failure: Exception) {
        logger.log(Level.WARNING, "Embedded lyrics verification failed", failure)
        false
    } catch (_: LinkageError) {
        false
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

    private fun unchanged(file: File, expected: EmbeddedLyricsFileRevision): Boolean =
        file.isFile && file.length() == expected.sizeBytes && file.lastModified() == expected.modifiedMillis

    private fun readTagOrNull(file: File, extension: String) = try {
        MetadataTagIO.readTag(file, extension)
    } catch (_: Exception) {
        null
    } catch (_: LinkageError) {
        null
    }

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

    private fun readProblem(failure: Throwable): EmbeddedLyricsWriteProblem = when (failure) {
        is SecurityException, is java.nio.file.AccessDeniedException,
        is org.jaudiotagger.audio.exceptions.NoReadPermissionsException -> EmbeddedLyricsWriteProblem.PERMISSION_DENIED
        is FileNotFoundException -> EmbeddedLyricsWriteProblem.FILE_UNAVAILABLE
        else -> EmbeddedLyricsWriteProblem.UNREADABLE_METADATA
    }

    private fun writeProblem(failure: Throwable): EmbeddedLyricsWriteProblem = when (failure) {
        // The file was readable moments ago, so a refusal to open it for writing is about access.
        is SecurityException, is FileNotFoundException, is java.nio.file.AccessDeniedException -> EmbeddedLyricsWriteProblem.PERMISSION_DENIED
        is IOException -> EmbeddedLyricsWriteProblem.WRITE_FAILED
        else -> EmbeddedLyricsWriteProblem.WRITE_FAILED
    }

    private fun notWritable(problem: EmbeddedLyricsWriteProblem) = EmbeddedLyricsInspection.NotWritable(problem)

    private fun notWritten(problem: EmbeddedLyricsWriteProblem) = EmbeddedLyricsWriteResult.NotWritten(problem)

    companion object {
        private val active = HashSet<String>()

        private fun beginWork(directory: File) = synchronized(active) { active += directory.absolutePath }

        private fun endWork(directory: File) = synchronized(active) { active -= directory.absolutePath }

        private fun isActive(directory: File) = synchronized(active) { directory.absolutePath in active }

        private const val REVISION_KEY = "embedded-lyrics-write"
        private const val COPY_CHUNK_BYTES = 64 * 1024
        private const val SPACE_MARGIN_BYTES = 8L * 1024 * 1024
    }
}
