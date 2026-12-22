package io.github.rsgarrido.sazanami.data.backup

import io.github.rsgarrido.sazanami.data.PocketHorizonAppearance
import io.github.rsgarrido.sazanami.data.PocketHorizonConsoleFinish
import io.github.rsgarrido.sazanami.data.PocketHorizonLcdPalette
import io.github.rsgarrido.sazanami.data.PocketHorizonWaveTreatment
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.room.withTransaction
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.toDomain
import io.github.rsgarrido.sazanami.data.local.AlbumArtworkAssignmentEntity
import io.github.rsgarrido.sazanami.data.FavoritesRepository
import io.github.rsgarrido.sazanami.data.ArtistPictureAssignment
import io.github.rsgarrido.sazanami.data.ArtistPictureRepository
import io.github.rsgarrido.sazanami.data.ArtistPictureWriteResult
import io.github.rsgarrido.sazanami.data.artistIdentity
import io.github.rsgarrido.sazanami.data.FolderSelection
import io.github.rsgarrido.sazanami.data.ListeningHistoryRepository
import io.github.rsgarrido.sazanami.data.PlayerTheme
import io.github.rsgarrido.sazanami.data.TabletLandscapeTheme
import io.github.rsgarrido.sazanami.data.PocketAdvanceAppearance
import io.github.rsgarrido.sazanami.data.PocketAdvanceConsoleFinish
import io.github.rsgarrido.sazanami.data.PocketAdvanceLcdPalette
import io.github.rsgarrido.sazanami.data.PocketAdvanceControlsFinish
import io.github.rsgarrido.sazanami.data.PlaylistsRepository
import io.github.rsgarrido.sazanami.data.PlaylistArtworkMode
import io.github.rsgarrido.sazanami.data.PlaylistPickerSort
import io.github.rsgarrido.sazanami.data.visual.VisualAssetOwnerType
import io.github.rsgarrido.sazanami.data.visual.VisualAssetStore
import io.github.rsgarrido.sazanami.data.visual.VisualAssetVariant
import io.github.rsgarrido.sazanami.data.visualAssetOwnerType
import io.github.rsgarrido.sazanami.data.home.HomePin
import io.github.rsgarrido.sazanami.data.home.HomePinType
import io.github.rsgarrido.sazanami.data.home.sanitizeHomePins
import io.github.rsgarrido.sazanami.player.replaygain.ReplayGainMode
import io.github.rsgarrido.sazanami.data.preferences.AppPreferencesRepository
import io.github.rsgarrido.sazanami.data.preferences.AppPreferencesState
import io.github.rsgarrido.sazanami.data.preferences.StoredDefaultPlayerPresets
import io.github.rsgarrido.sazanami.data.preferences.AppAppearance
import io.github.rsgarrido.sazanami.data.preferences.CrossfadePreferences
import io.github.rsgarrido.sazanami.data.local.AppDatabase
import io.github.rsgarrido.sazanami.player.audio.AudioOffloadPreference
import io.github.rsgarrido.sazanami.player.equalizer.EqualizerPreferencesState
import io.github.rsgarrido.sazanami.player.equalizer.EqualizerMode
import io.github.rsgarrido.sazanami.player.equalizer.UserEqualizerPreset
import io.github.rsgarrido.sazanami.player.equalizer.parametric.ParametricEqualizerPreset
import io.github.rsgarrido.sazanami.player.equalizer.parametric.ParametricEqualizerState
import io.github.rsgarrido.sazanami.player.equalizer.parametric.ParametricFilter
import io.github.rsgarrido.sazanami.player.equalizer.parametric.gainDbOrNull
import io.github.rsgarrido.sazanami.player.equalizer.parametric.qOrNull
import io.github.rsgarrido.sazanami.player.equalizer.parametric.slopeOrNull
import io.github.rsgarrido.sazanami.ui.library.LibraryViewCategory
import io.github.rsgarrido.sazanami.ui.library.LibraryViewMode
import io.github.rsgarrido.sazanami.ui.library.LibraryViewOption
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkTransitionStyle
import io.github.rsgarrido.sazanami.ui.player.modern.ModernAppearanceChoice
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkFit
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkShadow
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkShape
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkSize
import io.github.rsgarrido.sazanami.ui.player.modern.ModernBackgroundAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.ModernBackgroundStyle
import io.github.rsgarrido.sazanami.ui.player.modern.ModernBlurStrength
import io.github.rsgarrido.sazanami.ui.player.modern.ModernDimmingStrength
import io.github.rsgarrido.sazanami.ui.player.modern.ModernControlAccent
import io.github.rsgarrido.sazanami.ui.player.modern.ModernControlAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.ModernControlSize
import io.github.rsgarrido.sazanami.ui.player.modern.ModernControlStyle
import io.github.rsgarrido.sazanami.ui.player.modern.ModernLayoutAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.ModernLayoutDensity
import io.github.rsgarrido.sazanami.ui.player.modern.ModernMetadataAlignment
import io.github.rsgarrido.sazanami.ui.player.modern.ModernPlayerAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.ModernLandscapeLayout
import io.github.rsgarrido.sazanami.ui.player.modern.ModernSeekbarAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.ModernSeekbarColorMode
import io.github.rsgarrido.sazanami.ui.player.modern.ModernSeekbarStyle
import io.github.rsgarrido.sazanami.ui.player.modern.ModernWaveformDensity
import io.github.rsgarrido.sazanami.ui.player.modern.ModernWaveformSize
import io.github.rsgarrido.sazanami.ui.player.modern.sanitizeModernSolidColorArgb
import io.github.rsgarrido.sazanami.ui.player.theme.PlayerThemeTokenField
import io.github.rsgarrido.sazanami.ui.player.theme.PlayerThemeTokenOverrides
import io.github.rsgarrido.sazanami.ui.player.theme.customizationOptions
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

private data class RestoredVisualAssets(
    val count: Int,
    /** Online artist pictures left out because their provenance was incomplete or invalid. */
    val artistPicturesWithoutProvenance: Int,
    /** Synthetic artist pictures of a debug build left out by this build. */
    val syntheticArtistPictures: Int
)
internal const val BACKUP_RESTORE_LOG_TAG = "SazanamiBackupRestore"

