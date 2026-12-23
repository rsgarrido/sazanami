package io.github.rsgarrido.sazanami.data

import java.io.File
import org.jaudiotagger.tag.FieldKey

/**
 * Compares the metadata of an MP4 file before and after an edit by the bytes of its items. The other
 * checks compare tags as the tag library reads them, where the type of a value, binary freeform values,
 * further values of an item, items it does not know, and everything outside the item list are not seen.
 * Asked of the private copy of every write to an MP4 file, whatever it edits, and in addition to those
 * checks, which tell whether the edited fields and covers are what was asked for.
 *
 * The items are located by [AudioContainerLayout], not by the code that wrote them.
 */
internal object Mp4Preservation {
    private const val COVER = "covr"
    private const val ITEM_LIST_HANDLER = "moov/udta/meta/hdlr:"

    /**
     * Whether [staged] holds what [original] does, in the same order, with nothing changed but the
     * items of [editedKeys], one lyrics item if [lyrics], and one cover, with others removed, if [pictures].
     */
    fun preserved(
        original: File,
        staged: File,
        editedKeys: Set<FieldKey> = emptySet(),
        pictures: Boolean = false,
        lyrics: Boolean = false
    ): Boolean {
        val before = AudioContainerLayout.mp4Metadata(original)
        val after = AudioContainerLayout.mp4Metadata(staged)
        val edited = editedKeys.flatMapTo(HashSet(), Mp4Fields::names)
        val partly = setOfNotNull(COVER.takeIf { pictures }, Mp4Fields.LYRICS.takeIf { lyrics })
        fun untouched(items: List<StoredMp4Item>) = items.filter { it.name !in edited && it.name !in partly }.map { it.digest }
        fun lyricsOf(items: List<StoredMp4Item>) = items.filter { it.name == Mp4Fields.LYRICS }.map { it.digest }
        fun coversOf(items: List<StoredMp4Item>) = items.flatMap { it.covers }
        return otherMetadataPreserved(before, after) &&
            untouched(before.items) == untouched(after.items) &&
            (!lyrics || holdsAtMostOneNew(lyricsOf(before.items), lyricsOf(after.items))) &&
            (!pictures || holdsAtMostOneNew(coversOf(before.items), coversOf(after.items)))
    }

    /** A file without items may have received the box that says what kind of list its first ones are in. */
    private fun otherMetadataPreserved(before: StoredMp4Metadata, after: StoredMp4Metadata): Boolean =
        after.other == before.other || before.items.isEmpty() && after.other.indices.any { index ->
            after.other[index].startsWith(ITEM_LIST_HANDLER) && after.other.filterIndexed { at, _ -> at != index } == before.other
        }
}
