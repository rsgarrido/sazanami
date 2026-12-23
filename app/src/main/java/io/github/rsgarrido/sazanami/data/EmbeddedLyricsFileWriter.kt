package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.lyrics.FileEmbeddedLyricsReader
import io.github.rsgarrido.sazanami.lyrics.LyricsMetadataPreflight
import io.github.rsgarrido.sazanami.lyrics.LyricsSourceIssue
import io.github.rsgarrido.sazanami.lyrics.lyricsIdentity
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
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
    /** Opening the original for writing; throwing is what a refused open does. */
    fun beforeOpen(original: File) {}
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
 * lyrics-only change made as the metadata editors make theirs: in the stored ID3 tag of an MP3
 * file ([Id3FileWriter]), the stored comments of a FLAC file ([FlacFileWriter]) or the stored items of
 * an MP4 file ([Mp4FileWriter]). The original file is only modified by copying already-verified bytes:
 *
 * 1. Under the file's metadata write lock, the file is inspected again and must match the
 *    confirmed [EmbeddedLyricsFileRevision]; a file with an unresolved interrupted write, or with
 *    a picture the tag reader skipped ([EmbeddedPictureSafeguard]), is refused.
 * 2. One read of the original produces two private copies and its digest: the recovery copy
 *    (synced) and a working copy that is edited, so temporary files are private too.
 * 3. The edited copy is verified: the lyrics field reads back exactly through the existing
 *    embedded lyrics reader, every other metadata item and the artwork are unchanged
 *    ([EmbeddedLyricsFields.fingerprint]; also byte for byte, [Id3Preservation],
 *    [VorbisPreservation] and [Mp4Preservation]), and the audio and preserved container structures are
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
 * Steps 2 and 4 to 6 are the shared [JournaledFileCommit]; this class supplies the lyrics edit and
 * its verification, and records its journals as [JournaledWriteOperation.LYRICS].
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
    private val commit = JournaledFileCommit(workRoot, hooks, playback)

    fun inspect(file: File, synchronized: Boolean): EmbeddedLyricsInspection {
        val format = EmbeddedLyricsFileFormat.forExtension(file.extension)
            ?: return notWritable(EmbeddedLyricsWriteProblem.UNSUPPORTED_FORMAT)
        if (!file.isFile) return notWritable(EmbeddedLyricsWriteProblem.FILE_UNAVAILABLE)
        if (recovery.isPending(file)) return notWritable(EmbeddedLyricsWriteProblem.RECOVERY_PENDING)
        if (!file.canRead()) return notWritable(EmbeddedLyricsWriteProblem.PERMISSION_DENIED)
        if (DetectedAudioContainer.conflictWith(file, format.container) != null) return notWritable(EmbeddedLyricsWriteProblem.EXTENSION_MISMATCH)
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
                    // The staged copy would verify: what the tag reader skips is missing from both sides.
                    if (EmbeddedPictureSafeguard.hasUnreadPictures(tag, file, format.container)) {
                        return notWritable(EmbeddedLyricsWriteProblem.UNREADABLE_PICTURE)
                    }
                    // These fail for a tag that cannot be followed, as writing it would.
                    AudioContainerLayout.requireFollowable(file, format.container)
                    if (format == EmbeddedLyricsFileFormat.MP3) Id3FileWriter.requireMp3Editable(file)
                    if (format == EmbeddedLyricsFileFormat.MP4) Mp4FileWriter.requireEditable(file)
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
        val playbackKeys = PlaybackFileUsage.keys(identity.contentUri.ifBlank { null }, file)
        try {
            if (playback.isHeld(playbackKeys)) return notWritten(EmbeddedLyricsWriteProblem.PLAYBACK_CONFLICT)
            val inspection = inspect(file, synchronized)
            if (inspection is EmbeddedLyricsInspection.NotWritable) return notWritten(inspection.problem)
            inspection as EmbeddedLyricsInspection.Writable
            if (inspection.revision != expected) return notWritten(EmbeddedLyricsWriteProblem.FILE_CHANGED)
            if (inspection.existingText == text) return EmbeddedLyricsWriteResult.Written(changed = false, replacedExisting = false)
            if (!guard.isCurrent()) return notWritten(EmbeddedLyricsWriteProblem.CANCELLED)

            val extension = file.extension.lowercase(java.util.Locale.ROOT)
            val edit = object : JournaledCommitEdit {
                override fun editStagedCopy(staged: File): Boolean {
                    when (val field = inspection.field) {
                        is EmbeddedLyricsField.Id3Uslt -> {
                            val change = EmbeddedLyricsFields.id3Change(MetadataTagIO.readTag(staged, extension), field, text)
                            Id3FileWriter.writeMp3(staged, Id3TagEdit(lyrics = change))
                        }
                        is EmbeddedLyricsField.VorbisComment ->
                            FlacFileWriter.write(staged, VorbisCommentEdit(lyrics = VorbisLyricsChange(field.key, field.replacesExisting, text)))
                        is EmbeddedLyricsField.Mp4Lyrics ->
                            Mp4FileWriter.write(staged, Mp4ItemEdit(lyrics = Mp4LyricsChange(field.replacesExisting, text)))
                    }
                    return true
                }

                override fun verifyStaged(original: File, staged: File): Boolean = verifiedEdit(original, staged, inspection, text)

                override fun verifyCommitted(target: File): Boolean =
                    EmbeddedLyricsFields.textOf(readTagOrNull(target, extension), inspection.field) == text
            }
            return when (val result = commit.commit(file, identity, JournaledWriteOperation.LYRICS, guard, { unchanged(file, expected) }, edit)) {
                JournaledCommitResult.Unchanged -> EmbeddedLyricsWriteResult.Written(changed = false, replacedExisting = false)
                JournaledCommitResult.Written -> EmbeddedLyricsWriteResult.Written(changed = true, replacedExisting = inspection.field.replacesExisting)
                is JournaledCommitResult.Restored -> EmbeddedLyricsWriteResult.Restored(result.verificationFailed)
                JournaledCommitResult.RecoveryFailed -> EmbeddedLyricsWriteResult.RecoveryFailed
                is JournaledCommitResult.NotWritten -> notWritten(problemOf(result))
            }
        } catch (failure: Exception) {
            logger.log(Level.WARNING, "Embedded lyrics write failed", failure)
            // Before the commit, the original was never opened for writing.
            return notWritten(EmbeddedLyricsWriteProblem.WRITE_FAILED)
        } finally {
            lease.close()
        }
    }

    /** The lyrics problem for a commit that left the original untouched, as before the commit was shared. */
    private fun problemOf(result: JournaledCommitResult.NotWritten): EmbeddedLyricsWriteProblem = when (result.problem) {
        JournaledCommitProblem.READ_FAILED -> result.cause?.let(::readProblem) ?: EmbeddedLyricsWriteProblem.UNREADABLE_METADATA
        JournaledCommitProblem.OPEN_FAILED -> result.cause?.let(::writeProblem) ?: EmbeddedLyricsWriteProblem.WRITE_FAILED
        JournaledCommitProblem.FILE_CHANGED -> EmbeddedLyricsWriteProblem.FILE_CHANGED
        JournaledCommitProblem.CANCELLED -> EmbeddedLyricsWriteProblem.CANCELLED
        JournaledCommitProblem.PLAYBACK_CONFLICT -> EmbeddedLyricsWriteProblem.PLAYBACK_CONFLICT
        JournaledCommitProblem.VERIFICATION_FAILED -> EmbeddedLyricsWriteProblem.VERIFICATION_FAILED
        JournaledCommitProblem.STAGING_FAILED -> when (result.cause) {
            // Permanent, as they are about the file's tag or the text.
            is AudioContainerMismatchException -> EmbeddedLyricsWriteProblem.UNSUPPORTED_FORMAT
            is MetadataValueNotStorableException -> EmbeddedLyricsWriteProblem.VERIFICATION_FAILED
            else -> EmbeddedLyricsWriteProblem.WRITE_FAILED
        }
        JournaledCommitProblem.WORK_FAILED,
        JournaledCommitProblem.STAGING_REFUSED -> EmbeddedLyricsWriteProblem.WRITE_FAILED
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
        val kind = inspection.format.container
        val promoted = Id3Preservation.promotedIds(original, kind)
        // The reader skips blank fields, so replacing a blank field adds a candidate.
        val replacesVisible = inspection.field.replacesExisting && !inspection.existingText.isNullOrBlank()
        val expectedCount = before.candidates.size + if (replacesVisible) 0 else 1
        after.issues.none { it.kind in failed } &&
            EmbeddedLyricsFields.textOf(tag, inspection.field) == text &&
            // Read back exactly through the existing reader, and the only field that changed.
            after.candidates.any { it.text == text } &&
            after.candidates.size == expectedCount &&
            EmbeddedLyricsFields.fingerprint(original, inspection.format, inspection.field) ==
            EmbeddedLyricsFields.fingerprint(staged, inspection.format, inspection.field, promoted) &&
            (!kind.holdsId3 ||
                Id3Preservation.preserved(original, staged, kind, lyrics = true) &&
                UneditedMetadataCheck.shownValuesPreserved(original, staged)) &&
            (!kind.holdsVorbisComments || VorbisPreservation.preserved(original, staged, kind, lyrics = true)) &&
            (kind != AudioContainerKind.MP4 || Mp4Preservation.preserved(original, staged, lyrics = true)) &&
            AudioContainerLayout.contentPreserved(original, staged, inspection.format)
    } catch (failure: Exception) {
        logger.log(Level.WARNING, "Embedded lyrics verification failed", failure)
        false
    } catch (_: LinkageError) {
        false
    }

    private fun unchanged(file: File, expected: EmbeddedLyricsFileRevision): Boolean =
        file.isFile && file.length() == expected.sizeBytes && file.lastModified() == expected.modifiedMillis

    private fun readTagOrNull(file: File, extension: String) = try {
        MetadataTagIO.readTag(file, extension)
    } catch (_: Exception) {
        null
    } catch (_: LinkageError) {
        null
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
        private const val REVISION_KEY = "embedded-lyrics-write"
    }
}
