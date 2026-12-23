package io.github.rsgarrido.sazanami.data

import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.TagField
import org.jaudiotagger.tag.id3.AbstractID3v2Frame
import org.jaudiotagger.tag.id3.framebody.FrameBodyAPIC
import org.jaudiotagger.tag.id3.framebody.FrameBodyPIC

/**
 * The picture frames of a tag in the order it lists them, [before] an edit and [after] it, as the
 * tag library's own objects: a frame that is in both was kept, and any other one in [after] is new.
 */
internal class Id3PictureChange(val before: List<TagField>, val after: List<TagField>)

/** Sets the lyrics frame at [position] among those the tag lists; a new one is made where it is null. */
internal class Id3LyricsChange(val position: Int?, val language: String, val description: String, val text: String)

/**
 * An edit of an ID3v2 tag, made on its stored frames: those it does not ask to change stay as they
 * are, in their order. An edited field takes the place of its first frame, keeps that frame's
 * status flags, and replaces any repetition of it.
 *
 * What cannot be represented is refused with [MetadataValueNotStorableException] (the requested
 * value) or [AudioContainerMismatchException] (the tag the file has).
 */
internal class Id3TagEdit(
    private val text: Map<FieldKey, MetadataTextEdit> = emptyMap(),
    private val pictures: Id3PictureChange? = null,
    private val lyrics: Id3LyricsChange? = null
) {
    /**
     * [current] edited; without one, a new tag that repeats what [version1] holds. Null when there
     * is no tag and nothing to store in one.
     */
    fun applyTo(current: Id3StoredTag?, version1: StoredId3v1Tag? = null): Id3StoredTag? {
        val tag = current ?: newTag(version1)
        val frames = tag.frames.toMutableList()
        text.forEach { (key, edit) ->
            when (key) {
                FieldKey.YEAR -> editDate(tag, frames, edit)
                FieldKey.COMMENT -> editComment(tag, frames, edit)
                // Both halves of a pair are edited together, once.
                in Id3Fields.PARTS_OF_SET -> Unit
                else -> {
                    val id = Id3Fields.identifier(key, tag.version) ?: throw MetadataValueNotStorableException("No ID3v2 frame for $key")
                    replace(tag, frames, listOf(id), if (edit.isClear) emptyList() else listOf(id to Id3Text.textContent(edit.values, tag.version)))
                }
            }
        }
        editPartOfSet(tag, frames, FieldKey.TRACK, FieldKey.TRACK_TOTAL)
        editPartOfSet(tag, frames, FieldKey.DISC_NO, FieldKey.DISC_TOTAL)
        lyrics?.let { editLyrics(tag, frames, it) }
        pictures?.let { editPictures(tag, frames, it) }
        return if (current == null && version1 == null && frames.isEmpty()) null else tag.withFrames(frames)
    }

    /** ID3v2.3, which every player reads, unless the date to be stored needs v2.4. */
    private fun newTag(version1: StoredId3v1Tag?): Id3StoredTag {
        val date = text[FieldKey.YEAR]?.takeUnless { it.isClear }?.values?.singleOrNull()
        val version = if (date != null && TIMESTAMP.matches(date) && !YEAR.matches(date) && !DAY.matches(date)) 4 else 3
        return Id3StoredTag(version, 0, version1?.frames(version, text.keys).orEmpty())
    }

    /** Puts [contents] in the place of the first frame of [ids], and removes the rest of those. */
    private fun replace(tag: Id3StoredTag, frames: MutableList<Id3StoredFrame>, ids: List<String>, contents: List<Pair<String, ByteArray>>) {
        val replaced = frames.filter { it.id in ids }
        val made = contents.map { (id, content) -> tag.newFrame(id, content, statusOf(tag, replaced.firstOrNull { it.id == id })) }
        val place = frames.indexOfFirst { it.id in ids }.takeIf { it >= 0 } ?: frames.size
        frames.removeAll { it.id in ids }
        frames.addAll(place, made)
    }

    /** The status flags the frame that takes the place of [replaced] keeps. */
    private fun statusOf(tag: Id3StoredTag, replaced: Id3StoredFrame?): Int {
        if (replaced != null && tag.isGrouped(replaced)) throw AudioContainerMismatchException("An edited ID3v2 frame belongs to a group")
        return replaced?.statusFlags ?: 0
    }

    private fun editDate(tag: Id3StoredTag, frames: MutableList<Id3StoredFrame>, edit: MetadataTextEdit) {
        val ids = Id3Fields.dates(tag.version)
        if (edit.isClear) return replace(tag, frames, ids, emptyList())
        val value = edit.values.singleOrNull() ?: throw MetadataValueNotStorableException("Several dates")
        val stored = when {
            YEAR.matches(value) -> listOf(ids.first() to value)
            tag.version == 4 && TIMESTAMP.matches(value) -> listOf(ids.first() to value)
            // The day goes before the month, in a frame of its own that cannot hold only one of them.
            tag.version == 3 && DAY.matches(value) -> {
                val (year, month, day) = value.split('-')
                listOf(ids[0] to year, ids[1] to day + month)
            }
            else -> throw MetadataValueNotStorableException("A date ID3v2.${tag.version} cannot hold")
        }
        replace(tag, frames, ids, stored.map { (id, text) -> id to Id3Text.textContent(listOf(text), tag.version) })
    }

    /**
     * A number and its total share a frame, `3/9`. The half that is not edited keeps its text. A
     * total alone is stored as `0/9`: a frame cannot begin with the separator, and no song or disc
     * has the number zero, so readers show none (`partOfSetOrNull`).
     */
    private fun editPartOfSet(tag: Id3StoredTag, frames: MutableList<Id3StoredFrame>, numberKey: FieldKey, totalKey: FieldKey) {
        val numberEdit = text[numberKey]
        val totalEdit = text[totalKey]
        if (numberEdit == null && totalEdit == null) return
        val id = Id3Fields.identifier(numberKey, tag.version)!!
        val stored = frames.firstOrNull { it.id == id && it.content.isNotEmpty() }
        var number = ""
        var total = ""
        if (stored != null && (numberEdit == null || totalEdit == null)) {
            val value = tag.plainContent(stored)?.let(Id3Text::firstValue)
            val parts = value?.let(PART_OF_SET::matchEntire)
                ?: throw MetadataValueNotStorableException("The $id frame holds more than a number and a total")
            total = parts.groupValues[2]
            number = parts.groupValues[1].takeUnless { total.isNotEmpty() && isZero(it) }.orEmpty()
        }
        numberEdit?.let { number = numberIn(it) }
        totalEdit?.let { total = numberIn(it) }
        if (number.isNotEmpty() && isZero(number) && total.isNotEmpty()) throw MetadataValueNotStorableException("Zero of a total")
        val value = when {
            total.isEmpty() -> number
            number.isEmpty() -> "0/$total"
            else -> "$number/$total"
        }
        replace(tag, frames, listOf(id), if (value.isEmpty()) emptyList() else listOf(id to Id3Text.textContent(listOf(value), tag.version)))
    }

    private fun isZero(number: String): Boolean = number.all { it == '0' }

    private fun numberIn(edit: MetadataTextEdit): String {
        if (edit.isClear) return ""
        return edit.values.singleOrNull()?.takeIf(NUMBER::matches) ?: throw MetadataValueNotStorableException("Not a whole number")
    }

    /** Sets or removes the song's own comment ([Id3Comments]); its language and description are kept. */
    private fun editComment(tag: Id3StoredTag, frames: MutableList<Id3StoredFrame>, edit: MetadataTextEdit) {
        val id = Id3Fields.comments(tag.version)
        val comments = described(tag, frames, id)
        val chosen = Id3Comments.chosen(comments.map { (_, parts) -> candidate(parts) }).map(comments::get)
        if (edit.isClear) {
            val left = comments - chosen.toSet()
            val shown = Id3Comments.chosen(left.map { (_, parts) -> candidate(parts) })
            if (shown.any { left[it].second.text.isNotBlank() }) {
                throw MetadataValueNotStorableException("Another comment would be shown instead of the cleared one")
            }
            frames.removeAll { frame -> chosen.any { it.first === frame } }
            return
        }
        val value = edit.values.singleOrNull() ?: throw MetadataValueNotStorableException("Several comments")
        val first = chosen.firstOrNull()
        if (first == null) {
            frames += tag.newFrame(id, Id3Text.describedContent(NEW_COMMENT_LANGUAGE, "", value, tag.version))
            return
        }
        val content = describedLike(tag, first.second, value)
        frames[frames.indexOfFirst { it === first.first }] = tag.newFrame(id, content, statusOf(tag, first.first))
        frames.removeAll { frame -> chosen.drop(1).any { it.first === frame } }
    }

    private fun candidate(parts: Id3DescribedText) = Id3Comments.Candidate(parts.languageCode, parts.description, parts.text)

    /** The frames [id] whose parts can be told apart; any other one is left alone. */
    private fun described(tag: Id3StoredTag, frames: List<Id3StoredFrame>, id: String): List<Pair<Id3StoredFrame, Id3DescribedText>> =
        frames.filter { it.id == id }.mapNotNull { frame ->
            tag.plainContent(frame)?.let(Id3Text::described)?.let { parts -> frame to parts }
        }

    /** [text] with the language and description of the frame it replaces. */
    private fun describedLike(tag: Id3StoredTag, replaced: Id3DescribedText, text: String): ByteArray {
        if ('\ufffd' in replaced.description) throw AudioContainerMismatchException("A description that cannot be decoded")
        return Id3Text.describedContent(replaced.language, replaced.description, text, tag.version)
    }

    private fun editLyrics(tag: Id3StoredTag, frames: MutableList<Id3StoredFrame>, change: Id3LyricsChange) {
        val id = Id3Fields.lyrics(tag.version)
        if (change.position == null) {
            val language = change.language.padEnd(LANGUAGE_BYTES).take(LANGUAGE_BYTES).toByteArray(Charsets.ISO_8859_1)
            frames += tag.newFrame(id, Id3Text.describedContent(language, change.description, change.text, tag.version))
            return
        }
        // The tag reader lists every such frame that is not empty, in order.
        val replaced = frames.filter { it.id == id && it.content.isNotEmpty() }.getOrNull(change.position)
        val parts = replaced?.let { described(tag, listOf(it), id).singleOrNull()?.second }
        if (replaced == null || parts == null || parts.description != change.description) {
            throw AudioContainerMismatchException("The lyrics frame cannot be found again")
        }
        frames[frames.indexOfFirst { it === replaced }] = tag.newFrame(id, describedLike(tag, parts, change.text), statusOf(tag, replaced))
    }

    private fun editPictures(tag: Id3StoredTag, frames: MutableList<Id3StoredFrame>, change: Id3PictureChange) {
        val unchanged = change.before.size == change.after.size && change.before.indices.all { change.before[it] === change.after[it] }
        if (unchanged) return
        val id = Id3Fields.pictures(tag.version)
        // The tag reader lists every such frame that is not empty, in order.
        val stored = frames.filter { it.id == id && it.content.isNotEmpty() }
        if (stored.size != change.before.size) throw AudioContainerMismatchException("The ID3v2 pictures cannot be told apart")
        val updated = change.after.map { field ->
            val kept = change.before.indexOfFirst { it === field }
            if (kept >= 0) stored[kept] else tag.newFrame(id, pictureContent(field, tag.version))
        }
        val place = frames.indexOfFirst { it === stored.firstOrNull() }.takeIf { it >= 0 } ?: frames.size
        frames.removeAll { frame -> stored.any { it === frame } }
        frames.addAll(place, updated)
    }

    /** The content of the new picture [field]. v2.2 names an image format in three letters instead of a MIME type. */
    private fun pictureContent(field: TagField, version: Int): ByteArray {
        val picture = EmbeddedPictureInventory.fromId3Frame(field)
        val data = picture?.data
        val format = when (val body = (field as? AbstractID3v2Frame)?.body) {
            is FrameBodyAPIC -> body.mimeType?.plus('\u0000')
            is FrameBodyPIC -> body.formatType?.takeIf { it.length == V22_FORMAT_LETTERS }
            else -> null
        }
        val type = picture?.pictureType
        val described = (format.orEmpty() + picture?.description.orEmpty()).all { it.code < 0x80 }
        // The library may have made its new tag in another version than this one, but never as v2.2.
        val matches = (version == 2) == ((field as? AbstractID3v2Frame)?.body is FrameBodyPIC)
        if (picture == null || data == null || format == null || type == null || !described || !matches) {
            throw AudioContainerMismatchException("A picture ID3v2.$version cannot hold")
        }
        return byteArrayOf(0) + format.toByteArray(Charsets.ISO_8859_1) + byteArrayOf(type.toByte()) +
            picture.description.toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0) + data
    }

    companion object {
        private const val LANGUAGE_BYTES = 3
        private const val V22_FORMAT_LETTERS = 3

        /** The tag library's default as well. */
        private val NEW_COMMENT_LANGUAGE = "eng".toByteArray(Charsets.ISO_8859_1)
        private val NUMBER = Regex("[0-9]{1,9}")

        /** What a frame shared by a number and its total may hold for one of them to be edited alone. */
        val PART_OF_SET = Regex("""\s*([0-9]*)\s*(?:/\s*([0-9]*)\s*)?""")

        private const val MONTH = "(?:0[1-9]|1[0-2])"
        private const val DAY_OF_MONTH = "(?:0[1-9]|[12][0-9]|3[01])"
        private val YEAR = Regex("[0-9]{4}")
        private val DAY = Regex("[0-9]{4}-$MONTH-$DAY_OF_MONTH")

        /** The precisions of an ID3v2.4 timestamp, from the year to the second. */
        private val TIMESTAMP = Regex("[0-9]{4}(?:-$MONTH(?:-$DAY_OF_MONTH(?:T[0-2][0-9](?::[0-5][0-9](?::[0-5][0-9])?)?)?)?)?")

        /** Whether a tag of [version] can hold [date] exactly; an edit to one it cannot is refused. */
        fun canHoldDate(version: Int, date: String): Boolean = YEAR.matches(date) ||
            (version == 3 && DAY.matches(date)) || (version == 4 && TIMESTAMP.matches(date))
    }
}
