package io.github.rsgarrido.sazanami.online.artistpictures

import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Image formats an online artist picture may be downloaded in. */
enum class ArtistPictureImageFormat(val mediaType: String) {
    JPEG("image/jpeg"),
    PNG("image/png"),
    WEBP("image/webp")
}

/** What a downloaded file actually is, read from its bytes. */
class ArtistPictureImageFacts internal constructor(
    val format: ArtistPictureImageFormat,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    /** Lowercase hexadecimal SHA-256 of the downloaded bytes. */
    val sha256: String
) {
    override fun toString(): String = "ArtistPictureImageFacts($format, ${width}x$height, $sizeBytes bytes)"
}

/** Why downloaded bytes are not accepted as an artist picture. */
enum class ArtistPictureImageProblem {
    EMPTY,
    TOO_LARGE,

    /** Not a JPEG, PNG or WebP image, or a variant Android cannot reliably decode. */
    UNSUPPORTED_FORMAT,

    /** The bytes are a different format than the response declared. */
    TYPE_MISMATCH,

    /** The structure is broken or the file ends early. */
    MALFORMED,

    /** Animated images are not accepted as pictures. */
    ANIMATED,

    /** Zero, or larger than an artist picture may be decoded at. */
    UNSAFE_DIMENSIONS,

    /** Not the size the file description said the thumbnail would have. */
    DIMENSIONS_MISMATCH,

    /** The file disappeared or could not be read. */
    UNREADABLE
}

sealed class ArtistPictureImageInspection {
    class Valid internal constructor(val facts: ArtistPictureImageFacts) : ArtistPictureImageInspection() {
        override fun toString(): String = "Valid($facts)"
    }

    class Invalid internal constructor(val problem: ArtistPictureImageProblem) : ArtistPictureImageInspection() {
        override fun toString(): String = "Invalid($problem)"
    }
}

/**
 * Verifies downloaded image bytes by their structure, never by the HTTP Content-Type alone: the
 * signature must name a supported format, which must match the declared type; the header must be
 * complete and give dimensions within [MAX_DIMENSION] and [MAX_PIXELS] before anything is
 * decoded; and the file must end where its format says it ends. Decoding and re-encoding happen
 * later in the visual asset store, which validates again.
 */
internal object ArtistPictureImageInspector {
    const val MAX_BYTES = 8L * 1024L * 1024L
    const val MAX_DIMENSION = 8_192
    const val MAX_PIXELS = 24L * 1_000_000L

    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private const val MAX_PNG_CHUNKS = 10_000
    private const val MAX_JPEG_SEGMENTS = 10_000

    fun inspect(file: File, declaredMediaType: String?, maxBytes: Long = MAX_BYTES): ArtistPictureImageInspection {
        val bytes = try {
            if (!file.isFile) return invalid(ArtistPictureImageProblem.UNREADABLE)
            if (file.length() > maxBytes) return invalid(ArtistPictureImageProblem.TOO_LARGE)
            file.readBytes()
        } catch (_: IOException) {
            return invalid(ArtistPictureImageProblem.UNREADABLE)
        }
        return inspect(bytes, declaredMediaType, maxBytes)
    }

