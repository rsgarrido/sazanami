package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.OnlineContentType
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResponseException
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingFixtures.OTHER_RECORDING_ID
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingFixtures.RECORDING_ID
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingFixtures.disc
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingFixtures.recording
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingFixtures.recordings
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingFixtures.releasePage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingFixtures.releaseWithTracks
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingFixtures.track
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingFixtures.trackId
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures.OTHER_RELEASE_ID
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures.RELEASE_ID
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures.release
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicBrainzRecordingParserTest {
    private val json = OnlineContentType.parse("application/json; charset=utf-8")
    private val chosen = MusicBrainzId.parse(RECORDING_ID)!!

    private fun search(body: String, offset: Int = 0, limit: Int = 10) =
        MusicBrainzRecordingParser.parseSearch(body.toByteArray(), json, offset, limit)

    private fun page(body: String, offset: Int = 0, limit: Int = 25) =
        MusicBrainzRecordingParser.parseReleasePage(body.toByteArray(), json, offset, limit)

    private fun lookup(body: String) =
        MusicBrainzRecordingParser.parseTracks(body.toByteArray(), json, MusicBrainzId.parse(RELEASE_ID)!!)

    private fun tracks(vararg media: String): MusicBrainzReleaseTracks =
        (lookup(releaseWithTracks(*media)) as MusicBrainzReleaseTracksLookup.Matched).tracks

    private fun assertRefused(message: String, block: () -> Any) {
        assertThrows(message, OnlineCatalogResponseException::class.java) { block() }
    }

    // --- Recordings ------------------------------------------------------------------------------

    @Test fun candidatesKeepWhatTellsRecordingsApart() {
        val releases = "[{\"id\":\"$RELEASE_ID\",\"title\":\"Tides Live\",\"date\":\"2002\",\"country\":\"XW\",\"status\":\"Official\"," +
            "\"release-group\":{\"primary-type\":\"Album\",\"secondary-types\":[\"Live\",\"Compilation\"]}},{\"id\":\"broken\"}]"
        val found = search(recordings(recording(releases = releases), count = 31))
        val candidate = found.candidates.single()
        with(candidate.recording) {
            assertEquals(chosen, id)
            assertEquals("Synthetic Wave", title)
            assertEquals("Sazanami feat. Guest", credit?.text)
            assertEquals(listOf("Sazanami", "Guest"), credit?.names)
            assertEquals(213_000L, lengthMillis)
            assertEquals("live, synthetic hall", disambiguation)
            assertNull(isVideo)
            assertEquals("1998-10", firstReleaseDate)
        }
        assertEquals(97, candidate.score)
        val listed = candidate.releases.single()
        assertEquals(listOf("Live", "Compilation"), listed.group?.secondaryTypes)
        assertEquals("2002" to "XW", listed.date to listed.country)
        assertEquals(31 to 1, found.totalCount to found.nextOffset)
        assertFalse("No titles in logs", "$found $candidate ${candidate.recording}".contains("Synthetic"))
    }

    @Test fun missingDetailsStayUnknown() {
        val bare = recording(length = null, credit = null, disambiguation = "\"\"", video = null, first = null, score = null)
        val candidate = search(recordings(bare)).candidates.single()
        with(candidate.recording) { listOf(credit, lengthMillis, disambiguation, isVideo, firstReleaseDate).forEach { assertNull(it) } }
        assertNull(candidate.score)
        assertTrue(candidate.releases.isEmpty())
        assertNull("Zero is no length", search(recordings(recording(length = "0"))).candidates.single().recording.lengthMillis)
        assertNull("Never a partial credit", search(recordings(recording(credit = "[{\"name\":\"A\"},{}]"))).candidates.single().recording.credit)
    }

    @Test fun malformedAndRepeatedRecordsAreLeftOutAndCounted() {
        val found = search(recordings(recording(), recording(), recording(id = "nonsense"), recording(id = OTHER_RECORDING_ID, title = null)))
        assertEquals(1 to 3, found.candidates.size to found.skippedRecords)
        assertNull(found.nextOffset)
        assertRefused("Nothing valid") { search(recordings(recording(id = null))) }
        assertRefused("Not JSON") { search("<html>") }
        assertRefused("No list") { search("{\"count\":0}") }
    }

    @Test fun pagesThatContradictTheRequestOrThemselvesAreRefused() {
        val two = arrayOf(recording(), recording(id = OTHER_RECORDING_ID))
        assertRefused("Another page") { search(recordings(recording(), count = 9, offset = 0), offset = 5) }
        assertRefused("More than asked for") { search(recordings(*two), limit = 1) }
        assertRefused("More than counted") { search(recordings(*two, count = 1)) }
        assertTrue("An empty answer is an answer", search(recordings()).candidates.isEmpty())
    }

    // --- Releases of a recording -------------------------------------------------------------------

    @Test fun aShortPageContinuesAfterWhatArrived() {
        val first = page(releasePage(release(), release(id = "invalid"), count = 5))
        assertEquals("Counted by records received, not by the limit or the valid ones", 2, first.nextOffset)
        assertEquals(1 to 1, first.releases.size to first.skippedRecords)
        val last = page(releasePage(release(), release(id = OTHER_RELEASE_ID), count = 5, offset = 3), offset = 3)
        assertNull(last.nextOffset)
        assertEquals(5, last.totalCount)
        val far = MusicBrainzRequests.MAX_PAGE_OFFSET
        assertNull("Not requested any further", page(releasePage(release(), count = 9_000, offset = far), offset = far).nextOffset)
    }

    @Test fun releasePagesMustSayWhatTheyAre() {
        assertRefused("No offset") { page(releasePage(release(), offset = null)) }
        assertRefused("Another offset") { page(releasePage(release(), count = 9, offset = 2)) }
        assertRefused("No count") { page(releasePage(release(), count = null)) }
        assertRefused("Nothing before the end") { page(releasePage(count = 3)) }
        assertTrue(page(releasePage()).releases.isEmpty())
    }

    @Test fun releasesKeepTheTypesAndFirstDateOfTheirGroup() {
        val group = "{\"id\":\"${MusicBrainzReleaseFixtures.GROUP_ID}\",\"primary-type\":\"Album\"," +
            "\"secondary-types\":[\"Remix\"],\"first-release-date\":\"1998\"}"
        val found = page(releasePage(release(group = group), release(id = OTHER_RELEASE_ID, group = "{\"primary-type\":7}"))).releases
        assertEquals("Album" to listOf("Remix"), found[0].group?.primaryType to found[0].group?.secondaryTypes)
        assertEquals("1998", found[0].group?.firstReleaseDate)
        assertNull("Types that cannot be read are unknown, and the release stays", found[1].group)
    }

    // --- Tracks --------------------------------------------------------------------------------------

    @Test fun tracksKeepTheReleasesOwnPresentation() {
        val found = tracks(disc(tracks = listOf(track(1, OTHER_RECORDING_ID), track(2)))).occurrencesOf(chosen).single()
        with(found.track) {
            assertEquals("A2" to 2, number to position)
            assertEquals("Synthetic Wave (album version)" to "Synthetic Wave", title to recording.title)
            assertEquals("Sazanami feat. Guest", credit?.text)
            assertEquals(214_000L to 213_000L, lengthMillis to recording.lengthMillis)
        }
        assertEquals(1 to 2, found.medium.position to found.medium.trackCount)
        assertTrue(found.medium.listsEveryTrack)
        val bare = tracks(disc(tracks = listOf(track(1, title = null, credit = null, length = null)))).media.single().tracks.single()
        listOf(bare.title, bare.credit, bare.lengthMillis).forEach { assertNull("Not taken from the recording", it) }
    }

    @Test fun everyOccurrenceIsFoundAndNoOtherRecordingIsTakenForIt() {
        val pregap = track(8, position = 0)
        val data = track(9, position = 3)
        val release = tracks(
            disc(1, listOf(track(1), track(2, OTHER_RECORDING_ID)), extra = ",\"pregap\":$pregap,\"data-tracks\":[$data]"),
            disc(2, listOf(track(3, position = 1)))
        )
        assertEquals(
            listOf(
                Triple(1, 0, MusicBrainzTrackKind.PREGAP), Triple(1, 1, MusicBrainzTrackKind.REGULAR),
                Triple(1, 3, MusicBrainzTrackKind.DATA), Triple(2, 1, MusicBrainzTrackKind.REGULAR)
            ),
            release.occurrencesOf(chosen).map { Triple(it.medium.position, it.track.position, it.track.kind) }
        )
        val same = "The same title is not the same recording"
        assertTrue(same, tracks(disc(tracks = listOf(track(1, OTHER_RECORDING_ID)))).occurrencesOf(chosen).isEmpty())
    }

    @Test fun anIncompleteTrackListIsReported() {
        assertFalse(tracks(disc(tracks = listOf(track(1)), count = 12)).media.single().listsEveryTrack)
        assertFalse(tracks(disc(tracks = listOf(track(1)), count = null)).media.single().listsEveryTrack)
    }

    @Test fun anotherReleaseIsReportedWithoutItsTracks() {
        val answer = lookup(releaseWithTracks(disc(), id = OTHER_RELEASE_ID))
        assertEquals(OTHER_RELEASE_ID, (answer as MusicBrainzReleaseTracksLookup.DifferentRelease).reportedId.value)
    }

    @Test fun aReleaseWithAnyUnclearTrackIsRefused() {
        mapOf(
            "a repeated track" to arrayOf(disc(1, listOf(track(1))), disc(2, listOf(track(1)))),
            "a repeated position" to arrayOf(disc(tracks = listOf(track(1), track(2, position = 1)))),
            "a repeated medium" to arrayOf(disc(1, listOf(track(1))), disc(1, listOf(track(2)))),
            "a medium without a position" to arrayOf(disc(position = null)),
            "an invalid track" to arrayOf(disc(tracks = listOf(track(1), track(2, id = "x")))),
            "an invalid recording" to arrayOf(disc(tracks = listOf(track(1), track(2, recording = "x")))),
            "a track without a recording" to arrayOf(disc(tracks = listOf("{\"id\":\"${trackId(1)}\",\"position\":1}")))
        ).forEach { (name, media) -> assertRefused(name) { lookup(releaseWithTracks(*media)) } }
        assertRefused("no media") { lookup(release(media = null)) }
        assertRefused("too many media") {
            lookup(releaseWithTracks(*Array(MusicBrainzRecordingParser.MAX_TRACK_MEDIA + 1) { disc(it + 1, emptyList()) }))
        }
    }
}
