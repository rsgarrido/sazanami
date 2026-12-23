package io.github.rsgarrido.sazanami.data

import java.io.File
import org.jaudiotagger.tag.FieldKey

/**
 * Compares the Vorbis comments and FLAC pictures of a file before and after an edit by their bytes.
 * The other checks compare tags as the tag library reads them, where the order of comments, the
 * spelling of their names, text that is not UTF-8 and comments without a name are not seen. Asked of
 * the private copy of every write to a FLAC or Ogg Vorbis file, whatever it edits, and in addition to
 * those checks, which tell whether the edited fields and pictures are what was asked for.
 *
 * The comments are located by [AudioContainerLayout], not by the code that wrote them.
 */
internal object VorbisPreservation {
    private val LYRICS = setOf(EmbeddedLyricsFields.VORBIS_LYRICS, EmbeddedLyricsFields.VORBIS_UNSYNCED_LYRICS)
    private val LEGACY_PICTURE = setOf(EmbeddedFrontArtworkEditor.VORBIS_LEGACY_PICTURE, EmbeddedFrontArtworkEditor.VORBIS_LEGACY_MIME)

    /**
     * Whether [staged] holds what [original] does with nothing changed but the comments of
     * [editedKeys] and those that repeated them under another name ([VorbisFields]), one lyrics
     * comment if [lyrics], and one picture, with others removed, if [pictures].
     */
    fun preserved(
        original: File,
        staged: File,
        kind: AudioContainerKind,
        editedKeys: Set<FieldKey> = emptySet(),
        pictures: Boolean = false,
        lyrics: Boolean = false
    ): Boolean = picturesPreserved(original, staged, kind, pictures) &&
        commentsPreserved(
            AudioContainerLayout.vorbisComments(original, kind),
            AudioContainerLayout.vorbisComments(staged, kind),
            editedKeys,
            // FLAC keeps its pictures in blocks; comments of these names are like any other there.
            pictures && kind == AudioContainerKind.OGG_VORBIS,
            lyrics
        )

    private fun picturesPreserved(original: File, staged: File, kind: AudioContainerKind, edited: Boolean): Boolean {
        if (kind != AudioContainerKind.FLAC) return true
        val before = AudioContainerLayout.flacPictures(original)
        val after = AudioContainerLayout.flacPictures(staged)
        return if (edited) holdsAtMostOneNew(before, after) else before == after
    }

    private fun commentsPreserved(
        before: StoredVorbisComments?,
        after: StoredVorbisComments?,
        editedKeys: Set<FieldKey>,
        pictures: Boolean,
        lyrics: Boolean
    ): Boolean {
        if (after == null) return before == null
        // Comments are only added to a FLAC file for something to store in them.
        if (before == null && (after.comments.isEmpty() || after.trailing.isNotEmpty())) return false
        if (before != null && (after.vendor != before.vendor || after.trailing != before.trailing)) return false
        val stored = before?.comments.orEmpty()
        fun values(comments: List<StoredVorbisComment>, name: String) = comments.filter { it.name == name }.map { it.value }
        // An edited field's other name goes with it where it is cleared or the two said the same.
        val alternatives = editedKeys.filter { key ->
            val other = VorbisFields.alternative(key) ?: return@filter false
            val name = VorbisFields.name(key)
            values(after.comments, name).isEmpty() || VorbisFields.repeats(key, values(stored, name), values(stored, other))
        }.let { VorbisFields.alternatives(it.toSet()) }
        if (after.comments.any { it.name in alternatives }) return false
        val edited = VorbisFields.names(editedKeys) + alternatives
        val partly = (if (lyrics) LYRICS else emptySet()) +
            if (pictures) LEGACY_PICTURE + EmbeddedFrontArtworkEditor.VORBIS_PICTURE else emptySet()
        fun untouched(comments: List<StoredVorbisComment>) = comments.filter { it.name !in edited && it.name !in partly }
        fun digests(comments: List<StoredVorbisComment>, names: Set<String>) = comments.filter { it.name in names }.map { it.digest }
        return untouched(stored) == untouched(after.comments) &&
            (!lyrics || holdsAtMostOneNew(digests(stored, LYRICS), digests(after.comments, LYRICS))) &&
            (!pictures ||
                setOf(EmbeddedFrontArtworkEditor.VORBIS_PICTURE).let { holdsAtMostOneNew(digests(stored, it), digests(after.comments, it)) } &&
                // An untyped picture is only ever removed.
                occursIn(digests(after.comments, LEGACY_PICTURE), digests(stored, LEGACY_PICTURE)))
    }
}
