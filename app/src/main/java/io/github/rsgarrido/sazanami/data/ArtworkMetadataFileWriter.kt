package io.github.rsgarrido.sazanami.data

import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagField
import org.jaudiotagger.tag.id3.AggregatedFrame
import org.jaudiotagger.tag.wav.WavTag
import org.jaudiotagger.audio.wav.chunk.WavInfoIdentifier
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
     * An embedded picture, or a part of the tag that could hold one, cannot be read
     * ([EmbeddedPictureSafeguard]), so writing the tag could lose it.
     */
    UNREADABLE_PICTURE(false),

    /** A back cover was to be added, and the file has no usable front cover. Never for other edits. */
    NO_FRONT_COVER(false),

    /**
     * The container, or this file's layout of it, is not one whose audio can be proven unchanged
     * by an artwork write ([AudioContainerLayout]); text-only editing is unaffected.
     */
    UNSUPPORTED_FORMAT(false),

    /**
     * The edited private copy did not hold exactly the intended change (text, cover, every
     * other picture in order, all other metadata, and the audio). The same edit would fail again.
     */
    VERIFICATION_FAILED(false),

    /** A playback source holds the file (playing, paused or preloaded). */
    PLAYBACK_CONFLICT(true),

    /** The file changed while the edit was being prepared. */
    FILE_CHANGED(true),

    /** The file could not be opened for writing. */
    PERMISSION_DENIED(true),

    /** The caller's guard ended the write before it began. The metadata editors' saves have none. */
    CANCELLED(true),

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
 * journal. Supported for the containers whose audio and preserved structures
 * [AudioContainerLayout] can prove unchanged ([AudioContainerKind]: MP3, FLAC, MP4/M4A, WAV,
 * AIFF and Ogg Vorbis); any other artwork change is refused. WAV, AIFF and Ogg files are
 * inspected before any copy is made, so a layout the check cannot follow (or a WAV list the
 * tag writer would drop) is refused as unsupported. A file with pictures the tag reader skipped is
 * refused before its private copy is edited ([EmbeddedPictureSafeguard]).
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
    ): ArtworkWriteResult = commitChange(
        file, identity, textEdits, FrontPictureEdit(change), AudioFileRevision(file.length(), file.lastModified()),
        NotCancellable, textEditsMatch
    )

    /**
     * Applies [change] alone to [file], if it is still the [reviewed] one. [guard] may end the
     * write until its commit boundary; from there it is always settled (written, or restored, or
     * kept for recovery).
     */
    fun writeReviewed(
        file: File,
        identity: EmbeddedLyricsTargetIdentity,
        change: FrontArtworkChange,
        reviewed: AudioFileRevision,
        guard: EmbeddedLyricsWriteGuard
    ): ArtworkWriteResult = commitChange(file, identity, emptyMap(), FrontPictureEdit(change), reviewed, guard) { true }

    /**
     * [writeReviewed] for making [artwork] the typed back cover of [file] beside its front cover
     * ([EmbeddedBackArtworkEditor]): MP3 and FLAC only, and the front cover must be usable.
     */
    fun writeReviewedBack(
        file: File,
        identity: EmbeddedLyricsTargetIdentity,
        artwork: FrontArtworkImageData,
        reviewed: AudioFileRevision,
        guard: EmbeddedLyricsWriteGuard
    ): ArtworkWriteResult {
        if (!supportsBackCover(file.extension)) return ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.UNSUPPORTED_FORMAT)
        return commitChange(file, identity, emptyMap(), BackPictureEdit(artwork), reviewed, guard) { true }
    }

    /** The picture part of an edit: applied to the private copy's tag, then checked in what was written. */
    private abstract class PictureEdit {
        /** Why [apply] declined. */
        var refusal: FrontArtworkRefusal? = null
            protected set

        /** Changes [tag] in memory; false leaves it untouched. */
        abstract fun apply(tag: Tag): Boolean

        /** Whether the written [tag] holds exactly the pictures [apply] intended. */
        abstract fun verify(tag: Tag?): Boolean
    }

    private class FrontPictureEdit(private val change: FrontArtworkChange) : PictureEdit() {
        private var expectation: FrontArtworkExpectation? = null

        override fun apply(tag: Tag): Boolean =
            when (val applied = EmbeddedFrontArtworkEditor.apply(tag, change)) {
                is FrontArtworkEditResult.Applied -> {
                    expectation = applied.expectation
                    true
                }
                is FrontArtworkEditResult.Refused -> {
                    refusal = applied.reason
                    false
                }
            }

        override fun verify(tag: Tag?): Boolean =
            expectation?.let { expected -> EmbeddedFrontArtworkEditor.verify(tag, expected) } == true
    }

    private class BackPictureEdit(private val artwork: FrontArtworkImageData) : PictureEdit() {
        private var expectation: BackArtworkExpectation? = null

        override fun apply(tag: Tag): Boolean =
            when (val applied = EmbeddedBackArtworkEditor.apply(tag, artwork)) {
                is BackArtworkEditResult.Applied -> {
                    expectation = applied.expectation
                    true
                }
                is BackArtworkEditResult.Refused -> {
                    refusal = applied.reason
                    false
                }
            }

        override fun verify(tag: Tag?): Boolean =
            expectation?.let { expected -> EmbeddedBackArtworkEditor.verify(tag, expected) } == true
    }

    private fun commitChange(
        file: File,
        identity: EmbeddedLyricsTargetIdentity,
        textEdits: Map<FieldKey, MetadataTextEdit>,
        pictures: PictureEdit,
        expectedState: AudioFileRevision,
        guard: EmbeddedLyricsWriteGuard,
        textEditsMatch: (File) -> Boolean
    ): ArtworkWriteResult {
        val format = AudioContainerKind.forExtension(file.extension)
            ?: return ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.UNSUPPORTED_FORMAT)
        if (!layoutSupported(file, format)) return ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.UNSUPPORTED_FORMAT)
        val playbackKeys = PlaybackFileUsage.keys(identity.contentUri.ifBlank { null }, file)
        if (playback.isHeld(playbackKeys)) return ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.PLAYBACK_CONFLICT)

        var refusal: FrontArtworkRefusal? = null
        val edit = object : JournaledCommitEdit {
            override fun editStagedCopy(staged: File): Boolean {
                val target = MetadataTagIO.openForWrite(staged)
                if (EmbeddedPictureSafeguard.hasUnreadPictures(target.tag, staged, format)) {
                    refusal = FrontArtworkRefusal.UNREADABLE_PICTURE
                    return false
                }
                applyMetadataTextEdits(target.tag, textEdits)
                if (!pictures.apply(target.tag)) {
                    refusal = pictures.refusal
                    return false
                }
                try {
                    target.write()
                } catch (exhausted: OutOfMemoryError) {
                    // The Ogg writer holds the rest of the file in memory; nothing was written yet.
                    throw java.io.IOException("Not enough memory to write the private copy", exhausted)
                }
                return true
            }

            override fun verifyStaged(original: File, staged: File): Boolean =
                textEditsMatch(staged) &&
                    pictures.verify(MetadataTagIO.readTag(staged)) &&
                    AudioContainerLayout.contentPreserved(original, staged, format) &&
                    unrelatedMetadataPreserved(original, staged, format, textEdits.keys)

            override fun verifyCommitted(target: File): Boolean =
                textEditsMatch(target) && pictures.verify(readTagOrNull(target))
        }
        val stillExpected = { expectedState.matches(file) }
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
                        when (refusal) {
                            FrontArtworkRefusal.NO_FRONT_COVER -> ArtworkWriteRefusal.NO_FRONT_COVER
                            FrontArtworkRefusal.UNREADABLE_PICTURE -> ArtworkWriteRefusal.UNREADABLE_PICTURE
                            FrontArtworkRefusal.AMBIGUOUS_FRONT_COVER,
                            FrontArtworkRefusal.SELECTIVE_EDIT_UNSUPPORTED,
                            null -> ArtworkWriteRefusal.AMBIGUOUS_FRONT_COVER
                        }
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
                    JournaledCommitProblem.CANCELLED -> ArtworkWriteRefusal.CANCELLED
                    JournaledCommitProblem.WORK_FAILED,
                    JournaledCommitProblem.STAGING_FAILED -> ArtworkWriteRefusal.WRITE_FAILED
                }
            )
        }
    }

    /**
     * For the containers added after the first three, the original's layout is checked before
     * anything is copied: one the check cannot follow (another codec in `.ogg`, RF64, several
     * tags) is refused as unsupported rather than as a failed verification. A WAV list other
     * than INFO is refused too: the tag writer drops every list it does not rewrite. An Ogg file
     * whose rest the tag writer could not hold in memory twice is refused. A read failure is left
     * to the commit, which reports it.
     */
    private fun layoutSupported(file: File, format: AudioContainerKind): Boolean {
        if (format in CHECKED_IN_VERIFICATION) return true
        if (format == AudioContainerKind.OGG_VORBIS && !oggFitsInMemory(file.length())) return false
        return try {
            val layout = AudioContainerLayout.read(file, format)
            layout.structure.none { it.startsWith(AudioContainerLayout.WAV_OTHER_LIST) }
        } catch (_: AudioContainerMismatchException) {
            false
        } catch (_: Exception) {
            true
        }
    }

    private fun oggFitsInMemory(length: Long): Boolean {
        val runtime = Runtime.getRuntime()
        val available = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
        return length <= MAX_OGG_BYTES && length * 2 <= available / 2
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

    /** The metadata editors' saves are not cancellable once started. */
    private object NotCancellable : EmbeddedLyricsWriteGuard {
        override fun isCurrent(): Boolean = true
        override fun beginCommit(): Boolean = true
    }

    internal companion object {
        /** MP3, FLAC and MP4 keep their earlier behaviour: an unfollowable layout fails verification. */
        private val CHECKED_IN_VERIFICATION = setOf(AudioContainerKind.MP3, AudioContainerKind.FLAC, AudioContainerKind.MP4)

        /** Above this, an Ogg file is refused whatever the free memory (the writer copies it twice). */
        private const val MAX_OGG_BYTES = 64L * 1024 * 1024

        /** Whether artwork in [file] can be changed by this writer at all, judged by its extension. */
        fun supportsExtension(extension: String): Boolean = AudioContainerKind.forExtension(extension) != null

        /** Whether a file can be given a back cover: only MP3 and FLAC, where one is typed and read as such. */
        fun supportsBackCover(extension: String): Boolean = when (AudioContainerKind.forExtension(extension)) {
            AudioContainerKind.MP3, AudioContainerKind.FLAC -> true
            else -> false
        }

        /**
         * Every metadata item but the edited fields and the pictures is unchanged: the same
         * comparison the lyrics writer makes, with the fields the edited keys are stored in (in
         * either file) and the picture fields left out. Fields are excluded by their identifier,
         * as the text editor replaces every field a key is stored in.
         */
        fun unrelatedMetadataPreserved(
            original: File,
            staged: File,
            format: AudioContainerKind,
            editedKeys: Set<FieldKey>
        ): Boolean {
            val touched = editedFieldIds(MetadataTagIO.readTag(original), editedKeys) +
                editedFieldIds(MetadataTagIO.readTag(staged), editedKeys)
            val exclusion: (Tag) -> (TagField) -> Boolean = { _ -> { field -> field.id in touched || isPictureField(field, format) } }
            return EmbeddedLyricsFields.metadataFingerprint(original, format, pictures = false, exclusion) ==
                EmbeddedLyricsFields.metadataFingerprint(staged, format, pictures = false, exclusion) &&
                (format != AudioContainerKind.WAV || wavInfoPreserved(original, staged, editedKeys))
        }

        /**
         * The WAV INFO items other than the edited fields are byte for byte the same (as a
         * multiset: the writer orders them its own way). An item the writer re-encodes, merges or
         * drops is detected, as the comparison does not go through its UTF-8 reading.
         */
        private fun wavInfoPreserved(original: File, staged: File, editedKeys: Set<FieldKey>): Boolean {
            val edited = editedKeys.filter { it in wavInfoFieldKeys }
                .mapNotNull { key -> WavInfoIdentifier.getByFieldKey(key)?.code }
                .toSet()
            fun items(file: File) = AudioContainerLayout.wavInfoItems(file)
                .filter { (id, _) -> id !in edited }
                .map { (id, bytes) -> "$id:$bytes" }
                .sorted()
            return items(original) == items(staged)
        }

        private fun editedFieldIds(read: Tag?, keys: Set<FieldKey>): Set<String> {
            // A WAV file's ID3 chunk receives the edits, whichever tag the reader makes active.
            val tag = if (read is WavTag) read.getID3Tag() else read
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

        /**
         * ID3 picture frames and MP4 covers; FLAC picture blocks are not fields. In Ogg, the
         * Vorbis picture fields (not in FLAC, whose Vorbis comments are not where it keeps pictures).
         */
        private fun isPictureField(field: TagField, format: AudioContainerKind): Boolean =
            field.id == "APIC" || field.id == "PIC" || field.id == "covr" ||
                (format == AudioContainerKind.OGG_VORBIS && field.id.uppercase(java.util.Locale.ROOT) in VORBIS_PICTURE_FIELDS)

        private val VORBIS_PICTURE_FIELDS = setOf(
            EmbeddedFrontArtworkEditor.VORBIS_PICTURE,
            EmbeddedFrontArtworkEditor.VORBIS_LEGACY_PICTURE,
            EmbeddedFrontArtworkEditor.VORBIS_LEGACY_MIME
        )
    }
}
