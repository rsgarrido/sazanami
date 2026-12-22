package io.github.rsgarrido.sazanami.data

import org.jaudiotagger.audio.flac.metadatablock.MetadataBlockDataPicture
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagField
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.id3.AbstractID3v2Frame
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.id3.ID3v22Tag
import org.jaudiotagger.tag.id3.Id3SupportingTag
import org.jaudiotagger.tag.id3.framebody.FrameBodyAPIC
import org.jaudiotagger.tag.id3.framebody.FrameBodyPIC
import org.jaudiotagger.tag.id3.valuepair.ImageFormats
import org.jaudiotagger.tag.mp4.Mp4FieldKey
import org.jaudiotagger.tag.mp4.Mp4Tag
import org.jaudiotagger.tag.mp4.field.Mp4TagCoverField
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag
import java.io.File
import java.security.MessageDigest

/** ID3v2 / FLAC / Vorbis picture types this code distinguishes (APIC and METADATA_BLOCK_PICTURE). */
internal object EmbeddedPictureTypes {
    const val OTHER = 0
    const val FRONT_COVER = 3
    const val BACK_COVER = 4
}

/**
 * One picture embedded in a tag, in the order the tag stores it.
 *
 * [pictureType] is null when the container records no picture type at all (MP4 `covr`, the
 * legacy Vorbis `COVERART` field). [data] is null for a linked (URL) picture, whose [linkedUrl]
 * is then set. [signature] identifies the picture's type, description and content, so a write
 * can prove that a picture it should not touch is still present unchanged.
 */
internal class EmbeddedPictureEntry(
    val pictureType: Int?,
    val mimeType: String,
    val description: String,
    val data: ByteArray?,
    val linkedUrl: String? = null,
    /** False for a picture frame that could not be read (e.g. encrypted): never selected. */
    val readable: Boolean = true
) {
    val sizeBytes: Int get() = data?.size ?: 0

    val isLinked: Boolean get() = data == null

    val contentSha256: String by lazy(LazyThreadSafetyMode.NONE) {
        sha256Hex(data ?: linkedUrl.orEmpty().toByteArray(Charsets.UTF_8))
    }

    /** Type, description and content. The MIME type is left out: tag writers may normalize it. */
    val signature: String
        get() = "${pictureType ?: "untyped"}|${if (isLinked) "link" else "data"}|$description|$contentSha256"

    override fun toString(): String =
        "EmbeddedPictureEntry(type=$pictureType, mime=$mimeType, bytes=$sizeBytes, linked=$isLinked)"
}

/**
 * Lists the pictures of a tag with their real picture types, per container, without changing it.
 * Each format is read from its own picture structure, so an MP4 cover is never reported with the
 * front-cover type that jaudiotagger's generic artwork list assigns to every image.
 */
internal object EmbeddedPictureInventory {
    /** The picture format of [tag], as far as picture handling is concerned. */
    fun formatOf(tag: Tag): EmbeddedPictureContainer = when (tag) {
        is FlacTag -> EmbeddedPictureContainer.FLAC
        is Mp4Tag -> EmbeddedPictureContainer.MP4
        is VorbisCommentTag -> EmbeddedPictureContainer.VORBIS
        is AbstractID3v2Tag -> EmbeddedPictureContainer.ID3V2
        is Id3SupportingTag -> EmbeddedPictureContainer.ID3V2
        else -> EmbeddedPictureContainer.OTHER
    }

    fun list(tag: Tag): List<EmbeddedPictureEntry> = when (tag) {
        is FlacTag -> tag.images.map(::fromFlacPicture)
        is Mp4Tag -> tag.get(Mp4FieldKey.ARTWORK).map(::fromMp4Field)
        is VorbisCommentTag -> fromArtworkList(tag)
        is AbstractID3v2Tag -> listId3(tag)
        is Id3SupportingTag -> tag.getID3Tag()?.let(::listId3).orEmpty()
        else -> fromArtworkList(tag)
    }

    /** The APIC (v2.3/v2.4) or PIC (v2.2) frame identifier of [tag]. */
    fun id3PictureFrameId(tag: AbstractID3v2Tag): String = if (tag is ID3v22Tag) "PIC" else "APIC"

    /** The picture frames of [tag], as stored; never the tag's own list. */
    fun id3PictureFrames(tag: AbstractID3v2Tag): List<TagField> =
        tag.getFields(id3PictureFrameId(tag)).toList()

    /** The entry for one ID3 picture frame, or null when its body is not a readable picture. */
    fun fromId3Frame(field: TagField): EmbeddedPictureEntry? {
        val body = (field as? AbstractID3v2Frame)?.body ?: return null
        return when (body) {
            is FrameBodyAPIC -> EmbeddedPictureEntry(
                pictureType = body.pictureType,
                mimeType = body.mimeType.orEmpty(),
                description = body.description.orEmpty(),
                data = if (body.isImageUrl) null else body.imageData ?: ByteArray(0),
                linkedUrl = if (body.isImageUrl) body.imageUrl else null
            )
            is FrameBodyPIC -> EmbeddedPictureEntry(
                pictureType = body.pictureType,
                // A three-letter image format instead of a MIME type; the body's own getMimeType() always throws.
                mimeType = ImageFormats.getMimeTypeForFormat(body.formatType).orEmpty(),
                description = body.description.orEmpty(),
                data = if (body.isImageUrl) null else body.imageData ?: ByteArray(0),
                linkedUrl = if (body.isImageUrl) body.imageUrl else null
            )
            else -> null
        }
    }

