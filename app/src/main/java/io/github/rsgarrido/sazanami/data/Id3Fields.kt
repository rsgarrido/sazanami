package io.github.rsgarrido.sazanami.data

import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import org.jaudiotagger.tag.FieldKey

/** A value the file's tags cannot hold exactly as it was entered. The same edit would be refused again. */
internal class MetadataValueNotStorableException(message: String) : Exception(message)

/** The ID3v2 frames the editable fields are stored in, per version. */
internal object Id3Fields {
    /** The fields that share one `number/total` frame. */
    val PARTS_OF_SET = setOf(FieldKey.TRACK, FieldKey.TRACK_TOTAL, FieldKey.DISC_NO, FieldKey.DISC_TOTAL)

    private const val V22 = 2

    /** How the tag library names a v2.3 year and day it read together. */
    private const val LIBRARY_DATE = "TYERTDAT"

    /** To the v2.2 identifier and the later one. */
    private val identifiers = mapOf(
        FieldKey.TITLE to ("TT2" to "TIT2"),
        FieldKey.ARTIST to ("TP1" to "TPE1"),
        FieldKey.ALBUM to ("TAL" to "TALB"),
        FieldKey.ALBUM_ARTIST to ("TP2" to "TPE2"),
        FieldKey.TRACK to ("TRK" to "TRCK"),
        FieldKey.TRACK_TOTAL to ("TRK" to "TRCK"),
        FieldKey.DISC_NO to ("TPA" to "TPOS"),
        FieldKey.DISC_TOTAL to ("TPA" to "TPOS"),
        FieldKey.GENRE to ("TCO" to "TCON"),
        FieldKey.COMPOSER to ("TCM" to "TCOM"),
        FieldKey.COMMENT to ("COM" to "COMM"),
        FieldKey.RECORD_LABEL to ("TPB" to "TPUB"),
        FieldKey.COPYRIGHT to ("TCR" to "TCOP"),
        FieldKey.BPM to ("TBP" to "TBPM")
    )

    fun identifier(key: FieldKey, version: Int): String? = identifiers[key]?.let { (v22, later) -> if (version == V22) v22 else later }

    fun pictures(version: Int): String = if (version == V22) "PIC" else "APIC"

    fun comments(version: Int): String = if (version == V22) "COM" else "COMM"

    fun lyrics(version: Int): String = if (version == V22) "ULT" else "USLT"

    /**
     * Every frame that says when the song was recorded, the one holding its year first. Those of
     * another version, which some applications write, would contradict an edited date as well. The
     * time of day (`TIME`) is not shown and not one of them.
     */
    fun dates(version: Int): List<String> = when (version) {
        V22 -> listOf("TYE", "TDA")
        3 -> listOf("TYER", "TDAT", "TDRC")
        else -> listOf("TDRC", "TYER", "TDAT")
    }

    /**
     * The identifiers that editing [keys] may change in a tag of any version, as stored and as the
     * tag library names them. Comments are left out: only some of those frames are edited.
     */
    fun edited(keys: Set<FieldKey>): Set<String> = buildSet {
        (keys - FieldKey.COMMENT).forEach { key -> identifiers[key]?.let { (v22, later) -> add(v22); add(later) } }
        if (FieldKey.YEAR in keys) {
            addAll(dates(V22) + dates(3))
            add(LIBRARY_DATE)
        }
    }
}

/** Text as ID3v2 frames store it. */
internal object Id3Text {
    private const val LATIN_1 = 0
    private const val UTF_16_WITH_MARK = 1
    private const val UTF_16_BIG_ENDIAN = 2
    private const val UTF_8 = 3
    private val LITTLE_ENDIAN_MARK = byteArrayOf(0xff.toByte(), 0xfe.toByte())

    /** The first byte of a frame holding [texts], which is plain where they are ASCII and Unicode otherwise. */
    private fun encodingFor(texts: List<String>, version: Int): Int = when {
        texts.all { text -> text.all { it.code < 0x80 } } -> LATIN_1
        version == 4 -> UTF_8
        else -> UTF_16_WITH_MARK
    }

    private fun encoded(text: String, encoding: Int): ByteArray {
        if ('\u0000' in text) throw MetadataValueNotStorableException("Text with a NUL character")
        return try {
            when (encoding) {
                LATIN_1 -> text.toByteArray(Charsets.ISO_8859_1)
                UTF_8 -> strictly(text, Charsets.UTF_8)
                else -> LITTLE_ENDIAN_MARK + strictly(text, Charsets.UTF_16LE)
            }
        } catch (_: CharacterCodingException) {
            throw MetadataValueNotStorableException("Text that has no encoding")
        }
    }

