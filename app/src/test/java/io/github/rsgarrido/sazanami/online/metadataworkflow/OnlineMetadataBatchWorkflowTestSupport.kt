package io.github.rsgarrido.sazanami.online.metadataworkflow

import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.online.OnlineMetadataBatchHost
import io.github.rsgarrido.sazanami.online.OnlineMetadataBatchOpening
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFeatureAvailability
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposal
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchAccess
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchFixture
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchReport
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchReview
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchSong
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchState
import io.github.rsgarrido.sazanami.online.metadatabatch.batchSource
import io.github.rsgarrido.sazanami.online.metadatabatch.batchTest
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineAlbumMatching
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanFileStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanGroup
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineLocalTrackStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataComparisonStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataSearchController
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals

/**
 * The host for several songs with its real sessions, workflow and batches, over the files, the writer
 * and the scripted library of [files]. What the interface does is done here through the host alone.
 */
internal class OnlineMetadataBatchWorkflowFixture(val files: OnlineMetadataBatchFixture, source: OnlineMetadataSource) {
    val created = AtomicInteger()

    /** Counted up for every change of the library that the app would tell the host of. */
    val libraryChanges = MutableStateFlow(0)
    @Volatile var hasUnsavedEdits = false

    /** Of this test's process. */
    val batches = OnlineMetadataBatches()
    private lateinit var made: OnlineMetadataBatchWorkflow
    private val availability = OnlineMetadataFeatureAvailability.Available(source)

    val host: OnlineMetadataBatchHost = hostOf(files.screen) { used, scope ->
        created.incrementAndGet()
        OnlineMetadataBatchWorkflow(
            discovery = files.discovery,
            selector = files.selector,
            single = OnlineMetadataSearchController(files.env.manager, used, scope, Dispatchers.IO),
            applier = batches.obtain { files.applier },
            scope = scope
        ).also { made = it }
    }

    /** A host with this process's batches, as another ViewModel would have it. */
    fun hostOf(
        scope: CoroutineScope,
        createWorkflow: (OnlineMetadataSource, CoroutineScope) -> OnlineMetadataBatchWorkflow = { _, _ -> error("Nothing is opened") }
    ) = OnlineMetadataBatchHost(
        availability = availability,
        policy = { files.env.policy },
        createWorkflow = { used -> createWorkflow(used, scope) },
        batches = batches,
        library = { files.library },
        libraryChanges = libraryChanges,
        hasUnsavedEdits = { hasUnsavedEdits },
        scope = scope
    )

    // --- Library ---------------------------------------------------------------------------------------

    /** Makes [songs] the library. */
    fun shelve(vararg songs: Song) {
        files.library = songs.toList()
        songs.forEach { files.originals[it.id.toInt()] = File(it.filePath).readBytes() }
        libraryChanges.value++
    }

    /** What a refresh of the library does to song [number] once its file was written. */
    fun retitle(vararg numbers: Int) {
        files.library = files.library.map { if (it.id.toInt() in numbers) it.copy(title = "Read again ${it.id}") else it }
        libraryChanges.value++
    }

    fun key(number: Int): String = files.songOf(number).membershipKey()
    fun keys(vararg numbers: Int): Set<String> = numbers.mapTo(LinkedHashSet(), ::key)

    // --- Session ----------------------------------------------------------------------------------------

    val current: OnlineMetadataBatchWorkflowState? get() = made.state.value
    val state: OnlineMetadataBatchWorkflowState get() = checkNotNull(current) { "No search is open" }
    val view: OnlineMetadataBatchView? get() = host.view.value

    fun group(index: Int = 0): OnlinePlanGroup = state.discovery.groups[index]
    fun matching(index: Int = 0): OnlineAlbumMatching = (group(index).matching as OnlineMetadataStep.Done).value

    /** The track each song of the group has, by their numbers. */
    fun places(index: Int = 0): Map<Int, MusicBrainzId?> =
        matching(index).files.associate { it.target.mediaStoreId.toInt() to it.mapping?.track }

    fun song(number: Int): OnlineMetadataBatchSong = state.selection.songs.single { it.key == key(number) }

    suspend fun until(condition: (OnlineMetadataBatchWorkflowState) -> Boolean): OnlineMetadataBatchWorkflowState {
        var met: OnlineMetadataBatchWorkflowState? = null
        files.env.eventually { current?.takeIf(condition)?.also { met = it } != null }
        return met!!
    }

    suspend fun untilShown(condition: (OnlineMetadataBatchView?) -> Boolean) = files.env.eventually { condition(view) }

    fun act(action: OnlineMetadataBatchWorkflow.() -> Unit) = host.act(action)

    private suspend fun awaitRead() {
        until { state -> state.discovery.groups.none { group -> group.files.any { it.status == OnlinePlanFileStatus.READING } } }
    }

