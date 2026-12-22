package io.github.rsgarrido.sazanami.ui.settings

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.backup.AlbumArtworkRestoreCounts
import io.github.rsgarrido.sazanami.data.backup.BackupExportResult
import io.github.rsgarrido.sazanami.data.backup.BackupRestoreCompletion
import io.github.rsgarrido.sazanami.data.backup.BackupRestoreResult
import io.github.rsgarrido.sazanami.data.backup.BackupRestoreSummary

internal data class BackupPresentationCounts(
    val favorites: Int,
    val playlists: Int,
    val playlistSongs: Int,
    val historyEntries: Int,
    val selectedFolders: Int,
    val pictures: Int,
    val lyrics: Int = 0
)

internal fun BackupExportResult.presentationCounts() = BackupPresentationCounts(
    favoriteCount, playlistCount, playlistSongCount, listeningHistoryCount, 0, visualAssetCount, lyricsOverrideCount
)

internal fun BackupRestoreResult.presentationCounts() = BackupPresentationCounts(
    favoriteCount, playlistCount, playlistSongCount, listeningHistoryCount,
    selectedFolderCount, visualAssetCount, lyricsOverrideCount
)

internal fun BackupRestoreSummary.presentationCounts() = BackupPresentationCounts(
    favoriteCount, playlistCount, playlistSongCount, listeningHistoryCount,
    selectedFolderCount, visualAssetCount, lyricsOverrideCount
)

private fun Resources.backupCountPhrases(counts: BackupPresentationCounts): List<String> = listOf(
    getQuantityString(R.plurals.backup_playlists, counts.playlists, counts.playlists),
    getQuantityString(R.plurals.backup_favorites, counts.favorites, counts.favorites),
    getQuantityString(R.plurals.backup_history_entries, counts.historyEntries, counts.historyEntries),
    getQuantityString(R.plurals.backup_pictures, counts.pictures, counts.pictures)
)

internal fun Resources.backupExportSuccessMessage(result: BackupExportResult): String {
    val phrases = backupCountPhrases(result.presentationCounts())
    return getString(R.string.backup_export_success, phrases[0], phrases[1], phrases[2], phrases[3]) + "\n" + getString(R.string.lyrics_backup_count, result.lyricsOverrideCount) +
        artistPictureLines(BackupArtistPictureWarning.forExport(result)) +
        albumArtworkLines(BackupAlbumArtworkMessages.forExport(result))
}

internal fun Resources.backupRestoreSuccessMessage(result: BackupRestoreResult): String {
    val phrases = backupCountPhrases(result.presentationCounts())
    return getString(R.string.backup_restore_success, phrases[0], phrases[1], phrases[2], phrases[3]) + "\n" + getString(R.string.lyrics_backup_count, result.lyricsOverrideCount) +
        syntheticLyricsLine(BackupSyntheticLyricsWarning.forRestore(result)) +
        artistPictureLines(BackupArtistPictureWarning.forRestore(result)) +
        albumArtworkLines(BackupAlbumArtworkMessages.forRestore(result.albumArtwork))
}

/**
 * Saved lyrics that a restore leaves out because they are a debug build's synthetic lyrics and
 * this build does not restore any; the user is told rather than finding them silently missing.
 */
internal data class BackupSyntheticLyricsWarning(@PluralsRes val plural: Int, val count: Int) {
    companion object {
        fun forRestore(result: BackupRestoreResult): BackupSyntheticLyricsWarning? = of(result.lyricsSyntheticCount)
        fun forSummary(summary: BackupRestoreSummary): BackupSyntheticLyricsWarning? = of(summary.lyricsSyntheticCount)

        private fun of(count: Int) =
            if (count > 0) BackupSyntheticLyricsWarning(R.plurals.backup_lyrics_test_only, count) else null
    }
}

private fun Resources.syntheticLyricsLine(warning: BackupSyntheticLyricsWarning?): String =
    warning?.let { "\n" + getQuantityString(it.plural, it.count, it.count) }.orEmpty()

/**
 * One line about app-managed album artwork: a plural with its count, or (when [plural] is null)
 * the plain string [string]. Every side that is not exported or restored is reported, so an
 * incomplete backup or restore is never shown as fully successful.
 */
internal data class BackupAlbumArtworkMessage(
    @PluralsRes val plural: Int? = null,
    val count: Int = 0,
    @StringRes val string: Int? = null
)

internal object BackupAlbumArtworkMessages {
    fun forExport(result: BackupExportResult): List<BackupAlbumArtworkMessage> = listOfNotNull(
        counted(R.plurals.backup_album_artwork_exported, result.albumArtworkCount),
        counted(R.plurals.backup_album_artwork_not_exported, result.albumArtworkNotExportedCount)
    )

