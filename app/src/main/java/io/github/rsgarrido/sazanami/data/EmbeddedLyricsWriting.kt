package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.lyrics.EmbeddedLyricsRepresentation
import java.security.MessageDigest
import java.util.Locale
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.audio.mp3.MP3File
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagField
import org.jaudiotagger.tag.TagTextField
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.id3.AbstractID3v2Frame
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.id3.ID3v1Tag
import org.jaudiotagger.tag.id3.ID3v22Tag
import org.jaudiotagger.tag.id3.ID3v23Frame
import org.jaudiotagger.tag.id3.ID3v23Tag
import org.jaudiotagger.tag.id3.ID3v24Frame
import org.jaudiotagger.tag.id3.ID3v24Tag
import org.jaudiotagger.tag.id3.framebody.FrameBodyUSLT
import org.jaudiotagger.tag.id3.valuepair.TextEncoding
import org.jaudiotagger.tag.mp4.Mp4Tag
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentTagField
import org.jaudiotagger.tag.wav.WavTag

/**
 * Containers lyrics can be written into. Each one is supported on its own evidence: its tag
 * representation, the existing writer ([MetadataTagIO]) and a structural check of what must stay
 * intact ([AudioContainerLayout]). Formats the tag editor writes are not supported here merely
 * because a generic lyrics field exists:
 *
 * - Ogg: the writer may repaginate every page after the comment header, and `.ogg` also holds
 *   Opus or FLAC streams it cannot write; there is no packet-level check of the audio yet.
 * - WAV: lyrics live only in an ID3 chunk, and the shared save option also rewrites (or creates)
 *   the RIFF INFO chunk, so the change would not be lyrics-only.
 * - AIFF: lyrics live in an ID3 chunk the writer may relocate; there is no chunk-level check yet.
 * - M4B/M4P: audiobook and protected media are left alone.
 */
internal enum class EmbeddedLyricsFileFormat(
    val extensions: Set<String>,
    val representation: EmbeddedLyricsRepresentation
) {
    MP3(setOf("mp3"), EmbeddedLyricsRepresentation.ID3_USLT),
    FLAC(setOf("flac"), EmbeddedLyricsRepresentation.VORBIS_COMMENT),
    MP4(setOf("m4a", "mp4"), EmbeddedLyricsRepresentation.MP4_ATOM);

    companion object {
        fun forExtension(extension: String): EmbeddedLyricsFileFormat? {
            val normalized = extension.lowercase(Locale.ROOT)
            return entries.firstOrNull { normalized in it.extensions }
        }
    }
}

/** Why lyrics were not written. Unless stated otherwise, the original file was not modified. */
enum class EmbeddedLyricsWriteProblem {
    /** The container, tag version or extension is not supported for lyrics writing. */
    UNSUPPORTED_FORMAT,
    /** Tags are damaged, truncated or not what the extension names. */
    UNREADABLE_METADATA,
    /**
     * An embedded picture, or a part of the tag that could hold one, cannot be read, so writing the
     * tag could lose it ([EmbeddedPictureSafeguard]).
     */
    UNREADABLE_PICTURE,
    /** Lyrics are stored in a form that cannot be updated consistently (for example ID3 SYLT). */
    UNSUPPORTED_EXISTING_LYRICS,
    /** More than one embedded lyrics field could be the one to replace. */
    AMBIGUOUS_EXISTING_LYRICS,
    FILE_UNAVAILABLE,
    PERMISSION_DENIED,
    /** The file or its lyrics changed after the confirmed revision. */
    FILE_CHANGED,
    /** The file is loaded in the player, which may be reading it. */
    PLAYBACK_CONFLICT,
    /** An earlier write to this file was interrupted and is not resolved yet; see [EmbeddedLyricsRecovery]. */
    RECOVERY_PENDING,
    /** Another metadata write to the same file is in progress. */
    WRITE_IN_PROGRESS,
    /** Stopped before the original file was modified. */
    CANCELLED,
    WRITE_FAILED,
    /** The edited copy did not verify, so it was never written to the original. */
    VERIFICATION_FAILED
}

/**
 * The single embedded field that receives the lyrics, chosen by a narrow policy:
 *
 * - No lyrics field: one is created ([replacesExisting] false).
 * - Exactly one: it is replaced in place, keeping its identifiers (ID3 language and description,
 *   Vorbis key).
 * - Several (ID3 only): the one language-neutral, undescribed frame Sazanami reads as the file's
 *   default lyrics is replaced and every other frame kept; otherwise the write is refused.
 */
internal sealed class EmbeddedLyricsField {
    abstract val replacesExisting: Boolean

