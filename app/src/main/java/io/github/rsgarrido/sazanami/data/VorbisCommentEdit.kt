package io.github.rsgarrido.sazanami.data

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.util.Locale
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.KeyNotFoundException
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagField
import org.jaudiotagger.tag.TagTextField
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag

/** The containers whose tags are Vorbis comments. */
internal val AudioContainerKind.holdsVorbisComments: Boolean
    get() = this == AudioContainerKind.FLAC || this == AudioContainerKind.OGG_VORBIS

/** The Vorbis comments the editable fields are stored in, as the tag library reads them. */
internal object VorbisFields {
    fun name(key: FieldKey): String = try {
        VorbisCommentTag.createNewTag().createField(key, "").id
    } catch (_: KeyNotFoundException) {
        throw MetadataValueNotStorableException("No Vorbis comment for $key")
    }

    fun names(keys: Set<FieldKey>): Set<String> = keys.mapTo(HashSet(), ::name)
}

/**
 * A Vorbis comment header as it is stored, from its vendor string on. Every comment keeps its bytes,
 * whether or not it has a name or is valid text.
 *
 * @property trailing what follows the last comment: in Ogg the framing bit and any padding.
 */
internal class StoredVorbisHeader(val vendor: ByteArray, val comments: List<ByteArray>, val trailing: ByteArray) {
    fun toBytes(): ByteArray {
        val out = ByteArrayOutputStream(vendor.size + trailing.size + 2 * SIZE_BYTES + comments.sumOf { it.size + SIZE_BYTES })
        fun putSize(value: Int) = out.write(ByteBuffer.allocate(SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array(), 0, SIZE_BYTES)
        putSize(vendor.size)
        out.write(vendor, 0, vendor.size)
        putSize(comments.size)
        comments.forEach { comment ->
            putSize(comment.size)
            out.write(comment, 0, comment.size)
        }
        out.write(trailing, 0, trailing.size)
        return out.toByteArray()
    }

    companion object {
        private const val SIZE_BYTES = 4

        /** The tag reader stops at a longer comment, so what the file holds after one is not known to the editor. */
        const val MAX_COMMENT_BYTES = 10_000_000

        /** For a FLAC file without comments: named as the tag library names a tag it makes. */
        fun new(): StoredVorbisHeader =
            StoredVorbisHeader(VorbisCommentTag.DEFAULT_VENDOR.toByteArray(Charsets.UTF_8), emptyList(), ByteArray(0))

        fun parse(bytes: ByteArray): StoredVorbisHeader {
            val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            fun count(limit: Int): Int {
                val value = if (header.remaining() >= SIZE_BYTES) header.getInt() else -1
                if (value !in 0..limit) throw AudioContainerMismatchException("Invalid Vorbis comments")
                return value
            }
            fun next(limit: Int): ByteArray {
                val size = count(limit)
                if (size > header.remaining()) throw AudioContainerMismatchException("Truncated Vorbis comment")
                return ByteArray(size).also { header.get(it) }
            }
            val vendor = next(Int.MAX_VALUE)
            // Every comment takes its size at least, so no count is believed that the header cannot hold.
            val comments = List(count(header.remaining() / SIZE_BYTES)) { next(MAX_COMMENT_BYTES) }
            return StoredVorbisHeader(vendor, comments, ByteArray(header.remaining()).also { header.get(it) })
        }

        /** The name of [comment] in capitals, as names are compared without regard to case; null where it has none. */
        fun nameOf(comment: ByteArray): String? {
            val separator = comment.indexOf('='.code.toByte())
            return if (separator < 0) null else String(comment, 0, separator, Charsets.UTF_8).uppercase(Locale.ROOT)
        }
    }
}

/** Sets the one lyrics comment [name], or adds it where the file has no lyrics. */
internal class VorbisLyricsChange(val name: String, val replacesExisting: Boolean, val text: String)

/**
 * The pictures of a FLAC or Ogg Vorbis tag in order, [before] an edit and [after] it, as the tag
 * library's own objects: one that is in both was kept, and any other in [after] is new.
 * [dropsLegacy] tells that the untyped picture some Ogg files hold (`COVERART`) was removed.
 */
internal class StoredPictureChange(val before: List<TagField>, val after: List<TagField>, val dropsLegacy: Boolean = false) {
    /**
     * [items], whose pictures ([isPicture]) are those of [before], with those of [after]. Everything
     * kept stays where it is. A new picture goes directly before the kept one it precedes, or else
     * directly after the one it follows, to where the first picture was, or to the end.
     */
    fun <T> applyTo(items: List<T>, isPicture: (T) -> Boolean, make: (TagField) -> T): List<T> {
        val positions = items.indices.filter { isPicture(items[it]) }
        if (positions.size != before.size) throw AudioContainerMismatchException("Pictures the tag reader does not list")
        fun placeOf(picture: TagField): Int? = before.indexOfFirst { it === picture }.takeIf { it >= 0 }?.let(positions::get)
        val removed = positions.filterIndexed { index, _ -> after.none { it === before[index] } }.toSet()
        val added = HashMap<Int, MutableList<T>>()
        after.forEachIndexed { index, picture ->
            if (placeOf(picture) == null) {
                val place = after.drop(index + 1).firstNotNullOfOrNull(::placeOf)
                    ?: after.take(index).asReversed().firstNotNullOfOrNull(::placeOf)?.plus(1)
                    ?: positions.firstOrNull()
                    ?: items.size
                added.getOrPut(place) { mutableListOf() } += make(picture)
            }
        }
        return (0..items.size).flatMap { index ->
            added[index].orEmpty() + if (index < items.size && index !in removed) listOf(items[index]) else emptyList()
        }
    }

