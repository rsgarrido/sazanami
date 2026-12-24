package io.github.rsgarrido.sazanami.online.albumartworkworkflow

import androidx.compose.ui.graphics.ImageBitmap
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkClosedEmbedding
import io.github.rsgarrido.sazanami.data.AlbumArtworkAssignment
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkRepository
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkTracks
import io.github.rsgarrido.sazanami.data.FakeAlbumArtworkStorage
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.visual.VisualAssetReplacementCoordinator
import io.github.rsgarrido.sazanami.online.OnlineAlbumArtworkSearchHost
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.NOW
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.albumartwork.FakeOnlineAlbumArtworkSource
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFeatureAvailability
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.image
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.imageId
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.listing
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.page
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.release
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkSource
import io.github.rsgarrido.sazanami.online.albumartworkassignment.FakeAlbumArtworkFileAssets
import io.github.rsgarrido.sazanami.online.albumartworkassignment.HookedAlbumArtworkTransactions
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAssigner
import io.github.rsgarrido.sazanami.online.albumartworkembedding.FakeFrontArtworkFiles
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbedder
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSearchController
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseArtworkStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseSearchStatus
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.coverart.CoverArtImageId
import io.github.rsgarrido.sazanami.online.onlineClientTest
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.mockito.Mockito.mock

/**
 * The composed feature as the interface drives it, through [host]: the real session, workflow,
 * assigner, embedder, operation manager, staging and repository. Only the source, the image
 * decoder, the asset store, the music files and the database are fakes; no request ever leaves
 * the machine.
 */
