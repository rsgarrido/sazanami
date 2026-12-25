package io.github.rsgarrido.sazanami.online

/**
 * User-facing online feature categories. Each category is authorized independently.
 * Providers are a separate concern and are never represented here.
 *
 * [storageId] is persisted; never rename an existing value.
 */
enum class OnlineFeature(
    val storageId: String,
    /**
     * Which text of the category's own disclosure is current. Increment only when that category does
     * materially more, or sends more, than its users agreed to. What they accepted for an earlier one
     * stops authorizing this category, and no other, until they accept the current one.
     */
    val disclosureVersion: Int = OnlineDisclosure.FIRST_FEATURE_VERSION
) {
    LYRICS("lyrics"),
    ARTIST_PICTURES("artist_pictures"),
    ALBUM_ARTWORK("album_artwork"),

    /** 2: whole albums and several songs at once, no longer only the song in the tag editor. */
    METADATA("metadata", disclosureVersion = 2);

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

    /** Of each category's own disclosure; what was accepted before versions of these were stored. */
    const val FIRST_FEATURE_VERSION = 1
}
