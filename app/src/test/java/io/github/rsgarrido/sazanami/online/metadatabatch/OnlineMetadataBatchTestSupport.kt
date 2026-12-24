package io.github.rsgarrido.sazanami.online.metadatabatch

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures
import io.github.rsgarrido.sazanami.data.ArtworkContainerFixtures
import io.github.rsgarrido.sazanami.data.ArtworkMetadataFileWriter
import io.github.rsgarrido.sazanami.data.BatchInterruptionStore
import io.github.rsgarrido.sazanami.data.BatchMetadataSlot
import io.github.rsgarrido.sazanami.data.BatchPostWriteStageResult
import io.github.rsgarrido.sazanami.data.EditableSongTags
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecovery
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteGuard
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteHooks
import io.github.rsgarrido.sazanami.data.EmbeddedMetadataReview
import io.github.rsgarrido.sazanami.data.EmbeddedMetadataReviewer
import io.github.rsgarrido.sazanami.data.LyricsAudioFixtures
import io.github.rsgarrido.sazanami.data.MetadataFileWriteLocks
import io.github.rsgarrido.sazanami.data.MetadataWriteTimings
import io.github.rsgarrido.sazanami.data.PlaybackFileUsage
import io.github.rsgarrido.sazanami.data.ReviewedEmbeddedMetadata
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.data.SettledWritePublisher
import io.github.rsgarrido.sazanami.data.ShownLibrary
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.TagEditorRepository
import io.github.rsgarrido.sazanami.data.resolveLibraryAlbums
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.metadata.FakeOnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFeatureAvailability
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.credit
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.release
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.releaseId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanController
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanFileStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanGroup
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanOpening
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistCredit
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRelease
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrack
import io.github.rsgarrido.sazanami.online.onlineClientTest
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** A provider's answer: [release] with exactly [tracks], on one disc. */
internal fun stated(vararg tracks: MusicBrainzTrack, release: MusicBrainzRelease = release()) =
    OnlineMetadataFixtures.lookup(OnlineMetadataFixtures.medium(1, *tracks), release = release)

internal fun statedTrack(number: Int, title: String = "Song $number", artist: MusicBrainzArtistCredit = credit("Artist")) =
    OnlineMetadataFixtures.track(number, recording = number, title = title, credit = artist, lengthMillis = 180_000L)

/**
 * A batch from a planning session into real generated files, through the metadata editors' journaled
 * writer and the publisher of settled writes. Only the provider's answers, the system's scan and the
 * library that is shown are scripted. No network, and temporary files only.
 *
 * File [flac] n holds "song n" and album "Album"; release 1 states "Song 1" to "Song 4" and release 2
 * "Song 11" to "Song 14", both on "Release title" by "Release artist".
 */
