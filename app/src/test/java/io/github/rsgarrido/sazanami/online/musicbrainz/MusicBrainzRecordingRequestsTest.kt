package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.OnlineEndpointRejectedException
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineHttpRequest
import io.github.rsgarrido.sazanami.online.OnlineTransmittedData
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogRequest
import java.net.URI
import java.net.URLDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicBrainzRecordingRequestsTest {
    private val metadata = OnlineFeature.METADATA
    private val recording = MusicBrainzId.parse(MusicBrainzRecordingFixtures.RECORDING_ID)!!
    private val release = MusicBrainzId.parse(MusicBrainzReleaseFixtures.RELEASE_ID)!!

    private fun search(title: String, artist: String = "Artist", album: String? = null, limit: Int = 10, offset: Int = 0) =
        MusicBrainzRequests.searchRecordings(metadata, MusicBrainzRecordingSearchQuery(title, artist, album, limit), offset)

    private fun valid(result: OnlineCatalogRequest): OnlineHttpRequest {
        assertTrue("Expected a valid request, got $result", result is OnlineCatalogRequest.Valid)
        return (result as OnlineCatalogRequest.Valid).request
    }

    private fun problem(result: OnlineCatalogRequest): OnlineCatalogQueryProblem {
        assertTrue("Expected an invalid request, got $result", result is OnlineCatalogRequest.Invalid)
        return (result as OnlineCatalogRequest.Invalid).problem
    }

    private fun sentQuery(result: OnlineCatalogRequest): String {
        val value = URI(valid(result).url).rawQuery.split('&').first { it.startsWith("query=") }.removePrefix("query=")
        return URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    }

    @Test fun aSearchSendsTheReviewedTermsAndNothingElse() {
        val request = valid(search("  Synthetic   Wave ", " Test Ensemble ", " Synthetic Tides "))
        assertEquals(
            "https://musicbrainz.org/ws/2/recording?query=recording%3A%22Synthetic%20Wave%22%20AND%20" +
                "artist%3A%22Test%20Ensemble%22%20AND%20release%3A%22Synthetic%20Tides%22&limit=10&offset=0&fmt=json",
            request.url
        )
        assertEquals(metadata, request.feature)
        assertEquals(MusicBrainzProvider.MAX_RECORDING_SEARCH_RESPONSE_BYTES, request.maxResponseBytes)
        assertTrue(request.headers.isEmpty())
        assertEquals("recording:\"Wave\" AND artist:\"Artist\"", sentQuery(search("Wave", album = "  ")))
    }

    @Test fun userTextStaysInsideItsOwnPhrase() {
        assertEquals(
            "recording:\"x\\\" OR dur\\:\\[1 TO 2\\]\" AND artist:\"AC\\/DC\" AND release:\"NOT \\*\"",
            sentQuery(search("x\" OR dur:[1 TO 2]", "AC/DC", "NOT *"))
        )
        val url = URI(valid(search("a&offset=9#x", "b&fmt=xml")).url)
        assertEquals(4, url.rawQuery.split('&').size)
        assertNull(url.rawFragment)
    }

    @Test fun incompleteOrUnusableSearchesAreRefused() {
        assertEquals(OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT, problem(search(" ")))
        assertEquals(OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT, problem(search("Title", " ")))
        assertEquals(OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT, problem(search("<unknown>")))
        assertEquals(OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT, problem(search("Title", "Unknown Artist")))
        assertEquals("Never silently sent without it", OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT, problem(search("Title", album = "Unknown Album")))
        assertEquals(OnlineCatalogQueryProblem.INVALID_CHARACTERS, problem(search("a\nb")))
        assertEquals(OnlineCatalogQueryProblem.TEXT_TOO_LONG, problem(search("Title", album = "x".repeat(201))))
        assertEquals(OnlineCatalogQueryProblem.INVALID_LIMIT, problem(search("Title", limit = 26)))
        assertEquals(OnlineCatalogQueryProblem.INVALID_LIMIT, problem(search("Title", offset = -1)))
        assertEquals(OnlineCatalogQueryProblem.INVALID_LIMIT, problem(search("Title", offset = MusicBrainzRequests.MAX_PAGE_OFFSET + 1)))
    }

    @Test fun suggestionsComeFromTheFileWithoutPlaceholders() {
        val query = MusicBrainzRecordingSearchQuery.fromEmbedded(" Wave ", listOf(" ", "First", "Second"), "Tides")
        assertEquals(listOf("Wave", "First", "Tides"), listOf(query.title, query.artist, query.album))
        val empty = MusicBrainzRecordingSearchQuery.fromEmbedded("Unknown title", listOf("Unknown Artist"), "<unknown>")
        assertEquals(listOf("", "", null), listOf(empty.title, empty.artist, empty.album))
        assertFalse("No metadata in logs", "Wave" in query.toString())
    }

    @Test fun releasesOfARecordingAreBrowsedByItsIdentifier() {
        val request = valid(MusicBrainzRequests.browseReleases(metadata, recording, offset = 7))
        assertEquals(
            "https://musicbrainz.org/ws/2/release?recording=${recording.value}" +
                "&inc=artist-credits%20labels%20media%20release-groups&limit=25&offset=7&fmt=json",
            request.url
        )
        assertEquals(OnlineCatalogQueryProblem.INVALID_LIMIT, problem(MusicBrainzRequests.browseReleases(metadata, recording, limit = 0)))
    }

    @Test fun aReleaseIsLookedUpWithItsTracks() {
        val request = valid(MusicBrainzRequests.lookupReleaseTracks(metadata, release))
        assertEquals(
            "https://musicbrainz.org/ws/2/release/${release.value}" +
                "?inc=recordings%20artist-credits%20labels%20media%20release-groups&fmt=json",
            request.url
        )
        assertEquals(MusicBrainzProvider.MAX_TRACKS_RESPONSE_BYTES, request.maxResponseBytes)
    }

    @Test fun eachKindOfRequestReachesOnlyItsOwnEndpoint() {
        val requests = listOf(
            valid(search("Title")),
            valid(MusicBrainzRequests.browseReleases(metadata, recording)),
            valid(MusicBrainzRequests.lookupReleaseTracks(metadata, release))
        )
        val artist = "https://musicbrainz.org/ws/2/artist/${recording.value}"
        val lookedUpRecording = "https://musicbrainz.org/ws/2/recording/${recording.value}"
        requests.forEach { request ->
            request.endpointPolicy.validate(request.url)
            assertTrue(request.endpointPolicy.isWithin(MusicBrainzProvider.descriptor.endpointPolicy))
            (requests.map { it.url } - request.url + artist + lookedUpRecording).forEach { other ->
                assertThrows(OnlineEndpointRejectedException::class.java) { request.endpointPolicy.validate(other) }
            }
        }
        assertThrows(OnlineEndpointRejectedException::class.java) { MusicBrainzProvider.artistEndpoints.validate(requests[0].url) }
        assertThrows(OnlineEndpointRejectedException::class.java) { MusicBrainzProvider.releaseEndpoints.validate(requests[0].url) }
    }

    @Test fun onlyMetadataBuildsTheseRequestsAndNoOthers() {
        OnlineFeature.entries.filter { it != metadata }.forEach { other ->
            assertThrows(IllegalArgumentException::class.java) {
                MusicBrainzRequests.searchRecordings(other, MusicBrainzRecordingSearchQuery("a", "b"))
            }
            assertThrows(IllegalArgumentException::class.java) { MusicBrainzRequests.browseReleases(other, recording) }
            assertThrows(IllegalArgumentException::class.java) { MusicBrainzRequests.lookupReleaseTracks(other, release) }
        }
        assertThrows(IllegalArgumentException::class.java) { MusicBrainzRequests.searchArtists(metadata, MusicBrainzArtistSearchQuery("a")) }
        assertThrows(IllegalArgumentException::class.java) { MusicBrainzRequests.lookupArtist(metadata, recording) }
        assertThrows(IllegalArgumentException::class.java) { MusicBrainzRequests.lookupRelease(metadata, release) }
    }

    @Test fun aSearchForAlbumsIsAMetadataRequestOfItsOwn() {
        fun albums(offset: Int?, title: String = "Synthetic Tides") =
            MusicBrainzRequests.searchReleases(metadata, MusicBrainzReleaseSearchQuery(title, "Test Ensemble"), offset)
        val request = valid(albums(offset = 20))
        assertEquals(
            "https://musicbrainz.org/ws/2/release?query=release%3A%22Synthetic%20Tides%22%20AND%20" +
                "artist%3A%22Test%20Ensemble%22&limit=10&offset=20&fmt=json",
            request.url
        )
        assertEquals("Made for, and authorized by, metadata alone", metadata, request.feature)
        request.endpointPolicy.validate(request.url)
        listOf("https://musicbrainz.org/ws/2/release/${release.value}", "https://musicbrainz.org/ws/2/recording").forEach { other ->
            assertThrows(OnlineEndpointRejectedException::class.java) { request.endpointPolicy.validate(other) }
        }
        listOf(-1, MusicBrainzRequests.MAX_PAGE_OFFSET + 1).forEach { offset ->
            assertTrue("$offset", albums(offset) is OnlineCatalogRequest.Invalid)
        }
        assertTrue("A placeholder is not sent", albums(offset = 0, title = "Unknown Album") is OnlineCatalogRequest.Invalid)
    }

    @Test fun theProviderDeclaresTitlesButNoDuration() {
        val sent = MusicBrainzProvider.descriptor.transmittedData
        assertTrue(OnlineTransmittedData.TRACK_TITLE in sent)
        assertFalse("Compared on the device only", OnlineTransmittedData.TRACK_DURATION in sent)
    }
}
