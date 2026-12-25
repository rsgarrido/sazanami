package io.github.rsgarrido.sazanami.online.metadataplanning

import io.github.rsgarrido.sazanami.online.metadata.OnlineDurationAgreement
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.credit
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.medium
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.recording
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.trackId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.tracks
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistCredit
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrack
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackKind
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackMedium
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which files are suggested for which places, and above all which are not. */
class OnlineTrackMatcherTest {
    private val artist = credit("Artist")

    /** [number] identifies the place, and is its position unless another one is given. Lengths are 10 s apart. */
    private fun place(
        number: Int,
        title: String? = "Song $number",
        position: Int? = number,
        credit: MusicBrainzArtistCredit? = artist,
        lengthMillis: Long? = lengthOf(number),
        printed: String? = position?.toString(),
        recording: Int = number,
        kind: MusicBrainzTrackKind = MusicBrainzTrackKind.REGULAR
    ) = MusicBrainzTrack(
        trackId(number), kind, printed, position, title, credit, lengthMillis,
        // What the release states is not to be filled in from here unnoticed.
        recording(recording, title = title ?: "[unknown]", lengthMillis = lengthMillis)
    )

    private fun lengthOf(number: Int) = 200_000L + number * 10_000L

    private fun file(
        title: String?,
        number: Any? = null,
        lengthMillis: Long? = null,
        disc: Int? = null,
        artist: String? = "Artist"
    ) = OnlineTrackClues(title, listOfNotNull(artist), listOfNotNull(number?.toString()), listOfNotNull(disc?.toString()), lengthMillis)

    /** Just what [place] with [number] has. */
    private fun fileOf(number: Int) = file("Song $number", number, lengthOf(number))

    private fun matcher(vararg media: MusicBrainzTrackMedium) = OnlineTrackMatcher(tracks(*media))
    private fun album(vararg places: MusicBrainzTrack) = matcher(medium(1, *places))

    private val OnlineTrackAssessment.place get() = suggestion?.occurrence?.track?.id

    private fun assertAmbiguous(expected: OnlineTrackAmbiguity, found: OnlineTrackAssessment) {
        assertEquals(OnlineTrackMatchStatus.AMBIGUOUS, found.status)
        assertEquals(setOf(expected), found.ambiguity)
        assertNull(found.suggestion)
    }

    // --- Clear matches ---------------------------------------------------------------------------

    @Test fun aCompleteAlbumIsSuggestedInAnyOrderOfTheFiles() {
        val matcher = album(place(1), place(2), place(3))
        listOf(listOf(1, 2, 3), listOf(3, 1, 2)).forEach { order ->
            val found = matcher.match(order.map(::fileOf))
            assertEquals(order.map(::trackId), found.map { it.place })
            assertTrue(found.all { it.status == OnlineTrackMatchStatus.STRONG && it.ambiguity.isEmpty() })
            assertTrue("Every signal is there to be shown", found.all { it.suggestion?.agreeing == OnlineMatchSignal.entries.toSet() })
        }
    }

    @Test fun missingFilesLeaveTheirPlacesFree() {
        val found = album(place(1), place(2), place(3)).match(listOf(fileOf(3)))
        assertEquals(listOf(trackId(3)), found.map { it.place })
    }

    @Test fun spellingAndGuestsInTheTitleAreNotOtherTracks() {
        val matcher = album(place(1, "Señor Song’s End", credit = credit("Artist", " feat. ", "Guest")))
        val found = matcher.match(listOf(file("SENOR SONG'S END (feat. Guest)", 1, lengthOf(1)))).single()
        assertEquals(trackId(1), found.place)
        assertEquals(OnlineTextAgreement.EQUIVALENT, found.suggestion?.title)
        assertEquals("The title names the guest", OnlineTextAgreement.EQUIVALENT, found.suggestion?.artist)
    }

    @Test fun aFileInAnotherOrderIsSuggestedWithTheDoubtShown() {
        val found = album(place(1), place(2)).match(listOf(file("Song 2", 7, lengthOf(2)))).single()
        assertEquals(trackId(2), found.place)
        assertEquals(setOf(OnlineMatchSignal.PLACE), found.suggestion?.doubtful)
    }

    // --- Not enough ------------------------------------------------------------------------------

