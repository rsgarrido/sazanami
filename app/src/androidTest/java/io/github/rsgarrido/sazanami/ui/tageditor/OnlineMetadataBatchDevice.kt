package io.github.rsgarrido.sazanami.ui.tageditor

import android.net.Uri
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AudioFileBaseline
import io.github.rsgarrido.sazanami.data.AudioFileRevision
import io.github.rsgarrido.sazanami.data.AudioMetadataFormat
import io.github.rsgarrido.sazanami.data.BatchInterruptionStore
import io.github.rsgarrido.sazanami.data.BatchMetadataSlot
import io.github.rsgarrido.sazanami.data.BatchPostWriteStageResult
import io.github.rsgarrido.sazanami.data.EditableSongTags
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteGuard
import io.github.rsgarrido.sazanami.data.EmbeddedMetadataReview
import io.github.rsgarrido.sazanami.data.ReviewedEmbeddedMetadata
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.ReviewedTextFiles
import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.data.SettledWritePublisher
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.StoredMetadataField
import io.github.rsgarrido.sazanami.data.StoredMetadataValue
import io.github.rsgarrido.sazanami.data.StoredValuePlace
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.online.OnlineAccessPolicy
import io.github.rsgarrido.sazanami.online.OnlineConnectionRequest
import io.github.rsgarrido.sazanami.online.OnlineConsentPersistence
import io.github.rsgarrido.sazanami.online.OnlineConsentRecord
import io.github.rsgarrido.sazanami.online.OnlineDisclosure
import io.github.rsgarrido.sazanami.online.OnlineDownloadStaging
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineHttpConnector
import io.github.rsgarrido.sazanami.online.OnlineHttpExchange
import io.github.rsgarrido.sazanami.online.OnlineHttpTransport
import io.github.rsgarrido.sazanami.online.OnlineMetadataBatchHost
import io.github.rsgarrido.sazanami.online.OnlineMetadataBatchOpening
import io.github.rsgarrido.sazanami.online.OnlineNetworkConditions
import io.github.rsgarrido.sazanami.online.OnlineNetworkState
import io.github.rsgarrido.sazanami.online.OnlineOperationManager
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineProviderThrottle
import io.github.rsgarrido.sazanami.online.OnlineSearchCache
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFeatureAvailability
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchApplier
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchSelector
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanController
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanFileStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanGroup
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataSearchController
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatchDecision
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatchWorkflow
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatchWorkflowState
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatches
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistCredit
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecording
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingCandidate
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
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals

/**
 * The search for several songs with its real host, sessions and batches, so that a screen shows only
 * states the app can be in. Scripted are the provider's answers, what the files hold, and the writer:
 * nothing is requested, and no file is changed. That files are written as confirmed is for the JVM
 * tests, which write real ones.
 *
 * Song n of the library is "Library n", and its file holds "song n" by "Artist".
 */