class BackupRepository(
    context: Context,
    private val favoritesRepository: FavoritesRepository,
    private val playlistsRepository: PlaylistsRepository,
    private val listeningHistoryRepository: ListeningHistoryRepository,
    private val appDatabase: AppDatabase,
    private val appPreferencesRepository: AppPreferencesRepository =
        AppPreferencesRepository.getInstance(context),
    /** For synthetic lyrics too. Decided by the build type; only tests pass another value. */
    private val restoresSyntheticArtwork: Boolean = SyntheticArtworkPolicy.RESTORES_SYNTHETIC
) {
    private val context = context.applicationContext ?: context
    private val canonicalHistoryRepository = ListeningHistoryBackupRepository(appDatabase)
    private val smartPlaylistBackupRepository = SmartPlaylistBackupRepository(appDatabase)
    private val artistPictureRepository = ArtistPictureRepository(appDatabase)
    private val visualAssetStore = VisualAssetStore(this.context)
    private val albumArtworkAssets = VisualStoreAlbumArtworkRestoreAssets(visualAssetStore)

    suspend fun createBackup(): AppBackup = withContext(Dispatchers.IO) {
        val (appPreferences, presetPayload) = appPreferencesRepository.snapshotForBackup()
        val canonical = canonicalHistoryRepository.exportWithRatings()
        val backup = AppBackup(
            schemaVersion = AppBackupJson.CURRENT_SCHEMA_VERSION,
            createdAt = System.currentTimeMillis(),
            appName = APP_NAME,
            favorites = favoritesRepository.getFavoritesForBackup(),
            playlistFolders = playlistsRepository.getPlaylistFoldersForBackup(),
            playlists = smartPlaylistBackupRepository.attachTo(
                playlistsRepository.getPlaylistsForBackup()
            ),
            listeningHistory = emptyList(),
            canonicalListeningHistory = canonical.history,
            songRatings = canonical.ratings,
            lyricsOverrides = appDatabase.withTransaction { LyricsBackup.export(appDatabase.lyricsDao().overrides()) },
            preferences = BackupPreferences(
                folderSelectionMode = appPreferences.folderSelectionMode.name,
                selectedLibraryFolders = appPreferences.selectedLibraryFolders
                    .map { it.toPortableFolderSelection() }
                    .filter { it.isNotBlank() }
                    .sorted(),
                appAppearance = appPreferences.appAppearance.storageValue,
                selectedPlayerThemeId = appPreferences.selectedPlayerTheme.id,
                tabletLandscapeThemeId = appPreferences.tabletLandscapeTheme.id,
                pocketAdvanceConsoleFinishId = appPreferences.pocketAdvanceAppearance.consoleFinish.id,
                pocketHorizonConsoleFinishId = appPreferences.pocketHorizonAppearance.consoleFinish.id,
                pocketAdvanceLcdPaletteId = appPreferences.pocketAdvanceAppearance.lcdPalette.id,
                pocketHorizonLcdPaletteId = appPreferences.pocketHorizonAppearance.lcdPalette.id,
                pocketAdvanceControlsFinishId = appPreferences.pocketAdvanceAppearance.controlsFinish.id,
                pocketHorizonWaveTreatmentId = appPreferences.pocketHorizonAppearance.waveTreatment.id,
                replayGainMode = appPreferences.replayGainMode.name,
                audioOffloadPreference = appPreferences.audioOffloadPreference.name,
                smoothPlayPauseEnabled = appPreferences.smoothPlayPauseEnabled,
                crossfadeEnabled = appPreferences.crossfadeEnabled,
                crossfadeDurationMs = appPreferences.crossfadeDurationMs,
                preserveAlbumTransitions = appPreferences.preserveAlbumTransitions,
                modernArtworkTransitionStyle =
                    appPreferences.modernArtworkTransitionStyle.storageValue,
                playerThemeTokenOverrides = createThemeTokenBackup(appPreferences),
                songsViewMode = appPreferences.songsViewMode.storageValue,
                albumsViewMode = appPreferences.albumsViewMode.storageValue,
                artistsViewMode = appPreferences.artistsViewMode.storageValue,
                playlistsViewMode = appPreferences.playlistsViewMode.storageValue,
                playlistPresentation = appPreferences.playlistPresentation?.storageValue,
                rememberedPlaylistGrid = appPreferences.rememberedPlaylistGrid?.storageValue,
                playlistPickerSort = appPreferences.playlistPickerSort.storageValue,
                songsGridColumnCount = appPreferences.songsGridColumnCount,
                albumsGridColumnCount = appPreferences.albumsGridColumnCount,
                artistsGridColumnCount = appPreferences.artistsGridColumnCount,
                playlistsGridColumnCount = appPreferences.playlistsGridColumnCount,
                homePins = appPreferences.homePins.map { pin ->
                    BackupHomePin(
                        id = pin.id,
                        type = pin.type.name,
                        title = pin.title,
                        subtitle = pin.subtitle,
                        anchor = pin.anchor?.toBackupSongReference(),
                        playlistId = pin.playlistId
                    )
                },
                showRecentlyAddedOnHome = appPreferences.showRecentlyAddedOnHome,
                showNotCountedPlays = appPreferences.showNotCountedPlays,
                equalizer = appPreferences
                    .equalizerPreferences
                    .toBackupEqualizerPreferences(),
                defaultPlayerPresets = BackupDefaultPlayerPresets.Present(presetPayload)
            ).withMyPlayerAppearance(appPreferences)
        )
        val artistAssignments = artistPictureRepository.getAll()
        val payloads = collectVisualAssetPayloads(
            playlists = backup.playlists,
            artistAssignments = artistAssignments
        )
        val albumArtwork = collectAlbumArtworkPayloads(
            bytesSoFar = payloads.sumOf { it.thumbnailBytes.size.toLong() + it.displayBytes.size.toLong() }
        )
        val allPayloads = payloads + albumArtwork.payloads
        backup.copy(
            visualAssets = allPayloads.map(BackupVisualAssetPayload::metadata),
            visualAssetPayloads = allPayloads,
            artistPicturesWithoutProvenance = artistAssignments.count { it.hasUnreadableProvenance },
            albumArtworkNotExported = albumArtwork.notExported
        )
    }

    private class CollectedAlbumArtwork(val payloads: List<BackupVisualAssetPayload>, val notExported: Int)

    /**
     * Every side of app-managed album artwork, active or dormant, with its album identity and any
     * online provenance. A side that cannot be represented (its image is missing or unreadable, or
     * its descriptor or provenance cannot be read) is counted as not exported, never dropped
     * silently or exported as manual artwork.
     * Fails with [BackupSizeLimitException] as soon as the images would exceed the archive limit,
     * before reading them all into memory: the export is then refused, never truncated.
     */
    private suspend fun collectAlbumArtworkPayloads(bytesSoFar: Long): CollectedAlbumArtwork {
        // One read, so the count of what is left out matches exactly what was there.
        val rows = appDatabase.albumArtworkAssignmentDao().getAll()
        val assignments = rows.mapNotNull { it.toDomain() }
        // Rows of a side this version does not know (from a newer version) cannot be exported.
        var notExported = rows.size - assignments.size
        var totalBytes = bytesSoFar
        val payloads = buildList {
            assignments.forEach { assignment ->
                val metadata = AlbumArtworkBackup.metadataFor(assignment)
                if (metadata == null) {
                    Log.w(BACKUP_RESTORE_LOG_TAG, "Album artwork without a readable identity or provenance left out of backup")
                    notExported++
                    return@forEach
                }
                val ownerType = assignment.side.visualAssetOwnerType
                val thumbnail = visualAssetStore.file(ownerType, assignment.albumKey, assignment.assetReference, VisualAssetVariant.THUMBNAIL)
                val display = visualAssetStore.file(ownerType, assignment.albumKey, assignment.assetReference, VisualAssetVariant.DISPLAY)
                if (thumbnail == null || display == null) {
                    Log.w(BACKUP_RESTORE_LOG_TAG, "Album artwork with a missing image left out of backup")
                    notExported++
                    return@forEach
                }
                totalBytes += thumbnail.length() + display.length()
                if (totalBytes > BackupArchive.MAX_BACKUP_BYTES) throw BackupSizeLimitException()
                val read = runCatching {
                    BackupVisualAssetPayload(metadata, thumbnail.readBytes(), display.readBytes())
                }.getOrNull()
                if (read == null) {
                    Log.w(BACKUP_RESTORE_LOG_TAG, "Album artwork with an unreadable image left out of backup")
                    notExported++
                } else {
                    add(read)
                }
            }
        }
        return CollectedAlbumArtwork(payloads, notExported)
    }

    suspend fun writeBackupToUri(uri: Uri): BackupExportResult = withContext(Dispatchers.IO) {
        val backup = createBackup()
        val outputStream = context.contentResolver.openOutputStream(uri, "w")
            ?: throw IOException("Unable to open backup destination.")

        outputStream.use { stream ->
            BackupArchive.write(backup, stream)
        }

        backup.toBackupExportResult()
    }

    suspend fun readBackupFromUri(uri: Uri): AppBackup = withContext(Dispatchers.IO) {
        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Unable to open backup source.")
        inputStream.use { stream ->
            BackupArchive.read(stream)
        }
    }

    fun summarizeRestore(backup: AppBackup): BackupRestoreSummary {
        return backup.toBackupRestoreSummary(restoresSyntheticArtwork)
    }

    /**
     * Restores [backup], replacing the library's user data.
     *
     * Album artwork (schema 21) is matched against [albumArtworkLibrary] (the current library
     * albums' identities, or null when the library is not known; every side is then kept dormant
     * until the library's own binding finds its album). Its assets are written before the
     * database transaction, the assignments are replaced inside it, and the replaced assets are
     * deleted only after it commits; a failed or cancelled restore deletes only the assets it
     * wrote. A backup from an earlier schema cannot contain album artwork, so the album artwork
     * already in the app is kept as it is. Artwork saved from an online source is restored with
     * its provenance (schema 22) or left out and reported.
     *
     * Synthetic artist pictures, album artwork and saved lyrics are left out and reported, before
     * any of their image files or rows is written, unless this build restores them
     * ([SyntheticArtworkPolicy]). The backup is validated as a whole either way.
     */
    suspend fun restoreBackup(
        backup: AppBackup,
        albumArtworkLibrary: suspend () -> Collection<AlbumArtworkIdentity>? = { null },
        onDatabaseCommitted: () -> Unit = {}
    ): BackupRestoreResult =
        withContext(Dispatchers.IO) {
                // Validate independently of the import parser before any destructive restore work.
                val presetCatalog = backup.preferences.requirePresetCatalog(
                    allowLegacy = backup.schemaVersion < AppBackupJson.FIRST_PRESET_SCHEMA_VERSION
                )
                val summary = summarizeRestore(backup)
                val validatedHistory = ListeningHistoryBackupValidator.validate(
                    backup.requiredCanonicalListeningHistory()
                )
                val validatedRatings = SongRatingBackupValidator.validate(
                    backup.songRatings,
                    validatedHistory
                )

                val restorableLyrics = LyricsBackup.restorable(
                    LyricsBackup.validate(backup.lyricsOverrides),
                    restoresSynthetic = restoresSyntheticArtwork
                )
                // Written before the transaction, so it only swaps rows; each asset is leased
                // (never collected by maintenance) until the transaction's outcome is known.
                val stagedAlbumArtwork = if (backup.includesAlbumArtwork) {
                    AlbumArtworkRestore.prepare(
                        backup,
                        knownAlbumArtworkLibrary(albumArtworkLibrary),
                        albumArtworkAssets,
                        restoresSynthetic = restoresSyntheticArtwork
                    )
                } else {
                    null
                }
                lateinit var previousArtistPictures: List<ArtistPictureAssignment>
                var previousAlbumArtwork: List<AlbumArtworkAssignmentEntity> = emptyList()
                var keptAlbumArtwork = 0
                val restoredPlaylistIds = try {
                    appDatabase.withTransaction {
                        // Read with the deletion below: a picture assigned just before the restore
                        // is either in this list (its asset is deleted afterwards) or refused by the
                        // restore epoch that changes here, so no asset is left behind unassigned.
                        previousArtistPictures = artistPictureRepository.getAll()
                        LyricsBackup.restoreWithinTransaction(appDatabase, restorableLyrics)
                        appDatabase.playbackQueueDao().deleteQueueStateForBackupRestore()
                        appDatabase.playbackQueueDao().deleteAllQueuesForBackupRestore()
                        val restoredIdentityIds =
                            canonicalHistoryRepository.restoreValidatedWithinTransaction(validatedHistory)
                        canonicalHistoryRepository.restoreRatingsValidatedWithinTransaction(
                            validatedRatings,
                            restoredIdentityIds
                        )
                        favoritesRepository.restoreFavoritesFromBackup(backup.favorites)
                        val playlistIds = playlistsRepository.restorePlaylistsFromBackup(
                            folders = backup.playlistFolders,
                            playlists = backup.playlists
                        )
                        smartPlaylistBackupRepository.restoreWithinTransaction(
                            backup.playlists,
                            playlistIds
                        )
                        listeningHistoryRepository.restoreListeningHistoryFromBackup(
                            backup.listeningHistory
                        )
                        appDatabase.artistPictureAssignmentDao().deleteAll()
                        val albumDao = appDatabase.albumArtworkAssignmentDao()
                        if (stagedAlbumArtwork != null) {
                            // As for artist pictures: a side assigned just before the restore is in
                            // this list (its asset is deleted after the commit), and one assigned
                            // after it is refused by the restore epoch that changes above.
                            previousAlbumArtwork = albumDao.getAll()
                            albumDao.deleteAll()
                            stagedAlbumArtwork.rows.forEach { albumDao.upsert(it) }
                        } else {
                            // An earlier schema cannot represent album artwork: keep it all.
                            keptAlbumArtwork = albumDao.getAll().size
                        }
                        playlistIds
                    }
                } catch (failure: Throwable) {
                    // Only assets this restore wrote, and only those no committed row uses.
                    stagedAlbumArtwork?.discardUncommitted {
                        appDatabase.albumArtworkAssignmentDao().getAll().mapTo(hashSetOf()) { it.assetReference }
                    }
                    throw failure
                }
                stagedAlbumArtwork?.releaseLeases()
                onDatabaseCommitted()
                val restoredVisualAssets = restoreVisualAssets(backup, restoredPlaylistIds)
                previousArtistPictures.forEach { assignment ->
                    visualAssetStore.delete(
                        VisualAssetOwnerType.ARTIST_IMAGE,
                        assignment.artistKey,
                        assignment.assetReference
                    )
                }
                if (stagedAlbumArtwork != null) {
                    val failedDeletions = AlbumArtworkRestore.releaseReplaced(
                        replaced = previousAlbumArtwork,
                        restoredReferences = stagedAlbumArtwork.references,
                        assets = albumArtworkAssets
                    )
                    if (failedDeletions > 0) {
                        Log.w(BACKUP_RESTORE_LOG_TAG, "Replaced album artwork left for maintenance: $failedDeletions")
                    }
                }
                restorePreferences(backup.preferences, restoredPlaylistIds, presetCatalog)

                BackupRestoreResult(
                    favoriteCount = summary.favoriteCount,
                    playlistCount = summary.playlistCount,
                    playlistSongCount = summary.playlistSongCount,
                    listeningHistoryCount = summary.listeningHistoryCount,
                    selectedFolderCount = summary.selectedFolderCount,
                    visualAssetCount = restoredVisualAssets.count,
                    lyricsOverrideCount = restorableLyrics.size,
                    lyricsSyntheticCount = summary.lyricsSyntheticCount,
                    artistPicturesWithoutProvenanceCount = restoredVisualAssets.artistPicturesWithoutProvenance,
                    artistPicturesSyntheticCount = restoredVisualAssets.syntheticArtistPictures,
                    albumArtwork = stagedAlbumArtwork?.counts
                        ?: AlbumArtworkRestoreCounts(keptFromBeforeRestore = keptAlbumArtwork)
                )
        }

    /**
     * The library albums to match restored album artwork against; empty (every side kept dormant
     * until the library's own binding finds its album) when the library is not known or cannot be
     * read. Never fails the restore.
     */
    private suspend fun knownAlbumArtworkLibrary(
        library: suspend () -> Collection<AlbumArtworkIdentity>?
    ): Collection<AlbumArtworkIdentity> = try {
        library().orEmpty()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Log.w(BACKUP_RESTORE_LOG_TAG, "Library unavailable for album artwork matching", failure)
        emptyList()
    }

    private fun collectVisualAssetPayloads(
        playlists: List<BackupPlaylist>,
        artistAssignments: List<ArtistPictureAssignment>
    ): List<BackupVisualAssetPayload> = buildList {
        artistAssignments.forEach { assignment ->
            // A picture whose recorded online provenance cannot be read is not exported: it would
            // otherwise come back as a manual picture without its required attribution.
            if (assignment.hasUnreadableProvenance) {
                Log.w(BACKUP_RESTORE_LOG_TAG, "Artist picture with unreadable provenance left out of backup")
                return@forEach
            }
            collectVisualAssetPayload(
                ownerType = VisualAssetOwnerType.ARTIST_IMAGE,
                ownerKey = assignment.artistKey,
                reference = assignment.assetReference,
                normalizedArtistName = assignment.normalizedArtistName,
                archiveOwnerDirectory = "artists/${assignment.artistKey}",
                artistPictureProvenance = assignment.provenance?.let(ArtistPictureProvenanceBackup::fromSaved)
            )?.let(::add)
        }
        playlists.forEach { playlist ->
            val playlistId = playlist.playlistId ?: return@forEach
            val reference = playlist.artworkReference
                ?.takeIf { playlist.artworkMode == PlaylistArtworkMode.CUSTOM.name }
                ?: return@forEach
            collectVisualAssetPayload(
                ownerType = VisualAssetOwnerType.PLAYLIST_IMAGE,
                ownerKey = playlistId.toString(),
                reference = reference,
                normalizedArtistName = null,
                archiveOwnerDirectory = "playlists/$playlistId"
            )?.let(::add)
        }
    }

    private fun collectVisualAssetPayload(
        ownerType: VisualAssetOwnerType,
        ownerKey: String,
        reference: String,
        normalizedArtistName: String?,
        archiveOwnerDirectory: String,
        artistPictureProvenance: BackupArtistPictureProvenance? = null
    ): BackupVisualAssetPayload? {
        val thumbnail = visualAssetStore.file(
            ownerType, ownerKey, reference, VisualAssetVariant.THUMBNAIL
        ) ?: return null
        val display = visualAssetStore.file(
            ownerType, ownerKey, reference, VisualAssetVariant.DISPLAY
        ) ?: return null
        return runCatching {
            val root = "visual_assets/$archiveOwnerDirectory/$reference"
            val metadata = BackupVisualAsset(
                ownerType = ownerType.name,
                ownerKey = ownerKey,
                assetReference = reference,
                normalizedArtistName = normalizedArtistName,
                thumbnailEntry = "$root/${VisualAssetVariant.THUMBNAIL.fileName}",
                displayEntry = "$root/${VisualAssetVariant.DISPLAY.fileName}",
                artistPictureProvenance = artistPictureProvenance
            )
            BackupVisualAssetPayload(metadata, thumbnail.readBytes(), display.readBytes())
        }.getOrNull()
    }

    private suspend fun restoreVisualAssets(
        backup: AppBackup,
        restoredPlaylistIds: Map<Long, Long>
    ): RestoredVisualAssets {
        var restoredCount = 0
        var withoutProvenanceCount = 0
        var syntheticCount = 0
        val restoredPlaylistBackupIds = mutableSetOf<Long>()
        backup.visualAssetPayloads.forEach { payload ->
            // Album artwork is staged and committed with the restore's transaction instead.
            if (AlbumArtworkBackup.isAlbumArtworkEntry(payload.metadata)) return@forEach
            val restored = runCatching {
                when (payload.metadata.ownerType) {
                    VisualAssetOwnerType.ARTIST_IMAGE.name -> {
                        val normalizedName = payload.metadata.normalizedArtistName
                            ?.takeIf(String::isNotBlank) ?: return@runCatching false
                        val identity = artistIdentity(normalizedName)
                        if (!identity.supportsCustomPicture ||
                            identity.key != payload.metadata.ownerKey
                        ) return@runCatching false
                        // An online picture is restored only with its complete attribution,
                        // never as a manual one, and a synthetic one only where it is allowed.
                        // Restoring it is local: no request, no consent.
                        val provenance = when (
                            val screening = ArtistPictureProvenanceBackup.screen(
                                payload.metadata.artistPictureProvenance,
                                restoresSyntheticArtwork
                            )
                        ) {
                            ArtistPictureProvenanceBackup.Screening.Manual -> null
                            is ArtistPictureProvenanceBackup.Screening.Online -> screening.provenance
                            ArtistPictureProvenanceBackup.Screening.Unreadable -> {
                                withoutProvenanceCount += 1
                                Log.w(BACKUP_RESTORE_LOG_TAG, "Artist picture with invalid provenance not restored")
                                return@runCatching false
                            }
                            ArtistPictureProvenanceBackup.Screening.Synthetic -> {
                                syntheticCount += 1
                                Log.w(BACKUP_RESTORE_LOG_TAG, "Synthetic artist picture not restored by this build")
                                return@runCatching false
                            }
                        }
                        val imported = visualAssetStore.restoreVariants(
                            ownerType = VisualAssetOwnerType.ARTIST_IMAGE,
                            ownerKey = payload.metadata.ownerKey,
                            thumbnailBytes = payload.thumbnailBytes,
                            displayBytes = payload.displayBytes
                        )
                        val written = try {
                            artistPictureRepository.replace(
                                ArtistPictureAssignment(
                                    artistKey = payload.metadata.ownerKey,
                                    normalizedArtistName = normalizedName,
                                    assetReference = imported.reference,
                                    updatedAt = System.currentTimeMillis(),
                                    provenance = provenance
                                )
                            )
                        } catch (failure: Throwable) {
                            visualAssetStore.delete(
                                VisualAssetOwnerType.ARTIST_IMAGE,
                                payload.metadata.ownerKey,
                                imported.reference
                            )
                            throw failure
                        }
                        // Duplicate entries for one artist: the replaced asset is no longer used.
                        (written as? ArtistPictureWriteResult.Written)?.previous?.assetReference
                            ?.takeIf { it != imported.reference }
                            ?.let { replaced ->
                                visualAssetStore.delete(
                                    VisualAssetOwnerType.ARTIST_IMAGE,
                                    payload.metadata.ownerKey,
                                    replaced
                                )
                            }
                        true
                    }
                    VisualAssetOwnerType.PLAYLIST_IMAGE.name -> {
                        val oldPlaylistId = payload.metadata.ownerKey.toLongOrNull()
                            ?: return@runCatching false
                        val newPlaylistId = restoredPlaylistIds[oldPlaylistId]
                            ?: return@runCatching false
                        val imported = visualAssetStore.restoreVariants(
                            ownerType = VisualAssetOwnerType.PLAYLIST_IMAGE,
                            ownerKey = newPlaylistId.toString(),
                            thumbnailBytes = payload.thumbnailBytes,
                            displayBytes = payload.displayBytes
                        )
                        try {
                            playlistsRepository.setCustomArtwork(
                                newPlaylistId,
                                imported.reference
                            )
                        } catch (failure: Throwable) {
                            visualAssetStore.delete(
                                VisualAssetOwnerType.PLAYLIST_IMAGE,
                                newPlaylistId.toString(),
                                imported.reference
                            )
                            throw failure
                        }
                        restoredPlaylistBackupIds += oldPlaylistId
                        true
                    }
                    else -> false
                }
            }.fold(
                onSuccess = { it },
                onFailure = { failure ->
                    if (failure is CancellationException) throw failure
                    Log.w(BACKUP_RESTORE_LOG_TAG, "Visual asset restore skipped after failure", failure)
                    false
                }
            )
            if (restored) restoredCount += 1
        }
        backup.visualAssets.asSequence()
            .filter { it.ownerType == VisualAssetOwnerType.PLAYLIST_IMAGE.name }
            .mapNotNull { it.ownerKey.toLongOrNull() }
            .filterNot(restoredPlaylistBackupIds::contains)
            .mapNotNull(restoredPlaylistIds::get)
            .distinct()
            .forEach { playlistId -> playlistsRepository.resetArtwork(playlistId) }
        return RestoredVisualAssets(restoredCount, withoutProvenanceCount, syntheticCount)
    }

    private fun createThemeTokenBackup(
        preferences: AppPreferencesState
    ): Map<String, BackupPlayerThemeTokenOverrides> {
        return PlayerTheme.entries.mapNotNull { theme ->
            val supportedFields = theme.customizationOptions().map { it.field }.toSet()
            if (supportedFields.isEmpty()) return@mapNotNull null
            val overrides = preferences.playerThemeTokenOverrides[theme]
                ?: PlayerThemeTokenOverrides()
            val backup = BackupPlayerThemeTokenOverrides(
                shellArgb = overrides.shellColor.toBackupArgbIfSupported(
                    PlayerThemeTokenField.SHELL in supportedFields
                ),
                accentArgb = overrides.accentColor.toBackupArgbIfSupported(
                    PlayerThemeTokenField.ACCENT in supportedFields
                ),
                displayBackgroundArgb = overrides.displayBackgroundColor.toBackupArgbIfSupported(
                    PlayerThemeTokenField.DISPLAY_BACKGROUND in supportedFields
                ),
                displayTextArgb = overrides.displayTextColor.toBackupArgbIfSupported(
                    PlayerThemeTokenField.DISPLAY_TEXT in supportedFields
                ),
                secondaryAccentArgb = overrides.secondaryAccentColor.toBackupArgbIfSupported(
                    PlayerThemeTokenField.SECONDARY_ACCENT in supportedFields
                )
            )
            if (backup.hasAnyValue()) theme.id to backup else null
        }.toMap()
    }

    private suspend fun restorePreferences(
        preferences: BackupPreferences,
        restoredPlaylistIds: Map<Long, Long>,
        presetCatalog: StoredDefaultPlayerPresets
    ) {
        val overrides = PlayerTheme.entries.mapNotNull { theme ->
            val backup = preferences.playerThemeTokenOverrides[theme.id] ?: return@mapNotNull null
            val supportedFields = theme.customizationOptions().map { it.field }.toSet()
            if (supportedFields.isEmpty()) return@mapNotNull null
            theme to PlayerThemeTokenOverrides(
                shellColor = backup.shellArgb.toColorIfSupported(
                    PlayerThemeTokenField.SHELL in supportedFields
                ),
                accentColor = backup.accentArgb.toColorIfSupported(
                    PlayerThemeTokenField.ACCENT in supportedFields
                ),
                displayBackgroundColor = backup.displayBackgroundArgb.toColorIfSupported(
                    PlayerThemeTokenField.DISPLAY_BACKGROUND in supportedFields
                ),
                displayTextColor = backup.displayTextArgb.toColorIfSupported(
                    PlayerThemeTokenField.DISPLAY_TEXT in supportedFields
                ),
                secondaryAccentColor = backup.secondaryAccentArgb.toColorIfSupported(
                    PlayerThemeTokenField.SECONDARY_ACCENT in supportedFields
                )
            )
        }.toMap()
        val restoredAppearance = preferences.toModernAppearanceState()
        appPreferencesRepository.replaceAll(
            AppPreferencesState(
                appAppearance = preferences.toAppAppearance(),
                selectedPlayerTheme = PlayerTheme.fromId(preferences.selectedPlayerThemeId),
                tabletLandscapeTheme = TabletLandscapeTheme.fromId(preferences.tabletLandscapeThemeId),
                pocketAdvanceAppearance = preferences.toPocketAdvanceAppearance(),
                pocketHorizonAppearance = preferences.toPocketHorizonAppearance(),
                playerThemeTokenOverrides = overrides,
                modernArtworkTransitionStyle = ModernArtworkTransitionStyle.fromStorageValue(
                    preferences.modernArtworkTransitionStyle
                ),
                modernPlayerAppearance = restoredAppearance.modernPlayerAppearance,
                myPlayerAppearance = restoredAppearance.myPlayerAppearance,
                activeModernAppearanceChoice = restoredAppearance.activeModernAppearanceChoice,
                modernLandscapeLayout = restoredAppearance.modernLandscapeLayout,
                replayGainMode = runCatching { ReplayGainMode.valueOf(preferences.replayGainMode) }
                    .getOrDefault(ReplayGainMode.OFF),
                audioOffloadPreference = AudioOffloadPreference.fromStorageValue(
                    preferences.audioOffloadPreference
                ),
                smoothPlayPauseEnabled = preferences.smoothPlayPauseEnabled,
                crossfadeEnabled = preferences.crossfadeEnabled,
                crossfadeDurationMs = CrossfadePreferences.clampDurationMs(
                    preferences.crossfadeDurationMs
                ),
                preserveAlbumTransitions = preferences.preserveAlbumTransitions,
                folderSelectionMode = FolderSelection.fromStored(
                    storedMode = preferences.folderSelectionMode,
                    storedFolders = preferences.selectedLibraryFolders.toSet()
                ).mode,
                selectedLibraryFolders = FolderSelection.fromStored(
                    storedMode = preferences.folderSelectionMode,
                    storedFolders = preferences.selectedLibraryFolders.toSet()
                ).customFolders,
                songsViewMode = LibraryViewMode.fromStorageValue(preferences.songsViewMode),
                albumsViewMode = LibraryViewMode.fromStorageValue(preferences.albumsViewMode),
                artistsViewMode = LibraryViewMode.fromStorageValue(preferences.artistsViewMode),
                playlistsViewMode = LibraryViewMode.fromStorageValue(preferences.playlistsViewMode),
                playlistPresentation = LibraryViewOption.storedPlaylistOption(preferences.playlistPresentation),
                rememberedPlaylistGrid = LibraryViewOption.storedPlaylistGridOption(preferences.rememberedPlaylistGrid),
                playlistPickerSort = PlaylistPickerSort.fromStorageValue(preferences.playlistPickerSort),
                songsGridColumnCount = preferences.songsGridColumnCount,
                albumsGridColumnCount = preferences.albumsGridColumnCount,
                artistsGridColumnCount = preferences.artistsGridColumnCount,
                playlistsGridColumnCount = preferences.playlistsGridColumnCount,
                homePins = sanitizeHomePins(
                    preferences.homePins.mapNotNull { backupPin ->
                        val type = runCatching { HomePinType.valueOf(backupPin.type) }
                            .getOrNull() ?: return@mapNotNull null
                        HomePin(
                            id = backupPin.id,
                            type = type,
                            title = backupPin.title,
                            subtitle = backupPin.subtitle,
                            anchor = backupPin.anchor?.toSongReference(),
                            playlistId = if (type == HomePinType.PLAYLIST) {
                                backupPin.playlistId?.let(restoredPlaylistIds::get)
                            } else {
                                null
                            }
                        ).normalizedForPersistence()
                    }
                ),
                showRecentlyAddedOnHome = preferences.showRecentlyAddedOnHome,
                showNotCountedPlays = preferences.showNotCountedPlays,
                equalizerPreferences =
                    preferences.equalizer
                        .toEqualizerPreferencesState(),
                isLoaded = true
            ),
            presetCatalog
        )
    }

    private companion object {
        const val APP_NAME = "Sazanami"
    }
}

