package io.github.rsgarrido.sazanami.data.backup

import io.github.rsgarrido.sazanami.data.PocketHorizonAppearance
import io.github.rsgarrido.sazanami.data.preferences.AppAppearance
import io.github.rsgarrido.sazanami.data.TabletLandscapeTheme
import io.github.rsgarrido.sazanami.data.PocketAdvanceAppearance
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
data class AppBackup(
    val schemaVersion: Int = AppBackupJson.CURRENT_SCHEMA_VERSION,
    val createdAt: Long,
    val appName: String = "Sazanami",
    val favorites: List<BackupFavoriteSong> = emptyList(),
    val playlistFolders: List<BackupPlaylistFolder> = emptyList(),
    val playlists: List<BackupPlaylist> = emptyList(),
    val listeningHistory: List<BackupListeningHistoryEntry> = emptyList(),
    val canonicalListeningHistory: BackupListeningHistoryV2? = null,
    val songRatings: BackupSongRatings = BackupSongRatings(),
    val lyricsOverrides: List<BackupLyricsOverride> = emptyList(),
    val preferences: BackupPreferences = BackupPreferences(),
    val visualAssets: List<BackupVisualAsset> = emptyList(),
    @Transient val visualAssetPayloads: List<BackupVisualAssetPayload> = emptyList(),
    /**
     * Not written to the archive: online artist pictures left out of this backup because their
     * recorded provenance could not be read, reported to the user after exporting.
     */
    @Transient val artistPicturesWithoutProvenance: Int = 0,
    /**
     * Not written to the archive: whether this backup can represent app-managed album artwork
     * (schema 21 and later). A backup from an earlier schema cannot, so restoring it keeps the
     * album artwork already in the app instead of removing it.
     */
    @Transient val includesAlbumArtwork: Boolean = true,
    /**
     * Not written to the archive: app-managed album artwork sides left out of this backup because
     * their image, album identity or online provenance could not be read, reported to the user
     * after exporting.
     */
    @Transient val albumArtworkNotExported: Int = 0
)

@Serializable
data class BackupVisualAsset(
    val ownerType: String,
    val ownerKey: String,
    val assetReference: String,
    val normalizedArtistName: String? = null,
    val thumbnailEntry: String,
    val displayEntry: String,
    /** Schema 20: set for an artist picture saved from an online source; null for a manual one. */
    val artistPictureProvenance: BackupArtistPictureProvenance? = null,
    /**
     * Schema 21: the album identity of one side of app-managed album artwork (the side is the
     * [ownerType], `ALBUM_FRONT_ARTWORK` or `ALBUM_BACK_ARTWORK`); null for every other asset.
     */
    val albumArtwork: BackupAlbumArtworkDescriptor? = null,
    /** Schema 22: set for album artwork saved from an online source; null for a manual one. */
    val albumArtworkProvenance: BackupAlbumArtworkProvenance? = null
)

/**
 * What a backup records about the album one side of album artwork belongs to: the same
 * descriptor the app stores (see `AlbumArtworkDescriptor`), so the restore can match it to the
 * library conservatively, on this or another device. Titles and artists never match on their own.
 */
@Serializable
data class BackupAlbumArtworkDescriptor(
    val identityVersion: Int,
    val displayTitle: String,
    val displayArtist: String,
    val normalizedTitle: String,
    val normalizedAlbumArtist: String? = null,
    val folderLocations: List<String>,
    val contentFingerprint: String? = null
)

/**
 * Where one side of album artwork saved from an online source came from: the same record the app
 * stores (see `SavedAlbumArtworkProvenanceFormat`).
 *
 * Every field is optional when reading, and [payload] is opaque text here, so a damaged or newer
 * record still decodes: the restore then leaves that side out and reports it, rather than
 * restoring it as if it were manual. Restoring makes no request and grants no online consent.
 */
@Serializable
data class BackupAlbumArtworkProvenance(
    val sourceId: String? = null,
    val formatVersion: Int? = null,
    val payload: String? = null
)

data class BackupVisualAssetPayload(
    val metadata: BackupVisualAsset,
    val thumbnailBytes: ByteArray,
    val displayBytes: ByteArray
)

