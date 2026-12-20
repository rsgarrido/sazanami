package io.github.rsgarrido.sazanami.online.lyrics

import android.net.Uri
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.OnlineContentType
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsDurationAgreement.DISCREPANT
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsDurationAgreement.PLAUSIBLE
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsDurationAgreement.STRONG
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsDurationAgreement.UNKNOWN
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchLevel.INSUFFICIENT_INFORMATION
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchLevel.LIKELY
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchLevel.POSSIBLE
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchLevel.UNLIKELY
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchNote.ALBUM_DIFFERS
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchNote.ALBUM_EDITION_DIFFERS
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchNote.ALBUM_UNKNOWN
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchNote.ARTIST_CREDITS_DIFFER
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchNote.ARTIST_DIFFERS
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchNote.ARTIST_UNKNOWN
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchNote.DURATION_APPROXIMATE
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchNote.DURATION_DIFFERS
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchNote.DURATION_UNKNOWN
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchNote.INSTRUMENTAL
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchNote.LYRICS_UNAVAILABLE
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchNote.RECORDING_VERSION_DIFFERS
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchNote.REMASTER_DIFFERS
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchNote.TITLE_DETAILS_DIFFER
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchNote.TITLE_DIFFERS
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchNote.TITLE_UNKNOWN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

/** Synthetic metadata only; nothing here comes from a provider. */
class OnlineLyricsMatcherTest {
    private val track = OnlineLyricsTrack(
        title = "Harbor Lights",
        artist = "Sazanami Test Ensemble",
        album = "Shoreline",
        durationMillis = 215_000L
    )

    private val lyrics = OnlineLyricsContent.Available("Plain", "[00:01.00]Synced")

    private fun candidate(
        recordId: String = "1",
        title: String = "Harbor Lights",
        artist: String = "Sazanami Test Ensemble",
        album: String? = "Shoreline",
        durationMillis: Long? = 215_000L,
        content: OnlineLyricsContent = lyrics,
        providerId: String = LrclibProvider.ID
    ) = OnlineLyricsCandidate(providerId, recordId, title, artist, album, durationMillis, content)

    private fun assess(candidate: OnlineLyricsCandidate, local: OnlineLyricsTrack = track) =
        OnlineLyricsMatcher.assess(local, candidate)

    private fun rankedIds(candidates: List<OnlineLyricsCandidate>, local: OnlineLyricsTrack = track) =
        OnlineLyricsMatcher.rank(local, candidates).assessments.map { it.candidate.recordId }

    // --- Agreement and normalization -----------------------------------------------------------

    @Test fun fullAgreementIsLikelyWithNothingToExplain() {
        val result = assess(candidate())
        assertEquals(LIKELY, result.level)
        assertEquals(OnlineLyricsFieldMatch.SAME, result.title)
        assertEquals(OnlineLyricsFieldMatch.SAME, result.artist)
        assertEquals(OnlineLyricsFieldMatch.SAME, result.album)
        assertEquals(OnlineLyricsVersionMatch.SAME, result.version.match)
        assertEquals(STRONG, result.duration.agreement)
        assertEquals(emptyList<OnlineLyricsMatchNote>(), result.notes)
    }

    @Test fun caseWhitespaceAndPunctuationDifferencesStillAgree() {
        val result = assess(candidate(title = "harbor  LIGHTS!", artist = "SAZANAMI TEST ENSEMBLE "))
        assertEquals(OnlineLyricsFieldMatch.EQUIVALENT, result.title)
        assertEquals(OnlineLyricsFieldMatch.SAME, result.artist)
        assertEquals(LIKELY, result.level)
    }

    @Test fun diacriticsAndUnicodeCompositionAgree() {
        val local = OnlineLyricsTrack("Cafe\u0301 Nocturne", "Ensemble Bel\u00e9n", null, 215_000L)
        val composed = assess(candidate(title = "Caf\u00e9 Nocturne", artist = "Ensemble Bel\u00e9n"), local)
        assertEquals(OnlineLyricsFieldMatch.SAME, composed.title)
        val folded = assess(candidate(title = "Cafe Nocturne", artist = "Ensemble Belen"), local)
        assertEquals(OnlineLyricsFieldMatch.EQUIVALENT, folded.title)
        assertEquals(OnlineLyricsFieldMatch.EQUIVALENT, folded.artist)
        assertEquals(LIKELY, folded.level)
    }

