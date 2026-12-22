package io.github.rsgarrido.sazanami.ui.settings

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.backup.BackupExportResult
import io.github.rsgarrido.sazanami.data.backup.BackupRestoreResult
import io.github.rsgarrido.sazanami.data.backup.BackupRestoreSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupArtistPictureWarningTest {
    private fun export(skipped: Int) = BackupExportResult(0, 0, 0, 0, artistPicturesWithoutProvenanceCount = skipped)
    private fun restore(skipped: Int, synthetic: Int = 0) = BackupRestoreResult(
        0, 0, 0, 0, 0, artistPicturesWithoutProvenanceCount = skipped, artistPicturesSyntheticCount = synthetic
    )
    private fun summary(skipped: Int, synthetic: Int = 0) = BackupRestoreSummary(
        0, 0, 0, 0, 0, artistPicturesWithoutProvenanceCount = skipped, artistPicturesSyntheticCount = synthetic
    )

    @Test
    fun nothingIsSaidWhenEveryPictureWasKept() {
        val none = emptyList<BackupArtistPictureWarning>()
        assertEquals(none, BackupArtistPictureWarning.forExport(export(0)))
        assertEquals(none, BackupArtistPictureWarning.forRestore(restore(0)))
        assertEquals(none, BackupArtistPictureWarning.forSummary(summary(0)))
    }

    @Test
    fun picturesLeftOutForUnreadableProvenanceAreReported() {
        assertEquals(
            listOf(BackupArtistPictureWarning(R.plurals.backup_artist_pictures_not_exported, 2)),
            BackupArtistPictureWarning.forExport(export(2))
        )
        assertEquals(
            listOf(BackupArtistPictureWarning(R.plurals.backup_artist_pictures_not_restored, 1)),
            BackupArtistPictureWarning.forRestore(restore(1))
        )
        assertEquals(
            listOf(BackupArtistPictureWarning(R.plurals.backup_artist_pictures_will_not_restore, 3)),
            BackupArtistPictureWarning.forSummary(summary(3))
        )
    }

    @Test
    fun syntheticPicturesLeftOutAreReportedOnTheirOwnLine() {
        val synthetic = BackupArtistPictureWarning(R.plurals.backup_artist_pictures_test_only, 2)
        assertEquals(listOf(synthetic), BackupArtistPictureWarning.forRestore(restore(0, synthetic = 2)))
        assertEquals(
            listOf(BackupArtistPictureWarning(R.plurals.backup_artist_pictures_not_restored, 1), synthetic),
            BackupArtistPictureWarning.forRestore(restore(1, synthetic = 2))
        )
        assertEquals(
            listOf(BackupArtistPictureWarning(R.plurals.backup_artist_pictures_will_not_restore, 1), synthetic),
            BackupArtistPictureWarning.forSummary(summary(1, synthetic = 2))
        )
    }
}