internal class OnlineMetadataBatchDevice(
    private val root: File,
    /** The numbers of the songs, by the title of their album. */
    albums: Map<String, List<Int>> = mapOf("Album" to listOf(1, 2, 3, 4)),
    isAuthorized: Boolean = true,
    isAvailable: Boolean = true,
    needsAccess: Boolean = false,
    accessGroupSize: Int = 500
) {
    private val screen = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val process = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // --- Files ------------------------------------------------------------------------------------------

    val library: List<Song> = albums.flatMap { (album, numbers) -> numbers.map { song(it, album) } }

    private fun song(number: Int, album: String): Song {
        val file = File(root, "$number.flac").apply {
            parentFile?.mkdirs()
            writeText("Not music")
        }
        return Song(
            id = number.toLong(), title = "Library $number", artist = "Artist", album = album, trackNumber = number, duration = 180_000L,
            uri = Uri.parse("content://media/external_primary/audio/media/$number"), filePath = file.absolutePath,
            folderPath = "/storage/emulated/0/Music/$album", albumArtUri = null, volumeName = "external_primary", displayName = file.name
        )
    }

    private fun stored(text: String) = StoredMetadataField(listOf(StoredMetadataValue(text, StoredValuePlace.TAG)))

    private fun read(song: Song): EmbeddedMetadataReview {
        val revision = AudioFileRevision.of(File(song.filePath)) ?: return EmbeddedMetadataReview.Missing
        val held = mapOf(
            ReviewedMetadataField.TITLE to stored("song ${song.id}"), ReviewedMetadataField.ARTIST to stored("Artist"),
            ReviewedMetadataField.ALBUM to stored(song.album), ReviewedMetadataField.TRACK_NUMBER to stored("${song.id}")
        )
        val baseline = AudioFileBaseline(revision, metadataDigest = "reviewed")
        return EmbeddedMetadataReview.Read(ReviewedEmbeddedMetadata(held, AudioMetadataFormat.FLAC, baseline, null))
    }

    /** Records what it was to write, by the number of the song, and changes nothing. */
    class Writer : ReviewedTextFiles {
        val written = CopyOnWriteArrayList<Pair<Int, Map<ReviewedMetadataField, String>>>()

        /** Every write from this song on waits until this is changed, or the batch is stopped. */
        @Volatile var heldFrom = Int.MAX_VALUE

        /** What becomes of a song's file, where that is not to be written. */
        val results = HashMap<Int, ReviewedTextWriteResult>()

        override fun write(
            song: Song,
            values: Map<ReviewedMetadataField, String>,
            reviewed: AudioFileBaseline,
            guard: EmbeddedLyricsWriteGuard,
            onSettled: (AudioFileBaseline) -> Unit
        ): ReviewedTextWriteResult {
            val number = song.id.toInt()
            while (number >= heldFrom && guard.isCurrent()) Thread.sleep(5)
            if (!guard.isCurrent() || !guard.beginCommit()) return ReviewedTextWriteResult.CANCELLED
            written += number to values
            return results[number] ?: ReviewedTextWriteResult.WRITTEN
        }
    }

    val files = Writer()

    /** What comes of having the system read the changed files again. */
    @Volatile var scanned = BatchPostWriteStageResult.Success

    // --- Provider ---------------------------------------------------------------------------------------

    /**
     * Every search finds releases [MIXED] and [COMPLETE], and [OTHER] on the next page.
     *
     * - [MIXED] clearly has song 1, two tracks named like song 2, one named like song 3 of quite another length, and no song 4.
     * - [COMPLETE] has songs 1 to 4.
     * - [OTHER] has song 4 alone, which is what is found for any single song.
     */
    class Source : OnlineMetadataSource {
        val calls = CopyOnWriteArrayList<String>()
        override val sourceId: String = "synthetic"
        override val isSynthetic: Boolean = true
        override val developmentNoticeRes: Int = R.string.online_metadata_synthetic_notice

        override suspend fun findRecordings(operation: OnlineOperationScope, query: MusicBrainzRecordingSearchQuery, offset: Int):
            OnlineCatalogResult<MusicBrainzRecordingSearchPage> {
            calls += "recordings ${query.title}"
            val found = listOf(MusicBrainzRecordingCandidate(recording(4), emptyList(), 100))
            return OnlineCatalogResult.Found(MusicBrainzRecordingSearchPage(found, 1, null, skippedRecords = 0))
        }

        override suspend fun findReleases(operation: OnlineOperationScope, query: MusicBrainzReleaseSearchQuery, offset: Int):
            OnlineCatalogResult<MusicBrainzReleaseSearchPage> {
            calls += "releases ${query.title} by ${query.artist} from $offset"
            val page = if (offset == 0) listOf(MIXED, COMPLETE) else listOf(OTHER)
            return OnlineCatalogResult.Found(
                MusicBrainzReleaseSearchPage(
                    page.map { MusicBrainzReleaseCandidate(releaseOf(it), score = 100) }, 3, skippedRecords = 0, truncated = false,
                    nextOffset = if (offset == 0) 2 else null
                )
            )
        }

        override suspend fun releasesOf(operation: OnlineOperationScope, recording: MusicBrainzId, offset: Int):
            OnlineCatalogResult<MusicBrainzReleaseBrowsePage> {
            calls += "releases of recording"
            return OnlineCatalogResult.Found(MusicBrainzReleaseBrowsePage(listOf(releaseOf(OTHER)), 1, null, skippedRecords = 0))
        }

        override suspend fun tracksOf(operation: OnlineOperationScope, release: MusicBrainzId):
            OnlineCatalogResult<MusicBrainzReleaseTracksLookup> {
            val number = listOf(MIXED, COMPLETE, OTHER).single { releaseOf(it).id == release }
            calls += "tracks of $number"
            val tracks = when (number) {
                MIXED -> listOf(track(1, "Song 1"), track(3, "Song 3", 480_000L), track(5, "Song 2"), track(6, "Song 2"))
                COMPLETE -> (1..4).map { track(it, "Song $it") }
                else -> listOf(track(4, "Song 4"))
            }
            val medium = MusicBrainzTrackMedium(1, null, "CD", tracks.size, tracks, listsEveryTrack = true)
            return OnlineCatalogResult.Found(MusicBrainzReleaseTracksLookup.Matched(MusicBrainzReleaseTracks(releaseOf(number), listOf(medium))))
        }
    }

    val source = Source()

    // --- Online access ----------------------------------------------------------------------------------

    private class MemoryConsent(initial: OnlineConsentRecord) : OnlineConsentPersistence {
        private val stored = MutableStateFlow(initial)
        override val records = stored
        override suspend fun update(transform: (OnlineConsentRecord) -> OnlineConsentRecord): OnlineConsentRecord =
            transform(stored.value).let { it.copy(revision = stored.value.revision + 1) }.also { stored.value = it }
        override suspend fun reset(): OnlineConsentRecord = OnlineConsentRecord(revision = stored.value.revision + 1).also { stored.value = it }
    }

    val policy = OnlineAccessPolicy(
        MemoryConsent(
            OnlineConsentRecord(
                masterEnabled = true, enabledFeatures = if (isAuthorized) setOf(OnlineFeature.METADATA) else emptySet(),
                acknowledgedDisclosureVersion = OnlineDisclosure.CURRENT_VERSION, revision = 1L,
                acknowledgedFeatureDisclosures = mapOf(OnlineFeature.METADATA to OnlineFeature.METADATA.disclosureVersion)
            )
        ),
        screen
    ).also { runBlocking { withTimeout(5_000) { it.awaitLoadAttempt() } } }

    private val connector = object : OnlineHttpConnector {
        override fun prepare(request: OnlineConnectionRequest): OnlineHttpExchange = throw AssertionError("Nothing is requested here")
    }

    private val manager = OnlineOperationManager(
        policy = policy,
        transport = OnlineHttpTransport(policy, connector, OnlineNetworkConditions { OnlineNetworkState.UNKNOWN }),
        throttle = OnlineProviderThrottle(),
        searchCache = OnlineSearchCache(policy::isValid),
        stagingFactory = { OnlineDownloadStaging(File(root, "staging"), policy::isValid) },
        scope = screen
    )

    fun setAuthorized(authorized: Boolean) = runBlocking { policy.setFeatureEnabled(OnlineFeature.METADATA, authorized) }

    // --- Search and batches -----------------------------------------------------------------------------

    private val publisher = SettledWritePublisher(
        scope = process,
        scanFiles = { scanned },
        readTags = { songs -> songs.map { it to EditableSongTags("Title", "Artist", "Album", "1", "2001") } },
        invalidateLyrics = {},
        updateReferences = {},
        refreshStored = {},
        scanSettleMs = 0L
    )

    private val marks = object : BatchInterruptionStore {
        override fun interruptedOperationId(): String? = null
        override fun markActive(operationId: String) = Unit
        override fun clear(operationId: String) = Unit
    }

    private val availability =
        if (isAvailable) OnlineMetadataFeatureAvailability.Available(source) else OnlineMetadataFeatureAvailability.Unavailable
    private val discovery = OnlineMetadataPlanController(manager, source, screen, Dispatchers.IO, reviewTrack = ::read)
    private val batches = OnlineMetadataBatches()

    val host = OnlineMetadataBatchHost(
        availability = availability,
        policy = { policy },
        createWorkflow = { used ->
            OnlineMetadataBatchWorkflow(
                discovery = discovery,
                selector = OnlineMetadataBatchSelector(discovery, { library }, screen),
                single = OnlineMetadataSearchController(manager, used, screen, Dispatchers.IO, reviewTrack = ::read),
                applier = batches.obtain {
                    OnlineMetadataBatchApplier(
                        manager = manager, availability = availability, files = files, publisher = publisher, interruptions = marks,
                        needsAccess = { needsAccess }, slot = BatchMetadataSlot(), scope = process, allowsSynthetic = true,
                        accessGroupSize = accessGroupSize
                    )
                },
                scope = screen
            )
        },
        batches = batches,
        library = { library },
        libraryChanges = MutableStateFlow(0),
        hasUnsavedEdits = { false },
        scope = screen
    )

    // --- What a test skips the interface for --------------------------------------------------------------

    val session: OnlineMetadataBatchWorkflowState? get() = host.view.value?.session

    private fun group(index: Int): OnlinePlanGroup? = session?.discovery?.groups?.getOrNull(index)

    /** The numbers of the songs that have a track, with that track. */
    fun places(index: Int = 0): Map<Int, MusicBrainzId> = group(index)?.foundMatching?.files.orEmpty()
        .mapNotNull { file -> file.mapping?.let { file.target.mediaStoreId.toInt() to it.track } }.toMap()

    fun until(what: String, condition: () -> Boolean) {
        repeat(1_000) {
            if (condition()) return
            Thread.sleep(5)
        }
        throw AssertionError("Waited in vain: $what")
    }

    fun open() {
        assertEquals(OnlineMetadataBatchOpening.OPENED, runBlocking { host.openSongs(library) })
        until("The files are read") {
            session?.discovery?.groups?.let { groups ->
                groups.isNotEmpty() && groups.none { group -> group.files.any { it.status == OnlinePlanFileStatus.READING } }
            } == true
        }
    }

    /** Chooses [release] for the album at [index], which matches its songs. */
    fun match(release: Int = COMPLETE, index: Int = 0) {
        val id = checkNotNull(group(index)).id
        host.act { search(id, "Album", "Artist") }
        until("Releases are found") { group(index)?.releases is OnlineMetadataStep.Done }
        host.act { selectRelease(id, releaseOf(release).id) }
        until("Its songs are matched") { group(index)?.matching is OnlineMetadataStep.Done }
    }

    fun compare(release: Int = COMPLETE, index: Int = 0) {
        match(release, index)
        val id = checkNotNull(group(index)).id
        host.act { preparePlan(id) }
        until("Its songs are compared") { group(index)?.plan is OnlineMetadataPlanStatus.Ready }
    }

    /** Includes the songs with these [numbers], with everything that can be selected at once. */
    fun select(vararg numbers: Int) {
        val keys = library.filter { it.id.toInt() in numbers }.mapTo(HashSet()) { it.membershipKey() }
        host.act {
            setIncluded(keys, true)
            selectFields(keys, OnlineMetadataSelectionShortcut.ALL_AVAILABLE)
        }
        until("They are selected") { session?.selection?.written?.size == numbers.size }
    }

    /** Has exactly the songs with these [numbers] confirmed, with everything their review asks for. */
    fun confirm(vararg numbers: Int) {
        open()
        compare()
        select(*numbers)
        confirmSelected()
    }

    /** Has everything that is selected confirmed, with everything its review asks for. */
    fun confirmSelected() {
        host.act { review() }
        until("They are reviewed") { session?.decision is OnlineMetadataBatchDecision.Confirming }
        val review = (session?.decision as OnlineMetadataBatchDecision.Confirming).review
        host.act {
            review.required.forEach { acknowledge(review, it, true) }
            confirm(review)
        }
    }

    fun close() {
        screen.cancel()
        process.cancel()
        root.deleteRecursively()
    }

    companion object {
        const val MIXED = 1
        const val COMPLETE = 2
        const val OTHER = 3

        private fun id(kind: Int, number: Int) = MusicBrainzId.parse("%08d-0000-4000-8000-%012d".format(kind, number))!!
        fun trackId(number: Int) = id(3, number)
        private val credit = MusicBrainzArtistCredit("Artist", listOf("Artist"))

        private fun recording(number: Int) = MusicBrainzRecording(id(1, number), "Song $number", credit, 180_000L, null, null, null)

        /** Two dates and two labels, of which nothing but the user's choice takes one. */
        private fun releaseOf(number: Int) = MusicBrainzRelease(
            id = id(2, number), releaseGroupId = null, title = "Release $number", artistCredit = "Artist", date = "201$number-10",
            country = "JP", status = "Official", disambiguation = "edition $number",
            labels = listOf(MusicBrainzReleaseLabel("Label one", "SYN-1"), MusicBrainzReleaseLabel("Label two", "SYN-2")), barcode = null,
            media = emptyList(), mediaCount = 1, trackCount = null, artwork = null,
            group = MusicBrainzReleaseGroup("Album", emptyList(), "1998-10-05")
        )

        private fun track(number: Int, title: String, lengthMillis: Long = 180_000L) = MusicBrainzTrack(
            id(3, number), MusicBrainzTrackKind.REGULAR, "$number", number, title, credit, lengthMillis, recording(number)
        )
    }
}
