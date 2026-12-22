package io.github.rsgarrido.sazanami.ui.settings

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.backup.BackupRestoreResult
import io.github.rsgarrido.sazanami.data.backup.BackupRestoreSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackupSyntheticLyricsWarningTest {
    @Test fun skippedSyntheticLyricsAreReportedBeforeAndAfterARestore() {
        val warning = BackupSyntheticLyricsWarning(R.plurals.backup_lyrics_test_only, 2)
        assertEquals(warning, BackupSyntheticLyricsWarning.forSummary(BackupRestoreSummary(0, 0, 0, 0, 0, lyricsSyntheticCount = 2)))
        assertEquals(warning, BackupSyntheticLyricsWarning.forRestore(BackupRestoreResult(0, 0, 0, 0, 0, lyricsSyntheticCount = 2)))
    }

    @Test fun nothingIsSaidWhenNoneWasSkipped() {
        assertNull(BackupSyntheticLyricsWarning.forSummary(BackupRestoreSummary(0, 0, 0, 0, 0, lyricsOverrideCount = 3)))
        assertNull(BackupSyntheticLyricsWarning.forRestore(BackupRestoreResult(0, 0, 0, 0, 0, lyricsOverrideCount = 3)))
    }
}
