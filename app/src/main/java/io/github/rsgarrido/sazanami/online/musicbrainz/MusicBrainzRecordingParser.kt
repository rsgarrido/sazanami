package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.OnlineBodyReader
import io.github.rsgarrido.sazanami.online.OnlineContentType
import io.github.rsgarrido.sazanami.online.catalog.InvalidJsonRecord
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResponseException
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogText
import io.github.rsgarrido.sazanami.online.catalog.jsonRecordOrNull
import io.github.rsgarrido.sazanami.online.catalog.optionalArray
import io.github.rsgarrido.sazanami.online.catalog.optionalBoolean
import io.github.rsgarrido.sazanami.online.catalog.optionalObject
import io.github.rsgarrido.sazanami.online.catalog.optionalPrimitive
import io.github.rsgarrido.sazanami.online.catalog.optionalText
import java.io.InputStream
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Parses recording searches, the releases of a recording, and a release with its tracks, under the
 * rules of [MusicBrainzResponseParser]. In a list, a malformed record is left out and counted. A
 * page that contradicts itself or the request is refused as a whole, and so is a release with any
 * malformed or repeated track: leaving one out would misstate where a recording is on it.
 */
object MusicBrainzRecordingParser {
    const val MAX_LISTED_RELEASES = 25
    const val MAX_TRACK_MEDIA = 500
    const val MAX_TRACKS = 10_000

    private const val MAX_TEXT = MusicBrainzResponseParser.MAX_TEXT_FIELD_LENGTH
    private const val MAX_SHORT = MusicBrainzResponseParser.MAX_SHORT_FIELD_LENGTH

    /** The page of at most [limit] recordings that was asked for from [offset] on. */
    fun parseSearch(body: ByteArray, contentType: OnlineContentType?, offset: Int, limit: Int): MusicBrainzRecordingSearchPage {
        val root = MusicBrainzReleaseParser.root(body, contentType)
        val records = records(root, "recordings", limit)
        requireOffset(root["offset"], offset, required = false)
        val total = count(root["count"])
        val candidates = records.mapNotNull { jsonRecordOrNull { candidate(it) } }
        if (records.isNotEmpty() && candidates.isEmpty()) throw OnlineCatalogResponseException("No valid recording record")
        val unique = candidates.distinctBy { it.recording.id }
        return MusicBrainzRecordingSearchPage(
            candidates = unique,
            totalCount = total,
            nextOffset = total?.let { nextOffset(offset, records.size, it) },
            skippedRecords = records.size - unique.size
        )
    }

    /** The page of at most [limit] releases that was asked for from [offset] on. */
    fun parseReleasePage(body: ByteArray, contentType: OnlineContentType?, offset: Int, limit: Int): MusicBrainzReleaseBrowsePage {
        val root = MusicBrainzReleaseParser.root(body, contentType)
        val records = records(root, "releases", limit)
        requireOffset(root["release-offset"], offset, required = true)
        val total = count(root["release-count"]) ?: throw OnlineCatalogResponseException("Missing release count")
        val releases = records.mapNotNull { element ->
            jsonRecordOrNull { MusicBrainzReleaseParser.release(element as? JsonObject ?: throw InvalidJsonRecord) }
        }
        if (records.isNotEmpty() && releases.isEmpty()) throw OnlineCatalogResponseException("No valid release record")
        val unique = releases.distinctBy { it.id }
        return MusicBrainzReleaseBrowsePage(
            releases = unique,
            totalCount = total,
            nextOffset = nextOffset(offset, records.size, total),
            skippedRecords = records.size - unique.size
        )
    }

    /** Only a record of [expected] itself is returned with its tracks. */
    fun parseTracks(body: ByteArray, contentType: OnlineContentType?, expected: MusicBrainzId): MusicBrainzReleaseTracksLookup {
        val root = MusicBrainzReleaseParser.root(body, contentType)
        val lookup = jsonRecordOrNull {
            val release = MusicBrainzReleaseParser.release(root)
            if (release.id == expected) {
                MusicBrainzReleaseTracksLookup.Matched(MusicBrainzReleaseTracks(release, media(root)))
            } else {
                MusicBrainzReleaseTracksLookup.DifferentRelease(release.id)
            }
        }
        return lookup ?: throw OnlineCatalogResponseException("Invalid release record")
    }

    // --- Pages -------------------------------------------------------------------------------------