    suspend fun open(vararg numbers: Int) {
        assertEquals(OnlineMetadataBatchOpening.OPENED, host.openSongs(numbers.map(files::songOf)))
        awaitRead()
    }

    suspend fun openAlbum(key: String) {
        assertEquals(OnlineMetadataBatchOpening.OPENED, host.openAlbum(key))
        awaitRead()
    }

    suspend fun search(index: Int = 0) {
        act { search(group(index).id, "Album", "Artist") }
        until { it.discovery.groups[index].releases is OnlineMetadataStep.Done }
    }

    suspend fun choose(index: Int = 0, release: Int = 1) {
        act { selectRelease(group(index).id, OnlineMetadataFixtures.releaseId(release)) }
        until { it.discovery.groups[index].matching is OnlineMetadataStep.Done }
    }

    suspend fun compare(index: Int = 0) {
        act { preparePlan(group(index).id) }
        until { it.discovery.groups[index].plan is OnlineMetadataPlanStatus.Ready }
    }

    /** Everything up to the comparison, for each album of the open songs with the release of the same number. */
    suspend fun planAll() = state.discovery.groups.indices.forEach { index ->
        search(index)
        choose(index, index + 1)
        compare(index)
    }

    suspend fun plan(vararg numbers: Int) {
        open(*numbers)
        planAll()
    }

    fun proposal(number: Int, field: ReviewedMetadataField): OnlineMetadataProposal =
        song(number).comparison.fields.single { it.field == field }.proposals.first()

    /** Includes the songs with their new titles. */
    fun selectTitles(vararg numbers: Int) = act {
        setIncluded(keys(*numbers), true)
        numbers.forEach { setSelected(key(it), proposal(it, ReviewedMetadataField.TITLE), true) }
    }

    // --- One song alone ----------------------------------------------------------------------------------

    /** Finds song [number] by itself: recording [recording] on release [release]. Nothing is used of it yet. */
    suspend fun lookUp(number: Int, recording: Int, release: Int) {
        act { lookUp(key(number)) }
        until { it.lookup?.session?.local is OnlineLocalTrackStatus.Ready }
        act { searchSong("Title", "Artist", null) }
        until { it.lookup?.session?.recordings is OnlineMetadataStep.Done }
        act { selectRecording(OnlineMetadataFixtures.recordingId(recording)) }
        until { it.lookup?.session?.releases is OnlineMetadataStep.Done }
        act { selectReleaseOfRecording(OnlineMetadataFixtures.releaseId(release)) }
        until { it.lookup?.session?.tracks is OnlineMetadataStep.Done }
        act { selectTrack(OnlineMetadataFixtures.trackId(recording)) }
        until { it.lookup?.session?.comparison is OnlineMetadataComparisonStatus.Ready }
    }

    // --- Review and batch --------------------------------------------------------------------------------

    val confirming: OnlineMetadataBatchDecision.Confirming get() = state.decision as OnlineMetadataBatchDecision.Confirming

    suspend fun review(): OnlineMetadataBatchReview {
        act { review() }
        return (until { it.decision is OnlineMetadataBatchDecision.Confirming }.decision as OnlineMetadataBatchDecision.Confirming).review
    }

    /** Accepts everything [review] asks for, and confirms it. */
    fun confirm(review: OnlineMetadataBatchReview) = act {
        review.required.forEach { acknowledge(review, it, true) }
        confirm(review)
    }

    /** What became of the last batch, once its search knows of it as well if it is still open. */
    suspend fun report(): OnlineMetadataBatchReport {
        val report = files.report()
        val written = report.files.filter { it.outcome == OnlineMetadataBatchOutcome.WRITTEN }.map { it.song.membershipKey() }
        files.env.eventually { current?.written?.containsAll(written) != false }
        return report
    }

    val access: OnlineMetadataBatchAccess get() = (batches.current as OnlineMetadataBatchState.AwaitingAccess).access

    /** Takes the open request to the system as a screen does, and returns its answer; which songs it was for. */
    fun answer(granted: Boolean): List<Int> {
        val asked = access
        val songs = host.takeAccessRequest(asked.id, asked.group)
        host.onAccessResult(asked.id, asked.group, granted)
        return songs.orEmpty().map { it.id.toInt() }
    }
}

internal fun batchWorkflowTest(
    root: File,
    source: OnlineMetadataSource = batchSource(),
    accessGroupSize: Int = 500,
    needsAccess: (Song) -> Boolean = { false },
    allowsSynthetic: Boolean = false,
    block: suspend OnlineMetadataBatchWorkflowFixture.() -> Unit
) = batchTest(root, source, allowsSynthetic, accessGroupSize, needsAccess) { OnlineMetadataBatchWorkflowFixture(this, source).block() }
