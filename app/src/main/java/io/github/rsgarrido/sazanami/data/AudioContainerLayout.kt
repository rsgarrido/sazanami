package io.github.rsgarrido.sazanami.data

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest

/** The file is not the container its extension names, or its structure cannot be followed. */
internal class AudioContainerMismatchException(message: String) : IOException(message)

/** A byte range of a file. */
internal data class FileRegion(val start: Long, val length: Long)

/**
 * The parts of an audio file a metadata-only edit must leave byte-for-byte intact, located from
 * container headers alone; audio is never decoded or buffered whole:
 *
 * - MP3: everything after the leading ID3v2 tag, except a trailing 128-byte ID3v1 tag (compared
 *   field by field instead, as the tag writer re-serializes it).
 * - FLAC: the audio frames after the last metadata block, and every metadata block other than
 *   padding, Vorbis comments and pictures (stream info, seek table, cue sheet, application).
 * - MP4: the contents of every top-level `mdat` box, in order, and the movie's structure: every
 *   box of `moov` outside its metadata (`udta`, `meta`, `free`, `skip`), in order, by digest. Chunk
 *   offset tables (`stco`, `co64`) are compared as (media data box, offset within it), because
 *   the tag writer must rewrite their absolute values when the metadata before `mdat` changes
 *   size; every chunk must start inside media data. With the sample-to-chunk and sample size
 *   tables identical too, each sample is then found at the same place within identical media
 *   data, so the container still locates exactly the same samples. Sample tables that record
 *   other absolute positions (`saio`) are not handled and are refused.
 *
 * [payload] keeps file positions, so two layouts also tell whether the audio moved.
 */
