package io.github.rsgarrido.sazanami.data

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One ID3v2 frame as stored: its identifier, both flag bytes (zero in v2.2) and its content, none of it interpreted. */
internal class Id3StoredFrame(val id: String, val statusFlags: Int, val formatFlags: Int, val content: ByteArray) {
    /** Equal for two frames exactly when everything stored in them is. */
    val signature: String by lazy(LazyThreadSafetyMode.NONE) { "$id:$statusFlags:$formatFlags:${content.size}:${sha256Hex(content)}" }
}

/**
 * An ID3v2 tag as the frames it stores, in order. The tag library's own writer is not used for ID3:
 * it reorders frames, clears their flags, re-encodes their text (dropping what is malformed), and
 * leaves out empty and repeated frames. Here every frame that is not edited keeps its bytes.
 *
 * [parse] accounts for every byte of the tag and refuses what could not be written back: an
 * extended header or footer, v2.2 compression, undefined header flags, an unknown revision, a
 * frame that cannot be followed, or anything but zeros after the last frame.
 *
 * @property headerFlags as stored, but for the unsynchronisation of v2.2 and v2.3, which applies
 * to the tag as a whole: it is undone when reading, and not applied again.
 * @property storedBytes the size of the tag it was read from, header and padding included.
 */
internal class Id3StoredTag(
    val version: Int,
    val headerFlags: Int,
    val frames: List<Id3StoredFrame>,
    val storedBytes: Int = 0
) {
    fun withFrames(frames: List<Id3StoredFrame>) = Id3StoredTag(version, headerFlags, frames, storedBytes)

    /**
     * The tag as bytes. It takes exactly [available] bytes if its frames fit in them, so what
     * follows it need not move; otherwise it is given new padding. A rest too small for a frame
     * header is not left as padding, as some readers take it for a damaged frame.
     */
    fun toBytes(available: Int): ByteArray {
        val frameHeader = if (version == 2) V22_FRAME_HEADER_BYTES else FRAME_HEADER_BYTES
        val used = HEADER_BYTES + frames.sumOf { it.content.size.toLong() + frameHeader }
        val total = if (used == available.toLong() || used + frameHeader <= available) available.toLong() else used + PADDING_BYTES
        if (total - HEADER_BYTES > MAX_TAG_BYTES) throw AudioContainerMismatchException("Too large for an ID3v2 tag")
        val out = ByteBuffer.allocate(total.toInt())
        out.put(IDENTIFIER.toByteArray(Charsets.ISO_8859_1))
        out.put(version.toByte()).put(0.toByte()).put(headerFlags.toByte()).put(syncsafe((total - HEADER_BYTES).toInt()))
        frames.forEach { frame ->
            out.put(frame.id.toByteArray(Charsets.ISO_8859_1))
            val size = frame.content.size
            when (version) {
                2 -> {
                    if (size > MAX_V22_FRAME_BYTES) throw AudioContainerMismatchException("Too large for an ID3v2.2 frame")
                    out.put((size shr 16).toByte()).put((size shr 8).toByte()).put(size.toByte())
                }
                3 -> out.putInt(size)
                else -> out.put(syncsafe(size))
            }
            if (version != 2) out.put(frame.statusFlags.toByte()).put(frame.formatFlags.toByte())
            out.put(frame.content)
        }
        return out.array()
    }

    /**
     * The content of [frame] without the encodings its flags describe, or null where it is
     * compressed, encrypted or marked in a way that is not defined.
     */
    fun plainContent(frame: Id3StoredFrame): ByteArray? {
        val flags = frame.formatFlags
        return when (version) {
            2 -> frame.content
            3 -> if (flags and V23_GROUPED.inv() != 0) null else frame.content.withoutFirst(if (flags != 0) 1 else 0)
            else -> {
                if (flags and (V24_GROUPED or V24_UNSYNCHRONISED or V24_DATA_LENGTH).inv() != 0) return null
                val extra = (if (flags and V24_GROUPED != 0) 1 else 0) + (if (flags and V24_DATA_LENGTH != 0) 4 else 0)
                val content = frame.content.withoutFirst(extra) ?: return null
                if (flags and V24_UNSYNCHRONISED != 0 || headerFlags and UNSYNCHRONISED != 0) synchronised(content) else content
            }
        }
    }

    fun isGrouped(frame: Id3StoredFrame): Boolean =
        (version == 3 && frame.formatFlags and V23_GROUPED != 0) || (version == 4 && frame.formatFlags and V24_GROUPED != 0)

    /** A new frame for this tag. In an unsynchronised v2.4 tag, content that needs it is unsynchronised too. */
    fun newFrame(id: String, content: ByteArray, statusFlags: Int = 0): Id3StoredFrame {
        if (version == 4 && headerFlags and UNSYNCHRONISED != 0 && content.any { it == 0xff.toByte() }) {
            return Id3StoredFrame(id, statusFlags, V24_UNSYNCHRONISED or V24_DATA_LENGTH, syncsafe(content.size) + unsynchronised(content))
        }
        return Id3StoredFrame(id, statusFlags, 0, content)
    }

    private fun ByteArray.withoutFirst(count: Int): ByteArray? = if (size < count) null else copyOfRange(count, size)

    companion object {
        const val HEADER_BYTES = 10
        private const val IDENTIFIER = "ID3"
        private const val FRAME_HEADER_BYTES = 10
        private const val V22_FRAME_HEADER_BYTES = 6

        /** Room for later edits when a tag has to grow. */
        private const val PADDING_BYTES = 1024
        private const val MAX_TAG_BYTES = 0x0fffffffL
        private const val MAX_V22_FRAME_BYTES = 0xffffff

        private const val UNSYNCHRONISED = 0x80
        private const val EXPERIMENTAL = 0x20
        private const val V23_GROUPED = 0x20
        private const val V24_GROUPED = 0x40
        private const val V24_UNSYNCHRONISED = 0x02
        private const val V24_DATA_LENGTH = 0x01

        private val V22_FRAME_ID = Regex("[A-Z][A-Z0-9]{2}")
        private val FRAME_ID = Regex("[A-Z][A-Z0-9]{3}")

        /** The tag at the start of [bytes], which may go on after it. */
        fun parse(bytes: ByteArray): Id3StoredTag {
            if (bytes.size < HEADER_BYTES || String(bytes, 0, 3, Charsets.ISO_8859_1) != IDENTIFIER) refuse("No ID3v2 tag")
            val version = bytes[3].toInt()
            val flags = bytes[5].toInt() and 0xff
            if (version !in 2..4 || bytes[4] != 0.toByte()) refuse("Unsupported ID3v2 version")
            val supported = if (version == 2) UNSYNCHRONISED else UNSYNCHRONISED or EXPERIMENTAL
            if (flags and supported.inv() != 0) refuse("Unsupported ID3v2 header flags")
            val size = syncsafeAt(bytes, 6) ?: refuse("Invalid ID3v2 size")
            if (size > bytes.size - HEADER_BYTES) refuse("Truncated ID3v2 tag")
            val stored = bytes.copyOfRange(HEADER_BYTES, HEADER_BYTES + size)
            val wholeTag = version != 4 && flags and UNSYNCHRONISED != 0
            val body = if (wholeTag) synchronised(stored) else stored
            val frames = when (version) {
                4 -> framesOf(body, 4) { syncsafeAt(body, it) }
                    // Older iTunes versions wrote plain sizes; only a tag that is sound no other way is read so.
                    ?: framesOf(body, 4) { bigEndianAt(body, it) }
                3 -> framesOf(body, 3) { bigEndianAt(body, it) }
                else -> framesOf(body, 2) { bigEndianAt(body, it - 1) and MAX_V22_FRAME_BYTES }
            } ?: refuse("An ID3v2 frame cannot be followed")
            return Id3StoredTag(version, if (wholeTag) flags and UNSYNCHRONISED.inv() else flags, frames, HEADER_BYTES + size)
        }

        /** The frames that make up [body] down to its last byte, or null if they do not. */
        private fun framesOf(body: ByteArray, version: Int, sizeAt: (Int) -> Int?): List<Id3StoredFrame>? {
            val idBytes = if (version == 2) 3 else 4
            val header = if (version == 2) V22_FRAME_HEADER_BYTES else FRAME_HEADER_BYTES
            val valid = if (version == 2) V22_FRAME_ID else FRAME_ID
            val frames = mutableListOf<Id3StoredFrame>()
            var position = 0
            while (body.size - position >= header && body[position] != 0.toByte()) {
                val id = String(body, position, idBytes, Charsets.ISO_8859_1)
                val size = sizeAt(position + idBytes) ?: return null
                val content = position + header
                if (!valid.matches(id) || size < 0 || size > body.size - content) return null
                frames += Id3StoredFrame(
                    id = id,
                    statusFlags = if (version == 2) 0 else body[position + 8].toInt() and 0xff,
                    formatFlags = if (version == 2) 0 else body[position + 9].toInt() and 0xff,
                    content = body.copyOfRange(content, content + size)
                )
                position = content + size
            }
            return frames.takeIf { (position until body.size).all { body[it] == 0.toByte() } }
        }

        private fun bigEndianAt(bytes: ByteArray, position: Int): Int =
            ByteBuffer.wrap(bytes, position, 4).order(ByteOrder.BIG_ENDIAN).getInt()

        private fun syncsafeAt(bytes: ByteArray, position: Int): Int? {
            var value = 0
            for (index in position until position + 4) {
                if (bytes[index] < 0) return null
                value = (value shl 7) or bytes[index].toInt()
            }
            return value
        }

        private fun syncsafe(value: Int): ByteArray = ByteArray(4) { index -> (value ushr (21 - index * 7) and 0x7f).toByte() }

        /** Undoes unsynchronisation: a zero after 0xff was added to it. */
        private fun synchronised(bytes: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(bytes.size)
            var afterMarker = false
            bytes.forEach { byte ->
                if (!(afterMarker && byte == 0.toByte())) out.write(byte.toInt())
                afterMarker = byte == 0xff.toByte()
            }
            return out.toByteArray()
        }

        /** Adds a zero wherever 0xff could be taken for the start of an MPEG frame, or for an added zero. */
        private fun unsynchronised(bytes: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(bytes.size + bytes.size / 64)
            bytes.forEachIndexed { index, byte ->
                out.write(byte.toInt())
                if (byte == 0xff.toByte()) {
                    val next = bytes.getOrNull(index + 1)?.toInt()?.and(0xff)
                    if (next == null || next == 0 || next >= 0xe0) out.write(0)
                }
            }
            return out.toByteArray()
        }

        private fun refuse(reason: String): Nothing = throw AudioContainerMismatchException(reason)
    }
}