    @Test fun noSignalAloneAndNoTwoOfThemAreEnough() {
        val matcher = album(place(1), place(2))
        mapOf(
            "title" to file("Song 1", artist = null),
            "title and artist" to file("Song 1"),
            "title and number" to file("Song 1", 1, artist = null),
            "title and length" to file("Song 1", lengthMillis = lengthOf(1), artist = null),
            "number" to file(null, 1, artist = null),
            "all but the title" to file(null, 1, lengthOf(1))
        ).forEach { (what, file) ->
            val found = matcher.match(listOf(file)).single()
            assertNull(what, found.suggestion)
            assertEquals(what, setOf(OnlineTrackAmbiguity.TOO_LITTLE_EVIDENCE), found.ambiguity)
            assertEquals("Offered all the same: $what", trackId(1), found.candidates.first().occurrence.track.id)
        }
        val length = matcher.match(listOf(file(null, lengthMillis = lengthOf(1), artist = null))).single()
        assertEquals("Many songs are as long", OnlineTrackMatchStatus.UNMATCHED, length.status)
    }

    @Test fun aTitleOfAnotherVersionIsLeftToTheUserWhateverElseAgrees() {
        val matcher = album(place(1, "Song 1"), place(2, "Song 2 (live)"))
        val found = matcher.match(listOf(file("Song 1 (Live)", 1, lengthOf(1)), file("Song 2", 2, lengthOf(2))))
        found.forEach {
            assertAmbiguous(OnlineTrackAmbiguity.TOO_LITTLE_EVIDENCE, it)
            assertEquals(OnlineTextAgreement.PARTIAL, it.candidates.single().title)
        }
    }

    @Test fun twoVersionsOfOneKindAreToldApartByWhatTheirTitlesSayOfThem() {
        listOf(
            "Song (Someone Remix)" to "Song (Another Remix)",
            "Song (Live at the Harbor)" to "Song (Live in the City)",
            "Song (Live)" to "Song (Live at the Harbor)",
            "Song - Live 1999" to "Song (Live 2004)",
            "Song (2009 Remaster)" to "Song (Remastered 2015)",
            "Song (Live 2009) (Remastered)" to "Song (Live) (2009 Remaster)",
            "Song (Take 1)" to "Song (Take 2)",
            "Song (Demo)" to "Song (Demo 2)",
            "Song (Part 1, live)" to "Song (Part 2, live)",
            "Song (Spanish Version)" to "Song (French Version)",
            "Song (Radio Edit)" to "Song (Single Edit)",
            "Song (Extended Mix)" to "Song (Extended Dub)",
            "Song (Clean)" to "Song (Explicit)",
            "Song (Clean Version)" to "Song"
        ).forEach { (one, other) ->
            listOf(one to other, other to one).forEach { (held, stated) ->
                // The number, the artist and the length say the same of every version.
                val found = album(place(1, stated)).match(listOf(file(held, 1, lengthOf(1)))).single()
                assertEquals("$held for $stated", OnlineTextAgreement.PARTIAL, found.candidates.single().title)
                assertAmbiguous(OnlineTrackAmbiguity.TOO_LITTLE_EVIDENCE, found)
            }
        }
    }

    @Test fun theRightOneOfSeveralRemixesIsSuggestedAndNoOther() {
        val matcher = album(
            place(1, "Song (Someone remix)", lengthMillis = 300_000L), place(2, "Song (Another remix)", lengthMillis = 301_000L)
        )
        assertEquals(trackId(2), matcher.match(listOf(file("Song (Another Remix)", lengthMillis = 300_500L))).single().place)
        assertNull("Not on this release", matcher.match(listOf(file("Song (Third Remix)", 1, 300_000L))).single().suggestion)
    }

    @Test fun oneVersionPutInAnotherWayIsTheSameTrack() {
        listOf(
            "Song (2011 Remaster)" to "Song - Remastered 2011",
            "Song (2011 Remastered Version)" to "Song [2011 re-master]",
            "Song - Live at the Harbor" to "Song (live at the harbor)",
            "Canción (En Vivo)" to "Cancion (live)",
            "Song (Acoustic Version)" to "Song (acústico)",
            "Song (Live Acoustic)" to "Song (live) (acoustic)",
            "Song (12\" Mix)" to "Song (12-inch mix)",
            "Song (Someone Remix)" to "Song [SOMEONE Remixed]",
            "Song (Album Version)" to "Song",
            "Song [Explicit]" to "Song",
            "Song (Original Mix)" to "Song"
        ).forEach { (one, other) ->
            listOf(one to other, other to one).forEach { (held, stated) ->
                val found = album(place(1, stated)).match(listOf(file(held, 1, lengthOf(1)))).single()
                assertEquals("$held for $stated", OnlineTextAgreement.EQUIVALENT, found.candidates.single().title)
                assertEquals("$held for $stated", trackId(1), found.place)
            }
        }
    }

    @Test fun titlesNamingDifferentGuestsAreLeftToTheUser() {
        val matcher = album(place(1, "Song (feat. Guest)"))
        fun matched(title: String) = matcher.match(listOf(file(title, 1, lengthOf(1)))).single()
        listOf("Song (feat. Stranger)", "Song (feat. Guest & Stranger)").forEach {
            assertEquals(it, OnlineTextAgreement.PARTIAL, matched(it).candidates.single().title)
            assertAmbiguous(OnlineTrackAmbiguity.TOO_LITTLE_EVIDENCE, matched(it))
        }
        assertEquals("The same one", trackId(1), matched("Song ft. Guest").place)
        assertEquals("Naming none says nothing against it", trackId(1), matched("Song").place)
    }

