package io.github.rsgarrido.sazanami.online.catalog

import java.util.Locale

/**
 * A MusicBrainz identifier (MBID): a UUID in canonical lowercase form. Only values that pass
 * [parse] exist, so an MBID can be placed in a request path without further checks.
 * [toString] omits the value: catalog identifiers reveal what is being looked up.
 */
class MusicBrainzId private constructor(val value: String) {
    override fun equals(other: Any?): Boolean = other is MusicBrainzId && other.value == value

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = "MusicBrainzId"

    companion object {
        private val PATTERN = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

        /** Accepts upper- or lowercase hexadecimal; null for anything else. */
        fun parse(text: String?): MusicBrainzId? {
            val candidate = text?.lowercase(Locale.ROOT) ?: return null
            return if (PATTERN.matches(candidate)) MusicBrainzId(candidate) else null
        }
    }
}

/**
 * A Wikidata item identifier such as "Q42". Only items (never properties or lexemes) are
 * accepted, so the value can be sent as an entity parameter as it is.
 */
class WikidataEntityId private constructor(val value: String) {
    override fun equals(other: Any?): Boolean = other is WikidataEntityId && other.value == value

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = "WikidataEntityId"

    companion object {
        private val PATTERN = Regex("^Q[1-9][0-9]{0,11}$")

        fun parse(text: String?): WikidataEntityId? =
            text?.takeIf(PATTERN::matches)?.let(::WikidataEntityId)
    }
}