    @Test fun nonLatinMetadataMatchesOnlyItself() {
        val local = OnlineLyricsTrack("\u3055\u3056\u306a\u307f", "\u6ce2\u306e\u697d\u56e3", null, 215_000L)
        assertEquals(LIKELY, assess(candidate(title = "\u3055\u3056\u306a\u307f", artist = "\u6ce2\u306e\u697d\u56e3"), local).level)

        val voicingDiffers = assess(candidate(title = "\u3055\u3055\u306a\u307f", artist = "\u6ce2\u306e\u697d\u56e3"), local)
        assertEquals(OnlineLyricsFieldMatch.DIFFERENT, voicingDiffers.title)

        // A romanized name is not assumed to be the same artist.
        val romanized = assess(candidate(title = "\u3055\u3056\u306a\u307f", artist = "Nami no Gakudan"), local)
        assertEquals(OnlineLyricsFieldMatch.DIFFERENT, romanized.artist)
        assertEquals(UNLIKELY, romanized.level)
        assertTrue(ARTIST_DIFFERS in romanized.notes)
    }

    @Test fun featuringNotationAgreesWhereverTheCreditAppears() {
        val local = OnlineLyricsTrack("Harbor Lights (feat. Guest Singer)", "Sazanami Test Ensemble", "Shoreline", 215_000L)
        val inArtist = assess(candidate(artist = "Sazanami Test Ensemble feat. Guest Singer"), local)
        assertEquals(OnlineLyricsFieldMatch.SAME, inArtist.title)
        assertEquals(OnlineLyricsFieldMatch.EQUIVALENT, inArtist.artist)
        assertEquals(LIKELY, inArtist.level)

        val ftVersusFeaturing = assess(
            candidate(artist = "Sazanami Test Ensemble featuring Guest Singer"),
            OnlineLyricsTrack("Harbor Lights", "Sazanami Test Ensemble ft. Guest Singer", "Shoreline", 215_000L)
        )
        assertEquals(OnlineLyricsFieldMatch.EQUIVALENT, ftVersusFeaturing.artist)
    }

    @Test fun overlappingButDifferentCreditsArePartial() {
        val result = assess(candidate(artist = "Sazanami Test Ensemble & Other Band"))
        assertEquals(OnlineLyricsFieldMatch.PARTIAL, result.artist)
        assertEquals(POSSIBLE, result.level)
        assertTrue(ARTIST_CREDITS_DIFFER in result.notes)
    }

    @Test fun parentheticalTitleTextIsPartialNotEqual() {
        val local = track.copy(title = "Satisfaction")
        val result = assess(candidate(title = "(I Can\u2019t Get No) Satisfaction"), local)
        assertEquals(OnlineLyricsFieldMatch.PARTIAL, result.title)
        assertEquals(POSSIBLE, result.level)
        assertTrue(TITLE_DETAILS_DIFFER in result.notes)
    }

    @Test fun meaningfulPunctuationIsNotDiscarded() {
        val result = assess(candidate(title = "!"), track.copy(title = "?"))
        assertEquals(OnlineLyricsFieldMatch.DIFFERENT, result.title)
        assertEquals(UNLIKELY, result.level)
        assertEquals(OnlineLyricsFieldMatch.DIFFERENT, assess(candidate(title = "#1 Harbor"), track.copy(title = "1 Harbor")).title)
    }

    // --- Missing metadata ----------------------------------------------------------------------

    @Test fun unknownArtistIsUncertaintyNotAgreement() {
        val result = assess(candidate(), track.copy(artist = "<unknown>"))
        assertEquals(OnlineLyricsFieldMatch.UNKNOWN, result.artist)
        assertEquals(POSSIBLE, result.level)
        assertTrue(ARTIST_UNKNOWN in result.notes)
    }

