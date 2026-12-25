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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MusicBrainzReleaseRequestsTest {
    private val feature = OnlineFeature.ALBUM_ARTWORK
    private val release = MusicBrainzId.parse(MusicBrainzReleaseFixtures.RELEASE_ID)!!

    private fun build(title: String, artist: String? = null, limit: Int = MusicBrainzRequests.DEFAULT_SEARCH_LIMIT) =
        MusicBrainzRequests.searchReleases(feature, MusicBrainzReleaseSearchQuery(title, artist, limit))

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

    private fun assertRefused(block: () -> Unit) {
        try {
            block()
            fail("Expected a refusal")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test fun aSearchNamesOnlyTheReleaseEndpointAndDocumentedParameters() {
        val request = valid(build("  Synthetic   Tides ", " Test Ensemble "))
        assertEquals(
            "https://musicbrainz.org/ws/2/release?query=release%3A%22Synthetic%20Tides%22%20AND%20" +
                "artist%3A%22Test%20Ensemble%22&limit=10&fmt=json",
            request.url
        )
        assertEquals(feature, request.feature)
        assertSame(MusicBrainzProvider.releaseEndpoints, request.endpointPolicy)
        assertEquals(setOf("application/json"), request.acceptedContentTypes)
        assertEquals(MusicBrainzProvider.MAX_SEARCH_RESPONSE_BYTES, request.maxResponseBytes)
        assertTrue(request.headers.isEmpty())
        request.endpointPolicy.validate(request.url)
    }

    @Test fun aSearchWithoutAnArtistSearchesTheTitleOnly() {
        assertEquals("release:\"Synthetic Tides\"", sentQuery(build("Synthetic Tides")))
        assertEquals("release:\"Synthetic Tides\"", sentQuery(build("Synthetic Tides", "  ")))
    }

    @Test fun userTextStaysInsideItsOwnPhrase() {
        assertEquals(
            "release:\"x\\\" OR artist\\:\\\"y\" AND artist:\"AC\\/DC\"",
            sentQuery(build("x\" OR artist:\"y", "AC/DC"))
        )
        assertEquals("release:\"a \\\\\"", sentQuery(build("a \\")))
        assertEquals(
            "release:\"\\+\\-\\&\\|\\!\\(\\)\\{\\}\\[\\]\\^\\\"\\~\\*\\?\\:\\\\\\/\"",
            sentQuery(build("+-&|!(){}[]^\"~*?:\\/"))
        )
        // Inside a phrase operator words are ordinary words, kept as entered.
        assertEquals("release:\"NOT AND OR\"", sentQuery(build("NOT AND OR")))
        assertEquals("release:\"宇多田 🎵\"", sentQuery(build("宇多田 🎵")))
    }

    @Test fun userTextCannotAddParameters() {
        val url = URI(valid(build("a&limit=100#x", "b&fmt=xml")).url)
        assertEquals(3, url.rawQuery.split('&').size)
        assertNull(url.rawFragment)
    }

    @Test fun invalidSearchesAreRefused() {
        assertEquals(OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT, problem(build("  ", "Known Artist")))
        assertEquals(OnlineCatalogQueryProblem.INVALID_CHARACTERS, problem(build("a\u0000b")))
        assertEquals(OnlineCatalogQueryProblem.INVALID_CHARACTERS, problem(build("a", "b\nc")))
        val tooLong = "x".repeat(MusicBrainzRequests.MAX_SEARCH_TEXT_LENGTH + 1)
        assertEquals(OnlineCatalogQueryProblem.TEXT_TOO_LONG, problem(build(tooLong)))
        assertEquals(OnlineCatalogQueryProblem.TEXT_TOO_LONG, problem(build("a", tooLong)))
        assertEquals(OnlineCatalogQueryProblem.INVALID_LIMIT, problem(build("a", limit = 0)))
        assertEquals(OnlineCatalogQueryProblem.INVALID_LIMIT, problem(build("a", limit = MusicBrainzRequests.MAX_SEARCH_LIMIT + 1)))
        valid(build("a", limit = MusicBrainzRequests.MAX_SEARCH_LIMIT))
    }

    @Test fun placeholdersAreRefusedNotSentAndNotSilentlyDropped() {
        listOf("Unknown Album", " unknown   ALBUM ", "<unknown>", "[unknown]").forEach {
            assertEquals("Title $it", OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT, problem(build(it, "Known Artist")))
        }
        // Dropping the artist here would search more broadly than what was asked.
        listOf("Unknown Artist", "<unknown>", "[unknown]").forEach {
            assertEquals("Artist $it", OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT, problem(build("Known Title", it)))
        }
        // A user may really mean these.
        assertEquals("release:\"Unknown\" AND artist:\"Various Artists\"", sentQuery(build("Unknown", "Various Artists")))
        assertEquals("release:\"Unknown Pleasures of Testing\"", sentQuery(build("Unknown Pleasures of Testing")))
    }

    @Test fun libraryPlaceholdersLeaveTheFieldsEmpty() {
        listOf("Unknown Album", "<unknown>", "unknown", "", null).forEach {
            assertEquals("", MusicBrainzReleaseSearchQuery.fromLibrary(it, null).title)
        }
        listOf("Unknown Artist", "<unknown>", "Unknown", "Various Artists", " ", null).forEach {
            val query = MusicBrainzReleaseSearchQuery.fromLibrary("Synthetic Compilation", it)
            assertNull("Artist $it", query.artist)
            assertEquals("release:\"Synthetic Compilation\"", sentQuery(MusicBrainzRequests.searchReleases(feature, query)))
        }
        val known = MusicBrainzReleaseSearchQuery.fromLibrary(" Synthetic Tides ", " Test Ensemble ", limit = 5)
        assertEquals("Synthetic Tides", known.title)
        assertEquals("Test Ensemble", known.artist)
        assertEquals(5, known.limit)
        assertFalse("No metadata in logs", known.toString().contains("Synthetic") || known.toString().contains("Ensemble"))
    }

    @Test fun aLookupNamesOneReleaseWithoutRecordingsOrArtwork() {
        val request = valid(MusicBrainzRequests.lookupRelease(feature, release))
        assertEquals(
            "https://musicbrainz.org/ws/2/release/${release.value}" +
                "?inc=artist-credits%20labels%20media%20release-groups&fmt=json",
            request.url
        )
        assertEquals(MusicBrainzProvider.MAX_LOOKUP_RESPONSE_BYTES, request.maxResponseBytes)
        request.endpointPolicy.validate(request.url)
    }

    @Test fun eachFeatureGetsOnlyItsOwnRequestsAndEndpoints() {
        val artist = MusicBrainzId.parse(MusicBrainzFixtures.ARTIST_ID)!!
        OnlineFeature.entries.filter { it != OnlineFeature.ALBUM_ARTWORK }.forEach { other ->
            // Finding an album is part of metadata as well, with requests of its own.
            if (other != OnlineFeature.METADATA) {
                assertRefused { MusicBrainzRequests.searchReleases(other, MusicBrainzReleaseSearchQuery("a")) }
            }
            assertRefused { MusicBrainzRequests.lookupRelease(other, release) }
        }
        assertRefused { MusicBrainzRequests.searchArtists(feature, MusicBrainzArtistSearchQuery("a")) }
        assertRefused { MusicBrainzRequests.lookupArtist(feature, artist) }

        val releaseUrl = valid(MusicBrainzRequests.lookupRelease(feature, release)).url
        val artistUrl = valid(MusicBrainzRequests.lookupArtist(OnlineFeature.ARTIST_PICTURES, artist)).url
        listOf(
            MusicBrainzProvider.artistEndpoints to releaseUrl,
            MusicBrainzProvider.releaseEndpoints to artistUrl,
            MusicBrainzProvider.releaseEndpoints to "https://musicbrainz.org/ws/2/release-group/${release.value}",
            MusicBrainzProvider.releaseEndpoints to "https://coverartarchive.org/release/${release.value}"
        ).forEach { (policy, url) ->
            try {
                policy.validate(url)
                fail("Expected rejection")
            } catch (_: OnlineEndpointRejectedException) {
            }
        }
    }

    @Test fun theProviderDeclaresThatAlbumTitlesAreSent() {
        assertTrue(OnlineTransmittedData.ALBUM_TITLE in MusicBrainzProvider.descriptor.transmittedData)
        assertEquals(
            setOf(OnlineFeature.ARTIST_PICTURES, OnlineFeature.ALBUM_ARTWORK, OnlineFeature.METADATA),
            MusicBrainzProvider.descriptor.features
        )
    }
}
