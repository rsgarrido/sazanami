package io.github.rsgarrido.sazanami.ui.tageditor

import io.github.rsgarrido.sazanami.data.AudioFileBaseline
import io.github.rsgarrido.sazanami.data.AudioFileRevision
import io.github.rsgarrido.sazanami.data.EditableMetadataField
import io.github.rsgarrido.sazanami.data.EditableSongTags
import io.github.rsgarrido.sazanami.data.MetadataFormatCapabilities
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * What the metadata editors keep in the activity's saved state, in case the process ends: what was
 * entered and which files it was entered for. No image, no permission and no operation is kept, so
 * nothing can be written because of it without being decided again.
 */
@Serializable
internal data class SavedEditorDrafts(
    val song: SavedSongTagDraft? = null,
    val batch: SavedBatchDraft? = null
) {
    /** Null when there is nothing to keep, or more than saved state should hold. */
    fun encoded(): String? = if (song == null && batch == null) null
        else format.encodeToString(this).takeIf { it.length <= MAXIMUM_LENGTH }

    companion object {
        /** Saved state goes through one small buffer shared by the whole process. */
        const val MAXIMUM_LENGTH = 60_000

        private val format = Json { ignoreUnknownKeys = true }

        fun decoded(text: String): SavedEditorDrafts? = try {
            format.decodeFromString<SavedEditorDrafts>(text)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

@Serializable
internal data class SavedSongTagDraft(
    val songKey: String,
    val reviewed: SavedTags,
    val draft: SavedTags,
    val baseline: SavedBaseline,
    val isAdvancedExpanded: Boolean = false,
    val hadArtwork: Boolean = false,
    val isStale: Boolean = false
)

@Serializable
internal data class SavedBatchDraft(
    val songKeys: List<String>,
    /** Identifies every file and its revision together; see [baselinesDigest]. */
    val baselines: String,
    val album: SavedAlbumContext? = null,
    val changes: List<SavedFieldChange> = emptyList(),
    /** The chosen image's address, usable only while the app still holds a lasting grant for it. */
    val artworkUri: String? = null,
    val clearsArtwork: Boolean = false,
    val needsReview: Boolean = false
)

@Serializable
internal data class SavedAlbumContext(val key: String, val title: String, val artworkUri: String?)

/** One field's explicit change; a null [value] clears it. */
@Serializable
internal data class SavedFieldChange(val field: String, val value: String?)

@Serializable
internal data class SavedBaseline(
    val sizeBytes: Long,
    val modifiedMillis: Long,
    val metadataDigest: String? = null,
    val contentSha256: String? = null,
    val changedNanos: Long? = null,
    val picturesDigest: String? = null
) {
    fun toBaseline() = AudioFileBaseline(
        AudioFileRevision(sizeBytes, modifiedMillis, changedNanos), metadataDigest, contentSha256, picturesDigest
    )

    companion object {
        fun of(baseline: AudioFileBaseline) = SavedBaseline(
            baseline.revision.sizeBytes, baseline.revision.modifiedMillis, baseline.metadataDigest, baseline.contentSha256,
            baseline.revision.changedNanos, baseline.picturesDigest
        )
    }
}

@Serializable
internal data class SavedTags(val values: List<String>, val supportedFields: List<String>) {
    /** Null for values another version of the app saved. */
    fun toTags(): EditableSongTags? {
        if (values.size != FIELD_COUNT) return null
        return EditableSongTags(
            title = values[0], artist = values[1], album = values[2], trackNumber = values[3], year = values[4],
            albumArtist = values[5], trackTotal = values[6], discNumber = values[7], discTotal = values[8],
            genre = values[9], composer = values[10], comment = values[11], publisher = values[12],
            copyright = values[13], bpm = values[14],
            capabilities = MetadataFormatCapabilities(
                EditableMetadataField.entries.filterTo(mutableSetOf()) { it.name in supportedFields }
            )
        )
    }

    companion object {
        private const val FIELD_COUNT = 15

        fun of(tags: EditableSongTags) = SavedTags(
            listOf(
                tags.title, tags.artist, tags.album, tags.trackNumber, tags.year,
                tags.albumArtist, tags.trackTotal, tags.discNumber, tags.discTotal,
                tags.genre, tags.composer, tags.comment, tags.publisher, tags.copyright, tags.bpm
            ),
            tags.capabilities.supportedFields.map { it.name }
        )
    }
}