    @Test fun missingAlbumIsReportedAndDoesNotCountAsAgreement() {
        val result = assess(candidate(album = null))
        assertEquals(OnlineLyricsFieldMatch.UNKNOWN, result.album)
        assertTrue(ALBUM_UNKNOWN in result.notes)
        val ids = rankedIds(listOf(candidate("1", album = null), candidate("2")))
        assertEquals(listOf("2", "1"), ids)
    }

    @Test fun tooLittleInformationIsInsufficientRatherThanAMismatch() {
        val noArtistOrDuration = assess(candidate(durationMillis = null), track.copy(artist = "", durationMillis = null))
        assertEquals(INSUFFICIENT_INFORMATION, noArtistOrDuration.level)
        assertTrue(noArtistOrDuration.notes.containsAll(listOf(ARTIST_UNKNOWN, DURATION_UNKNOWN)))

        val noTitle = assess(candidate(), track.copy(title = "  "))
        assertEquals(INSUFFICIENT_INFORMATION, noTitle.level)
        assertTrue(TITLE_UNKNOWN in noTitle.notes)
        // Without a local title, no version can be compared either.
        assertEquals(OnlineLyricsVersionMatch.SAME, assess(candidate(title = "Harbor Lights (Live)"), track.copy(title = null)).version.match)
    }

    @Test fun aKnownContradictionOutweighsMissingInformation() {
        val result = assess(candidate(artist = "Someone Else", durationMillis = null), track.copy(durationMillis = null))
        assertEquals(UNLIKELY, result.level)
    }

    // --- Recording distinctions ----------------------------------------------------------------

    @Test fun differentRecordingVersionsAreUnlikelyDespiteCloseDuration() {
        listOf(
            "Harbor Lights (Live)",
            "Harbor Lights (Acoustic)",
            "Harbor Lights (Remix)",
            "Harbor Lights - Radio Edit",
            "Harbor Lights (Instrumental)",
            "Harbor Lights (Extended Version)",
            "Harbor Lights (Demo)",
            "Harbor Lights (Alternate Take)"
        ).forEach { title ->
            val result = assess(candidate(title = title))
            assertEquals(title, OnlineLyricsFieldMatch.SAME, result.title)
            assertEquals(title, STRONG, result.duration.agreement)
            assertEquals(title, OnlineLyricsVersionMatch.DIFFERENT, result.version.match)
            assertEquals(title, UNLIKELY, result.level)
            assertTrue(title, RECORDING_VERSION_DIFFERS in result.notes)
        }
    }

    @Test fun theSameVersionOnBothSidesAgrees() {
        val local = track.copy(title = "Harbor Lights (Live)")
        assertEquals(LIKELY, assess(candidate(title = "Harbor Lights - Live"), local).level)
        assertEquals(UNLIKELY, assess(candidate(title = "Harbor Lights"), local).level)
    }

    @Test fun titlesContainingVersionWordsAreNotVersions() {
        val local = track.copy(title = "Live Forever")
        assertEquals(LIKELY, assess(candidate(title = "Live Forever"), local).level)
        assertEquals(UNLIKELY, assess(candidate(title = "Live Forever (Live)"), local).level)
    }

    @Test fun aRemasterIsAWeakerDistinctionThatStillRanksLower() {
        val remaster = assess(candidate(title = "Harbor Lights - 2011 Remaster"))
        assertEquals(OnlineLyricsVersionMatch.REMASTER_ONLY, remaster.version.match)
        assertEquals(LIKELY, remaster.level)
        assertTrue(REMASTER_DIFFERS in remaster.notes)
        assertEquals(listOf("2", "1"), rankedIds(listOf(candidate("1", title = "Harbor Lights (Remastered)"), candidate("2"))))
        // Remastered and live is still a different recording.
        assertEquals(UNLIKELY, assess(candidate(title = "Harbor Lights (Remastered) [Live]")).level)
    }

