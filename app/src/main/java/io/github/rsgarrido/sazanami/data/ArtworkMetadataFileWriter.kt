package io.github.rsgarrido.sazanami.data

import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagField
import org.jaudiotagger.tag.id3.AggregatedFrame
import org.jaudiotagger.tag.mp4.Mp4FieldKey
import org.jaudiotagger.tag.mp4.Mp4Tag
import org.jaudiotagger.tag.wav.WavTag
import org.jaudiotagger.audio.wav.chunk.WavInfoIdentifier
import java.io.File
import java.io.FileNotFoundException
import java.util.logging.Level
import java.util.logging.Logger

/** Why a metadata edit left the music file untouched. */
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
     * by a write ([AudioContainerLayout]); or its ID3 tag is not one that can be written back
     * exactly ([Id3StoredTag]), or the file would outgrow its container.
     */
    UNSUPPORTED_FORMAT(false),

    /** The file is certainly not the container its extension names ([DetectedAudioContainer]). */
    EXTENSION_MISMATCH(false),

    /**
     * The file's tags cannot hold a value exactly as it was entered ([Id3TagEdit], [Mp4ItemEdit],
     * [WavMetadataWriter.canStore]). Another value may be possible.
     */
    VALUE_NOT_STORABLE(false),

    /**
     * The edited private copy did not hold exactly the intended change (text, cover, every
     * other picture in order, all other metadata, and the audio), as the tag writer cannot keep
     * something the file holds. The same edit would fail again.
     */
    VERIFICATION_FAILED(false),

    /** A playback source holds the file (playing, paused or preloaded). */
    PLAYBACK_CONFLICT(true),

    /** It is not, or no longer, the file the edit was decided for; that takes a new decision. */
    FILE_CHANGED(false),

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
 * Writes the metadata editors' changes, to embedded artwork, text or both, through the shared
 * journaled commit ([JournaledFileCommit]), so the music file is modified only by copying bytes
 * already verified in a private copy, under the existing playback fence, durable journal and
 * restoration. There is no other way for a metadata edit to reach a music file.
 *
 * The caller holds the file's metadata write lock and has refused a file with an unresolved
 * journal. Supported for the containers whose audio and preserved structures
 * [AudioContainerLayout] can prove unchanged ([AudioContainerKind]: MP3, FLAC, MP4/M4A, WAV,
 * AIFF and Ogg Vorbis); any other change is refused, as is a file that is certainly another container
 * than its extension names. FLAC, WAV, AIFF and Ogg files, and every file whose text alone is edited,
 * are inspected before any copy is made, and any other before its copy is edited, so a layout the check
 * cannot follow is refused as unsupported. Tags are edited as they are stored, and never written by the
 * tag library: the ID3 tags of MP3, WAV and AIFF files frame by frame ([Id3TagEdit], [Id3FileWriter],
 * [WavMetadataWriter]), the comments and pictures of FLAC and Ogg Vorbis files one by one
 * ([VorbisCommentEdit], [FlacFileWriter], [OggVorbisFileWriter]), and the items of MP4 files likewise
 * ([Mp4ItemEdit], [Mp4FileWriter]). A file with pictures the tag reader skipped is refused before its
 * private copy is edited ([EmbeddedPictureSafeguard]). Every edit is also held to what the tag reader
 * cannot show ([Id3Preservation], [VorbisPreservation], [Mp4Preservation]).
 *
 * Blocking; call off the main thread.
 */