internal class AudioContainerLayout(
    val payload: List<FileRegion>,
    /** Non-audio structures that must survive unchanged, by kind. */
    val preserved: List<Pair<String, FileRegion>> = emptyList(),
    /** Position-independent fingerprints of structures that must survive unchanged and in order. */
    val structure: List<String> = emptyList()
) {
    /** The audio occupies the same byte ranges in both files. */
    fun payloadInPlace(other: AudioContainerLayout): Boolean = payload == other.payload

    companion object {
        private const val MAX_STRUCTURES = 16_384

        fun read(file: File, format: EmbeddedLyricsFileFormat): AudioContainerLayout =
            RandomAccessFile(file, "r").use { input ->
                when (format) {
                    EmbeddedLyricsFileFormat.MP3 -> mp3(input)
                    EmbeddedLyricsFileFormat.FLAC -> flac(input)
                    EmbeddedLyricsFileFormat.MP4 -> mp4(input)
                }
            }

        /**
         * Whether [after] carries exactly [before]'s audio and preserved structures. Preserved
         * structures may be reordered by the tag writer but never changed, added or dropped.
         */
        fun contentPreserved(before: File, after: File, format: EmbeddedLyricsFileFormat): Boolean {
            val first = read(before, format)
            val second = read(after, format)
            if (first.payload.size != second.payload.size) return false
            if (first.preserved.size != second.preserved.size) return false
            if (first.structure != second.structure) return false
            RandomAccessFile(before, "r").use { a ->
                RandomAccessFile(after, "r").use { b ->
                    first.payload.zip(second.payload).forEach { (x, y) ->
                        if (x.length != y.length || !sameBytes(a, x.start, b, y.start, x.length)) return false
                    }
                    val kept = first.preserved.map { (kind, region) -> kind + ":" + digest(a, region) }.sorted()
                    val found = second.preserved.map { (kind, region) -> kind + ":" + digest(b, region) }.sorted()
                    return kept == found
                }
            }
        }

        private fun mp3(input: RandomAccessFile): AudioContainerLayout {
            val length = input.length()
            var start = 0L
            if (length >= 10 && input.ascii(0, 3) == "ID3") {
                input.seek(3)
                val major = input.readUnsignedByte()
                input.readUnsignedByte()
                val flags = input.readUnsignedByte()
                if (major !in 2..4) throw AudioContainerMismatchException("Unsupported ID3v2 version")
                var size = 0L
                repeat(4) {
                    val value = input.readUnsignedByte()
                    if (value and 0x80 != 0) throw AudioContainerMismatchException("Invalid ID3v2 size")
                    size = (size shl 7) or value.toLong()
                }
                val footer = if (major == 4 && flags and 0x10 != 0) 10L else 0L
                start = 10L + size + footer
            }
            var end = length
            if (end - start >= 128 && input.ascii(end - 128, 3) == "TAG") end -= 128
            if (start + 4 > end) throw AudioContainerMismatchException("No MPEG audio")
            input.seek(start)
            val first = input.readUnsignedByte()
            val second = input.readUnsignedByte()
            // MPEG frame sync where the tag says audio starts; anything else is not handled safely.
            if (first != 0xff || second and 0xe0 != 0xe0) throw AudioContainerMismatchException("No MPEG frame at audio start")
            return AudioContainerLayout(listOf(FileRegion(start, end - start)))
        }

        private fun flac(input: RandomAccessFile): AudioContainerLayout {
            val length = input.length()
            if (length < 8 || input.ascii(0, 4) != "fLaC") throw AudioContainerMismatchException("Not native FLAC")
            var position = 4L
            val preserved = mutableListOf<Pair<String, FileRegion>>()
            var index = 0
            while (true) {
                if (index >= MAX_STRUCTURES || position + 4 > length) {
                    throw AudioContainerMismatchException("Unterminated FLAC metadata")
                }
                input.seek(position)
                val header = input.readUnsignedByte()
                val size = (input.readUnsignedByte().toLong() shl 16) or
                    (input.readUnsignedByte().toLong() shl 8) or input.readUnsignedByte().toLong()
                val type = header and 0x7f
                if (index == 0 && type != 0) throw AudioContainerMismatchException("FLAC without stream info")
                if (type == 127) throw AudioContainerMismatchException("Invalid FLAC metadata block")
                val body = FileRegion(position + 4, size)
                if (body.start + size > length) throw AudioContainerMismatchException("Truncated FLAC metadata")
                if (type !in setOf(1, 4, 6)) preserved += "flac-$type" to body
                position = body.start + size
                index++
                if (header and 0x80 != 0) break
            }
            if (position + 2 <= length) {
                input.seek(position)
                val first = input.readUnsignedByte()
                val second = input.readUnsignedByte()
                if (first != 0xff || second and 0xfe != 0xf8) throw AudioContainerMismatchException("No FLAC frame at audio start")
            }
            return AudioContainerLayout(listOf(FileRegion(position, length - position)), preserved)
        }

        private fun mp4(input: RandomAccessFile): AudioContainerLayout {
            val length = input.length()
            var position = 0L
            var boxes = 0
            var moov: FileRegion? = null
            val payload = mutableListOf<FileRegion>()
            val preserved = mutableListOf<Pair<String, FileRegion>>()
            while (position < length) {
                if (++boxes > MAX_STRUCTURES || position + 8 > length) throw AudioContainerMismatchException("Truncated MP4 box")
                input.seek(position)
                var size = input.readInt().toLong() and 0xffffffffL
                val type = input.ascii(position + 4, 4)
                var header = 8L
                if (size == 1L) {
                    input.seek(position + 8)
                    size = input.readLong()
                    header = 16L
                } else if (size == 0L) {
                    size = length - position
                }
                if (size < header || position + size > length) throw AudioContainerMismatchException("Invalid MP4 box size")
                if (boxes == 1 && type != "ftyp") throw AudioContainerMismatchException("Not an MP4 file")
                when (type) {
                    "moov" -> {
                        if (moov != null) throw AudioContainerMismatchException("Several MP4 movies")
                        moov = FileRegion(position + header, size - header)
                    }
                    "mdat" -> payload += FileRegion(position + header, size - header)
                    // Fragmented files keep samples outside mdat-only layouts; not handled here.
                    "moof", "mvex", "sidx" -> throw AudioContainerMismatchException("Fragmented MP4")
                    // Space and metadata the tag writer may add, drop or resize.
                    "free", "skip", "udta", "meta", "wide" -> Unit
                    else -> preserved += "mp4-$type" to FileRegion(position, size)
                }
                position += size
            }
            val movie = moov
            if (movie == null || payload.isEmpty()) throw AudioContainerMismatchException("MP4 without movie or media data")
            val structure = mutableListOf<String>()
            mp4Structure(input, movie, "moov", payload, structure, depth = 0)
            if (structure.none { it.startsWith("moov/trak/mdia/minf/stbl/chunks:") }) {
                throw AudioContainerMismatchException("MP4 without a chunk offset table")
            }
            return AudioContainerLayout(payload, preserved, structure)
        }

        private val MP4_CONTAINERS = setOf("trak", "mdia", "minf", "stbl", "edts", "dinf")
        private val MP4_METADATA = setOf("udta", "meta", "free", "skip")

        /** Appends [region]'s children of `moov` to [structure], in order; metadata is left out. */
        private fun mp4Structure(
            input: RandomAccessFile,
            region: FileRegion,
            path: String,
            mdat: List<FileRegion>,
            structure: MutableList<String>,
            depth: Int
        ) {
            if (depth > 8) throw AudioContainerMismatchException("MP4 nested too deeply")
            var position = region.start
            val end = region.start + region.length
            while (position < end) {
                if (structure.size > MAX_STRUCTURES || position + 8 > end) throw AudioContainerMismatchException("Truncated MP4 box")
                input.seek(position)
                var size = input.readInt().toLong() and 0xffffffffL
                val type = input.ascii(position + 4, 4)
                var header = 8L
                if (size == 1L) {
                    input.seek(position + 8)
                    size = input.readLong()
                    header = 16L
                } else if (size == 0L) {
                    size = end - position
                }
                if (size < header || position + size > end) throw AudioContainerMismatchException("Invalid MP4 box size")
                val body = FileRegion(position + header, size - header)
                val name = "$path/$type"
                when (type) {
                    in MP4_METADATA -> Unit
                    in MP4_CONTAINERS -> {
                        structure += "$name:begin"
                        mp4Structure(input, body, name, mdat, structure, depth + 1)
                        structure += "$name:end"
                    }
                    "stco", "co64" -> structure += "$path/chunks:" + chunkOffsets(input, body, wide = type == "co64", mdat)
                    "saio" -> throw AudioContainerMismatchException("Unsupported MP4 auxiliary offsets")
                    else -> structure += "$name:" + digest(input, body)
                }
                position += size
            }
        }

        /**
         * A digest of a chunk offset table with every offset expressed as (media data box,
         * position within its contents), so the table compares equal when only metadata before
         * the media data changed size. An offset outside every media data box is refused.
         */
        private fun chunkOffsets(input: RandomAccessFile, body: FileRegion, wide: Boolean, mdat: List<FileRegion>): String {
            if (body.length < 8) throw AudioContainerMismatchException("Truncated MP4 chunk offsets")
            input.seek(body.start)
            val versionAndFlags = input.readInt()
            val count = input.readInt().toLong() and 0xffffffffL
            val entry = if (wide) 8L else 4L
            if (versionAndFlags != 0 || 8 + count * entry != body.length) throw AudioContainerMismatchException("Invalid MP4 chunk offsets")
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = java.nio.ByteBuffer.allocate(16)
            var last = -1
            for (index in 0 until count) {
                val offset = if (wide) input.readLong() else input.readInt().toLong() and 0xffffffffL
                // Chunks are usually ascending; start the search at the previous chunk's box.
                var box = if (last >= 0 && offset >= mdat[last].start) last else 0
                while (box < mdat.size && !(offset >= mdat[box].start && offset < mdat[box].start + mdat[box].length)) box++
                if (box == mdat.size) throw AudioContainerMismatchException("MP4 chunk outside media data")
                last = box
                buffer.clear()
                buffer.putLong(box.toLong()).putLong(offset - mdat[box].start)
                digest.update(buffer.array())
            }
            return count.toString() + ":" + digest.digest().joinToString("") { "%02x".format(it) }
        }

        private fun RandomAccessFile.ascii(position: Long, count: Int): String {
            seek(position)
            val bytes = ByteArray(count)
            readFully(bytes)
            return String(bytes, Charsets.ISO_8859_1)
        }

        private fun digest(input: RandomAccessFile, region: FileRegion): String {
            val digest = MessageDigest.getInstance("SHA-256")
            input.seek(region.start)
            val buffer = ByteArray(64 * 1024)
            var remaining = region.length
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (read < 0) throw IOException("Truncated region")
                digest.update(buffer, 0, read)
                remaining -= read
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        internal fun sameBytes(a: RandomAccessFile, aStart: Long, b: RandomAccessFile, bStart: Long, length: Long): Boolean {
            val left = ByteArray(64 * 1024)
            val right = ByteArray(64 * 1024)
            var offset = 0L
            while (offset < length) {
                val count = minOf(left.size.toLong(), length - offset).toInt()
                a.seek(aStart + offset)
                b.seek(bStart + offset)
                a.readFully(left, 0, count)
                b.readFully(right, 0, count)
                // Ranged Arrays.equals needs API 33; compare the filled part explicitly.
                for (index in 0 until count) if (left[index] != right[index]) return false
                offset += count
            }
            return true
        }
    }
}