internal fun BackupPreferences.toPocketAdvanceAppearance(): PocketAdvanceAppearance = PocketAdvanceAppearance(
    consoleFinish = PocketAdvanceConsoleFinish.fromId(pocketAdvanceConsoleFinishId),
    lcdPalette = PocketAdvanceLcdPalette.fromId(pocketAdvanceLcdPaletteId),
    controlsFinish = PocketAdvanceControlsFinish.fromId(pocketAdvanceControlsFinishId)
)

internal fun BackupPreferences.toPocketHorizonAppearance(): PocketHorizonAppearance = PocketHorizonAppearance(
    consoleFinish = PocketHorizonConsoleFinish.fromId(pocketHorizonConsoleFinishId),
    lcdPalette = PocketHorizonLcdPalette.fromId(pocketHorizonLcdPaletteId),
    waveTreatment = PocketHorizonWaveTreatment.fromId(pocketHorizonWaveTreatmentId)
)

internal fun BackupPreferences.toAppAppearance(): AppAppearance =
    AppAppearance.fromStorageValue(appAppearance)

internal fun BackupPreferences.withMyPlayerAppearance(state: AppPreferencesState): BackupPreferences {
    val myPlayer = state.myPlayerAppearance
    return copy(
        modernActiveAppearanceChoice = state.activeModernAppearanceChoice.name,
        modernLandscapeLayout = state.modernLandscapeLayout.storageValue,
        modernSeekbarStyle = myPlayer.seekbar.style.legacyProjection.storageValue,
        modernWaveformSize = myPlayer.seekbar.waveformSize.storageValue,
        modernWaveformDensity = myPlayer.seekbar.waveformDensity.storageValue,
        modernSeekbarColorMode = myPlayer.seekbar.colorMode.storageValue,
        modernBackgroundStyle = myPlayer.background.style.legacyProjection.storageValue,
        modernBlurStrength = myPlayer.background.blurStrength.storageValue,
        modernDimmingStrength = myPlayer.background.dimmingStrength.storageValue,
        modernSolidColorArgb = sanitizeModernSolidColorArgb(myPlayer.background.solidColorArgb),
        modernArtworkShape = myPlayer.artwork.shape.storageValue,
        modernArtworkSize = myPlayer.artwork.size.storageValue,
        modernArtworkFit = myPlayer.artwork.fit.storageValue,
        modernArtworkShadow = myPlayer.artwork.shadow.storageValue,
        modernControlStyle = myPlayer.controls.style.legacyProjection.storageValue,
        modernControlSize = myPlayer.controls.size.storageValue,
        modernControlAccent = myPlayer.controls.accent.storageValue,
        modernLayoutDensity = myPlayer.layout.density.storageValue,
        modernMetadataAlignment = myPlayer.layout.metadataAlignment.storageValue,
        modernShowAudioQualityBadge = myPlayer.layout.showAudioQualityBadge
    )
}