internal class OnlineMetadataBatchFixture(
    val env: OnlineClientTestEnvironment,
    root: File,
    source: OnlineMetadataSource,
    allowsSynthetic: Boolean,
    accessGroupSize: Int,
    needsAccess: (Song) -> Boolean
) {
    val music = File(root, "music").apply { mkdirs() }
    val work = File(root, "work").apply { mkdirs() }

    /** Of the interface the files are planned in, and of the process. */
    val screen = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val process = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // --- Files ------------------------------------------------------------------------------------------

    /** Called with the file once its private copy was verified, once it was written, and before it is restored. */
    @Volatile var beforeCommit: (File) -> Unit = {}
    @Volatile var afterCommit: (File) -> Unit = {}
    @Volatile var beforeRestore: (File) -> Unit = {}
    val commits = AtomicInteger()
    val playback = PlaybackFileUsage()
    private val hooks = object : EmbeddedLyricsWriteHooks {
        override fun beforePreCommitCheck(original: File) = beforeCommit(original)
        override fun afterCommit(original: File) {
            commits.incrementAndGet()
            this@OnlineMetadataBatchFixture.afterCommit(original)
        }
        override fun beforeRestore(original: File) = this@OnlineMetadataBatchFixture.beforeRestore(original)
    }
    private val files = TagEditorRepository(
        EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)::isPending,
        ArtworkMetadataFileWriter(work, hooks, playback)
    ).reviewedTextFiles()

    fun flac(number: Int, vararg others: Pair<String, String>): File = LyricsAudioFixtures.flac(
        music, "$number.flac",
        comments = listOf(
            "TITLE" to "song $number", "ARTIST" to "Artist", "ALBUM" to "Album", "TRACKNUMBER" to "$number", "LYRICS" to "Kept lyrics"
        ) + others
    )

    private fun id3(version: Int, number: Int) = listOf(
        LyricsAudioFixtures.id3Text(version, "TIT2", "song $number"),
        LyricsAudioFixtures.id3Text(version, "TPE1", "Artist"),
        LyricsAudioFixtures.id3Text(version, "TALB", "Album"),
        LyricsAudioFixtures.id3Text(version, "TRCK", "$number"),
        LyricsAudioFixtures.id3Uslt(version, "eng", "", "Kept lyrics"),
        LyricsAudioFixtures.id3Apic(version, LyricsAudioFixtures.ARTWORK)
    )

    fun mp3(number: Int, version: Int = 3): File =
        LyricsAudioFixtures.mp3(music, "$number.mp3", version = version, frames = id3(version, number), id3v1 = false)

    fun ogg(number: Int): File = ArtworkContainerFixtures.oggVorbis(
        music, "$number.ogg",
        comments = listOf(
            "TITLE=song $number", "ARTIST=Artist", "ALBUM=Album", "TRACKNUMBER=$number", "LYRICS=Kept lyrics",
            ArtworkContainerFixtures.vorbisPicture(LyricsAudioFixtures.ARTWORK)
        )
    )

    fun wav(number: Int): File =
        ArtworkContainerFixtures.wav(music, "$number.wav", id3 = ArtworkContainerFixtures.id3Tag(id3(3, number)), info = null)

    fun aiff(number: Int): File =
        ArtworkContainerFixtures.aiff(music, "$number.aiff", id3 = ArtworkContainerFixtures.id3Tag(id3(3, number)))

    /** Its title and artist are the fixture's own; see [LyricsAudioFixtures.m4a]. */
    fun m4a(number: Int): File = LyricsAudioFixtures.m4a(music, "$number.m4a", lyrics = listOf("Kept lyrics"))

    /** Library song [number]; the library's own text is of no concern to what is written. */
    fun song(number: Int, file: File = flac(number), folder: String = "One"): Song = AlbumArtworkFixtures.song(
        number.toLong(), "Music/$folder", album = "Album", title = "Library title $number", duration = 180_000L
    ).copy(filePath = file.absolutePath)

    fun read(number: Int): ReviewedEmbeddedMetadata =
        (EmbeddedMetadataReviewer.review(File(songOf(number).filePath)) as EmbeddedMetadataReview.Read).metadata

    fun valuesOf(number: Int, field: ReviewedMetadataField): List<String> = read(number).valuesOf(field)

    /** Changes the artist in a [flac] file behind the app's back: neither its size nor its time tells. */
    fun changeUnnoticed(number: Int) {
        val file = File(songOf(number).filePath)
        val modified = file.lastModified()
        val content = String(file.readBytes(), Charsets.ISO_8859_1)
        assertTrue("ARTIST=Artist" in content)
        file.writeBytes(content.replace("ARTIST=Artist", "ARTIST=Others").toByteArray(Charsets.ISO_8859_1))
        assertTrue(file.setLastModified(modified))
        originals[number] = file.readBytes()
    }

    /** Leaves an earlier write to the file of [song] unsettled. */
    fun leaveUnsettled(song: Song) {
        val guard = object : EmbeddedLyricsWriteGuard {
            override fun isCurrent() = true
            override fun beginCommit() = true
        }
        val reviewed = (EmbeddedMetadataReviewer.review(File(song.filePath)) as EmbeddedMetadataReview.Read).metadata.baseline
        failWrites()
        assertEquals(
            ReviewedTextWriteResult.RECOVERY_REQUIRED, files.write(song, mapOf(ReviewedMetadataField.PUBLISHER to "Earlier"), reviewed, guard)
        )
        afterCommit = {}
        beforeRestore = {}
        commits.set(0)
    }

    /** From now on, writing a file that [matches] fails after its bytes were written; [restores] whether they can be written back. */
    fun failWrites(restores: Boolean = false, matches: (File) -> Boolean = { true }) {
        afterCommit = { if (matches(it)) throw IOException("Synthetic") }
        beforeRestore = { if (!restores && matches(it)) throw IOException("Synthetic") }
    }

    // --- Library ----------------------------------------------------------------------------------------

    @Volatile var library: List<Song> = emptyList()

    /** The bytes each file had when it was planned. */
    val originals = HashMap<Int, ByteArray>()

    fun songOf(number: Int): Song = library.single { it.id == number.toLong() }

    fun assertUntouched(vararg numbers: Int) = numbers.forEach { number ->
        assertArrayEquals("File $number", originals.getValue(number), File(songOf(number).filePath).readBytes())
    }

    /** The library as an interface shows it. */
    inner class Shown : ShownLibrary {
        @Volatile override var isOpen = true
        val recoveries = AtomicInteger()

        override suspend fun refresh(songs: List<Song>) {
            refreshed += numbersOf(songs)
            whileRefreshing()
        }

        override fun onFilesSettled(paths: List<String>) = Unit

        override fun offerRecovery() {
            recoveries.incrementAndGet()
        }
    }

    /** What was published, by the numbers of the songs: one entry for each scan and each refresh. */
    val scanned = CopyOnWriteArrayList<List<Int>>()
    val refreshed = CopyOnWriteArrayList<List<Int>>()
    val storedRefreshes = AtomicInteger()
    val referenced = CopyOnWriteArrayList<Int>()
    val lyricsRead = CopyOnWriteArrayList<Int>()
    @Volatile var whileScanning: suspend () -> BatchPostWriteStageResult = { BatchPostWriteStageResult.Success }
    @Volatile var whileRefreshing: suspend () -> Unit = {}
    val shown = Shown()

    private fun numbersOf(songs: List<Song>): List<Int> = songs.map { it.id.toInt() }

    private val publisher = SettledWritePublisher(
        scope = process,
        scanFiles = { paths ->
            scanned += paths.map { path -> library.single { it.filePath == path }.id.toInt() }
            whileScanning()
        },
        readTags = { songs -> songs.map { it to EditableSongTags("Title", "Artist", "Album", "1", "2001") } },
        invalidateLyrics = { song -> lyricsRead += song.id.toInt() },
        updateReferences = { edited -> referenced += edited.map { (song, _) -> song.id.toInt() } },
        refreshStored = { storedRefreshes.incrementAndGet() },
        scanSettleMs = 0L
    ).also { it.attach(shown) }

    // --- Batches ----------------------------------------------------------------------------------------

    /** The mark of a batch under way, and everything that was done with it. */
    class Marks : BatchInterruptionStore {
        @Volatile var active: String? = null
        @Volatile var refuses = false
        val log = CopyOnWriteArrayList<String>()
        override fun interruptedOperationId(): String? = active
        override fun markActive(operationId: String) {
            if (refuses) throw IOException("Synthetic")
            active = operationId
            log += "mark $operationId"
        }

        override fun clear(operationId: String) {
            if (active == operationId) active = null
            log += "clear $operationId"
        }
    }

    val marks = Marks()
    val timed = CopyOnWriteArrayList<MetadataWriteTimings>()

    /** Of the process, and so of the metadata editor's batches as well. */
    val slot = BatchMetadataSlot()

    /** Called when a confirmation was found to hold, right before its batch begins. */
    @Volatile var beforeBatch: () -> Unit = {}
    private val ids = AtomicInteger()
    val discovery = OnlineMetadataPlanController(env.manager, source, screen, Dispatchers.IO)
    val selector = OnlineMetadataBatchSelector(discovery, { library }, screen)
    val applier = OnlineMetadataBatchApplier(
        manager = env.manager,
        availability = OnlineMetadataFeatureAvailability.Available(source),
        files = files,
        publisher = publisher,
        interruptions = marks,
        needsAccess = needsAccess,
        slot = slot,
        scope = process,
        allowsSynthetic = allowsSynthetic,
        ioDispatcher = Dispatchers.IO,
        accessGroupSize = accessGroupSize,
        newId = {
            beforeBatch()
            "batch-${ids.incrementAndGet()}"
        },
        onTimed = { timed += it }
    )

    val groups: List<OnlinePlanGroup> get() = discovery.state.value.groups

    fun group(id: Long): OnlinePlanGroup = groups.single { it.id == id }

    /** Opens [songs], which are the library, and plans each group of them with one of [releases], in order. */
    suspend fun plan(
        vararg songs: Song,
        releases: List<MusicBrainzId> = listOf(releaseId(1), releaseId(2)),
        title: String = "Album"
    ) {
        library = songs.toList()
        songs.forEach { originals[it.id.toInt()] = File(it.filePath).readBytes() }
        assertEquals(OnlinePlanOpening.OPENED, discovery.openSongs(library, resolveLibraryAlbums(library)))
        env.eventually { groups.none { group -> group.files.any { it.status == OnlinePlanFileStatus.READING } } }
        groups.map { it.id }.zip(releases).forEach { (id, release) ->
            assertTrue(discovery.search(id, title, "Artist"))
            env.eventually { group(id).releases is OnlineMetadataStep.Done }
            assertTrue(discovery.selectRelease(id, release))
            env.eventually { group(id).matching is OnlineMetadataStep.Done }
            preparePlan(id)
        }
    }

    suspend fun preparePlan(id: Long = groups.first().id) {
        assertTrue(discovery.preparePlan(id))
        env.eventually { group(id).plan is OnlineMetadataPlanStatus.Ready }
    }

    fun chosen(number: Int): OnlineMetadataBatchSong =
        selector.current().songs.single { it.entry.target.mediaStoreId == number.toLong() }

    fun key(number: Int): String = chosen(number).key

    fun keys(vararg numbers: Int): Set<String> = numbers.mapTo(LinkedHashSet(), ::key)

    fun proposals(number: Int, field: ReviewedMetadataField) = chosen(number).comparison.fields.single { it.field == field }.proposals

    /** Selects the first proposal for each of [fields] of song [number], and includes it. */
    fun select(number: Int, vararg fields: ReviewedMetadataField) {
        selector.setIncluded(keys(number), true)
        fields.forEach { field ->
            val proposal = proposals(number, field).first()
            assertTrue("$number $field: ${proposal.problem}", selector.setSelected(key(number), proposal, true))
        }
    }

    fun selectTitles(vararg numbers: Int) = numbers.forEach { select(it, ReviewedMetadataField.TITLE) }

    suspend fun review(): OnlineMetadataBatchReview {
        val outcome = applier.review(selector)
        assertTrue("Expected a review, got $outcome", outcome is OnlineMetadataBatchReviewOutcome.Ready)
        return (outcome as OnlineMetadataBatchReviewOutcome.Ready).review
    }

    suspend fun problem(): OnlineMetadataBatchProblem {
        val outcome = applier.review(selector)
        assertTrue("Expected no review", outcome is OnlineMetadataBatchReviewOutcome.NotReviewed)
        return (outcome as OnlineMetadataBatchReviewOutcome.NotReviewed).problem
    }

    /** Confirms [review] with everything accepted that it asks for; returns the id of the batch. */
    fun confirm(review: OnlineMetadataBatchReview): String {
        val confirmed = applier.confirm(review, review.required)
        assertTrue("Expected a batch, got $confirmed", confirmed is OnlineMetadataBatchConfirmation.Accepted)
        return (confirmed as OnlineMetadataBatchConfirmation.Accepted).id
    }

    /** What became of the last batch, once that is known. */
    suspend fun report(): OnlineMetadataBatchReport {
        env.eventually { (applier.state.value as? OnlineMetadataBatchState.Ended)?.isRefreshing == false }
        return (applier.state.value as OnlineMetadataBatchState.Ended).report
    }

    /** Confirms everything that is selected, and waits for what becomes of it. */
    suspend fun apply(): OnlineMetadataBatchReport {
        confirm(review())
        return report()
    }

    fun outcomes(report: OnlineMetadataBatchReport): Map<Int, OnlineMetadataBatchOutcome> =
        report.files.associate { it.song.id.toInt() to it.outcome }

    /** The number of [file], as the functions that make files name them. */
    fun numberOf(file: File): Int = file.nameWithoutExtension.toInt()

    fun setAccess(enabled: Boolean) = runBlocking { env.policy.setFeatureEnabled(OnlineFeature.METADATA, enabled) }

    /** For the thread that writes. */
    fun waitFor(condition: () -> Boolean) {
        repeat(600) {
            if (condition()) return
            Thread.sleep(5)
        }
        throw AssertionError("Waited in vain")
    }

    fun close() {
        screen.cancel()
        process.cancel()
    }
}

/** A provider that states what [OnlineMetadataBatchFixture] says. */
internal fun batchSource(sourceId: String? = null): FakeOnlineMetadataSource {
    val source = if (sourceId == null) FakeOnlineMetadataSource() else FakeOnlineMetadataSource(sourceId, isSynthetic = true)
    source.lookup = { id ->
        if (id == releaseId(2)) stated(*Array(4) { statedTrack(it + 11) }, release = release(2))
        else stated(*Array(4) { statedTrack(it + 1) })
    }
    return source
}

internal fun batchTest(
    root: File,
    source: OnlineMetadataSource = batchSource(),
    allowsSynthetic: Boolean = false,
    accessGroupSize: Int = 500,
    needsAccess: (Song) -> Boolean = { false },
    block: suspend OnlineMetadataBatchFixture.() -> Unit
) = onlineClientTest(root, record = consented(setOf(OnlineFeature.METADATA))) { env ->
    val fixture = OnlineMetadataBatchFixture(env, root, source, allowsSynthetic, accessGroupSize, needsAccess)
    try {
        fixture.block()
        assertTrue("Nothing was sent", env.connector.requests.isEmpty())
    } finally {
        fixture.close()
    }
}
