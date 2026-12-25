package io.github.rsgarrido.sazanami.online.metadata

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineRetryAfter
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistCredit
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzMedium
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecording
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingCandidate
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingRelease
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingSearchQuery
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRelease
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseBrowsePage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseCandidate
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseGroup
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseLabel
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchQuery
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseTracks
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseTracksLookup
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrack
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackKind
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackMedium
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * Debug builds only: online metadata discovery is exercised with [SyntheticOnlineMetadataSource].
 * No release or benchmark build contains this file; theirs declares no source at all.
 */
internal object OnlineMetadataDevelopment {
    val source: OnlineMetadataSource? = SyntheticOnlineMetadataSource
}

/**
 * Made-up recordings, releases and tracks for exercising discovery and comparison. Nothing is sent
 * anywhere. Every call still runs inside the operation manager's metadata operation, so consent,
 * revocation and cancellation apply alike. The same request always has the same answer, and what
 * was typed is never echoed: a file tagged "Synthetic Song" by "Synthetic Artist" matches exactly.
 *
 * The search returns:
 * 1. the exact match (3:33), on three editions of one album and on a compilation;
 * 2. another artist's recording with the same title;
 * 3. a live recording;
 * 4. a remix;
 * 5. a recording that is on both discs of a two-disc release;
 * 6. a credit of three artists, on a release with two labels;
 * 7. a record stating only its title, on a release with a partial date and little else;
 * 8. an extended version whose length does not match;
 * 9. one whose releases cannot be used: answered with another release, no longer containing the
 *    recording, deleted, malformed, and very slow (8 s, to try cancelling).
 *
 * Releases are listed two at a time, however many are asked for. Include one of these tags in the
 * title to choose a search outcome: `#empty`, `#single`, `#many` (five at a time), `#offline`,
 * `#metered`, `#cooldown`, `#unavailable`, `#rejected`, `#malformed`, `#crash`, `#slow`.
 *
 * A search for albums has the same tags, and returns whole releases to match files with:
 * 1. "Synthetic Album" (four tracks: "Synthetic Track 1-1", "… 1-2", "Synthetic Song", "… 1-4"), its
 *    vinyl edition, its two-disc edition, and one in another order with a bonus track;
 * 2. a compilation with another artist for each track;
 * 3. two discs with a repeated title and a repeated recording, and another two-disc release;
 * 4. one that states little of its tracks, and a length that does not match "Synthetic Song";
 * 5. one of 495 tracks on five discs;
 * 6. the unusable ones: answered with another release, deleted, malformed, and very slow.
 */
internal object SyntheticOnlineMetadataSource : OnlineMetadataSource {
    override val sourceId: String = OnlineMetadataFeatureAvailability.SYNTHETIC_SOURCE_ID
    override val isSynthetic: Boolean = true
    override val developmentNoticeRes: Int = R.string.online_metadata_synthetic_notice

    private const val LATENCY_MILLIS = 700L
    private const val SLOW_LATENCY_MILLIS = 8_000L
    private const val RELEASES_PER_PAGE = 2
    private const val MANY_PER_PAGE = 5

    /** On one disc, so that no two tracks have the same identifier. */
    private const val MOST_TRACKS = 99
    private const val REPEATED_RECORDING = 190_001

    internal const val TITLE = "Synthetic Song"
    internal const val ARTIST = "Synthetic Artist"
    internal const val ALBUM = "Synthetic Album"

    // Identifiers in ranges real records do not use, so they can never be mistaken for them.
    private fun id(range: String, index: Int) = MusicBrainzId.parse("00000000-0000-4000-$range-%012d".format(Locale.ROOT, index))!!
    internal fun recordingId(index: Int) = id("9100", index)
    internal fun releaseId(index: Int) = id("9200", index)
    internal fun trackId(release: Int, medium: Int, position: Int) = id("9300", release * 10_000 + medium * 100 + position)
    private fun groupId(index: Int) = id("9400", index)

    private fun credit(vararg parts: String) =
        MusicBrainzArtistCredit(parts.joinToString(""), parts.filterIndexed { index, _ -> index % 2 == 0 })

    private val artist = credit(ARTIST)
    private val severalArtists = credit(ARTIST, " feat. ", "Synthetic Guest", " & ", "Synthetic Choir")
    private val various = credit("Various Artists")

