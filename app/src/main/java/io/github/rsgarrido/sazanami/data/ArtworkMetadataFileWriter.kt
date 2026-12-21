package io.github.rsgarrido.sazanami.data

import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagField
import org.jaudiotagger.tag.id3.AggregatedFrame
import java.io.File
import java.io.FileNotFoundException
import java.util.logging.Level
import java.util.logging.Logger

/** Why an artwork-changing metadata edit left the music file untouched. */
internal enum class ArtworkWriteRefusal(
    /**
     * Whether trying the same edit again later may succeed. Permanent refusals describe the file
     * or the edit itself and would be refused again exactly the same way.
     */
    val transient: Boolean
) {
    /** The front cover cannot be told apart from the file's other embedded pictures. */
    AMBIGUOUS_FRONT_COVER(false),

    /**
     * The container is not one whose audio can be proven unchanged by an artwork write
     * ([AudioContainerLayout]: MP3, FLAC and MP4/M4A); text-only editing is unaffected.
     */
    UNSUPPORTED_FORMAT(false),

    /**
     * The edited private copy did not hold exactly the intended change (text, front cover, every
     * other picture in order, all other metadata, and the audio). The same edit would fail again.
     */
    VERIFICATION_FAILED(false),

    /** A playback source holds the file (playing, paused or preloaded). */
    PLAYBACK_CONFLICT(true),

    /** The file changed while the edit was being prepared. */
    FILE_CHANGED(true),

    /** The file could not be opened for writing. */
    PERMISSION_DENIED(true),

    /** Private work space, a kept copy or the journal could not be prepared, or the edit itself failed. */
    WRITE_FAILED(true)
}

internal sealed class ArtworkWriteResult {
    /** The edit was verified in the private copy and then in the music file. */
    data object Written : ArtworkWriteResult()

    /** The music file was never modified. */
    data class NotWritten(val refusal: ArtworkWriteRefusal) : ArtworkWriteResult()

    /**
     * Writing the music file began but failed or did not verify; its original bytes were written
     * back and verified identical to the kept copy. Its modification time may have changed.
     */
    data object Restored : ArtworkWriteResult()

    /**
     * The music file could not be restored and may be damaged. The journal and kept copies remain
     * for recovery, and later edits of the file are refused until it is resolved.
     */
    data object RecoveryRequired : ArtworkWriteResult()
}

/**
 * Writes metadata edits that change embedded artwork through the shared journaled commit
 * ([JournaledFileCommit]), so the music file is modified only by copying bytes already verified
 * in a private copy, under the existing playback fence, durable journal and restoration. Text-only
 * edits keep the editor's direct write.
 *
 * The caller holds the file's metadata write lock and has refused a file with an unresolved
 * journal. Supported for MP3, FLAC and MP4/M4A, the containers whose audio and preserved
 * structures [AudioContainerLayout] can prove unchanged; any other artwork change is refused.
 *
 * Blocking; call off the main thread.
 */
