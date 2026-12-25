package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResponseException
import io.github.rsgarrido.sazanami.online.catalog.jsonRecordOrNull
import io.github.rsgarrido.sazanami.online.catalog.optionalArray
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * The rules for every list that is requested page by page. A page that contradicts itself or the
 * request is refused as a whole: continuing from it would repeat or leave out records unnoticed.
 */
internal object MusicBrainzPages {
    fun records(root: JsonObject, name: String, limit: Int): JsonArray {
        val records = jsonRecordOrNull { root[name].optionalArray() } ?: throw OnlineCatalogResponseException("Missing $name")
        if (records.size > limit) throw OnlineCatalogResponseException("More records than requested")
        return records
    }

    fun requireOffset(stated: JsonElement?, requested: Int, required: Boolean) {
        val offset = count(stated)
        if (offset == null && !required) return
        if (offset != requested) throw OnlineCatalogResponseException("Not the requested page")
    }

    fun count(element: JsonElement?): Int? = jsonRecordOrNull { MusicBrainzResponseParser.count(element) }

    /**
     * A page may hold fewer records than were asked for, so the next one starts after those that
     * arrived, malformed ones included. Null when there is none, or it is beyond what is requested.
     */
    fun nextOffset(offset: Int, received: Int, total: Int): Int? {
        val next = offset + received
        if (received > 0 && next > total) throw OnlineCatalogResponseException("More records than counted")
        if (next >= total) return null
        if (received == 0) throw OnlineCatalogResponseException("An empty page before the end")
        return next.takeIf { it <= MusicBrainzRequests.MAX_PAGE_OFFSET }
    }
}
