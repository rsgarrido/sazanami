package io.github.rsgarrido.sazanami.online.lyrics

import java.net.URI
import java.net.URLDecoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Synthetic LRCLIB records in the documented shape. Every value is invented for tests; nothing
 * here was obtained from LRCLIB.
 */
internal object LrclibFixtures {
    const val SYNCED = "[00:12.34]波の音 <00:12.50>wave\n[00:15.00]Second line — «quoted»"
    const val PLAIN = "波の音 wave\nSecond line — «quoted»"
    const val LYRICSFILE = "version: 1\nlines:\n  - start: 12.34\n    words:\n      - text: wave\n"

    fun record(
        id: Any? = 3_141L,
        trackName: Any? = "Tide",
        artistName: Any? = "Sazanami Test Ensemble",
        albumName: Any? = "Shoreline",
        duration: Any? = 215.0,
        instrumental: Any? = false,
        plainLyrics: Any? = PLAIN,
        syncedLyrics: Any? = SYNCED,
        extra: Map<String, Any?> = mapOf(
            "name" to "Tide",
            "hasWordSync" to true,
            "lyricsfile" to LYRICSFILE
        ),
        omit: Set<String> = emptySet()
    ): JsonObject {
        val fields = linkedMapOf(
            "id" to id,
            "trackName" to trackName,
            "artistName" to artistName,
            "albumName" to albumName,
            "duration" to duration,
            "instrumental" to instrumental,
            "plainLyrics" to plainLyrics,
            "syncedLyrics" to syncedLyrics
        )
        fields.putAll(extra)
        return JsonObject(fields.filterKeys { it !in omit }.mapValues { (_, value) -> json(value) })
    }

    fun json(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is JsonElement -> value
        is String -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is List<*> -> JsonArray(value.map(::json))
        is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to json(v) })
        else -> error("Unsupported fixture value")
    }

    fun array(vararg records: JsonElement): String = JsonArray(records.toList()).toString()

    /** Decoded query parameters in order, from the URL's raw query. */
    fun parameters(url: String): List<Pair<String, String>> {
        val raw = URI(url).rawQuery ?: return emptyList()
        return raw.split('&').map { part ->
            val name = part.substringBefore('=')
            val value = part.substringAfter('=', missingDelimiterValue = "")
            URLDecoder.decode(name, "UTF-8") to URLDecoder.decode(value, "UTF-8")
        }
    }
}
