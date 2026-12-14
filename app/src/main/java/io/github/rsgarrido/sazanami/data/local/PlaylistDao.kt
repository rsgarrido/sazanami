package io.github.rsgarrido.sazanami.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import io.github.rsgarrido.sazanami.data.PlaylistAdditionResult
import io.github.rsgarrido.sazanami.data.PlaylistDestinationAddition
import io.github.rsgarrido.sazanami.data.PlaylistOrderChange
import io.github.rsgarrido.sazanami.data.PlaylistOrderResult
import io.github.rsgarrido.sazanami.data.PlaylistType
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.SongReferenceIndex
import io.github.rsgarrido.sazanami.data.SongReferenceResolution
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.data.playlistSongEntity
import io.github.rsgarrido.sazanami.data.toSongReference

@Dao
interface PlaylistDao {

    @Query("SELECT * FROM playlists ORDER BY createdAt ASC, playlistId ASC")
    suspend fun getAllPlaylistEntities(): List<PlaylistEntity>

    @Query("SELECT * FROM playlist_folders ORDER BY name COLLATE NOCASE ASC, folderId ASC")
    suspend fun getAllPlaylistFolderEntities(): List<PlaylistFolderEntity>

    @Query(
        """
        SELECT playlist_folders.folderId,
               playlist_folders.name,
               playlist_folders.createdAt,
               playlist_folders.updatedAt,
               COUNT(playlists.playlistId) AS playlistCount
        FROM playlist_folders
        LEFT JOIN playlists ON playlists.folderId = playlist_folders.folderId
        GROUP BY playlist_folders.folderId
        ORDER BY playlist_folders.name COLLATE NOCASE ASC, playlist_folders.folderId ASC
        """
    )
    suspend fun getPlaylistFoldersWithCount(): List<PlaylistFolderWithCount>

    @Query("SELECT * FROM playlist_songs ORDER BY playlistId ASC, position ASC")
    suspend fun getAllPlaylistSongEntities(): List<PlaylistSongEntity>

    @Query(
        """
        SELECT 
            playlists.playlistId,
            playlists.name,
            playlists.type,
            playlists.artworkMode,
            playlists.artworkReference,
            playlists.folderId,
            playlists.createdAt,
            playlists.updatedAt,
            COUNT(CASE WHEN playlists.type = 'MANUAL' THEN playlist_songs.playlistSongId END) AS songCount,
            COALESCE(SUM(CASE WHEN playlists.type = 'MANUAL' AND playlist_songs.duration > 0 THEN playlist_songs.duration ELSE 0 END), 0) AS totalDuration
        FROM playlists
        LEFT JOIN playlist_songs ON playlists.playlistId = playlist_songs.playlistId
        GROUP BY playlists.playlistId
        ORDER BY playlists.updatedAt DESC
        """
    )
    suspend fun getPlaylistsWithSongCount(): List<PlaylistWithSongCount>

    @Query("SELECT * FROM playlists WHERE playlistId = :playlistId LIMIT 1")
    suspend fun getPlaylistById(playlistId: Long): PlaylistEntity?

    @Query("SELECT * FROM playlists WHERE playlistId IN (:ids)")
    suspend fun getPlaylistsByIds(ids: List<Long>): List<PlaylistEntity>

    @Query("SELECT * FROM playlist_folders WHERE folderId = :folderId LIMIT 1")
    suspend fun getPlaylistFolderById(folderId: Long): PlaylistFolderEntity?

    @Query("SELECT * FROM playlist_songs WHERE playlistId = :playlistId ORDER BY position ASC, playlistSongId ASC")
    suspend fun getPlaylistSongs(playlistId: Long): List<PlaylistSongEntity>

    @Query(
        """
        SELECT * FROM playlist_songs
        WHERE playlistId = :playlistId AND playlistSongId > :afterId
        ORDER BY playlistSongId ASC LIMIT :limit
        """
    )
    suspend fun getPlaylistMembershipPage(playlistId: Long, afterId: Long, limit: Int): List<PlaylistSongEntity>

    @Query("SELECT COUNT(*) FROM playlists WHERE LOWER(name) = LOWER(:name)")
    suspend fun countPlaylistsWithName(name: String): Int

