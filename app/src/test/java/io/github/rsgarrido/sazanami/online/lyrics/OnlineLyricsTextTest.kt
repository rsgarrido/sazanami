package io.github.rsgarrido.sazanami.online.lyrics

import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsRecordingVersion.ACOUSTIC
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsRecordingVersion.ALTERNATE
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsRecordingVersion.DEMO
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsRecordingVersion.EDIT
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsRecordingVersion.EXTENDED
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsRecordingVersion.INSTRUMENTAL
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsRecordingVersion.LIVE
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsRecordingVersion.REMASTER
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsRecordingVersion.REMIX
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OnlineLyricsTextTest {
    private fun loose(value: String) = OnlineLyricsText.identity(value)

    // --- Canonical and loose forms -------------------------------------------------------------

    @Test fun canonicalFoldsCaseWhitespaceAndTypography() {
        assertEquals(OnlineLyricsText.canonical("don't stop"), OnlineLyricsText.canonical("  DON\u2019T\u00a0\tStop "))
        assertEquals(OnlineLyricsText.canonical("a - b..."), OnlineLyricsText.canonical("A \u2013 B\u2026"))
        assertEquals(OnlineLyricsText.canonical("caf\u00e9"), OnlineLyricsText.canonical("Cafe\u0301"))
    }

    @Test fun canonicalKeepsDiacriticsAndPunctuation() {
        assertNotEquals(OnlineLyricsText.canonical("Caf\u00e9"), OnlineLyricsText.canonical("Cafe"))
        assertNotEquals(OnlineLyricsText.canonical("Help!"), OnlineLyricsText.canonical("Help"))
    }

    @Test fun looseFoldsLatinDiacriticsAndSeparatingPunctuation() {
        assertEquals(loose("Cafe"), loose("Caf\u00e9"))
        assertEquals(loose("Mr Brightside"), loose("Mr. Brightside"))
        assertEquals(loose("SOS"), loose("S.O.S."))
        assertEquals(loose("Dont Stop"), loose("Don\u2019t Stop!"))
        assertEquals(loose("Song Title"), loose("\uff33\uff4f\uff4e\uff47 Title"))
    }

    @Test fun looseKeepsMeaningfulSymbolsAndPunctuationOnlyText() {
        assertNotEquals(loose("1 Crush"), loose("#1 Crush"))
        assertNotEquals(loose("Me & You"), loose("Me You"))
        assertNull(OnlineLyricsText.loose("?!"))
        assertNotEquals(loose("?"), loose("!"))
    }

    @Test fun nonLatinTextStaysMeaningful() {
        // Kana voicing marks and Indic signs are combining marks, but they change the word.
        assertNotEquals(loose("\u3055\u3056\u306a\u307f"), loose("\u3055\u3055\u306a\u307f"))
        assertNotEquals(loose("\u0928\u092e\u0938\u094d\u0924\u0947"), loose("\u0928\u092e\u0938\u0924\u0947"))
        // Only diacritics on Latin letters are folded.
        assertNotEquals(loose("\u0395\u03bb\u03ad\u03bd\u03b7"), loose("\u0395\u03bb\u03b5\u03bd\u03b7"))
        // No transliteration: different scripts never compare equal.
        assertNotEquals(loose("\u5b87\u591a\u7530\u30d2\u30ab\u30eb"), loose("Hikaru Utada"))
        // Half-width kana compose to the same full-width text.
        assertEquals(loose("\u30ac"), loose("\uff76\uff9e"))
    }

    @Test fun placeholdersAreTreatedAsMissing() {
        assertNull(OnlineLyricsText.meaningfulArtist("<unknown>"))
        assertNull(OnlineLyricsText.meaningfulArtist(" Unknown Artist "))
        assertNull(OnlineLyricsText.meaningfulAlbum(""))
        assertNull(OnlineLyricsText.meaningfulTitle("   "))
        assertEquals("Unknown Pleasures", OnlineLyricsText.meaningfulAlbum("Unknown Pleasures"))
    }

    // --- Titles --------------------------------------------------------------------------------

    private fun versions(title: String) = OnlineLyricsText.parseTitle(title).versions
    private fun base(title: String) = OnlineLyricsText.parseTitle(title).base

    @Test fun recognizedDescriptorsBecomeVersions() {
        assertEquals(setOf(LIVE), versions("Song (Live)"))
        assertEquals(setOf(LIVE), versions("Song [Live at the Harbor 1999]"))
        assertEquals(setOf(ACOUSTIC), versions("Song (Acoustic Version)"))
        assertEquals(setOf(ACOUSTIC), versions("Song (Unplugged)"))
        assertEquals(setOf(INSTRUMENTAL), versions("Song (Instrumental)"))
        assertEquals(setOf(INSTRUMENTAL), versions("Song (Off Vocal)"))
        assertEquals(setOf(REMIX), versions("Song (Club Mix)"))
        assertEquals(setOf(REMIX), versions("Song (Someone Remix)"))
        assertEquals(setOf(EDIT), versions("Song (Radio Edit)"))
        assertEquals(setOf(EXTENDED), versions("Song (Extended Mix)"))
        assertEquals(setOf(DEMO), versions("Song (Demo)"))
        assertEquals(setOf(REMASTER), versions("Song - 2011 Remaster"))
        assertEquals(setOf(REMASTER, LIVE), versions("Song (Remastered 2009) [Live]"))
        assertEquals(setOf(ALTERNATE), versions("Song (Taylor\u2019s Version)"))
        assertEquals(setOf(ALTERNATE), versions("Song (Take 3)"))
        assertEquals(setOf(LIVE), versions("Canci\u00f3n (En Vivo)"))
        assertEquals("song", base("Song (Live)"))
        assertEquals("song", base("Song \u2013 Live"))
    }

    @Test fun versionWordsInTheTitleItselfAreNotDescriptors() {
        assertEquals(emptySet<OnlineLyricsRecordingVersion>(), versions("Live Forever"))
        assertEquals("live forever", base("Live Forever"))
        assertEquals(emptySet<OnlineLyricsRecordingVersion>(), versions("Remix the Tide"))
        assertEquals(emptySet<OnlineLyricsRecordingVersion>(), versions("Song (Love Will Keep Us Alive)"))
        // A title that is only a descriptor is still the title.
        assertEquals("(live)", base("(Live)"))
        assertEquals(emptySet<OnlineLyricsRecordingVersion>(), versions("(Live)"))
    }

    @Test fun ordinaryParentheticalTextStaysInTheTitle() {
        val parsed = OnlineLyricsText.parseTitle("(I Can\u2019t Get No) Satisfaction")
        assertEquals("(i can't get no) satisfaction", parsed.base)
        assertEquals("satisfaction", parsed.core)
        assertEquals("song (part 1)", base("Song (Part 1)"))
        assertEquals("song - part two", base("Song - Part Two"))
        assertEquals("song (from \"the film\")", base("Song (From \u201cThe Film\u201d)"))
        // "with" is as often title text as a credit, so it is never read as featuring.
        assertEquals("song (with you)", base("Song (With You)"))
        assertEquals(emptyList<String>(), OnlineLyricsText.parseTitle("Song (With You)").featured)
    }

    @Test fun neutralDescriptorsAreRemovedWithoutAVersion() {
        listOf("Song (Album Version)", "Song (Original Mix)", "Song [Explicit]", "Song - Bonus Track").forEach {
            assertEquals(it, "song", base(it))
            assertEquals(it, emptySet<OnlineLyricsRecordingVersion>(), versions(it))
        }
    }

    @Test fun recognizedDescriptorsAreKeptAsTheyAreWritten() {
        fun descriptors(title: String) = OnlineLyricsText.parseTitle(title).descriptors.map { it.text to it.versions }
        assertEquals(
            listOf("live at the harbor" to setOf(LIVE), "2011 remaster" to setOf(REMASTER)),
            descriptors("Song (Part 1) (Live at the Harbor) [feat. Guest] - 2011 Remaster")
        )
        val neutral = listOf("clean version" to emptySet<OnlineLyricsRecordingVersion>())
        assertEquals("Neutral ones as well", neutral, descriptors("Song (Clean Version)"))
        assertEquals("The title itself", emptyList<Pair<String, Set<OnlineLyricsRecordingVersion>>>(), descriptors("(Live)"))
    }

    @Test fun featuringCreditsLeaveTheTitle() {
        listOf("Song (feat. Guest)", "Song [ft. Guest]", "Song (Featuring Guest)", "Song feat. Guest").forEach {
            val parsed = OnlineLyricsText.parseTitle(it)
            assertEquals(it, "song", parsed.base)
            assertEquals(it, listOf("guest"), parsed.featured)
        }
    }

    @Test fun unbalancedBracketsAreOrdinaryText() {
        assertEquals("song (live", base("Song (Live"))
        assertEquals(emptySet<OnlineLyricsRecordingVersion>(), versions("Song (Live"))
    }

    // --- Artists and albums --------------------------------------------------------------------

    @Test fun artistCreditsSplitFeaturingAndCollaborations() {
        assertEquals(listOf("artist a", "artist b"), OnlineLyricsText.artistCredits("Artist A feat. Artist B"))
        assertEquals(listOf("artist a", "artist b"), OnlineLyricsText.artistCredits("Artist A (ft. Artist B)"))
        assertEquals(listOf("artist a", "artist b", "artist c"), OnlineLyricsText.artistCredits("Artist A, Artist B & Artist C"))
        assertEquals(listOf("\u6ce2", "\u6f6e"), OnlineLyricsText.artistCredits("\u6ce2\u3001\u6f6e"))
    }

    @Test fun albumCoreDropsEditionText() {
        assertEquals("shoreline", OnlineLyricsText.albumCore("Shoreline (Deluxe Edition)"))
        assertEquals("shoreline", OnlineLyricsText.albumCore("Shoreline - Remastered"))
        assertEquals("shoreline ii", OnlineLyricsText.albumCore("Shoreline II"))
    }
}
