package io.github.rsgarrido.sazanami.online.metadataworkflow

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures
import io.github.rsgarrido.sazanami.data.ArtworkMetadataFileWriter
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecovery
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteHooks
import io.github.rsgarrido.sazanami.data.EmbeddedMetadataReview
import io.github.rsgarrido.sazanami.data.EmbeddedMetadataReviewer
import io.github.rsgarrido.sazanami.data.LyricsAudioFixtures
import io.github.rsgarrido.sazanami.data.MetadataFileWriteLocks
import io.github.rsgarrido.sazanami.data.PlaybackFileUsage
import io.github.rsgarrido.sazanami.data.ReviewedEmbeddedMetadata
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.TagEditorRepository
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineMetadataOpening
import io.github.rsgarrido.sazanami.online.OnlineMetadataSearchHost
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFeatureAvailability
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposal
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationReview
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplier
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineLocalTrackStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataSearchController
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import io.github.rsgarrido.sazanami.online.onlineClientTest
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.rules.TemporaryFolder

/** A file with a repeated title, and with values that no proposal concerns. */
internal fun taggedFlac(directory: File): File = LyricsAudioFixtures.flac(
    directory,
    comments = listOf(
        "TITLE" to "Old title", "TITLE" to "Older title", "ARTIST" to "Old artist", "ALBUM" to "Kept album",
        "TRACKNUMBER" to "7", "TRACKTOTAL" to "9", "DATE" to "1998", "LYRICS" to "Kept lyrics"
    )
)

/**
 * The host with a real session, workflow and applier, writing a generated file through the metadata
 * editors' journaled commit. Only the provider is scripted, and no request leaves the machine.
 */
