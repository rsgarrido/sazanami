package io.github.rsgarrido.sazanami.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.random.Random
import org.jaudiotagger.audio.ogg.util.OggCRCFactory

/**
 * Small, structurally valid WAV, AIFF and Ogg Vorbis files built byte by byte for artwork write
 * tests: real containers the existing tag reader and writer accept, with synthetic metadata and
 * deterministic pseudo-random "audio" whose bytes can be compared after a write. They are not
 * meant to decode as sound. Ogg page checksums come from jaudiotagger's own implementation, so
 * the layout check is compared against an independent one. Nothing here touches any file
 * outside the directory a test passes in.
 */
internal object ArtworkContainerFixtures {

    // --- ID3 (inside WAV and AIFF chunks) ---------------------------------------------------------

    /** An ID3v2.3 tag holding [frames] (see [LyricsAudioFixtures]'s frame helpers) and [padding]. */
    fun id3Tag(frames: List<ByteArray>, padding: Int = 128): ByteArray {
        val body = ByteArrayOutputStream()
        frames.forEach(body::write)
        body.write(ByteArray(padding))
        val size = body.size()
        return "ID3".ascii() + byteArrayOf(3, 0, 0) + byteArrayOf(
            (size shr 21 and 0x7f).toByte(),
            (size shr 14 and 0x7f).toByte(),
            (size shr 7 and 0x7f).toByte(),
            (size and 0x7f).toByte()
        ) + body.toByteArray()
    }

    /** Title, artist, and a front cover, back cover and disc picture, in that order. */
    fun defaultId3(): ByteArray = id3Tag(
        listOf(
            LyricsAudioFixtures.id3Text(3, "TIT2", "Synthetic title"),
            LyricsAudioFixtures.id3Text(3, "TPE1", "Synthetic Artist"),
            LyricsAudioFixtures.id3Apic(3, EmbeddedArtworkFixtures.FRONT, pictureType = 3, description = "Cover"),
            LyricsAudioFixtures.id3Apic(3, EmbeddedArtworkFixtures.BACK, pictureType = 4, description = "Back side"),
            LyricsAudioFixtures.id3Apic(3, EmbeddedArtworkFixtures.MEDIA, pictureType = 6, description = "Disc")
        )
    )

    fun pcm(size: Int = 2000, seed: Int = 21): ByteArray = Random(seed).nextBytes(size)

    // --- WAV ----------------------------------------------------------------------------------------

    /** A WAV INFO item: identifier and raw bytes (NUL-terminated text, as most writers store it). */
    fun infoItem(id: String, text: String): Pair<String, ByteArray> = id to (text.toByteArray(Charsets.UTF_8) + byteArrayOf(0))

    /**
     * A mono 16-bit PCM WAV: `fmt `, `bext`, `data`, an odd-sized unknown `Xtra` chunk, then
     * (unless null) an INFO list and an `id3 ` chunk. [infoBeforeData] places the INFO list
     * before the audio instead, which moves when the list changes size but must not change.
     * [extraChunks] are appended as given (for example a second list).
     */
    fun wav(
        directory: File,
        name: String = "synthetic.wav",
        id3: ByteArray? = defaultId3(),
        info: List<Pair<String, ByteArray>>? = listOf(infoItem("INAM", "Info title"), infoItem("ISFT", "Synthetic encoder")),
        infoBeforeData: Boolean = false,
        extraChunks: List<Pair<String, ByteArray>> = emptyList(),
        audio: ByteArray = pcm()
    ): File {
        val format = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(1).putShort(1).putInt(8_000).putInt(16_000).putShort(2).putShort(16).array()
        val chunks = ByteArrayOutputStream()
        chunks.write(riffChunk("fmt ", format))
        chunks.write(riffChunk("bext", "minimal-broadcast-extension".ascii()))
        if (info != null && infoBeforeData) chunks.write(riffChunk("LIST", infoList(info)))
        chunks.write(riffChunk("data", audio))
        chunks.write(riffChunk("Xtra", byteArrayOf(9, 8, 7, 6, 5)))
        if (info != null && !infoBeforeData) chunks.write(riffChunk("LIST", infoList(info)))
        if (id3 != null) chunks.write(riffChunk("id3 ", id3))
        extraChunks.forEach { (id, body) -> chunks.write(riffChunk(id, body)) }
        val body = chunks.toByteArray()
        val bytes = "RIFF".ascii() + le32(body.size + 4) + "WAVE".ascii() + body
        return File(directory, name).apply { writeBytes(bytes) }
    }

