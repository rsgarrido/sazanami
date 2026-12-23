package io.github.rsgarrido.sazanami.data

import java.io.File
import org.jaudiotagger.tag.FieldKey

/** The containers whose tags are ID3. */
internal val AudioContainerKind.holdsId3: Boolean
    get() = this == AudioContainerKind.MP3 || this == AudioContainerKind.WAV || this == AudioContainerKind.AIFF

/** Whether [part] is [whole] with some entries left out. */
internal fun occursIn(part: List<String>, whole: List<String>): Boolean {
    var found = 0
    whole.forEach { if (found < part.size && it == part[found]) found++ }
    return found == part.size
}

/** Whether every entry of [after] but at most one is of [before], in the same order. */
internal fun holdsAtMostOneNew(before: List<String>, after: List<String>): Boolean =
    occursIn(after, before) || after.indices.any { index -> occursIn(after.filterIndexed { at, _ -> at != index }, before) }

/**
 * Compares the ID3 tags of a file before and after an edit by the bytes of their frames. The other
 * checks compare tags as the tag library reads them, where frame flags, empty, repeated and
 * compressed frames, malformed text and the header are not seen. Asked of the private copy of every
 * write to an MP3, WAV or AIFF file, whatever it edits, and in addition to those checks, which
 * tell whether the edited fields hold what was asked.
 *
 * The tags are located by [AudioContainerLayout], not by the code that wrote them.
 */
internal object Id3Preservation {
    /** The frames an ID3v1 tag is repeated in ([StoredId3v1Tag]), as the tag library names them. */
    private val PROMOTED = setOf("TIT2", "TPE1", "TALB", "TYER", "TDRC", "TRCK", "TCON", "COMM")

    /**
     * Whether [staged] holds the tag of [original] with nothing changed but the frames of
     * [editedKeys], one lyrics frame if [lyrics], and one picture frame, with others removed, if
     * [pictures]. Which picture, comment or lyrics frame that is, the other checks establish.
     */
    fun preserved(
        original: File,
        staged: File,
        kind: AudioContainerKind,
        editedKeys: Set<FieldKey> = emptySet(),
        pictures: Boolean = false,
        lyrics: Boolean = false
    ): Boolean {
        if (kind == AudioContainerKind.MP3 && !version1Of(original).contentEquals(version1Of(staged))) return false
        val before = tagOf(original, kind)
        val after = tagOf(staged, kind) ?: return before == null
        if (before != null && (after.version != before.version || after.headerFlags != before.headerFlags)) return false
        if (before == null && after.headerFlags != 0) return false
        val expected = before?.frames ?: promoted(original, kind, after.version, editedKeys)

        val replaced = Id3Fields.edited(editedKeys)
        val partly = buildSet {
            if (FieldKey.COMMENT in editedKeys) add(Id3Fields.comments(after.version))
            if (pictures) add(Id3Fields.pictures(after.version))
            if (lyrics) add(Id3Fields.lyrics(after.version))
        }
        fun untouched(frames: List<Id3StoredFrame>) = frames.filter { it.id !in replaced && it.id !in partly }.map { it.signature }
        return untouched(expected) == untouched(after.frames) &&
            replaced.all { id -> replacedOnce(expected, after.frames, id) } &&
            partly.all { id -> onlyOneNew(expected, after.frames, id) }
    }

    /**
     * The identifiers the edited copy may have gained because [original] had only an ID3v1
     * tag: [preserved] checks them, and a comparison of the two files as read leaves them out.
     */
    fun promotedIds(original: File, kind: AudioContainerKind): Set<String> =
        if (kind == AudioContainerKind.MP3 && AudioContainerLayout.id3Tag(original, kind) == null && version1Of(original) != null) {
            PROMOTED
        } else {
            emptySet()
        }

    /** At most one frame [id] is left, with the status flags of the first one it replaced. */
    private fun replacedOnce(before: List<Id3StoredFrame>, after: List<Id3StoredFrame>, id: String): Boolean {
        val left = after.filter { it.id == id }
        val first = before.firstOrNull { it.id == id }
        return left.size <= 1 && left.all { first == null || it.statusFlags == first.statusFlags }
    }

    /** Every frame [id] but at most one was there before, in the same order, and no empty one is gone. */
    private fun onlyOneNew(before: List<Id3StoredFrame>, after: List<Id3StoredFrame>, id: String): Boolean {
        val stored = before.filter { it.id == id }
        val left = after.filter { it.id == id }
        if (stored.count { it.content.isEmpty() } != left.count { it.content.isEmpty() }) return false
        return holdsAtMostOneNew(stored.map { it.signature }, left.map { it.signature })
    }

    private fun promoted(original: File, kind: AudioContainerKind, version: Int, edited: Set<FieldKey>): List<Id3StoredFrame> =
        if (kind != AudioContainerKind.MP3) emptyList() else StoredId3v1Tag.parse(tail(original))?.frames(version, edited).orEmpty()

    /** An ID3 chunk without content is not a tag. */
    private fun tagOf(file: File, kind: AudioContainerKind): Id3StoredTag? =
        AudioContainerLayout.id3Tag(file, kind)?.let(Id3StoredTag::parse)

    private fun tail(file: File) = AudioContainerLayout.tail(file, StoredId3v1Tag.LOOKED_AT)

    /** The bytes of the ID3v1 tag at the end of [file], or null. */
    private fun version1Of(file: File): ByteArray? =
        tail(file).takeIf { StoredId3v1Tag.parse(it) != null }?.let { it.copyOfRange(it.size - StoredId3v1Tag.SIZE, it.size) }
}