internal class ArtworkMetadataFileWriter(
    workRoot: File,
    hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE,
    private val playback: PlaybackFileUsage = PlaybackFileUsage.shared
) {
    private val logger = Logger.getLogger(ArtworkMetadataFileWriter::class.java.name)
    private val commit = JournaledFileCommit(workRoot, hooks, playback)

    /**
     * Applies [textEdits] and [change] to [file]. [textEditsMatch] is the editor's own read-back
     * check of the text edits, asked of the private copy and again of the written music file.
     */
    fun write(
        file: File,
        identity: EmbeddedLyricsTargetIdentity,
        textEdits: Map<FieldKey, MetadataTextEdit>,
        change: FrontArtworkChange,
        textEditsMatch: (File) -> Boolean
    ): ArtworkWriteResult {
        val format = EmbeddedLyricsFileFormat.forExtension(file.extension)
            ?: return ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.UNSUPPORTED_FORMAT)
        val playbackKeys = PlaybackFileUsage.keys(identity.contentUri.ifBlank { null }, file)
        if (playback.isHeld(playbackKeys)) return ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.PLAYBACK_CONFLICT)
        val sizeBefore = file.length()
        val modifiedBefore = file.lastModified()
        var refusal: FrontArtworkRefusal? = null
        var expectation: FrontArtworkExpectation? = null

        val edit = object : JournaledCommitEdit {
            override fun editStagedCopy(staged: File): Boolean {
                val target = MetadataTagIO.openForWrite(staged)
                applyMetadataTextEdits(target.tag, textEdits)
                when (val applied = EmbeddedFrontArtworkEditor.apply(target.tag, change)) {
                    is FrontArtworkEditResult.Applied -> expectation = applied.expectation
                    is FrontArtworkEditResult.Refused -> {
                        refusal = applied.reason
                        return false
                    }
                }
                target.write()
                return true
            }

            override fun verifyStaged(original: File, staged: File): Boolean {
                val expected = expectation ?: return false
                return textEditsMatch(staged) &&
                    EmbeddedFrontArtworkEditor.verify(MetadataTagIO.readTag(staged), expected) &&
                    AudioContainerLayout.contentPreserved(original, staged, format) &&
                    unrelatedMetadataPreserved(original, staged, format, textEdits.keys)
            }

            override fun verifyCommitted(target: File): Boolean {
                val expected = expectation ?: return false
                return textEditsMatch(target) && EmbeddedFrontArtworkEditor.verify(readTagOrNull(target), expected)
            }
        }
        val guard = object : EmbeddedLyricsWriteGuard {
            // The editor's save is not cancellable once started.
            override fun isCurrent(): Boolean = true
            override fun beginCommit(): Boolean = true
        }
        val stillExpected = { file.isFile && file.length() == sizeBefore && file.lastModified() == modifiedBefore }
        return when (val result = commit.commit(file, identity, JournaledWriteOperation.ARTWORK, guard, stillExpected, edit)) {
            JournaledCommitResult.Written,
            // The verified edit left every byte as it was: the file already holds it.
            JournaledCommitResult.Unchanged -> ArtworkWriteResult.Written
            is JournaledCommitResult.Restored -> ArtworkWriteResult.Restored
            JournaledCommitResult.RecoveryFailed -> ArtworkWriteResult.RecoveryRequired
            is JournaledCommitResult.NotWritten -> ArtworkWriteResult.NotWritten(
                when (result.problem) {
                    JournaledCommitProblem.STAGING_REFUSED -> {
                        logger.log(Level.INFO, "Artwork change refused: $refusal")
                        ArtworkWriteRefusal.AMBIGUOUS_FRONT_COVER
                    }
                    JournaledCommitProblem.VERIFICATION_FAILED -> ArtworkWriteRefusal.VERIFICATION_FAILED
                    JournaledCommitProblem.PLAYBACK_CONFLICT -> ArtworkWriteRefusal.PLAYBACK_CONFLICT
                    JournaledCommitProblem.FILE_CHANGED -> ArtworkWriteRefusal.FILE_CHANGED
                    JournaledCommitProblem.OPEN_FAILED -> if (isAccessFailure(result.cause)) {
                        ArtworkWriteRefusal.PERMISSION_DENIED
                    } else {
                        ArtworkWriteRefusal.WRITE_FAILED
                    }
                    JournaledCommitProblem.READ_FAILED -> if (isAccessFailure(result.cause)) {
                        ArtworkWriteRefusal.PERMISSION_DENIED
                    } else {
                        ArtworkWriteRefusal.WRITE_FAILED
                    }
                    // Never cancelled ([guard]); listed so every problem is mapped.
                    JournaledCommitProblem.CANCELLED,
                    JournaledCommitProblem.WORK_FAILED,
                    JournaledCommitProblem.STAGING_FAILED -> ArtworkWriteRefusal.WRITE_FAILED
                }
            )
        }
    }

    private fun isAccessFailure(cause: Throwable?): Boolean =
        cause is SecurityException || cause is FileNotFoundException || cause is java.nio.file.AccessDeniedException ||
            cause?.cause is SecurityException

    private fun readTagOrNull(file: File): Tag? = try {
        MetadataTagIO.readTag(file)
    } catch (_: Exception) {
        null
    } catch (_: LinkageError) {
        null
    }

    internal companion object {
        /**
         * Every metadata item but the edited fields and the pictures is unchanged: the same
         * comparison the lyrics writer makes, with the fields the edited keys are stored in (in
         * either file) and the picture fields left out. Fields are excluded by their identifier,
         * as the text editor replaces every field a key is stored in.
         */
        fun unrelatedMetadataPreserved(
            original: File,
            staged: File,
            format: EmbeddedLyricsFileFormat,
            editedKeys: Set<FieldKey>
        ): Boolean {
            val touched = editedFieldIds(MetadataTagIO.readTag(original), editedKeys) +
                editedFieldIds(MetadataTagIO.readTag(staged), editedKeys)
            val exclusion: (Tag) -> (TagField) -> Boolean = { _ -> { field -> field.id in touched || isPictureField(field) } }
            return EmbeddedLyricsFields.metadataFingerprint(original, format, pictures = false, exclusion) ==
                EmbeddedLyricsFields.metadataFingerprint(staged, format, pictures = false, exclusion)
        }

        private fun editedFieldIds(tag: Tag?, keys: Set<FieldKey>): Set<String> {
            if (tag == null) return emptySet()
            val ids = HashSet<String>()
            keys.forEach { key ->
                val fields = try {
                    tag.getFields(key)
                } catch (_: Exception) {
                    emptyList()
                }
                fields.forEach { field ->
                    if (field is AggregatedFrame) field.frames.forEach { ids += it.id } else ids += field.id
                }
            }
            return ids
        }

        /** ID3 picture frames and MP4 covers; FLAC picture blocks are not fields. */
        private fun isPictureField(field: TagField): Boolean = field.id == "APIC" || field.id == "PIC" || field.id == "covr"
    }
}