@Serializable
data class BackupPreferences(
    val folderSelectionMode: String = "",
    val selectedLibraryFolders: List<String> = emptyList(),
    val appAppearance: String = AppAppearance.DARK.storageValue,
    val selectedPlayerThemeId: String = "",
    val tabletLandscapeThemeId: String = TabletLandscapeTheme.NORMAL_PLAYER.id,
    val pocketAdvanceConsoleFinishId: String = PocketAdvanceAppearance.Default.consoleFinish.id,
    val pocketHorizonConsoleFinishId: String = PocketHorizonAppearance.Default.consoleFinish.id,
    val pocketAdvanceLcdPaletteId: String = PocketAdvanceAppearance.Default.lcdPalette.id,
    val pocketHorizonLcdPaletteId: String = PocketHorizonAppearance.Default.lcdPalette.id,
    val pocketAdvanceControlsFinishId: String = PocketAdvanceAppearance.Default.controlsFinish.id,
    val pocketHorizonWaveTreatmentId: String = PocketHorizonAppearance.Default.waveTreatment.id,
    val replayGainMode: String = "",
    val audioOffloadPreference: String = "",
    val smoothPlayPauseEnabled: Boolean = true,
    val crossfadeEnabled: Boolean = false,
    val crossfadeDurationMs: Int = 5_000,
    val preserveAlbumTransitions: Boolean = true,
    val modernArtworkTransitionStyle: String = "slide",
    val modernLandscapeLayout: String = "balanced",
    val modernActiveAppearanceChoice: String = "MY_PLAYER",
    val modernSeekbarStyle: String = "waveform_preview",
    val modernWaveformSize: String = "standard",
    val modernWaveformDensity: String = "balanced",
    val modernSeekbarColorMode: String = "white",
    val modernBackgroundStyle: String = "blurred_artwork",
    val modernBlurStrength: String = "medium",
    val modernDimmingStrength: String = "medium",
    val modernSolidColorArgb: Long = 0xFF17191F,
    val modernArtworkShape: String = "rounded",
    val modernArtworkSize: String = "standard",
    val modernArtworkFit: String = "crop",
    val modernArtworkShadow: String = "soft",
    val modernControlStyle: String = "glass",
    val modernControlSize: String = "standard",
    val modernControlAccent: String = "white",
    val modernLayoutDensity: String = "balanced",
    val modernMetadataAlignment: String = "left",
    val modernShowAudioQualityBadge: Boolean = true,
    val playerThemeTokenOverrides: Map<String, BackupPlayerThemeTokenOverrides> = emptyMap(),
    val songsViewMode: String = "list",
    val albumsViewMode: String = "list",
    val artistsViewMode: String = "list",
    val playlistsViewMode: String = "list",
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val playlistPresentation: String? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val rememberedPlaylistGrid: String? = null,
    val playlistPickerSort: String? = null,
    val songsGridColumnCount: Int = 2,
    val albumsGridColumnCount: Int = 2,
    val artistsGridColumnCount: Int = 2,
    val playlistsGridColumnCount: Int = 2,
    val homePins: List<BackupHomePin> = emptyList(),
    val showRecentlyAddedOnHome: Boolean = true,
    val showNotCountedPlays: Boolean = false,
    val equalizer: BackupEqualizerPreferences =
        BackupEqualizerPreferences(),
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val defaultPlayerPresets: BackupDefaultPlayerPresets = BackupDefaultPlayerPresets.Absent
)

@Serializable
data class BackupHomePin(
    val id: String,
    val type: String,
    val title: String,
    val subtitle: String = "",
    val anchor: BackupSongReference? = null,
    val playlistId: Long? = null
)

@Serializable
data class BackupEqualizerPreferences(
    val enabled: Boolean = false,
    val preampDb: Double = 0.0,
    val automaticHeadroomEnabled: Boolean = true,
    val bandGainsDb: List<Double> = List(10) { 0.0 },
    val limiterEnabled: Boolean = false,
    val limiterCeilingDbfs: Double = -1.0,
    val userPresets: List<BackupEqualizerPreset> = emptyList(),
    val mode: String = "GRAPHIC",
    val parametricPreampDb: Double = 0.0,
    val parametricAutomaticHeadroomEnabled: Boolean = true,
    val parametricFilters: List<BackupParametricFilter> = emptyList(),
    val parametricUserPresets:
    List<BackupParametricEqualizerPreset> = emptyList()
)

@Serializable
data class BackupEqualizerPreset(
    val id: String,
    val name: String,
    val preampDb: Double,
    val automaticHeadroomEnabled: Boolean,
    val bandGainsDb: List<Double>
)

@Serializable
data class BackupParametricFilter(
    val id: String,
    val type: String,
    val enabled: Boolean,
    val frequencyHz: Double,
    val gainDb: Double? = null,
    val q: Double? = null,
    val slope: Double? = null
)

