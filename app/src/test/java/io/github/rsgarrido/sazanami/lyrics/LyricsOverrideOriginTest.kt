package io.github.rsgarrido.sazanami.lyrics

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsOrigin
import io.github.rsgarrido.sazanami.ui.lyrics.showsSyntheticLyrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsOverrideOriginTest {
    @Test fun onlyTheSyntheticSourceIsSyntheticBeforeAndAfterABackup() {
        assertEquals(LyricsOverrideOrigin.SYNTHETIC, OnlineLyricsOrigin.SYNTHETIC_PROVIDER_ID)
        // With its record, and as a backup keeps it.
        listOf("synthetic:7", "synthetic").forEach { assertTrue(it, LyricsOverrideOrigin.isSynthetic(it)) }
        listOf("", "lrclib:3141", "lrclib", "embedded:synthetic", "local:synthetic", "synthetics:1", "manual")
            .forEach { assertFalse(it, LyricsOverrideOrigin.isSynthetic(it)) }
    }

    @Test fun theLyricsScreenLabelsSyntheticLyricsOfEitherKindOnly() {
        val song = AlbumArtworkFixtures.song(1, "Music/Album")
        val plain = LyricsDocument.Unsynced(listOf(StaticLyricLine("Made up")))
        val timed = LyricsDocument.Synced(listOf(LyricCue(1_000, LyricCueContent.Text("Made up"))))
        fun sourced(document: LyricsDocument, synthetic: Boolean) =
            SourcedLyrics(document, LyricsSource.LocalOverride("id"), isSynthetic = synthetic)
        fun unsynced(synthetic: Boolean) = LyricsPlaybackUiState.Unsynced(song, plain, sourcedLyrics = sourced(plain, synthetic))
        fun synced(synthetic: Boolean) = LyricsPlaybackUiState.Synced(
            song = song, lyrics = timed, activeGroup = null, autoFollowEnabled = true, sourcedLyrics = sourced(timed, synthetic)
        )
        assertTrue(unsynced(true).showsSyntheticLyrics())
        assertTrue(synced(true).showsSyntheticLyrics())
        assertFalse(unsynced(false).showsSyntheticLyrics())
        assertFalse(synced(false).showsSyntheticLyrics())
        assertFalse(LyricsPlaybackUiState.Unsynced(song, plain).showsSyntheticLyrics())
        assertFalse(LyricsPlaybackUiState.Loading(song).showsSyntheticLyrics())
    }
}
