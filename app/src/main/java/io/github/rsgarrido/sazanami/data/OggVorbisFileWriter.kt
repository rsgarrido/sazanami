package io.github.rsgarrido.sazanami.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * How much memory editing an Ogg file may take. Only its comment and setup headers are held in
 * memory, by the tag reader as well as the writer; the audio is copied page by page.
 *
 * @property maximumHeaderBytes a file with larger headers is refused for good.
 * @property available the memory that is free now, which may suffice another time.
 */
internal class OggMemoryLimit(
    val maximumHeaderBytes: Long = 32L * 1024 * 1024,
    val available: () -> Long = {
        Runtime.getRuntime().run { maxMemory() - (totalMemory() - freeMemory()) }
    }
) {
    fun allows(headerBytes: Long): Boolean = headerBytes * COPIES <= available()

    private companion object {
        /** About as many forms of the headers exist at once: raw, as text, decoded pictures, and rewritten. */
        const val COPIES = 6
    }
}

/**
 * Writes edited comments into a private copy of an Ogg Vorbis file. The comment and setup headers are
 * put on new pages; the pages after them keep their packets, granule positions and flags, and are only
 * numbered again where the headers take another number of pages. Whatever follows the last page
 * is copied as it is. [AudioContainerLayout] has accepted the file, and checks the result on its own.
 */
internal object OggVorbisFileWriter {
    private const val PAGE_HEADER_BYTES = 27
    private const val MAX_SEGMENTS = 255
    private const val MAX_SEGMENT_BYTES = 255
    private const val CONTINUED = 0x01
    private const val VERSION1_TAG_BYTES = 128L

    /** The granule position of a page on which no packet ends. */
    private const val NO_POSITION = -1L
    private val COMMENT_HEADER = byteArrayOf(3) + "vorbis".toByteArray(Charsets.ISO_8859_1)

    private class Page(val header: ByteArray, val lacing: ByteArray, val body: ByteArray) {
        val flags: Int get() = header[5].toInt() and 0xff
        val size: Long get() = header.size.toLong() + lacing.size + body.size
        fun segment(index: Int): Int = lacing[index].toInt() and 0xff
        val granule: Long get() = fields().getLong(6)
        val sequence: Int get() = fields().getInt(18)

        private fun fields() = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)

        fun checksum(): Int {
            val unsigned = header.copyOf()
            for (index in 22 until 26) unsigned[index] = 0
            val crc = AudioContainerLayout.oggCrc(0, unsigned, unsigned.size)
            return AudioContainerLayout.oggCrc(AudioContainerLayout.oggCrc(crc, lacing, lacing.size), body, body.size)
        }

        fun hasValidChecksum(): Boolean = fields().getInt(22) == checksum()

        /** This page's stream, with the given place and content. */
        fun with(
            sequence: Int,
            flags: Int = this.flags,
            granule: Long = this.granule,
            lacing: ByteArray = this.lacing,
            body: ByteArray = this.body
        ): Page {
            val fields = header.copyOf()
            fields[5] = flags.toByte()
            fields[26] = lacing.size.toByte()
            val page = Page(fields, lacing, body)
            page.fields().putLong(6, granule).putInt(18, sequence)
            page.fields().putInt(22, page.checksum())
            return page
        }