    private val recordings: List<MusicBrainzRecording> = listOf(
        recording(1, TITLE, artist, 213_000L, firstReleased = "1998-10-05"),
        recording(2, TITLE, credit("Synthetic Namesake"), 187_000L, firstReleased = "2011"),
        recording(3, TITLE, artist, 265_000L, "live, 2001-06-30: Synthetic Hall", firstReleased = "2002-02"),
        recording(4, "$TITLE (Synthetic Remix)", artist, 298_000L, "remix", firstReleased = "1999-03-01"),
        recording(5, "Synthetic Refrain", artist, 214_000L, firstReleased = "2005"),
        recording(6, TITLE, severalArtists, 215_000L, firstReleased = "2007-09-14"),
        recording(7, TITLE, null, null),
        recording(8, TITLE, artist, 612_000L, "extended version", firstReleased = "1998-11-16"),
        recording(9, TITLE, artist, 213_500L, "synthetic releases that cannot be used")
    )

    /** A track of a release that only a search for albums lists. Places of one [recording] share it. */
    private class Listed(
        val title: String,
        val lengthMillis: Long?,
        val credit: MusicBrainzArtistCredit? = artist,
        val recording: Int? = null
    )

    /** One disc or side pair; [number] is how it prints a position. The tracks are made up unless [listed]. */
    private class Disc(
        val format: String?,
        val tracks: Int,
        val title: String? = null,
        val number: (Int) -> String = { it.toString() },
        val listed: List<Listed> = emptyList()
    ) {
        constructor(format: String?, vararg listed: Listed) : this(format, listed.size, listed = listed.toList())
    }

    /** Where a recording is on a release, and how the release presents it if not as the recording does. */
    private class Place(
        val recording: Int,
        val medium: Int,
        val position: Int,
        val title: String? = null,
        val credit: MusicBrainzArtistCredit? = null,
        val lengthMillis: Long? = null
    )

    private class Edition(
        val index: Int,
        val title: String,
        val credit: MusicBrainzArtistCredit?,
        val date: String?,
        val group: Int,
        val groupDetails: MusicBrainzReleaseGroup?,
        val discs: List<Disc>,
        val places: List<Place>,
        val country: String? = "XW",
        val status: String? = "Official",
        val disambiguation: String? = null,
        val labels: List<MusicBrainzReleaseLabel> = listOf(MusicBrainzReleaseLabel("Synthetic Label", "SYN-%03d".format(Locale.ROOT, index)))
    )

    private fun type(primary: String, vararg secondary: String, first: String?) =
        MusicBrainzReleaseGroup(primary, secondary.toList(), first)

    private val studioAlbum = type("Album", first = "1998-10-05")
    private val vinylNumbers = { position: Int -> if (position <= 2) "A$position" else "B${position - 2}" }

