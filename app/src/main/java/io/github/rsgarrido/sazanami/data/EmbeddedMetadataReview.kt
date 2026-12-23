package io.github.rsgarrido.sazanami.data

import java.io.File
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.aiff.AiffTag
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.wav.WavTag

/** The embedded text fields a proposal can be made for, and what a file's format must support to edit them. */
enum class ReviewedMetadataField(internal val fieldKey: FieldKey, internal val requiredCapability: EditableMetadataField?) {
    TITLE(FieldKey.TITLE, null),
    ARTIST(FieldKey.ARTIST, null),
    ALBUM(FieldKey.ALBUM, EditableMetadataField.ALBUM),
    ALBUM_ARTIST(FieldKey.ALBUM_ARTIST, EditableMetadataField.ALBUM_ARTIST),
    TRACK_NUMBER(FieldKey.TRACK, null),
    TRACK_TOTAL(FieldKey.TRACK_TOTAL, EditableMetadataField.TRACK_TOTAL),
    DISC_NUMBER(FieldKey.DISC_NO, EditableMetadataField.DISC_NUMBER),
    DISC_TOTAL(FieldKey.DISC_TOTAL, EditableMetadataField.DISC_TOTAL),
    DATE(FieldKey.YEAR, EditableMetadataField.DATE),
    PUBLISHER(FieldKey.RECORD_LABEL, EditableMetadataField.PUBLISHER)
}

/**
 * What one read of a file found embedded in it, and the [baseline] that identifies that file. Never
 * a value of the library: a field the file does not hold has none here.
 */
class ReviewedEmbeddedMetadata internal constructor(
    /** Every value of each field in the file's order, also where editors show only the first. */
    private val values: Map<ReviewedMetadataField, List<String>>,
    val format: AudioMetadataFormat,
    val baseline: AudioFileBaseline,
    /** The version of the ID3v2 tag that would hold an edit; null when the format uses none. */
    private val id3Version: Int?
) {
    fun valuesOf(field: ReviewedMetadataField): List<String> = values[field].orEmpty()

    /** Whether the format's editor supports the field at all; an unknown format has no editor. */
    fun supports(field: ReviewedMetadataField): Boolean {
        val capabilities = format.editorCapabilities()
        val required = field.requiredCapability
        return if (required == null) capabilities != MetadataFormatCapabilities.NONE else capabilities.supports(required)
    }

    /** Whether the file's tag can hold [date] exactly as it is; ID3v2.3, for one, has no place for a month alone. */
    fun canHoldDate(date: String): Boolean = id3Version == null || Id3TagEdit.canHoldDate(id3Version, date)

    /** Never includes a value. */
    override fun toString(): String = "ReviewedEmbeddedMetadata($format)"
}

sealed interface EmbeddedMetadataReview {
    class Read internal constructor(val metadata: ReviewedEmbeddedMetadata) : EmbeddedMetadataReview

    data object Missing : EmbeddedMetadataReview

    /** The tag could not be read, so what the file holds is not known. That is never taken for "nothing". */
    data object Unreadable : EmbeddedMetadataReview
}

/** Reads what a file holds for a comparison. Blocking, and only ever reads. */
object EmbeddedMetadataReviewer {
    /** A tag that has yet to be made is ID3v2.4 where its date needs that. */
    private const val NEW_ID3_VERSION = 4

    fun review(song: Song): EmbeddedMetadataReview = review(File(song.filePath))

    internal fun review(file: File): EmbeddedMetadataReview {
        // Taken before the tag is read: a change in between is then noticed when writing.
        val revision = AudioFileRevision.of(file) ?: return EmbeddedMetadataReview.Missing
        return try {
            val tag = MetadataTagIO.readTag(file)
            val contents = EmbeddedTagContents.of(tag, file)
            val read = contents.metadata ?: return EmbeddedMetadataReview.Unreadable
            EmbeddedMetadataReview.Read(
                ReviewedEmbeddedMetadata(values(read.metadata, tag), read.format, contents.baseline(revision), id3Version(tag, read.format))
            )
        } catch (_: Exception) {
            EmbeddedMetadataReview.Unreadable
        } catch (_: LinkageError) {
            EmbeddedMetadataReview.Unreadable
        }
    }

    private fun values(metadata: AudioMetadata, tag: Tag?): Map<ReviewedMetadataField, List<String>> =
        ReviewedMetadataField.entries.associateWith { field ->
            val shown = when (field) {
                ReviewedMetadataField.TITLE -> listOfNotNull(metadata.title)
                ReviewedMetadataField.ARTIST -> metadata.artists
                ReviewedMetadataField.ALBUM -> listOfNotNull(metadata.album)
                ReviewedMetadataField.ALBUM_ARTIST -> metadata.albumArtists
                ReviewedMetadataField.TRACK_NUMBER -> listOfNotNull(metadata.trackNumber)
                ReviewedMetadataField.TRACK_TOTAL -> listOfNotNull(metadata.trackTotal)
                ReviewedMetadataField.DISC_NUMBER -> listOfNotNull(metadata.discNumber)
                ReviewedMetadataField.DISC_TOTAL -> listOfNotNull(metadata.discTotal)
                ReviewedMetadataField.DATE -> listOfNotNull(metadata.date)
                ReviewedMetadataField.PUBLISHER -> listOfNotNull(metadata.publisher)
            }
            // Editors show one value of most fields, but an edit replaces every one that is stored.
            if (shown.size == 1) storedValues(tag, field.fieldKey, shown.single()) ?: shown else shown
        }

    /** All values [tag] stores for [key], if there are several and [shown] is the first of them. */
    private fun storedValues(tag: Tag?, key: FieldKey, shown: String): List<String>? {
        val source = if (tag is WavTag) {
            // As they are read: the ID3 tag first, and the INFO list for what that lacks.
            listOfNotNull(tag.getID3Tag().takeIf { tag.isExistingId3Tag() }, tag.getInfoTag().takeIf { tag.isExistingInfoTag() })
                .firstOrNull { valuesIn(it, key).isNotEmpty() }
        } else {
            tag
        }
        return source?.let { valuesIn(it, key) }?.takeIf { it.size > 1 && it.first() == shown }
    }

    private fun valuesIn(tag: Tag, key: FieldKey): List<String> = try {
        tag.getAll(key).map { it.trim().trimEnd('\u0000').trim() }.filter { it.isNotEmpty() }
    } catch (_: Exception) {
        emptyList()
    }

    private fun id3Version(tag: Tag?, format: AudioMetadataFormat): Int? = when (format) {
        AudioMetadataFormat.MP3, AudioMetadataFormat.AIFF, AudioMetadataFormat.WAV -> {
            val stored = when (tag) {
                is WavTag -> tag.getID3Tag().takeIf { tag.isExistingId3Tag() }
                is AiffTag -> tag.getID3Tag().takeIf { tag.isExistingId3Tag() }
                else -> tag as? AbstractID3v2Tag
            }
            stored?.majorVersion?.toInt() ?: NEW_ID3_VERSION
        }
        else -> null
    }
}