    @Test fun whatTheReleaseDoesNotStateIsUnknownAndNotAConflict() {
        val matcher = OnlineTrackMatcher(
            tracks(medium(1, MusicBrainzTrack(trackId(1), MusicBrainzTrackKind.REGULAR, null, 1, "Song 1", artist, null, recording(1, lengthMillis = null))))
        )
        val found = matcher.match(listOf(fileOf(1))).single()
        assertEquals("Title, artist and number", trackId(1), found.place)
        assertEquals(OnlineDurationAgreement.UNKNOWN, found.suggestion?.duration?.agreement)
        assertTrue(found.suggestion?.conflicting.orEmpty().isEmpty())
        assertAmbiguous(OnlineTrackAmbiguity.TOO_LITTLE_EVIDENCE, matcher.match(listOf(file("Song 1", lengthMillis = lengthOf(1)))).single())
    }

    // --- Repetition --------------------------------------------------------------------------------

    @Test fun repeatedTitlesAreToldApartOnlyByWhatTheFileSays() {
        val matcher = album(place(1, "Intro", lengthMillis = 60_000L), place(2), place(3, "Intro", lengthMillis = 61_000L))
        assertEquals(trackId(3), matcher.match(listOf(file("Intro", 3, 61_000L))).single().place)
        val unnumbered = matcher.match(listOf(file("Intro", lengthMillis = 60_000L))).single()
        assertAmbiguous(OnlineTrackAmbiguity.SEVERAL_PLACES, unnumbered)
        assertEquals("Both are offered", listOf(1, 3).map(::trackId), unnumbered.candidates.map { it.occurrence.track.id })
    }

    @Test fun everyPlaceOfARepeatedRecordingIsItsOwn() {
        val matcher = matcher(
            medium(1, place(1, "Theme", position = 1, recording = 9, lengthMillis = 90_000L)),
            medium(2, place(2, "Theme", position = 1, recording = 9, lengthMillis = 90_000L))
        )
        val both = matcher.match(listOf(file("Theme", 1, 90_000L, disc = 2), file("Theme", 1, 90_000L, disc = 1)))
        assertEquals(listOf(2, 1).map(::trackId), both.map { it.place })
        assertAmbiguous(OnlineTrackAmbiguity.SEVERAL_PLACES, matcher.match(listOf(file("Theme", 1, 90_000L))).single())
    }

    @Test fun onePlaceIsNeverSuggestedForTwoFiles() {
        val matcher = album(place(1), place(2))
        val copies = matcher.match(listOf(fileOf(1), fileOf(1), fileOf(2)))
        copies.take(2).forEach { assertAmbiguous(OnlineTrackAmbiguity.SEVERAL_FILES, it) }
        assertEquals(trackId(2), copies[2].place)
        // One that says less is no rival of the one that agrees in everything.
        val clear = matcher.match(listOf(fileOf(1), file("Song 1", 8, lengthOf(1))))
        assertEquals(trackId(1), clear[0].place)
        assertNull(clear[1].suggestion)
        assertTrue(OnlineTrackAmbiguity.SEVERAL_FILES in clear[1].ambiguity)
    }

    // --- Conflicts and strangers ---------------------------------------------------------------------

    @Test fun whatContradictsIsNotSuggestedAndSaysWhy() {
        val matcher = album(place(1), place(2))
        mapOf(
            file("Song 1", 1, 480_000L) to OnlineMatchSignal.DURATION,
            file("Song 1", 1, lengthOf(1), artist = "Somebody else") to OnlineMatchSignal.ARTIST,
            file("Something else", 1, lengthOf(1)) to OnlineMatchSignal.TITLE
        ).forEach { (file, signal) ->
            val found = matcher.match(listOf(file)).single()
            assertEquals("$signal", OnlineTrackMatchStatus.CONFLICT, found.status)
            assertNull(found.suggestion)
            assertEquals(setOf(signal), found.candidates.single().conflicting)
        }
    }

    @Test fun aStrangerIsNotGivenTheLastPlaceLeft() {
        val found = album(place(1), place(2), place(3)).match(listOf(fileOf(1), fileOf(2), file("Bonus song", 9, 95_000L)))
        assertEquals(listOf(trackId(1), trackId(2), null), found.map { it.place })
        assertEquals(OnlineTrackMatchStatus.UNMATCHED, found[2].status)
        assertTrue(found[2].candidates.isEmpty())
    }

