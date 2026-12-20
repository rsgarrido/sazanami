package io.github.rsgarrido.sazanami.ui.settings

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.backup.BackupExportResult
import io.github.rsgarrido.sazanami.data.backup.BackupRestoreResult
import io.github.rsgarrido.sazanami.data.backup.BackupRestoreSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackupArtistPictureWarningTest {
    private fun export(skipped: Int) = BackupExportResult(0, 0, 0, 0, artistPicturesWithoutProvenanceCount = skipped)
    private fun restore(skipped: Int) = BackupRestoreResult(0, 0, 0, 0, 0, artistPicturesWithoutProvenanceCount = skipped)
    private fun summary(skipped: Int) = BackupRestoreSummary(0, 0, 0, 0, 0, artistPicturesWithoutProvenanceCount = skipped)

    @Test
    fun nothingIsSaidWhenEveryPictureWasKept() {
        assertNull(BackupArtistPictureWarning.forExport(export(0)))
        assertNull(BackupArtistPictureWarning.forRestore(restore(0)))
        assertNull(BackupArtistPictureWarning.forSummary(summary(0)))
    }

    @Test
    fun picturesLeftOutForUnreadableProvenanceAreReported() {
        assertEquals(
            BackupArtistPictureWarning(R.plurals.backup_artist_pictures_not_exported, 2),
            BackupArtistPictureWarning.forExport(export(2))
        )
        assertEquals(
            BackupArtistPictureWarning(R.plurals.backup_artist_pictures_not_restored, 1),
            BackupArtistPictureWarning.forRestore(restore(1))
        )
        assertEquals(
            BackupArtistPictureWarning(R.plurals.backup_artist_pictures_will_not_restore, 3),
            BackupArtistPictureWarning.forSummary(summary(3))
        )
    }
}