@Serializable
data class BackupParametricEqualizerPreset(
    val id: String,
    val name: String,
    val preampDb: Double,
    val automaticHeadroomEnabled: Boolean,
    val filters: List<BackupParametricFilter>
)

@Serializable
data class BackupPlayerThemeTokenOverrides(
    val shellArgb: Long? = null,
    val accentArgb: Long? = null,
    val displayBackgroundArgb: Long? = null,
    val displayTextArgb: Long? = null,
    val secondaryAccentArgb: Long? = null
)

@Serializable
data class BackupFavoriteSong(
    val songKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val duration: Long,
    val createdAt: Long,
    val reference: BackupSongReference? = null
)

@Serializable
data class BackupPlaylist(
    val playlistId: Long? = null,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val type: String = "MANUAL",
    val artworkMode: String = "AUTOMATIC",
    val artworkReference: String? = null,
    val folderId: Long? = null,
    val songs: List<BackupPlaylistSong> = emptyList(),
    val smartDefinition: BackupSmartPlaylistDefinition? = null,
    val generatedState: BackupGeneratedPlaylistState? = null
)

@Serializable
data class BackupSmartPlaylistDefinition(
    val matchMode: String = "ALL",
    val rules: List<io.github.rsgarrido.sazanami.data.SmartPlaylistRule> = emptyList(),
    val sortField: String = "title",
    val sortDirection: String = "ASC",
    val resultLimit: Int? = null,
    val definitionVersion: Int = 1,
    val updatedAt: Long = 0L
)

@Serializable
data class BackupGeneratedPlaylistState(
    val templateKey: String,
    val membershipMode: String = "snapshot",
    val refreshPolicy: String,
    val refreshIntervalMillis: Long? = null,
    val lastRefreshedAt: Long? = null,
    val snapshotVersion: Int = 1,
    val songs: List<BackupGeneratedPlaylistSong> = emptyList()
)

@Serializable
data class BackupGeneratedPlaylistSong(
    val position: Int,
    val reference: BackupSongReference
)

