package io.github.rsgarrido.sazanami.data

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.TagField
import org.jaudiotagger.tag.mp4.Mp4FieldKey
import org.jaudiotagger.tag.mp4.field.Mp4TagCoverField

/**
 * A box of an MP4 file within the bytes it was found in: it starts at [start], its contents follow
 * [header] bytes, and it takes up [size]. One that is not [plain] has a long size, or none as it
 * extends to the end of its container, and is not rewritten.
 */
internal class Mp4Box(val type: String, val start: Int, val header: Int, val size: Int, val plain: Boolean) {
    val body: Int get() = start + header
    val end: Int get() = start + size
}

internal object Mp4Boxes {
    const val HEADER_BYTES = 8

    /**
     * The boxes in [bytes] between [from] and [to]. Up to seven bytes may be left after the last, as
     * some applications end user data with a zero; [complete] refuses them.
     */
    fun of(bytes: ByteArray, from: Int, to: Int, complete: Boolean = false): List<Mp4Box> {
        val boxes = mutableListOf<Mp4Box>()
        val data = ByteBuffer.wrap(bytes)
        var position = from
        while (to - position >= HEADER_BYTES) {
            val declared = data.getInt(position).toLong() and 0xffffffffL
            var size = declared
            var header = HEADER_BYTES
            if (declared == 1L && to - position >= 2 * HEADER_BYTES) {
                size = data.getLong(position + HEADER_BYTES)
                header = 2 * HEADER_BYTES
            } else if (declared == 0L) {
                size = (to - position).toLong()
            }
            if (size < header || size > to - position) throw AudioContainerMismatchException("Invalid MP4 box size")
            boxes += Mp4Box(String(bytes, position + 4, 4, Charsets.ISO_8859_1), position, header, size.toInt(), declared > 1)
            position += size.toInt()
        }
        if (complete && position != to) throw AudioContainerMismatchException("Data after the last MP4 box")
        return boxes
    }

    fun box(type: String, vararg contents: ByteArray): ByteArray {
        val size = HEADER_BYTES + contents.sumOf { it.size }
        val out = ByteArrayOutputStream(size)
        out.write(int(size), 0, 4)
        out.write(type.toByteArray(Charsets.ISO_8859_1), 0, 4)
        contents.forEach { out.write(it, 0, it.size) }
        return out.toByteArray()
    }

    fun int(value: Int): ByteArray = ByteBuffer.allocate(4).putInt(value).array()
}

/** An item of an MP4 item list: all its bytes, as they are stored. */
internal class Mp4StoredItem(val bytes: ByteArray) {
    val type: String = String(bytes, 4, 4, Charsets.ISO_8859_1)

    /** The item's name as the tag reader has it: a freeform item's includes its domain and its own name. */
    val name: String = if (type == FREEFORM) freeformName() else type

    fun boxes(): List<Mp4Box> = Mp4Boxes.of(bytes, Mp4Boxes.HEADER_BYTES, bytes.size, complete = true)

    private fun freeformName(): String = try {
        type + boxes().filter { (it.type == "mean" || it.type == "name") && it.size >= it.header + 4 }
            .joinToString("") { ":" + String(bytes, it.body + 4, it.end - it.body - 4, Charsets.UTF_8) }
    } catch (_: AudioContainerMismatchException) {
        type
    }

    companion object {
        const val FREEFORM = "----"
        const val COVER = "covr"
        const val DATA = "data"
    }
}

/** The items the editable fields are stored in. */
internal object Mp4Fields {
    /** The first is the one written; the others say the same in another form and are replaced with it. */
    fun names(key: FieldKey): List<String> = when (key) {
        FieldKey.TITLE -> listOf(Mp4FieldKey.TITLE)
        FieldKey.ARTIST -> listOf(Mp4FieldKey.ARTIST)
        FieldKey.ALBUM -> listOf(Mp4FieldKey.ALBUM)
        FieldKey.ALBUM_ARTIST -> listOf(Mp4FieldKey.ALBUM_ARTIST)
        FieldKey.YEAR -> listOf(Mp4FieldKey.DAY)
        FieldKey.GENRE -> listOf(Mp4FieldKey.GENRE_CUSTOM, Mp4FieldKey.GENRE)
        FieldKey.COMPOSER -> listOf(Mp4FieldKey.COMPOSER)
        FieldKey.COMMENT -> listOf(Mp4FieldKey.COMMENT)
        FieldKey.RECORD_LABEL -> listOf(Mp4FieldKey.LABEL)
        FieldKey.COPYRIGHT -> listOf(Mp4FieldKey.COPYRIGHT)
        FieldKey.BPM -> listOf(Mp4FieldKey.BPM)
        FieldKey.TRACK, FieldKey.TRACK_TOTAL -> listOf(Mp4FieldKey.TRACK)
        FieldKey.DISC_NO, FieldKey.DISC_TOTAL -> listOf(Mp4FieldKey.DISCNUMBER)
        else -> throw MetadataValueNotStorableException("No MP4 item for $key")
    }.map { it.fieldName }