    data class Id3Uslt(val language: String, val description: String, override val replacesExisting: Boolean) : EmbeddedLyricsField()
    data class VorbisComment(val key: String, override val replacesExisting: Boolean) : EmbeddedLyricsField()
    data class Mp4Lyrics(override val replacesExisting: Boolean) : EmbeddedLyricsField()
}

internal sealed class EmbeddedLyricsFieldPlan {
    class Ready(val field: EmbeddedLyricsField, val existingText: String?) : EmbeddedLyricsFieldPlan()
    class Rejected(val problem: EmbeddedLyricsWriteProblem) : EmbeddedLyricsFieldPlan()
}

internal object EmbeddedLyricsFields {
    /** ISO 639-2 has no "unknown" code; ID3v2.4 recommends XXX for an unknown language. */
    const val UNKNOWN_LANGUAGE = "XXX"
    const val VORBIS_LYRICS = "LYRICS"
    const val VORBIS_UNSYNCED_LYRICS = "UNSYNCEDLYRICS"
    private val neutralLanguages = setOf("", "und", "xxx")

    /**
     * Chooses where [tag] (as read from a file of [format]) receives lyrics. [synchronized] is the
     * document's kind: synchronized text never goes into a field named for unsynchronized lyrics.
     */
    fun plan(tag: Tag?, format: EmbeddedLyricsFileFormat, synchronized: Boolean): EmbeddedLyricsFieldPlan = when (format) {
        EmbeddedLyricsFileFormat.MP3 -> id3(tag)
        EmbeddedLyricsFileFormat.FLAC -> vorbis(tag, synchronized)
        EmbeddedLyricsFileFormat.MP4 -> mp4(tag)
    }

    private fun id3(tag: Tag?): EmbeddedLyricsFieldPlan {
        if (tag == null || tag is ID3v1Tag) return ready(EmbeddedLyricsField.Id3Uslt(UNKNOWN_LANGUAGE, "", false), null)
        // Version 2.2 uses three-letter frames the writer would not keep as written.
        if (tag is ID3v22Tag || (tag !is ID3v23Tag && tag !is ID3v24Tag)) return rejected(EmbeddedLyricsWriteProblem.UNSUPPORTED_FORMAT)
        tag as AbstractID3v2Tag
        // Timed SYLT lyrics cannot be updated, and leaving them would contradict the new text.
        if (tag.getFields("SYLT").isNotEmpty()) return rejected(EmbeddedLyricsWriteProblem.UNSUPPORTED_EXISTING_LYRICS)
        val bodies = tag.getFields(FieldKey.LYRICS).map { field ->
            ((field as? AbstractID3v2Frame)?.body as? FrameBodyUSLT)
                ?: return rejected(EmbeddedLyricsWriteProblem.UNREADABLE_METADATA)
        }
        val target = when (bodies.size) {
            0 -> return ready(EmbeddedLyricsField.Id3Uslt(UNKNOWN_LANGUAGE, "", false), null)
            1 -> bodies.single()
            else -> bodies.filter { body ->
                body.language.orEmpty().trim().lowercase(Locale.ROOT) in neutralLanguages && body.description.isNullOrBlank()
            }.singleOrNull() ?: return rejected(EmbeddedLyricsWriteProblem.AMBIGUOUS_EXISTING_LYRICS)
        }
        val language = target.language.orEmpty()
        val description = target.description.orEmpty()
        // The target must be the only frame with its identifiers, so it can be found again.
        if (bodies.count { it.language.orEmpty() == language && it.description.orEmpty() == description } != 1) {
            return rejected(EmbeddedLyricsWriteProblem.AMBIGUOUS_EXISTING_LYRICS)
        }
        return ready(EmbeddedLyricsField.Id3Uslt(language, description, true), target.lyric.orEmpty())
    }

    private fun vorbis(tag: Tag?, synchronized: Boolean): EmbeddedLyricsFieldPlan {
        val comments = (tag as? FlacTag)?.vorbisCommentTag ?: return rejected(EmbeddedLyricsWriteProblem.UNREADABLE_METADATA)
        val fields = listOf(VORBIS_LYRICS, VORBIS_UNSYNCED_LYRICS).flatMap { key ->
            comments.getFields(key).map { field ->
                key to ((field as? TagTextField) ?: return rejected(EmbeddedLyricsWriteProblem.UNREADABLE_METADATA))
            }
        }
        return when (fields.size) {
            0 -> ready(EmbeddedLyricsField.VorbisComment(VORBIS_LYRICS, false), null)
            1 -> {
                val (key, field) = fields.single()
                if (key == VORBIS_UNSYNCED_LYRICS && synchronized) {
                    rejected(EmbeddedLyricsWriteProblem.UNSUPPORTED_EXISTING_LYRICS)
                } else {
                    ready(EmbeddedLyricsField.VorbisComment(key, true), field.content.orEmpty())
                }
            }
            else -> rejected(EmbeddedLyricsWriteProblem.AMBIGUOUS_EXISTING_LYRICS)
        }
    }