    fun fromFlacPicture(picture: MetadataBlockDataPicture): EmbeddedPictureEntry = EmbeddedPictureEntry(
        pictureType = picture.pictureType,
        mimeType = picture.mimeType.orEmpty(),
        description = picture.description.orEmpty(),
        data = if (picture.isImageUrl) null else picture.imageData ?: ByteArray(0),
        linkedUrl = if (picture.isImageUrl) picture.imageUrl else null
    )

    fun fromMp4Field(field: TagField): EmbeddedPictureEntry {
        val cover = field as? Mp4TagCoverField
        return EmbeddedPictureEntry(
            pictureType = null,
            mimeType = cover?.fieldType?.let { Mp4TagCoverField.getMimeTypeForImageType(it) }.orEmpty(),
            description = "",
            data = cover?.data ?: field.rawContent ?: ByteArray(0)
        )
    }

    private fun listId3(tag: AbstractID3v2Tag): List<EmbeddedPictureEntry> =
        id3PictureFrames(tag).map { field ->
            // A frame that cannot be read as a picture (e.g. encrypted) is still listed, with
            // content that cannot match any real picture, so a write never silently drops it.
            fromId3Frame(field) ?: EmbeddedPictureEntry(
                pictureType = null,
                mimeType = "",
                description = "unreadable:${field.id}",
                data = runCatching { field.rawContent }.getOrNull() ?: ByteArray(0),
                readable = false
            )
        }

    private fun fromArtworkList(tag: Tag): List<EmbeddedPictureEntry> =
        runCatching { tag.artworkList }.getOrNull().orEmpty().map { artwork ->
            EmbeddedPictureEntry(
                // Legacy untyped pictures (e.g. Vorbis COVERART) report -1.
                pictureType = artwork.pictureType.takeUnless { it < 0 },
                mimeType = artwork.mimeType.orEmpty(),
                description = artwork.description.orEmpty(),
                data = if (artwork.isLinked) null else artwork.binaryData ?: ByteArray(0),
                linkedUrl = if (artwork.isLinked) artwork.imageUrl else null
            )
        }
}

internal enum class EmbeddedPictureContainer { ID3V2, FLAC, MP4, VORBIS, OTHER }

/** How a selected picture was identified. */
internal enum class EmbeddedArtworkEvidence {
    /** Its picture type says front cover (3) or back cover (4). */
    TYPED,

    /**
     * There is no typed front cover: the first picture that is not explicitly a back cover, which
     * is what existing artwork resolution shows for ordinary and legacy untyped artwork.
     */
    FIRST_NON_BACK_PICTURE,

    /** MP4 records no picture types: by convention its first `covr` image is the front cover. */
    MP4_FIRST_COVER
}

/** Positions (in [EmbeddedPictureInventory.list] order) of the front and back cover, if any. */
internal data class EmbeddedArtworkSelection(
    val frontIndex: Int?,
    val frontEvidence: EmbeddedArtworkEvidence?,
    val backIndex: Int?,
    /** False when this format cannot reliably mark a back cover, so none is ever reported. */
    val backCoverSupported: Boolean
) {
    companion object {
        val NONE = EmbeddedArtworkSelection(null, null, null, backCoverSupported = false)
    }
}

/** Upper bound for one picture this code reads into an artwork result. */
internal const val MAX_EMBEDDED_PICTURE_BYTES: Int = 16 * 1024 * 1024

/** Pictures beyond this many are ignored when selecting artwork. */
internal const val MAX_EMBEDDED_PICTURES_CONSIDERED: Int = 32

/**
 * Chooses the front and back cover among [pictures]. Pure; see [EmbeddedArtworkEvidence].
 *
 * - MP3 (ID3v2) and FLAC: front is the first typed front cover, otherwise the first picture that
 *   is not explicitly a back cover; back is the first typed back cover.
 * - MP4: front is the first `covr` image; a back cover is never guessed.
 * - Other containers (Ogg, WAV/AIFF ID3 chunks): front as for MP3; back covers are not offered.
 *
 * An explicitly typed back cover is never chosen as the front cover. Linked, unreadable, empty
 * and oversized pictures are never chosen.
 */
