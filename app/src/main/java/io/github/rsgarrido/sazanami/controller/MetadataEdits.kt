package io.github.rsgarrido.sazanami.controller

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import io.github.rsgarrido.sazanami.data.ArtworkMetadataFileWriter
import io.github.rsgarrido.sazanami.data.BatchArtworkPreparer
import io.github.rsgarrido.sazanami.data.BatchCapabilityReader
import io.github.rsgarrido.sazanami.data.BatchInterruptionStore
import io.github.rsgarrido.sazanami.data.BatchMetadataExecutor
import io.github.rsgarrido.sazanami.data.BatchMetadataOperationController
import io.github.rsgarrido.sazanami.data.BatchMetadataSlot
import io.github.rsgarrido.sazanami.data.BatchPlanExecutor
import io.github.rsgarrido.sazanami.data.BatchSuccessfulTargetRefresher
import io.github.rsgarrido.sazanami.data.BatchSuccessfulTargetScanner
import io.github.rsgarrido.sazanami.data.BatchTargetPatchWriter
import io.github.rsgarrido.sazanami.data.EditableSongTags
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecovery
import io.github.rsgarrido.sazanami.data.ExplicitPatchFailureKind
import io.github.rsgarrido.sazanami.data.FavoritesRepository
import io.github.rsgarrido.sazanami.data.FileBatchInterruptionStore
import io.github.rsgarrido.sazanami.data.LibraryBatchTargetResolver
import io.github.rsgarrido.sazanami.data.ListeningHistoryRepository
import io.github.rsgarrido.sazanami.data.PlaylistsRepository
import io.github.rsgarrido.sazanami.data.ReviewedSongTags
import io.github.rsgarrido.sazanami.data.SettledWritePublisher
import io.github.rsgarrido.sazanami.data.ShownLibrary
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.StoredLibraryRefresh
import io.github.rsgarrido.sazanami.data.TagEditorRepository
import io.github.rsgarrido.sazanami.data.TagEditorResult
import io.github.rsgarrido.sazanami.data.local.DatabaseProvider
import io.github.rsgarrido.sazanami.data.scanMusicFiles
import io.github.rsgarrido.sazanami.data.withRefreshed
import io.github.rsgarrido.sazanami.lyrics.LocalLyricsServices
import io.github.rsgarrido.sazanami.lyrics.LyricsInvalidation
import io.github.rsgarrido.sazanami.lyrics.toLyricsIdentity
import io.github.rsgarrido.sazanami.mediaaccess.FolderArtworkAccessStore
import io.github.rsgarrido.sazanami.player.PlaybackLibraryBridge
import io.github.rsgarrido.sazanami.recovery.fileWriteWorkRoot
import io.github.rsgarrido.sazanami.ui.tageditor.SongTagSaves
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext

/**
 * The metadata writes of this process, from the user's decision until the library shows them. An
 * interface starts them and shows what became of them, and may be closed at any time: a write that was
 * begun is finished, published and reported to the next one, and what was not begun is not made up for.
 * What survives the process is only what is on storage: the journals, and the mark of a batch that was
 * under way.
 */
