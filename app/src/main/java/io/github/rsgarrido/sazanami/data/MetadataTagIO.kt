package io.github.rsgarrido.sazanami.data

import org.jaudiotagger.audio.AudioFile
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.audio.exceptions.CannotReadException
import org.jaudiotagger.audio.exceptions.NoReadPermissionsException
import org.jaudiotagger.audio.mp4.Mp4TagReader
import org.jaudiotagger.audio.mp4.Mp4TagWriter
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagException
import org.jaudiotagger.tag.aiff.AiffTag
import org.jaudiotagger.tag.id3.ID3v22Tag
import org.jaudiotagger.tag.id3.ID3v23Tag
import org.jaudiotagger.tag.id3.ID3v24Tag
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Reads and writes tags while avoiding MP4 audio-header parsing for metadata-only operations.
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

    fun openForWrite(file: File): MetadataTagWriteTarget {
        if (file.isMp4FamilyMetadataFile()) {
            val tag = readMp4Tag(file)
            return MetadataTagWriteTarget(tag) {
                try {
                    Mp4TagWriter(file.toString()).write(tag, file.toPath())
                } catch (exception: Exception) {
                    logger.log(
                        Level.WARNING,
                        "Could not write MP4 metadata to ${file.absolutePath}",
                        exception
                    )
                    throw MetadataTagIOException(
                        "Could not save this file's metadata.",
                        exception
                    )
                }
            }
        }

        val audioFile = try {
            AudioFileIO.read(file)
        } catch (failure: CannotReadException) {
            return MetadataTagWriteTarget(tagAroundUndefinedBlocks(file, file.extension, failure)) {
                throw AudioContainerMismatchException("The tag library cannot write this file")
            }
        }
        // Completes the tag the next call returns.
        tagOf(audioFile)
        return MetadataTagWriteTarget(audioFile.tagOrCreateAndSetDefault) {
            AudioFileIO.write(audioFile)
        }
    }

    private fun readMp4Tag(file: File): Tag = try {
        Mp4TagReader().read(file.toPath())
    } catch (exception: Exception) {
        logger.log(
            Level.WARNING,
            "Could not read MP4 metadata from ${file.absolutePath}",
            exception
        )
        throw MetadataTagIOException(
            "Could not read this file's metadata.",
            exception
        )
    }
}

internal class MetadataTagWriteTarget(
    val tag: Tag,
    private val writeAction: () -> Unit
) {
    fun write() = writeAction()
}

private class MetadataTagIOException(
    message: String,
    cause: Exception
) : Exception(message, cause)

private fun File.isMp4FamilyMetadataFile(): Boolean =
    extension.toAudioMetadataFormat() == AudioMetadataFormat.MP4