    fun infoList(items: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("INFO".ascii())
        items.forEach { (id, bytes) -> out.write(riffChunk(id, bytes)) }
        return out.toByteArray()
    }

    /** A `LIST`/`adtl` body with one cue label. */
    fun cueLabels(): ByteArray = "adtl".ascii() + riffChunk("labl", le32(1) + "Intro".ascii() + byteArrayOf(0))

    private fun riffChunk(id: String, body: ByteArray): ByteArray =
        id.ascii() + le32(body.size) + body + if (body.size % 2 == 1) byteArrayOf(0) else ByteArray(0)

    /** Each RIFF (little-endian) or AIFF (big-endian) chunk at the top level: identifier to body bytes. */
    fun chunks(file: File, littleEndian: Boolean): List<Pair<String, ByteArray>> {
        val bytes = file.readBytes()
        val result = mutableListOf<Pair<String, ByteArray>>()
        var offset = 12
        while (offset + 8 <= bytes.size) {
            val id = String(bytes, offset, 4, Charsets.ISO_8859_1)
            val size = ByteBuffer.wrap(bytes, offset + 4, 4).order(if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN).int
            result += id to bytes.copyOfRange(offset + 8, offset + 8 + size)
            offset += 8 + size + (size and 1)
        }
        return result
    }

    fun chunk(file: File, id: String, littleEndian: Boolean): ByteArray =
        chunks(file, littleEndian).single { it.first == id }.second

    /** The file position of the first body byte of the chunk [id]. */
    fun chunkBodyOffset(file: File, id: String, littleEndian: Boolean): Long {
        var offset = 12L
        chunks(file, littleEndian).forEach { (chunkId, body) ->
            if (chunkId == id) return offset + 8
            offset += 8 + body.size + (body.size and 1)
        }
        error("Missing chunk $id")
    }

    // --- AIFF ---------------------------------------------------------------------------------------

    /** A mono 16-bit 8 kHz AIFF: `COMM`, an odd-sized `NAME`, `SSND`, then (unless null) `ID3 `. */
    fun aiff(
        directory: File,
        name: String = "synthetic.aiff",
        id3: ByteArray? = defaultId3(),
        extraChunks: List<Pair<String, ByteArray>> = emptyList(),
        audio: ByteArray = pcm()
    ): File {
        // 8000 Hz as an 80-bit extended float: exponent 16383 + 12, mantissa 8000 << 51.
        val rate = byteArrayOf(0x40, 0x0b, 0xfa.toByte(), 0, 0, 0, 0, 0, 0, 0)
        val common = ByteBuffer.allocate(8).putShort(1).putInt(audio.size / 2).putShort(16).array() + rate
        val chunks = ByteArrayOutputStream()
        chunks.write(aiffChunk("COMM", common))
        chunks.write(aiffChunk("NAME", "Synthetic name".ascii() + "!".ascii()))
        chunks.write(aiffChunk("SSND", ByteArray(8) + audio))
        if (id3 != null) chunks.write(aiffChunk("ID3 ", id3))
        extraChunks.forEach { (id, body) -> chunks.write(aiffChunk(id, body)) }
        val body = chunks.toByteArray()
        val bytes = "FORM".ascii() + be32(body.size + 4) + "AIFF".ascii() + body
        return File(directory, name).apply { writeBytes(bytes) }
    }

    private fun aiffChunk(id: String, body: ByteArray): ByteArray =
        id.ascii() + be32(body.size) + body + if (body.size % 2 == 1) byteArrayOf(0) else ByteArray(0)

    // --- Ogg Vorbis ----------------------------------------------------------------------------------

    class OggPacket(val bytes: ByteArray, val granule: Long)

