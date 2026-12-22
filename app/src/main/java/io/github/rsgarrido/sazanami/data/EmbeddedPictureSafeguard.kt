package io.github.rsgarrido.sazanami.data

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.jaudiotagger.audio.iff.ChunkSummary
import org.jaudiotagger.audio.ogg.OggVorbisTagReader
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.aiff.AiffTag
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.id3.ID3v24Frames
import org.jaudiotagger.tag.id3.ID3v24Tag
import org.jaudiotagger.tag.id3.Id3SupportingTag
import org.jaudiotagger.tag.mp4.Mp4FieldKey
import org.jaudiotagger.tag.mp4.Mp4Tag
import org.jaudiotagger.tag.mp4.field.Mp4TagCoverField
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag
import org.jaudiotagger.tag.wav.WavTag

/**
 * Finds what the tag reader left out of a tag without failing. It skips a picture, a frame or a
 * comment it cannot read, may stop there, and only logs it: writing the tag would then drop what
 * was skipped, which could be a picture, and comparing tags as read cannot notice. Every write to
 * a music file asks this first: artwork ([ArtworkMetadataFileWriter]), lyrics
 * ([EmbeddedLyricsFileWriter]) and text metadata ([TagEditorRepository]), as do the checks before
 * an artwork or lyrics write is offered.
 */
internal object EmbeddedPictureSafeguard {
    /** Above this the tag reader stops at a Vorbis comment (jaudiotagger's `VorbisCommentReader`). */
    private const val MAX_VORBIS_COMMENT_BYTES = 10_000_000

    private const val ID3_HEADER_BYTES = 10L

    /**
     * Whether [file] may hold a picture that [tag], as just read from it (null for none), lacks or
     * would not write back as it is. A layout [AudioContainerLayout] cannot follow is not reported:
     * the writer refuses it as unsupported, or its verification does.
     */
    fun hasUnreadPictures(tag: Tag?, file: File, kind: AudioContainerKind): Boolean = try {
        unread(tag, file, kind) {
            val layout = AudioContainerLayout.read(file, kind)
            AudioTagContents(pictures = layout.pictureBlocks, id3Bytes = layout.id3Bytes)
        }
    } catch (_: AudioContainerMismatchException) {
        false
    }

    /**
     * The same question before a text edit is offered to the writer, for a layout
     * [AudioContainerLayout] cannot follow as well: it is examined as far as possible, so a file
     * that holds something unreadable is refused for that and not for its layout. An unusual layout
     * alone is not reported. A further ID3 tag, which the tag writer drops or leaves behind without
     * the tag reader having read it, is.
     */
    fun couldLosePicturesInAnyLayout(tag: Tag?, file: File, kind: AudioContainerKind): Boolean =
        unread(tag, file, kind) {
            val contents = AudioContainerLayout.tagContents(file, kind)
            // The tag reader also finds chunks after one that lacks its pad byte.
            val chunks = when (tag) {
                is WavTag -> tag.getChunkSummaryList()
                is AiffTag -> tag.getChunkSummaryList()
                else -> emptyList<ChunkSummary>()
            }.filter { it.getChunkId().equals("ID3 ", ignoreCase = true) && it.getChunkSize() > ID3_HEADER_BYTES }
            contents.copy(
                id3Tags = maxOf(contents.id3Tags, chunks.size),
                id3Bytes = maxOf(contents.id3Bytes, chunks.sumOf { it.getChunkSize() - ID3_HEADER_BYTES })
            )
        }

    private fun unread(tag: Tag?, file: File, kind: AudioContainerKind, contents: () -> AudioTagContents): Boolean = when (kind) {
        AudioContainerKind.FLAC -> (tag as? FlacTag)?.images.orEmpty().size != contents().pictures
        AudioContainerKind.MP3 -> id3Unread(tag as? AbstractID3v2Tag, contents())
        AudioContainerKind.WAV,
        AudioContainerKind.AIFF -> id3Unread((tag as? Id3SupportingTag)?.getID3Tag(), contents())
        AudioContainerKind.MP4 -> {
            val covers = (tag as? Mp4Tag)?.get(Mp4FieldKey.ARTWORK).orEmpty()
            // A cover item that does not start with an image is read as one opaque field.
            covers.any { it !is Mp4TagCoverField } || contents().pictures > covers.size
        }
        AudioContainerKind.OGG_VORBIS ->
            vorbisCommentsSkipped(file) ||
                (tag is VorbisCommentTag && !EmbeddedFrontArtworkEditor.vorbisPicturesReadable(tag))
    }

    /** [tag] may also be a new one, made because the file's own (with [contents]) was not read. */
    private fun id3Unread(tag: AbstractID3v2Tag?, contents: AudioTagContents): Boolean {
        if (tag == null || tag.getFileReadBytes() == 0) return contents.id3Bytes > 0
        return contents.id3Tags > 1 ||
            tag.getInvalidFrames() > 0 ||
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
