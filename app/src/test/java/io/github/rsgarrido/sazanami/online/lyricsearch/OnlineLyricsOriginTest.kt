package io.github.rsgarrido.sazanami.online.lyricsearch

import io.github.rsgarrido.sazanami.data.local.LyricsOverrideEntity
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFormat
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsProvenance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class OnlineLyricsOriginTest {
    private fun row(originId: String, timing: String = "LINE", originRevision: String = "digest", checksum: String = "digest") =
        LyricsOverrideEntity("id", "{}", "key", byteArrayOf(), "revision", checksum, timing, originId, originRevision, 1L, 1L, "BOUND")

    @Test fun originIdsNameTheProviderAndRecord() {
        assertEquals("lrclib:3141", OnlineLyricsOrigin.originId(OnlineLyricsProvenance("lrclib", "3141", OnlineLyricsFormat.SYNCED)))
        listOf(
            OnlineLyricsProvenance("unknown", "1", OnlineLyricsFormat.PLAIN),
            OnlineLyricsProvenance("lrclib", "", OnlineLyricsFormat.PLAIN),
            OnlineLyricsProvenance("lrclib", "1:2", OnlineLyricsFormat.PLAIN)
        ).forEach { provenance ->
            try {
                OnlineLyricsOrigin.originId(provenance)
                fail("Expected $provenance to be rejected")
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    @Test fun savedOriginsAreRecoveredWithTheirFormat() {
        assertEquals(OnlineLyricsSavedOrigin("lrclib", "3141", OnlineLyricsFormat.SYNCED, unchanged = true), OnlineLyricsOrigin.of(row("lrclib:3141")))
        assertEquals(OnlineLyricsFormat.SYNCED, OnlineLyricsOrigin.of(row("lrclib:3141", timing = "WORD"))!!.format)
        assertEquals(OnlineLyricsFormat.PLAIN, OnlineLyricsOrigin.of(row("lrclib:3141", timing = "PLAIN"))!!.format)
        // Restored from a backup, which keeps the provider only.
        assertEquals(OnlineLyricsSavedOrigin("lrclib", null, OnlineLyricsFormat.SYNCED, unchanged = true), OnlineLyricsOrigin.of(row("lrclib")))
        assertEquals(false, OnlineLyricsOrigin.of(row("lrclib:3141", checksum = "edited"))!!.unchanged)
    }

    @Test fun syntheticResultsAreNeverAttributedToARealProvider() {
        val provenance = OnlineLyricsProvenance(OnlineLyricsOrigin.SYNTHETIC_PROVIDER_ID, "synthetic-1", OnlineLyricsFormat.PLAIN)
        assertEquals("synthetic:synthetic-1", OnlineLyricsOrigin.originId(provenance))
        val saved = OnlineLyricsOrigin.of(row("synthetic:synthetic-1", timing = "PLAIN"))!!
        assertEquals(OnlineLyricsOrigin.SYNTHETIC_PROVIDER_ID, saved.providerId)
        assertNotEquals("lrclib", saved.providerId)
    }

    @Test fun otherOriginsAreNotOnline() {
        listOf("", "local-lyrics:abc", "content://com.example/document/1", "embedded:abc", "content").forEach { origin ->
            assertNull(origin, OnlineLyricsOrigin.of(row(origin)))
        }
        assertNull(OnlineLyricsOrigin.of(row("lrclib:1", timing = "UNKNOWN")))
    }
}
