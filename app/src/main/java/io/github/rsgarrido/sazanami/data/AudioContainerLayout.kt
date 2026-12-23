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
 * The containers whose audio and preserved structures [AudioContainerLayout] can check. Lyrics
 * writing supports only some of them ([EmbeddedLyricsFileFormat]); artwork writes support all.
 */
internal enum class AudioContainerKind(val extensions: Set<String>) {
    MP3(setOf("mp3")),
    FLAC(setOf("flac")),
    MP4(setOf("m4a", "mp4")),
    WAV(setOf("wav")),
    AIFF(setOf("aif", "aiff")),

    /** Ogg holding a single Vorbis stream; Opus, FLAC or several streams in `.ogg` are refused. */
    OGG_VORBIS(setOf("ogg"));

    companion object {
        fun forExtension(extension: String): AudioContainerKind? {
            val normalized = extension.lowercase(java.util.Locale.ROOT)
            return entries.firstOrNull { normalized in it.extensions }
        }
    }
}

internal val EmbeddedLyricsFileFormat.container: AudioContainerKind
    get() = when (this) {
        EmbeddedLyricsFileFormat.MP3 -> AudioContainerKind.MP3
        EmbeddedLyricsFileFormat.FLAC -> AudioContainerKind.FLAC
        EmbeddedLyricsFileFormat.MP4 -> AudioContainerKind.MP4
    }

/**
 * What a file's own structure says its tags hold, whether or not a tag reader understands it.
 *
 * @property pictures picture blocks of a FLAC file, or cover images in an MP4 file's item lists.
 * @property id3Tags ID3v2 tags with content: at the start of an MP3 file, or chunks of a WAV or AIFF file.
 * @property id3Bytes the size of those tags' content.
 */
internal data class AudioTagContents(val pictures: Int = 0, val id3Tags: Int = 0, val id3Bytes: Long = 0)

/** A Vorbis comment: its name in capitals (empty if it has none), and a digest of all its bytes, the name's included. */
internal data class StoredVorbisComment(val name: String, val digest: String)

/** A file's Vorbis comments as stored, in order; the raw vendor string before them, and the raw bytes after them. */
internal class StoredVorbisComments(val vendor: String, val comments: List<StoredVorbisComment>, val trailing: String)

/**
 * An MP4 file's metadata as stored.
 *
 * @property items per item, named as the tag reader names it (freeform items by `mean` and `name`),
 * the type, locale and digest of each value, in order.
 * @property other every other box holding metadata (such as chapters), by path and digest.
 */
internal class StoredMp4Metadata(val items: Map<String, List<String>>, val other: List<String>)

/**
 * The parts of an audio file a metadata-only edit must leave byte-for-byte intact, located from
 * container headers alone; audio is never decoded or buffered whole:
 *
 * - MP3: everything after the leading ID3v2 tag, except a trailing 128-byte ID3v1 tag (compared
 *   field by field instead, as the tag writer re-serializes it).
 * - FLAC: everything after the last metadata block, and in order every metadata block other than
 *   Vorbis comments, pictures and zero-filled padding, whatever its type (stream info, seek table,
 *   cue sheet, application, and types that are not defined). An ID3v2 tag directly before the
 *   stream is preserved as it is. Several comment blocks (which applies is not certain) are refused.
 * - MP4: the contents of every top-level `mdat` box, in order, and the movie's structure: every
 *   box of `moov` outside its metadata (`udta`, `meta`, `free`, `skip`), in order, by digest. Chunk
 *   offset tables (`stco`, `co64`) are compared as (media data box, offset within it), because
 *   the tag writer must rewrite their absolute values when the metadata before `mdat` changes
 *   size; every chunk must start inside media data. With the sample-to-chunk and sample size
 *   tables identical too, each sample is then found at the same place within identical media
 *   data, so the container still locates exactly the same samples. Sample tables that record
 *   other absolute positions (`saio`) are not handled and are refused.
 * - WAV (RIFF): the `data` chunk, and every other chunk, with its pad byte, except the metadata
 *   that is edited (one `LIST`/`INFO`, one `id3 `/`ID3 `). A `LIST` of another kind (such as
 *   `adtl` cue labels) is preserved. All chunks, the edited ones included, keep their order;
 *   metadata the file lacked may only follow them. RF64, a RIFF size that does not match the file,
 *   a second INFO or ID3 chunk (which of them applies is not certain), an INFO list that is not a
 *   sequence of items, or data after the tag in an ID3 chunk are refused.
 * - AIFF/AIFC: the `SSND` chunk, and every other chunk, with its pad byte, except the one ID3
 *   chunk (`ID3 ` or `id3 `). All chunks keep their order, as in WAV; a second ID3 chunk in
 *   either spelling, data after the tag in it, or a FORM size that does not match the file are refused.
 * - Ogg Vorbis: compared packet by packet, as pages are renumbered and re-checksummed whenever
 *   the comment header changes size: the identification and setup headers and every audio
 *   packet are identical and in order, each audio packet keeps the granule position (and end of
 *   stream) of the page it completes on, and the stream keeps its serial number. Every page must
 *   carry a valid checksum and the next sequence number. An ID3v1 tag after the last page is
 *   preserved as it is. Several logical streams, another codec, or anything else after the pages
 *   are refused.
 *
 * [payload] keeps file positions, so two layouts also tell whether the audio moved.
 */
