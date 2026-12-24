package io.github.rsgarrido.sazanami.data

import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.wav.WavTag
import java.io.File

/** Reads embedded tags without applying MediaStore or filename fallbacks. */
class EmbeddedMetadataReader {
    fun read(file: File): EmbeddedMetadataReadResult = interpret(MetadataTagIO.readTag(file), file)

    /** What [tag], as read from [file], holds. */
    internal fun interpret(tag: Tag?, file: File): EmbeddedMetadataReadResult {
        val extension = file.extension.lowercase()

        if (tag is WavTag) {
            return readWavMetadata(tag)
        }

        return EmbeddedMetadataReadResult(
            metadata = tag?.toAudioMetadata() ?: AudioMetadata(),
            format = extension.toAudioMetadataFormat()
        )
    }

    fun readOrNull(file: File): EmbeddedMetadataReadResult? = try {
        read(file)
    } catch (_: Exception) {
        null
    } catch (_: LinkageError) {
        null
    }
}

/**
 * WAV precedence is ID3 first, then RIFF INFO for fields absent from ID3.
 *
 * This is deliberately a read merge only. Merely scanning a file never rewrites or synchronizes
 * conflicting representations.
 */
internal fun readWavMetadata(tag: WavTag): EmbeddedMetadataReadResult {
    val representations = buildSet {
        if (tag.isExistingInfoTag()) add(WavMetadataRepresentation.RIFF_INFO)
        if (tag.isExistingId3Tag()) add(WavMetadataRepresentation.ID3)
    }
    val id3Metadata = if (tag.isExistingId3Tag()) {
        tag.getID3Tag().toAudioMetadata()
    } else {
        AudioMetadata()
    }
    val infoMetadata = if (tag.isExistingInfoTag()) {
        tag.getInfoTag().toAudioMetadata()
    } else {
        AudioMetadata()
    }

    return EmbeddedMetadataReadResult(
        metadata = id3Metadata.mergeMissingFrom(infoMetadata),
        format = AudioMetadataFormat.WAV,
        wavRepresentations = representations
    )
}

internal fun Tag.toAudioMetadata(): AudioMetadata = toTextMetadata().copy(
    artwork = artworkList.mapNotNull { artwork ->
        val bytes = artwork.binaryData ?: return@mapNotNull null
        if (bytes.isEmpty()) return@mapNotNull null
        AudioMetadataArtwork(
            binaryData = bytes,
            mimeType = artwork.mimeType.orEmpty(),
            description = artwork.description.orEmpty(),
            pictureType = artwork.pictureType
        )
    }
)

/** [toAudioMetadata] without decoding the embedded pictures. */
internal fun Tag.toTextMetadata(): AudioMetadata = AudioMetadata(
    title = firstOrNull(FieldKey.TITLE),
    artists = allNonBlank(FieldKey.ARTIST),
    album = firstOrNull(FieldKey.ALBUM),
    albumArtists = allNonBlank(FieldKey.ALBUM_ARTIST).ifEmpty { otherNameValues(FieldKey.ALBUM_ARTIST) },
    trackNumber = partOfSetOrNull(FieldKey.TRACK),
    trackTotal = firstOrNull(FieldKey.TRACK_TOTAL),
    discNumber = partOfSetOrNull(FieldKey.DISC_NO),
    discTotal = firstOrNull(FieldKey.DISC_TOTAL),
    date = firstOrNull(FieldKey.YEAR) ?: otherNameValues(FieldKey.YEAR).firstOrNull(),
    genres = allNonBlank(FieldKey.GENRE),
    composers = allNonBlank(FieldKey.COMPOSER),
    comment = commentOrNull(),
    publisher = firstOrNull(FieldKey.RECORD_LABEL),
    copyright = firstOrNull(FieldKey.COPYRIGHT),
    bpm = firstOrNull(FieldKey.BPM)
)

/** ID3v2 keeps applications' values beside the comment; only the comment itself is shown. */
private fun Tag.commentOrNull(): String? {
    val id3 = id3v2TagOrNull() ?: return firstOrNull(FieldKey.COMMENT)
    return try {
        Id3Comments.textOf(id3).firstNotNullOfOrNull(String::cleanMetadataValue)
    } catch (_: Exception) {
        null
    }
}

/**
 * A track or disc number, or a total. ID3v2 cannot store a total alone: the number beside it is
 * then zero ([Id3TagEdit]), and there is none to show.
 */
internal fun Tag.partOfSetOrNull(fieldKey: FieldKey): String? {
    val value = firstOrNull(fieldKey)
    val totalKey = when (fieldKey) {
        FieldKey.TRACK -> FieldKey.TRACK_TOTAL
        FieldKey.DISC_NO -> FieldKey.DISC_TOTAL
        else -> return value
    }
    return value?.takeUnless { id3v2TagOrNull() != null && it.toIntOrNull() == 0 && firstOrNull(totalKey) != null }
}

/** What Vorbis comments hold for [fieldKey] under the other name some applications use ([VorbisFields]). */
private fun Tag.otherNameValues(fieldKey: FieldKey): List<String> =
    VorbisFields.alternativeValues(this, fieldKey).mapNotNull(String::cleanMetadataValue)

private fun Tag.firstOrNull(fieldKey: FieldKey): String? = try {
    getFirst(fieldKey).cleanMetadataValue()
} catch (_: Exception) {
    null
}

private fun Tag.allNonBlank(fieldKey: FieldKey): List<String> = try {
    getAll(fieldKey).mapNotNull(String::cleanMetadataValue)
} catch (_: Exception) {
    firstOrNull(fieldKey)?.let(::listOf).orEmpty()
}

private fun String.cleanMetadataValue(): String? =
    trim().trimEnd('\u0000').trim().takeIf { it.isNotEmpty() }

internal fun String.toAudioMetadataFormat(): AudioMetadataFormat = when (lowercase()) {
    "mp3" -> AudioMetadataFormat.MP3
    "flac" -> AudioMetadataFormat.FLAC
    "m4a", "mp4", "m4b", "m4p" -> AudioMetadataFormat.MP4
    "ogg", "oga" -> AudioMetadataFormat.OGG
    "wav" -> AudioMetadataFormat.WAV
    "aif", "aifc", "aiff" -> AudioMetadataFormat.AIFF
    else -> AudioMetadataFormat.UNKNOWN
}