    /** A Vorbis identification header: mono, 8 kHz, 64 kbit/s nominal. */
    fun vorbisIdentification(codec: String = "\u0001vorbis"): ByteArray =
        codec.ascii() + le32(0) + byteArrayOf(1) + le32(8_000) + le32(0) + le32(64_000) + le32(0) + byteArrayOf(0xb8.toByte(), 1)

    /** A Vorbis comment header with [comments] (`KEY=value`) and the framing bit. */
    fun vorbisComment(comments: List<String>, vendor: String = "Synthetic vendor"): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("\u0003vorbis".ascii())
        val vendorBytes = vendor.toByteArray(Charsets.UTF_8)
        out.write(le32(vendorBytes.size))
        out.write(vendorBytes)
        out.write(le32(comments.size))
        comments.forEach { comment ->
            val bytes = comment.toByteArray(Charsets.UTF_8)
            out.write(le32(bytes.size))
            out.write(bytes)
        }
        out.write(1)
        return out.toByteArray()
    }

    /** A setup header; its codebooks are not decoded by the tag reader or writer. */
    fun vorbisSetup(): ByteArray = "\u0005vorbis".ascii() + Random(31).nextBytes(48)

    /** A `METADATA_BLOCK_PICTURE` comment for [data]. */
    fun vorbisPicture(data: ByteArray, pictureType: Int = 3, description: String = "Front"): String =
        "METADATA_BLOCK_PICTURE=" + Base64.getEncoder().encodeToString(LyricsAudioFixtures.flacPicture(data, pictureType, description))

    fun defaultVorbisComments(): List<String> = listOf(
        "TITLE=Synthetic title",
        "ARTIST=Synthetic Artist",
        "COMMENT=A comment that must survive",
        vorbisPicture(EmbeddedArtworkFixtures.FRONT, 3, "Cover"),
        vorbisPicture(EmbeddedArtworkFixtures.BACK, 4, "Back side")
    )

    /** Audio packets of varied sizes (several span pages), each 128 samples on. */
    fun vorbisAudio(count: Int = 24, seed: Int = 41): List<OggPacket> {
        val random = Random(seed)
        return (1..count).map { index ->
            // A leading zero bit marks an audio packet; avoid an accidental capture pattern.
            OggPacket(ByteArray(40 + random.nextInt(500)) { (random.nextInt(1, 0x4f)).toByte() }.also { it[0] = 0 }, index * 128L)
        }
    }

    /**
     * An Ogg Vorbis file: the identification header alone on the first page, the comment and
     * setup headers on the next (or on as many pages as [headerSegments] lacing values per page
     * need), then [audio] on pages of at most [audioSegments] lacing values, the last marked as
     * the end of the stream. A [commentHeader] replaces the one made of [comments]; with
     * [audioOnHeaderPage] the audio begins on the page the headers end on.
     */
    fun oggVorbis(
        directory: File,
        name: String = "synthetic.ogg",
        comments: List<String> = defaultVorbisComments(),
        audio: List<OggPacket> = vorbisAudio(),
        serial: Int = 0x5a4e4d,
        headerSegments: Int = 255,
        audioSegments: Int = 3,
        identification: ByteArray = vorbisIdentification(),
        commentHeader: ByteArray = vorbisComment(comments),
        audioOnHeaderPage: Boolean = false
    ): File = File(directory, name).apply {
        writeBytes(oggStream(serial, comments, audio, headerSegments, audioSegments, identification, commentHeader, audioOnHeaderPage))
    }

    fun oggStream(
        serial: Int,
        comments: List<String> = defaultVorbisComments(),
        audio: List<OggPacket> = vorbisAudio(),
        headerSegments: Int = 255,
        audioSegments: Int = 3,
        identification: ByteArray = vorbisIdentification(),
        commentHeader: ByteArray = vorbisComment(comments),
        audioOnHeaderPage: Boolean = false
    ): ByteArray {
        val pages = mutableListOf<PageSpec>()
        pages += paginate(listOf(OggPacket(identification, 0)), 255)
        val headers = listOf(OggPacket(commentHeader, 0), OggPacket(vorbisSetup(), 0))
        if (audioOnHeaderPage) {
            pages += paginate(headers + audio, headerSegments)
        } else {
            pages += paginate(headers, headerSegments)
            pages += paginate(audio, audioSegments)
        }
        val out = ByteArrayOutputStream()
        pages.forEachIndexed { index, page ->
            val flags = (if (page.continued) 1 else 0) or (if (index == 0) 2 else 0) or (if (index == pages.lastIndex) 4 else 0)
            out.write(page.serialize(flags, serial, index))
        }
        return out.toByteArray()
    }

    class PageSpec(val continued: Boolean, val granule: Long, val lacing: ByteArray, val body: ByteArray) {
        fun serialize(flags: Int, serial: Int, sequence: Int): ByteArray {
            val header = ByteBuffer.allocate(27 + lacing.size).order(ByteOrder.LITTLE_ENDIAN)
            header.put("OggS".toByteArray(Charsets.ISO_8859_1)).put(0.toByte()).put(flags.toByte()).putLong(granule).putInt(serial).putInt(sequence).putInt(0)
            header.put(lacing.size.toByte()).put(lacing)
            return ArtworkContainerFixtures.withChecksum(header.array() + body)
        }
    }

    /** Pages of at most [maxSegments] lacing values; a page's granule is that of its last completed packet. */
    private fun paginate(packets: List<OggPacket>, maxSegments: Int): List<PageSpec> {
        val pages = mutableListOf<PageSpec>()
        var lacing = ByteArrayOutputStream()
        var body = ByteArrayOutputStream()
        var continued = false
        var granule = -1L
        var midPacket = false
        fun flush() {
            pages += PageSpec(continued, granule, lacing.toByteArray(), body.toByteArray())
            lacing = ByteArrayOutputStream()
            body = ByteArrayOutputStream()
            continued = midPacket
            granule = -1L
        }
        packets.forEach { packet ->
            val values = List(packet.bytes.size / 255) { 255 } + (packet.bytes.size % 255)
            var offset = 0
            values.forEachIndexed { index, value ->
                if (lacing.size() == maxSegments) flush()
                lacing.write(value)
                body.write(packet.bytes, offset, value)
                offset += value
                midPacket = index < values.lastIndex
                if (!midPacket) granule = packet.granule
            }
        }
        if (lacing.size() > 0) flush()
        return pages
    }

    /** [page] with its checksum field set, by jaudiotagger's Ogg checksum. */
    fun withChecksum(page: ByteArray): ByteArray {
        for (index in 22 until 26) page[index] = 0
        OggCRCFactory.computeCRC(page).copyInto(page, 22)
        return page
    }

    /** Each page of an Ogg file: its file position and length. */
    fun oggPages(file: File): List<LongRange> {
        val bytes = file.readBytes()
        val pages = mutableListOf<LongRange>()
        var offset = 0
        while (offset + 27 <= bytes.size) {
            val segments = bytes[offset + 26].toInt() and 0xff
            var length = 27 + segments
            for (index in 0 until segments) length += bytes[offset + 27 + index].toInt() and 0xff
            pages += offset.toLong() until (offset + length).toLong()
            offset += length
        }
        return pages
    }

    /** Applies [change] to the bytes of the page at [index] (negative: from the end), then re-checksums it. */
    fun rewriteOggPage(file: File, index: Int, change: (ByteArray) -> Unit) {
        val pages = oggPages(file)
        val range = pages[if (index < 0) pages.size + index else index]
        RandomAccessFile(file, "rw").use { output ->
            val page = ByteArray((range.last - range.first + 1).toInt())
            output.seek(range.first)
            output.readFully(page)
            change(page)
            output.seek(range.first)
            output.write(withChecksum(page))
        }
    }

    // --- Bytes -----------------------------------------------------------------------------------------

    fun le32(value: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

    private fun be32(value: Int): ByteArray = ByteBuffer.allocate(4).putInt(value).array()

    private fun String.ascii(): ByteArray = toByteArray(Charsets.ISO_8859_1)
}
