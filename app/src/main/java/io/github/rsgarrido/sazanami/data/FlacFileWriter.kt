package io.github.rsgarrido.sazanami.data

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.jaudiotagger.audio.flac.metadatablock.MetadataBlockDataPicture
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentReader
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag

/** A metadata block whose body of [size] bytes is at [body]. */
internal class FlacBlock(val type: Int, val body: Long, val size: Int)

/**
 * The metadata blocks of an open FLAC file, in order. They are followed here on their own and not
 * through [AudioContainerLayout], so that verifying a rewritten file with it is independent of how
 * it was made.
 */
internal class FlacBlocks(private val input: RandomAccessFile) {
    /** Where the stream marker is: after the ID3v2 tag some applications put before it. */
    val streamStart: Long = streamStart()
    val all: List<FlacBlock>

    /** The end of the last block. */
    val audioStart: Long

    init {
        val blocks = mutableListOf<FlacBlock>()
        var position = streamStart + MARKER_BYTES
        do {
            if (input.length() - position < HEADER_BYTES) throw AudioContainerMismatchException("Unterminated FLAC metadata")
            input.seek(position)
            val header = input.readInt()
            val block = FlacBlock(header ushr 24 and 0x7f, position + HEADER_BYTES, header and MAX_BLOCK_BYTES)
            position = block.body + block.size
            if (position > input.length()) throw AudioContainerMismatchException("Truncated FLAC metadata")
            blocks += block
        } while (header >= 0)
        if (blocks.first().type != STREAM_INFO) throw AudioContainerMismatchException("FLAC without stream info")
        all = blocks
        audioStart = position
    }

    /** The one comment block, or null; which of several applies is not certain. */
    fun comments(): FlacBlock? {
        val found = all.filter { it.type == VORBIS_COMMENT }
        if (found.size > 1) throw AudioContainerMismatchException("Several FLAC comment blocks")
        return found.firstOrNull()
    }

    fun body(block: FlacBlock): ByteArray {
        input.seek(block.body)
        return ByteArray(block.size).also { input.readFully(it) }
    }

    /** Padding is only space; a block of that type that holds something is kept like any other. */
    fun isSpace(block: FlacBlock): Boolean = block.type == PADDING && body(block).all { it == 0.toByte() }

    private fun streamStart(): Long {
        val header = ByteArray(ID3_HEADER_BYTES)
        if (input.length() < header.size) throw AudioContainerMismatchException("Not native FLAC")
        input.seek(0)
        input.readFully(header)
        var start = 0L
        if (String(header, 0, 3, Charsets.ISO_8859_1) == "ID3") {
            start = (6 until 10).fold(0L) { size, index -> (size shl 7) or (header[index].toLong() and 0x7f) } + header.size
            if (start > input.length() - MARKER_BYTES) throw AudioContainerMismatchException("Truncated ID3v2 tag")
        }
        input.seek(start)
        if (input.readInt() != MARKER) throw AudioContainerMismatchException("Not native FLAC")
        return start
    }

    companion object {
        const val STREAM_INFO = 0
        const val PADDING = 1
        const val VORBIS_COMMENT = 4
        const val PICTURE = 6

        /** The last block type that is defined. The tag library fails on a file with any later one. */
        private const val LAST_DEFINED = PICTURE

        const val HEADER_BYTES = 4
        const val MARKER_BYTES = 4
        const val MAX_BLOCK_BYTES = 0xffffff
        private const val MARKER = 0x664c6143
        private const val ID3_HEADER_BYTES = 10

        /**
         * The tag of a FLAC file with blocks of an undefined type, read as the tag library reads one
         * without them; null for any other file. Nothing is made of those blocks.
         */
        fun tagAroundUndefinedBlocks(file: File): FlacTag? = RandomAccessFile(file, "r").use { input ->
            val blocks = try {
                FlacBlocks(input)
            } catch (_: AudioContainerMismatchException) {
                return null
            }
            if (blocks.all.none { it.type > LAST_DEFINED }) return null
            val comments = blocks.all.lastOrNull { it.type == VORBIS_COMMENT }
                ?.let { VorbisCommentReader().read(blocks.body(it), false, file.toPath()) }
            val pictures = ArrayList<MetadataBlockDataPicture>()
            blocks.all.filter { it.type == PICTURE }.forEach { block ->
                try {
                    pictures += MetadataBlockDataPicture(ByteBuffer.wrap(blocks.body(block)))
                } catch (_: Exception) {
                    // Left out, as the library does; [EmbeddedPictureSafeguard] notices.
                }
            }
            FlacTag(comments ?: VorbisCommentTag.createNewTag(), pictures)
        }
    }
}