    private val editions: List<Edition> = listOf(
        Edition(1, ALBUM, artist, "1998-10-05", 1, studioAlbum, listOf(Disc("CD", 4)), listOf(Place(1, 1, 3)), country = "JP"),
        Edition(
            2, ALBUM, artist, "1998-11", 1, studioAlbum, listOf(Disc("12\" Vinyl", 4, number = vinylNumbers)),
            listOf(Place(1, 1, 3, lengthMillis = 211_000L)), country = "GB", disambiguation = "synthetic vinyl edition"
        ),
        Edition(
            3, "$ALBUM (Synthetic Anniversary Edition)", artist, "2018-10-05", 1, studioAlbum,
            listOf(Disc("CD", 4, "The Album"), Disc("CD", 3, "The Demos")), listOf(Place(1, 1, 3)),
            disambiguation = "synthetic remaster", labels = listOf(MusicBrainzReleaseLabel("Synthetic Reissues", "SYR-020"))
        ),
        Edition(4, "Synthetic Live", artist, "2002-02", 4, type("Album", "Live", first = "2002-02"), listOf(Disc("CD", 5)), listOf(Place(3, 1, 5))),
        Edition(
            5, "Synthetic Hits of the Nineties", various, "2003", 5, type("Album", "Compilation", first = "2003"),
            listOf(Disc("CD", 6)), listOf(Place(1, 1, 6, title = "$TITLE (single edit)", lengthMillis = 199_000L))
        ),
        Edition(6, "Synthetic Remixes", artist, "1999-03-01", 6, type("EP", "Remix", first = "1999-03-01"), listOf(Disc("CD", 3)), listOf(Place(4, 1, 1))),
        Edition(
            7, "Synthetic Box", artist, "2005", 7, type("Album", first = "2005"), listOf(Disc("CD", 3), Disc("CD", 4)),
            listOf(Place(5, 1, 2), Place(5, 2, 4, title = "Synthetic Refrain (reprise)"))
        ),
        Edition(
            8, "Synthetic Namesakes", credit("Synthetic Namesake"), "2011", 8, type("Album", first = "2011"),
            listOf(Disc("Digital Media", 3)), listOf(Place(2, 1, 1))
        ),
        Edition(
            9, "Synthetic Company", artist, "2007-09-14", 9, type("Album", first = "2007-09-14"), listOf(Disc("CD", 4)), listOf(Place(6, 1, 2)),
            labels = listOf(MusicBrainzReleaseLabel("Synthetic Label", "SYN-009"), MusicBrainzReleaseLabel("Synthetic Partner Records", "SPR-9"))
        ),
        Edition(
            10, "Synthetic Fragments", null, "1999-05", 10, null, listOf(Disc(null, 2)), listOf(Place(7, 1, 1)),
            country = null, status = null, labels = emptyList()
        ),
        Edition(11, TITLE, artist, "1998-11-16", 11, type("Single", first = "1998-11-16"), listOf(Disc("CD", 2)), listOf(Place(8, 1, 2))),
        unusable(12, "synthetic release that was replaced"),
        unusable(13, "synthetic release without the recording"),
        unusable(14, "synthetic release that was deleted"),
        unusable(15, "synthetic malformed release"),
        unusable(16, "synthetic very slow release"),
        Edition(
            17, "Synthetic Strangers", various, "2012", 17, type("Album", "Compilation", first = "2012"),
            listOf(
                Disc(
                    "CD",
                    Listed("Synthetic Morning", 201_000L, credit("Synthetic Duo")),
                    Listed("Synthetic Noon", 187_000L, credit("Synthetic Trio", " feat. ", "Synthetic Guest")),
                    Listed(TITLE, 199_000L, credit("Synthetic Namesake")),
                    Listed("Synthetic Evening", 240_000L, credit("Synthetic Choir")),
                    Listed("Synthetic Night (live)", 305_000L)
                )
            ),
            places = emptyList()
        ),
        Edition(
            18, "$ALBUM (Synthetic Tour Edition)", artist, "1999-06", 1, studioAlbum,
            listOf(
                Disc(
                    "CD",
                    Listed("Synthetic Track 1-2", 180_000L),
                    Listed("Synthetic Track 1-1", 180_000L),
                    Listed(TITLE, 213_000L),
                    Listed("Synthetic Track 1-4", 180_000L),
                    Listed("Synthetic Encore", 150_000L)
                )
            ),
            places = emptyList(), disambiguation = "synthetic edition in another order, with a bonus track"
        ),
        Edition(
            19, "Synthetic Variations", artist, "2009-02-01", 19, type("Album", first = "2009-02-01"),
            listOf(
                Disc(
                    "CD",
                    Listed("Synthetic Theme", 120_000L, recording = REPEATED_RECORDING),
                    Listed("Synthetic Interlude", 61_000L),
                    Listed("Synthetic Variation", 240_000L),
                    Listed("Synthetic Interlude", 61_500L)
                ),
                Disc(
                    "CD",
                    Listed("Synthetic Theme", 120_000L, recording = REPEATED_RECORDING),
                    Listed("Synthetic Interlude", 62_000L),
                    Listed("Synthetic Theme (reprise)", 75_000L)
                )
            ),
            places = emptyList()
        ),
        Edition(
            20, "Synthetic Outline", null, null, 20, null,
            listOf(Disc(null, Listed(TITLE, 480_000L), Listed("Synthetic Refrain", null, credit = null), Listed("[unknown]", null, credit = null))),
            places = emptyList(), country = null, status = null, labels = emptyList()
        ),
        Edition(
            21, "Synthetic Complete Works", artist, "2020-12", 21, type("Album", "Compilation", first = "2020-12"),
            List(5) { Disc("CD", MOST_TRACKS) }, places = emptyList(), disambiguation = "synthetic large box"
        )
    )