internal fun selectEmbeddedArtwork(
    format: AudioMetadataFormat,
    pictures: List<EmbeddedPictureEntry>
): EmbeddedArtworkSelection {
    val considered = pictures.take(MAX_EMBEDDED_PICTURES_CONSIDERED)
    fun usable(entry: EmbeddedPictureEntry) =
        entry.readable && !entry.isLinked && entry.sizeBytes in 1..MAX_EMBEDDED_PICTURE_BYTES

    if (format == AudioMetadataFormat.MP4) {
        val first = considered.firstOrNull()?.takeIf(::usable)
        return EmbeddedArtworkSelection(
            frontIndex = first?.let { 0 },
            frontEvidence = first?.let { EmbeddedArtworkEvidence.MP4_FIRST_COVER },
            backIndex = null,
            backCoverSupported = false
        )
    }

    val typedFront = considered.indexOfFirst { usable(it) && it.pictureType == EmbeddedPictureTypes.FRONT_COVER }
    val (frontIndex, evidence) = if (typedFront >= 0) {
        typedFront to EmbeddedArtworkEvidence.TYPED
    } else {
        val fallback = considered.indexOfFirst { usable(it) && it.pictureType != EmbeddedPictureTypes.BACK_COVER }
        if (fallback >= 0) fallback to EmbeddedArtworkEvidence.FIRST_NON_BACK_PICTURE else null to null
    }
    val backSupported = format == AudioMetadataFormat.MP3 || format == AudioMetadataFormat.FLAC
    val backIndex = if (backSupported) {
        considered.indexOfFirst { usable(it) && it.pictureType == EmbeddedPictureTypes.BACK_COVER }.takeIf { it >= 0 }
    } else {
        null
    }
    return EmbeddedArtworkSelection(frontIndex, evidence, backIndex, backSupported)
}

internal enum class EmbeddedArtworkSide { FRONT, BACK }

/** A selected embedded cover image, copied out of the tag. */
internal class EmbeddedArtworkImage(
    val side: EmbeddedArtworkSide,
    val evidence: EmbeddedArtworkEvidence,
    val pictureType: Int?,
    val mimeType: String,
    val description: String,
    val bytes: ByteArray
) {
    val sha256: String by lazy(LazyThreadSafetyMode.NONE) { sha256Hex(bytes) }

    override fun toString(): String =
        "EmbeddedArtworkImage($side, $evidence, type=$pictureType, mime=$mimeType, bytes=${bytes.size})"
}

/** The front and back covers embedded in one file. */
internal data class TypedEmbeddedArtwork(
    val format: AudioMetadataFormat,
    val front: EmbeddedArtworkImage?,
    val back: EmbeddedArtworkImage?,
    val backCoverSupported: Boolean,
    val pictureCount: Int
)

/**
 * Read-only: identifies the front and back cover embedded in an audio file. It never writes.
 * Production artwork resolution uses it through [EmbeddedArtworkResolver]: the front cover for
 * library artwork (so a typed back cover is never shown as the front) and the back cover for
 * album artwork viewers.
 *
 * [read] accepts an explicit extension so read-only `/proc/self/fd` paths work, as in
 * [EmbeddedArtworkResolver]. Returns null when the file cannot be read.
 */
internal class TypedEmbeddedArtworkReader {
    fun read(file: File, extension: String = file.extension): TypedEmbeddedArtwork? = try {
        val format = extension.toAudioMetadataFormat()
        val tag = if (extension.isBlank()) MetadataTagIO.readTag(file) else MetadataTagIO.readTag(file, extension)
        if (tag == null) {
            TypedEmbeddedArtwork(format, null, null, backSupportedFor(format), 0)
        } else {
            fromTag(format, tag)
        }
    } catch (_: Exception) {
        null
    } catch (_: LinkageError) {
        null
    }

    internal fun fromTag(format: AudioMetadataFormat, tag: Tag): TypedEmbeddedArtwork {
        val pictures = EmbeddedPictureInventory.list(tag)
        val selection = selectEmbeddedArtwork(format, pictures)
        fun image(index: Int?, side: EmbeddedArtworkSide, evidence: EmbeddedArtworkEvidence?): EmbeddedArtworkImage? {
            val entry = index?.let(pictures::getOrNull) ?: return null
            val bytes = entry.data ?: return null
            return EmbeddedArtworkImage(
                side = side,
                evidence = evidence ?: EmbeddedArtworkEvidence.TYPED,
                pictureType = entry.pictureType,
                mimeType = entry.mimeType.ifBlank { mimeTypeFor(bytes) },
                description = entry.description,
                bytes = bytes.copyOf()
            )
        }
        return TypedEmbeddedArtwork(
            format = format,
            front = image(selection.frontIndex, EmbeddedArtworkSide.FRONT, selection.frontEvidence),
            back = image(selection.backIndex, EmbeddedArtworkSide.BACK, EmbeddedArtworkEvidence.TYPED),
            backCoverSupported = selection.backCoverSupported,
            pictureCount = pictures.size
        )
    }

    private fun backSupportedFor(format: AudioMetadataFormat) =
        format == AudioMetadataFormat.MP3 || format == AudioMetadataFormat.FLAC

    private fun mimeTypeFor(bytes: ByteArray): String = when (embeddedArtworkExtension(bytes)) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> "image/jpeg"
    }
}

internal fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
