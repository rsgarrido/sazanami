package io.github.rsgarrido.sazanami.online

/**
 * User-facing online feature categories. Each category is authorized independently.
 * Providers are a separate concern and are never represented here.
 *
 * [storageId] is persisted; never rename an existing value.
 */
enum class OnlineFeature(val storageId: String) {
    LYRICS("lyrics"),
    ARTIST_PICTURES("artist_pictures"),
    ALBUM_ARTWORK("album_artwork"),
    METADATA("metadata");

    companion object {
        /** Unknown identifiers, such as those written by a newer version, grant nothing. */
        fun fromStorageId(value: String): OnlineFeature? = entries.firstOrNull { it.storageId == value }
    }
}

object OnlineDisclosure {
    /**
     * Increment only when the privacy disclosure changes materially. Consent acknowledged for an
     * earlier version stops authorizing access until the user acknowledges the new disclosure.
     */
    const val CURRENT_VERSION = 1
}