    fun inspect(bytes: ByteArray, declaredMediaType: String?, maxBytes: Long = MAX_BYTES): ArtistPictureImageInspection {
        if (bytes.isEmpty()) return invalid(ArtistPictureImageProblem.EMPTY)
        if (bytes.size > maxBytes) return invalid(ArtistPictureImageProblem.TOO_LARGE)
        val header = when {
            bytes.startsWith(PNG_SIGNATURE) -> png(bytes)
            bytes.size >= 3 && u8(bytes, 0) == 0xFF && u8(bytes, 1) == 0xD8 && u8(bytes, 2) == 0xFF -> jpeg(bytes)
            bytes.size >= 12 && ascii(bytes, 0, 4) == "RIFF" && ascii(bytes, 8, 4) == "WEBP" -> webp(bytes)
            else -> return invalid(ArtistPictureImageProblem.UNSUPPORTED_FORMAT)
        }
        val (format, width, height) = when (header) {
            is Header.Problem -> return invalid(header.problem)
            is Header.Image -> header
        }
        if (declaredMediaType?.lowercase() != format.mediaType) return invalid(ArtistPictureImageProblem.TYPE_MISMATCH)
        if (width <= 0 || height <= 0 || width > MAX_DIMENSION || height > MAX_DIMENSION ||
            width.toLong() * height.toLong() > MAX_PIXELS
        ) {
            return invalid(ArtistPictureImageProblem.UNSAFE_DIMENSIONS)
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        return ArtistPictureImageInspection.Valid(ArtistPictureImageFacts(format, width, height, bytes.size.toLong(), digest))
    }

    private sealed class Header {
        data class Image(val format: ArtistPictureImageFormat, val width: Int, val height: Int) : Header()
        data class Problem(val problem: ArtistPictureImageProblem) : Header()
    }

    private fun invalid(problem: ArtistPictureImageProblem) = ArtistPictureImageInspection.Invalid(problem)

    private val malformed = Header.Problem(ArtistPictureImageProblem.MALFORMED)

    /** Chunks are walked to IEND, which must end the file; IHDR must come first. */
    private fun png(bytes: ByteArray): Header {
        var offset = PNG_SIGNATURE.size
        var width = -1
        var height = -1
        var chunks = 0
        var seenImageData = false
        while (true) {
            if (++chunks > MAX_PNG_CHUNKS || offset + 12 > bytes.size) return malformed
            val length = u32(bytes, offset)
            val type = ascii(bytes, offset + 4, 4)
            val dataStart = offset + 8
            if (length < 0 || length > bytes.size - dataStart - 4) return malformed
            if (chunks == 1) {
                if (type != "IHDR" || length != 13) return malformed
                width = u32(bytes, dataStart)
                height = u32(bytes, dataStart + 4)
                val bitDepth = u8(bytes, dataStart + 8)
                val interlace = u8(bytes, dataStart + 12)
                if (bitDepth !in setOf(1, 2, 4, 8, 16) || interlace > 1) return malformed
            }
            when (type) {
                // An animation control chunk before the image data makes the file an APNG.
                "acTL" -> if (!seenImageData) return Header.Problem(ArtistPictureImageProblem.ANIMATED)
                "IDAT" -> seenImageData = true
                "IEND" -> {
                    val end = dataStart + length + 4
                    return if (length == 0 && seenImageData && end == bytes.size) {
                        Header.Image(ArtistPictureImageFormat.PNG, width, height)
                    } else {
                        malformed
                    }
                }
            }
            offset = dataStart + length + 4
        }
    }

    /**
     * Segments are walked to the first frame header. Only baseline, extended sequential and
     * progressive Huffman-coded frames are accepted; the file must end with EOI.
     */
    private fun jpeg(bytes: ByteArray): Header {
        if (bytes.size < 4 || u8(bytes, bytes.size - 2) != 0xFF || u8(bytes, bytes.size - 1) != 0xD9) return malformed
        var offset = 2
        var segments = 0
        while (true) {
            if (++segments > MAX_JPEG_SEGMENTS || offset + 4 > bytes.size) return malformed
            if (u8(bytes, offset) != 0xFF) return malformed
            var markerOffset = offset + 1
            // Fill bytes may precede a marker.
            while (markerOffset < bytes.size && u8(bytes, markerOffset) == 0xFF) markerOffset++
            if (markerOffset + 2 >= bytes.size) return malformed
            val marker = u8(bytes, markerOffset)
            when (marker) {
                // Markers without a length.
                0x01, in 0xD0..0xD7 -> {
                    offset = markerOffset + 1
                    continue
                }
                // Image data or the end before any frame header.
                0xD8, 0xD9, 0xDA -> return malformed
            }
            val length = u16(bytes, markerOffset + 1)
            if (length < 2 || markerOffset + 1 + length > bytes.size) return malformed
            when (marker) {
                0xC0, 0xC1, 0xC2 -> {
                    if (length < 8) return malformed
                    val height = u16(bytes, markerOffset + 4)
                    val width = u16(bytes, markerOffset + 6)
                    return Header.Image(ArtistPictureImageFormat.JPEG, width, height)
                }
                // Lossless, hierarchical and arithmetic-coded frames.
                0xC3, in 0xC5..0xC7, in 0xC9..0xCB, in 0xCD..0xCF ->
                    return Header.Problem(ArtistPictureImageProblem.UNSUPPORTED_FORMAT)
            }
            offset = markerOffset + 1 + length
        }
    }

    /** The RIFF size must match the file; the first chunk gives the dimensions. */
    private fun webp(bytes: ByteArray): Header {
        val riffSize = u32le(bytes, 4)
        if (riffSize < 0 || riffSize.toLong() + 8L != bytes.size.toLong() || bytes.size < 30) return malformed
        val chunk = ascii(bytes, 12, 4)
        val chunkSize = u32le(bytes, 16)
        if (chunkSize < 0 || chunkSize.toLong() > bytes.size - 20L) return malformed
        return when (chunk) {
            "VP8 " -> {
                // Frame tag (3 bytes), then the key frame start code and 14-bit dimensions.
                if (chunkSize < 10 || (u8(bytes, 20) and 0x01) != 0) return malformed
                if (u8(bytes, 23) != 0x9D || u8(bytes, 24) != 0x01 || u8(bytes, 25) != 0x2A) return malformed
                Header.Image(ArtistPictureImageFormat.WEBP, u16le(bytes, 26) and 0x3FFF, u16le(bytes, 28) and 0x3FFF)
            }
            "VP8L" -> {
                if (chunkSize < 5 || u8(bytes, 20) != 0x2F) return malformed
                val bits = u32le(bytes, 21)
                Header.Image(ArtistPictureImageFormat.WEBP, (bits and 0x3FFF) + 1, ((bits ushr 14) and 0x3FFF) + 1)
            }
            "VP8X" -> {
                if (chunkSize < 10) return malformed
                val flags = u8(bytes, 20)
                if ((flags and 0x02) != 0) return Header.Problem(ArtistPictureImageProblem.ANIMATED)
                Header.Image(ArtistPictureImageFormat.WEBP, u24le(bytes, 24) + 1, u24le(bytes, 27) + 1)
            }
            else -> malformed
        }
    }

    private fun ByteArray.startsWith(prefix: ByteArray) =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    private fun u8(bytes: ByteArray, at: Int) = bytes[at].toInt() and 0xFF
    private fun u16(bytes: ByteArray, at: Int) = (u8(bytes, at) shl 8) or u8(bytes, at + 1)
    private fun u16le(bytes: ByteArray, at: Int) = u8(bytes, at) or (u8(bytes, at + 1) shl 8)
    private fun u24le(bytes: ByteArray, at: Int) = u8(bytes, at) or (u8(bytes, at + 1) shl 8) or (u8(bytes, at + 2) shl 16)

    /** Big-endian; negative when the top bit is set, which PNG forbids for lengths and sizes. */
    private fun u32(bytes: ByteArray, at: Int) =
        (u8(bytes, at) shl 24) or (u8(bytes, at + 1) shl 16) or (u8(bytes, at + 2) shl 8) or u8(bytes, at + 3)

    private fun u32le(bytes: ByteArray, at: Int) =
        u8(bytes, at) or (u8(bytes, at + 1) shl 8) or (u8(bytes, at + 2) shl 16) or (u8(bytes, at + 3) shl 24)

    private fun ascii(bytes: ByteArray, at: Int, length: Int): String =
        if (at + length > bytes.size) "" else String(bytes, at, length, Charsets.ISO_8859_1)
}