internal fun BackupPreferences.toMyPlayerAppearance(): ModernPlayerAppearance = ModernPlayerAppearance(
    seekbar = ModernSeekbarAppearance(
        style = ModernSeekbarStyle.fromStorageValue(modernSeekbarStyle).legacyProjection,
        waveformSize = ModernWaveformSize.fromStorageValue(modernWaveformSize),
        waveformDensity = ModernWaveformDensity.fromStorageValue(modernWaveformDensity),
        colorMode = ModernSeekbarColorMode.fromStorageValue(modernSeekbarColorMode)
    ),
    background = ModernBackgroundAppearance(
        style = ModernBackgroundStyle.fromStorageValue(modernBackgroundStyle).legacyProjection,
        blurStrength = ModernBlurStrength.fromStorageValue(modernBlurStrength),
        dimmingStrength = ModernDimmingStrength.fromStorageValue(modernDimmingStrength),
        solidColorArgb = sanitizeModernSolidColorArgb(modernSolidColorArgb)
    ),
    artwork = ModernArtworkAppearance(
        shape = ModernArtworkShape.fromStorageValue(modernArtworkShape),
        size = ModernArtworkSize.fromStorageValue(modernArtworkSize),
        fit = ModernArtworkFit.fromStorageValue(modernArtworkFit),
        shadow = ModernArtworkShadow.fromStorageValue(modernArtworkShadow)
    ),
    controls = ModernControlAppearance(
        style = ModernControlStyle.fromStorageValue(modernControlStyle).legacyProjection,
        size = ModernControlSize.fromStorageValue(modernControlSize),
        accent = ModernControlAccent.fromStorageValue(modernControlAccent)
    ),
    layout = ModernLayoutAppearance(
        density = ModernLayoutDensity.fromStorageValue(modernLayoutDensity),
        metadataAlignment = ModernMetadataAlignment.fromStorageValue(modernMetadataAlignment),
        showAudioQualityBadge = modernShowAudioQualityBadge
    )
)