internal class ArtworkMetadataFileWriter(
    workRoot: File,
    hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE,
    private val playback: PlaybackFileUsage = PlaybackFileUsage.shared,
    /** The largest WAV or AIFF file to write, if less than the container allows; for tests. */
    private val maximumIffSize: Long = Long.MAX_VALUE,
    private val oggMemory: OggMemoryLimit = OggMemoryLimit()
) {
    private val logger = Logger.getLogger(ArtworkMetadataFileWriter::class.java.name)
    private val commit = JournaledFileCommit(workRoot, hooks, playback)

    /**
     * Applies [textEdits] and [change] to [file], if it is still the [reviewed] one. [textEditsMatch]
     * is the editor's own read-back check of the text edits, asked of the private copy and again of
     * the written music file. [onSettled] is told what a write or restoration left ([JournaledFileCommit.commit]).
     */
    fun write(
        file: File,
        identity: EmbeddedLyricsTargetIdentity,
        textEdits: Map<FieldKey, MetadataTextEdit>,
        change: FrontArtworkChange,
        reviewed: AudioFileBaseline,
        onSettled: (AudioFileBaseline) -> Unit = {},
        textEditsMatch: (File) -> Boolean
    ): ArtworkWriteResult = commitChange(
        file, identity, textEdits, FrontPictureEdit(change), reviewed, NotCancellable, onSettled, textEditsMatch
    )

    /**
     * Applies [textEdits] alone to [file], keeping every embedded picture as it is; journaled as
     * [JournaledWriteOperation.METADATA]. [reviewed], [onSettled] and [textEditsMatch] are as in
     * [write], and [guard] may end the write until its commit boundary, as in [writeReviewed].
     */
    fun writeText(
        file: File,
        identity: EmbeddedLyricsTargetIdentity,
        textEdits: Map<FieldKey, MetadataTextEdit>,
        reviewed: AudioFileBaseline,
        guard: EmbeddedLyricsWriteGuard = NotCancellable,
        onSettled: (AudioFileBaseline) -> Unit = {},
        textEditsMatch: (File) -> Boolean
    ): ArtworkWriteResult = commitChange(
        file, identity, textEdits, UnchangedPictures(), reviewed, guard, onSettled, textEditsMatch, JournaledWriteOperation.METADATA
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
        reviewed: AudioFileBaseline,
        guard: EmbeddedLyricsWriteGuard,
        onSettled: (AudioFileBaseline) -> Unit = {}
    ): ArtworkWriteResult = commitChange(
        file, identity, emptyMap(), FrontPictureEdit(change), reviewed, guard, onSettled, textEditsMatch = { true }
    )

    /**
     * [writeReviewed] for making [artwork] the typed back cover of [file] beside its front cover
     * ([EmbeddedBackArtworkEditor]): MP3 and FLAC only, and the front cover must be usable.
     */
    fun writeReviewedBack(
        file: File,
        identity: EmbeddedLyricsTargetIdentity,
        artwork: FrontArtworkImageData,
        reviewed: AudioFileBaseline,
        guard: EmbeddedLyricsWriteGuard,
        onSettled: (AudioFileBaseline) -> Unit = {}
    ): ArtworkWriteResult {
        if (!supportsBackCover(file.extension)) return ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.UNSUPPORTED_FORMAT)
        return commitChange(
            file, identity, emptyMap(), BackPictureEdit(artwork), reviewed, guard, onSettled, textEditsMatch = { true }
        )
    }

    /** The picture part of an edit: applied to the private copy's tag, then checked in what was written. */
    private abstract class PictureEdit {
        /** Why [apply] declined. */
        var refusal: FrontArtworkRefusal? = null
            protected set

        /** Sees the private copy's [tag] as it was read, before anything in it is edited. */
        open fun inspect(tag: Tag) = Unit

        /** Changes [tag] in memory; false leaves it untouched. */
        abstract fun apply(tag: Tag): Boolean

        /** Whether the written [tag] holds exactly the pictures [apply] intended. */
        abstract fun verify(tag: Tag?): Boolean
    }

    /** A text-only edit: the same pictures, in the same order, with the same types and descriptions. */
    private class UnchangedPictures : PictureEdit() {
        private var expected: List<String>? = null

        override fun inspect(tag: Tag) {
            expected = signatures(tag)
        }

        override fun apply(tag: Tag): Boolean = true

        /** Without a tag there are no pictures: clearing the text of a file without one stores none. */
        override fun verify(tag: Tag?): Boolean = expected != null && tag?.let(::signatures).orEmpty() == expected

        private fun signatures(tag: Tag) = EmbeddedPictureInventory.list(tag).map { "${it.signature}|${it.mimeType}" }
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
        reviewed: AudioFileBaseline,
        guard: EmbeddedLyricsWriteGuard,
        onSettled: (AudioFileBaseline) -> Unit,
        textEditsMatch: (File) -> Boolean,
        operation: JournaledWriteOperation = JournaledWriteOperation.ARTWORK
    ): ArtworkWriteResult {
        val format = AudioContainerKind.forExtension(file.extension)
            ?: return ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.UNSUPPORTED_FORMAT)
        if (DetectedAudioContainer.conflictWith(file, format) != null) {
            return ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.EXTENSION_MISMATCH)
        }
        layoutRefusal(file, format, operation)?.let { return ArtworkWriteResult.NotWritten(it) }
        if (format == AudioContainerKind.WAV && !WavMetadataWriter.canStore(textEdits)) {
            return ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.VALUE_NOT_STORABLE)
        }
        val playbackKeys = PlaybackFileUsage.keys(identity.contentUri.ifBlank { null }, file)
        if (playback.isHeld(playbackKeys)) return ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.PLAYBACK_CONFLICT)

        var refusal: FrontArtworkRefusal? = null
        var writtenPictures: String? = null
        val edit = object : JournaledCommitEdit {
            override fun editStagedCopy(staged: File): Boolean = try {
                edited(staged)
            } catch (exhausted: OutOfMemoryError) {
                // The tag reader holds whole tags in memory.
                throw java.io.IOException("Not enough memory to edit the private copy", exhausted)
            }

            private fun edited(staged: File): Boolean {
                val tag = try {
                    MetadataTagIO.tagOrNew(staged)
                } catch (failure: Exception) {
                    // A tag that cannot be followed fails for good, and as such.
                    AudioContainerLayout.requireFollowable(staged, format)
                    throw failure
                }
                if (EmbeddedPictureSafeguard.hasUnreadPictures(tag, staged, format)) {
                    refusal = FrontArtworkRefusal.UNREADABLE_PICTURE
                    return false
                }
                if (format in CHECKED_BEFORE_EDITING) AudioContainerLayout.requireFollowable(staged, format)
                pictures.inspect(tag)
                val id3 = if (format.holdsId3) tag.id3v2TagOrNull() ?: throw AudioContainerMismatchException("No ID3v2 tag") else null
                val picturesBefore = id3?.let(EmbeddedPictureInventory::id3PictureFrames).orEmpty()
                val listedBefore = StoredPictureChange.listed(tag)
                val legacyBefore = StoredPictureChange.hasLegacy(tag)
                if (!pictures.apply(tag)) {
                    refusal = pictures.refusal
                    return false
                }
                // The library's tag only says which pictures to keep; it is never written.
                if (id3 == null) {
                    val change = StoredPictureChange(listedBefore, StoredPictureChange.listed(tag), legacyBefore && !StoredPictureChange.hasLegacy(tag))
                        .takeIf { operation == JournaledWriteOperation.ARTWORK }
                    if (format == AudioContainerKind.MP4) Mp4FileWriter.write(staged, Mp4ItemEdit(textEdits, pictures = change))
                    else writeVorbisComments(staged, format, textEdits, change)
                    return true
                }
                val id3Edit = Id3TagEdit(textEdits, Id3PictureChange(picturesBefore, EmbeddedPictureInventory.id3PictureFrames(id3)))
                when (format) {
                    AudioContainerKind.WAV -> WavMetadataWriter.write(staged, id3Edit, textEdits, maximumIffSize)
                    AudioContainerKind.AIFF -> Id3FileWriter.writeAiff(staged, id3Edit, maximumIffSize)
                    else -> Id3FileWriter.writeMp3(staged, id3Edit)
                }
                return true
            }

            override fun verifyStaged(original: File, staged: File): Boolean = withinMemory {
                textEditsMatch(staged) &&
                    pictures.verify(MetadataTagIO.readTag(staged)) &&
                    AudioContainerLayout.contentPreserved(original, staged, format) &&
                    unrelatedMetadataPreserved(original, staged, format, textEdits.keys) &&
                    (!format.holdsId3 ||
                        Id3Preservation.preserved(
                            original, staged, format, textEdits.keys, pictures = operation == JournaledWriteOperation.ARTWORK
                        )) &&
                    (!format.holdsVorbisComments ||
                        VorbisPreservation.preserved(
                            original, staged, format, textEdits.keys, pictures = operation == JournaledWriteOperation.ARTWORK
                        )) &&
                    (format != AudioContainerKind.MP4 ||
                        Mp4Preservation.preserved(
                            original, staged, textEdits.keys, pictures = operation == JournaledWriteOperation.ARTWORK
                        )) &&
                    (format != AudioContainerKind.WAV || trackCopiesFollowed(original, staged, textEdits[FieldKey.TRACK])) &&
                    UneditedMetadataCheck.shownValuesPreserved(original, staged, textEdits.keys)
            }

            override fun verifyCommitted(target: File): Boolean = withinMemory {
                val tag = readTagOrNull(target)
                (textEditsMatch(target) && pictures.verify(tag)).also { verified ->
                    if (verified) writtenPictures = embeddedPicturesDigest(tag)
                }
            }
        }
        val result = commit.commit(
            file, identity, operation, guard,
            stillExpected = { reviewed.revision.matches(file) },
            edit = edit,
            isReviewed = { copy, sha256 -> withinMemory { reviewed.describes(copy, sha256) } },
            // A restored file holds the pictures that were reviewed.
            onSettled = { settled -> onSettled(settled.copy(picturesDigest = writtenPictures ?: reviewed.picturesDigest)) }
        )
        return when (result) {
            JournaledCommitResult.Written,
            // The verified edit left every byte as it was: the file already holds it.
            JournaledCommitResult.Unchanged -> ArtworkWriteResult.Written
            is JournaledCommitResult.Restored -> ArtworkWriteResult.Restored
            JournaledCommitResult.RecoveryFailed -> ArtworkWriteResult.RecoveryRequired
            is JournaledCommitResult.NotWritten -> ArtworkWriteResult.NotWritten(
                when (result.problem) {
                    JournaledCommitProblem.STAGING_REFUSED -> {
                        logger.log(Level.INFO, "Metadata change refused: $refusal")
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
                    JournaledCommitProblem.STAGING_FAILED -> when (result.cause) {
                        // About the file or the value, and not a failure that may pass.
                        is AudioContainerMismatchException -> ArtworkWriteRefusal.UNSUPPORTED_FORMAT
                        is MetadataValueNotStorableException -> ArtworkWriteRefusal.VALUE_NOT_STORABLE
                        else -> ArtworkWriteRefusal.WRITE_FAILED
                    }
                    JournaledCommitProblem.WORK_FAILED -> ArtworkWriteRefusal.WRITE_FAILED
                }
            )
        }
    }

    private fun writeVorbisComments(
        staged: File,
        format: AudioContainerKind,
        textEdits: Map<FieldKey, MetadataTextEdit>,
        pictures: StoredPictureChange?
    ) {
        if (format == AudioContainerKind.FLAC) {
            FlacFileWriter.write(staged, if (textEdits.isEmpty()) null else VorbisCommentEdit(textEdits), pictures)
        } else {
            OggVorbisFileWriter.write(staged, VorbisCommentEdit(textEdits, pictures = pictures), oggMemory)
        }
    }

    /** What cannot be checked for lack of memory is not verified. */
    private inline fun withinMemory(check: () -> Boolean): Boolean = try {
        check()
    } catch (exhausted: OutOfMemoryError) {
        logger.log(Level.WARNING, "Not enough memory to verify a metadata change", exhausted)
        false
    }

    /**
     * For all containers but MP3 and MP4, and for every text-only edit, the original's layout is
     * checked before anything is copied: one the check cannot follow (another codec in `.ogg`, RF64,
     * several tags) is refused as unsupported rather than as a failed verification. With artwork, the
     * other two are checked in the private copy ([CHECKED_BEFORE_EDITING]). Refused as well is an Ogg
     * file with larger headers than are ever edited; headers there is no memory for at the moment
     * may be edited another time. A read failure is left to the commit, which reports it.
     */
    private fun layoutRefusal(file: File, format: AudioContainerKind, operation: JournaledWriteOperation): ArtworkWriteRefusal? {
        if (operation == JournaledWriteOperation.ARTWORK && format in CHECKED_BEFORE_EDITING) return null
        return try {
            AudioContainerLayout.read(file, format)
            val headerBytes = if (format == AudioContainerKind.OGG_VORBIS) OggVorbisFileWriter.headerBytes(file) else 0L
            when {
                headerBytes > oggMemory.maximumHeaderBytes -> ArtworkWriteRefusal.UNSUPPORTED_FORMAT
                headerBytes > 0 && !oggMemory.allows(headerBytes) -> ArtworkWriteRefusal.WRITE_FAILED
                else -> null
            }
        } catch (_: AudioContainerMismatchException) {
            ArtworkWriteRefusal.UNSUPPORTED_FORMAT
        } catch (_: Exception) {
            null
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

    /** The metadata editors' saves are not cancellable once started. */
    private object NotCancellable : EmbeddedLyricsWriteGuard {
        override fun isCurrent(): Boolean = true
        override fun beginCommit(): Boolean = true
    }

    internal companion object {
        /** Checked once their pictures were found readable, so that a file is refused for those rather than for its layout. */
        private val CHECKED_BEFORE_EDITING = setOf(AudioContainerKind.MP3, AudioContainerKind.MP4)

        /** Whether a file can be changed by this writer at all, judged by its extension. */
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
         * as the text editor replaces every field a key is stored in, except for ID3v2 comments:
         * only the frames that are the song's comment are ([Id3Comments]). The frames a new ID3v2
         * tag repeats an ID3v1 tag in are left to [Id3Preservation].
         */
        fun unrelatedMetadataPreserved(
            original: File,
            staged: File,
            format: AudioContainerKind,
            editedKeys: Set<FieldKey>
        ): Boolean {
            val touched = editedFieldIds(original, staged, editedKeys)
            val promoted = Id3Preservation.promotedIds(original, format)
            val exclusion: (Tag) -> (TagField) -> Boolean = { tag ->
                val comments = if (FieldKey.COMMENT in editedKeys) tag.id3v2TagOrNull()?.let(Id3Comments::of).orEmpty() else emptyList()
                val excluded = { field: TagField ->
                    if (field.id in promoted) {
                        true
                    } else if (Id3Comments.isCommentFrame(field)) {
                        comments.any { it === field }
                    } else {
                        field.id in touched || isPictureField(field, format)
                    }
                }
                excluded
            }
            return EmbeddedLyricsFields.metadataFingerprint(original, format, pictures = false, exclusion) ==
                EmbeddedLyricsFields.metadataFingerprint(staged, format, pictures = false, exclusion) &&
                (format != AudioContainerKind.WAV || wavInfoPreserved(original, staged, editedKeys))
        }

        /**
         * The WAV INFO items other than the edited fields are byte for byte the same and in the
         * same order, and an edited field has one item at most. An item that is re-encoded, merged,
         * moved or dropped is detected, as the comparison does not go through the tag reader.
         * Copies of an edited track number are left to [trackCopiesFollowed].
         */
        private fun wavInfoPreserved(original: File, staged: File, editedKeys: Set<FieldKey>): Boolean {
            val edited = editedKeys.filter { it in wavInfoFieldKeys }
                .mapNotNull { key -> WavInfoIdentifier.getByFieldKey(key)?.code }
                .toSet()
            val left = if (FieldKey.TRACK in editedKeys) edited + WavMetadataWriter.TRACK_COPY else edited
            val after = AudioContainerLayout.wavInfoItems(staged)
            return AudioContainerLayout.wavInfoItems(original).filter { (id, _) -> id !in left } ==
                after.filter { (id, _) -> id !in left } &&
                edited.all { code -> after.count { (id, _) -> id == code } <= 1 }
        }

        /**
         * Whether every nonstandard copy of the track number holds what [track] set, or is gone if
         * it cleared the number, and any other text under that identifier is byte for byte the same.
         */
        private fun trackCopiesFollowed(original: File, staged: File, track: MetadataTextEdit?): Boolean {
            // Compared with the unedited items.
            if (track == null) return true
            val before = AudioContainerLayout.wavInfoTexts(original, WavMetadataWriter.TRACK_COPY)
            val expected = before.mapNotNull { text ->
                if (!WavMetadataWriter.isTrackNumber(text)) text else if (track.isClear) null else track.values.single()
            }
            fun others(file: File) = AudioContainerLayout.wavInfoItems(file).filter { (id, _) -> id == WavMetadataWriter.TRACK_COPY }
                .map { (_, content) -> content }
                .zip(AudioContainerLayout.wavInfoTexts(file, WavMetadataWriter.TRACK_COPY))
                .filter { (_, text) -> !WavMetadataWriter.isTrackNumber(text) }
            return AudioContainerLayout.wavInfoTexts(staged, WavMetadataWriter.TRACK_COPY) == expected && others(original) == others(staged)
        }

        /** The identifiers of the fields [keys] are stored in, in either file. */
        private fun editedFieldIds(original: File, staged: File, keys: Set<FieldKey>): Set<String> {
            val kind = AudioContainerKind.forExtension(original.extension)
            val stored: Set<String> = when {
                kind?.holdsId3 == true -> Id3Fields.edited(keys)
                kind?.holdsVorbisComments == true -> VorbisFields.alternatives(keys)
                else -> emptySet()
            }
            return stored + editedFieldIds(MetadataTagIO.readTag(original), keys) + editedFieldIds(MetadataTagIO.readTag(staged), keys)
        }

        private fun editedFieldIds(read: Tag?, keys: Set<FieldKey>): Set<String> {
            // A WAV file's ID3 chunk receives the edits, whichever tag the reader makes active.
            val tag = if (read is WavTag) read.getID3Tag() else read
            if (tag == null) return emptySet()
            val ids = HashSet<String>()
            // An edited MP4 genre replaces both the numbered and the written one.
            if (tag is Mp4Tag && FieldKey.GENRE in keys) {
                ids += Mp4FieldKey.GENRE.fieldName
                ids += Mp4FieldKey.GENRE_CUSTOM.fieldName
            }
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

        internal val VORBIS_PICTURE_FIELDS = setOf(
            EmbeddedFrontArtworkEditor.VORBIS_PICTURE,
            EmbeddedFrontArtworkEditor.VORBIS_LEGACY_PICTURE,
            EmbeddedFrontArtworkEditor.VORBIS_LEGACY_MIME
        )
    }
}