    /** What a search for albums lists, the best match first. */
    private val albums: List<Edition> = listOf(1, 2, 3, 18, 17, 19, 7, 20, 21, 12, 14, 15, 16).map { index -> editions.single { it.index == index } }

    private fun unusable(index: Int, description: String) = Edition(
        index, "Synthetic Trouble", artist, "2020", 12, type("Album", first = "2020"), listOf(Disc("CD", 2)),
        if (index == 13) emptyList() else listOf(Place(9, 1, 1)), disambiguation = description
    )

    /** Which releases a listing names for a recording; one of them turns out not to have it. */
    private fun editionsOf(recording: Int): List<Edition> =
        editions.filter { edition -> edition.places.any { it.recording == recording } || (recording == 9 && edition.index == 13) }

    override suspend fun findRecordings(
        operation: OnlineOperationScope,
        query: MusicBrainzRecordingSearchQuery,
        offset: Int
    ): OnlineCatalogResult<MusicBrainzRecordingSearchPage> {
        val text = query.title
        request(operation, text)?.let { return OnlineCatalogResult.Failed(it) }
        val matching = when {
            tag(text, "empty") -> emptyList()
            tag(text, "single") -> recordings.take(1)
            else -> recordings
        }
        val page = matching.drop(offset).take(if (tag(text, "many")) minOf(MANY_PER_PAGE, query.limit) else query.limit)
        val candidates = page.map { found ->
            val index = recordings.indexOf(found) + 1
            val releases = editionsOf(index).map {
                MusicBrainzRecordingRelease(releaseId(it.index), it.title, it.date, it.country, it.status, it.groupDetails)
            }
            MusicBrainzRecordingCandidate(found, releases, score = 101 - index)
        }
        return OnlineCatalogResult.Found(
            MusicBrainzRecordingSearchPage(candidates, matching.size, nextOffset(offset, page.size, matching.size), skippedRecords = 0)
        )
    }

    override suspend fun findReleases(
        operation: OnlineOperationScope,
        query: MusicBrainzReleaseSearchQuery,
        offset: Int
    ): OnlineCatalogResult<MusicBrainzReleaseSearchPage> {
        val text = query.title
        request(operation, text)?.let { return OnlineCatalogResult.Failed(it) }
        val matching = when {
            tag(text, "empty") -> emptyList()
            tag(text, "single") -> albums.take(1)
            else -> albums
        }
        val page = matching.drop(offset).take(if (tag(text, "many")) minOf(MANY_PER_PAGE, query.limit) else query.limit)
        val candidates = page.map { MusicBrainzReleaseCandidate(release(it), score = 100 - albums.indexOf(it)) }
        return OnlineCatalogResult.Found(
            MusicBrainzReleaseSearchPage(
                candidates, matching.size, skippedRecords = 0, truncated = false, nextOffset = nextOffset(offset, page.size, matching.size)
            )
        )
    }

    override suspend fun releasesOf(
        operation: OnlineOperationScope,
        recording: MusicBrainzId,
        offset: Int
    ): OnlineCatalogResult<MusicBrainzReleaseBrowsePage> {
        request(operation)
        val index = (1..recordings.size).firstOrNull { recordingId(it) == recording } ?: return OnlineCatalogResult.NotFound
        val all = editionsOf(index)
        val page = all.drop(offset).take(RELEASES_PER_PAGE)
        return OnlineCatalogResult.Found(
            MusicBrainzReleaseBrowsePage(page.map(::release), all.size, nextOffset(offset, page.size, all.size), skippedRecords = 0)
        )
    }

    override suspend fun tracksOf(
        operation: OnlineOperationScope,
        release: MusicBrainzId
    ): OnlineCatalogResult<MusicBrainzReleaseTracksLookup> {
        request(operation)
        val edition = editions.firstOrNull { releaseId(it.index) == release } ?: return OnlineCatalogResult.NotFound
        return when (edition.index) {
            12 -> OnlineCatalogResult.Found(MusicBrainzReleaseTracksLookup.DifferentRelease(releaseId(1)))
            14 -> OnlineCatalogResult.NotFound
            15 -> OnlineCatalogResult.Failed(OnlineCatalogFailure(OnlineCatalogFailureReason.MALFORMED_RESPONSE))
            else -> {
                if (edition.index == 16) delay(SLOW_LATENCY_MILLIS)
                operation.ensureAuthorized()
                val media = edition.discs.mapIndexed { index, disc -> medium(edition, index + 1, disc) }
                OnlineCatalogResult.Found(MusicBrainzReleaseTracksLookup.Matched(MusicBrainzReleaseTracks(release(edition), media)))
            }
        }
    }

