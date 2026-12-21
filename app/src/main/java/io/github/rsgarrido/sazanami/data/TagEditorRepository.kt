package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.audio.wav.WavOptions
import org.jaudiotagger.audio.wav.WavSaveOptions
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.mp4.Mp4Tag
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
 * [recoveryPending] answers whether an interrupted journaled write (embedded lyrics or artwork)
 * to a file is unresolved ([EmbeddedLyricsRecovery.isPending]); such a file is not modified until
 * it is resolved, so the kept copy stays a faithful copy of the original.
 *
 * Edits that change embedded artwork are committed by [artworkWriter] through the shared journaled
 * commit (verified in a private copy, written under the playback fence, restored or kept for
 * recovery on failure). Without one, artwork changes are refused and nothing is written. Text-only
 * edits keep their direct write.
 */
class TagEditorRepository internal constructor(
    private val recoveryPending: (File) -> Boolean,
    private val artworkWriter: ArtworkMetadataFileWriter? = null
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

        val result = metadataReader.readOrNull(file)
        return result?.metadata?.toEditableSongTags(
            song = song,
            capabilities = result.format.editorCapabilities()
        ) ?: AudioMetadata().toEditableSongTags(
            song = song,
            capabilities = file.extension.toAudioMetadataFormat().editorCapabilities()
        )
    }

    fun readReplayGainTags(song: Song): ReplayGainInfo {
        val file = File(song.filePath)

        if (!file.exists()) {
            return emptyReplayGainInfo()
        }

        return try {
            val audioFile = AudioFileIO.read(file)
            val tag = audioFile.tag ?: return emptyReplayGainInfo()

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

    fun writeTags(
        song: Song,
        editedTags: EditableSongTags
    ): TagEditorResult {
        val file = File(song.filePath)

        if (!file.exists()) {
            return TagEditorResult(TagEditorOutcome.FILE_MISSING)
        }

        return writeLocks.acquire(file).use {
            if (recoveryPending(file)) return@use TagEditorResult(TagEditorOutcome.RECOVERY_PENDING)
            writeTagsLocked(file, song, editedTags)
        }
    }

    private fun writeTagsLocked(
        file: File,
        song: Song,
        editedTags: EditableSongTags
    ): TagEditorResult {
        return try {
            val writeTarget = MetadataTagIO.openForWrite(file)
            val tag = writeTarget.tag
            val originalTags = metadataForTag(tag).toEditableSongTags(song)
            val edits = editedTags.changedFieldsFrom(originalTags)

            if (metadataEditValidationMessage(edits) != null) {
                return TagEditorResult(TagEditorOutcome.INVALID_BPM)
            }

            if (edits.isEmpty()) {
                return TagEditorResult(TagEditorOutcome.NO_CHANGES)
            }

            applyMetadataTextEdits(
                tag = tag,
                edits = edits
            )

            writeTarget.write()

            if (!writtenTextEditsMatch(file, edits)) {
                return TagEditorResult(TagEditorOutcome.TAG_VERIFICATION_FAILED)
            }

            TagEditorResult(TagEditorOutcome.SAVED)
        } catch (exception: Exception) {
            tagWriteFailure(exception)
        } catch (error: LinkageError) {
            tagWriteFailure(error)
        }
    }

    fun writeTagsAndArtwork(
        context: Context,
        song: Song,
        editedTags: EditableSongTags,
        artworkUri: Uri?
    ): TagEditorResult {
        val audioFileOnDisk = File(song.filePath)

        if (!audioFileOnDisk.exists()) {
            return TagEditorResult(TagEditorOutcome.FILE_MISSING)
        }

        return writeLocks.acquire(audioFileOnDisk).use {
            if (recoveryPending(audioFileOnDisk)) return@use TagEditorResult(TagEditorOutcome.RECOVERY_PENDING)
            if (artworkUri != null) {
                writeTagsWithArtworkLocked(context, audioFileOnDisk, song, editedTags, artworkUri)
            } else {
                writeTagsAndArtworkLocked(audioFileOnDisk, song, editedTags, artworkUri)
            }
        }
    }

    /**
     * An edit that replaces the front cover: committed through [artworkWriter], so the music file
     * is only modified by bytes verified in a private copy, and a failed write is restored or kept
     * for recovery. Each result says whether the file was changed.
     */
    private fun writeTagsWithArtworkLocked(
        context: Context,
        audioFileOnDisk: File,
        song: Song,
        editedTags: EditableSongTags,
        artworkUri: Uri
    ): TagEditorResult {
        return try {
            if (EmbeddedLyricsFileFormat.forExtension(audioFileOnDisk.extension) == null) {
                return TagEditorResult(TagEditorOutcome.ARTWORK_FORMAT_UNSUPPORTED)
            }
            val writer = artworkWriter ?: return TagEditorResult(TagEditorOutcome.ARTWORK_NOT_SAVED)
            // Opened only to read the current values; this target is never written.
            val originalTags = metadataForTag(MetadataTagIO.openForWrite(audioFileOnDisk).tag).toEditableSongTags(song)
            val edits = editedTags.changedFieldsFrom(originalTags)

            if (metadataEditValidationMessage(edits) != null) {
                return TagEditorResult(TagEditorOutcome.INVALID_BPM)
            }

            val optimizedArtwork = createOptimizedArtworkImageData(
                context = context,
                artworkUri = artworkUri
            ) ?: return TagEditorResult(TagEditorOutcome.ARTWORK_UNREADABLE)

            // Only the front cover is replaced; back covers and other pictures are kept.
            val result = writer.write(
                file = audioFileOnDisk,
                identity = recoveryIdentity(song, audioFileOnDisk),
                textEdits = edits,
                change = FrontArtworkChange.Replace(optimizedArtwork.toFrontArtwork()),
                textEditsMatch = { written -> writtenTextEditsMatch(written, edits) }
            )
            when (result) {
                ArtworkWriteResult.Written -> TagEditorResult(TagEditorOutcome.SAVED_WITH_ARTWORK)
                ArtworkWriteResult.Restored -> TagEditorResult(TagEditorOutcome.ARTWORK_RESTORED)
                ArtworkWriteResult.RecoveryRequired -> TagEditorResult(TagEditorOutcome.ARTWORK_RECOVERY_REQUIRED)
                is ArtworkWriteResult.NotWritten -> TagEditorResult(
                    when (result.refusal) {
                        ArtworkWriteRefusal.AMBIGUOUS_FRONT_COVER -> TagEditorOutcome.ARTWORK_AMBIGUOUS
                        ArtworkWriteRefusal.UNSUPPORTED_FORMAT -> TagEditorOutcome.ARTWORK_FORMAT_UNSUPPORTED
                        ArtworkWriteRefusal.VERIFICATION_FAILED -> TagEditorOutcome.ARTWORK_NOT_VERIFIED
                        ArtworkWriteRefusal.PLAYBACK_CONFLICT -> TagEditorOutcome.ARTWORK_IN_USE
                        ArtworkWriteRefusal.PERMISSION_DENIED -> TagEditorOutcome.PERMISSION_DENIED
                        ArtworkWriteRefusal.FILE_CHANGED,
                        ArtworkWriteRefusal.WRITE_FAILED -> TagEditorOutcome.ARTWORK_NOT_SAVED
                    }
                )
            }
        } catch (exception: Exception) {
            // Only reading and preparation throw here: the writer reports every failure, including
            // one after the music file was opened for writing, as a result.
            tagWriteFailure(exception)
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

    /** The text-only save ([artworkUri] is null here); artwork changes use [writeTagsWithArtworkLocked]. */
    private fun writeTagsAndArtworkLocked(
        audioFileOnDisk: File,
        song: Song,
        editedTags: EditableSongTags,
        artworkUri: Uri?
    ): TagEditorResult {
        return try {
            val writeTarget = MetadataTagIO.openForWrite(audioFileOnDisk)
            val tag = writeTarget.tag
            val originalTags = metadataForTag(tag).toEditableSongTags(song)
            val edits = editedTags.changedFieldsFrom(originalTags)

            if (metadataEditValidationMessage(edits) != null) {
                return TagEditorResult(TagEditorOutcome.INVALID_BPM)
            }

            if (edits.isEmpty() && artworkUri == null) {
                return TagEditorResult(TagEditorOutcome.NO_CHANGES)
            }

            applyMetadataTextEdits(
                tag = tag,
                edits = edits
            )

            writeTarget.write()

            if (!writtenTextEditsMatch(audioFileOnDisk, edits)) {
                return TagEditorResult(TagEditorOutcome.TAG_VERIFICATION_FAILED)
            }

            TagEditorResult(
                if (artworkUri == null) TagEditorOutcome.SAVED else TagEditorOutcome.SAVED_WITH_ARTWORK
            )
        } catch (exception: Exception) {
            tagWriteFailure(exception)
        } catch (error: LinkageError) {
            tagWriteFailure(error)
        }
    }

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

    private fun metadataForTag(tag: Tag): AudioMetadata = if (tag is WavTag) {
        readWavMetadata(tag).metadata
    } else {
        tag.toAudioMetadata()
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

    internal fun writeExplicitMetadataPatch(
        context: Context,
        song: Song,
        edits: Map<FieldKey, MetadataTextEdit>,
        artworkEdit: BatchArtworkExecutionEdit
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
            if (artworkEdit == BatchArtworkExecutionEdit.Untouched) {
                writeExplicitMetadataPatchLocked(file, edits)
            } else {
                writeExplicitArtworkPatchLocked(file, song, edits, artworkEdit)
            }
        }
    }

    /**
     * A batch patch that replaces or clears the front cover, committed through [artworkWriter].
     * The failure kind tells the batch whether the file was changed and whether retrying can help:
     * only a file left untouched by a transient problem, or restored and verified, is retried.
     */
    private fun writeExplicitArtworkPatchLocked(
        file: File,
        song: Song,
        edits: Map<FieldKey, MetadataTextEdit>,
        artworkEdit: BatchArtworkExecutionEdit
    ): ExplicitMetadataPatchResult {
        return try {
            metadataEditValidationMessage(edits)?.let { message ->
                return ExplicitMetadataPatchResult(false, message, ExplicitPatchFailureKind.WRITE)
            }
            if (EmbeddedLyricsFileFormat.forExtension(file.extension) == null) {
                return artworkUnsupportedFormat()
            }
            val writer = artworkWriter ?: return ExplicitMetadataPatchResult(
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
                textEditsMatch = { written -> writtenTextEditsMatch(written, edits) }
            )
            when (result) {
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
                is ArtworkWriteResult.NotWritten -> when (result.refusal) {
                    ArtworkWriteRefusal.AMBIGUOUS_FRONT_COVER -> ExplicitMetadataPatchResult(
                        false,
                        "This file's front cover cannot be told apart from its other embedded pictures.",
                        ExplicitPatchFailureKind.ARTWORK_UNSAFE
                    )
                    ArtworkWriteRefusal.UNSUPPORTED_FORMAT -> artworkUnsupportedFormat()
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
                    ArtworkWriteRefusal.FILE_CHANGED -> ExplicitMetadataPatchResult(
                        false,
                        "The file changed while the write was prepared, so nothing was written.",
                        ExplicitPatchFailureKind.NOT_WRITTEN
                    )
                    ArtworkWriteRefusal.WRITE_FAILED -> ExplicitMetadataPatchResult(
                        false,
                        "The write could not be prepared, so nothing was written.",
                        ExplicitPatchFailureKind.NOT_WRITTEN
                    )
                }
            }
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

    private fun artworkUnsupportedFormat() = ExplicitMetadataPatchResult(
        false,
        "Artwork can't be changed safely in this file format yet, so nothing was written.",
        ExplicitPatchFailureKind.ARTWORK_UNSUPPORTED
    )

    /** The text-only batch patch, written directly as before. */
    private fun writeExplicitMetadataPatchLocked(
        file: File,
        edits: Map<FieldKey, MetadataTextEdit>
    ): ExplicitMetadataPatchResult {
        return try {
            metadataEditValidationMessage(edits)?.let { message ->
                return ExplicitMetadataPatchResult(
                    false,
                    message,
                    ExplicitPatchFailureKind.WRITE
                )
            }
            val writeTarget = MetadataTagIO.openForWrite(file)
            val tag = writeTarget.tag
            applyMetadataTextEdits(tag, edits)
            writeTarget.write()
            if (!writtenTextEditsMatch(file, edits)) {
                return ExplicitMetadataPatchResult(
                    false,
                    "Metadata was written but could not be verified.",
                    ExplicitPatchFailureKind.VERIFICATION
                )
            }
            ExplicitMetadataPatchResult(true, "Metadata saved and verified.")
        } catch (exception: Exception) {
            ExplicitMetadataPatchResult(
                false,
                exception.message ?: "Could not save metadata.",
                ExplicitPatchFailureKind.WRITE
            )
        } catch (error: LinkageError) {
            ExplicitMetadataPatchResult(
                false,
                error.message ?: "Could not save metadata on this device.",
                ExplicitPatchFailureKind.WRITE
            )
        }
    }

    private fun writtenTextEditsMatch(
        file: File,
        edits: Map<FieldKey, MetadataTextEdit>
    ): Boolean {
        if (edits.isEmpty()) return true

        return try {
            val writtenTag = MetadataTagIO.readTag(file) ?: return false
            edits.all { (fieldKey, edit) ->
                if (writtenTag is WavTag) {
                    tagValuesMatch(writtenTag.getID3Tag(), fieldKey, edit.values) &&
                        (fieldKey !in wavInfoFieldKeys ||
                            tagValuesMatch(writtenTag.getInfoTag(), fieldKey, edit.values))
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
        val rawValues = try {
            tag.getAll(fieldKey).map { value -> value.trim().trimEnd('\u0000').trim() }
        } catch (_: Exception) {
            emptyList()
        }
        if (expectedValues.isEmpty()) {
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

internal val metadataWritableExtensions = setOf(
    "mp3",
    "flac",
    "m4a",
    "mp4",
    "ogg",
    "wav",
    "aif",
    "aiff"
)

internal fun applyMetadataTextEdits(
    tag: Tag,
    edits: Map<FieldKey, MetadataTextEdit>
) {
    if (tag is WavTag) {
        // An explicit WAV edit intentionally updates both common representations when the field
        // exists in INFO. Only requested fields are synchronized; unrelated conflicts survive.
        edits.forEach { (fieldKey, value) ->
            applyMetadataTextEdit(tag.getID3Tag(), fieldKey, value)
            if (fieldKey in wavInfoFieldKeys) {
                applyMetadataTextEdit(tag.getInfoTag(), fieldKey, value)
            }
        }
    } else {
        edits.forEach { (fieldKey, value) ->
            applyMetadataTextEdit(tag, fieldKey, value)
        }
    }

}

private fun applyMetadataTextEdit(tag: Tag, fieldKey: FieldKey, edit: MetadataTextEdit) {
    if (tag is Mp4Tag && fieldKey in mp4PairedFieldKeys && !edit.isClear) {
        // MP4 merges each half into the existing trkn/disk atom. Deleting first would discard
        // the untouched track/disc number or total before Jaudiotagger can preserve it.
        tag.setField(fieldKey, edit.values.single())
        return
    }

    if (edit.isClear) {
        tag.deleteField(fieldKey)
        return
    }

    if (fieldKey !in multiValueFieldKeys) {
        tag.deleteField(fieldKey)
        tag.setField(fieldKey, edit.values.single())
        return
    }

    tag.deleteField(fieldKey)
    tag.setField(fieldKey, edit.values.first())
    edit.values.drop(1).forEach { value ->
        tag.addField(fieldKey, value)
    }
}

private val mp4PairedFieldKeys = setOf(
    FieldKey.TRACK,
    FieldKey.TRACK_TOTAL,
    FieldKey.DISC_NO,
    FieldKey.DISC_TOTAL
)

private val multiValueFieldKeys = setOf(
    FieldKey.ARTIST,
    FieldKey.ALBUM_ARTIST,
    FieldKey.GENRE,
    FieldKey.COMPOSER
)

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