    private fun mp4(tag: Tag?): EmbeddedLyricsFieldPlan {
        val mp4 = tag as? Mp4Tag ?: return rejected(EmbeddedLyricsWriteProblem.UNREADABLE_METADATA)
        val fields = mp4.getFields(FieldKey.LYRICS).map { field ->
            (field as? TagTextField) ?: return rejected(EmbeddedLyricsWriteProblem.UNREADABLE_METADATA)
        }
        return when (fields.size) {
            0 -> ready(EmbeddedLyricsField.Mp4Lyrics(false), null)
            1 -> ready(EmbeddedLyricsField.Mp4Lyrics(true), fields.single().content.orEmpty())
            else -> rejected(EmbeddedLyricsWriteProblem.AMBIGUOUS_EXISTING_LYRICS)
        }
    }

    /**
     * Applies the lyrics-only change to a tag opened for writing: the chosen field's text is set
     * (ID3 frames get a Unicode encoding: UTF-8 in v2.4, UTF-16 in v2.3) or the field is created.
     * Nothing else in the tag is touched. Fails if the tag no longer matches the plan.
     */
    fun apply(tag: Tag, field: EmbeddedLyricsField, text: String) {
        when (field) {
            is EmbeddedLyricsField.Id3Uslt -> {
                val id3 = tag as AbstractID3v2Tag
                val encoding = if (id3 is ID3v24Tag) TextEncoding.UTF_8 else TextEncoding.UTF_16
                if (field.replacesExisting) {
                    val body = id3.getFields(FieldKey.LYRICS)
                        .mapNotNull { (it as? AbstractID3v2Frame)?.body as? FrameBodyUSLT }
                        .single { it.language.orEmpty() == field.language && it.description.orEmpty() == field.description }
                    body.textEncoding = encoding
                    body.lyric = text
                } else {
                    check(id3.getFields(FieldKey.LYRICS).isEmpty()) { "Lyrics appeared after planning" }
                    val frame = when (id3) {
                        is ID3v24Tag -> ID3v24Frame("USLT")
                        is ID3v23Tag -> ID3v23Frame("USLT")
                        else -> error("Unsupported ID3 version")
                    }
                    frame.body = FrameBodyUSLT(encoding, field.language, field.description, text)
                    id3.setField(frame)
                }
            }
            is EmbeddedLyricsField.VorbisComment -> {
                val comments = checkNotNull((tag as FlacTag).vorbisCommentTag)
                val existing = listOf(VORBIS_LYRICS, VORBIS_UNSYNCED_LYRICS).sumOf { comments.getFields(it).size }
                check(existing == if (field.replacesExisting) 1 else 0) { "Lyrics changed after planning" }
                // Replaces the one field with this key in place; a new key is appended.
                comments.setField(VorbisCommentTagField(field.key, text))
            }
            is EmbeddedLyricsField.Mp4Lyrics -> {
                val mp4 = tag as Mp4Tag
                check(mp4.getFields(FieldKey.LYRICS).size == if (field.replacesExisting) 1 else 0) { "Lyrics changed after planning" }
                mp4.setField(FieldKey.LYRICS, text)
            }
        }
    }

    /** Whether [tagField] is the field [field] designates. */
    fun matches(tagField: TagField, field: EmbeddedLyricsField): Boolean = when (field) {
        is EmbeddedLyricsField.Id3Uslt -> ((tagField as? AbstractID3v2Frame)?.body as? FrameBodyUSLT)?.let { body ->
            body.language.orEmpty() == field.language && body.description.orEmpty() == field.description
        } ?: false
        is EmbeddedLyricsField.VorbisComment -> tagField.id.equals(field.key, ignoreCase = true)
        is EmbeddedLyricsField.Mp4Lyrics -> tagField.id == MP4_LYRICS_ATOM
    }

    /** The text of the field [field] designates, if exactly one such field exists. */
    fun textOf(tag: Tag?, field: EmbeddedLyricsField): String? {
        val fields = when (field) {
            is EmbeddedLyricsField.VorbisComment -> (tag as? FlacTag)?.vorbisCommentTag?.getFields(field.key).orEmpty()
            else -> tag?.getFields(FieldKey.LYRICS).orEmpty()
        }.filter { matches(it, field) }
        val single = fields.singleOrNull() ?: return null
        return when (field) {
            is EmbeddedLyricsField.Id3Uslt -> ((single as AbstractID3v2Frame).body as FrameBodyUSLT).lyric
            else -> (single as? TagTextField)?.content
        }
    }