    @Query(
        """
        SELECT COUNT(*) 
        FROM playlists 
        WHERE LOWER(name) = LOWER(:name) 
        AND playlistId != :playlistId
        """
    )
    suspend fun countOtherPlaylistsWithName(
        playlistId: Long,
        name: String
    ): Int

    @Query("SELECT COUNT(*) FROM playlist_folders WHERE LOWER(name) = LOWER(:name)")
    suspend fun countPlaylistFoldersWithName(name: String): Int

    @Query(
        """
        SELECT COUNT(*) FROM playlist_folders
        WHERE LOWER(name) = LOWER(:name) AND folderId != :folderId
        """
    )
    suspend fun countOtherPlaylistFoldersWithName(folderId: Long, name: String): Int

    @Insert
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Insert
    suspend fun insertPlaylistFolder(folder: PlaylistFolderEntity): Long

    @Insert
    suspend fun insertPlaylistSong(playlistSong: PlaylistSongEntity): Long

    @Insert
    suspend fun insertPlaylistSongs(playlistSongs: List<PlaylistSongEntity>): List<Long>

    @Transaction
    suspend fun appendSongsToPlaylists(
        playlistIds: List<Long>,
        incoming: Map<String, Song>,
        libraryIndex: SongReferenceIndex,
        extraInputIndex: SongReferenceIndex
    ): PlaylistAdditionResult {
        val destinations = playlistIds.chunked(PlaylistAdditionPageSize)
            .flatMap { getPlaylistsByIds(it) }
            .associateBy(PlaylistEntity::playlistId)
        val unavailable = playlistIds.filterTo(linkedSetOf()) {
            destinations[it]?.type != PlaylistType.MANUAL.name
        }
        if (unavailable.isNotEmpty()) return PlaylistAdditionResult.Unavailable(unavailable)

        val now = System.currentTimeMillis()
        val results = playlistIds.map { playlistId ->
            val missing = LinkedHashMap(incoming)
            var afterId = Long.MIN_VALUE
            while (missing.isNotEmpty()) {
                val page = getPlaylistMembershipPage(playlistId, afterId, PlaylistAdditionPageSize)
                for (row in page) {
                    val reference = row.toSongReference()
                    val libraryMatch = libraryIndex.resolve(reference)
                    // Preserve an ambiguous library match even when only one candidate was submitted.
                    val match = if (libraryMatch == SongReferenceResolution.NotFound) {
                        extraInputIndex.resolve(reference)
                    } else {
                        libraryMatch
                    }
                    if (match is SongReferenceResolution.Resolved) missing.remove(match.song.membershipKey())
                }
                if (page.size < PlaylistAdditionPageSize) break
                afterId = page.last().playlistSongId
            }

            if (missing.isNotEmpty()) {
                val lastPosition = getLastPositionForPlaylist(playlistId).toLong()
                check(lastPosition + missing.size <= Int.MAX_VALUE) { "Playlist positions exhausted" }
                var position = lastPosition + 1
                for (chunk in missing.values.asSequence().chunked(PlaylistAdditionPageSize)) {
                    insertPlaylistSongs(chunk.map { song -> playlistSongEntity(playlistId, (position++).toInt(), song, now) })
                }
                updatePlaylistTimestamp(playlistId, now)
            }
            PlaylistDestinationAddition(
                playlistId, destinations.getValue(playlistId).name, missing.size, incoming.size - missing.size
            )
        }
        return PlaylistAdditionResult.Committed(results)
    }

    @Update
    suspend fun updatePlaylistSong(playlistSong: PlaylistSongEntity)

    @Update(entity = PlaylistSongEntity::class)
    suspend fun updatePlaylistSongReferences(references: List<PlaylistSongReferenceUpdate>)

    @Update(entity = PlaylistSongEntity::class)
    suspend fun updatePlaylistSongPositions(positions: List<PlaylistSongPositionUpdate>): Int

