package io.github.rsgarrido.sazanami.data

import org.jaudiotagger.audio.AudioFile
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.audio.exceptions.CannotReadException
import org.jaudiotagger.audio.exceptions.NoReadPermissionsException
import org.jaudiotagger.audio.mp4.Mp4TagReader
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagException
import org.jaudiotagger.tag.aiff.AiffTag
import org.jaudiotagger.tag.id3.ID3v22Tag
import org.jaudiotagger.tag.id3.ID3v23Tag
import org.jaudiotagger.tag.id3.ID3v24Tag
import org.jaudiotagger.tag.mp4.Mp4Tag
import org.jaudiotagger.tag.mp4.field.Mp4TagTextField
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Reads tags while avoiding MP4 audio-header parsing for metadata-only operations. The tag library
 * only ever reads music files: no tag is written with it, as it does not keep all that a file holds.
 */
internal object MetadataTagIO {
    private val logger = Logger.getLogger(MetadataTagIO::class.java.name)

    fun readTag(file: File): Tag? = if (file.isMp4FamilyMetadataFile()) {
        readMp4Tag(file)
    } else {
        try {
            tagOf(AudioFileIO.read(file))
        } catch (failure: CannotReadException) {
            tagAroundUndefinedBlocks(file, file.extension, failure)
        }
    }

    fun readTag(file: File, extension: String): Tag? = if (
        extension.toAudioMetadataFormat() == AudioMetadataFormat.MP4
    ) {
        readMp4Tag(file)
    } else {
        // Explicit extension also supports read-only /proc/self/fd paths without a suffix.
        try {
            tagOf(AudioFileIO.readAs(file, extension.lowercase(java.util.Locale.ROOT)))
        } catch (failure: CannotReadException) {
            tagAroundUndefinedBlocks(file, extension, failure)
        }
    }

    /** The library fails on a FLAC file with a metadata block of an undefined type; its tag is then read around those. */
    private fun tagAroundUndefinedBlocks(file: File, extension: String, failure: CannotReadException): Tag {
        if (failure is NoReadPermissionsException || extension.toAudioMetadataFormat() != AudioMetadataFormat.FLAC) throw failure
        return FlacBlocks.tagAroundUndefinedBlocks(file) ?: throw failure
    }

    /**
     * The tag the library read from [audioFile]. It reads an AIFF file's ID3 chunk only under the
     * identifier `ID3 `; a lone one named `id3 `, as in WAV files, is read here into the same tag.
     */
    fun tagOf(audioFile: AudioFile): Tag? = audioFile.tag.also { tag ->
        if (tag is AiffTag && !tag.isExistingId3Tag()) readLowercaseId3Chunk(audioFile.file, tag)
    }

    private fun readLowercaseId3Chunk(file: File, tag: AiffTag) {
        val chunk = tag.getChunkSummaryList().singleOrNull { it.getChunkId() == "id3 " } ?: return
        if (chunk.getChunkSize() !in ID3_HEADER_BYTES..MAX_ID3_CHUNK_BYTES) return
        val body = ByteArray(chunk.getChunkSize().toInt())
        RandomAccessFile(file, "r").use { input ->
            input.seek(chunk.getFileStartLocation() + IffChunk.HEADER_BYTES)
            input.readFully(body)
        }
        val buffer = ByteBuffer.wrap(body)
        val id3 = try {
            when (body[ID3_VERSION_BYTE].toInt()) {
                2 -> ID3v22Tag(buffer, file.name)
                3 -> ID3v23Tag(buffer, file.name)
                4 -> ID3v24Tag(buffer, file.name)
                else -> return
            }
        } catch (exception: TagException) {
            // Left unread, as the library leaves one: no edit is written over it ([EmbeddedPictureSafeguard]).
            logger.log(Level.INFO, "Could not read the ID3 chunk of ${file.absolutePath}", exception)
            return
        }
        tag.setID3Tag(id3)
        tag.setExistingId3Tag(true)
    }

    private const val ID3_HEADER_BYTES = 10L
    private const val ID3_VERSION_BYTE = 3

    /** The largest tag an ID3v2 header can describe. */
    private const val MAX_ID3_CHUNK_BYTES = 0x0fffffffL + ID3_HEADER_BYTES

    /** The tag of [file], or a new one for a file that has none: what an edit starts from. */
    fun tagOrNew(file: File): Tag {
        if (file.isMp4FamilyMetadataFile()) return readMp4Tag(file)
        val audioFile = try {
            AudioFileIO.read(file)
        } catch (failure: CannotReadException) {
            return tagAroundUndefinedBlocks(file, file.extension, failure)
        }
        // Completes the tag the next call returns.
        tagOf(audioFile)
        return audioFile.tagOrCreateAndSetDefault
    }

    private fun readMp4Tag(file: File): Tag = try {
        Mp4TagReader().read(file.toPath()).also { addFurtherTexts(it, file) }
    } catch (exception: Exception) {
        logger.log(
            Level.WARNING,
            "Could not read MP4 metadata from ${file.absolutePath}",
            exception
        )
        // Not a failure of the storage: the library cannot make anything of an item, and never will.
        if (exception is RuntimeException) throw AudioContainerMismatchException("MP4 items the tag reader cannot read")
        throw MetadataTagIOException(
            "Could not read this file's metadata.",
            exception
        )
    }

    /** The library keeps one value of an item with several; the others are listed here as fields of their own. */
    private fun addFurtherTexts(tag: Mp4Tag, file: File) {
        val texts = try {
            AudioContainerLayout.mp4FurtherTexts(file)
        } catch (failure: IOException) {
            // The library made something of it; writing refuses what cannot be followed.
            logger.log(Level.FINE, "Could not follow the MP4 items of ${file.absolutePath}", failure)
            return
        }
        texts.forEach { (item, value) ->
            if (tag.getFields(item).any { it is Mp4TagTextField }) tag.addField(Mp4TagTextField(item, value))
        }
    }
}

private class MetadataTagIOException(
    message: String,
    cause: Exception
) : Exception(message, cause)

private fun File.isMp4FamilyMetadataFile(): Boolean =
    extension.toAudioMetadataFormat() == AudioMetadataFormat.MP4
