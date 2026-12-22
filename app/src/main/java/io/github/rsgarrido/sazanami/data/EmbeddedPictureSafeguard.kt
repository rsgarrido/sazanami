package io.github.rsgarrido.sazanami.data

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.jaudiotagger.audio.ogg.OggVorbisTagReader
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.id3.ID3v24Frames
import org.jaudiotagger.tag.id3.ID3v24Tag
import org.jaudiotagger.tag.id3.Id3SupportingTag
import org.jaudiotagger.tag.mp4.Mp4FieldKey
import org.jaudiotagger.tag.mp4.Mp4Tag
import org.jaudiotagger.tag.mp4.field.Mp4TagCoverField
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag

/**
 * Finds what the tag reader left out of a tag without failing. It skips a picture, a frame or a
 * comment it cannot read, may stop there, and only logs it: writing the tag would then drop what
 * was skipped, which could be a picture, and comparing tags as read cannot notice. Every artwork
 * write asks this first ([ArtworkMetadataFileWriter]), as do the checks before one is offered.
 */
internal object EmbeddedPictureSafeguard {
    /** Above this the tag reader stops at a Vorbis comment (jaudiotagger's `VorbisCommentReader`). */
    private const val MAX_VORBIS_COMMENT_BYTES = 10_000_000

    /**
     * Whether [file] may hold a picture that [tag], as just read from it (null for none), lacks or
     * would not write back as it is. A layout [AudioContainerLayout] cannot follow is not reported:
     * the writer refuses it as unsupported, or its verification does.
     */
    fun hasUnreadPictures(tag: Tag?, file: File, kind: AudioContainerKind): Boolean = try {
        when (kind) {
            AudioContainerKind.FLAC ->
                (tag as? FlacTag)?.images.orEmpty().size != AudioContainerLayout.read(file, kind).pictureBlocks
            AudioContainerKind.MP3 ->
                id3Unread(tag as? AbstractID3v2Tag, AudioContainerLayout.read(file, kind).id3Bytes)
            AudioContainerKind.WAV,
            AudioContainerKind.AIFF ->
                id3Unread((tag as? Id3SupportingTag)?.getID3Tag(), AudioContainerLayout.read(file, kind).id3Bytes)
            AudioContainerKind.MP4 -> {
                val covers = (tag as? Mp4Tag)?.get(Mp4FieldKey.ARTWORK).orEmpty()
                // A cover item that does not start with an image is read as one opaque field.
                covers.any { it !is Mp4TagCoverField } || AudioContainerLayout.read(file, kind).pictureBlocks > covers.size
            }
            AudioContainerKind.OGG_VORBIS ->
                vorbisCommentsSkipped(file) ||
                    (tag is VorbisCommentTag && !EmbeddedFrontArtworkEditor.vorbisPicturesReadable(tag))
        }
    } catch (_: AudioContainerMismatchException) {
        false
    }

    /** [tag] may also be a new one, made because the file's own ([id3Bytes] of content) was not read. */
    private fun id3Unread(tag: AbstractID3v2Tag?, id3Bytes: Long): Boolean {
        if (tag == null || tag.getFileReadBytes() == 0) return id3Bytes > 0
        return tag.getInvalidFrames() > 0 ||
            holdsEncryptedFrames(tag) ||
            EmbeddedPictureInventory.id3PictureFrames(tag).any { EmbeddedPictureInventory.fromId3Frame(it) == null }
    }

    /**
     * An encrypted picture is not listed with the others, and is not written back as it was. In
     * ID3v2.4 the reader also loses its place after any encrypted frame, and with it what follows.
     */
    private fun holdsEncryptedFrames(tag: AbstractID3v2Tag): Boolean {
        val identifiers = if (tag is ID3v24Tag) {
            ID3v24Frames.getInstanceOf().getSupportedFrames()
        } else {
            setOf(EmbeddedPictureInventory.id3PictureFrameId(tag))
        }
        return identifiers.any { !tag.getEncryptedFrame(it).isNullOrEmpty() }
    }

    /** Whether the tag reader stops before the last comment, at one too long for it or for the comment header. */
    private fun vorbisCommentsSkipped(file: File): Boolean {
        val packet = RandomAccessFile(file, "r").use { OggVorbisTagReader().readRawPacketData(it) }
        val header = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN)
        fun skip(limit: Int): Boolean {
            if (header.remaining() < Int.SIZE_BYTES) return false
            val length = header.getInt()
            if (length < 0 || length > minOf(limit, header.remaining())) return false
            header.position(header.position() + length)
            return true
        }
        if (!skip(Int.MAX_VALUE) || header.remaining() < Int.SIZE_BYTES) return true
        val comments = header.getInt()
        for (index in 0 until comments) if (!skip(MAX_VORBIS_COMMENT_BYTES)) return true
        return false
    }
}