    @Test fun alternateAlbumReleasesStayLikelyButRankBelowTheSameAlbum() {
        val deluxe = assess(candidate(album = "Shoreline (Deluxe Edition)"))
        assertEquals(OnlineLyricsFieldMatch.PARTIAL, deluxe.album)
        assertEquals(LIKELY, deluxe.level)
        assertTrue(ALBUM_EDITION_DIFFERS in deluxe.notes)

        val compilation = assess(candidate(album = "Greatest Waves"))
        assertEquals(OnlineLyricsFieldMatch.DIFFERENT, compilation.album)
        assertEquals(LIKELY, compilation.level)
        assertTrue(ALBUM_DIFFERS in compilation.notes)

        assertEquals(
            listOf("3", "2", "1"),
            rankedIds(listOf(candidate("1", album = "Greatest Waves"), candidate("2", album = "Shoreline (Deluxe Edition)"), candidate("3")))
        )
    }

    @Test fun similarAlbumNamesAreNeitherIdentityNorEquality() {
        assertEquals(OnlineLyricsFieldMatch.DIFFERENT, assess(candidate(album = "Shoreline II")).album)
        // A matching album never rescues a different artist or title.
        assertEquals(UNLIKELY, assess(candidate(artist = "Other Ensemble")).level)
        assertEquals(UNLIKELY, assess(candidate(title = "Low Tide")).level)
    }

    // --- Duration ------------------------------------------------------------------------------

    private fun durationAgreement(local: Long?, remote: Long?) =
        OnlineLyricsMatcher.compareDurations(local, remote).agreement

    @Test fun durationBoundariesAroundTwoAndFiveSeconds() {
        assertEquals(STRONG, durationAgreement(200_000L, 200_000L))
        assertEquals(STRONG, durationAgreement(200_000L, 202_000L))
        assertEquals(STRONG, durationAgreement(200_000L, 202_499L))
        assertEquals(PLAUSIBLE, durationAgreement(200_000L, 202_500L))
        assertEquals(PLAUSIBLE, durationAgreement(200_000L, 205_000L))
        assertEquals(PLAUSIBLE, durationAgreement(200_000L, 205_499L))
        assertEquals(DISCREPANT, durationAgreement(200_000L, 205_500L))
        assertEquals(STRONG, durationAgreement(200_000L, 197_500L))
        assertEquals(PLAUSIBLE, durationAgreement(200_000L, 195_000L))
        assertEquals(DISCREPANT, durationAgreement(200_000L, 194_499L))
    }

    @Test fun durationDifferencesAreExposedForDisplay() {
        val comparison = OnlineLyricsMatcher.compareDurations(199_600L, 202_400L)
        // Whole seconds on both sides: 200 s and 202 s, although the raw gap is 2.8 s.
        assertEquals(STRONG, comparison.agreement)
        assertEquals(2L, comparison.differenceSeconds)
        assertEquals(2_800L, comparison.differenceMillis)
        assertEquals(199_600L, comparison.localMillis)
        assertEquals(202_400L, comparison.candidateMillis)
        assertEquals(-7L, OnlineLyricsMatcher.compareDurations(200_000L, 193_000L).differenceSeconds)
    }

    @Test fun providerSecondsAreConvertedAndRoundedLikeLocalMilliseconds() {
        val json = OnlineContentType.parse("application/json")
        val parsed = LrclibResponseParser.parseLookup(
            LrclibFixtures.record(trackName = "Harbor Lights", artistName = "Sazanami Test Ensemble", duration = 217.4)
                .toString().toByteArray(Charsets.UTF_8),
            json
        )
        assertEquals(217_400L, parsed.durationMillis)
        val comparison = assess(parsed).duration
        assertEquals(STRONG, comparison.agreement)
        assertEquals(2L, comparison.differenceSeconds)
    }

    @Test fun unusableDurationsAreUnknown() {
        listOf(null, 0L, -1L, -215_000L, Long.MIN_VALUE, Long.MAX_VALUE, 25L * 60L * 60L * 1000L).forEach { invalid ->
            val local = OnlineLyricsMatcher.compareDurations(invalid, 215_000L)
            assertEquals("$invalid", UNKNOWN, local.agreement)
            assertNull(local.localMillis)
            assertNull(local.differenceSeconds)
            assertNull(local.differenceMillis)
            assertEquals("$invalid", UNKNOWN, OnlineLyricsMatcher.compareDurations(215_000L, invalid).agreement)
        }
        val result = assess(candidate(durationMillis = null))
        assertEquals(POSSIBLE, result.level)
        assertTrue(DURATION_UNKNOWN in result.notes)
    }