    private fun records(root: JsonObject, name: String, limit: Int): JsonArray {
        val records = jsonRecordOrNull { root[name].optionalArray() } ?: throw OnlineCatalogResponseException("Missing $name")
        if (records.size > limit) throw OnlineCatalogResponseException("More records than requested")
        return records
    }

    private fun requireOffset(stated: JsonElement?, requested: Int, required: Boolean) {
        val offset = count(stated)
        if (offset == null && !required) return
        if (offset != requested) throw OnlineCatalogResponseException("Not the requested page")
    }

    private fun count(element: JsonElement?): Int? = jsonRecordOrNull { MusicBrainzResponseParser.count(element) }

    /**
     * A page may hold fewer records than were asked for, so the next one starts after those that
     * arrived, malformed ones included. Null when there is none, or it is beyond what is requested.
     */
    private fun nextOffset(offset: Int, received: Int, total: Int): Int? {
        val next = offset + received
        if (received > 0 && next > total) throw OnlineCatalogResponseException("More records than counted")
        if (next >= total) return null
        if (received == 0) throw OnlineCatalogResponseException("An empty page before the end")
        return next.takeIf { it <= MusicBrainzRequests.MAX_PAGE_OFFSET }
    }

    // --- Recordings ----------------------------------------------------------------------------------

    private fun candidate(element: JsonElement): MusicBrainzRecordingCandidate {
        val fields = element as? JsonObject ?: throw InvalidJsonRecord
        return MusicBrainzRecordingCandidate(
            recording = recording(fields),
            releases = fields["releases"].optionalArray().orEmpty().take(MAX_LISTED_RELEASES)
                .mapNotNull { jsonRecordOrNull { listedRelease(it) } },
            score = MusicBrainzResponseParser.score(fields["score"])
        )
    }

    private fun recording(fields: JsonObject) = MusicBrainzRecording(
        id = id(fields),
        title = fields["title"].optionalText(MAX_TEXT) ?: throw InvalidJsonRecord,
        credit = MusicBrainzCreditParser.credit(fields["artist-credit"]),
        lengthMillis = length(fields["length"]),
        disambiguation = fields["disambiguation"].optionalText(MAX_TEXT),
        isVideo = fields["video"].optionalBoolean(),
        firstReleaseDate = MusicBrainzResponseParser.date(fields["first-release-date"])
    )

    private fun listedRelease(element: JsonElement): MusicBrainzRecordingRelease {
        val fields = element as? JsonObject ?: throw InvalidJsonRecord
        return MusicBrainzRecordingRelease(
            id = id(fields),
            title = fields["title"].optionalText(MAX_TEXT) ?: throw InvalidJsonRecord,
            date = MusicBrainzResponseParser.date(fields["date"]),
            country = fields["country"].optionalText(MAX_SHORT)?.takeIf(MusicBrainzResponseParser.COUNTRY::matches),
            status = fields["status"].optionalText(MAX_SHORT),
            group = fields["release-group"].optionalObject()?.let(MusicBrainzReleaseParser::groupDetails)
        )
    }

    // --- Tracks --------------------------------------------------------------------------------------

    private fun media(root: JsonObject): List<MusicBrainzTrackMedium> {
        val elements = root["media"].optionalArray() ?: throw InvalidJsonRecord
        if (elements.size > MAX_TRACK_MEDIA) throw OnlineCatalogResponseException("Too many media")
        val media = elements.map(::medium)
        val tracks = media.flatMap { it.tracks }
        if (tracks.size > MAX_TRACKS) throw OnlineCatalogResponseException("Too many tracks")
        // Either would make it unclear which place on the release is meant.
        if (media.distinctBy { it.position }.size != media.size) throw InvalidJsonRecord
        if (tracks.distinctBy { it.id }.size != tracks.size) throw InvalidJsonRecord
        return media
    }