    /**
     * Every metadata item of [tag] except the designated lyrics field, as comparable entries:
     * raw field bytes (frames, comments, atoms, other lyrics fields), artwork digests, the Vorbis
     * vendor string, and for MP3 the ID3v1 fields (the only entries for an MP3 that has just an
     * ID3v1 tag; an ID3v2 tag created by the write then contributes any frame besides the
     * lyrics, so it must hold nothing else). Equal fingerprints before and after a write
     * mean nothing but the lyrics field changed. Order is not significant.
     */
    fun fingerprint(file: java.io.File, format: EmbeddedLyricsFileFormat, excluding: EmbeddedLyricsField): List<String> =
        metadataFingerprint(file, format, pictures = true) { { field -> matches(field, excluding) } }

    /**
     * [fingerprint] with the excluded fields chosen per tag by [exclusion] (given the tag read
     * from [file]), and with embedded pictures left out unless [pictures]: an artwork edit verifies
     * the pictures separately, in order, and excludes their fields ([EmbeddedPictureInventory]).
     */
    internal fun metadataFingerprint(
        file: java.io.File,
        format: EmbeddedLyricsFileFormat,
        pictures: Boolean,
        exclusion: (Tag) -> (TagField) -> Boolean
    ): List<String> = metadataFingerprint(file, format.container, pictures, exclusion)

    /**
     * [metadataFingerprint] for any container [AudioContainerLayout] checks. For WAV only the ID3
     * chunk's fields are listed (none when the file has no ID3 chunk), whichever tag the reader
     * makes active; its INFO list is compared separately ([AudioContainerLayout.wavInfoItems]).
     */
    internal fun metadataFingerprint(
        file: java.io.File,
        kind: AudioContainerKind,
        pictures: Boolean,
        exclusion: (Tag) -> (TagField) -> Boolean
    ): List<String> {
        val extension = file.extension.ifBlank { kind.extensions.first() }
        val tag = MetadataTagIO.readTag(file, extension)
        val excluded: (TagField) -> Boolean = if (tag != null) exclusion(tag) else { _ -> false }
        val entries = mutableListOf<String>()
        fun add(label: String, bytes: ByteArray) { entries += label + ":" + digest(bytes) }
        when (tag) {
            is FlacTag -> {
                val comments = tag.vorbisCommentTag
                if (comments != null) {
                    entries += "vendor:" + comments.vendor.orEmpty()
                    comments.fields.forEach { field -> if (!excluded(field)) add("vorbis:" + field.id.uppercase(Locale.ROOT), field.rawContent) }
                }
                if (pictures) tag.images.forEach { picture -> add("picture", picture.rawContent) }
            }
            null -> Unit
            // ID3v1 has no generic field list (jaudiotagger refuses to enumerate it); its fields
            // are compared one by one below, so an MP3 with only a v1 tag is still fully covered.
            is ID3v1Tag -> check(kind == AudioContainerKind.MP3) { "ID3v1 tag outside an MP3 file" }
            is WavTag -> if (tag.isExistingId3Tag) {
                tag.getID3Tag()?.fields?.forEach { field -> if (!excluded(field)) add("field:" + field.id, raw(field)) }
            }
            else -> tag.fields.forEach { field ->
                if (!excluded(field)) add("field:" + field.id, raw(field))
            }
        }
        if (pictures) {
            tag?.artworkList.orEmpty().forEach { artwork ->
                entries += "artwork:" + artwork.pictureType + ":" + artwork.mimeType.orEmpty() + ":" +
                    artwork.description.orEmpty() + ":" + digest(artwork.binaryData ?: ByteArray(0))
            }
        }
        if (kind == AudioContainerKind.MP3) {
            val version1 = (AudioFileIO.readAs(file, extension) as? MP3File)?.iD3v1Tag
            if (version1 != null) {
                listOf(FieldKey.TITLE, FieldKey.ARTIST, FieldKey.ALBUM, FieldKey.YEAR, FieldKey.COMMENT, FieldKey.GENRE, FieldKey.TRACK)
                    .forEach { key -> entries += "id3v1:" + key.name + ":" + version1.getFirst(key) }
            }
        }
        return entries.sorted()
    }

    private fun raw(field: TagField): ByteArray = try {
        field.rawContent ?: field.toString().toByteArray(Charsets.UTF_8)
    } catch (_: Exception) {
        field.toString().toByteArray(Charsets.UTF_8)
    }

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun ready(field: EmbeddedLyricsField, existing: String?) = EmbeddedLyricsFieldPlan.Ready(field, existing)

    private fun rejected(problem: EmbeddedLyricsWriteProblem) = EmbeddedLyricsFieldPlan.Rejected(problem)

    private const val MP4_LYRICS_ATOM = "\u00a9lyr"
}
