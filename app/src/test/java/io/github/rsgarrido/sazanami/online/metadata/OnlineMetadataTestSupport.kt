package io.github.rsgarrido.sazanami.online.metadata

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures
import io.github.rsgarrido.sazanami.data.AudioFileBaseline
import io.github.rsgarrido.sazanami.data.AudioFileRevision
import io.github.rsgarrido.sazanami.data.AudioMetadataFormat
import io.github.rsgarrido.sazanami.data.ReviewedEmbeddedMetadata
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.StoredMetadataField
import io.github.rsgarrido.sazanami.data.StoredMetadataValue
import io.github.rsgarrido.sazanami.data.StoredValuePlace
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistCredit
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
import java.util.concurrent.CopyOnWriteArrayList

/** Synthetic recordings, releases and local files for JVM tests. No real records or files. */
internal object OnlineMetadataFixtures {
    private fun id(kind: Int, number: Int) = MusicBrainzId.parse("%08d-0000-4000-8000-%012d".format(kind, number))!!
    fun recordingId(number: Int) = id(1, number)
    fun releaseId(number: Int) = id(2, number)
    fun trackId(number: Int) = id(3, number)

    fun credit(vararg parts: String) = MusicBrainzArtistCredit(parts.joinToString(""), parts.filterIndexed { index, _ -> index % 2 == 0 })

    fun recording(number: Int = 1, title: String = "Recording title", lengthMillis: Long? = 200_000L) =
        MusicBrainzRecording(recordingId(number), title, credit("Recording artist"), lengthMillis, null, null, null)

    fun candidate(number: Int = 1, lengthMillis: Long? = 200_000L, releases: List<MusicBrainzRecordingRelease> = emptyList()) =
        MusicBrainzRecordingCandidate(recording(number, lengthMillis = lengthMillis), releases, score = 100)

    fun recordings(vararg numbers: Int, total: Int = numbers.size, next: Int? = null) =
        OnlineCatalogResult.Found(MusicBrainzRecordingSearchPage(numbers.map { candidate(it) }, total, next, skippedRecords = 0))

    fun release(
        number: Int = 1,
        title: String = "Release title",
        artistCredit: String? = "Release artist",
        date: String? = "2018-10",
        labels: List<String?> = listOf("Label"),
        mediaCount: Int? = 2,
        group: MusicBrainzReleaseGroup? = MusicBrainzReleaseGroup("Album", emptyList(), "1998-10-05")
    ) = MusicBrainzRelease(
        id = releaseId(number), releaseGroupId = null, title = title, artistCredit = artistCredit, date = date, country = "JP",
        status = null, disambiguation = null, labels = labels.map { MusicBrainzReleaseLabel(it, "CAT-1") }, barcode = null,
        media = emptyList(), mediaCount = mediaCount, trackCount = null, artwork = null, group = group
    )

    fun releases(vararg numbers: Int, total: Int = numbers.size, next: Int? = null) =
        OnlineCatalogResult.Found(MusicBrainzReleaseBrowsePage(numbers.map { release(it) }, total, next, skippedRecords = 0))

    /** Releases found by a search for an album. */
    fun albums(vararg numbers: Int, total: Int = numbers.size, next: Int? = null) = OnlineCatalogResult.Found(
        MusicBrainzReleaseSearchPage(
            numbers.map { MusicBrainzReleaseCandidate(release(it), score = 100) }, total, skippedRecords = 0, truncated = false, nextOffset = next
        )
    )

    fun track(
        number: Int = 1,
        recording: Int = 1,
        position: Int? = number,
        printed: String? = "A$number",
        title: String? = "Track title",
        credit: MusicBrainzArtistCredit? = credit("Track artist", " feat. ", "Guest"),
        lengthMillis: Long? = 201_000L,
        kind: MusicBrainzTrackKind = MusicBrainzTrackKind.REGULAR
    ) = MusicBrainzTrack(trackId(number), kind, printed, position, title, credit, lengthMillis, recording(recording))

    fun medium(position: Int = 1, vararg tracks: MusicBrainzTrack, trackCount: Int? = 12, complete: Boolean = true) =
        MusicBrainzTrackMedium(position, title = null, format = "CD", trackCount = trackCount, tracks = tracks.toList(), listsEveryTrack = complete)

    fun tracks(vararg media: MusicBrainzTrackMedium, release: MusicBrainzRelease = release()) = MusicBrainzReleaseTracks(release, media.toList())