    private fun medium(element: JsonElement): MusicBrainzTrackMedium {
        val fields = element as? JsonObject ?: throw InvalidJsonRecord
        val regular = fields["tracks"].optionalArray().orEmpty().map { track(it, MusicBrainzTrackKind.REGULAR) }
        val pregap = fields["pregap"].optionalObject()?.let { track(it, MusicBrainzTrackKind.PREGAP) }
        val data = fields["data-tracks"].optionalArray().orEmpty().map { track(it, MusicBrainzTrackKind.DATA) }
        val tracks = listOfNotNull(pregap) + regular + data
        val positions = tracks.mapNotNull { it.position }
        if (positions.distinct().size != positions.size) throw InvalidJsonRecord
        val trackCount = MusicBrainzResponseParser.count(fields["track-count"])
        val firstListed = MusicBrainzResponseParser.count(fields["track-offset"]) ?: 0
        return MusicBrainzTrackMedium(
            position = MusicBrainzResponseParser.count(fields["position"]) ?: throw InvalidJsonRecord,
            title = fields["title"].optionalText(MAX_TEXT),
            format = fields["format"].optionalText(MAX_SHORT),
            trackCount = trackCount,
            tracks = tracks,
            listsEveryTrack = trackCount != null && firstListed == 0 && regular.size >= trackCount
        )
    }

    private fun track(element: JsonElement, kind: MusicBrainzTrackKind): MusicBrainzTrack {
        val fields = element as? JsonObject ?: throw InvalidJsonRecord
        return MusicBrainzTrack(
            id = id(fields),
            kind = kind,
            number = fields["number"].optionalText(MAX_SHORT),
            position = MusicBrainzResponseParser.count(fields["position"]),
            title = fields["title"].optionalText(MAX_TEXT),
            credit = MusicBrainzCreditParser.credit(fields["artist-credit"]),
            lengthMillis = length(fields["length"]),
            recording = recording(fields["recording"].optionalObject() ?: throw InvalidJsonRecord)
        )
    }

    private fun id(fields: JsonObject): MusicBrainzId =
        MusicBrainzId.parse(fields["id"].optionalText(MAX_SHORT)) ?: throw InvalidJsonRecord

    /** Milliseconds; zero is no length. */
    private fun length(element: JsonElement?): Long? =
        MusicBrainzResponseParser.count(element)?.takeIf { it > 0 }?.toLong()
}

/** Artist credits, which releases, recordings and tracks state in the same form. */
internal object MusicBrainzCreditParser {
    private const val MAX_TEXT = MusicBrainzResponseParser.MAX_TEXT_FIELD_LENGTH

    /** Names with their join phrases. Null rather than partial if a name is missing or it is too long. */
    fun credit(element: JsonElement?): MusicBrainzArtistCredit? {
        val credits = element.optionalArray() ?: return null
        val text = StringBuilder()
        val names = mutableListOf<String>()
        for (entry in credits) {
            val fields = entry as? JsonObject ?: throw InvalidJsonRecord
            val name = fields["name"].optionalText(MAX_TEXT)
                ?: fields["artist"].optionalObject()?.get("name").optionalText(MAX_TEXT)
                ?: return null
            names += name
            text.append(name).append(joinPhrase(fields["joinphrase"]))
            if (text.length > MAX_TEXT) return null
        }
        return text.toString().takeUnless { it.isBlank() }?.let { MusicBrainzArtistCredit(it, names) }
    }

    /** Unlike other text, a join phrase that is only a space matters. */
    private fun joinPhrase(element: JsonElement?): String {
        val value = element.optionalPrimitive() ?: return ""
        if (!value.isString || value.content.length > MAX_TEXT || !OnlineCatalogText.isWellFormed(value.content)) {
            throw InvalidJsonRecord
        }
        return value.content
    }
}

/** These read their response on the transport's I/O thread. */
internal class MusicBrainzRecordingSearchReader(
    private val offset: Int,
    private val limit: Int
) : OnlineBodyReader<MusicBrainzRecordingSearchPage> {
    override fun read(body: InputStream, contentType: OnlineContentType): MusicBrainzRecordingSearchPage =
        MusicBrainzRecordingParser.parseSearch(body.readBytes(), contentType, offset, limit)
}

internal class MusicBrainzReleaseBrowseReader(
    private val offset: Int,
    private val limit: Int
) : OnlineBodyReader<MusicBrainzReleaseBrowsePage> {
    override fun read(body: InputStream, contentType: OnlineContentType): MusicBrainzReleaseBrowsePage =
        MusicBrainzRecordingParser.parseReleasePage(body.readBytes(), contentType, offset, limit)
}

internal class MusicBrainzReleaseTracksReader(
    private val expected: MusicBrainzId
) : OnlineBodyReader<MusicBrainzReleaseTracksLookup> {
    override fun read(body: InputStream, contentType: OnlineContentType): MusicBrainzReleaseTracksLookup =
        MusicBrainzRecordingParser.parseTracks(body.readBytes(), contentType, expected)
}