    private fun strictly(text: String, charset: java.nio.charset.Charset): ByteArray {
        val bytes = charset.newEncoder().encode(CharBuffer.wrap(text))
        return ByteArray(bytes.remaining()).also { bytes.get(it) }
    }

    private fun terminator(encoding: Int) = if (encoding == LATIN_1 || encoding == UTF_8) ByteArray(1) else ByteArray(2)

    /** The content of a text frame; several values are separated by terminators, as every version's readers split them. */
    fun textContent(values: List<String>, version: Int): ByteArray {
        val encoding = encodingFor(values, version)
        val separator = terminator(encoding)
        return values.foldIndexed(byteArrayOf(encoding.toByte())) { index, content, value ->
            content + (if (index == 0) ByteArray(0) else separator) + encoded(value, encoding)
        }
    }

    /** The first value of a text frame's [content]. */
    fun firstValue(content: ByteArray): String {
        if (content.isEmpty()) return ""
        return decoded(content.copyOfRange(1, content.size), content[0].toInt(), null).substringBefore('\u0000')
    }

    /**
     * Every value of a text frame's [content], in order and as stored; null where it is not certainly
     * the text it says it is. Terminators after the last value are not values.
     */
    fun values(content: ByteArray): List<String>? {
        if (content.isEmpty()) return emptyList()
        val bytes = content.copyOfRange(1, content.size)
        val text = when (content[0].toInt()) {
            LATIN_1 -> String(bytes, Charsets.ISO_8859_1)
            // Without its byte order mark, either order is a guess.
            UTF_16_WITH_MARK -> if (bytes.all { it == 0.toByte() }) "" else if (hasMark(bytes)) strictlyDecoded(bytes, Charsets.UTF_16) else null
            UTF_16_BIG_ENDIAN -> strictlyDecoded(bytes, Charsets.UTF_16BE)
            UTF_8 -> strictlyDecoded(bytes, Charsets.UTF_8)
            else -> null
        } ?: return null
        // Each value may repeat the mark; one of the other byte order is not read as text.
        if ('\ufffe' in text) return null
        return text.split('\u0000').map { it.removePrefix("\ufeff") }.dropLastWhile(String::isEmpty)
    }

    /** The content of a comment or lyrics frame. [language] is the three bytes of its code. */
    fun describedContent(language: ByteArray, description: String, text: String, version: Int): ByteArray {
        val encoding = encodingFor(listOf(description, text), version)
        return byteArrayOf(encoding.toByte()) + language + encoded(description, encoding) + terminator(encoding) + encoded(text, encoding)
    }

    /** A comment or lyrics frame's [content] taken apart, or null where it has no such parts. */
    fun described(content: ByteArray): Id3DescribedText? {
        if (content.size < DESCRIBED_START) return null
        val encoding = content[0].toInt()
        if (encoding !in LATIN_1..UTF_8) return null
        val width = terminator(encoding).size
        val end = (DESCRIBED_START..content.size - width step width).firstOrNull { at ->
            (at until at + width).all { content[it] == 0.toByte() }
        } ?: return null
        val description = content.copyOfRange(DESCRIBED_START, end)
        return Id3DescribedText(
            language = content.copyOfRange(1, DESCRIBED_START),
            description = decoded(description, encoding, null),
            text = decoded(content.copyOfRange(end + width, content.size), encoding, description).trimEnd('\u0000')
        )
    }

    /** What cannot be decoded is replaced by U+FFFD. Some writers mark the byte order only once, in [marked]. */
    private fun decoded(bytes: ByteArray, encoding: Int, marked: ByteArray?): String = when (encoding) {
        LATIN_1 -> String(bytes, Charsets.ISO_8859_1)
        UTF_8 -> String(bytes, Charsets.UTF_8)
        UTF_16_BIG_ENDIAN -> String(bytes, Charsets.UTF_16BE)
        else -> when {
            hasMark(bytes) || marked == null || !hasMark(marked) -> String(bytes, Charsets.UTF_16)
            marked[0] == LITTLE_ENDIAN_MARK[0] -> String(bytes, Charsets.UTF_16LE)
            else -> String(bytes, Charsets.UTF_16BE)
        }
    }

    private fun hasMark(bytes: ByteArray): Boolean = bytes.size >= 2 &&
        ((bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte()) || (bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte()))

    private const val DESCRIBED_START = 4
}

/** [bytes] as text, or null where any of them is not. */
internal fun strictlyDecoded(bytes: ByteArray, charset: java.nio.charset.Charset): String? = try {
    charset.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
} catch (_: CharacterCodingException) {
    null
}

/** A comment or lyrics frame's parts. */
internal class Id3DescribedText(val language: ByteArray, val description: String, val text: String) {
    val languageCode: String get() = String(language, Charsets.ISO_8859_1)
}