    @Test fun closeDurationNeverCompensatesForADifferentTitleOrArtist() {
        assertEquals(UNLIKELY, assess(candidate(title = "Different Song")).level)
        assertEquals(UNLIKELY, assess(candidate(artist = "Different Artist")).level)
    }

    @Test fun durationDiscrepanciesLowerConfidenceButStayListed() {
        val approximate = assess(candidate(durationMillis = 219_000L))
        assertEquals(POSSIBLE, approximate.level)
        assertTrue(DURATION_APPROXIMATE in approximate.notes)

        val discrepant = assess(candidate(durationMillis = 240_000L))
        assertEquals(POSSIBLE, discrepant.level)
        assertTrue(DURATION_DIFFERS in discrepant.notes)

        val ranking = OnlineLyricsMatcher.rank(
            track,
            listOf(candidate("1", durationMillis = 240_000L), candidate("2", durationMillis = 219_000L), candidate("3", durationMillis = 300_000L))
        )
        assertEquals(listOf("2", "1", "3"), ranking.assessments.map { it.candidate.recordId })
    }

    // --- Ranking -------------------------------------------------------------------------------

    private val mixed = listOf(
        candidate("40", title = "Harbor Lights (Live)"),
        candidate("12", artist = "<unknown>", durationMillis = null),
        candidate("7", durationMillis = 230_000L),
        candidate("3"),
        candidate("25", album = "Greatest Waves"),
        candidate("8", content = OnlineLyricsContent.Instrumental),
        candidate("9", content = OnlineLyricsContent.Available("Plain only", null))
    )

    @Test fun rankingOrdersByLevelThenByAgreement() {
        val ranking = OnlineLyricsMatcher.rank(track, mixed)
        assertEquals(listOf("3", "9", "8", "25", "7", "12", "40"), ranking.assessments.map { it.candidate.recordId })
        assertEquals(
            listOf(LIKELY, LIKELY, LIKELY, LIKELY, POSSIBLE, INSUFFICIENT_INFORMATION, UNLIKELY),
            ranking.assessments.map { it.level }
        )
    }

    @Test fun rankingDoesNotDependOnInputOrder() {
        val expected = rankedIds(mixed)
        assertEquals(expected, rankedIds(mixed.reversed()))
        assertEquals(expected, rankedIds(mixed.sortedBy { it.recordId }))
        assertEquals(expected, rankedIds(mixed.shuffled(java.util.Random(42))))
    }

    @Test fun tiesBreakByProviderThenNumericallyOrderedRecordIdentity() {
        val ids = rankedIds(listOf(candidate("100"), candidate("9"), candidate("10")))
        assertEquals(listOf("9", "10", "100"), ids)
        val providers = OnlineLyricsMatcher.rank(track, listOf(candidate("1", providerId = "zeta"), candidate("1", providerId = "alpha")))
        assertEquals(listOf("alpha", "zeta"), providers.assessments.map { it.candidate.providerId })
        assertEquals(0, providers.duplicatesRemoved)
    }

    @Test fun repeatedProviderRecordsAreListedOnce() {
        val ranking = OnlineLyricsMatcher.rank(track, listOf(candidate("5"), candidate("6"), candidate("5")))
        assertEquals(listOf("5", "6"), ranking.assessments.map { it.candidate.recordId })
        assertEquals(1, ranking.duplicatesRemoved)

        // The best-ranked copy of a repeated record is the one kept.
        val repeated = OnlineLyricsMatcher.rank(track, listOf(candidate("5", durationMillis = null), candidate("5")))
        assertEquals(STRONG, repeated.assessments.single().duration.agreement)
    }

    @Test fun distinctRecordsWithIdenticalMetadataAreNotMerged() {
        val ranking = OnlineLyricsMatcher.rank(track, listOf(candidate("1"), candidate("2"), candidate("3")))
        assertEquals(3, ranking.assessments.size)
        assertEquals(0, ranking.duplicatesRemoved)
    }

