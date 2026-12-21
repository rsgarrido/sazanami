package io.github.rsgarrido.sazanami.data

import org.jaudiotagger.audio.flac.metadatablock.MetadataBlockDataPicture
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagField
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.id3.Id3SupportingTag
import org.jaudiotagger.tag.images.ArtworkFactory
import org.jaudiotagger.tag.mp4.Mp4FieldKey
import org.jaudiotagger.tag.mp4.Mp4Tag

/** A prepared front cover image to embed. */
internal class FrontArtworkImageData(
    val bytes: ByteArray,
    val mimeType: String,
    val width: Int,
    val height: Int
) {
    val sha256: String by lazy(LazyThreadSafetyMode.NONE) { sha256Hex(bytes) }
}

/** A change to a file's embedded front cover. Every other embedded picture is kept. */
internal sealed interface FrontArtworkChange {
    data class Replace(val artwork: FrontArtworkImageData) : FrontArtworkChange
    data object Clear : FrontArtworkChange
}

/** Why a front cover change was refused before anything was changed. */
internal enum class FrontArtworkRefusal {
    /** The front cover cannot be told apart from other pictures, so none is removed. */
    AMBIGUOUS_FRONT_COVER,

    /** An embedded picture could not be read, so it could not be proven to survive the write. */
    UNREADABLE_PICTURE,

    /** This container's pictures cannot be edited one by one, and it holds other pictures. */
    SELECTIVE_EDIT_UNSUPPORTED
}

/** What the file must contain after the write: checked by [EmbeddedFrontArtworkEditor.verify]. */
internal data class FrontArtworkExpectation(
    /** The SHA-256 of the new front cover, which must be the first picture; null for a removal. */
    val newFrontSha256: String?,
    /** Signatures of every picture that must remain, in order, after the new front cover. */
    val preservedSignatures: List<String>
)

internal sealed interface FrontArtworkEditResult {
    /** The tag was changed in memory; write it, then verify with [expectation]. */
    data class Applied(val expectation: FrontArtworkExpectation) : FrontArtworkEditResult

    /** Nothing was changed. */
    data class Refused(val reason: FrontArtworkRefusal) : FrontArtworkEditResult
}

/** Which pictures (by [EmbeddedPictureInventory.list] index) a front cover change removes. */
internal sealed interface FrontArtworkRemovalPlan {
    data class Remove(val indices: Set<Int>) : FrontArtworkRemovalPlan
    data class Refuse(val reason: FrontArtworkRefusal) : FrontArtworkRemovalPlan
}

/**
 * Decides which embedded pictures make up the front cover. Pure.
 *
 * - Typed containers (ID3v2 in MP3/WAV/AIFF, FLAC, Vorbis): every picture typed front cover (3).
 *   Without one, a single untyped picture (no type, or type 0 "Other") is the legacy front
 *   cover; several untyped pictures are kept, because which of them is the cover is unknown.
 * - MP4 records no picture types: by convention the first `covr` image is the front cover.
 *
 * Back covers and every other typed picture are never removed. A removal ([FrontArtworkChange.Clear])
 * is refused when a picture that would still be shown as the front cover would remain (e.g. a
 * second MP4 image, or another untyped picture), because the front cover would not be cleared.
 */
internal fun planFrontArtworkRemoval(
    container: EmbeddedPictureContainer,
    pictures: List<EmbeddedPictureEntry>,
    change: FrontArtworkChange
): FrontArtworkRemovalPlan {
    if (container == EmbeddedPictureContainer.MP4) {
        return when (change) {
            is FrontArtworkChange.Replace ->
                FrontArtworkRemovalPlan.Remove(if (pictures.isEmpty()) emptySet() else setOf(0))
            FrontArtworkChange.Clear -> if (pictures.size <= 1) {
                FrontArtworkRemovalPlan.Remove(pictures.indices.toSet())
            } else {
                // Removing the first image would make the next one the front cover.
                FrontArtworkRemovalPlan.Refuse(FrontArtworkRefusal.AMBIGUOUS_FRONT_COVER)
            }
        }
    }

    val typedFronts = pictures.indices.filter { pictures[it].pictureType == EmbeddedPictureTypes.FRONT_COVER }
    val removed = if (typedFronts.isNotEmpty()) {
        typedFronts.toSet()
    } else {
        val untyped = pictures.indices.filter { index ->
            val type = pictures[index].pictureType
            (type == null || type == EmbeddedPictureTypes.OTHER) && !pictures[index].isLinked
        }
        if (untyped.size == 1) untyped.toSet() else emptySet()
    }

    if (change == FrontArtworkChange.Clear) {
        val remaining = pictures.filterIndexed { index, _ -> index !in removed }
        // The same rule that selects the front cover for display must find none afterwards.
        if (selectEmbeddedArtwork(AudioMetadataFormat.MP3, remaining).frontIndex != null) {
            return FrontArtworkRemovalPlan.Refuse(FrontArtworkRefusal.AMBIGUOUS_FRONT_COVER)
        }
    }
    return FrontArtworkRemovalPlan.Remove(removed)
}