internal class AudioContainerLayout(
    val payload: List<FileRegion>,
    /** Non-audio structures that must survive unchanged, by kind. */
    val preserved: List<Pair<String, FileRegion>> = emptyList(),
    /** Position-independent fingerprints of structures that must survive unchanged and in order. */
    val structure: List<String> = emptyList(),
    /**
     * How many picture blocks a FLAC file has, or cover images an MP4 file's item lists hold,
     * whether or not a tag reader understands or finds them. Zero for the other containers.
     */
    val pictureBlocks: Int = 0,
    /** MP3, WAV and AIFF: the size of the ID3v2 tag's content, whether or not a tag reader understands it. */
    val id3Bytes: Long = 0,
    /** WAV and AIFF: every chunk in order, metadata included, by identifier and (but for metadata) pad byte. */
    val chunkOrder: List<String> = emptyList()
) {
    /** The audio occupies the same byte ranges in both files. */
    fun payloadInPlace(other: AudioContainerLayout): Boolean = payload == other.payload

    companion object {
        private const val MAX_STRUCTURES = 16_384

        fun read(file: File, format: EmbeddedLyricsFileFormat): AudioContainerLayout = read(file, format.container)

        fun read(file: File, kind: AudioContainerKind): AudioContainerLayout =
            RandomAccessFile(file, "r").use { input ->
                when (kind) {
                    AudioContainerKind.MP3 -> mp3(input)
                    AudioContainerKind.FLAC -> flac(input)
                    AudioContainerKind.MP4 -> mp4(input)
                    AudioContainerKind.WAV -> wav(input)
                    AudioContainerKind.AIFF -> aiff(input)
                    AudioContainerKind.OGG_VORBIS -> oggVorbis(input)
                }
            }

        /**
         * The tags in [file] as far as its structure can be followed, for writes that do not need a
         * layout [read] accepts: unlike [read], nothing is refused, and what follows a damaged part
         * is not counted. Always empty for Ogg Vorbis, whose pictures are comments.
         */
        fun tagContents(file: File, kind: AudioContainerKind): AudioTagContents =
            RandomAccessFile(file, "r").use { input ->
                when (kind) {
                    AudioContainerKind.MP3 -> leadingId3Tags(input)
                    AudioContainerKind.FLAC -> AudioTagContents(pictures = flacPictures(input))
                    AudioContainerKind.MP4 -> AudioTagContents(pictures = movieCovers(input))
                    AudioContainerKind.WAV -> id3Chunks(input, littleEndian = true)
                    AudioContainerKind.AIFF -> id3Chunks(input, littleEndian = false)
                    AudioContainerKind.OGG_VORBIS -> AudioTagContents()
                }
            }

        /**
         * Every ID3v2 tag before the audio, with or without zero bytes between them. The tag reader
         * reads only one at the very start, and the tag writer replaces all of them with it.
         */
        private fun leadingId3Tags(input: RandomAccessFile): AudioTagContents {
            val length = input.length()
            var tags = 0
            var bytes = 0L
            var position = afterZeros(input, 0)
            while (position + ID3_HEADER_BYTES <= length && input.ascii(position, 3) == "ID3") {
                val size = id3ContentBytes(input, FileRegion(position, length - position))
                if (size > 0) tags++
                bytes += size
                position = afterZeros(input, position + ID3_HEADER_BYTES + size + id3FooterBytes(input, position))
            }
            return AudioTagContents(id3Tags = tags, id3Bytes = bytes)
        }

        /** Every ID3 chunk, however its identifier is written; the tag reader reads one at most. */
        private fun id3Chunks(input: RandomAccessFile, littleEndian: Boolean): AudioTagContents {
            var tags = 0
            var bytes = 0L
            try {
                iffChunks(input, 12, input.length(), littleEndian) { id, body ->
                    if (id.equals("ID3 ", ignoreCase = true)) {
                        val size = id3ContentBytes(input, body)
                        if (size > 0) tags++
                        bytes += size
                    }
                }
            } catch (_: AudioContainerMismatchException) {
                // What was found before the damaged chunk still counts.
            }
            return AudioTagContents(id3Tags = tags, id3Bytes = bytes)
        }

        /** The picture blocks of a FLAC stream, which an ID3v2 tag may precede. */
        private fun flacPictures(input: RandomAccessFile): Int {
            val length = input.length()
            var position = 0L
            if (length >= ID3_HEADER_BYTES && input.ascii(0, 3) == "ID3") {
                position = ID3_HEADER_BYTES + id3ContentBytes(input, FileRegion(0, length)) + id3FooterBytes(input, 0)
            }
            if (position + 4 > length || input.ascii(position, 4) != "fLaC") return 0
            position += 4
            var pictures = 0
            var blocks = 0
            while (position + 4 <= length && blocks++ < MAX_STRUCTURES) {
                input.seek(position)
                val header = input.readInt()
                if (header ushr 24 and 0x7f == 6) pictures++
                if (header < 0) break
                position += 4 + (header and 0xffffff)
            }
            return pictures
        }

        /** The cover images of every movie box, also in files whose samples are not followed (such as fragmented ones). */
        private fun movieCovers(input: RandomAccessFile): Int {
            val length = input.length()
            var position = 0L
            var covers = 0
            var boxes = 0
            while (position + 8 <= length && boxes++ < MAX_STRUCTURES) {
                input.seek(position)
                var size = input.readInt().toLong() and 0xffffffffL
                var header = 8L
                val type = input.ascii(position + 4, 4)
                if (size == 1L && position + 16 <= length) {
                    input.seek(position + 8)
                    size = input.readLong()
                    header = 16L
                } else if (size == 0L) {
                    size = length - position
                }
                if (size < header || size > length - position) break
                if (type == "moov") covers += mp4Covers(input, FileRegion(position + header, size - header), MP4_COVER_PATH)
                position += size
            }
            return covers
        }

        private const val ID3_HEADER_BYTES = 10L

        /** The size of the footer that the ID3v2 header at [start] declares. */
        private fun id3FooterBytes(input: RandomAccessFile, start: Long): Long {
            input.seek(start + 3)
            val major = input.readUnsignedByte()
            input.readUnsignedByte()
            return if (major == 4 && input.readUnsignedByte() and 0x10 != 0) ID3_HEADER_BYTES else 0L
        }

        /** The position of the first byte from [start] that is not zero; the end of the file if there is none. */
        private fun afterZeros(input: RandomAccessFile, start: Long): Long {
            val length = input.length()
            if (start >= length) return length
            input.seek(start)
            val buffer = ByteArray(8192)
            var position = start
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) return length
                for (index in 0 until read) if (buffer[index] != 0.toByte()) return position + index
                position += read
            }
        }

        fun contentPreserved(before: File, after: File, format: EmbeddedLyricsFileFormat): Boolean =
            contentPreserved(before, after, format.container)

        /**
         * Whether [after] carries exactly [before]'s audio and preserved structures. Those of an MP4
         * file outside its movie may be reordered by the tag writer, but none is changed, added or dropped.
         */
        fun contentPreserved(before: File, after: File, kind: AudioContainerKind): Boolean {
            val first = read(before, kind)
            val second = read(after, kind)
            if (first.payload.size != second.payload.size) return false
            if (first.preserved.size != second.preserved.size) return false
            if (first.structure != second.structure) return false
            if (second.chunkOrder.take(first.chunkOrder.size) != first.chunkOrder) return false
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
            var id3Bytes = 0L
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
                id3Bytes = size
            }
            var end = length
            if (end - start >= 128 && input.ascii(end - 128, 3) == "TAG") end -= 128
            if (start + 4 > end) throw AudioContainerMismatchException("No MPEG audio")
            input.seek(start)
            val first = input.readUnsignedByte()
            val second = input.readUnsignedByte()
            // MPEG frame sync where the tag says audio starts; anything else is not handled safely.
            if (first != 0xff || second and 0xe0 != 0xe0) throw AudioContainerMismatchException("No MPEG frame at audio start")
            return AudioContainerLayout(listOf(FileRegion(start, end - start)), id3Bytes = id3Bytes)
        }

        /** The metadata of a FLAC stream that starts at [streamStart]: each block's type and body, in order. */
        private class FlacMetadata(val streamStart: Long, val blocks: List<Pair<Int, FileRegion>>, val audioStart: Long) {
            fun ofType(type: Int): List<FileRegion> = blocks.filter { it.first == type }.map { it.second }
        }

        private fun flacMetadata(input: RandomAccessFile): FlacMetadata {
            val length = input.length()
            var start = 0L
            if (length >= ID3_HEADER_BYTES && input.ascii(0, 3) == "ID3") {
                input.seek(6)
                repeat(4) { if (input.readUnsignedByte() and 0x80 != 0) throw AudioContainerMismatchException("Invalid ID3v2 size") }
                start = ID3_HEADER_BYTES + id3ContentBytes(input, FileRegion(0, length))
            }
            if (start + 8 > length || input.ascii(start, 4) != "fLaC") throw AudioContainerMismatchException("Not native FLAC")
            var position = start + 4
            val blocks = mutableListOf<Pair<Int, FileRegion>>()
            while (true) {
                if (blocks.size >= MAX_STRUCTURES || position + 4 > length) throw AudioContainerMismatchException("Unterminated FLAC metadata")
                input.seek(position)
                val header = input.readInt()
                val type = header ushr 24 and 0x7f
                val body = FileRegion(position + 4, (header and 0xffffff).toLong())
                if (blocks.isEmpty() && type != FLAC_STREAM_INFO) throw AudioContainerMismatchException("FLAC without stream info")
                if (type == 127) throw AudioContainerMismatchException("Invalid FLAC metadata block")
                if (body.start + body.length > length) throw AudioContainerMismatchException("Truncated FLAC metadata")
                blocks += type to body
                position = body.start + body.length
                if (header < 0) return FlacMetadata(start, blocks, position)
            }
        }

        private fun flac(input: RandomAccessFile): AudioContainerLayout {
            val length = input.length()
            val metadata = flacMetadata(input)
            if (metadata.ofType(FLAC_COMMENTS).size > 1) throw AudioContainerMismatchException("Several FLAC comment blocks")
            val structure = mutableListOf<String>()
            if (metadata.streamStart > 0) structure += "flac-id3:" + digest(input, FileRegion(0, metadata.streamStart))
            metadata.blocks.forEach { (type, body) ->
                val edited = type == FLAC_COMMENTS || type == FLAC_PICTURE
                val space = type == FLAC_PADDING && afterZeros(input, body.start) >= body.start + body.length
                if (!edited && !space) structure += "flac-$type:" + digest(input, body)
            }
            val position = metadata.audioStart
            if (position + 2 <= length) {
                input.seek(position)
                val first = input.readUnsignedByte()
                val second = input.readUnsignedByte()
                if (first != 0xff || second and 0xfe != 0xf8) throw AudioContainerMismatchException("No FLAC frame at audio start")
            }
            return AudioContainerLayout(
                payload = listOf(FileRegion(position, length - position)),
                structure = structure,
                pictureBlocks = metadata.ofType(FLAC_PICTURE).size
            )
        }

        private const val FLAC_STREAM_INFO = 0
        private const val FLAC_PADDING = 1
        private const val FLAC_COMMENTS = 4
        private const val FLAC_PICTURE = 6

        /** A digest of every picture block of a FLAC file, in order. */
        fun flacPictures(file: File): List<String> = RandomAccessFile(file, "r").use { input ->
            flacMetadata(input).ofType(FLAC_PICTURE).map { digest(input, it) }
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
            return AudioContainerLayout(payload, preserved, structure, pictureBlocks = mp4Covers(input, movie, MP4_COVER_PATH))
        }

        private val MP4_COVER_PATH = listOf("udta", "meta", "ilst", "covr", "data")

        /**
         * The boxes found along [path] below [region], in every box on the way: the tag reader and
         * the tag writer each settle on one, and not always the same. A structure that cannot be
         * followed is not counted; the tag reader fails on it or the verification does.
         */
        private fun mp4Covers(input: RandomAccessFile, region: FileRegion, path: List<String>): Int {
            var found = 0
            var position = region.start
            val end = region.start + region.length
            while (position + 8 <= end) {
                input.seek(position)
                var size = input.readInt().toLong() and 0xffffffffL
                if (size == 0L) size = end - position
                if (size < 8 || position + size > end) return found
                if (input.ascii(position + 4, 4) == path.first()) {
                    // The metadata box has a version and flags before its children.
                    val header = if (path.first() == "meta") 12L else 8L
                    found += if (path.size == 1) 1 else mp4Covers(input, FileRegion(position + header, size - header), path.drop(1))
                }
                position += size
            }
            return found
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

        /** Far more text than an INFO list holds; its items are read into memory. */
        private const val MAX_WAV_INFO_BYTES = 4L * 1024 * 1024

        private fun wav(input: RandomAccessFile): AudioContainerLayout {
            val length = input.length()
            if (length < 12 || input.ascii(0, 4) != "RIFF" || input.ascii(8, 4) != "WAVE") {
                throw AudioContainerMismatchException("Not a RIFF WAVE file")
            }
            input.seek(4)
            if (input.readIntLittleEndian() + 8 != length) throw AudioContainerMismatchException("RIFF size does not match the file")
            var payload: FileRegion? = null
            var formats = 0
            var infos = 0
            var tags = 0
            var id3Bytes = 0L
            val structure = mutableListOf<String>()
            val order = mutableListOf<String>()
            iffChunks(input, 12, length, littleEndian = true) { id, body ->
                order += when {
                    isWavInfo(input, id, body) -> "LIST:INFO"
                    id == "id3 " || id == "ID3 " -> id
                    else -> id + ":" + padByte(input, body)
                }
                when (id) {
                    "data" -> {
                        if (payload != null) throw AudioContainerMismatchException("Several WAV data chunks")
                        payload = body
                        structure += "wav:data"
                    }
                    "LIST" -> {
                        if (body.length < 4) throw AudioContainerMismatchException("Truncated WAV list")
                        if (isWavInfo(input, id, body)) {
                            if (++infos > 1) throw AudioContainerMismatchException("Several WAV INFO lists")
                            infoItems(input, body)
                        } else {
                            structure += "wav:LIST:" + digest(input, body)
                        }
                    }
                    "id3 ", "ID3 " -> {
                        if (++tags > 1) throw AudioContainerMismatchException("Several WAV ID3 chunks")
                        id3Bytes = id3ContentBytes(input, body)
                        if (dataAfterId3Tag(input, body, id3Bytes)) throw AudioContainerMismatchException("Data after the tag in a WAV ID3 chunk")
                    }
                    else -> {
                        if (id == "fmt ") formats++
                        structure += "wav:$id:" + digest(input, body)
                    }
                }
            }
            val audio = payload
            if (formats != 1 || audio == null) throw AudioContainerMismatchException("WAV without one format and data chunk")
            return AudioContainerLayout(listOf(audio), structure = structure, id3Bytes = id3Bytes, chunkOrder = order)
        }

        private fun isWavInfo(input: RandomAccessFile, id: String, body: FileRegion): Boolean =
            id == "LIST" && body.length >= 4 && input.ascii(body.start, 4) == "INFO"

        /** The byte that aligns what follows the odd-sized [body]; zero where there is none. */
        private fun padByte(input: RandomAccessFile, body: FileRegion): Int {
            val end = body.start + body.length
            if (body.length % 2 == 0L || end >= input.length()) return 0
            input.seek(end)
            return input.readUnsignedByte()
        }

        /** Whether anything but zeros follows the tag of [contentBytes] in the ID3 chunk [body]: rewriting the tag would lose it. */
        private fun dataAfterId3Tag(input: RandomAccessFile, body: FileRegion, contentBytes: Long): Boolean {
            if (body.length < ID3_HEADER_BYTES || input.ascii(body.start, 3) != "ID3") return false
            val tagEnd = body.start + ID3_HEADER_BYTES + contentBytes + id3FooterBytes(input, body.start)
            val end = body.start + body.length
            return tagEnd < end && afterZeros(input, tagEnd) < end
        }

        /**
         * The items of the INFO list [body], in order: identifier, and size, digest and pad byte of
         * the stored bytes. Zeros after the last item are listed as one without an identifier.
         */
        private fun infoItems(input: RandomAccessFile, body: FileRegion): List<Pair<String, String>> {
            if (body.length > MAX_WAV_INFO_BYTES) throw AudioContainerMismatchException("WAV INFO list too large")
            val list = java.nio.ByteBuffer.wrap(readBytes(input, body)).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            list.position(4)
            val items = mutableListOf<Pair<String, String>>()
            while (list.hasRemaining()) {
                if ((list.position() until list.limit()).all { list.get(it) == 0.toByte() }) {
                    items += "" to list.remaining().toString()
                    break
                }
                if (list.remaining() < 8) throw AudioContainerMismatchException("Data after the WAV INFO items")
                val id = String(ByteArray(4).also { list.get(it) }, Charsets.ISO_8859_1)
                val size = list.getInt()
                if (id.isBlank() || id.any { it.code !in 0x20..0x7e } || size < 0 || size > list.remaining()) {
                    throw AudioContainerMismatchException("Invalid WAV INFO item")
                }
                val content = ByteArray(size).also { list.get(it) }
                // The last item may lack its pad byte, which is then as good as zero.
                val pad = if (size % 2 == 1 && list.hasRemaining()) list.get().toInt() and 0xff else 0
                items += id to "$size:" + hex(MessageDigest.getInstance("SHA-256").digest(content)) + ":$pad"
            }
            return items
        }

        private fun aiff(input: RandomAccessFile): AudioContainerLayout {
            val length = input.length()
            if (length < 12 || input.ascii(0, 4) != "FORM" || input.ascii(8, 4) !in setOf("AIFF", "AIFC")) {
                throw AudioContainerMismatchException("Not an AIFF file")
            }
            input.seek(4)
            if ((input.readInt().toLong() and 0xffffffffL) + 8 != length) {
                throw AudioContainerMismatchException("FORM size does not match the file")
            }
            var payload: FileRegion? = null
            var commons = 0
            var tags = 0
            var id3Bytes = 0L
            val structure = mutableListOf<String>()
            val order = mutableListOf<String>()
            iffChunks(input, 12, length, littleEndian = false) { id, body ->
                order += if (id == "ID3 " || id == "id3 ") id else id + ":" + padByte(input, body)
                when (id) {
                    "SSND" -> {
                        if (payload != null) throw AudioContainerMismatchException("Several AIFF sound chunks")
                        payload = body
                        structure += "aiff:SSND"
                    }
                    "ID3 ", "id3 " -> {
                        if (++tags > 1) throw AudioContainerMismatchException("Several AIFF ID3 chunks")
                        id3Bytes = id3ContentBytes(input, body)
                        if (dataAfterId3Tag(input, body, id3Bytes)) throw AudioContainerMismatchException("Data after the tag in an AIFF ID3 chunk")
                    }
                    else -> {
                        if (id == "COMM") commons++
                        structure += "aiff:$id:" + digest(input, body)
                    }
                }
            }
            val audio = payload
            if (commons != 1 || audio == null) throw AudioContainerMismatchException("AIFF without one common and sound chunk")
            return AudioContainerLayout(listOf(audio), structure = structure, id3Bytes = id3Bytes, chunkOrder = order)
        }

        /** The size the ID3v2 header in the chunk [body] declares for its content; all of [body] without such a header. */
        private fun id3ContentBytes(input: RandomAccessFile, body: FileRegion): Long {
            if (body.length < 10 || input.ascii(body.start, 3) != "ID3") return body.length
            input.seek(body.start + 6)
            var size = 0L
            repeat(4) { size = (size shl 7) or (input.readUnsignedByte() and 0x7f).toLong() }
            return size
        }

        /**
         * Calls [chunk] for each chunk from [start] to [end]: its identifier and body. Odd-sized
         * chunks are followed by a pad byte, which only the last chunk of the file may lack.
         */
        private fun iffChunks(
            input: RandomAccessFile,
            start: Long,
            end: Long,
            littleEndian: Boolean,
            chunk: (String, FileRegion) -> Unit
        ) {
            var position = start
            var count = 0
            while (position < end) {
                if (++count > MAX_STRUCTURES || position + 8 > end) throw AudioContainerMismatchException("Truncated chunk")
                val id = input.ascii(position, 4)
                if (id.any { it.code !in 0x20..0x7e }) throw AudioContainerMismatchException("Invalid chunk identifier")
                input.seek(position + 4)
                val size = if (littleEndian) input.readIntLittleEndian() else input.readInt().toLong() and 0xffffffffL
                val body = FileRegion(position + 8, size)
                if (body.start + size > end) throw AudioContainerMismatchException("Chunk extends past the file")
                chunk(id, body)
                position = minOf(body.start + size + (size and 1), end)
            }
        }

        /**
         * The items of a WAV file's INFO list as stored, in order: identifier, and size, digest and
         * pad byte of the bytes. Read here rather than through the tag reader, which decodes every
         * item as UTF-8 and keeps one per field, so any change to an item is detected.
         */
        fun wavInfoItems(file: File): List<Pair<String, String>> = RandomAccessFile(file, "r").use { input ->
            val items = mutableListOf<Pair<String, String>>()
            iffChunks(input, 12, input.length(), littleEndian = true) { id, body ->
                if (isWavInfo(input, id, body)) items += infoItems(input, body)
            }
            items
        }

        /** The text of each INFO item [id], in order, up to its terminator; its bytes are taken as Latin-1. */
        fun wavInfoTexts(file: File, id: String): List<String> = RandomAccessFile(file, "r").use { input ->
            val texts = mutableListOf<String>()
            iffChunks(input, 12, input.length(), littleEndian = true) { chunk, body ->
                if (isWavInfo(input, chunk, body)) {
                    val end = body.start + body.length
                    var position = body.start + 4
                    while (position + 8 <= end) {
                        input.seek(position + 4)
                        val size = input.readIntLittleEndian()
                        if (size > end - position - 8) throw AudioContainerMismatchException("Invalid WAV INFO item")
                        if (input.ascii(position, 4) == id) {
                            texts += String(readBytes(input, FileRegion(position + 8, size)), Charsets.ISO_8859_1).substringBefore('\u0000')
                        }
                        position += 8 + size + (size and 1)
                    }
                }
            }
            texts
        }

        /**
         * The ID3v2 tag of an MP3, WAV or AIFF file as stored, with whatever follows it in its
         * chunk; null for a file without one. [read] refuses the files that have several.
         */
        fun id3Tag(file: File, kind: AudioContainerKind): ByteArray? = RandomAccessFile(file, "r").use { input ->
            var region: FileRegion? = null
            when (kind) {
                AudioContainerKind.MP3 -> if (input.length() >= ID3_HEADER_BYTES && input.ascii(0, 3) == "ID3") {
                    val whole = FileRegion(0, input.length())
                    region = FileRegion(0, ID3_HEADER_BYTES + id3ContentBytes(input, whole) + id3FooterBytes(input, 0))
                }
                AudioContainerKind.WAV, AudioContainerKind.AIFF ->
                    iffChunks(input, 12, input.length(), littleEndian = kind == AudioContainerKind.WAV) { id, body ->
                        if ((id == "ID3 " || id == "id3 ") && body.length > 0) region = body
                    }
                AudioContainerKind.FLAC, AudioContainerKind.MP4, AudioContainerKind.OGG_VORBIS -> Unit
            }
            region?.let { readBytes(input, it) }
        }

        /** The end of [file], where an ID3v1 tag would be. */
        fun tail(file: File, bytes: Int): ByteArray = RandomAccessFile(file, "r").use { input ->
            val count = minOf(input.length(), bytes.toLong())
            readBytes(input, FileRegion(input.length() - count, count))
        }

        /**
         * The Vorbis comments of a FLAC or Ogg Vorbis file, or null for a FLAC file without a block of
         * them. A comment that cannot be followed is an error, as is one the tag reader stops at: what
         * comes after it would not be known. They are found here on their own, and not with the code
         * that writes them.
         */
        fun vorbisComments(file: File, kind: AudioContainerKind): StoredVorbisComments? = RandomAccessFile(file, "r").use { input ->
            val stored = when (kind) {
                AudioContainerKind.FLAC -> {
                    val blocks = flacMetadata(input).ofType(FLAC_COMMENTS)
                    if (blocks.size > 1) throw AudioContainerMismatchException("Several FLAC comment blocks")
                    blocks.singleOrNull()?.let { readBytes(input, it) }
                }
                AudioContainerKind.OGG_VORBIS -> oggCommentHeader(input)
                else -> null
            } ?: return null
            val header = java.nio.ByteBuffer.wrap(stored).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            fun next(limit: Int): ByteArray {
                val size = if (header.remaining() >= 4) header.getInt() else -1
                if (size < 0 || size > minOf(limit, header.remaining())) throw AudioContainerMismatchException("Truncated Vorbis comment")
                return ByteArray(size).also { header.get(it) }
            }
            val vendor = hex(next(Int.MAX_VALUE))
            val count = if (header.remaining() >= 4) header.getInt() else -1
            if (count < 0) throw AudioContainerMismatchException("Truncated Vorbis comments")
            val comments = mutableListOf<StoredVorbisComment>()
            repeat(count) {
                val comment = next(StoredVorbisHeader.MAX_COMMENT_BYTES)
                val separator = comment.indexOf('='.code.toByte())
                val name = if (separator < 0) "" else String(comment, 0, separator, Charsets.UTF_8).uppercase(java.util.Locale.ROOT)
                comments += StoredVorbisComment(name, hex(MessageDigest.getInstance("SHA-256").digest(comment)))
            }
            val trailing = ByteArray(header.remaining()).also { header.get(it) }
            if (kind == AudioContainerKind.OGG_VORBIS && (trailing.isEmpty() || trailing[0].toInt() and 1 == 0)) {
                throw AudioContainerMismatchException("Vorbis comments without their framing bit")
            }
            StoredVorbisComments(vendor, comments, hex(trailing))
        }

        /** The second packet of an Ogg Vorbis file, from its vendor string on. */
        private fun oggCommentHeader(input: RandomAccessFile): ByteArray {
            val packet = java.io.ByteArrayOutputStream()
            var packets = 0
            var position = 0L
            while (packets < 2) {
                if (position + OGG_HEADER_BYTES > input.length() || input.ascii(position, 4) != "OggS") {
                    throw AudioContainerMismatchException("Not an Ogg page")
                }
                input.seek(position + OGG_HEADER_BYTES - 1)
                val segments = ByteArray(input.readUnsignedByte())
                input.readFully(segments)
                position += OGG_HEADER_BYTES + segments.size
                segments.forEach { segment ->
                    val size = segment.toInt() and 0xff
                    if (packets == 1) packet.write(readBytes(input, FileRegion(position, size.toLong())), 0, size)
                    position += size
                    if (size < 255) packets++
                }
            }
            val bytes = packet.toByteArray()
            if (bytes.size < 7 || String(bytes, 0, 7, Charsets.ISO_8859_1) != "\u0003vorbis") {
                throw AudioContainerMismatchException("No Vorbis comment header")
            }
            return bytes.copyOfRange(7, bytes.size)
        }

        /**
         * The metadata an MP4 file stores, read from its boxes rather than through the tag reader,
         * which skips some items, keeps only the first value of others and takes any freeform
         * value for text.
         */
        fun mp4Metadata(file: File): StoredMp4Metadata = RandomAccessFile(file, "r").use { input ->
            val items = LinkedHashMap<String, MutableList<String>>()
            val other = mutableListOf<String>()
            collectMp4Metadata(input, FileRegion(0, input.length()), "", items, other, depth = 0)
            StoredMp4Metadata(items, other)
        }

        private fun collectMp4Metadata(
            input: RandomAccessFile,
            region: FileRegion,
            path: String,
            items: MutableMap<String, MutableList<String>>,
            other: MutableList<String>,
            depth: Int
        ) {
            if (depth > 8) throw AudioContainerMismatchException("MP4 nested too deeply")
            mp4Boxes(input, region) { type, body ->
                val name = "$path/$type"
                fun descend(into: FileRegion) = collectMp4Metadata(input, into, name, items, other, depth + 1)
                when {
                    name == "/moov" || name == "/moov/udta" -> descend(body)
                    path.startsWith("/moov") && type in MP4_CONTAINERS -> descend(body)
                    // The movie's metadata box: a version and flags, then its children.
                    name == "/moov/meta" || name == "/moov/udta/meta" -> {
                        if (body.length < 4) throw AudioContainerMismatchException("Truncated MP4 metadata")
                        descend(FileRegion(body.start + 4, body.length - 4))
                    }
                    path.endsWith("/meta") && type == "ilst" -> mp4Boxes(input, body) { id, item ->
                        if (item.length > 0) {
                            val (key, value) = mp4Item(input, id, item)
                            items.getOrPut(key) { mutableListOf() } += value
                        }
                    }
                    type == "free" || type == "skip" -> Unit
                    path.startsWith("/moov/udta") || path == "/moov/meta" || type == "udta" || type == "meta" ->
                        other += "$name:" + digest(input, body)
                }
            }
        }

        /** An item's identifier as the tag reader names it, and its stored content. */
        private fun mp4Item(input: RandomAccessFile, id: String, item: FileRegion): Pair<String, String> {
            var key = id
            // Not every item consists of boxes (MediaMonkey's `AAPR`).
            if (id != "----" && (item.length < 8 || input.ascii(item.start + 4, 4) != "data")) return key to digest(input, item)
            val content = StringBuilder()
            mp4Boxes(input, item) { type, body ->
                when {
                    id == "----" && (type == "mean" || type == "name") && body.length >= 4 ->
                        key += ":" + String(readBytes(input, FileRegion(body.start + 4, body.length - 4)), Charsets.UTF_8)
                    type == "data" && body.length >= 8 -> {
                        input.seek(body.start)
                        val format = input.readInt()
                        val locale = input.readInt()
                        // Numbers are stored with either type; the tag writer picks one by the item.
                        val number = format == MP4_IMPLICIT || format == MP4_INTEGER
                        content.append("data:").append(if (number) "number" else format.toString()).append(':').append(locale).append(':')
                            .append(digest(input, FileRegion(body.start + 8, body.length - 8))).append(';')
                    }
                    else -> content.append(type).append(':').append(digest(input, body)).append(';')
                }
            }
            return key to content.toString()
        }

        private const val MP4_IMPLICIT = 0
        private const val MP4_INTEGER = 21

        /** Calls [box] for each box in [region]: its type and body. Fewer than eight bytes at the end are padding. */
        private fun mp4Boxes(input: RandomAccessFile, region: FileRegion, box: (String, FileRegion) -> Unit) {
            var position = region.start
            val end = region.start + region.length
            var count = 0
            while (position + 8 <= end) {
                if (++count > MAX_STRUCTURES) throw AudioContainerMismatchException("Too many MP4 boxes")
                input.seek(position)
                var size = input.readInt().toLong() and 0xffffffffL
                val type = input.ascii(position + 4, 4)
                var header = 8L
                if (size == 1L && position + 16 <= end) {
                    input.seek(position + 8)
                    size = input.readLong()
                    header = 16L
                } else if (size == 0L) {
                    size = end - position
                }
                if (size < header || size > end - position) throw AudioContainerMismatchException("Invalid MP4 box size")
                box(type, FileRegion(position + header, size - header))
                position += size
            }
        }

        private fun readBytes(input: RandomAccessFile, region: FileRegion): ByteArray {
            input.seek(region.start)
            return ByteArray(region.length.toInt()).also { input.readFully(it) }
        }

        private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

        /**
         * Ogg pages hold one Vorbis stream ([AudioContainerLayout] describes what is compared).
         * Only [structure] is used: the packets are compared by digest, wherever their pages are.
         */
        private fun oggVorbis(input: RandomAccessFile): AudioContainerLayout {
            val length = input.length()
            val header = ByteArray(OGG_HEADER_BYTES)
            val segments = ByteArray(255)
            val body = ByteArray(255 * 255)
            val headerPackets = arrayOfNulls<String>(3)
            val headerPrefixes = Array(3) { StringBuilder() }
            var headerDigest: MessageDigest? = null
            val audio = MessageDigest.getInstance("SHA-256")
            var audioPackets = 0L
            var packets = 0L
            var packetLength = 0L
            var inPacket = false
            var serial = 0
            var sequence = 0L
            var ended = false
            var position = 0L
            var version1: String? = null
            val trailer = java.nio.ByteBuffer.allocate(17)
            while (position < length) {
                if (position > 0 && length - position == VERSION1_TAG_BYTES && input.ascii(position, 3) == "TAG") {
                    version1 = digest(input, FileRegion(position, VERSION1_TAG_BYTES))
                    break
                }
                if (ended) throw AudioContainerMismatchException("Data after the end of the Ogg stream")
                if (position + OGG_HEADER_BYTES > length) throw AudioContainerMismatchException("Truncated Ogg page")
                input.seek(position)
                input.readFully(header)
                if (String(header, 0, 4, Charsets.ISO_8859_1) != "OggS" || header[4] != 0.toByte()) {
                    throw AudioContainerMismatchException("Not an Ogg page")
                }
                val flags = header[5].toInt() and 0xff
                val granule = java.nio.ByteBuffer.wrap(header, 6, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).long
                val pageSerial = java.nio.ByteBuffer.wrap(header, 14, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
                val pageSequence = java.nio.ByteBuffer.wrap(header, 18, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
                val storedCrc = java.nio.ByteBuffer.wrap(header, 22, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
                val segmentCount = header[26].toInt() and 0xff
                input.readFully(segments, 0, segmentCount)
                var bodyLength = 0
                for (index in 0 until segmentCount) bodyLength += segments[index].toInt() and 0xff
                if (position + OGG_HEADER_BYTES + segmentCount + bodyLength > length) throw AudioContainerMismatchException("Truncated Ogg page")
                input.readFully(body, 0, bodyLength)
                for (index in 22 until 26) header[index] = 0
                var crc = oggCrc(0, header, OGG_HEADER_BYTES)
                crc = oggCrc(crc, segments, segmentCount)
                crc = oggCrc(crc, body, bodyLength)
                if (crc != storedCrc) throw AudioContainerMismatchException("Invalid Ogg page checksum")
                val first = sequence == 0L
                if (first) serial = pageSerial
                if (pageSerial != serial || (flags and 0x02 != 0) != first || pageSequence != sequence) {
                    throw AudioContainerMismatchException("Not a single Ogg stream")
                }
                if ((flags and 0x01 != 0) != inPacket || flags and 0xf8 != 0) throw AudioContainerMismatchException("Invalid Ogg packet continuation")
                // Packets completed on this page; the last of them carries the page's granule position.
                var completed = 0
                var offset = 0
                var lastEnd = -1
                for (index in 0 until segmentCount) if ((segments[index].toInt() and 0xff) < 255) lastEnd = index
                for (index in 0 until segmentCount) {
                    val size = segments[index].toInt() and 0xff
                    if (!inPacket) {
                        inPacket = true
                        packetLength = 0
                        headerDigest = if (packets < 3) MessageDigest.getInstance("SHA-256") else null
                    }
                    if (packets < 3) {
                        headerDigest!!.update(body, offset, size)
                        val prefix = headerPrefixes[packets.toInt()]
                        var byte = offset
                        while (prefix.length < 7 && byte < offset + size) prefix.append((body[byte++].toInt() and 0xff).toChar())
                    } else {
                        audio.update(body, offset, size)
                    }
                    packetLength += size
                    offset += size
                    if (size < 255) {
                        inPacket = false
                        completed++
                        val last = index == lastEnd
                        if (packets < 3) {
                            headerPackets[packets.toInt()] = headerDigest!!.digest().joinToString("") { "%02x".format(it) }
                        } else {
                            // Each packet is closed by its length and where it ends, so the digest is unambiguous.
                            trailer.clear()
                            trailer.putLong(packetLength).putLong(if (last) granule else -1L)
                            trailer.put(((if (last) 1 else 0) or (if (last && flags and 0x04 != 0) 2 else 0)).toByte())
                            audio.update(trailer.array())
                            audioPackets++
                        }
                        packets++
                    }
                }
                // The identification header is alone on the first page.
                if (first && (completed != 1 || inPacket)) throw AudioContainerMismatchException("Unexpected first Ogg page")
                if (flags and 0x04 != 0) ended = true
                sequence++
                position += OGG_HEADER_BYTES + segmentCount + bodyLength
            }
            if (inPacket || audioPackets == 0L) throw AudioContainerMismatchException("Incomplete Ogg stream")
            val expected = listOf("\u0001vorbis", "\u0003vorbis", "\u0005vorbis")
            if ((0 until 3).any { headerPrefixes[it].toString() != expected[it] }) throw AudioContainerMismatchException("Not an Ogg Vorbis stream")
            return AudioContainerLayout(
                payload = emptyList(),
                structure = listOf(
                    "ogg:serial:$serial",
                    "ogg:identification:${headerPackets[0]}",
                    "ogg:setup:${headerPackets[2]}",
                    "ogg:audio:$audioPackets:" + audio.digest().joinToString("") { "%02x".format(it) }
                ) + listOfNotNull(version1?.let { "ogg:id3v1:$it" })
            )
        }

        private const val OGG_HEADER_BYTES = 27
        private const val VERSION1_TAG_BYTES = 128L

        private val OGG_CRC_TABLE = IntArray(256) { index ->
            var value = index shl 24
            repeat(8) { value = if (value and 0x80000000.toInt() != 0) (value shl 1) xor 0x04c11db7 else value shl 1 }
            value
        }

        /** The Ogg page checksum (CRC-32, polynomial 0x04c11db7, unreflected) continued over [count] bytes. */
        internal fun oggCrc(crc: Int, bytes: ByteArray, count: Int): Int {
            var value = crc
            for (index in 0 until count) {
                value = (value shl 8) xor OGG_CRC_TABLE[((value ushr 24) xor (bytes[index].toInt() and 0xff)) and 0xff]
            }
            return value
        }

        private fun RandomAccessFile.readIntLittleEndian(): Long =
            (Integer.reverseBytes(readInt()).toLong()) and 0xffffffffL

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