    companion object {
        /** The picture blocks of a FLAC tag, or the picture comments of an Ogg one. Never the tag's own list. */
        fun listed(tag: Tag): List<TagField> = when (tag) {
            is FlacTag -> tag.images.toList()
            is VorbisCommentTag -> tag.getFields(EmbeddedFrontArtworkEditor.VORBIS_PICTURE).toList()
            else -> emptyList()
        }

        fun hasLegacy(tag: Tag): Boolean =
            tag is VorbisCommentTag && tag.getFields(EmbeddedFrontArtworkEditor.VORBIS_LEGACY_PICTURE).isNotEmpty()
    }
}

/**
 * An edit of Vorbis comments, made on the stored header: the comments it does not ask to change keep
 * their bytes and their order. The new values of a field take the place of its first comment, and
 * replace every other one of that name.
 *
 * A value that cannot be stored is refused with [MetadataValueNotStorableException].
 */
internal class VorbisCommentEdit(
    private val text: Map<FieldKey, MetadataTextEdit> = emptyMap(),
    private val lyrics: VorbisLyricsChange? = null,
    /** The picture comments of an Ogg file. A FLAC file has blocks for its pictures ([FlacFileWriter]). */
    private val pictures: StoredPictureChange? = null
) {
    /** [current] edited; without one, a new header. Null when there is none and nothing to store in one. */
    fun applyTo(current: StoredVorbisHeader?): StoredVorbisHeader? {
        val header = current ?: StoredVorbisHeader.new()
        var comments = header.comments
        text.forEach { (key, edit) -> comments = replaced(comments, VorbisFields.name(key), if (edit.isClear) emptyList() else edit.values) }
        lyrics?.let { change ->
            check(comments.count { StoredVorbisHeader.nameOf(it) in LYRICS } == if (change.replacesExisting) 1 else 0) {
                "Lyrics changed after planning"
            }
            comments = replaced(comments, change.name, listOf(change.text))
        }
        pictures?.let { change ->
            comments = change.applyTo(
                comments,
                isPicture = { StoredVorbisHeader.nameOf(it) == EmbeddedFrontArtworkEditor.VORBIS_PICTURE },
                make = { comment(EmbeddedFrontArtworkEditor.VORBIS_PICTURE, (it as TagTextField).content) }
            )
            if (change.dropsLegacy) comments = comments.filter { StoredVorbisHeader.nameOf(it) !in LEGACY_PICTURE }
        }
        if (current == null && comments.isEmpty()) return null
        return StoredVorbisHeader(header.vendor, comments, header.trailing)
    }

    private fun replaced(comments: List<ByteArray>, name: String, values: List<String>): List<ByteArray> {
        val place = comments.indexOfFirst { StoredVorbisHeader.nameOf(it) == name }.takeIf { it >= 0 } ?: comments.size
        val others = comments.filter { StoredVorbisHeader.nameOf(it) != name }
        return others.take(place) + values.map { comment(name, it) } + others.drop(place)
    }

    private fun comment(name: String, value: String): ByteArray {
        if ('\u0000' in value) throw MetadataValueNotStorableException("Text with a NUL character")
        val bytes = try {
            Charsets.UTF_8.newEncoder().encode(CharBuffer.wrap("$name=$value"))
        } catch (_: CharacterCodingException) {
            throw MetadataValueNotStorableException("Text that has no encoding")
        }
        if (bytes.remaining() > StoredVorbisHeader.MAX_COMMENT_BYTES) throw MetadataValueNotStorableException("Too long for the tag reader")
        return ByteArray(bytes.remaining()).also { bytes.get(it) }
    }

    private companion object {
        val LYRICS = setOf(EmbeddedLyricsFields.VORBIS_LYRICS, EmbeddedLyricsFields.VORBIS_UNSYNCED_LYRICS)
        val LEGACY_PICTURE = setOf(EmbeddedFrontArtworkEditor.VORBIS_LEGACY_PICTURE, EmbeddedFrontArtworkEditor.VORBIS_LEGACY_MIME)
    }
}
