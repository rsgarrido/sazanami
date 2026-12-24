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
    private val stored: Map<ReviewedMetadataField, StoredMetadataField>,
    val format: AudioMetadataFormat,
    val baseline: AudioFileBaseline,
    /** The version of the ID3v2 tag that would hold an edit; null when the format uses none. */
    private val id3Version: Int?,
    /** False for a file whose extension no writer supports, although its format can be read. */
    private val isWritable: Boolean = true,
    /** What is known of a tag that no edit changes and no reader shows. */
    val leadingTag: LeadingTag = LeadingTag.NONE
) {
    /** Everything the file holds for [field], and whether that is all of it. */
    fun storedIn(field: ReviewedMetadataField): StoredMetadataField = stored[field] ?: StoredMetadataField.EMPTY

    /** Every different value an edit of [field] would replace, also where editors show only the first. */
    fun valuesOf(field: ReviewedMetadataField): List<String> = storedIn(field).replaced

    /** Whether the format's editor supports the field at all; an unknown format has no editor. */
    fun supports(field: ReviewedMetadataField): Boolean {
        val capabilities = format.editorCapabilities()
        val required = field.requiredCapability
        return isWritable && if (required == null) capabilities != MetadataFormatCapabilities.NONE else capabilities.supports(required)
    }

    /** Whether the file's tag can hold [value] for [field] exactly as it is; for a date, see also [canHoldDate]. */
    fun canHold(field: ReviewedMetadataField, value: String): Boolean {
        val isText = try {
            storableUtf8(value)
            true
        } catch (_: MetadataValueNotStorableException) {
            false
        }
        return isText && when {
            field !in NUMBERS -> true
            // As the reader shows a stored number: none is zero, and none has leading zeros.
            format == AudioMetadataFormat.MP4 -> value.toShortOrNull()?.let { it > 0 && it.toString() == value } == true
            else -> NUMBER.matches(value) && value.any { it != '0' }
        }
    }

    /** Whether the file's tag can hold [date] exactly as it is; ID3v2.3, for one, has no place for a month alone. */
    fun canHoldDate(date: String): Boolean = id3Version == null || Id3TagEdit.canHoldDate(id3Version, date)

    /** Never includes a value. */
    override fun toString(): String = "ReviewedEmbeddedMetadata($format)"

    private companion object {
        val NUMBERS = setOf(
            ReviewedMetadataField.TRACK_NUMBER, ReviewedMetadataField.TRACK_TOTAL,
            ReviewedMetadataField.DISC_NUMBER, ReviewedMetadataField.DISC_TOTAL
        )
        val NUMBER = Regex("[0-9]{1,9}")
    }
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
                ReviewedEmbeddedMetadata(
                    stored = stored(read.metadata, contents.stored),
                    format = read.format,
                    baseline = contents.baseline(revision),
                    id3Version = id3Version(tag, read.format),
                    isWritable = AudioContainerKind.forExtension(file.extension) != null,
                    leadingTag = contents.stored?.leadingTag ?: LeadingTag.NONE
                )
            )
        } catch (_: Exception) {
            EmbeddedMetadataReview.Unreadable
        } catch (_: LinkageError) {
            EmbeddedMetadataReview.Unreadable
        }
    }

    private fun stored(metadata: AudioMetadata, stored: StoredMetadataText?): Map<ReviewedMetadataField, StoredMetadataField> =
        ReviewedMetadataField.entries.associateWith { field ->
            val shown = shown(metadata, field)
            val found = stored?.get(field)
            // Where the file could not be followed, or readers see something that was not found in it, what they
            // show is known but not whether it is all there is. That is never taken for an empty field.
            found?.takeUnless { it.replaced.isEmpty() && shown.isNotEmpty() } ?: StoredMetadataField(
                shown.map { StoredMetadataValue(it, StoredValuePlace.TAG) } + found?.values.orEmpty(),
                StoredFieldProblem.NOT_ALL_READABLE
            )
        }

    /** What editors show for [field]. */
    private fun shown(metadata: AudioMetadata, field: ReviewedMetadataField): List<String> = when (field) {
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