@Serializable
data class BackupPlaylistFolder(
    val folderId: Long,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Serializable
data class BackupPlaylistSong(
    val songKey: String,
    val position: Int,
    val title: String,
    val artist: String,
    val album: String,
    val duration: Long,
    val addedAt: Long,
    val reference: BackupSongReference? = null
)

@Serializable
data class BackupListeningHistoryEntry(
    val songKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val duration: Long,
    val playCount: Int,
    val firstPlayedAt: Long,
    val lastPlayedAt: Long,
    val reference: BackupSongReference? = null
)

@Serializable
data class BackupListeningHistoryV2(
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val identities: List<BackupListeningTrackIdentity> = emptyList(),
    val bindings: List<BackupLocalTrackBinding> = emptyList(),
    val baselines: List<BackupLegacyListeningBaseline> = emptyList(),
    val events: List<BackupListeningEvent> = emptyList(),
    val importSources: List<BackupListeningImportSource> = emptyList(),
    val importBatches: List<BackupListeningImportBatch> = emptyList(),
    val externalTrackIds: List<BackupListeningTrackExternalId> = emptyList(),
    val importedEventEvidence: List<BackupImportedListeningEventEvidence> = emptyList(),
    val batchEventObservations: List<BackupListeningImportBatchEvent> = emptyList(),
    val reconciliations: List<BackupListeningIdentityReconciliation> = emptyList(),
    val summary: BackupListeningHistorySummary = BackupListeningHistorySummary()
) {
    companion object {
        const val CURRENT_FORMAT_VERSION = 2
    }
}

@Serializable
data class BackupListeningTrackIdentity(
    val backupIdentityId: Long,
    val titleSnapshot: String,
    val artistSnapshot: String,
    val albumSnapshot: String,
    val albumArtistSnapshot: String?,
    val durationMsSnapshot: Long?,
    val normalizedTitle: String,
    val normalizedArtist: String,
    val normalizedAlbum: String,
    val metadataKey: String?,
    val metadataKeyVersion: Int,
    val createdAt: Long,
    val updatedAt: Long
)

@Serializable
data class BackupLocalTrackBinding(
    val backupBindingId: Long,
    val trackIdentityBackupId: Long,
    val referenceKey: String,
    val mediaStoreId: Long?,
    val volumeName: String?,
    val contentUri: String?,
    val relativePath: String?,
    val displayName: String?,
    val absolutePath: String?,
    val fileSizeBytes: Long?,
    val dateModifiedEpochSeconds: Long?,
    val durationMsSnapshot: Long?,
    val legacyStableKey: String?,
    val portableKey: String?,
    val portableKeyVersion: Int?,
    val firstSeenAt: Long,
    val lastSeenAt: Long,
    val missingSince: Long?
)

@Serializable
data class BackupLegacyListeningBaseline(
    val trackIdentityBackupId: Long,
    val historicalPlayCount: Int,
    val firstKnownPlayedAt: Long,
    val lastKnownPlayedAt: Long,
    val legacyReferenceKey: String,
    val migratedAt: Long
)

@Serializable
data class BackupListeningEvent(
    val eventUuid: String,
    val source: String,
    val trackIdentityBackupId: Long,
    val localTrackBindingBackupId: Long?,
    val playbackSessionId: String?,
    val startedAt: Long?,
    val endedAt: Long?,
    val listenedMs: Long,
    val trackDurationMs: Long?,
    val qualifiedAsPlay: Boolean,
    val qualificationReason: String,
    val qualificationRuleVersion: Int,
    val endReason: String?,
    val sourceEventKey: String?,
    val importBatchId: Long?,
    val createdAt: Long,
    val attributionAt: Long = startedAt ?: endedAt ?: 0L,
    val timestampEvidence: String = "native_exact",
    val qualificationPolicy: String = when (source) {
        "native" -> "native"
        "spotify_import" -> "spotify"
        "lastfm_import" -> "lastfm"
        else -> "other_import"
    },
    val completionClassification: String = if (source == "native" && endReason == "natural_end") "native_natural" else "none",
    val publicationState: String = if (source == "native") "native" else "import_published"
)

@Serializable data class BackupListeningImportSource(
    val backupSourceProfileId: Long, val stableUuid: String, val sourceType: String,
    val displayLabel: String, val accountIdentityDigest: String?, val createdAt: Long, val updatedAt: Long
)

@Serializable data class BackupListeningImportBatch(
    val backupBatchId: Long, val stableUuid: String, val sourceProfileBackupId: Long,
    val status: String, val parserVersion: Int, val qualificationPolicy: String,
    val qualificationRuleVersion: Int, val startedAt: Long, val completedAt: Long?,
    val sourceRangeStart: Long?, val sourceRangeEnd: Long?, val parsedCount: Long,
    val insertedCount: Long, val duplicateCount: Long, val ignoredCount: Long,
    val invalidCount: Long, val exactMatchCount: Long, val ambiguousMatchCount: Long,
    val unmatchedCount: Long, val qualifiedCount: Long, val failureCategory: String?,
    val createdAppVersion: String
)

@Serializable data class BackupListeningTrackExternalId(
    val trackIdentityBackupId: Long, val sourceType: String, val externalId: String,
    val createdAt: Long, val lastSeenAt: Long
)

@Serializable data class BackupImportedListeningEventEvidence(
    val eventUuid: String, val sourceProfileBackupId: Long, val fingerprintVersion: Int,
    val fingerprint: String, val duplicateOrdinal: Int, val normalizedReasonStart: String?,
    val normalizedReasonEnd: String?, val skippedState: String, val matchDispositionAtImport: String
)

@Serializable data class BackupListeningImportBatchEvent(val batchBackupId: Long, val eventUuid: String)

@Serializable
data class BackupListeningIdentityReconciliation(
    val sourceIdentityBackupId: Long,
    val targetIdentityBackupId: Long,
    val reconciledAt: Long
)

@Serializable
data class BackupListeningHistorySummary(
    val identityCount: Long = 0,
    val bindingCount: Long = 0,
    val baselineCount: Long = 0,
    val eventCount: Long = 0,
    val qualifiedEventCount: Long = 0,
    val nonQualifiedEventCount: Long = 0,
    val earliestDetailedEventAt: Long? = null,
    val latestDetailedEventAt: Long? = null
)

@Serializable
data class BackupSongRatings(
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val entries: List<BackupSongRating> = emptyList()
) {
    companion object {
        const val CURRENT_FORMAT_VERSION = 1
    }
}

@Serializable
data class BackupSongRating(
    val trackIdentityBackupId: Long,
    val rating: Int,
    val ratedAt: Long,
    val updatedAt: Long
)

@Serializable
data class BackupSongReference(
    val relativePath: String = "",
    val displayName: String = "",
    val fileSizeBytes: Long = 0L,
    val duration: Long = 0L,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val albumArtist: String = "",
    val legacyStableKey: String = "",
    val portableKey: String = "",
    val portableKeyVersion: Int = 1
)