    @Test fun dataTracksAndVideosAreNotSuggested() {
        val found = album(place(1), place(2, position = null, kind = MusicBrainzTrackKind.DATA)).match(listOf(fileOf(2))).single()
        assertAmbiguous(OnlineTrackAmbiguity.TOO_LITTLE_EVIDENCE, found)
        assertTrue(found.candidates.single().mayNotBeAudio)
    }

    // --- Artists -----------------------------------------------------------------------------------------

    @Test fun compilationsAreMatchedByTheArtistOfEachTrack() {
        val matcher = album(
            place(1, "Same title", credit = credit("One"), lengthMillis = 200_000L),
            place(2, "Same title", credit = credit("Two"), lengthMillis = 201_000L)
        )
        val found = matcher.match(listOf("Two", "One").map { file("Same title", lengthMillis = 200_500L, artist = it) })
        assertEquals(listOf(2, 1).map(::trackId), found.map { it.place })
        val various = matcher.match(listOf(file("Same title", 1, 200_000L, artist = "Various Artists"))).single()
        assertEquals("Says nothing of the track", OnlineTextAgreement.UNKNOWN, various.suggestion?.artist)
        assertEquals(trackId(1), various.place)
    }

    // --- Numbers -------------------------------------------------------------------------------------------

    @Test fun numbersOfSeveralDiscsAreComparedAsTheyAreMeant() {
        val matcher = matcher(medium(1, place(1), place(2)), medium(2, place(3, position = 1), place(4, position = 2)))
        fun agreement(number: Any?, disc: Int?) = matcher.evidence(file("Song 3", number, disc = disc), trackId(3))?.place
        assertEquals(OnlinePlaceAgreement.SAME, agreement(1, 2))
        assertEquals(OnlinePlaceAgreement.SAME, agreement("1/2", 2))
        assertEquals("Which disc is not said", OnlinePlaceAgreement.NUMBER_ONLY, agreement(1, null))
        assertEquals("Counted on from the first disc", OnlinePlaceAgreement.COUNTED_THROUGH, agreement(3, null))
        assertEquals(OnlinePlaceAgreement.DIFFERENT, agreement(1, 1))
        assertEquals(OnlinePlaceAgreement.UNKNOWN, agreement(null, 2))
        val incomplete = matcher(medium(1, place(1), complete = false), medium(2, place(3, position = 1)))
        assertEquals("Where the second disc starts is not known", OnlinePlaceAgreement.DIFFERENT, incomplete.evidence(file("Song 3", 2), trackId(3))?.place)
        val vinyl = album(place(1, printed = "A1"), place(2, printed = "A2"))
        assertEquals(OnlinePlaceAgreement.SAME, vinyl.evidence(file("Song 2", "a2"), trackId(2))?.place)
        assertEquals(OnlinePlaceAgreement.DIFFERENT, vinyl.evidence(file("Song 2", "a2"), trackId(1))?.place)
    }

    // --- Choosing and bounds ----------------------------------------------------------------------------------

    @Test fun anyPlaceCanBeComparedForAChoiceButOnlyOfThisRelease() {
        val matcher = album(place(1), place(2))
        val evidence = matcher.evidence(fileOf(1), trackId(2))
        assertEquals(setOf(OnlineMatchSignal.TITLE, OnlineMatchSignal.DURATION), evidence?.conflicting)
        assertNull(matcher.evidence(fileOf(1), trackId(3)))
        assertEquals(listOf(1, 2).map(::trackId), matcher.occurrences.map { it.track.id })
        assertFalse("No titles in logs", "$evidence ${matcher.match(listOf(fileOf(1)))}".contains("Song"))
    }

    @Test fun manyCandidatesAreCountedAndNotAllListed() {
        val matcher = album(*(1..14).map { place(it, "Interlude", lengthMillis = 60_000L) }.toTypedArray())
        val found = matcher.match(listOf(file("Interlude", lengthMillis = 60_000L))).single()
        assertEquals(OnlineTrackAssessment.MAX_LISTED_CANDIDATES to 4, found.candidates.size to found.unlistedCandidates)
        assertAmbiguous(OnlineTrackAmbiguity.SEVERAL_PLACES, found)
    }

    @Test fun aLargeReleaseIsMatchedInFull() {
        val media = (0 until 5).map { disc ->
            medium(disc + 1, *(1..99).map { place(disc * 99 + it, position = it, lengthMillis = 180_000L) }.toTypedArray())
        }
        val files = (0 until 5).flatMap { disc -> (1..99).map { file("Song ${disc * 99 + it}", it, 180_000L, disc = disc + 1) } }
        val found = matcher(*media.toTypedArray()).match(files)
        assertEquals((1..495).map(::trackId), found.map { it.place })
        assertNotNull(found.last().suggestion)
    }
}