internal class AlbumArtworkWorkflowFixture(
    val env: OnlineClientTestEnvironment,
    availability: OnlineAlbumArtworkFeatureAvailability,
    scope: CoroutineScope
) {
    val storage = FakeAlbumArtworkStorage()
    val assets = FakeAlbumArtworkFileAssets()
    val repository = AlbumArtworkRepository(storage, HookedAlbumArtworkTransactions(storage, assets))
    val album = ALBUM
    @Volatile var library: Collection<AlbumArtworkIdentity> = listOf(album)
    val libraryChanges = MutableStateFlow(0)
    val files = FakeFrontArtworkFiles()
    @Volatile var created = 0
    @Volatile private var workflow: OnlineAlbumArtworkWorkflow? = null

    /** The state as the last action left it; the host passes it on a moment later. */
    val current: OnlineAlbumArtworkWorkflowState? get() = workflow?.state?.value

    /** Results left by a search that ended, as the last step left them. */
    val closedEmbedding: AlbumArtworkClosedEmbedding? get() = workflow?.closedEmbedding?.value

    /** Whether this "device" can display what was downloaded. */
    @Volatile var decodes = true

    val host = OnlineAlbumArtworkSearchHost(
        availability = availability,
        policy = { env.policy },
        createWorkflow = { source ->
            created++
            val session = OnlineAlbumArtworkSearchController(
                env.manager, source, scope, Dispatchers.IO, env.clock, wallClock = { NOW - 60_000L }
            )
            OnlineAlbumArtworkWorkflow(
                session = session,
                assigner = OnlineAlbumArtworkAssigner(
                    env.manager, session, availability, repository, assets, { library }, scope,
                    VisualAssetReplacementCoordinator(), clock = { NOW }, ioDispatcher = Dispatchers.IO
                ),
                embedder = OnlineAlbumArtworkEmbedder(
                    env.manager, session, availability, files,
                    tracks = { key -> AlbumArtworkTracks(album, SONGS).takeIf { key == album.ownerKey } },
                    afterWrites = { true },
                    scope = scope, allowsSynthetic = true, ioDispatcher = Dispatchers.IO
                ),
                decoder = { file, _ ->
                    if (decodes && file.isFile) OnlineAlbumArtworkImage(mock(ImageBitmap::class.java), 1_200, 1_200) else null
                },
                scope = scope
            ).also { workflow = it }
        },
        library = { library },
        libraryChanges = libraryChanges,
        scope = scope
    )

    suspend fun until(condition: (OnlineAlbumArtworkWorkflowState) -> Boolean): OnlineAlbumArtworkWorkflowState =
        checkNotNull(workflow) { "Nothing was opened" }.state.filterNotNull().first(condition)

    suspend fun untilClosed() {
        host.state.first { it == null }
    }

    /** Opens [side], searches, and lists the artwork of [release]. */
    suspend fun list(side: AlbumArtworkSide, release: MusicBrainzId = EDITION) {
        assertTrue(host.open(album, side))
        host.search("Synthetic Tides", null)
        until { it.session.search is OnlineReleaseSearchStatus.Results }
        host.selectRelease(release)
        until { it.session.artwork is OnlineReleaseArtworkStatus.Found }
    }

    /** Chooses [image] and waits until it is on screen. */
    suspend fun show(image: CoverArtImageId): OnlineAlbumArtworkWorkflowState {
        host.selectArtwork(image)
        return until { it.session.selection?.candidate?.id == image && it.image is OnlineAlbumArtworkImageStatus.Shown }
    }

    suspend fun review(): OnlineAlbumArtworkSaveStatus.Confirming {
        host.review()
        return until { it.save is OnlineAlbumArtworkSaveStatus.Confirming }.save as OnlineAlbumArtworkSaveStatus.Confirming
    }

    /** Accepts everything [confirming] asks for, one by one, and confirms. */
    suspend fun acceptAndConfirm(confirming: OnlineAlbumArtworkSaveStatus.Confirming): OnlineAlbumArtworkSaveStatus {
        val review = confirming.review
        review.required.forEach { host.acknowledge(review, it, true) }
        until { (it.save as? OnlineAlbumArtworkSaveStatus.Confirming)?.canConfirm == true }
        host.confirm(review)
        return settled()
    }

    suspend fun settled(): OnlineAlbumArtworkSaveStatus =
        until { it.save is OnlineAlbumArtworkSaveStatus.Saved || it.save is OnlineAlbumArtworkSaveStatus.NotSaved }.save

    suspend fun given(side: AlbumArtworkSide, reference: String, owner: AlbumArtworkIdentity = album): AlbumArtworkAssignment {
        val row = AlbumArtworkAssignment(owner.ownerKey, side, reference, 1L, owner.descriptor)
        repository.upsert(row)
        assets.files[assets.name(row)] = ByteArray(0)
        return row
    }

    companion object {
        const val FOLDER = "Music/Artist/Album"
        val EDITION: MusicBrainzId = MusicBrainzId.parse("00000000-0000-4000-9000-000000000001")!!
        val SONGS: List<Song> by lazy { listOf(song(1, FOLDER), song(2, FOLDER)) }
        val ALBUM: AlbumArtworkIdentity by lazy { identityOf(SONGS) }
        val FRONT_IMAGE = imageId(1)
        val BACK_IMAGE = imageId(2)

        /** One edition with a front and a back. */
        fun scriptedSource() = FakeOnlineAlbumArtworkSource(
            OnlineAlbumArtworkFeatureAvailability.SYNTHETIC_SOURCE_ID, isSynthetic = true
        ).apply {
            search = { page(release(EDITION)) }
            listing = { listing(image(1, release = EDITION), image(2, listOf("Back"), release = EDITION), release = EDITION) }
        }
    }
}

internal fun albumArtworkWorkflowTest(
    root: File,
    source: OnlineAlbumArtworkSource,
    block: suspend AlbumArtworkWorkflowFixture.() -> Unit
) = onlineClientTest(root, record = consented(setOf(OnlineFeature.ALBUM_ARTWORK))) { env ->
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
        val availability = OnlineAlbumArtworkFeatureAvailability.decide(providerApproved = false, development = source)
        AlbumArtworkWorkflowFixture(env, availability, scope).block()
        assertEquals("Nothing is ever sent", 0, env.connector.requests.size)
    } finally {
        scope.cancel()
    }
}
