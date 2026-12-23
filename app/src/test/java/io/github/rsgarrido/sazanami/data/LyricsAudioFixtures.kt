package io.github.rsgarrido.sazanami.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/**
 * Small, structurally valid audio files built byte by byte for embedded lyrics write tests: real
 * containers the existing tag reader and writer accept, with synthetic metadata and a
 * deterministic pseudo-random "audio" payload whose bytes can be compared after a write. They
 * are not meant to decode as sound. Nothing here reads or writes any file outside the directory
 * a test passes in.
 */
internal object LyricsAudioFixtures {
    val ARTWORK: ByteArray = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) + Random(7).nextBytes(256)

    // --- MP3 -----------------------------------------------------------------------------------

    /** One MPEG-1 Layer III frame header: 128 kbit/s, 44.1 kHz, no padding, no CRC (417 bytes). */
    private val MPEG_HEADER = byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x90.toByte(), 0x00)
    private const val MPEG_FRAME_BYTES = 417

    fun mpegFrames(count: Int = 24, seed: Int = 1): ByteArray {
        val random = Random(seed)
        val out = ByteArrayOutputStream()
        repeat(count) {
            out.write(MPEG_HEADER)
            // Non-zero bytes avoid an accidental Xing/Info or ID3v1 marker in the payload.
            out.write(ByteArray(MPEG_FRAME_BYTES - 4) { (random.nextInt(1, 128)).toByte() })
        }
        return out.toByteArray()
    }

    /**
     * An MP3 file: an ID3v2.[version] tag holding [frames] (see the frame helpers) plus
     * [padding] zero bytes, MPEG frames, and optionally an ID3v1 tag. Without [id3v2] the file
     * starts directly with the MPEG frames ([version], [frames] and [padding] are then unused).
     */
    fun mp3(
        directory: File,
        name: String = "synthetic.mp3",
        version: Int = 4,
        frames: List<ByteArray> = defaultId3Frames(version),
        padding: Int = 2048,
        id3v1: Boolean = true,
        audio: ByteArray = mpegFrames(),
        id3v2: Boolean = true
    ): File {
        val out = ByteArrayOutputStream()
        if (id3v2) {
            val body = ByteArrayOutputStream()
            frames.forEach(body::write)
            body.write(ByteArray(padding))
            out.write("ID3".toByteArray(Charsets.ISO_8859_1))
            out.write(byteArrayOf(version.toByte(), 0, 0))
            out.write(syncsafe(body.size()))
            out.write(body.toByteArray())
        }
        out.write(audio)
        if (id3v1) out.write(id3v1Tag())
        return File(directory, name).apply { writeBytes(out.toByteArray()) }
    }

    fun defaultId3Frames(version: Int): List<ByteArray> = listOf(
        id3Text(version, "TIT2", if (version == 4) "Synthetic wave 波" else "Synthetic wave"),
        id3Text(version, "TPE1", "Synthetic Artist"),
        id3Text(version, "TALB", "Synthetic Album"),
        id3Text(version, "TRCK", "3/9"),
        id3Comment(version, "A comment that must survive"),
        id3Apic(version, ARTWORK)
    )

    fun id3Text(version: Int, id: String, text: String): ByteArray = id3Frame(version, id, encoded(version, text, terminated = false))

    /** A comment; one with a [description] is how applications store values of their own. */
    fun id3Comment(version: Int, text: String, description: String = ""): ByteArray {
        val body = ByteArrayOutputStream()
        body.write(encoding(version))
        body.write("eng".toByteArray(Charsets.ISO_8859_1))
        body.write(encodedText(version, description, terminated = true))
        body.write(encodedText(version, text, terminated = false))
        return id3Frame(version, "COMM", body.toByteArray())
    }

    fun id3Uslt(version: Int, language: String, description: String, lyric: String): ByteArray {
        val body = ByteArrayOutputStream()
        body.write(encoding(version))
        body.write(language.padEnd(3, ' ').take(3).toByteArray(Charsets.ISO_8859_1))
        body.write(encodedText(version, description, terminated = true))
        body.write(encodedText(version, lyric, terminated = false))
        return id3Frame(version, "USLT", body.toByteArray())
    }

    /** An attached picture; by default a PNG front cover (type 3) without a description. */
    fun id3Apic(
        version: Int,
        data: ByteArray,
        pictureType: Int = 3,
        description: String = "",
        mimeType: String = "image/png"
    ): ByteArray {
        val body = ByteArrayOutputStream()
        body.write(0)
        body.write(mimeType.toByteArray(Charsets.ISO_8859_1))
        body.write(0)
        body.write(pictureType)
        body.write(description.toByteArray(Charsets.ISO_8859_1))
        body.write(0)
        body.write(data)
        return id3Frame(version, "APIC", body.toByteArray())
    }

    /** A timed lyrics frame (one line at 1 s), which the writer must not contradict. */
    fun id3Sylt(version: Int): ByteArray {
        val body = ByteArrayOutputStream()
        body.write(0)
        body.write("eng".toByteArray(Charsets.ISO_8859_1))
        body.write(2)
        body.write(1)
        body.write(0)
        body.write("Timed line".toByteArray(Charsets.ISO_8859_1))
        body.write(0)
        body.write(byteArrayOf(0, 0, 0x03, 0xe8.toByte()))
        return id3Frame(version, "SYLT", body.toByteArray())
    }

    private fun id3Frame(version: Int, id: String, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(id.toByteArray(Charsets.ISO_8859_1))
        out.write(if (version == 4) syncsafe(body.size) else ByteBuffer.allocate(4).putInt(body.size).array())
        out.write(byteArrayOf(0, 0))
        out.write(body)
        return out.toByteArray()
    }

    /** UTF-8 in v2.4, UTF-16 with a byte order mark in v2.3. */
    private fun encoding(version: Int): Int = if (version == 4) 3 else 1

    private fun encoded(version: Int, text: String, terminated: Boolean): ByteArray =
        byteArrayOf(encoding(version).toByte()) + encodedText(version, text, terminated)

    private fun encodedText(version: Int, text: String, terminated: Boolean): ByteArray = if (version == 4) {
        text.toByteArray(Charsets.UTF_8) + if (terminated) byteArrayOf(0) else byteArrayOf()
    } else {
        byteArrayOf(0xff.toByte(), 0xfe.toByte()) + text.toByteArray(Charsets.UTF_16LE) +
            if (terminated) byteArrayOf(0, 0) else byteArrayOf()
    }

    private fun id3v1Tag(): ByteArray {
        val tag = ByteArray(128)
        fun put(offset: Int, length: Int, text: String) {
            text.toByteArray(Charsets.ISO_8859_1).copyInto(tag, offset, 0, minOf(length, text.length))
        }
        put(0, 3, "TAG")
        put(3, 30, "Synthetic v1 title")
        put(33, 30, "Synthetic v1 artist")
        put(63, 30, "Synthetic v1 album")
        put(93, 4, "2024")
        put(97, 28, "v1 comment")
        tag[126] = 3
        tag[127] = 12
        return tag
    }

    private fun syncsafe(value: Int): ByteArray = byteArrayOf(
        ((value shr 21) and 0x7f).toByte(), ((value shr 14) and 0x7f).toByte(),
        ((value shr 7) and 0x7f).toByte(), (value and 0x7f).toByte()
    )

    // --- FLAC ----------------------------------------------------------------------------------

    /**
     * Native FLAC with stream info, seek table, application, comments, picture and padding blocks.
     * [pictures] (bodies from [flacPicture]), when given, replace the single default [picture].
     */
    fun flac(
        directory: File,
        name: String = "synthetic.flac",
        comments: List<Pair<String, String>> = listOf("TITLE" to "Synthetic wave 波", "ARTIST" to "Synthetic Artist"),
        vendor: String = "Synthetic vendor 1.0",
        picture: Boolean = true,
        padding: Int = 2048,
        audio: ByteArray = flacFrames(),
        pictures: List<ByteArray>? = null
    ): File {
        val blocks = mutableListOf(0 to streamInfo(), 3 to seekTable(), 2 to application(), 4 to vorbisComment(vendor, comments))
        (pictures ?: if (picture) listOf(pictureBlock(ARTWORK)) else emptyList()).forEach { blocks += 6 to it }
        if (padding > 0) blocks += 1 to ByteArray(padding)
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray(Charsets.ISO_8859_1))
        blocks.forEachIndexed { index, (type, body) ->
            val last = index == blocks.lastIndex
            out.write((if (last) 0x80 else 0) or type)
            out.write(byteArrayOf((body.size shr 16).toByte(), (body.size shr 8).toByte(), body.size.toByte()))
            out.write(body)
        }
        out.write(audio)
        return File(directory, name).apply { writeBytes(out.toByteArray()) }
    }

    fun flacFrames(seed: Int = 2): ByteArray {
        val random = Random(seed)
        val out = ByteArrayOutputStream()
        repeat(8) {
            out.write(byteArrayOf(0xff.toByte(), 0xf8.toByte()))
            out.write(ByteArray(1022) { random.nextInt(1, 255).toByte() })
        }
        return out.toByteArray()
    }

    private fun streamInfo(): ByteArray {
        val buffer = ByteBuffer.allocate(34)
        buffer.putShort(4096).putShort(4096)
        buffer.put(byteArrayOf(0, 0, 0, 0, 0, 0))
        val totalSamples = 44_100L * 2
        buffer.putLong((44_100L shl 44) or (1L shl 41) or (15L shl 36) or totalSamples)
        buffer.put(ByteArray(16) { (it + 1).toByte() })
        return buffer.array()
    }

    private fun seekTable(): ByteArray = ByteBuffer.allocate(18).putLong(0).putLong(0).putShort(4096).array()

    private fun application(): ByteArray = "SZNM".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)

    private fun vorbisComment(vendor: String, comments: List<Pair<String, String>>): ByteArray {
        val out = ByteArrayOutputStream()
        fun putLe(value: Int) = out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array())
        val vendorBytes = vendor.toByteArray(Charsets.UTF_8)
        putLe(vendorBytes.size)
        out.write(vendorBytes)
        putLe(comments.size)
        comments.forEach { (key, value) ->
            val bytes = "$key=$value".toByteArray(Charsets.UTF_8)
            putLe(bytes.size)
            out.write(bytes)
        }
        return out.toByteArray()
    }

    private fun pictureBlock(data: ByteArray): ByteArray = flacPicture(data)

    /** A METADATA_BLOCK_PICTURE body; by default a PNG front cover (type 3) described "Front". */
    fun flacPicture(
        data: ByteArray,
        pictureType: Int = 3,
        description: String = "Front",
        mimeType: String = "image/png"
    ): ByteArray {
        val mime = mimeType.toByteArray(Charsets.ISO_8859_1)
        val descriptionBytes = description.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(32 + mime.size + descriptionBytes.size + data.size)
            .putInt(pictureType).putInt(mime.size).put(mime).putInt(descriptionBytes.size).put(descriptionBytes)
            .putInt(1).putInt(1).putInt(24).putInt(0).putInt(data.size).put(data).array()
    }

    // --- MP4 -----------------------------------------------------------------------------------

    /**
     * An M4A file: `ftyp`, then `moov` (movie header, one track whose sample table describes six
     * 1000-byte samples in two chunks inside `mdat`, and `udta/meta/ilst` with title, artist,
     * cover art and optional lyrics), then `mdat`. [freeInMeta] reserves space after the item
     * list; [chunkOffsetBias] moves the second chunk's recorded offset (to describe samples
     * outside the media data). [covers] are the `covr` images, in order (none: no `covr` item).
     * [secondListCovers] adds a second `udta/meta/ilst` holding only those images. [extraItems]
     * ([mp4Item], [mp4Freeform]) follow the other items, and [userData] ([mp4Chapters]) the
     * metadata box. With [movieLast], `moov` follows `mdat`.
     */
    fun m4a(
        directory: File,
        name: String = "synthetic.m4a",
        lyrics: List<String> = emptyList(),
        freeInMeta: Int = 0,
        audio: ByteArray = Random(3).nextBytes(6000),
        chunkOffsetBias: Int = 0,
        covers: List<ByteArray> = listOf(ARTWORK),
        secondListCovers: List<ByteArray> = emptyList(),
        extraItems: List<ByteArray> = emptyList(),
        userData: ByteArray = byteArrayOf(),
        movieLast: Boolean = false
    ): File {
        val ftyp = box("ftyp", "M4A ".ascii() + int(0) + "M4A ".ascii() + "mp42".ascii() + "isom".ascii())
        val items = mutableListOf(textItem("\u00a9nam", "Synthetic wave 波"), textItem("\u00a9ART", "Synthetic Artist"))
        lyrics.forEach { items += textItem("\u00a9lyr", it) }
        // 14: PNG, 13: JPEG.
        fun coverItem(images: List<ByteArray>) = box("covr", images.map { cover ->
            val type = if (cover.size > 1 && cover[0] == 0xff.toByte() && cover[1] == 0xd8.toByte()) 13 else 14
            box("data", int(type) + int(0) + cover)
        }.reduce(ByteArray::plus))
        if (covers.isNotEmpty()) items += coverItem(covers)
        items += extraItems
        val hdlr = box("hdlr", int(0) + int(0) + "mdir".ascii() + "appl".ascii() + int(0) + int(0) + byteArrayOf(0))
        val metaChildren = hdlr + box("ilst", items.reduce(ByteArray::plus)) + if (freeInMeta > 0) box("free", ByteArray(freeInMeta)) else byteArrayOf()
        val udta = box("udta", box("meta", int(0) + metaChildren) + userData) +
            if (secondListCovers.isEmpty()) byteArrayOf()
            else box("udta", box("meta", int(0) + hdlr + box("ilst", coverItem(secondListCovers))))
        val mvhd = box("mvhd", int(0) + int(0) + int(0) + int(1000) + int(1000) + int(0x00010000) +
            byteArrayOf(0x01, 0x00) + ByteArray(10) + matrix() + ByteArray(24) + int(2))
        fun moov(chunkOffset: Int): ByteArray {
            val stsc = box("stsc", int(0) + int(1) + int(1) + int(3) + int(1))
            val stsz = box("stsz", int(0) + int(0) + int(6) + (1..6).map { int(1000) }.reduce(ByteArray::plus))
            val stco = box("stco", int(0) + int(2) + int(chunkOffset) + int(chunkOffset + 3000 + chunkOffsetBias))
            val trak = box("trak", box("mdia", box("minf", box("stbl", stsc + stsz + stco))))
            return box("moov", mvhd + trak + udta)
        }
        val mdatDataStart = ftyp.size + 8 + if (movieLast) 0 else moov(0).size
        val media = box("mdat", audio)
        val bytes = if (movieLast) ftyp + media + moov(mdatDataStart) else ftyp + moov(mdatDataStart) + media
        return File(directory, name).apply { writeBytes(bytes) }
    }

    /** An item with several text values, of which the tag reader keeps the first. */
    fun mp4Item(type: String, vararg values: String): ByteArray =
        box(type, values.map { box("data", int(1) + int(0) + it.toByteArray(Charsets.UTF_8)) }.reduce(ByteArray::plus))

    /** A freeform item of the iTunes domain; [dataType] 1 is text and 0 binary. */
    fun mp4Freeform(name: String, dataType: Int, data: ByteArray): ByteArray = box(
        "----",
        box("mean", int(0) + "com.apple.iTunes".ascii()) + box("name", int(0) + name.ascii()) + box("data", int(dataType) + int(0) + data)
    )

    /** A chapter list, stored beside the item list and unknown to the tag reader. */
    fun mp4Chapters(title: String): ByteArray =
        box("chpl", int(0x01000000) + int(0) + byteArrayOf(1) + ByteArray(8) + byteArrayOf(title.length.toByte()) + title.ascii())

    private fun textItem(type: String, text: String): ByteArray =
        box(type, box("data", int(1) + int(0) + text.toByteArray(Charsets.UTF_8)))

    private fun matrix(): ByteArray = int(0x00010000) + int(0) + int(0) + int(0) + int(0x00010000) + int(0) + int(0) + int(0) + int(0x40000000)

    private fun box(type: String, body: ByteArray): ByteArray = int(8 + body.size) + type.toByteArray(Charsets.ISO_8859_1) + body

    private fun int(value: Int): ByteArray = ByteBuffer.allocate(4).putInt(value).array()

    private fun String.ascii(): ByteArray = toByteArray(Charsets.ISO_8859_1)
}
