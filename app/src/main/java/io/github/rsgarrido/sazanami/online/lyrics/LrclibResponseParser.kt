package io.github.rsgarrido.sazanami.online.lyrics

import io.github.rsgarrido.sazanami.online.OnlineBodyReader
import io.github.rsgarrido.sazanami.online.OnlineContentType
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlin.math.roundToLong

/** A response that is not the documented JSON. The message names the rule, never the content. */
class LrclibResponseException internal constructor(reason: String) : IllegalArgumentException(reason)

/** A parsed search response, before any matching or ranking. */
class LrclibSearchPage internal constructor(
    val candidates: List<OnlineLyricsCandidate>,
    val skippedRecords: Int,
    val truncated: Boolean
) {
    override fun toString(): String = "LrclibSearchPage(${candidates.size}, skipped=$skippedRecords, truncated=$truncated)"
}

/**
 * Parses LRCLIB lyrics records into [OnlineLyricsCandidate]s. Parsing only: no matching, ranking
 * or persistence. The transport has already bounded the body size; here the text must be UTF-8
 * JSON of the documented shape, and the record count and each field's length are bounded too.
 *
 * Unknown fields are ignored, as are `lyricsfile` (YAML word timing, deferred) and `hasWordSync`:
 * neither says anything about the format of `syncedLyrics`, which is passed on unchanged.
 *
 * A record is rejected, never repaired, if a required field (`id`, `trackName` or its alias
 * `name`, `artistName`) is missing or invalid, or if a present field has the wrong type or is too
 * long. Exceptions thrown here are unchecked, so the transport reports them as a malformed
 * response; read failures (including exceeding the size limit) propagate as they are.
 */
object LrclibResponseParser {
    /** LRCLIB documents at most 20 search results and no pagination. */
    const val MAX_SEARCH_RECORDS = 20
    const val MAX_TEXT_FIELD_LENGTH = 1_024
    /** Per lyrics field, in UTF-16 units. Larger than any document the lyrics editor accepts. */
    const val MAX_LYRICS_LENGTH = 512 * 1_024
    private const val MAX_DURATION_SECONDS = 24.0 * 60.0 * 60.0

    private val json = Json

    fun parseLookup(body: ByteArray, contentType: OnlineContentType?): OnlineLyricsCandidate {
        val root = parse(body, contentType)
        return record(root) ?: throw LrclibResponseException("Invalid lyrics record")
    }

    fun parseSearch(body: ByteArray, contentType: OnlineContentType?): LrclibSearchPage {
        val root = parse(body, contentType) as? JsonArray ?: throw LrclibResponseException("Expected an array")
        val inspected = root.take(MAX_SEARCH_RECORDS)
        val candidates = inspected.mapNotNull(::record)
        if (inspected.isNotEmpty() && candidates.isEmpty()) {
            throw LrclibResponseException("No valid lyrics record")
        }
        return LrclibSearchPage(
            candidates = candidates,
            skippedRecords = inspected.size - candidates.size,
            truncated = root.size > MAX_SEARCH_RECORDS
        )
    }

    private fun parse(body: ByteArray, contentType: OnlineContentType?): JsonElement {
        val charset = contentType?.charset?.lowercase(Locale.ROOT)
        if (charset != null && charset != "utf-8" && charset != "utf8") {
            throw LrclibResponseException("Unsupported charset")
        }
        val decoded = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(body))
                .toString()
        } catch (_: CharacterCodingException) {
            // An IOException subtype: rethrown unchecked so it is reported as malformed.
            throw LrclibResponseException("Invalid UTF-8")
        }
        val text = decoded.removePrefix("\uFEFF")
        return try {
            json.parseToJsonElement(text)
        } catch (_: SerializationException) {
            throw LrclibResponseException("Invalid JSON")
        }
    }

    /** Null for a record that is not valid; see the class documentation. */
    private fun record(element: JsonElement): OnlineLyricsCandidate? = try {
        val fields = element as? JsonObject ?: throw InvalidRecord
        val id = id(fields["id"])
        val trackName = text(fields["trackName"], MAX_TEXT_FIELD_LENGTH)
            ?: text(fields["name"], MAX_TEXT_FIELD_LENGTH)
            ?: throw InvalidRecord
        val artistName = text(fields["artistName"], MAX_TEXT_FIELD_LENGTH) ?: throw InvalidRecord
        val albumName = text(fields["albumName"], MAX_TEXT_FIELD_LENGTH)
        val durationMillis = duration(fields["duration"])
        val instrumental = boolean(fields["instrumental"]) ?: false
        val plain = text(fields["plainLyrics"], MAX_LYRICS_LENGTH)
        val synced = text(fields["syncedLyrics"], MAX_LYRICS_LENGTH)
        OnlineLyricsCandidate(
            providerId = LrclibProvider.ID,
            recordId = id.toString(),
            trackName = trackName,
            artistName = artistName,
            albumName = albumName,
            durationMillis = durationMillis,
            content = when {
                // The flag decides, as documented; any text alongside it is not offered.
                instrumental -> OnlineLyricsContent.Instrumental
                plain == null && synced == null -> OnlineLyricsContent.Unavailable
                else -> OnlineLyricsContent.Available(plain, synced)
            }
        )
    } catch (_: InvalidRecord) {
        null
    }

    /** Control flow inside [record] only; never escapes this parser. */
    private object InvalidRecord : RuntimeException(null, null, false, false)

    private fun primitive(element: JsonElement?): JsonPrimitive? = when (element) {
        null, JsonNull -> null
        is JsonPrimitive -> element
        else -> throw InvalidRecord
    }

    private fun id(element: JsonElement?): Long {
        val value = primitive(element)?.takeUnless { it.isString } ?: throw InvalidRecord
        return value.content.toLongOrNull()?.takeIf { it > 0L } ?: throw InvalidRecord
    }

    /** Returned exactly as sent; null when absent, null or blank. */
    private fun text(element: JsonElement?, maxLength: Int): String? {
        val value = primitive(element) ?: return null
        if (!value.isString) throw InvalidRecord
        val content = value.content
        if (content.length > maxLength) throw InvalidRecord
        return content.takeUnless { it.isBlank() }
    }

    private fun boolean(element: JsonElement?): Boolean? {
        val value = primitive(element) ?: return null
        if (value.isString) throw InvalidRecord
        return value.booleanOrNull ?: throw InvalidRecord
    }

    /** Seconds, possibly fractional. Zero means unknown; negative or beyond a day is invalid. */
    private fun duration(element: JsonElement?): Long? {
        val value = primitive(element) ?: return null
        if (value.isString) throw InvalidRecord
        val seconds = value.content.toDoubleOrNull()?.takeIf { it.isFinite() } ?: throw InvalidRecord
        if (seconds < 0.0 || seconds > MAX_DURATION_SECONDS) throw InvalidRecord
        return if (seconds == 0.0) null else (seconds * 1000.0).roundToLong()
    }
}

/** Reads an exact lookup response on the transport's I/O thread. */
internal object LrclibLookupReader : OnlineBodyReader<OnlineLyricsCandidate> {
    override fun read(body: InputStream, contentType: OnlineContentType): OnlineLyricsCandidate =
        LrclibResponseParser.parseLookup(body.readBytes(), contentType)
}

/** Reads a search response on the transport's I/O thread. */
internal object LrclibSearchReader : OnlineBodyReader<LrclibSearchPage> {
    override fun read(body: InputStream, contentType: OnlineContentType): LrclibSearchPage =
        LrclibResponseParser.parseSearch(body.readBytes(), contentType)
}
