package io.github.rsgarrido.sazanami.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        DatabaseMarkerEntity::class,
        FavoriteSongEntity::class,
        PlaylistFolderEntity::class,
        PlaylistEntity::class,
        PlaylistSongEntity::class,
        SongPlayStatsEntity::class,
        CachedSongEntity::class,
        ListeningTrackIdentityEntity::class,
        LocalTrackBindingEntity::class,
        ListeningIdentityReconciliationEntity::class,
        ListeningEventEntity::class,
        LegacyListeningBaselineEntity::class,
        SongRatingEntity::class,
        ListeningImportSourceEntity::class,
        ListeningImportBatchEntity::class,
        ListeningTrackExternalIdEntity::class,
        ImportedListeningEventEvidenceEntity::class,
        ListeningImportBatchEventEntity::class,
        SmartPlaylistDefinitionEntity::class,
        SmartPlaylistResolutionStateEntity::class,
        SmartPlaylistCachedSongEntity::class,
        GeneratedPlaylistStateEntity::class,
        GeneratedPlaylistSongEntity::class,
        ArtistPictureAssignmentEntity::class,
        AlbumArtworkAssignmentEntity::class,
        PlaybackQueueEntity::class,
        PlaybackQueueEntryEntity::class,
        PlaybackQueueStateEntity::class,
        LyricsOverrideEntity::class,
        LyricsDraftEntity::class,
        LyricsStorageEpochEntity::class
    ],
    version = 23,
    exportSchema = true
)
@TypeConverters(ListeningHistoryTypeConverters::class, PlaybackQueueTypeConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun lyricsDao(): LyricsDao
    abstract fun favoriteSongDao(): FavoriteSongDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun songPlayStatsDao(): SongPlayStatsDao
    abstract fun cachedSongDao(): CachedSongDao
    abstract fun listeningTrackIdentityDao(): ListeningTrackIdentityDao
    abstract fun localTrackBindingDao(): LocalTrackBindingDao
    abstract fun listeningIdentityReconciliationDao(): ListeningIdentityReconciliationDao
    abstract fun listeningIdentityReconciliationCandidateDao(): ListeningIdentityReconciliationCandidateDao
    abstract fun listeningEventDao(): ListeningEventDao
    abstract fun listeningStatsDao(): ListeningStatsDao
    abstract fun legacyListeningBaselineDao(): LegacyListeningBaselineDao
    abstract fun songRatingDao(): SongRatingDao
    abstract fun listeningImportSourceDao(): ListeningImportSourceDao
    abstract fun listeningImportBatchDao(): ListeningImportBatchDao
    abstract fun listeningTrackExternalIdDao(): ListeningTrackExternalIdDao
    abstract fun importedListeningEventEvidenceDao(): ImportedListeningEventEvidenceDao
    abstract fun listeningImportBatchEventDao(): ListeningImportBatchEventDao
    abstract fun smartPlaylistDao(): SmartPlaylistDao
    abstract fun artistPictureAssignmentDao(): ArtistPictureAssignmentDao
    abstract fun albumArtworkAssignmentDao(): AlbumArtworkAssignmentDao
    abstract fun playbackQueueDao(): PlaybackQueueDao
}