    fun forRestore(counts: AlbumArtworkRestoreCounts): List<BackupAlbumArtworkMessage> = listOfNotNull(
        counted(R.plurals.backup_album_artwork_restored, counts.restored),
        counted(R.plurals.backup_album_artwork_dormant, counts.dormant),
        counted(R.plurals.backup_album_artwork_unreadable, counts.unreadable),
        counted(R.plurals.backup_album_artwork_unmatched, counts.unmatched),
        counted(R.plurals.backup_album_artwork_source_unsupported, counts.unreadableProvenance),
        counted(R.plurals.backup_album_artwork_test_only, counts.synthetic),
        counted(R.plurals.backup_album_artwork_kept, counts.keptFromBeforeRestore)
    )

    fun forSummary(summary: BackupRestoreSummary): List<BackupAlbumArtworkMessage> = listOfNotNull(
        counted(R.plurals.backup_album_artwork_in_backup, summary.albumArtworkCount),
        counted(R.plurals.backup_album_artwork_will_not_restore, summary.albumArtworkUnrestorableCount),
        counted(R.plurals.backup_album_artwork_source_unsupported, summary.albumArtworkUnreadableProvenanceCount),
        counted(R.plurals.backup_album_artwork_test_only, summary.albumArtworkSyntheticCount),
        BackupAlbumArtworkMessage(string = R.string.backup_album_artwork_keeps_current).takeIf { summary.keepsCurrentAlbumArtwork }
    )

    private fun counted(plural: Int, count: Int) = if (count > 0) BackupAlbumArtworkMessage(plural, count) else null
}

private fun Resources.albumArtworkLines(messages: List<BackupAlbumArtworkMessage>): String =
    messages.joinToString("") { message ->
        "\n" + (message.plural?.let { getQuantityString(it, message.count, message.count) } ?: getString(checkNotNull(message.string)))
    }

/**
 * Online artist pictures that a backup leaves out because their provenance (author, license and
 * source) cannot be read or is invalid, or because they are a debug build's synthetic pictures
 * and this build does not restore any. They are never exported or restored as manual pictures
 * instead, so the user is told rather than finding them silently missing.
 */
internal data class BackupArtistPictureWarning(@PluralsRes val plural: Int, val count: Int) {
    companion object {
        fun forExport(result: BackupExportResult): List<BackupArtistPictureWarning> = listOfNotNull(
            of(R.plurals.backup_artist_pictures_not_exported, result.artistPicturesWithoutProvenanceCount)
        )

        fun forRestore(result: BackupRestoreResult): List<BackupArtistPictureWarning> = listOfNotNull(
            of(R.plurals.backup_artist_pictures_not_restored, result.artistPicturesWithoutProvenanceCount),
            of(R.plurals.backup_artist_pictures_test_only, result.artistPicturesSyntheticCount)
        )

        fun forSummary(summary: BackupRestoreSummary): List<BackupArtistPictureWarning> = listOfNotNull(
            of(R.plurals.backup_artist_pictures_will_not_restore, summary.artistPicturesWithoutProvenanceCount),
            of(R.plurals.backup_artist_pictures_test_only, summary.artistPicturesSyntheticCount)
        )

        private fun of(plural: Int, count: Int) = if (count > 0) BackupArtistPictureWarning(plural, count) else null
    }
}

private fun Resources.artistPictureLines(warnings: List<BackupArtistPictureWarning>): String =
    warnings.joinToString("") { "\n" + getQuantityString(it.plural, it.count, it.count) }

/**
 * The restore outcome, followed by a warning when online features were turned off but that could
 * not be saved. The warning never changes whether the restore itself is reported as successful.
 */
internal fun Resources.backupRestoreCompletionMessage(completion: BackupRestoreCompletion): String {
    val restoreMessage = completion.result.fold(
        onSuccess = { backupRestoreSuccessMessage(it) },
        onFailure = { getString(R.string.backup_restore_failure) }
    )
    return if (completion.onlineAccessResetNotSaved) {
        restoreMessage + "\n" + getString(R.string.backup_restore_online_not_saved)
    } else {
        restoreMessage
    }
}

internal fun Resources.backupRestoreSummaryText(summary: BackupRestoreSummary): String {
    val counts = summary.presentationCounts()
    return getString(
        R.string.backup_restore_summary,
        getQuantityString(R.plurals.backup_favorites, counts.favorites, counts.favorites),
        getQuantityString(R.plurals.backup_playlists, counts.playlists, counts.playlists),
        getQuantityString(R.plurals.backup_playlist_songs, counts.playlistSongs, counts.playlistSongs),
        getQuantityString(R.plurals.backup_history_entries, counts.historyEntries, counts.historyEntries),
        getQuantityString(R.plurals.backup_selected_folders, counts.selectedFolders, counts.selectedFolders),
        getQuantityString(R.plurals.backup_pictures, counts.pictures, counts.pictures)
    ) + "\n" + getString(R.string.lyrics_backup_count, counts.lyrics) + "\n" + getString(R.string.lyrics_backup_restore_notice) +
        syntheticLyricsLine(BackupSyntheticLyricsWarning.forSummary(summary)) +
        artistPictureLines(BackupArtistPictureWarning.forSummary(summary)) +
        albumArtworkLines(BackupAlbumArtworkMessages.forSummary(summary))
}