internal fun BackupPreferences.toModernAppearanceState(): AppPreferencesState {
    val myPlayer = toMyPlayerAppearance()
    val choice = ModernAppearanceChoice.fromStorageValue(modernActiveAppearanceChoice)
    return AppPreferencesState(
        modernPlayerAppearance = choice.effectiveAppearance(myPlayer),
        myPlayerAppearance = myPlayer,
        activeModernAppearanceChoice = choice,
        modernLandscapeLayout = ModernLandscapeLayout.fromStorageValue(modernLandscapeLayout)
    )
}

private fun EqualizerPreferencesState
        .toBackupEqualizerPreferences() =
    BackupEqualizerPreferences(
        enabled = enabled,
        preampDb = preampDb,
        automaticHeadroomEnabled =
            automaticHeadroomEnabled,
        bandGainsDb = bandGainsDb.toList(),
        limiterEnabled = limiterEnabled,
        limiterCeilingDbfs = limiterCeilingDbfs,
        userPresets = userPresets.map { preset ->
            BackupEqualizerPreset(
                id = preset.id,
                name = preset.name,
                preampDb = preset.preampDb,
                automaticHeadroomEnabled =
                    preset.automaticHeadroomEnabled,
                bandGainsDb = preset.bandGainsDb.toList()
            )
        },
        mode = mode.name,
        parametricPreampDb = parametricState.preampDb,
        parametricAutomaticHeadroomEnabled =
            parametricState.automaticHeadroomEnabled,
        parametricFilters = parametricState.filters.map {
                filter -> filter.toBackup()
        },
        parametricUserPresets =
            parametricState.userPresets.map { preset ->
                BackupParametricEqualizerPreset(
                    id = preset.id,
                    name = preset.name,
                    preampDb = preset.preampDb,
                    automaticHeadroomEnabled =
                        preset.automaticHeadroomEnabled,
                    filters = preset.filters.map { filter ->
                        filter.toBackup()
                    }
                )
            }
    )