    @Test fun instrumentalAndUnavailableRecordsAreDescribedAccurately() {
        val instrumental = assess(candidate(content = OnlineLyricsContent.Instrumental))
        assertEquals(OnlineLyricsAvailability.INSTRUMENTAL, instrumental.availability)
        assertEquals(emptySet<OnlineLyricsFormat>(), instrumental.offeredFormats)
        assertTrue(INSTRUMENTAL in instrumental.notes)
        assertFalse(LYRICS_UNAVAILABLE in instrumental.notes)

        val unavailable = assess(candidate(content = OnlineLyricsContent.Unavailable))
        assertEquals(OnlineLyricsAvailability.UNAVAILABLE, unavailable.availability)
        assertTrue(LYRICS_UNAVAILABLE in unavailable.notes)
        assertFalse(INSTRUMENTAL in unavailable.notes)

        assertEquals(setOf(OnlineLyricsFormat.PLAIN, OnlineLyricsFormat.SYNCED), assess(candidate()).offeredFormats)
        assertEquals(
            listOf("1", "2", "3", "4"),
            rankedIds(listOf(
                candidate("4", content = OnlineLyricsContent.Unavailable),
                candidate("3", content = OnlineLyricsContent.Instrumental),
                candidate("2", content = OnlineLyricsContent.Available("Plain", null)),
                candidate("1", content = OnlineLyricsContent.Available(null, "[00:01.00]Synced"))
            ))
        )
    }

    @Test fun nothingIsSelectedAutomatically() {
        val ranking = OnlineLyricsMatcher.rank(track, listOf(candidate()))
        // Even a lone, fully agreeing candidate is only likely, and is returned for the user to choose.
        assertEquals(LIKELY, ranking.assessments.single().level)
        assertEquals(
            setOf("getAssessments", "getDuplicatesRemoved"),
            OnlineLyricsRanking::class.java.declaredMethods.map { it.name }.filter { it.startsWith("get") }.toSet()
        )
        assertTrue(OnlineLyricsMatchLevel.entries.none { it.name.contains("EXACT") || it.name.contains("CERTAIN") })
        assertEquals(emptyList<OnlineLyricsAssessment>(), OnlineLyricsMatcher.rank(track, emptyList()).assessments)
    }

    @Test fun noteOrderFollowsDeclarationOrder() {
        val result = assess(candidate(title = "Other (Live)", artist = "Other", album = null, durationMillis = null))
        assertEquals(listOf(TITLE_DIFFERS, ARTIST_DIFFERS, ALBUM_UNKNOWN, RECORDING_VERSION_DIFFERS, DURATION_UNKNOWN), result.notes)
        assertEquals(result.notes.sorted(), result.notes)
    }

    // --- Local track -----------------------------------------------------------------------------

    @Test fun localTracksUseTagsAndDurationButNeverFileIdentity() {
        val song = Song(
            id = 1L, title = "Harbor Lights", artist = "Sazanami Test Ensemble", album = "Shoreline",
            trackNumber = 1, duration = 215_000L, uri = mock(Uri::class.java),
            filePath = "/storage/emulated/0/Music/private-folder/01 secret.flac",
            folderPath = "/storage/emulated/0/Music/private-folder", albumArtUri = null,
            displayName = "01 secret.flac", relativePath = "Music/private-folder/", volumeName = "external_primary"
        )
        val local = OnlineLyricsTrack.from(song)
        assertEquals("Harbor Lights", local.title)
        assertEquals("Sazanami Test Ensemble", local.artist)
        assertEquals("Shoreline", local.album)
        assertEquals(215_000L, local.durationMillis)
        assertEquals(
            setOf("title", "artist", "album", "durationMillis"),
            OnlineLyricsTrack::class.java.declaredFields.map { it.name }.filterNot { it.startsWith("$") || it == "Companion" }.toSet()
        )
        assertFalse(local.toString().contains("Harbor"))
    }

    private fun OnlineLyricsTrack.copy(
        title: String? = this.title,
        artist: String? = this.artist,
        album: String? = this.album,
        durationMillis: Long? = this.durationMillis
    ) = OnlineLyricsTrack(title, artist, album, durationMillis)
}