    val LYRICS: String = Mp4FieldKey.LYRICS.fieldName
}

/** Sets the one lyrics item, or adds it where the file has no lyrics. */
internal class Mp4LyricsChange(val replacesExisting: Boolean, val text: String)

/**
 * An edit of an MP4 item list, made on the items as they are stored: those it does not ask to change
 * keep their bytes and their order, whatever they hold. The new values of a field take the place of its
 * first item, and replace every other one of that field; several values are stored as several items.
 *
 * The number and the total of a track or disc share an item, in which only the edited half changes. A
 * value that cannot be stored exactly is refused with [MetadataValueNotStorableException].
 */
internal class Mp4ItemEdit(
    private val text: Map<FieldKey, MetadataTextEdit> = emptyMap(),
    private val lyrics: Mp4LyricsChange? = null,
    /** The cover images, one by one: an item may hold several. */
    private val pictures: StoredPictureChange? = null
) {
    fun applyTo(items: List<Mp4StoredItem>): List<Mp4StoredItem> {
        var edited = items
        text.forEach { (key, edit) ->
            edited = when (key) {
                FieldKey.TRACK, FieldKey.DISC_NO -> withNumber(edited, key, NUMBER_AT, edit)
                FieldKey.TRACK_TOTAL, FieldKey.DISC_TOTAL -> withNumber(edited, key, TOTAL_AT, edit)
                else -> replaced(edited, Mp4Fields.names(key), if (edit.isClear) emptyList() else edit.values.map { item(key, it) })
            }
        }
        lyrics?.let { change ->
            if (edited.count { it.name == Mp4Fields.LYRICS } != if (change.replacesExisting) 1 else 0) {
                throw AudioContainerMismatchException("Lyrics the tag reader does not list")
            }
            edited = replaced(edited, listOf(Mp4Fields.LYRICS), listOf(textItem(Mp4Fields.LYRICS, change.text)))
        }
        return pictures?.let { withPictures(edited, it) } ?: edited
    }

    private fun replaced(items: List<Mp4StoredItem>, names: List<String>, values: List<Mp4StoredItem>): List<Mp4StoredItem> {
        val place = items.indexOfFirst { it.name in names }.takeIf { it >= 0 } ?: items.size
        return items.take(place) + values + items.drop(place).filter { it.name !in names }
    }

    private fun item(key: FieldKey, value: String): Mp4StoredItem {
        val name = Mp4Fields.names(key).first()
        return when (key) {
            FieldKey.BPM -> Mp4StoredItem(Mp4Boxes.box(name, data(INTEGER, 0, ByteBuffer.allocate(2).putShort(storableNumber(value)).array())))
            FieldKey.RECORD_LABEL -> {
                val (type, domain, label) = name.split(':')
                Mp4StoredItem(
                    Mp4Boxes.box(
                        type,
                        Mp4Boxes.box("mean", ByteArray(4), domain.toByteArray(Charsets.UTF_8)),
                        Mp4Boxes.box("name", ByteArray(4), label.toByteArray(Charsets.UTF_8)),
                        data(TEXT, 0, storableUtf8(value))
                    )
                )
            }
            else -> textItem(name, value)
        }
    }

    private fun textItem(name: String, value: String) = Mp4StoredItem(Mp4Boxes.box(name, data(TEXT, 0, storableUtf8(value))))

    private fun data(type: Int, locale: Int, content: ByteArray): ByteArray =
        Mp4Boxes.box(Mp4StoredItem.DATA, Mp4Boxes.int(type), Mp4Boxes.int(locale), content)

    /** Digits only, without leading zeros, as the tag reader shows a stored number; zero means there is none. */
    private fun storableNumber(value: String): Short {
        val number = value.toShortOrNull()
        if (number == null || number <= 0 || number.toString() != value) throw MetadataValueNotStorableException("Not a number an MP4 item holds")
        return number
    }

    private fun withNumber(items: List<Mp4StoredItem>, key: FieldKey, at: Int, edit: MetadataTextEdit): List<Mp4StoredItem> {
        val name = Mp4Fields.names(key).single()
        val number: Short = if (edit.isClear) 0 else storableNumber(edit.values.single())
        val stored = items.filter { it.name == name }
        if (stored.size > 1) throw AudioContainerMismatchException("Several MP4 $name items")
        val whole = if (name == Mp4FieldKey.TRACK.fieldName) TRACK_BYTES else DISC_BYTES
        val item = stored.singleOrNull()
            ?: return if (edit.isClear) items
            else items + Mp4StoredItem(Mp4Boxes.box(name, data(IMPLICIT, 0, ByteBuffer.allocate(whole).putShort(at, number).array())))
        val box = item.boxes().singleOrNull()?.takeIf { it.type == Mp4StoredItem.DATA && it.size - it.header >= DATA_PREFIX_BYTES + NUMBER_AT + 2 }
            ?: throw AudioContainerMismatchException("Unexpected MP4 $name item")
        val header = ByteBuffer.wrap(item.bytes, box.body, DATA_PREFIX_BYTES)
        val type = header.getInt()
        val locale = header.getInt()
        // The two types numbers are stored with; anything else is not known to be one.
        if (type != IMPLICIT && type != INTEGER) throw AudioContainerMismatchException("Unexpected MP4 $name type")
        val numbers = item.bytes.copyOfRange(box.body + DATA_PREFIX_BYTES, box.end).let { if (it.size < at + 2) it.copyOf(whole) else it }
        ByteBuffer.wrap(numbers).putShort(at, number)
        val changed = if (numbers.all { it == 0.toByte() }) emptyList() else listOf(Mp4StoredItem(Mp4Boxes.box(name, data(type, locale, numbers))))
        return replaced(items, listOf(name), changed)
    }

    /** One image of a cover item, with what follows it there, or any other item. */
    private class Entry(val item: Mp4StoredItem?, val cover: ByteArray? = null)

    private fun withPictures(items: List<Mp4StoredItem>, change: StoredPictureChange): List<Mp4StoredItem> {
        val entries = items.flatMap { item ->
            val boxes = if (item.type == Mp4StoredItem.COVER) item.boxes() else emptyList()
            if (boxes.none { it.type == Mp4StoredItem.DATA }) return@flatMap listOf(Entry(item))
            val images = boxes.filter { it.type == Mp4StoredItem.DATA }
            if (boxes.first() !== images.first()) throw AudioContainerMismatchException("Unexpected MP4 cover item")
            images.mapIndexed { index, image ->
                Entry(item, item.bytes.copyOfRange(image.start, images.getOrNull(index + 1)?.start ?: item.bytes.size))
            }
        }
        val edited = change.applyTo(entries, isPicture = { it.cover != null }, make = { Entry(null, cover(it)) })
        // A new image joins the item of the one beside it, if any.
        val owners = edited.mapIndexed { index, entry ->
            entry.item ?: listOf(index + 1, index - 1).firstNotNullOfOrNull { edited.getOrNull(it)?.takeIf { beside -> beside.cover != null }?.item }
        }
        val result = mutableListOf<Mp4StoredItem>()
        var images = mutableListOf<ByteArray>()
        edited.forEachIndexed { index, entry ->
            if (entry.cover == null) {
                result.add(entry.item!!)
            } else {
                images.add(entry.cover)
                val next = edited.getOrNull(index + 1)
                if (next?.cover == null || owners[index + 1] !== owners[index]) {
                    result.add(Mp4StoredItem(Mp4Boxes.box(Mp4StoredItem.COVER, *images.toTypedArray())))
                    images = mutableListOf()
                }
            }
        }
        return result
    }

    private fun cover(field: TagField): ByteArray {
        val cover = field as? Mp4TagCoverField ?: throw AudioContainerMismatchException("Not an MP4 cover")
        return data(cover.fieldType.fileClassId, 0, cover.data)
    }

    private companion object {
        /** The types of a value: chosen by the item, UTF-8 text, and a number. */
        const val IMPLICIT = 0
        const val TEXT = 1
        const val INTEGER = 21

        /** The type and the locale before a value. */
        const val DATA_PREFIX_BYTES = 8

        /** Where a track or disc item has its number and its total, and how long such an item usually is. */
        const val NUMBER_AT = 2
        const val TOTAL_AT = 4
        const val TRACK_BYTES = 8
        const val DISC_BYTES = 6
    }
}

/** [value] in UTF-8, or refused if it would not read back as it is. */
internal fun storableUtf8(value: String): ByteArray {
    if ('\u0000' in value) throw MetadataValueNotStorableException("Text with a NUL character")
    val bytes = try {
        Charsets.UTF_8.newEncoder().encode(CharBuffer.wrap(value))
    } catch (_: CharacterCodingException) {
        throw MetadataValueNotStorableException("Text that has no encoding")
    }
    return ByteArray(bytes.remaining()).also { bytes.get(it) }
}