private fun BackupEqualizerPreferences
        .toEqualizerPreferencesState() =
    EqualizerPreferencesState(
        enabled = enabled,
        preampDb = preampDb,
        automaticHeadroomEnabled =
            automaticHeadroomEnabled,
        bandGainsDb = bandGainsDb,
        limiterEnabled = limiterEnabled,
        limiterCeilingDbfs = limiterCeilingDbfs,
        userPresets = userPresets.map { preset ->
            UserEqualizerPreset(
                id = preset.id,
                name = preset.name.trim(),
                preampDb = preset.preampDb,
                automaticHeadroomEnabled =
                    preset.automaticHeadroomEnabled,
                bandGainsDb = preset.bandGainsDb
            )
        },
        mode = EqualizerMode.valueOf(mode),
        parametricState = ParametricEqualizerState(
            preampDb = parametricPreampDb,
            automaticHeadroomEnabled =
                parametricAutomaticHeadroomEnabled,
            filters = parametricFilters.map { filter ->
                filter.toDomain()
            },
            userPresets = parametricUserPresets.map { preset ->
                ParametricEqualizerPreset(
                    id = preset.id,
                    name = preset.name,
                    preampDb = preset.preampDb,
                    automaticHeadroomEnabled =
                        preset.automaticHeadroomEnabled,
                    filters = preset.filters.map { filter ->
                        filter.toDomain()
                    }
                )
            }
        )
    )