    @Transaction
    suspend fun updatePlaylistSongOrder(
        playlistId: Long,
        change: PlaylistOrderChange,
        updatedAt: Long
    ): PlaylistOrderResult {
        if (getPlaylistById(playlistId)?.type != PlaylistType.MANUAL.name) {
            return PlaylistOrderResult.Conflict
        }
        val playlistSongs = getPlaylistSongs(playlistId)
        val currentIds = playlistSongs.map(PlaylistSongEntity::playlistSongId)
        val orderedIds = change.reorderedIds
        if (
            currentIds != change.expectedIds ||
            orderedIds.size != currentIds.size ||
            orderedIds.toSet() != currentIds.toSet()
        ) {
            return PlaylistOrderResult.Conflict
        }
        if (currentIds == orderedIds) return PlaylistOrderResult.Unchanged

        val songsById = playlistSongs.associateBy(PlaylistSongEntity::playlistSongId)
        val updates = orderedIds.mapIndexedNotNull { position, id ->
            PlaylistSongPositionUpdate(id, position).takeIf { songsById.getValue(id).position != position }
        }
        check(updatePlaylistSongPositions(updates) == updates.size)
        updatePlaylistTimestamp(playlistId, updatedAt)
        return PlaylistOrderResult.Changed
    }

    @Query("UPDATE playlists SET name = :name, updatedAt = :updatedAt WHERE playlistId = :playlistId")
    suspend fun renamePlaylist(
        playlistId: Long,
        name: String,
        updatedAt: Long
    )

    @Query(
        """
        UPDATE playlists
        SET artworkMode = :artworkMode,
            artworkReference = :artworkReference,
            updatedAt = :updatedAt
        WHERE playlistId = :playlistId
        """
    )
    suspend fun updatePlaylistArtwork(
        playlistId: Long,
        artworkMode: String,
        artworkReference: String?,
        updatedAt: Long
    )

    @Query(
        "UPDATE playlist_folders SET name = :name, updatedAt = :updatedAt WHERE folderId = :folderId"
    )
    suspend fun renamePlaylistFolder(folderId: Long, name: String, updatedAt: Long)

    @Query("UPDATE playlist_folders SET updatedAt = :updatedAt WHERE folderId = :folderId")
    suspend fun updatePlaylistFolderTimestamp(folderId: Long, updatedAt: Long)

    @Query(
        "UPDATE playlists SET folderId = :folderId, updatedAt = :updatedAt WHERE playlistId = :playlistId"
    )
    suspend fun updatePlaylistFolderMembership(
        playlistId: Long,
        folderId: Long?,
        updatedAt: Long
    )

    @Transaction
    suspend fun movePlaylistToFolder(
        playlistId: Long,
        folderId: Long?,
        updatedAt: Long
    ): Boolean {
        val playlist = getPlaylistById(playlistId) ?: return false
        if (playlist.folderId == folderId) return true
        if (folderId != null && getPlaylistFolderById(folderId) == null) return false

        updatePlaylistFolderMembership(playlistId, folderId, updatedAt)
        playlist.folderId?.let { updatePlaylistFolderTimestamp(it, updatedAt) }
        folderId?.let { updatePlaylistFolderTimestamp(it, updatedAt) }
        return true
    }

    @Query(
        "UPDATE playlists SET folderId = NULL, updatedAt = :updatedAt WHERE folderId = :folderId"
    )
    suspend fun moveFolderPlaylistsToRoot(folderId: Long, updatedAt: Long)

    @Query("DELETE FROM playlist_folders WHERE folderId = :folderId")
    suspend fun deletePlaylistFolderEntity(folderId: Long)

    @Transaction
    suspend fun deletePlaylistFolder(folderId: Long, updatedAt: Long) {
        moveFolderPlaylistsToRoot(folderId, updatedAt)
        deletePlaylistFolderEntity(folderId)
    }

    @Query("DELETE FROM playlists WHERE playlistId = :playlistId")
    suspend fun deletePlaylist(playlistId: Long)

    @Query("DELETE FROM playlist_songs WHERE playlistSongId = :playlistSongId")
    suspend fun deletePlaylistSong(playlistSongId: Long)

    @Query("DELETE FROM playlist_songs")
    suspend fun deleteAllPlaylistSongs()

    @Query("DELETE FROM playlists")
    suspend fun deleteAllPlaylists()

    @Query("DELETE FROM playlist_folders")
    suspend fun deleteAllPlaylistFolders()

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun getLastPositionForPlaylist(playlistId: Long): Int

    @Query("UPDATE playlists SET updatedAt = :updatedAt WHERE playlistId = :playlistId")
    suspend fun updatePlaylistTimestamp(playlistId: Long, updatedAt: Long)
}

private const val PlaylistAdditionPageSize = 256
