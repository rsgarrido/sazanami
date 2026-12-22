package io.github.rsgarrido.sazanami.data

import java.io.File
import java.util.Locale
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.wav.WavTag

/**
 * What a text edit must leave alone but comparing two tags *as read* cannot show: the tag reader
 * leaves out or converts some values, so they are missing from both sides although writing the tag
 * lost them. Asked of the private copy of every write that edits text, in addition to
 * [ArtworkMetadataFileWriter.unrelatedMetadataPreserved]; a file that fails is not written:
 *
 * - Every value the editor shows and the edit did not change reads the same afterwards. A new
 *   ID3v2 tag hides the values of an ID3v1 tag, for example.
 * - ID3v2: no frame was skipped as a duplicate of one that may occur only once.
 * - FLAC and Ogg Vorbis: the unedited comments keep their bytes. Text that is not UTF-8 and
 *   comments without a name are converted by the tag writer.
 * - MP4: the unedited items keep their type and bytes, and chapters and other user data remain. The
 *   tag writer drops items of an unexpected type and further values of an item, and turns
 *   freeform values that are not text into text.
 */
internal object UneditedMetadataCheck {
    /** [editedIds] are the identifiers of the fields that [editedKeys] are stored in, in either file. */
    fun preserved(
        original: File,
        staged: File,
        kind: AudioContainerKind,
        editedKeys: Set<FieldKey>,
        editedIds: Set<String>
    ): Boolean {
        val before = MetadataTagIO.readTag(original)
        val edited = editedIds.mapTo(HashSet()) { it.uppercase(Locale.ROOT) }
        return shownValues(before) - editedKeys == shownValues(MetadataTagIO.readTag(staged)) - editedKeys &&
            noFrameSkipped(before, editedIds) &&
            when (kind) {
                AudioContainerKind.FLAC,
                AudioContainerKind.OGG_VORBIS -> vorbisPreserved(original, staged, kind, edited)
                AudioContainerKind.MP4 -> mp4Preserved(original, staged, editedIds)
                AudioContainerKind.MP3,
                AudioContainerKind.WAV,
                AudioContainerKind.AIFF -> true
            }
    }

    private fun shownValues(tag: Tag?): Map<FieldKey, List<String>> {
        val shown = when (tag) {
            null -> AudioMetadata()
            is WavTag -> (tag.getID3Tag()?.toTextMetadata() ?: AudioMetadata())
                .mergeMissingFrom(tag.getInfoTag()?.toTextMetadata() ?: AudioMetadata())
            else -> tag.toTextMetadata()
        }
        // "03" and "3" are the same number: the tag writer may pad the half that was not edited.
        fun number(value: String?) = listOfNotNull(value?.let { it.toIntOrNull()?.toString() ?: it })
        return mapOf(
            FieldKey.TITLE to listOfNotNull(shown.title),
            FieldKey.ARTIST to shown.artists,
            FieldKey.ALBUM to listOfNotNull(shown.album),
            FieldKey.ALBUM_ARTIST to shown.albumArtists,
            FieldKey.TRACK to number(shown.trackNumber),
            FieldKey.TRACK_TOTAL to number(shown.trackTotal),
            FieldKey.DISC_NO to number(shown.discNumber),
            FieldKey.DISC_TOTAL to number(shown.discTotal),
            FieldKey.YEAR to listOfNotNull(shown.date),
            FieldKey.GENRE to shown.genres,
            FieldKey.COMPOSER to shown.composers,
            FieldKey.COMMENT to listOfNotNull(shown.comment),
            FieldKey.RECORD_LABEL to listOfNotNull(shown.publisher),
            FieldKey.COPYRIGHT to listOfNotNull(shown.copyright),
            FieldKey.BPM to listOfNotNull(shown.bpm)
        )
    }

    /** The reader keeps the first of several frames and names the skipped ones; an edited field replaces them all. */
    private fun noFrameSkipped(tag: Tag?, editedIds: Set<String>): Boolean =
        tag?.id3v2TagOrNull()?.getDuplicateFrameId().orEmpty().split(';').all { it.isBlank() || it in editedIds }

    private fun vorbisPreserved(original: File, staged: File, kind: AudioContainerKind, edited: Set<String>): Boolean {
        val before = AudioContainerLayout.vorbisComments(original, kind)
        val after = AudioContainerLayout.vorbisComments(staged, kind)
        // Ogg keeps pictures in comments; they are verified as pictures.
        val left = if (kind == AudioContainerKind.OGG_VORBIS) edited + ArtworkMetadataFileWriter.VORBIS_PICTURE_FIELDS else edited
        return (before.vendor == null || before.vendor == after.vendor) && before.comments - left == after.comments - left
    }

    private fun mp4Preserved(original: File, staged: File, editedIds: Set<String>): Boolean {
        val before = AudioContainerLayout.mp4Metadata(original)
        val after = AudioContainerLayout.mp4Metadata(staged)
        val left = editedIds + MP4_COVER
        // The tag writer may add the boxes that hold an item list, never remove or change others.
        val remaining = after.other.toMutableList()
        return before.items - left == after.items - left && before.other.all { remaining.remove(it) }
    }

    private const val MP4_COVER = "covr"
}