private fun ParametricFilter.toBackup() = BackupParametricFilter(
    id = id,
    type = type.name,
    enabled = enabled,
    frequencyHz = frequencyHz,
    gainDb = gainDbOrNull,
    q = qOrNull,
    slope = slopeOrNull
)

private fun Color?.toBackupArgbIfSupported(isSupported: Boolean): Long? {
    return if (isSupported && this != null) toArgb().toUInt().toLong() else null
}

private fun Long?.toColorIfSupported(isSupported: Boolean): Color? {
    return if (isSupported && this != null && this in 0..0xFFFF_FFFFL) {
        Color(toInt())
    } else {
        null
    }
}

private fun BackupPlayerThemeTokenOverrides.hasAnyValue(): Boolean {
    return shellArgb != null || accentArgb != null || displayBackgroundArgb != null ||
            displayTextArgb != null || secondaryAccentArgb != null
}

data class BackupExportResult(
    val favoriteCount: Int,
    val playlistCount: Int,
    val playlistSongCount: Int,
    val listeningHistoryCount: Int,
    val visualAssetCount: Int = 0,
    val lyricsOverrideCount: Int = 0,
    /** Online artist pictures left out because their recorded provenance could not be read. */
    val artistPicturesWithoutProvenanceCount: Int = 0,
    /** Sides of app-managed album artwork in the backup. */
    val albumArtworkCount: Int = 0,
    /**
     * Sides of app-managed album artwork left out because their image, album identity or online
     * provenance could not be read: the export is then reported as incomplete, never as fully
     * successful.
     */
    val albumArtworkNotExportedCount: Int = 0
)