/**
 * Replaces or removes only the embedded front cover of a tag, keeping back covers and every
 * other picture (type, description and content) in their order. A new front cover is placed
 * first, so artwork readers that take the first picture show it.
 *
 * It changes the tag in memory only: the caller writes the file (under its write lock and
 * recovery checks) and then calls [verify] with the returned expectation. A refused change
 * leaves the tag untouched.
 */
internal object EmbeddedFrontArtworkEditor {
    private const val FLAC_DESCRIPTION = "Cover"
    private const val FLAC_COLOUR_DEPTH = 24
    private const val FLAC_INDEXED_COLOUR_COUNT = 0

    fun apply(tag: Tag, change: FrontArtworkChange): FrontArtworkEditResult = when (tag) {
        is FlacTag -> applyFlac(tag, change)
        is Mp4Tag -> applyMp4(tag, change)
        is AbstractID3v2Tag -> applyId3(tag, change)
        is Id3SupportingTag -> {
            val id3 = tag.getID3Tag() ?: throw IllegalStateException("The file has no ID3 tag for artwork.")
            applyId3(id3, change)
        }
        else -> applyWhole(tag, change)
    }

    /** True when the written [tag] holds exactly what [expectation] describes. */
    fun verify(tag: Tag?, expectation: FrontArtworkExpectation): Boolean {
        val pictures = tag?.let(EmbeddedPictureInventory::list).orEmpty()
        val preserved = if (expectation.newFrontSha256 != null) {
            val first = pictures.firstOrNull() ?: return false
            if (first.isLinked || first.contentSha256 != expectation.newFrontSha256) return false
            if (first.pictureType != null && first.pictureType != EmbeddedPictureTypes.FRONT_COVER) return false
            pictures.drop(1)
        } else {
            pictures
        }
        return preserved.map(EmbeddedPictureEntry::signature) == expectation.preservedSignatures
    }

    private fun applyId3(tag: AbstractID3v2Tag, change: FrontArtworkChange): FrontArtworkEditResult {
        val frames = EmbeddedPictureInventory.id3PictureFrames(tag)
        val pictures = frames.map { EmbeddedPictureInventory.fromId3Frame(it) }
        if (pictures.any { it == null }) return FrontArtworkEditResult.Refused(FrontArtworkRefusal.UNREADABLE_PICTURE)
        val entries = pictures.filterNotNull()
        val plan = planFrontArtworkRemoval(EmbeddedPictureContainer.ID3V2, entries, change)
        val removed = when (plan) {
            is FrontArtworkRemovalPlan.Refuse -> return FrontArtworkEditResult.Refused(plan.reason)
            is FrontArtworkRemovalPlan.Remove -> plan.indices
        }
        val kept = frames.filterIndexed { index, _ -> index !in removed }
        val newFrame: TagField? = (change as? FrontArtworkChange.Replace)?.let { replace ->
            tag.createField(
                ArtworkFactory.getNew().apply {
                    binaryData = replace.artwork.bytes
                    mimeType = replace.artwork.mimeType
                    description = ""
                    pictureType = EmbeddedPictureTypes.FRONT_COVER
                }
            )
        }
        val updated = ArrayList<TagField>(kept.size + 1).apply {
            newFrame?.let(::add)
            addAll(kept)
        }
        val frameId = EmbeddedPictureInventory.id3PictureFrameId(tag)
        when {
            updated.isNotEmpty() -> tag.setFrame(frameId, updated)
            frames.isNotEmpty() -> tag.removeFrame(frameId)
        }
        return applied(change, entries, removed)
    }

