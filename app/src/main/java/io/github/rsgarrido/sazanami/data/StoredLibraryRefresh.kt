package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.net.Uri
import io.github.rsgarrido.sazanami.data.local.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads single files of the stored library again, for when no interface is open whose library would do
 * it for all of them: playback, Android Auto and smart playlists read the stored one.
 */
internal class StoredLibraryRefresh(
    private val context: Context,
    private val database: AppDatabase,
    private val folderArtworkTree: () -> Uri?
) {
    /**
     * Brings the stored songs in the files at [paths] in line with MediaStore and their tags, as a scan
     * of the library does, and returns them. Songs that are not stored, or not found any more, are left
     * to the next such scan.
     */
    suspend fun refresh(paths: List<String>): List<Song> = withContext(Dispatchers.IO) {
        val changedPaths = paths.toSet()
        val cache = LibraryCacheRepository(database.cachedSongDao())
        val stored = cache.getAllCachedSongs().filter { it.filePath in changedPaths }
        if (stored.isEmpty()) return@withContext emptyList()
        val repository = MusicRepository(context)
        val storedIds = stored.mapTo(HashSet(), Song::id)
        val current = checkNotNull(repository.queryLibraryIndex()) { "The library could not be read." }
            .filter { it.id in storedIds }
        if (current.isEmpty()) return@withContext emptyList()
        val refreshed = repository.refreshLibrary(
            cachedSongs = stored,
            forceArtworkRefreshIds = storedIds,
            indexSongsOverride = current,
            folderArtworkTreeUri = folderArtworkTree()
        ).songs
        cache.updateCachedSongs(refreshed)
        refreshed
    }
}

/** These songs with those in [refreshed] in place of their earlier versions; what only the app shows for them stays. */
internal fun List<Song>.withRefreshed(refreshed: List<Song>): List<Song> {
    val byId = refreshed.associateBy(Song::id)
    return map { song -> byId[song.id]?.copy(managedAlbumArtworkUri = song.managedAlbumArtworkUri) ?: song }
}