data class BackupRestoreSummary(
    val favoriteCount: Int,
    val playlistCount: Int,
    val playlistSongCount: Int,
    val listeningHistoryCount: Int,
    val selectedFolderCount: Int,
    val visualAssetCount: Int = 0,
    /** Saved lyrics in the backup, including those counted in [lyricsSyntheticCount]. */
    val lyricsOverrideCount: Int = 0,
    /** Of those, synthetic lyrics of a debug build that this build does not restore. */
    val lyricsSyntheticCount: Int = 0,
    /** Online artist pictures in the backup whose provenance is incomplete or invalid; they won't be restored. */
    val artistPicturesWithoutProvenanceCount: Int = 0,
    /** Synthetic artist pictures of a debug build in the backup that this build does not restore. */
    val artistPicturesSyntheticCount: Int = 0,
    /** Sides of app-managed album artwork in the backup. */
    val albumArtworkCount: Int = 0,
    /** Of those, sides that can't be restored whatever the library is (missing or invalid image or identity). */
    val albumArtworkUnrestorableCount: Int = 0,
    /** Of those in the backup, online sides whose provenance is incomplete, invalid or unsupported. */
    val albumArtworkUnreadableProvenanceCount: Int = 0,
    /** Of those in the backup, synthetic sides of a debug build that this build does not restore. */
    val albumArtworkSyntheticCount: Int = 0,
    /** The backup predates album artwork in backups: the album artwork in the app will be kept. */
    val keepsCurrentAlbumArtwork: Boolean = false
)

data class BackupRestoreResult(
    val favoriteCount: Int,
    val playlistCount: Int,
    val playlistSongCount: Int,
    val listeningHistoryCount: Int,
    val selectedFolderCount: Int,
    val visualAssetCount: Int = 0,
    val lyricsOverrideCount: Int = 0,
    /** Synthetic lyrics of a debug build in the backup, which this build did not restore. */
    val lyricsSyntheticCount: Int = 0,
    /**
     * Online artist pictures in the backup that were not restored because their attribution or
     * other provenance was incomplete or invalid; never restored as manual pictures instead.
     */
    val artistPicturesWithoutProvenanceCount: Int = 0,
    /** Synthetic artist pictures of a debug build in the backup, which this build did not restore. */
    val artistPicturesSyntheticCount: Int = 0,
    /** How the backup's album artwork was restored, or kept from before for an earlier schema. */
    val albumArtwork: AlbumArtworkRestoreCounts = AlbumArtworkRestoreCounts()
)

/**
 * The outcome of one in-app restore request. [onlineAccessResetNotSaved] is reported separately
 * from [result]: it never turns a successful restore into a failure, or a failed one into success.
 */
data class BackupRestoreCompletion(
    val result: Result<BackupRestoreResult>,
    /** Online features were turned off, but that could not be saved and may not survive a restart. */
    val onlineAccessResetNotSaved: Boolean = false
)

internal fun AppBackup.toBackupExportResult(): BackupExportResult {
    return BackupExportResult(
        favoriteCount = favorites.size,
        playlistCount = playlists.size,
        playlistSongCount = playlists.sumOf { playlist -> playlist.songs.size },
        listeningHistoryCount = requiredCanonicalListeningHistory()
            .summary.identityCount.toDisplayCount(),
        visualAssetCount = visualAssetPayloads.count { !AlbumArtworkBackup.isAlbumArtworkEntry(it.metadata) },
        lyricsOverrideCount = lyricsOverrides.size,
        artistPicturesWithoutProvenanceCount = artistPicturesWithoutProvenance,
        albumArtworkCount = visualAssetPayloads.count { AlbumArtworkBackup.isAlbumArtworkEntry(it.metadata) },
        albumArtworkNotExportedCount = albumArtworkNotExported
    )
}

internal fun AppBackup.toBackupRestoreSummary(
    restoresSyntheticArtwork: Boolean = SyntheticArtworkPolicy.RESTORES_SYNTHETIC
): BackupRestoreSummary {
    val unrestorableAlbumArtwork = AlbumArtworkBackup.unrestorableCounts(this, restoresSyntheticArtwork)
    // Checked as the restore checks them; nothing is restored or requested here.
    val artistPictures = visualAssetPayloads.map { payload ->
        ArtistPictureProvenanceBackup.screen(payload.metadata.artistPictureProvenance, restoresSyntheticArtwork)
    }
    return BackupRestoreSummary(
        favoriteCount = favorites.size,
        playlistCount = playlists.size,
        playlistSongCount = playlists.sumOf { playlist -> playlist.songs.size },
        listeningHistoryCount = requiredCanonicalListeningHistory()
            .summary.identityCount.toDisplayCount(),
        selectedFolderCount = preferences.selectedLibraryFolders.size,
        visualAssetCount = visualAssetPayloads.count { !AlbumArtworkBackup.isAlbumArtworkEntry(it.metadata) },
        lyricsOverrideCount = lyricsOverrides.size,
        lyricsSyntheticCount = LyricsBackup.syntheticCount(lyricsOverrides, restoresSyntheticArtwork),
        artistPicturesWithoutProvenanceCount = artistPictures.count { it is ArtistPictureProvenanceBackup.Screening.Unreadable },
        artistPicturesSyntheticCount = artistPictures.count { it is ArtistPictureProvenanceBackup.Screening.Synthetic },
        albumArtworkCount = if (includesAlbumArtwork) AlbumArtworkBackup.entryCount(this) else 0,
        albumArtworkUnrestorableCount = (unrestorableAlbumArtwork[AlbumArtworkBackup.Rejection.INVALID] ?: 0) +
            (unrestorableAlbumArtwork[AlbumArtworkBackup.Rejection.MISSING_IMAGE] ?: 0),
        albumArtworkUnreadableProvenanceCount = unrestorableAlbumArtwork[AlbumArtworkBackup.Rejection.UNREADABLE_PROVENANCE] ?: 0,
        albumArtworkSyntheticCount = unrestorableAlbumArtwork[AlbumArtworkBackup.Rejection.SYNTHETIC] ?: 0,
        keepsCurrentAlbumArtwork = !includesAlbumArtwork
    )
}

private fun Long.toDisplayCount(): Int = coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

private fun AppBackup.requiredCanonicalListeningHistory(): BackupListeningHistoryV2 =
    requireNotNull(canonicalListeningHistory) {
        "Sazanami backup schema 10 requires canonical listening history."
    }