    private fun applyFlac(tag: FlacTag, change: FrontArtworkChange): FrontArtworkEditResult {
        val images = tag.images
        val entries = images.map(EmbeddedPictureInventory::fromFlacPicture)
        val removed = when (val plan = planFrontArtworkRemoval(EmbeddedPictureContainer.FLAC, entries, change)) {
            is FrontArtworkRemovalPlan.Refuse -> return FrontArtworkEditResult.Refused(plan.reason)
            is FrontArtworkRemovalPlan.Remove -> plan.indices
        }
        val kept = images.filterIndexed { index, _ -> index !in removed }
        val newPicture = (change as? FrontArtworkChange.Replace)?.let { replace ->
            tag.createArtworkField(
                replace.artwork.bytes,
                EmbeddedPictureTypes.FRONT_COVER,
                replace.artwork.mimeType,
                FLAC_DESCRIPTION,
                replace.artwork.width,
                replace.artwork.height,
                FLAC_COLOUR_DEPTH,
                FLAC_INDEXED_COLOUR_COUNT
            ) as MetadataBlockDataPicture
        }
        // The tag's own picture list: rebuilt in place, new front cover first.
        images.clear()
        newPicture?.let(images::add)
        images.addAll(kept)
        return applied(change, entries, removed)
    }

    private fun applyMp4(tag: Mp4Tag, change: FrontArtworkChange): FrontArtworkEditResult {
        val covers = tag.get(Mp4FieldKey.ARTWORK)
        val entries = covers.map(EmbeddedPictureInventory::fromMp4Field)
        val removed = when (val plan = planFrontArtworkRemoval(EmbeddedPictureContainer.MP4, entries, change)) {
            is FrontArtworkRemovalPlan.Refuse -> return FrontArtworkEditResult.Refused(plan.reason)
            is FrontArtworkRemovalPlan.Remove -> plan.indices
        }
        when (change) {
            is FrontArtworkChange.Replace -> {
                val cover = tag.createField(
                    ArtworkFactory.getNew().apply {
                        binaryData = change.artwork.bytes
                        mimeType = change.artwork.mimeType
                    }
                )
                // Replaced in place, so the other images keep their order (and the item list
                // its atom order); otherwise it becomes the only image.
                if (covers.isNotEmpty()) covers[0] = cover else tag.addField(cover)
            }
            FrontArtworkChange.Clear -> if (covers.isNotEmpty()) tag.deleteField(Mp4FieldKey.ARTWORK)
        }
        return applied(change, entries, removed)
    }

    /**
     * Containers without a per-picture edit here (Vorbis comments and any other tag type): the
     * existing whole-artwork operations are used only when they would remove nothing but the
     * front cover. Otherwise the change is refused.
     */
    private fun applyWhole(tag: Tag, change: FrontArtworkChange): FrontArtworkEditResult {
        val entries = EmbeddedPictureInventory.list(tag)
        val container = EmbeddedPictureInventory.formatOf(tag)
        val removed = when (val plan = planFrontArtworkRemoval(container, entries, change)) {
            is FrontArtworkRemovalPlan.Refuse -> return FrontArtworkEditResult.Refused(plan.reason)
            is FrontArtworkRemovalPlan.Remove -> plan.indices
        }
        if (removed.size != entries.size) {
            return FrontArtworkEditResult.Refused(FrontArtworkRefusal.SELECTIVE_EDIT_UNSUPPORTED)
        }
        if (entries.isNotEmpty()) tag.deleteArtworkField()
        if (change is FrontArtworkChange.Replace) {
            tag.setField(
                ArtworkFactory.getNew().apply {
                    binaryData = change.artwork.bytes
                    mimeType = change.artwork.mimeType
                    description = ""
                    pictureType = EmbeddedPictureTypes.FRONT_COVER
                }
            )
        }
        return applied(change, entries, removed)
    }

    private fun applied(
        change: FrontArtworkChange,
        entries: List<EmbeddedPictureEntry>,
        removed: Set<Int>
    ) = FrontArtworkEditResult.Applied(
        FrontArtworkExpectation(
            newFrontSha256 = (change as? FrontArtworkChange.Replace)?.artwork?.sha256,
            preservedSignatures = entries.filterIndexed { index, _ -> index !in removed }
                .map(EmbeddedPictureEntry::signature)
        )
    )
}
