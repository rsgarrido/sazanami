package io.github.rsgarrido.sazanami.ui.settings

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.backup.AlbumArtworkRestoreCounts
import io.github.rsgarrido.sazanami.data.backup.BackupExportResult
import io.github.rsgarrido.sazanami.data.backup.BackupRestoreSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Album artwork that is not exported or restored is always reported, never silently dropped. */
class BackupAlbumArtworkMessagesTest {
    @Test
    fun nothingIsSaidWithoutAlbumArtwork() {
        assertTrue(BackupAlbumArtworkMessages.forExport(BackupExportResult(0, 0, 0, 0)).isEmpty())
        assertTrue(BackupAlbumArtworkMessages.forRestore(AlbumArtworkRestoreCounts()).isEmpty())
        assertTrue(BackupAlbumArtworkMessages.forSummary(BackupRestoreSummary(0, 0, 0, 0, 0)).isEmpty())
    }

    @Test
    fun anIncompleteExportIsReportedAlongsideWhatWasIncluded() {
        assertEquals(
            listOf(
                BackupAlbumArtworkMessage(R.plurals.backup_album_artwork_exported, 4),
                BackupAlbumArtworkMessage(R.plurals.backup_album_artwork_not_exported, 1)
            ),
            BackupAlbumArtworkMessages.forExport(BackupExportResult(0, 0, 0, 0, albumArtworkCount = 4, albumArtworkNotExportedCount = 1))
        )
    }

    @Test
    fun everyRestoreOutcomeHasItsOwnMessage() {
        assertEquals(
            listOf(
                BackupAlbumArtworkMessage(R.plurals.backup_album_artwork_restored, 3),
                BackupAlbumArtworkMessage(R.plurals.backup_album_artwork_dormant, 2),
                BackupAlbumArtworkMessage(R.plurals.backup_album_artwork_unreadable, 1),
                BackupAlbumArtworkMessage(R.plurals.backup_album_artwork_unmatched, 5),
                BackupAlbumArtworkMessage(R.plurals.backup_album_artwork_source_unsupported, 7),
                BackupAlbumArtworkMessage(R.plurals.backup_album_artwork_test_only, 4)
            ),
            BackupAlbumArtworkMessages.forRestore(
                AlbumArtworkRestoreCounts(
                    restored = 3, dormant = 2, unreadable = 1, unmatched = 5, unreadableProvenance = 7, synthetic = 4
                )
            )
        )
        assertEquals(
            listOf(BackupAlbumArtworkMessage(R.plurals.backup_album_artwork_kept, 6)),
            BackupAlbumArtworkMessages.forRestore(AlbumArtworkRestoreCounts(keptFromBeforeRestore = 6))
        )
    }

    @Test
    fun theSummaryWarnsBeforeTheRestore() {
        assertEquals(
            listOf(
                BackupAlbumArtworkMessage(R.plurals.backup_album_artwork_in_backup, 8),
                BackupAlbumArtworkMessage(R.plurals.backup_album_artwork_will_not_restore, 2),
                BackupAlbumArtworkMessage(R.plurals.backup_album_artwork_source_unsupported, 3),
                BackupAlbumArtworkMessage(R.plurals.backup_album_artwork_test_only, 1)
            ),
            BackupAlbumArtworkMessages.forSummary(
                BackupRestoreSummary(
                    0, 0, 0, 0, 0,
                    albumArtworkCount = 8,
                    albumArtworkUnrestorableCount = 2,
                    albumArtworkUnreadableProvenanceCount = 3,
                    albumArtworkSyntheticCount = 1
                )
            )
        )
        assertEquals(
            listOf(BackupAlbumArtworkMessage(string = R.string.backup_album_artwork_keeps_current)),
            BackupAlbumArtworkMessages.forSummary(BackupRestoreSummary(0, 0, 0, 0, 0, keepsCurrentAlbumArtwork = true))
        )
    }
}