    private fun nextOffset(offset: Int, received: Int, total: Int): Int? = (offset + received).takeIf { received > 0 && it < total }

    private fun recording(
        index: Int,
        title: String,
        credit: MusicBrainzArtistCredit?,
        lengthMillis: Long?,
        disambiguation: String? = null,
        firstReleased: String? = null
    ) = MusicBrainzRecording(recordingId(index), title, credit, lengthMillis, disambiguation, isVideo = false, firstReleaseDate = firstReleased)

    private fun release(edition: Edition) = MusicBrainzRelease(
        id = releaseId(edition.index),
        releaseGroupId = groupId(edition.group),
        title = edition.title,
        artistCredit = edition.credit?.text,
        date = edition.date,
        country = edition.country,
        status = edition.status,
        disambiguation = edition.disambiguation,
        labels = edition.labels,
        barcode = null,
        media = edition.discs.mapIndexed { index, disc -> MusicBrainzMedium(index + 1, disc.format, disc.tracks) },
        mediaCount = edition.discs.size,
        trackCount = edition.discs.sumOf { it.tracks },
        artwork = null,
        group = edition.groupDetails
    )

    private fun medium(edition: Edition, position: Int, disc: Disc) = MusicBrainzTrackMedium(
        position = position,
        title = disc.title,
        format = disc.format,
        trackCount = disc.tracks,
        tracks = (1..disc.tracks).map { track -> track(edition, position, disc, track) },
        listsEveryTrack = true
    )

    private fun track(edition: Edition, medium: Int, disc: Disc, position: Int): MusicBrainzTrack {
        val place = edition.places.firstOrNull { it.medium == medium && it.position == position }
        // The rest of the release, which no search for recordings lists.
        val ownRecording = edition.index * 10_000 + medium * 100 + position
        val listed = disc.listed.getOrNull(position - 1)
        val played = place?.let { recordings[it.recording - 1] }
            ?: listed?.let { recording(it.recording ?: ownRecording, it.title, it.credit, it.lengthMillis) }
            ?: recording(ownRecording, "Synthetic Track $medium-$position", edition.credit, 180_000L)
        return MusicBrainzTrack(
            id = trackId(edition.index, medium, position),
            kind = MusicBrainzTrackKind.REGULAR,
            number = disc.number(position),
            position = position,
            title = place?.title ?: played.title,
            credit = place?.credit ?: played.credit,
            lengthMillis = place?.lengthMillis ?: played.lengthMillis,
            recording = played
        )
    }

    /** Waits like a request would (cancellable), then reports the tagged failure, if any. */
    private suspend fun request(operation: OnlineOperationScope, text: String = ""): OnlineCatalogFailure? {
        requireMetadata(operation)
        operation.ensureAuthorized()
        delay(if (tag(text, "slow")) SLOW_LATENCY_MILLIS else LATENCY_MILLIS)
        operation.ensureAuthorized()
        if (tag(text, "crash")) error("Synthetic unexpected failure")
        val reason = when {
            tag(text, "offline") -> OnlineCatalogFailureReason.OFFLINE
            tag(text, "metered") -> OnlineCatalogFailureReason.NETWORK_RESTRICTED
            tag(text, "cooldown") -> OnlineCatalogFailureReason.RATE_LIMITED
            tag(text, "unavailable") -> OnlineCatalogFailureReason.PROVIDER_UNAVAILABLE
            tag(text, "rejected") -> OnlineCatalogFailureReason.INVALID_REQUEST
            tag(text, "malformed") -> OnlineCatalogFailureReason.MALFORMED_RESPONSE
            else -> return null
        }
        val retryAfter = if (reason == OnlineCatalogFailureReason.RATE_LIMITED) OnlineRetryAfter(30_000L) else null
        return OnlineCatalogFailure(reason, retryAfter = retryAfter)
    }

    private fun tag(text: String, name: String) = "#$name" in text.lowercase(Locale.ROOT)
}
