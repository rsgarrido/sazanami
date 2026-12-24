package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.jaudiotagger.audio.wav.WavOptions
import org.jaudiotagger.audio.wav.WavSaveOptions
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.wav.WavTag
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.math.max
import io.github.rsgarrido.sazanami.lyrics.toLyricsIdentity
import io.github.rsgarrido.sazanami.player.replaygain.ReplayGainInfo
import io.github.rsgarrido.sazanami.player.replaygain.parseReplayGainDb
import io.github.rsgarrido.sazanami.player.replaygain.parseReplayGainPeak
import org.jaudiotagger.tag.TagField
import org.jaudiotagger.tag.TagTextField

/**
 * [recoveryPending] answers whether an interrupted journaled write (embedded lyrics or metadata)
 * to a file is unresolved ([EmbeddedLyricsRecovery.isPending]); such a file is not modified until
 * it is resolved, so the kept copy stays a faithful copy of the original.
 *
 * Every edit, of text, embedded artwork or both, is committed by [metadataWriter] through the
 * shared journaled commit (verified in a private copy, written under the playback fence, restored
 * or kept for recovery on failure). Without one (as for readers of tags) every edit is refused and
 * nothing is written.
 */
class TagEditorRepository internal constructor(
    private val recoveryPending: (File) -> Boolean,
    private val metadataWriter: ArtworkMetadataFileWriter? = null
) {
    constructor() : this({ false })

    private val metadataReader = EmbeddedMetadataReader()

    /** Shared with embedded lyrics writes, so two writes to one file never interleave. */
    private val writeLocks = MetadataFileWriteLocks.shared

    init {
        Logger.getLogger("org.jaudiotagger").level = Level.OFF
        TagOptionSingleton.getInstance().apply {
            setWavOptions(WavOptions.READ_ID3_UNLESS_ONLY_INFO)
            setWavSaveOptions(WavSaveOptions.SAVE_BOTH)
        }
    }

    fun readTags(song: Song): EditableSongTags {
        val file = File(song.filePath)

        if (!file.exists()) {
            return AudioMetadata().toEditableSongTags(song)
        }

        return editableTags(song, file, metadataReader.readOrNull(file))
    }

    /**
     * [readTags] for an editor, with the file it describes. Values the file does not hold itself are
     * shown as the library knows them; they are part of what was reviewed, never an edit.
     */
    fun readForEditing(song: Song): ReviewedSongTags {
        val file = File(song.filePath)
        // Taken before the tags are read: a change in between is then noticed when writing.
        val revision = AudioFileRevision.of(file) ?: return ReviewedSongTags(readTags(song), baseline = null)
        val contents = EmbeddedTagContents.read(file)
        return ReviewedSongTags(editableTags(song, file, contents.metadata), contents.baseline(revision))
    }

    private fun editableTags(song: Song, file: File, result: EmbeddedMetadataReadResult?): EditableSongTags =
        result?.metadata?.toEditableSongTags(
            song = song,
            capabilities = result.format.editorCapabilities()
        ) ?: AudioMetadata().toEditableSongTags(
            song = song,
            capabilities = file.extension.toAudioMetadataFormat().editorCapabilities()
        )

    fun readReplayGainTags(song: Song): ReplayGainInfo {
        val file = File(song.filePath)

        if (!file.exists()) {
            return emptyReplayGainInfo()
        }

        return try {
            val tag = MetadataTagIO.readTag(file) ?: return emptyReplayGainInfo()

            ReplayGainInfo(
                trackGainDb = parseReplayGainDb(
                    readReplayGainTagValue(
                        tag = tag,
                        possibleFieldNames = replayGainTrackGainFieldNames
                    )
                ),
                trackPeak = parseReplayGainPeak(
                    readReplayGainTagValue(
                        tag = tag,
                        possibleFieldNames = replayGainTrackPeakFieldNames
                    )
                ),
                albumGainDb = parseReplayGainDb(
                    readReplayGainTagValue(
                        tag = tag,
                        possibleFieldNames = replayGainAlbumGainFieldNames
                    )
                ),
                albumPeak = parseReplayGainPeak(
                    readReplayGainTagValue(
                        tag = tag,
                        possibleFieldNames = replayGainAlbumPeakFieldNames
                    )
                )
            )
        } catch (exception: Exception) {
            emptyReplayGainInfo()
        } catch (error: LinkageError) {
            emptyReplayGainInfo()
        }
    }

    /**
     * Saves what [editedTags] changes of the [reviewed] values, and nothing else, in the file those
     * were read from. A file that is another one by now is refused ([TagEditorOutcome.FILE_CHANGED]).
     */
    fun writeTagsAndArtwork(
        context: Context,
        song: Song,
        editedTags: EditableSongTags,
        artworkUri: Uri?,
        reviewed: ReviewedSongTags
    ): TagEditorResult {
        val audioFileOnDisk = File(song.filePath)

        if (!audioFileOnDisk.exists()) {
            return TagEditorResult(TagEditorOutcome.FILE_MISSING)
        }

        return writeLocks.acquire(audioFileOnDisk).use {
            if (recoveryPending(audioFileOnDisk)) return@use TagEditorResult(TagEditorOutcome.RECOVERY_PENDING)
            // The writer asks again, of its private copy and at its commit boundary.
            val baseline = reviewed.baseline?.takeIf { it.revision.matches(audioFileOnDisk) }
                ?: return@use TagEditorResult(TagEditorOutcome.FILE_CHANGED)
            val edits = editedTags.changedFieldsFrom(reviewed.tags)
            if (artworkUri != null) {
                writeTagsWithArtworkLocked(context, audioFileOnDisk, song, edits, artworkUri, baseline)
            } else {
                writeTextLocked(audioFileOnDisk, song, edits, baseline)
            }
        }
    }

    /**
     * An edit that replaces the front cover: committed through [metadataWriter], so the music file
     * is only modified by bytes verified in a private copy, and a failed write is restored or kept
     * for recovery. Each result says whether the file was changed.
     */
    private fun writeTagsWithArtworkLocked(
        context: Context,
        audioFileOnDisk: File,
        song: Song,
        edits: Map<FieldKey, MetadataTextEdit>,
        artworkUri: Uri,
        baseline: AudioFileBaseline
    ): TagEditorResult {
        return try {
            if (!ArtworkMetadataFileWriter.supportsExtension(audioFileOnDisk.extension)) {
                return TagEditorResult(TagEditorOutcome.ARTWORK_FORMAT_UNSUPPORTED)
            }
            containerConflict(audioFileOnDisk)?.let { return extensionMismatch(audioFileOnDisk, it) }
            val writer = metadataWriter ?: return TagEditorResult(TagEditorOutcome.ARTWORK_NOT_SAVED)
            // Opened only to check what it holds; this target is never written.
            val tag = openToRead(audioFileOnDisk)
            // As the writer asks again of its private copy; asked first for the reason in [couldLosePictures].
            val kind = AudioContainerKind.forExtension(audioFileOnDisk.extension)
            if (kind != null && EmbeddedPictureSafeguard.hasUnreadPictures(tag, audioFileOnDisk, kind)) {
                return TagEditorResult(TagEditorOutcome.ARTWORK_EXISTING_UNREADABLE)
            }

            if (metadataEditValidationMessage(edits) != null) {
                return TagEditorResult(TagEditorOutcome.INVALID_BPM)
            }

            val optimizedArtwork = createOptimizedArtworkImageData(
                context = context,
                artworkUri = artworkUri
            ) ?: return TagEditorResult(TagEditorOutcome.ARTWORK_UNREADABLE)

            var settled: AudioFileBaseline? = null
            // Only the front cover is replaced; back covers and other pictures are kept.
            val result = writer.write(
                file = audioFileOnDisk,
                identity = recoveryIdentity(song, audioFileOnDisk),
                textEdits = edits,
                change = FrontArtworkChange.Replace(optimizedArtwork.toFrontArtwork()),
                reviewed = baseline,
                onSettled = { settled = it },
                textEditsMatch = { written -> writtenTextEditsMatch(written, edits) }
            )
            result.toEditorResult(
                written = TagEditorOutcome.SAVED_WITH_ARTWORK,
                unsupported = TagEditorOutcome.ARTWORK_FORMAT_UNSUPPORTED
            ).copy(settled = settled)
        } catch (exception: Exception) {
            // Only reading and preparation throw here: the writer reports every failure, including
            // one after the music file was opened for writing, as a result.
            if (cannotBeFollowed(audioFileOnDisk, exception)) TagEditorResult(TagEditorOutcome.ARTWORK_FORMAT_UNSUPPORTED)
            else tagWriteFailure(exception)
        } catch (error: LinkageError) {
            tagWriteFailure(error)
        }
    }

    /** Recorded in a journal, so recovery can confirm the file through MediaStore and name it. */
    private fun recoveryIdentity(song: Song, file: File) = EmbeddedLyricsTargetIdentity(
        contentUri = song.uri.toString(),
        trackKey = song.toLyricsIdentity().trackKey,
        displayName = song.displayName.ifBlank { file.name }
    )

    /**
     * The text-only save, committed through [metadataWriter] like one that changes artwork. An edit
     * that changes nothing is recognized before the file is copied or its playback matters.
     */
    private fun writeTextLocked(
        audioFileOnDisk: File,
        song: Song,
        edits: Map<FieldKey, MetadataTextEdit>,
        baseline: AudioFileBaseline
    ): TagEditorResult {
        return try {
            if (!ArtworkMetadataFileWriter.supportsExtension(audioFileOnDisk.extension)) {
                return TagEditorResult(TagEditorOutcome.TEXT_LAYOUT_UNSUPPORTED)
            }
            containerConflict(audioFileOnDisk)?.let { return extensionMismatch(audioFileOnDisk, it) }
            // Opened only to check what it holds; this target is never written.
            val tag = openToRead(audioFileOnDisk)

            if (couldLosePictures(tag, audioFileOnDisk)) {
                return TagEditorResult(TagEditorOutcome.ARTWORK_EXISTING_UNREADABLE)
            }

            if (metadataEditValidationMessage(edits) != null) {
                return TagEditorResult(TagEditorOutcome.INVALID_BPM)
            }

            if (edits.isEmpty()) {
                return TagEditorResult(TagEditorOutcome.NO_CHANGES)
            }

            val writer = metadataWriter ?: return TagEditorResult(TagEditorOutcome.ARTWORK_NOT_SAVED)
            var settled: AudioFileBaseline? = null
            writer.writeText(
                file = audioFileOnDisk,
                identity = recoveryIdentity(song, audioFileOnDisk),
                textEdits = edits,
                reviewed = baseline,
                onSettled = { settled = it },
                textEditsMatch = { written -> writtenTextEditsMatch(written, edits) }
            ).toEditorResult(
                written = TagEditorOutcome.SAVED,
                unsupported = TagEditorOutcome.TEXT_LAYOUT_UNSUPPORTED
            ).copy(settled = settled)
        } catch (exception: Exception) {
            // Only reading and preparation throw here, as in [writeTagsWithArtworkLocked].
            if (cannotBeFollowed(audioFileOnDisk, exception)) TagEditorResult(TagEditorOutcome.TEXT_LAYOUT_UNSUPPORTED)
            else tagWriteFailure(exception)
        } catch (error: LinkageError) {
            tagWriteFailure(error)
        }
    }

    private fun ArtworkWriteResult.toEditorResult(
        written: TagEditorOutcome,
        unsupported: TagEditorOutcome
    ) = TagEditorResult(
        when (this) {
            ArtworkWriteResult.Written -> written
            ArtworkWriteResult.Restored -> TagEditorOutcome.ARTWORK_RESTORED
            ArtworkWriteResult.RecoveryRequired -> TagEditorOutcome.ARTWORK_RECOVERY_REQUIRED
            is ArtworkWriteResult.NotWritten -> when (refusal) {
                ArtworkWriteRefusal.AMBIGUOUS_FRONT_COVER,
                ArtworkWriteRefusal.NO_FRONT_COVER -> TagEditorOutcome.ARTWORK_AMBIGUOUS
                ArtworkWriteRefusal.UNREADABLE_PICTURE -> TagEditorOutcome.ARTWORK_EXISTING_UNREADABLE
                // Told before the writer is asked, unless the file was replaced in between.
                ArtworkWriteRefusal.EXTENSION_MISMATCH,
                ArtworkWriteRefusal.UNSUPPORTED_FORMAT -> unsupported
                ArtworkWriteRefusal.VALUE_NOT_STORABLE -> TagEditorOutcome.VALUE_NOT_STORABLE
                ArtworkWriteRefusal.VERIFICATION_FAILED -> TagEditorOutcome.ARTWORK_NOT_VERIFIED
                ArtworkWriteRefusal.PLAYBACK_CONFLICT -> TagEditorOutcome.ARTWORK_IN_USE
                ArtworkWriteRefusal.PERMISSION_DENIED -> TagEditorOutcome.PERMISSION_DENIED
                ArtworkWriteRefusal.FILE_CHANGED -> TagEditorOutcome.FILE_CHANGED
                ArtworkWriteRefusal.CANCELLED,
                ArtworkWriteRefusal.WRITE_FAILED -> TagEditorOutcome.ARTWORK_NOT_SAVED
            }
        }
    )

    /** What [file] certainly is instead of what its extension says, so that it is not read as that. */
    private fun containerConflict(file: File): DetectedAudioContainer? =
        AudioContainerKind.forExtension(file.extension)?.let { DetectedAudioContainer.conflictWith(file, it) }

    private fun extensionMismatch(file: File, actual: DetectedAudioContainer) = TagEditorResult(
        TagEditorOutcome.EXTENSION_MISMATCH, file.extension.lowercase(java.util.Locale.ROOT), actual.label
    )

    fun getEditingIssue(song: Song): TagEditorResult? {
        val file = File(song.filePath)

        if (!file.exists()) {
            return TagEditorResult(TagEditorOutcome.FILE_MISSING)
        }

        val extension = file.extension.lowercase(java.util.Locale.ROOT)

        if (extension.isBlank()) {
            return TagEditorResult(TagEditorOutcome.EXTENSION_MISSING)
        }

        if (extension !in metadataWritableExtensions) {
            return TagEditorResult(TagEditorOutcome.UNSUPPORTED_FORMAT, extension)
        }

        return null
    }

    private fun tagWriteFailure(error: Throwable): TagEditorResult {
        Logger.getLogger(TagEditorRepository::class.java.name).log(Level.WARNING, "Could not save tags", error)
        val outcome = if (error is SecurityException || error.cause is SecurityException ||
            error is java.nio.file.AccessDeniedException || error.cause is java.nio.file.AccessDeniedException
        ) TagEditorOutcome.PERMISSION_DENIED else TagEditorOutcome.WRITE_FAILED
        return TagEditorResult(outcome)
    }

    private fun metadataEditValidationMessage(
        edits: Map<FieldKey, MetadataTextEdit>
    ): String? {
        val bpmEdit = edits[FieldKey.BPM] ?: return null
        if (bpmEdit.isClear) return null
        val bpm = bpmEdit.values.singleOrNull()
        return if (bpm != null && bpm.isValidMetadataBpm()) {
            null
        } else {
            "BPM must be a whole number from 1 to 999."
        }
    }

    internal fun prepareBatchArtwork(
        context: Context,
        artworkUri: Uri
    ): PreparedBatchArtwork? = createOptimizedArtworkImageData(context, artworkUri)?.let { data ->
        PreparedBatchArtwork(
            bytes = data.bytes.copyOf(),
            mimeType = data.mimeType,
            width = data.width,
            height = data.height,
            hash = data.bytes.sha256()
        )
    }

    /**
     * Makes exactly [edits] and [artworkEdit] in [song]'s file, if it still is the [reviewed] one;
     * null when no file was reviewed for them, which is refused as well.
     */
    internal fun writeExplicitMetadataPatch(
        context: Context,
        song: Song,
        edits: Map<FieldKey, MetadataTextEdit>,
        artworkEdit: BatchArtworkExecutionEdit,
        reviewed: AudioFileBaseline?
    ): ExplicitMetadataPatchResult {
        val file = File(song.filePath)
        if (!file.isFile) {
            return ExplicitMetadataPatchResult(
                false,
                "The audio file could not be found.",
                ExplicitPatchFailureKind.WRITE
            )
        }
        return writeLocks.acquire(file).use {
            if (recoveryPending(file)) {
                return@use ExplicitMetadataPatchResult(
                    false,
                    "An interrupted write to this file is not resolved yet.",
                    ExplicitPatchFailureKind.RECOVERY_PENDING
                )
            }
            // The writer asks again, of its private copy and at its commit boundary.
            val baseline = reviewed?.takeIf { it.revision.matches(file) } ?: return@use changedSinceReview()
            var settled: AudioFileBaseline? = null
            val result = if (artworkEdit == BatchArtworkExecutionEdit.Untouched) {
                writeExplicitTextPatchLocked(file, song, edits, baseline) { settled = it }
            } else {
                writeExplicitArtworkPatchLocked(file, song, edits, artworkEdit, baseline) { settled = it }
            }
            result.copy(settled = settled)
        }
    }

    /**
     * A batch patch that replaces or clears the front cover, committed through [metadataWriter].
     * The failure kind tells the batch whether the file was changed and whether retrying can help:
     * only a file left untouched by a transient problem, or restored and verified, is retried.
     */
    private fun writeExplicitArtworkPatchLocked(
        file: File,
        song: Song,
        edits: Map<FieldKey, MetadataTextEdit>,
        artworkEdit: BatchArtworkExecutionEdit,
        baseline: AudioFileBaseline,
        onSettled: (AudioFileBaseline) -> Unit
    ): ExplicitMetadataPatchResult {
        return try {
            metadataEditValidationMessage(edits)?.let { message ->
                return ExplicitMetadataPatchResult(false, message, ExplicitPatchFailureKind.WRITE)
            }
            if (!ArtworkMetadataFileWriter.supportsExtension(file.extension)) {
                return artworkUnsupportedFormat()
            }
            containerConflict(file)?.let { return extensionMismatch(it) }
            val writer = metadataWriter ?: return ExplicitMetadataPatchResult(
                false,
                "Artwork changes are not available here, so nothing was written.",
                ExplicitPatchFailureKind.ARTWORK_UNSUPPORTED
            )
            val change = when (artworkEdit) {
                BatchArtworkExecutionEdit.Untouched -> error("Handled by the text-only path")
                BatchArtworkExecutionEdit.Clear -> FrontArtworkChange.Clear
                is BatchArtworkExecutionEdit.Replace -> {
                    val prepared = artworkEdit.artwork
                    FrontArtworkChange.Replace(
                        FrontArtworkImageData(prepared.bytes, prepared.mimeType, prepared.width, prepared.height)
                    )
                }
            }
            // Only the front cover is replaced or removed; back covers and other pictures are kept.
            val result = writer.write(
                file = file,
                identity = recoveryIdentity(song, file),
                textEdits = edits,
                change = change,
                reviewed = baseline,
                onSettled = onSettled,
                textEditsMatch = { written -> writtenTextEditsMatch(written, edits) }
            )
            result.toPatchResult(unsupported = artworkUnsupportedFormat())
        } catch (exception: Exception) {
            // Only reading and preparation throw here: the writer reports every failure, including
            // one after the music file was opened for writing, as a result.
            ExplicitMetadataPatchResult(
                false,
                exception.message ?: "Could not save metadata.",
                ExplicitPatchFailureKind.NOT_WRITTEN
            )
        } catch (error: LinkageError) {
            ExplicitMetadataPatchResult(
                false,
                error.message ?: "Could not save metadata on this device.",
                ExplicitPatchFailureKind.NOT_WRITTEN
            )
        }
    }

    /** Whether the file was changed and, by the failure kind, whether retrying can help. */
    private fun ArtworkWriteResult.toPatchResult(
        unsupported: ExplicitMetadataPatchResult
    ): ExplicitMetadataPatchResult = when (this) {
        ArtworkWriteResult.Written -> ExplicitMetadataPatchResult(true, "Metadata saved and verified.")
        ArtworkWriteResult.Restored -> ExplicitMetadataPatchResult(
            false,
            "The write could not be completed. The original file was restored and verified.",
            ExplicitPatchFailureKind.RESTORED
        )
        ArtworkWriteResult.RecoveryRequired -> ExplicitMetadataPatchResult(
            false,
            "The write could not be completed and the original file could not be restored. " +
                "A copy of the original was kept for recovery.",
            ExplicitPatchFailureKind.RECOVERY_REQUIRED
        )
        is ArtworkWriteResult.NotWritten -> when (refusal) {
            ArtworkWriteRefusal.AMBIGUOUS_FRONT_COVER,
            ArtworkWriteRefusal.NO_FRONT_COVER -> ExplicitMetadataPatchResult(
                false,
                "This file's front cover cannot be told apart from its other embedded pictures.",
                ExplicitPatchFailureKind.ARTWORK_UNSAFE
            )
            ArtworkWriteRefusal.UNREADABLE_PICTURE -> unreadableTagContent()
            ArtworkWriteRefusal.EXTENSION_MISMATCH,
            ArtworkWriteRefusal.UNSUPPORTED_FORMAT -> unsupported
            ArtworkWriteRefusal.VALUE_NOT_STORABLE -> ExplicitMetadataPatchResult(
                false,
                "This file's tags can't store one of these values exactly, so nothing was written.",
                ExplicitPatchFailureKind.VALUE_UNSUPPORTED
            )
            ArtworkWriteRefusal.VERIFICATION_FAILED -> ExplicitMetadataPatchResult(
                false,
                "The change could not be verified on a private copy, so nothing was written.",
                ExplicitPatchFailureKind.ARTWORK_UNSUPPORTED
            )
            ArtworkWriteRefusal.PLAYBACK_CONFLICT -> ExplicitMetadataPatchResult(
                false,
                "The track is playing, paused or loaded for playback, so nothing was written.",
                ExplicitPatchFailureKind.PLAYBACK_CONFLICT
            )
            ArtworkWriteRefusal.PERMISSION_DENIED -> ExplicitMetadataPatchResult(
                false,
                "The file could not be opened for writing, so nothing was written.",
                ExplicitPatchFailureKind.PERMISSION_DENIED
            )
            ArtworkWriteRefusal.FILE_CHANGED -> changedSinceReview()
            // Batches are cancelled between files, never inside one ([ArtworkMetadataFileWriter]).
            ArtworkWriteRefusal.CANCELLED,
            ArtworkWriteRefusal.WRITE_FAILED -> ExplicitMetadataPatchResult(
                false,
                "The write could not be prepared, so nothing was written.",
                ExplicitPatchFailureKind.NOT_WRITTEN
            )
        }
    }

    /** Cover embedding with an image's exact bytes, through the same journaled writes as the editors. */
    internal fun frontArtworkFiles(): FrontArtworkFiles = object : FrontArtworkFiles {
        override fun inspect(song: Song, side: AlbumArtworkSide): FrontArtworkInspection = inspectArtwork(File(song.filePath), side)

        override fun embed(
            song: Song,
            side: AlbumArtworkSide,
            artwork: FrontArtworkImageData,
            reviewed: AudioFileBaseline,
            guard: EmbeddedLyricsWriteGuard,
            onSettled: (AudioFileBaseline) -> Unit
        ): FrontArtworkEmbedResult = embedArtwork(song, side, artwork, reviewed, guard, onSettled)
    }

    private fun supportsArtwork(file: File, side: AlbumArtworkSide): Boolean = when (side) {
        AlbumArtworkSide.FRONT -> ArtworkMetadataFileWriter.supportsExtension(file.extension)
        AlbumArtworkSide.BACK -> ArtworkMetadataFileWriter.supportsBackCover(file.extension)
    }

    private fun inspectArtwork(file: File, side: AlbumArtworkSide): FrontArtworkInspection {
        // Taken before the tag is read: a change in between is then noticed when writing.
        val revision = AudioFileRevision.of(file) ?: return FrontArtworkInspection.Missing
        if (metadataWriter == null || !supportsArtwork(file, side) || containerConflict(file) != null) {
            return FrontArtworkInspection.UnsupportedFormat
        }
        if (recoveryPending(file)) return FrontArtworkInspection.RecoveryPending
        return try {
            when (side) {
                AlbumArtworkSide.FRONT -> inspectForFrontCover(file, revision)
                AlbumArtworkSide.BACK -> inspectForBackCover(file, revision)
            }
        } catch (_: Exception) {
            FrontArtworkInspection.Unreadable
        } catch (_: LinkageError) {
            FrontArtworkInspection.Unreadable
        }
    }

    private fun inspectForFrontCover(file: File, revision: AudioFileRevision): FrontArtworkInspection {
        val kind = AudioContainerKind.forExtension(file.extension) ?: return FrontArtworkInspection.UnsupportedFormat
        val tag = MetadataTagIO.readTag(file)
        if (EmbeddedPictureSafeguard.hasUnreadPictures(tag, file, kind)) return FrontArtworkInspection.AmbiguousFrontCover
        val front = tag?.let(EmbeddedFrontArtworkEditor::currentFront).orEmpty()
        return FrontArtworkInspection.Writable(
            EmbeddedTagContents.of(tag, file).baseline(revision), hasFrontCover = front.isNotEmpty()
        )
    }

    private fun inspectForBackCover(file: File, revision: AudioFileRevision): FrontArtworkInspection {
        var contents: EmbeddedTagContents? = null
        return when (val plan = EmbeddedBackArtworkEditor.plan(file) { tag -> contents = EmbeddedTagContents.of(tag, file) }) {
            is BackArtworkPlan.Place -> FrontArtworkInspection.Writable(
                (contents ?: EmbeddedTagContents.read(file)).baseline(revision),
                hasFrontCover = true,
                hasBackCover = plan.replaced.isNotEmpty()
            )
            is BackArtworkPlan.Refuse -> when (plan.reason) {
                FrontArtworkRefusal.NO_FRONT_COVER -> FrontArtworkInspection.NoFrontCover
                FrontArtworkRefusal.SELECTIVE_EDIT_UNSUPPORTED -> FrontArtworkInspection.UnsupportedFormat
                FrontArtworkRefusal.AMBIGUOUS_FRONT_COVER,
                FrontArtworkRefusal.UNREADABLE_PICTURE -> FrontArtworkInspection.AmbiguousFrontCover
            }
        }
    }

    private fun embedArtwork(
        song: Song,
        side: AlbumArtworkSide,
        artwork: FrontArtworkImageData,
        reviewed: AudioFileBaseline,
        guard: EmbeddedLyricsWriteGuard,
        onSettled: (AudioFileBaseline) -> Unit
    ): FrontArtworkEmbedResult {
        val file = File(song.filePath)
        if (!file.isFile) return FrontArtworkEmbedResult.MISSING
        val writer = metadataWriter
        if (writer == null || !supportsArtwork(file, side)) return FrontArtworkEmbedResult.UNSUPPORTED_FORMAT
        return writeLocks.acquire(file).use {
            try {
                when {
                    recoveryPending(file) -> FrontArtworkEmbedResult.RECOVERY_PENDING
                    !file.isFile -> FrontArtworkEmbedResult.MISSING
                    !reviewed.revision.matches(file) -> FrontArtworkEmbedResult.FILE_CHANGED
                    !guard.isCurrent() -> FrontArtworkEmbedResult.CANCELLED
                    alreadyHolds(file, side, artwork) -> FrontArtworkEmbedResult.UNCHANGED
                    else -> when (side) {
                        AlbumArtworkSide.FRONT -> writer.writeReviewed(
                            file = file,
                            identity = recoveryIdentity(song, file),
                            change = FrontArtworkChange.Replace(artwork),
                            reviewed = reviewed,
                            guard = guard,
                            onSettled = onSettled
                        )
                        AlbumArtworkSide.BACK -> writer.writeReviewedBack(
                            file = file,
                            identity = recoveryIdentity(song, file),
                            artwork = artwork,
                            reviewed = reviewed,
                            guard = guard,
                            onSettled = onSettled
                        )
                    }.toEmbedResult()
                }
            } catch (_: Exception) {
                // Only preparation throws here: the writer reports every failure as a result.
                FrontArtworkEmbedResult.WRITE_FAILED
            } catch (_: LinkageError) {
                FrontArtworkEmbedResult.WRITE_FAILED
            }
        }
    }

    /** Setting fields to reviewed values, through the same journaled write as the editors' text edits. */
    internal fun reviewedTextFiles(): ReviewedTextFiles = object : ReviewedTextFiles {
        override fun write(
            song: Song,
            values: Map<ReviewedMetadataField, String>,
            reviewed: AudioFileBaseline,
            guard: EmbeddedLyricsWriteGuard,
            onSettled: (AudioFileBaseline) -> Unit
        ): ReviewedTextWriteResult = writeReviewedText(song, values, reviewed, guard, onSettled)
    }

    private fun writeReviewedText(
        song: Song,
        values: Map<ReviewedMetadataField, String>,
        reviewed: AudioFileBaseline,
        guard: EmbeddedLyricsWriteGuard,
        onSettled: (AudioFileBaseline) -> Unit
    ): ReviewedTextWriteResult {
        require(values.isNotEmpty() && values.values.none(String::isBlank)) { "Reviewed values set fields and never clear them" }
        val file = File(song.filePath)
        if (!file.isFile) return ReviewedTextWriteResult.MISSING
        val writer = metadataWriter
        if (writer == null || !ArtworkMetadataFileWriter.supportsExtension(file.extension)) {
            return ReviewedTextWriteResult.UNSUPPORTED_FORMAT
        }
        val edits = values.entries.associate { (field, value) -> field.fieldKey to MetadataTextEdit(listOf(value)) }
        return writeLocks.acquire(file).use {
            try {
                when {
                    recoveryPending(file) -> ReviewedTextWriteResult.RECOVERY_PENDING
                    !file.isFile -> ReviewedTextWriteResult.MISSING
                    // What its tag held was not reviewed, or it is another file by now.
                    reviewed.metadataDigest == null || !reviewed.revision.matches(file) -> ReviewedTextWriteResult.FILE_CHANGED
                    !guard.isCurrent() -> ReviewedTextWriteResult.CANCELLED
                    containerConflict(file) != null -> ReviewedTextWriteResult.UNSUPPORTED_FORMAT
                    couldLosePictures(openToRead(file), file) -> ReviewedTextWriteResult.UNREADABLE_PICTURE
                    holdsOnly(file, values, edits) -> ReviewedTextWriteResult.UNCHANGED
                    else -> writer.writeText(
                        file = file,
                        identity = recoveryIdentity(song, file),
                        textEdits = edits,
                        reviewed = reviewed,
                        guard = guard,
                        onSettled = onSettled,
                        textEditsMatch = { written -> holdsOnly(written, values, edits) }
                    ).toReviewedTextResult()
                }
            } catch (exception: Exception) {
                // Only preparation throws here: the writer reports every failure as a result.
                if (cannotBeFollowed(file, exception)) ReviewedTextWriteResult.UNSUPPORTED_FORMAT else ReviewedTextWriteResult.WRITE_FAILED
            } catch (_: LinkageError) {
                ReviewedTextWriteResult.WRITE_FAILED
            }
        }
    }

    /**
     * Whether [file] has exactly these values for the edited fields, and no other in any place an edit
     * replaces: the tag library leaves out some repeated ones, which would then stay unnoticed.
     */
    private fun holdsOnly(file: File, values: Map<ReviewedMetadataField, String>, edits: Map<FieldKey, MetadataTextEdit>): Boolean {
        if (!writtenTextEditsMatch(file, edits)) return false
        val stored = StoredMetadataText.read(file) ?: return false
        return values.all { (field, value) ->
            stored[field].replaced == listOf(value) && stored[field].problem != StoredFieldProblem.NOT_ALL_READABLE
        }
    }

    private fun ArtworkWriteResult.toReviewedTextResult(): ReviewedTextWriteResult = when (this) {
        ArtworkWriteResult.Written -> ReviewedTextWriteResult.WRITTEN
        ArtworkWriteResult.Restored -> ReviewedTextWriteResult.RESTORED
        ArtworkWriteResult.RecoveryRequired -> ReviewedTextWriteResult.RECOVERY_REQUIRED
        is ArtworkWriteResult.NotWritten -> when (refusal) {
            ArtworkWriteRefusal.UNREADABLE_PICTURE -> ReviewedTextWriteResult.UNREADABLE_PICTURE
            ArtworkWriteRefusal.EXTENSION_MISMATCH,
            ArtworkWriteRefusal.UNSUPPORTED_FORMAT -> ReviewedTextWriteResult.UNSUPPORTED_FORMAT
            ArtworkWriteRefusal.VALUE_NOT_STORABLE -> ReviewedTextWriteResult.VALUE_NOT_STORABLE
            // No cover is edited here.
            ArtworkWriteRefusal.AMBIGUOUS_FRONT_COVER,
            ArtworkWriteRefusal.NO_FRONT_COVER,
            ArtworkWriteRefusal.VERIFICATION_FAILED -> ReviewedTextWriteResult.NOT_VERIFIED
            ArtworkWriteRefusal.PLAYBACK_CONFLICT -> ReviewedTextWriteResult.PLAYBACK_CONFLICT
            ArtworkWriteRefusal.FILE_CHANGED -> ReviewedTextWriteResult.FILE_CHANGED
            ArtworkWriteRefusal.PERMISSION_DENIED -> ReviewedTextWriteResult.PERMISSION_DENIED
            ArtworkWriteRefusal.CANCELLED -> ReviewedTextWriteResult.CANCELLED
            ArtworkWriteRefusal.WRITE_FAILED -> ReviewedTextWriteResult.WRITE_FAILED
        }
    }

    /** A file whose tag cannot be read is left to the writer, which refuses it. */
    private fun alreadyHolds(file: File, side: AlbumArtworkSide, artwork: FrontArtworkImageData): Boolean = try {
        MetadataTagIO.readTag(file)?.let { tag ->
            when (side) {
                AlbumArtworkSide.FRONT -> EmbeddedFrontArtworkEditor.alreadyHolds(tag, artwork)
                AlbumArtworkSide.BACK -> EmbeddedBackArtworkEditor.alreadyHolds(tag, artwork)
            }
        } == true
    } catch (_: Exception) {
        false
    }

    private fun ArtworkWriteResult.toEmbedResult(): FrontArtworkEmbedResult = when (this) {
        ArtworkWriteResult.Written -> FrontArtworkEmbedResult.WRITTEN
        ArtworkWriteResult.Restored -> FrontArtworkEmbedResult.RESTORED
        ArtworkWriteResult.RecoveryRequired -> FrontArtworkEmbedResult.RECOVERY_REQUIRED
        is ArtworkWriteResult.NotWritten -> when (refusal) {
            ArtworkWriteRefusal.AMBIGUOUS_FRONT_COVER -> FrontArtworkEmbedResult.AMBIGUOUS_FRONT_COVER
            ArtworkWriteRefusal.UNREADABLE_PICTURE -> FrontArtworkEmbedResult.UNREADABLE_PICTURE
            ArtworkWriteRefusal.NO_FRONT_COVER -> FrontArtworkEmbedResult.NO_FRONT_COVER
            ArtworkWriteRefusal.EXTENSION_MISMATCH,
            ArtworkWriteRefusal.UNSUPPORTED_FORMAT -> FrontArtworkEmbedResult.UNSUPPORTED_FORMAT
            // No text is edited here.
            ArtworkWriteRefusal.VALUE_NOT_STORABLE,
            ArtworkWriteRefusal.VERIFICATION_FAILED -> FrontArtworkEmbedResult.NOT_VERIFIED
            ArtworkWriteRefusal.PLAYBACK_CONFLICT -> FrontArtworkEmbedResult.PLAYBACK_CONFLICT
            ArtworkWriteRefusal.FILE_CHANGED -> FrontArtworkEmbedResult.FILE_CHANGED
            ArtworkWriteRefusal.PERMISSION_DENIED -> FrontArtworkEmbedResult.PERMISSION_DENIED
            ArtworkWriteRefusal.CANCELLED -> FrontArtworkEmbedResult.CANCELLED
            ArtworkWriteRefusal.WRITE_FAILED -> FrontArtworkEmbedResult.WRITE_FAILED
        }
    }

    private fun artworkUnsupportedFormat() = ExplicitMetadataPatchResult(
        false,
        "Artwork can't be changed safely in this file format yet, so nothing was written.",
        ExplicitPatchFailureKind.ARTWORK_UNSUPPORTED
    )

    /** The same refusal whether the patch changes artwork or only text; a retry would be refused again. */
    private fun unreadableTagContent() = ExplicitMetadataPatchResult(
        false,
        "Some of this file's tag data, which may include a picture, can't be read and could be lost, so nothing was written.",
        ExplicitPatchFailureKind.ARTWORK_UNSAFE
    )

    /** The tag an edit of [file] starts from; one too large for memory is a failed read. */
    private fun openToRead(file: File): Tag = try {
        MetadataTagIO.tagOrNew(file)
    } catch (exhausted: OutOfMemoryError) {
        throw java.io.IOException("Not enough memory to read this file's metadata.", exhausted)
    }

    /**
     * Whether writing [tag], just opened from [file] under its metadata write lock, could drop a
     * picture the tag reader did not read. Asked before [metadataForTag] and before the writer,
     * which asks again of its private copy: decoding the pictures fails on some that cannot be
     * read instead of leaving them out, and a layout the writer refuses may be due to one.
     */
    private fun couldLosePictures(tag: Tag, file: File): Boolean = try {
        AudioContainerKind.forExtension(file.extension)
            ?.let { EmbeddedPictureSafeguard.couldLosePicturesInAnyLayout(tag, file, it) } == true
    } catch (exhausted: OutOfMemoryError) {
        throw java.io.IOException("Not enough memory to check this file's pictures.", exhausted)
    }

    /**
     * Whether [file], whose tag could not be read ([failure]), is damaged or laid out in a way no write can
     * follow. Another attempt would fail as well, unlike after a failure of the storage.
     */
    private fun cannotBeFollowed(file: File, failure: Exception): Boolean {
        if (failure is AudioContainerMismatchException) return true
        val kind = AudioContainerKind.forExtension(file.extension) ?: return false
        return try {
            AudioContainerLayout.requireFollowable(file, kind)
            false
        } catch (_: AudioContainerMismatchException) {
            true
        } catch (_: Exception) {
            false
        } catch (_: OutOfMemoryError) {
            false
        }
    }

    /**
     * The text-only batch patch, committed through [metadataWriter] like one that changes artwork.
     * A file that already holds the values is left as it is.
     */
    private fun writeExplicitTextPatchLocked(
        file: File,
        song: Song,
        edits: Map<FieldKey, MetadataTextEdit>,
        baseline: AudioFileBaseline,
        onSettled: (AudioFileBaseline) -> Unit
    ): ExplicitMetadataPatchResult {
        return try {
            metadataEditValidationMessage(edits)?.let { message ->
                return ExplicitMetadataPatchResult(false, message, ExplicitPatchFailureKind.WRITE)
            }
            if (!ArtworkMetadataFileWriter.supportsExtension(file.extension)) return textUnsupportedLayout()
            containerConflict(file)?.let { return extensionMismatch(it) }
            // Opened only to read what the file holds; this target is never written.
            if (couldLosePictures(openToRead(file), file)) return unreadableTagContent()
            if (writtenTextEditsMatch(file, edits)) {
                return ExplicitMetadataPatchResult(true, "The file already holds these values.")
            }
            val writer = metadataWriter ?: return ExplicitMetadataPatchResult(
                false,
                "Metadata changes are not available here, so nothing was written.",
                ExplicitPatchFailureKind.TEXT_UNSUPPORTED
            )
            writer.writeText(
                file = file,
                identity = recoveryIdentity(song, file),
                textEdits = edits,
                reviewed = baseline,
                onSettled = onSettled,
                textEditsMatch = { written -> writtenTextEditsMatch(written, edits) }
            ).toPatchResult(unsupported = textUnsupportedLayout())
        } catch (exception: Exception) {
            // Only reading and preparation throw here, as in [writeExplicitArtworkPatchLocked].
            if (cannotBeFollowed(file, exception)) textUnsupportedLayout() else ExplicitMetadataPatchResult(
                false,
                exception.message ?: "Could not save metadata.",
                ExplicitPatchFailureKind.NOT_WRITTEN
            )
        } catch (error: LinkageError) {
            ExplicitMetadataPatchResult(
                false,
                error.message ?: "Could not save metadata on this device.",
                ExplicitPatchFailureKind.NOT_WRITTEN
            )
        }
    }

    private fun changedSinceReview() = ExplicitMetadataPatchResult(
        false,
        "The file changed after it was reviewed, so nothing was written.",
        ExplicitPatchFailureKind.FILE_CHANGED
    )

    private fun textUnsupportedLayout() = ExplicitMetadataPatchResult(
        false,
        "This file's audio and other tags can't be proven unchanged by a write, so nothing was written.",
        ExplicitPatchFailureKind.TEXT_UNSUPPORTED
    )

    private fun extensionMismatch(actual: DetectedAudioContainer) = ExplicitMetadataPatchResult(
        false,
        "This file's contents are ${actual.label}, which its extension doesn't say, so nothing was written.",
        ExplicitPatchFailureKind.EXTENSION_MISMATCH
    )

    private fun writtenTextEditsMatch(
        file: File,
        edits: Map<FieldKey, MetadataTextEdit>
    ): Boolean {
        if (edits.isEmpty()) return true

        return try {
            // Nothing is stored where there is no tag.
            val writtenTag = MetadataTagIO.readTag(file) ?: return edits.values.all { it.isClear }
            edits.all { (fieldKey, edit) ->
                if (writtenTag is WavTag) {
                    tagValuesMatch(writtenTag.getID3Tag(), fieldKey, edit.values) &&
                        (fieldKey !in wavInfoFieldKeys ||
                            tagValuesMatch(writtenTag.getInfoTag(), fieldKey, WavMetadataWriter.infoValues(edit.values)))
                } else {
                    tagValuesMatch(writtenTag, fieldKey, edit.values)
                }
            }
        } catch (_: Exception) {
            false
        } catch (_: LinkageError) {
            false
        }
    }

    private fun tagValuesMatch(
        tag: Tag,
        fieldKey: FieldKey,
        expectedValues: List<String>
    ): Boolean {
        val id3 = tag.id3v2TagOrNull()
        if (fieldKey == FieldKey.COMMENT && id3 != null) {
            // Only the comment itself: applications' values beside it are kept ([Id3Comments]).
            val comments = Id3Comments.textOf(id3).map { value -> value.trim().trimEnd('\u0000').trim() }
            return if (expectedValues.all(String::isEmpty)) comments == expectedValues
            else comments.filter(String::isNotEmpty) == expectedValues
        }
        if (fieldKey in Id3Fields.PARTS_OF_SET && id3 != null) {
            // Its frame also holds the other half, and remains if only that one is left.
            return listOfNotNull(id3.partOfSetOrNull(fieldKey)) == expectedValues
        }
        val rawValues = try {
            tag.getAll(fieldKey).map { value -> value.trim().trimEnd('\u0000').trim() }
        } catch (_: Exception) {
            emptyList()
        }
        if (expectedValues.isEmpty()) {
            // What is left under another name would be read as the field.
            if (VorbisFields.alternativeValues(tag, fieldKey).isNotEmpty()) return false
            return runCatching { !tag.hasField(fieldKey) }.getOrDefault(rawValues.isEmpty())
        }
        if (expectedValues.all(String::isEmpty)) {
            return runCatching { tag.hasField(fieldKey) }.getOrDefault(false) &&
                rawValues == expectedValues
        }
        return rawValues.filter(String::isNotEmpty) == expectedValues
    }

    private fun readReplayGainTagValue(
        tag: Tag,
        possibleFieldNames: List<String>
    ): String? {
        val directValue = readReplayGainDirectTagValue(
            tag = tag,
            possibleFieldNames = possibleFieldNames
        )

        if (directValue != null) {
            return directValue
        }

        return readReplayGainRawTagValue(
            tag = tag,
            possibleFieldNames = possibleFieldNames
        )
    }

    private fun readReplayGainDirectTagValue(
        tag: Tag,
        possibleFieldNames: List<String>
    ): String? {
        possibleFieldNames.forEach { fieldName ->
            val directValue = try {
                tag.getFirst(fieldName)
            } catch (exception: Exception) {
                ""
            }

            if (directValue.isNotBlank()) {
                return directValue
            }
        }

        return null
    }

    private fun readReplayGainRawTagValue(
        tag: Tag,
        possibleFieldNames: List<String>
    ): String? {
        val normalizedFieldNames = possibleFieldNames.map { fieldName ->
            fieldName.uppercase()
        }

        val fields = tag.getFields()

        while (fields.hasNext()) {
            val field = fields.next()
            val fieldId = field.id.orEmpty()
            val fieldContent = field.readReplayGainFieldContent()

            val combinedText = "$fieldId $fieldContent".uppercase()

            val matchingFieldName = normalizedFieldNames.firstOrNull { fieldName ->
                combinedText.contains(fieldName)
            }

            if (matchingFieldName != null && fieldContent.isNotBlank()) {
                return fieldContent
            }
        }

        return null
    }

    private fun TagField.readReplayGainFieldContent(): String {
        return if (this is TagTextField) {
            content.orEmpty()
        } else {
            toString()
        }
    }

    private fun emptyReplayGainInfo(): ReplayGainInfo {
        return ReplayGainInfo(
            trackGainDb = null,
            trackPeak = null,
            albumGainDb = null,
            albumPeak = null
        )
    }

    private fun createOptimizedArtworkImageData(
        context: Context,
        artworkUri: Uri
    ): ArtworkImageData? {
        val originalBytes = context.contentResolver.openInputStream(artworkUri)
            ?.use { inputStream ->
                inputStream.readBytes()
            }
            ?: return null

        if (originalBytes.isEmpty()) {
            return null
        }

        val boundsOptions = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }

        BitmapFactory.decodeByteArray(
            originalBytes,
            0,
            originalBytes.size,
            boundsOptions
        )

        val originalWidth = boundsOptions.outWidth
        val originalHeight = boundsOptions.outHeight

        if (originalWidth <= 0 || originalHeight <= 0) {
            return null
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(
                width = originalWidth,
                height = originalHeight,
                maxSize = MAX_ARTWORK_SIZE_PX
            )
        }

        val decodedBitmap = BitmapFactory.decodeByteArray(
            originalBytes,
            0,
            originalBytes.size,
            decodeOptions
        ) ?: return null

        val scaledBitmap = scaleBitmapIfNeeded(
            bitmap = decodedBitmap,
            maxSize = MAX_ARTWORK_SIZE_PX
        )

        if (scaledBitmap !== decodedBitmap) {
            decodedBitmap.recycle()
        }

        val outputStream = ByteArrayOutputStream()

        scaledBitmap.compress(
            Bitmap.CompressFormat.JPEG,
            ARTWORK_JPEG_QUALITY,
            outputStream
        )

        val optimizedBytes = outputStream.toByteArray()

        val width = scaledBitmap.width
        val height = scaledBitmap.height

        scaledBitmap.recycle()

        if (optimizedBytes.isEmpty()) {
            return null
        }

        return ArtworkImageData(
            bytes = optimizedBytes,
            mimeType = OPTIMIZED_ARTWORK_MIME_TYPE,
            width = width,
            height = height
        )
    }

    private fun calculateInSampleSize(
        width: Int,
        height: Int,
        maxSize: Int
    ): Int {
        var sampleSize = 1

        var sampledWidth = width
        var sampledHeight = height

        while (sampledWidth / 2 >= maxSize || sampledHeight / 2 >= maxSize) {
            sampleSize *= 2
            sampledWidth /= 2
            sampledHeight /= 2
        }

        return sampleSize
    }

    private fun scaleBitmapIfNeeded(
        bitmap: Bitmap,
        maxSize: Int
    ): Bitmap {
        val largestSide = max(bitmap.width, bitmap.height)

        if (largestSide <= maxSize) {
            return bitmap
        }

        val scale = maxSize.toFloat() / largestSide.toFloat()
        val newWidth = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val newHeight = (bitmap.height * scale).toInt().coerceAtLeast(1)

        return Bitmap.createScaledBitmap(
            bitmap,
            newWidth,
            newHeight,
            true
        )
    }

    private fun ArtworkImageData.toFrontArtwork() = FrontArtworkImageData(bytes, mimeType, width, height)

    private fun ByteArray.sha256(): String {
        val bytes = MessageDigest
            .getInstance("SHA-256")
            .digest(this)

        return bytes.joinToString("") { byte ->
            "%02x".format(byte)
        }
    }

    private data class ArtworkImageData(
        val bytes: ByteArray,
        val mimeType: String,
        val width: Int,
        val height: Int
    )

    companion object {
        private const val MAX_ARTWORK_SIZE_PX = 1000
        private const val ARTWORK_JPEG_QUALITY = 90
        private const val OPTIMIZED_ARTWORK_MIME_TYPE = "image/jpeg"

        private val replayGainTrackGainFieldNames = listOf(
            "REPLAYGAIN_TRACK_GAIN",
            "replaygain_track_gain"
        )

        private val replayGainTrackPeakFieldNames = listOf(
            "REPLAYGAIN_TRACK_PEAK",
            "replaygain_track_peak"
        )

        private val replayGainAlbumGainFieldNames = listOf(
            "REPLAYGAIN_ALBUM_GAIN",
            "replaygain_album_gain"
        )

        private val replayGainAlbumPeakFieldNames = listOf(
            "REPLAYGAIN_ALBUM_PEAK",
            "replaygain_album_peak"
        )
    }
}

/** Every extension of the containers the journaled writer can prove unchanged. */
internal val metadataWritableExtensions: Set<String> = AudioContainerKind.entries.flatMapTo(LinkedHashSet()) { it.extensions }

/** FieldKey coverage implemented by jaudiotagger's WavInfoTag in 3.0.1. */
internal val wavInfoFieldKeys = setOf(
    FieldKey.ALBUM,
    FieldKey.ARTIST,
    FieldKey.ALBUM_ARTIST,
    FieldKey.TITLE,
    FieldKey.TRACK,
    FieldKey.GENRE,
    FieldKey.COMMENT,
    FieldKey.YEAR,
    FieldKey.RECORD_LABEL,
    FieldKey.ISRC,
    FieldKey.COMPOSER,
    FieldKey.LYRICIST,
    FieldKey.ENCODER,
    FieldKey.CONDUCTOR,
    FieldKey.RATING,
    FieldKey.COPYRIGHT
)