        fun writeTo(output: RandomAccessFile) = output.write(header + lacing + body)
    }

    /** The size of the pages holding the comment and setup headers, read from the page headers alone. */
    fun headerBytes(file: File): Long = RandomAccessFile(file, "r").use { input ->
        var position = 0L
        var packets = 0
        var first = 0L
        while (packets < 3) {
            val (_, lacing) = pageStart(input, position)
            packets += lacing.count { it.toInt() and 0xff < MAX_SEGMENT_BYTES }
            position += PAGE_HEADER_BYTES + lacing.size + lacing.sumOf { it.toInt() and 0xff }
            if (first == 0L) first = position
        }
        position - first
    }

    fun write(staged: File, comments: VorbisCommentEdit, limit: OggMemoryLimit) {
        val rebuilt = File(staged.path + ".rebuilt")
        RandomAccessFile(staged, "r").use { input ->
            val identification = page(input, 0)
            var position = identification.size
            var pagesRead = 1

            // The comment header, then the setup header, up to the segment after them.
            val packets = List(2) { ByteArrayOutputStream() }
            var packet = 0
            var last = identification
            var segment = 0
            var offset = 0
            while (packet < packets.size) {
                last = page(input, position)
                position += last.size
                pagesRead++
                segment = 0
                offset = 0
                while (segment < last.lacing.size && packet < packets.size) {
                    val size = last.segment(segment++)
                    packets[packet].write(last.body, offset, size)
                    offset += size
                    if (size < MAX_SEGMENT_BYTES) packet++
                }
                if (packets.sumOf { it.size().toLong() } > limit.maximumHeaderBytes) throw AudioContainerMismatchException("Ogg headers too large")
            }
            val edited = edited(packets[0].toByteArray(), comments)
            val setup = packets[1].toByteArray()
            if (edited.size.toLong() + setup.size > limit.maximumHeaderBytes) throw AudioContainerMismatchException("Ogg headers too large")

            RandomAccessFile(rebuilt, "rw").use { output ->
                output.setLength(0)
                identification.writeTo(output)
                var pagesWritten = 1
                writeHeaders(listOf(edited, setup)) { continued, granule, lacing, body ->
                    identification.with(pagesWritten++, if (continued) CONTINUED else 0, granule, lacing, body).writeTo(output)
                }
                if (segment < last.lacing.size) {
                    // Audio that shares the page the headers end on begins one of its own.
                    val lacing = last.lacing.copyOfRange(segment, last.lacing.size)
                    val ends = lacing.any { it.toInt() and 0xff < MAX_SEGMENT_BYTES }
                    last.with(
                        pagesWritten++, last.flags and CONTINUED.inv(), if (ends) last.granule else NO_POSITION,
                        lacing, last.body.copyOfRange(offset, last.body.size)
                    ).writeTo(output)
                }
                if (pagesWritten != pagesRead) {
                    while (position < input.length() && !isVersion1Tag(input, position)) {
                        val page = page(input, position)
                        page.with(page.sequence + pagesWritten - pagesRead).writeTo(output)
                        position += page.size
                    }
                }
                IffFileRebuilder.copy(input, position, input.length() - position, output)
            }
        }
        Files.move(rebuilt.toPath(), staged.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private fun edited(packet: ByteArray, comments: VorbisCommentEdit): ByteArray {
        val prefix = COMMENT_HEADER.size
        if (packet.size < prefix || !packet.copyOf(prefix).contentEquals(COMMENT_HEADER)) {
            throw AudioContainerMismatchException("No Vorbis comment header")
        }
        val header = StoredVorbisHeader.parse(packet.copyOfRange(prefix, packet.size))
        if (header.trailing.isEmpty() || header.trailing[0].toInt() and 1 == 0) {
            throw AudioContainerMismatchException("Vorbis comments without their framing bit")
        }
        return COMMENT_HEADER + comments.applyTo(header)!!.toBytes()
    }

    /** Lays [packets] out on as few pages as hold them, one after the other: (continued, granule position, lacing, body). */
    private fun writeHeaders(packets: List<ByteArray>, page: (Boolean, Long, ByteArray, ByteArray) -> Unit) {
        val lacing = ByteArrayOutputStream()
        val body = ByteArrayOutputStream()
        var continued = false
        var ends = false
        fun flush(midPacket: Boolean) {
            page(continued, if (ends) 0L else NO_POSITION, lacing.toByteArray(), body.toByteArray())
            lacing.reset()
            body.reset()
            continued = midPacket
            ends = false
        }
        packets.forEach { packet ->
            var offset = 0
            do {
                if (lacing.size() == MAX_SEGMENTS) flush(midPacket = offset > 0)
                // A packet ends with a segment that is not full, if need be an empty one.
                val size = minOf(MAX_SEGMENT_BYTES, packet.size - offset)
                lacing.write(size)
                body.write(packet, offset, size)
                offset += size
            } while (size == MAX_SEGMENT_BYTES)
            ends = true
        }
        flush(midPacket = false)
    }

    private fun isVersion1Tag(input: RandomAccessFile, position: Long): Boolean {
        if (input.length() - position != VERSION1_TAG_BYTES) return false
        input.seek(position)
        return input.readUnsignedByte() == 'T'.code && input.readUnsignedByte() == 'A'.code && input.readUnsignedByte() == 'G'.code
    }

    /** The page header at [position] and its lacing values; [input] is then at the page's body. */
    private fun pageStart(input: RandomAccessFile, position: Long): Pair<ByteArray, ByteArray> {
        if (input.length() - position < PAGE_HEADER_BYTES) throw AudioContainerMismatchException("Truncated Ogg page")
        val header = ByteArray(PAGE_HEADER_BYTES)
        input.seek(position)
        input.readFully(header)
        if (String(header, 0, 4, Charsets.ISO_8859_1) != "OggS") throw AudioContainerMismatchException("Not an Ogg page")
        val lacing = ByteArray(header[26].toInt() and 0xff)
        if (input.length() - input.filePointer < lacing.size) throw AudioContainerMismatchException("Truncated Ogg page")
        input.readFully(lacing)
        return header to lacing
    }

    /** A page that is damaged is not given a new checksum. */
    private fun page(input: RandomAccessFile, position: Long): Page {
        val (header, lacing) = pageStart(input, position)
        val body = ByteArray(lacing.sumOf { it.toInt() and 0xff })
        if (input.length() - input.filePointer < body.size) throw AudioContainerMismatchException("Truncated Ogg page")
        input.readFully(body)
        return Page(header, lacing, body).also {
            if (!it.hasValidChecksum()) throw AudioContainerMismatchException("Invalid Ogg page checksum")
        }
    }
}
