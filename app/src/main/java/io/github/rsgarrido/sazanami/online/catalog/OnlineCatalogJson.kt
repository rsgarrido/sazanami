package io.github.rsgarrido.sazanami.online.catalog

import io.github.rsgarrido.sazanami.online.OnlineContentType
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

/**
 * A response that is not the documented JSON. The message names the rule, never the content.
 * Unchecked, so the transport reports it as a malformed response.
 */
class OnlineCatalogResponseException internal constructor(reason: String) : IllegalArgumentException(reason)

/**
 * Strict decoding of untrusted provider JSON: the body (already bounded by the transport) must be
 * UTF-8, optionally with a byte order mark, and declare no other charset.
 */
internal object OnlineCatalogJson {
    private val json = Json

    fun parse(body: ByteArray, contentType: OnlineContentType?): JsonElement {
        val charset = contentType?.charset?.lowercase(Locale.ROOT)
        if (charset != null && charset != "utf-8" && charset != "utf8") {
            throw OnlineCatalogResponseException("Unsupported charset")
        }
        val decoded = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(body))
                .toString()
        } catch (_: CharacterCodingException) {
            // An IOException subtype: rethrown unchecked so it is reported as malformed.
            throw OnlineCatalogResponseException("Invalid UTF-8")
        }
        return try {
            json.parseToJsonElement(decoded.removePrefix("\uFEFF"))
        } catch (_: SerializationException) {
            throw OnlineCatalogResponseException("Invalid JSON")
        }
    }
}

/**
 * Raised by the accessors below for a record that does not have the documented shape. Control
 * flow inside one record only: [jsonRecordOrNull] turns it into "skip this record".
 */
internal object InvalidJsonRecord : RuntimeException(null, null, false, false)

internal inline fun <T> jsonRecordOrNull(block: () -> T): T? = try {
    block()
} catch (_: InvalidJsonRecord) {
    null
}

/** Null when absent or JSON null; a non-primitive is invalid. */
internal fun JsonElement?.optionalPrimitive(): JsonPrimitive? = when (this) {
    null, JsonNull -> null
    is JsonPrimitive -> this
    else -> throw InvalidJsonRecord
}

internal fun JsonElement?.optionalObject(): JsonObject? = when (this) {
    null, JsonNull -> null
    is JsonObject -> this
    else -> throw InvalidJsonRecord
}

internal fun JsonElement?.optionalArray(): JsonArray? = when (this) {
    null, JsonNull -> null
    is JsonArray -> this
    else -> throw InvalidJsonRecord
}

/**
 * A string returned exactly as sent; null when absent, null or blank. A non-string, a value
 * longer than [maxLength] UTF-16 units, or one with control characters or invalid UTF-16 is
 * invalid: provider text is shown to the user and must not carry hidden content.
 */
internal fun JsonElement?.optionalText(maxLength: Int): String? {
    val value = optionalPrimitive() ?: return null
    if (!value.isString) throw InvalidJsonRecord
    val content = value.content
    if (content.length > maxLength || !OnlineCatalogText.isWellFormed(content)) throw InvalidJsonRecord
    return content.takeUnless { it.isBlank() }
}

internal fun JsonElement?.optionalBoolean(): Boolean? {
    val value = optionalPrimitive() ?: return null
    if (value.isString) throw InvalidJsonRecord
    return value.booleanOrNull ?: throw InvalidJsonRecord
}

/** A JSON integer (never a string or fraction) within [range]; outside it is invalid. */
internal fun JsonElement?.optionalInt(range: IntRange): Int? {
    val value = optionalPrimitive() ?: return null
    if (value.isString) throw InvalidJsonRecord
    val number = value.content.toIntOrNull() ?: throw InvalidJsonRecord
    if (number !in range) throw InvalidJsonRecord
    return number
}

internal fun JsonElement?.optionalLong(range: LongRange): Long? {
    val value = optionalPrimitive() ?: return null
    if (value.isString) throw InvalidJsonRecord
    val number = value.content.toLongOrNull() ?: throw InvalidJsonRecord
    if (number !in range) throw InvalidJsonRecord
    return number
}
