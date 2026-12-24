package io.github.rsgarrido.sazanami.recovery

import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryItem
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryState
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsTargetIdentity
import io.github.rsgarrido.sazanami.data.JournaledWriteOperation
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A kept copy is exported with its own audio type, for every container a journaled write can
 * leave one for (artwork writes include WAV, AIFF and Ogg), and with the original's extension.
 */
class KeptCopyExportTypeTest {
    private fun item(path: String) = EmbeddedLyricsRecoveryItem(
        id = "journal",
        targetPath = path,
        identity = EmbeddedLyricsTargetIdentity("", "track", ""),
        state = EmbeddedLyricsRecoveryState.INTERRUPTED,
        createdAtMillis = 0L,
        operation = JournaledWriteOperation.ARTWORK
    )

    @Test fun everyJournaledContainerExportsAsAudio() {
        mapOf(
            "/music/a.mp3" to "audio/mpeg",
            "/music/a.flac" to "audio/flac",
            "/music/a.m4a" to "audio/mp4",
            "/music/a.m4b" to "audio/mp4",
            "/music/a.wav" to "audio/x-wav",
            "/music/a.AIFF" to "audio/x-aiff",
            "/music/a.aif" to "audio/x-aiff",
            "/music/a.aifc" to "audio/x-aiff",
            "/music/a.ogg" to "audio/ogg",
            "/music/a.oga" to "audio/ogg",
            "/music/a.wma" to "application/octet-stream"
        ).forEach { (path, type) -> assertEquals(path, type, item(path).exportMimeType()) }
    }

    @Test fun theExportNameKeepsTheOriginalExtension() {
        assertEquals("a (original).wav", item("/music/a.wav").exportName())
    }
}
