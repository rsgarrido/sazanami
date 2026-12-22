package io.github.rsgarrido.sazanami.data

import java.io.File
import org.jaudiotagger.audio.flac.metadatablock.MetadataBlockDataPicture
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagField
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.images.ArtworkFactory

/** Where a new back cover goes (by [EmbeddedPictureInventory.list] index), or why there can be none. */
internal sealed interface BackArtworkPlan {
    /** The picture at [front] stays the front cover, directly followed by the new back cover, which replaces [replaced]. */
    data class Place(val front: Int, val replaced: Set<Int>) : BackArtworkPlan
    data class Refuse(val reason: FrontArtworkRefusal) : BackArtworkPlan
}

/**
 * Decides whether [pictures] can take an explicitly typed back cover, and what it replaces. Pure.
 *
 * Only containers that record picture types (ID3v2, FLAC) can. The file must already have exactly
 * one picture that is its front cover, by the rule a front cover change follows
 * ([planFrontArtworkRemoval]): the one typed front cover (3), or without any the one untyped
 * picture. It must be usable, and the one shown as the front cover ([selectEmbeddedArtwork]).
 * Otherwise a player could show the new back cover, or something else, as the front.
 *
 * Only pictures typed back cover (4) are replaced: no untyped, second or other picture is ever
 * taken for one.
 */
internal fun planBackArtwork(
    container: EmbeddedPictureContainer,
    pictures: List<EmbeddedPictureEntry>
): BackArtworkPlan {
    if (pictures.isEmpty()) return BackArtworkPlan.Refuse(FrontArtworkRefusal.NO_FRONT_COVER)
    val format = when (container) {
        EmbeddedPictureContainer.ID3V2 -> AudioMetadataFormat.MP3
        EmbeddedPictureContainer.FLAC -> AudioMetadataFormat.FLAC
        else -> return BackArtworkPlan.Refuse(FrontArtworkRefusal.SELECTIVE_EDIT_UNSUPPORTED)
    }
    if (pictures.any { !it.readable }) return BackArtworkPlan.Refuse(FrontArtworkRefusal.UNREADABLE_PICTURE)

    val typedFronts = pictures.indices.filter { pictures[it].pictureType == EmbeddedPictureTypes.FRONT_COVER }
    val fronts = typedFronts.ifEmpty {
        pictures.indices.filter { index ->
            val type = pictures[index].pictureType
            (type == null || type == EmbeddedPictureTypes.OTHER) && !pictures[index].isLinked
        }
    }
    if (fronts.isEmpty()) return BackArtworkPlan.Refuse(FrontArtworkRefusal.NO_FRONT_COVER)
    if (fronts.size > 1) return BackArtworkPlan.Refuse(FrontArtworkRefusal.AMBIGUOUS_FRONT_COVER)
    val front = fronts.single()
    if (pictures[front].isLinked || pictures[front].sizeBytes !in 1..MAX_EMBEDDED_PICTURE_BYTES) {
        return BackArtworkPlan.Refuse(FrontArtworkRefusal.NO_FRONT_COVER)
    }
    if (selectEmbeddedArtwork(format, pictures).frontIndex != front) {
        return BackArtworkPlan.Refuse(FrontArtworkRefusal.AMBIGUOUS_FRONT_COVER)
    }
    return BackArtworkPlan.Place(
        front = front,
        replaced = pictures.indices.filterTo(LinkedHashSet()) { pictures[it].pictureType == EmbeddedPictureTypes.BACK_COVER }
    )
}

/** Every picture the file must contain after the write, in order: checked by [EmbeddedBackArtworkEditor.verify]. */
internal data class BackArtworkExpectation(
    /** Signatures of the kept pictures up to the front cover, which is the last of them. */
    val throughFront: List<String>,
    /** The SHA-256 of the new back cover, which follows the front cover. */
    val newBackSha256: String,
    /** Signatures of the kept pictures after it. */
    val afterBack: List<String>
)

internal sealed interface BackArtworkEditResult {
    /** The tag was changed in memory; write it, then verify with [expectation]. */
    data class Applied(val expectation: BackArtworkExpectation) : BackArtworkEditResult

    /** Nothing was changed. */
    data class Refused(val reason: FrontArtworkRefusal) : BackArtworkEditResult
}

/**
 * Adds or replaces only the explicitly typed back cover of an MP3 or FLAC file's tag, keeping the
 * front cover and every other picture (type, description and content) in their order. The back
 * cover is placed right after the front cover, so it is never the picture a reader that ignores
 * types finds before it.
 *
 * Like [EmbeddedFrontArtworkEditor] it changes the tag in memory only: the caller writes the file
 * (under its write lock and recovery checks) and then calls [verify]. A refused change leaves the
 * tag untouched.
 */
internal object EmbeddedBackArtworkEditor {
    /** Other than any front cover's: ID3v2.3 allows one picture per description. */
    private const val DESCRIPTION = "Back cover"
    private const val FLAC_COLOUR_DEPTH = 24
    private const val FLAC_INDEXED_COLOUR_COUNT = 0

    /**
     * What a back cover would replace in [file], or why it can have none. Reads the file only.
     * Throws [AudioContainerMismatchException] when it is not the container its extension names.
     */
    fun plan(file: File): BackArtworkPlan {
        val kind = AudioContainerKind.forExtension(file.extension)
            ?.takeIf { ArtworkMetadataFileWriter.supportsBackCover(file.extension) }
            ?: return BackArtworkPlan.Refuse(FrontArtworkRefusal.SELECTIVE_EDIT_UNSUPPORTED)
        val layout = AudioContainerLayout.read(file, kind)
        val tag = MetadataTagIO.readTag(file) ?: return BackArtworkPlan.Refuse(FrontArtworkRefusal.NO_FRONT_COVER)
        return plan(tag, layout)
    }