internal class MetadataEdits private constructor(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val database = DatabaseProvider.getDatabase(context)
    private val lyrics = LocalLyricsServices.shared(context).repository
    private val favorites = FavoritesRepository(database.favoriteSongDao())
    private val playlists = PlaylistsRepository(database.playlistDao())
    private val history = ListeningHistoryRepository(database.songPlayStatsDao())
    private val storedLibrary = StoredLibraryRefresh(context, database) {
        FolderArtworkAccessStore(context).readState().treeUri
    }

    // Journaled writes (embedded lyrics and every metadata edit) share one work
    // directory: a file with any unresolved interrupted write is not modified until it is resolved.
    private val workRoot = fileWriteWorkRoot(context)

    val repository = TagEditorRepository(EmbeddedLyricsRecovery(workRoot)::isPending, ArtworkMetadataFileWriter(workRoot))

    val publisher = SettledWritePublisher(
        scope = scope,
        scanFiles = { paths -> scanMusicFiles(context, paths) },
        readTags = { songs -> withContext(Dispatchers.IO) { songs.map { it to repository.readTags(it) } } },
        invalidateLyrics = { song -> lyrics.invalidate(LyricsInvalidation(trackKey = song.toLyricsIdentity().trackKey)) },
        updateReferences = { edited ->
            withContext(Dispatchers.IO) {
                edited.forEach { (song, tags) ->
                    favorites.updateSongReferenceAfterTagEdit(song, tags)
                    playlists.updateSongReferencesAfterTagEdit(song, tags)
                    history.updateSongReferenceAfterTagEdit(song, tags)
                }
            }
        },
        refreshStored = { paths ->
            val refreshed = storedLibrary.refresh(paths)
            // What playback was last given by an interface; without any it reads the stored library.
            val live = PlaybackLibraryBridge.songs
            if (refreshed.isNotEmpty() && live.isNotEmpty()) PlaybackLibraryBridge.updateSongs(live.withRefreshed(refreshed))
        }
    )

    val songSaves = SongTagSaves(scope)

    /** Held by the one batch under way in this process, be it of the batch editor or of metadata found online. */
    val batchSlot = BatchMetadataSlot()

    /** Marks that batch, for the batch editor to tell of when the process ends before it does. */
    val batchInterruptions: BatchInterruptionStore = FileBatchInterruptionStore(context)

    private val batchExecutor = BatchMetadataExecutor(
        resolver = LibraryBatchTargetResolver(),
        capabilityReader = BatchCapabilityReader { song -> repository.readTags(song).capabilities },
        writer = BatchTargetPatchWriter { target, song, edits, artworkEdit ->
            repository.writeExplicitMetadataPatch(
                context = context,
                song = song,
                edits = edits,
                artworkEdit = artworkEdit,
                reviewed = target.baseline
            ).also { result ->
                // This attempt's write could not be restored: offered for recovery at once.
                if (result.failureKind == ExplicitPatchFailureKind.RECOVERY_REQUIRED) publisher.offerRecovery()
            }
        }
    )

    val batchOperations = BatchMetadataOperationController(
        scope = scope,
        artworkPreparer = BatchArtworkPreparer { uri ->
            withContext(Dispatchers.IO) { repository.prepareBatchArtwork(context, uri) }
        },
        executor = BatchPlanExecutor { plan, songs, artwork, cancellation, onProgress ->
            withContext(Dispatchers.IO) { batchExecutor.execute(plan, songs, artwork, cancellation, onProgress) }
        },
        scanner = BatchSuccessfulTargetScanner { songs -> publisher.scan(songs) },
        refresher = BatchSuccessfulTargetRefresher { songs -> publisher.refresh(songs) },
        interruptionStore = batchInterruptions,
        slot = batchSlot
    )

    /** What the single-track editor shows of [song], and why it cannot be edited, if so. Blocking. */
    fun readSong(song: Song): Pair<ReviewedSongTags, TagEditorResult?> =
        repository.readForEditing(song) to repository.getEditingIssue(song)

    /** Blocking. */
    fun writeSong(song: Song, editedTags: EditableSongTags, artworkUri: Uri?, reviewed: ReviewedSongTags): TagEditorResult =
        repository.writeTagsAndArtwork(context, song, editedTags, artworkUri, reviewed)

    /**
     * Whether the system has to be asked before the app may change [song]'s file. It is not where it
     * granted that to this app already. That says nothing of the write itself, which can still be refused.
     */
    fun needsWriteAccess(song: Song): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        context.checkUriPermission(song.uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) !=
        PackageManager.PERMISSION_GRANTED

    fun attach(library: ShownLibrary) = publisher.attach(library)

    /** The interface of [library] was closed for good. Nobody is left to answer what it asked, so that is given up. */
    fun detach(library: ShownLibrary) {
        if (publisher.detach(library)) batchOperations.cancelBeforeWriting()
    }

    companion object {
        @Volatile
        private var instance: MetadataEdits? = null

        fun shared(context: Context): MetadataEdits =
            instance ?: synchronized(this) {
                instance ?: MetadataEdits(context.applicationContext).also { instance = it }
            }
    }
}
