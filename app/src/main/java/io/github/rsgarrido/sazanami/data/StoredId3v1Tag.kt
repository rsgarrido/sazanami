package io.github.rsgarrido.sazanami.data

import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.reference.GenreTypes

/**
 * The ID3v1 tag at the end of an MP3 file, as stored. Edits never change it: it stays in the file
 * byte for byte. Readers ignore it once the file has an ID3v2 tag, so where an edit creates one,
 * the values it holds are first repeated there ([frames]); otherwise they would silently disappear.
 */
internal class StoredId3v1Tag private constructor(private val bytes: ByteArray, private val extended: Boolean) {
    /** Equal for two tags exactly when their bytes are. */
    val signature: String get() = sha256Hex(bytes)

    /**
     * Its values as frames of a tag of [version], with the bytes they have here: Latin-1, as readers
     * take them. [edited] fields are about to be set or cleared and need not be representable.
     * A value ID3v2 cannot repeat exactly is a reason to refuse the edit.
     */
    fun frames(version: Int, edited: Set<FieldKey>): List<Id3StoredFrame> {
        if (extended) refuse("An extended ID3v1 tag holds longer values")
        val hasTrack = bytes[TRACK_MARKER] == 0.toByte() && bytes[TRACK] != 0.toByte()
        val frames = mutableListOf<Id3StoredFrame>()
        fun add(key: FieldKey, value: String) {
            if (value.isEmpty()) return
            val id = if (key == FieldKey.YEAR) Id3Fields.dates(version).first() else Id3Fields.identifier(key, version)!!
            frames += Id3StoredFrame(id, 0, 0, byteArrayOf(0) + value.toByteArray(Charsets.ISO_8859_1))
        }
        add(FieldKey.TITLE, text(3, 30))
        add(FieldKey.ARTIST, text(33, 30))
        add(FieldKey.ALBUM, text(63, 30))
        val year = text(93, 4)
        if (FieldKey.YEAR !in edited) {
            if (year.isNotEmpty() && !YEAR.matches(year)) refuse("An ID3v1 year that is not one")
            add(FieldKey.YEAR, year)
        }
        if (hasTrack) add(FieldKey.TRACK, (bytes[TRACK].toInt() and 0xff).toString())
        val genre = bytes[GENRE].toInt() and 0xff
        if (genre != NO_GENRE && FieldKey.GENRE !in edited) {
            add(FieldKey.GENRE, GenreTypes.getInstanceOf().getValueForId(genre).orEmpty().ifEmpty { refuse("An unknown ID3v1 genre") })
        }
        val comment = text(97, if (hasTrack) 28 else 30)
        if (comment.isNotEmpty()) {
            val content = byteArrayOf(0) + COMMENT_LANGUAGE + byteArrayOf(0) + comment.toByteArray(Charsets.ISO_8859_1)
            frames += Id3StoredFrame(Id3Fields.comments(version), 0, 0, content)
        }
        return frames
    }

    /** As the tag reader shows it: without surrounding blanks, and up to a NUL. */
    private fun text(start: Int, length: Int): String =
        String(bytes, start, length, Charsets.ISO_8859_1).trim { it <= ' ' }.substringBefore('\u0000')

    private fun refuse(reason: String): Nothing = throw AudioContainerMismatchException(reason)

    companion object {
        const val SIZE = 128
        private const val EXTENSION_SIZE = 227
        private const val TRACK_MARKER = 125
        private const val TRACK = 126
        private const val GENRE = 127
        private const val NO_GENRE = 0xff
        private val YEAR = Regex("[0-9]{4}")
        private val COMMENT_LANGUAGE = "eng".toByteArray(Charsets.ISO_8859_1)

        /** How much of the end of a file [parse] looks at. */
        const val LOOKED_AT = SIZE + EXTENSION_SIZE

        /** The tag that ends [tail], the last bytes of a file, or null. */
        fun parse(tail: ByteArray): StoredId3v1Tag? {
            fun holds(at: Int, text: String) = at >= 0 && String(tail, at, text.length, Charsets.ISO_8859_1) == text
            val start = tail.size - SIZE
            if (!holds(start, "TAG")) return null
            return StoredId3v1Tag(tail.copyOfRange(start, tail.size), extended = holds(start - EXTENSION_SIZE, "TAG+"))
        }
    }
}