    fun lookup(vararg media: MusicBrainzTrackMedium, release: MusicBrainzRelease = release()) =
        OnlineCatalogResult.Found(MusicBrainzReleaseTracksLookup.Matched(tracks(*media, release = release)))

    fun baseline(digest: String = "reviewed") = AudioFileBaseline(AudioFileRevision(1_000L, 5_000L), metadataDigest = digest)

    fun reviewed(
        vararg values: Pair<ReviewedMetadataField, List<String>>,
        format: AudioMetadataFormat = AudioMetadataFormat.FLAC,
        baseline: AudioFileBaseline = baseline(),
        id3Version: Int? = null
    ) = reviewedStored(
        *values.map { (field, texts) -> field to StoredMetadataField(texts.map { StoredMetadataValue(it, StoredValuePlace.TAG) }) }.toTypedArray(),
        format = format, baseline = baseline, id3Version = id3Version
    )

    fun reviewedStored(
        vararg stored: Pair<ReviewedMetadataField, StoredMetadataField>,
        format: AudioMetadataFormat = AudioMetadataFormat.FLAC,
        baseline: AudioFileBaseline = baseline(),
        id3Version: Int? = null
    ) = ReviewedEmbeddedMetadata(mapOf(*stored), format, baseline, id3Version)

    /** A library song whose title and album the library made up of its file and folder. */
    fun song(durationMillis: Long = 200_500L): Song =
        AlbumArtworkFixtures.song(1, "Music/Private folder", album = "Private folder", title = "private file name", duration = durationMillis)
}

/** A scripted source that records every call; each answer can be replaced per test. */
internal class FakeOnlineMetadataSource(
    override val sourceId: String = MusicBrainzMetadataSource.SOURCE_ID,
    override val isSynthetic: Boolean = false
) : OnlineMetadataSource {
    val calls = CopyOnWriteArrayList<String>()
    val queries = CopyOnWriteArrayList<MusicBrainzRecordingSearchQuery>()
    val albumQueries = CopyOnWriteArrayList<MusicBrainzReleaseSearchQuery>()

    @Volatile var searchAlbums: suspend (MusicBrainzReleaseSearchQuery, Int) -> OnlineCatalogResult<MusicBrainzReleaseSearchPage> =
        { _, _ -> OnlineMetadataFixtures.albums(1, 2) }

    @Volatile var search: suspend (MusicBrainzRecordingSearchQuery, Int) -> OnlineCatalogResult<MusicBrainzRecordingSearchPage> =
        { _, _ -> OnlineMetadataFixtures.recordings(1, 2) }

    @Volatile var browse: suspend (MusicBrainzId, Int) -> OnlineCatalogResult<MusicBrainzReleaseBrowsePage> =
        { _, _ -> OnlineMetadataFixtures.releases(1, 2) }

    @Volatile var lookup: suspend (MusicBrainzId) -> OnlineCatalogResult<MusicBrainzReleaseTracksLookup> = { release ->
        val number = if (release == OnlineMetadataFixtures.releaseId(2)) 2 else 1
        OnlineMetadataFixtures.lookup(
            OnlineMetadataFixtures.medium(1, OnlineMetadataFixtures.track(1)), release = OnlineMetadataFixtures.release(number)
        )
    }

    override suspend fun findRecordings(operation: OnlineOperationScope, query: MusicBrainzRecordingSearchQuery, offset: Int):
        OnlineCatalogResult<MusicBrainzRecordingSearchPage> {
        calls += "search $offset"
        queries += query
        return search(query, offset)
    }

    override suspend fun findReleases(operation: OnlineOperationScope, query: MusicBrainzReleaseSearchQuery, offset: Int):
        OnlineCatalogResult<MusicBrainzReleaseSearchPage> {
        calls += "albums $offset"
        albumQueries += query
        return searchAlbums(query, offset)
    }

    override suspend fun releasesOf(operation: OnlineOperationScope, recording: MusicBrainzId, offset: Int):
        OnlineCatalogResult<MusicBrainzReleaseBrowsePage> {
        calls += "releases $offset"
        return browse(recording, offset)
    }

    override suspend fun tracksOf(operation: OnlineOperationScope, release: MusicBrainzId):
        OnlineCatalogResult<MusicBrainzReleaseTracksLookup> {
        calls += "tracks"
        return lookup(release)
    }
}
