package io.github.rsgarrido.sazanami.data

import java.io.File
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.wav.WavTag

/**
 * What an edit must leave alone but comparing two tags field by field cannot show. Asked of the
 * private copy of every write, in addition to [ArtworkMetadataFileWriter.unrelatedMetadataPreserved]
 * and to the comparison of the tag as it is stored ([Id3Preservation], [VorbisPreservation],
 * [Mp4Preservation]); a file that fails is not written: every value the editor shows and the edit did
 * not change reads the same afterwards. A new ID3v2 tag hides the values of an ID3v1 tag, for example.
 */
internal object UneditedMetadataCheck {
    /** Whether both files show the same values for every field but [editedKeys]. */
    fun shownValuesPreserved(original: File, staged: File, editedKeys: Set<FieldKey> = emptySet()): Boolean =
        shownValues(MetadataTagIO.readTag(original)) - editedKeys == shownValues(MetadataTagIO.readTag(staged)) - editedKeys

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
}