internal class OnlineMetadataWorkflowFixture(
    val env: OnlineClientTestEnvironment,
    private val work: File,
    val file: File,
    source: OnlineMetadataSource,
    asksForAccess: Boolean
) {
    /** The ViewModel's scope, and the one of the process that outlives it. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val outliving = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** What happens while the private copy is prepared, after the file was written, and before it is restored. */
    @Volatile var whilePreparing: () -> Unit = {}
    @Volatile var afterCommit: () -> Unit = {}
    @Volatile var beforeRestore: () -> Unit = {}
    val playback = PlaybackFileUsage()
    private val hooks = object : EmbeddedLyricsWriteHooks {
        override fun afterStagedWrite(staged: File) = whilePreparing()
        override fun afterCommit(original: File) = afterCommit.invoke()
        override fun beforeRestore(original: File) = beforeRestore.invoke()
    }
    private val repository = TagEditorRepository(
        EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)::isPending,
        ArtworkMetadataFileWriter(work, hooks, playback)
    )

    val song: Song = AlbumArtworkFixtures.song(1, "Music/Album").copy(filePath = file.absolutePath)
    val library = MutableStateFlow(listOf(AlbumArtworkFixtures.song(2, "Music/Album"), song))
    @Volatile var hasUnsavedEdits = false

    /** What was published, what the editor was told of each confirmed write, and the songs whose file that changed. */
    val published = CopyOnWriteArrayList<Pair<List<Song>, Boolean>>()
    val ended = CopyOnWriteArrayList<Pair<Song, ReviewedTextWriteResult?>>()
    val settled: List<Song>
        get() = ended.filter { (_, result) -> result == ReviewedTextWriteResult.WRITTEN || result == ReviewedTextWriteResult.RESTORED }
            .map { it.first }
    val created = AtomicInteger()

    /** An instance of its own: outcomes of one test must not show up in another. */
    private val closedWrites = OnlineMetadataClosedWrites()
    val original: ByteArray = file.readBytes()

    val host = OnlineMetadataSearchHost(
        availability = OnlineMetadataFeatureAvailability.Available(source),
        policy = { env.policy },
        createWorkflow = { used ->
            created.incrementAndGet()
            val session = OnlineMetadataSearchController(env.manager, used, scope, Dispatchers.IO)
            OnlineMetadataWorkflow(
                session = session,
                applier = OnlineMetadataApplier(
                    manager = env.manager,
                    discovery = session,
                    availability = OnlineMetadataFeatureAvailability.Available(used),
                    files = repository.reviewedTextFiles(),
                    library = { library.value },
                    afterWrite = { songs, needsRecovery -> published += songs to needsRecovery; true },
                    scope = scope,
                    asksForAccess = asksForAccess,
                    allowsSynthetic = used.isSynthetic
                ),
                scope = scope,
                outliving = outliving,
                closedWrites = closedWrites,
                onWriteEnded = { song, result -> ended += song to result }
            )
        },
        library = { library.value },
        libraryChanges = library,
        hasUnsavedEdits = { hasUnsavedEdits },
        closedWrites = closedWrites,
        scope = scope
    )

    val unseen: List<OnlineMetadataClosedWrite> get() = closedWrites.unseen.value

    val state: OnlineMetadataWorkflowState? get() = host.state.value
    val comparison: OnlineMetadataComparison get() = requireNotNull(state?.comparison) { "No comparison: $state" }

    suspend fun until(condition: (OnlineMetadataWorkflowState) -> Boolean): OnlineMetadataWorkflowState {
        var met: OnlineMetadataWorkflowState? = null
        env.eventually { state?.takeIf(condition)?.also { met = it } != null }
        return met!!
    }

    suspend fun untilClosed() = env.eventually { state == null }

    suspend fun open() {
        val earlier = state?.session?.target?.sessionId
        assertEquals(OnlineMetadataOpening.OPENED, host.open(song))
        until { it.session.target?.sessionId != earlier && it.session.local is OnlineLocalTrackStatus.Ready }
    }

    suspend fun compare(
        recording: MusicBrainzId = OnlineMetadataFixtures.recordingId(1),
        release: MusicBrainzId = OnlineMetadataFixtures.releaseId(1),
        track: MusicBrainzId = OnlineMetadataFixtures.trackId(1)
    ) {
        open()
        host.search("Title", "Artist", null)
        until { it.session.recordings is OnlineMetadataStep.Done }
        host.selectRecording(recording)
        until { it.session.releases is OnlineMetadataStep.Done }
        host.selectRelease(release)
        until { it.session.tracks is OnlineMetadataStep.Done }
        host.selectTrack(track)
        until { it.comparison != null }
    }

    fun proposal(field: ReviewedMetadataField): OnlineMetadataProposal =
        comparison.fields.single { it.field == field }.proposals.first()

    suspend fun select(vararg fields: ReviewedMetadataField) = fields.forEach { field ->
        host.setSelected(proposal(field), true)
        until { state -> state.comparison?.selected?.any { it.field == field } == true }
    }

    suspend fun review(): OnlineMetadataWriteStatus.Confirming {
        host.review()
        return until { it.write is OnlineMetadataWriteStatus.Confirming }.write as OnlineMetadataWriteStatus.Confirming
    }

    /** A comparison with a new title selected, reviewed. */
    suspend fun reviewedTitle(): OnlineMetadataApplicationReview {
        compare()
        select(ReviewedMetadataField.TITLE)
        return review().review
    }

    /** Accepts everything [review] asks for, and confirms it. */
    fun confirm(review: OnlineMetadataApplicationReview) {
        review.required.forEach { host.acknowledge(review, it, true) }
        host.confirm(review)
    }

    suspend fun untilEnded() = until { it.write is OnlineMetadataWriteStatus.Ended }.write as OnlineMetadataWriteStatus.Ended

    suspend fun untilAsked() =
        (until { it.write is OnlineMetadataWriteStatus.AwaitingAccess }.write as OnlineMetadataWriteStatus.AwaitingAccess).request

    fun read(): ReviewedEmbeddedMetadata = (EmbeddedMetadataReviewer.review(file) as EmbeddedMetadataReview.Read).metadata

    fun assertUntouched() {
        assertArrayEquals(original, file.readBytes())
        assertTrue("Nothing to publish", published.isEmpty())
        assertTrue("The editor has nothing to read again", settled.isEmpty())
        assertTrue("Nothing is left behind", work.list()!!.isEmpty())
    }

    fun setAccess(enabled: Boolean) = runBlocking { env.policy.setFeatureEnabled(OnlineFeature.METADATA, enabled) }
}

internal fun metadataWorkflowTest(
    folder: TemporaryFolder,
    source: OnlineMetadataSource,
    asksForAccess: Boolean = false,
    audio: (File) -> File = ::taggedFlac,
    block: suspend OnlineMetadataWorkflowFixture.() -> Unit
) = onlineClientTest(folder.root, record = consented(setOf(OnlineFeature.METADATA))) { env ->
    val fixture = OnlineMetadataWorkflowFixture(
        env, folder.newFolder("work"), audio(folder.newFolder("music")), source, asksForAccess
    )
    try {
        fixture.block()
        assertTrue("Nothing was sent", env.connector.requests.isEmpty())
    } finally {
        fixture.scope.cancel()
        fixture.outliving.cancel()
    }
}