    private fun plan(tag: Tag, layout: AudioContainerLayout): BackArtworkPlan {
        // The tag reader skips a picture block or a frame it cannot read, and may stop at the
        // latter: writing the tag would drop what was skipped, which could be a picture.
        val skipped = when (tag) {
            is FlacTag -> tag.images.size != layout.pictureBlocks
            is AbstractID3v2Tag -> tag.getInvalidFrames() > 0
            else -> false
        }
        if (skipped) return BackArtworkPlan.Refuse(FrontArtworkRefusal.UNREADABLE_PICTURE)
        return planBackArtwork(EmbeddedPictureInventory.formatOf(tag), EmbeddedPictureInventory.list(tag))
    }

    /** Changes [tag], just read from [file], in memory. */
    fun apply(tag: Tag, file: File, artwork: FrontArtworkImageData): BackArtworkEditResult {
        val kind = when (tag) {
            is FlacTag -> AudioContainerKind.FLAC
            is AbstractID3v2Tag -> AudioContainerKind.MP3
            // Such as a file with only an ID3v1 tag, which holds no pictures.
            else -> return BackArtworkEditResult.Refused(
                if (EmbeddedPictureInventory.list(tag).isEmpty()) FrontArtworkRefusal.NO_FRONT_COVER
                else FrontArtworkRefusal.SELECTIVE_EDIT_UNSUPPORTED
            )
        }
        val place = when (val plan = plan(tag, AudioContainerLayout.read(file, kind))) {
            is BackArtworkPlan.Refuse -> return BackArtworkEditResult.Refused(plan.reason)
            is BackArtworkPlan.Place -> plan
        }
        val entries = EmbeddedPictureInventory.list(tag)
        when (tag) {
            is FlacTag -> placeInFlac(tag, place, artwork)
            is AbstractID3v2Tag -> placeInId3(tag, place, artwork)
        }
        fun kept(indices: IntRange) = indices.filter { it !in place.replaced }.map { entries[it].signature }
        return BackArtworkEditResult.Applied(
            BackArtworkExpectation(
                throughFront = kept(0..place.front),
                newBackSha256 = artwork.sha256,
                afterBack = kept(place.front + 1..entries.lastIndex)
            )
        )
    }

    private fun placeInId3(tag: AbstractID3v2Tag, place: BackArtworkPlan.Place, artwork: FrontArtworkImageData) {
        val back: TagField = tag.createField(
            ArtworkFactory.getNew().apply {
                binaryData = artwork.bytes
                mimeType = artwork.mimeType
                description = DESCRIPTION
                pictureType = EmbeddedPictureTypes.BACK_COVER
            }
        )
        val updated = placed(EmbeddedPictureInventory.id3PictureFrames(tag), place, back)
        tag.setFrame(EmbeddedPictureInventory.id3PictureFrameId(tag), updated)
    }

    private fun placeInFlac(tag: FlacTag, place: BackArtworkPlan.Place, artwork: FrontArtworkImageData) {
        val back = tag.createArtworkField(
            artwork.bytes,
            EmbeddedPictureTypes.BACK_COVER,
            artwork.mimeType,
            DESCRIPTION,
            artwork.width,
            artwork.height,
            FLAC_COLOUR_DEPTH,
            FLAC_INDEXED_COLOUR_COUNT
        ) as MetadataBlockDataPicture
        // The tag's own picture list: rebuilt in place.
        val images = tag.images
        val updated = placed(images.toList(), place, back)
        images.clear()
        images.addAll(updated)
    }

    /** [pictures] without the replaced ones, with [back] right after the front cover. */
    private fun <T> placed(pictures: List<T>, place: BackArtworkPlan.Place, back: T): ArrayList<T> {
        val updated = ArrayList<T>(pictures.size + 1)
        pictures.forEachIndexed { index, picture ->
            if (index !in place.replaced) updated.add(picture)
            if (index == place.front) updated.add(back)
        }
        return updated
    }

    /**
     * True when the only typed back cover of [tag] is already exactly [artwork] and follows a
     * front cover that can be kept, so that writing it again would change nothing that matters.
     */
    fun alreadyHolds(tag: Tag, artwork: FrontArtworkImageData): Boolean {
        val pictures = EmbeddedPictureInventory.list(tag)
        val place = planBackArtwork(EmbeddedPictureInventory.formatOf(tag), pictures) as? BackArtworkPlan.Place ?: return false
        val index = place.replaced.singleOrNull() ?: return false
        return index > place.front && !pictures[index].isLinked && pictures[index].contentSha256 == artwork.sha256
    }

    /**
     * True when the written [tag] holds exactly what [expectation] describes, and its front and
     * back covers are found where they are expected by the rule that selects them for display.
     */
    fun verify(tag: Tag?, expectation: BackArtworkExpectation): Boolean {
        if (tag == null) return false
        val pictures = EmbeddedPictureInventory.list(tag)
        val backIndex = expectation.throughFront.size
        val back = pictures.getOrNull(backIndex) ?: return false
        if (back.pictureType != EmbeddedPictureTypes.BACK_COVER || !back.readable || back.isLinked) return false
        if (back.contentSha256 != expectation.newBackSha256) return false
        if (pictures.take(backIndex).map(EmbeddedPictureEntry::signature) != expectation.throughFront) return false
        if (pictures.drop(backIndex + 1).map(EmbeddedPictureEntry::signature) != expectation.afterBack) return false
        val format = if (tag is FlacTag) AudioMetadataFormat.FLAC else AudioMetadataFormat.MP3
        val selected = selectEmbeddedArtwork(format, pictures)
        return selected.frontIndex == backIndex - 1 && selected.backIndex == backIndex
    }
}