/**
 * Writes edited comments and pictures into a private copy of a FLAC file. Every other block is
 * copied as it is and in its place, whatever its type, as are an ID3v2 tag before the stream and
 * everything from the first audio frame on. The audio stays where it is when the edited blocks fit
 * before it.
 */
internal object FlacFileWriter {
    /** Room for later edits when the metadata has to grow. */
    private const val PADDING_BYTES = 4096

    /** A block to write: one the file has ([stored]), or new [content]. */
    private class Part(val type: Int, val stored: FlacBlock?, val content: ByteArray? = null) {
        val size: Int get() = content?.size ?: stored!!.size
    }

    /** Applies [comments] (null for an edit of pictures alone) and [pictures] (null to leave them) to [staged]. */
    fun write(staged: File, comments: VorbisCommentEdit?, pictures: StoredPictureChange? = null) {
        val rebuilt = File(staged.path + ".rebuilt")
        RandomAccessFile(staged, "r").use { input ->
            val blocks = FlacBlocks(input)
            val stored = blocks.comments()
            // Parsed for every edit: comments that cannot be followed cannot be verified either.
            val header = stored?.let { StoredVorbisHeader.parse(blocks.body(it)) }
            var parts = blocks.all.filterNot(blocks::isSpace).map { Part(it.type, it) }
            if (comments != null) {
                val edited = comments.applyTo(header)?.let { new(FlacBlocks.VORBIS_COMMENT, it.toBytes()) }
                parts = if (stored == null) parts + listOfNotNull(edited) else parts.map { if (it.stored === stored) edited!! else it }
            }
            if (pictures != null) {
                parts = pictures.applyTo(parts, isPicture = { it.type == FlacBlocks.PICTURE }, make = { new(FlacBlocks.PICTURE, it.rawContent) })
            }

            val start = blocks.streamStart + FlacBlocks.MARKER_BYTES
            val needed = parts.sumOf { it.size.toLong() + FlacBlocks.HEADER_BYTES }
            val room = blocks.audioStart - start - needed
            // Space is a block too, so fewer bytes than its header takes cannot be left over.
            val space = if (room == 0L || room >= FlacBlocks.HEADER_BYTES) room else PADDING_BYTES.toLong()
            RandomAccessFile(rebuilt, "rw").use { output ->
                output.setLength(0)
                IffFileRebuilder.copy(input, 0, start, output)
                parts.forEachIndexed { index, part ->
                    writeHeader(output, part.type, part.size, last = space == 0L && index == parts.lastIndex)
                    if (part.content != null) output.write(part.content) else IffFileRebuilder.copy(input, part.stored!!.body, part.size.toLong(), output)
                }
                writeSpace(output, space)
                IffFileRebuilder.copy(input, blocks.audioStart, input.length() - blocks.audioStart, output)
            }
        }
        Files.move(rebuilt.toPath(), staged.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private fun new(type: Int, content: ByteArray): Part {
        if (content.size > FlacBlocks.MAX_BLOCK_BYTES) throw AudioContainerMismatchException("Too large for a FLAC metadata block")
        return Part(type, null, content)
    }

    private fun writeHeader(output: RandomAccessFile, type: Int, size: Int, last: Boolean) =
        output.writeInt((if (last) 1 shl 31 else 0) or (type shl 24) or size)

    /** Padding blocks taking up [bytes] with their headers, the last of the metadata. */
    private fun writeSpace(output: RandomAccessFile, bytes: Long) {
        var left = bytes
        while (left > 0) {
            var size = minOf(left - FlacBlocks.HEADER_BYTES, FlacBlocks.MAX_BLOCK_BYTES.toLong()).toInt()
            // What is left must have room for a header itself.
            if (left - FlacBlocks.HEADER_BYTES - size in 1 until FlacBlocks.HEADER_BYTES) size -= FlacBlocks.HEADER_BYTES
            left -= FlacBlocks.HEADER_BYTES + size
            writeHeader(output, FlacBlocks.PADDING, size, last = left == 0L)
            output.write(ByteArray(size))
        }
    }
}
