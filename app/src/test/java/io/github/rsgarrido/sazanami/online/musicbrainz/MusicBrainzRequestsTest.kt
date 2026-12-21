package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineHttpRequest
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogRequest
import io.github.rsgarrido.sazanami.online.catalog.WikidataEntityId
import java.net.URI
import java.net.URLDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicBrainzRequestsTest {
    private val feature = OnlineFeature.ARTIST_PICTURES
    private val artist = MusicBrainzId.parse(MusicBrainzFixtures.ARTIST_ID)!!

    private fun valid(result: OnlineCatalogRequest): OnlineHttpRequest {
        assertTrue("Expected a valid request, got $result", result is OnlineCatalogRequest.Valid)
        return (result as OnlineCatalogRequest.Valid).request
    }

    private fun problem(result: OnlineCatalogRequest): OnlineCatalogQueryProblem {
        assertTrue("Expected an invalid request, got $result", result is OnlineCatalogRequest.Invalid)
        return (result as OnlineCatalogRequest.Invalid).problem
    }

    private fun search(text: String, limit: Int = MusicBrainzRequests.DEFAULT_SEARCH_LIMIT) =
        MusicBrainzRequests.searchArtists(feature, MusicBrainzArtistSearchQuery(text, limit))

    private fun sentQuery(request: OnlineHttpRequest): String {
        val raw = URI(request.url).rawQuery
        val value = raw.split('&').first { it.startsWith("query=") }.removePrefix("query=")
        return URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    }

    @Test fun aSearchHasAFixedEndpointAndOnlyDocumentedParameters() {
        val request = valid(search("  Sazanami Test  "))
        assertEquals("https://musicbrainz.org/ws/2/artist?query=Sazanami%20Test&limit=10&fmt=json", request.url)
        assertEquals(feature, request.feature)
        // The artist part of the shared provider's endpoints, so no redirect can leave it.
        assertSame(MusicBrainzProvider.artistEndpoints, request.endpointPolicy)
        assertTrue(request.endpointPolicy.isWithin(MusicBrainzProvider.descriptor.endpointPolicy))
        assertEquals(setOf("application/json"), request.acceptedContentTypes)
        assertEquals(MusicBrainzProvider.MAX_SEARCH_RESPONSE_BYTES, request.maxResponseBytes)
        assertTrue("No extra headers", request.headers.isEmpty())
        MusicBrainzProvider.descriptor.endpointPolicy.validate(request.url)
    }

    @Test fun searchTextIsSearchedAsPlainTermsNeverAsQuerySyntax() {
        assertEquals("AC\\/DC", MusicBrainzRequests.searchTerms("AC/DC"))
        assertEquals("Earth, Wind \\& Fire", MusicBrainzRequests.searchTerms("Earth, Wind & Fire"))
        assertEquals("\\\"Weird\\\" Al", MusicBrainzRequests.searchTerms("\"Weird\" Al"))
        assertEquals("artist\\:x \\|\\| \\*\\?\\~\\^ \\(a\\) \\[b\\] \\{c\\} \\!\\+\\- \\\\", MusicBrainzRequests.searchTerms("artist:x || *?~^ (a) [b] {c} !+- \\"))
        // Operators only exist in uppercase; lowercase words are ordinary terms.
        assertEquals("not and or band", MusicBrainzRequests.searchTerms("NOT AND OR band"))
        assertEquals("Ruins Of Not", MusicBrainzRequests.searchTerms("Ruins Of Not"))
        assertEquals("a b", MusicBrainzRequests.searchTerms("a   b"))
    }

    @Test fun searchValuesCannotAddParametersAndKeepInternationalText() {
        assertEquals("a\\&limit=100", sentQuery(valid(search("a&limit=100"))))
        assertEquals("宇多田ヒカル", sentQuery(valid(search("宇多田ヒカル"))))
        assertEquals("Björk 🎵", sentQuery(valid(search("Björk 🎵"))))
        val url = valid(search("a&limit=100#x")).url
        assertEquals(3, URI(url).rawQuery.split('&').size)
        assertNull(URI(url).rawFragment)
    }

    @Test fun invalidSearchesSendNothing() {
        assertEquals(OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT, problem(search("")))
        assertEquals(OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT, problem(search(" \t ")))
        assertEquals(OnlineCatalogQueryProblem.INVALID_CHARACTERS, problem(search("a\u0000b")))
        assertEquals(OnlineCatalogQueryProblem.INVALID_CHARACTERS, problem(search("a\nb")))
        assertEquals(OnlineCatalogQueryProblem.INVALID_CHARACTERS, problem(search("a\uD800b")))
        assertEquals(OnlineCatalogQueryProblem.TEXT_TOO_LONG, problem(search("x".repeat(MusicBrainzRequests.MAX_SEARCH_TEXT_LENGTH + 1))))
        // The limit counts code points, so text outside the BMP is not penalized.
        valid(search("🎵".repeat(MusicBrainzRequests.MAX_SEARCH_TEXT_LENGTH)))
        assertEquals(OnlineCatalogQueryProblem.INVALID_LIMIT, problem(search("a", limit = 0)))
        assertEquals(OnlineCatalogQueryProblem.INVALID_LIMIT, problem(search("a", limit = MusicBrainzRequests.MAX_SEARCH_LIMIT + 1)))
        valid(search("a", limit = MusicBrainzRequests.MAX_SEARCH_LIMIT))
    }

    @Test fun aLookupNamesOneValidatedArtistWithItsUrlRelationships() {
        val request = valid(MusicBrainzRequests.lookupArtist(feature, artist))
        assertEquals("https://musicbrainz.org/ws/2/artist/${MusicBrainzFixtures.ARTIST_ID}?inc=url-rels&fmt=json", request.url)
        assertEquals(MusicBrainzProvider.MAX_LOOKUP_RESPONSE_BYTES, request.maxResponseBytes)
        MusicBrainzProvider.descriptor.endpointPolicy.validate(request.url)
    }

    @Test fun identifiersAcceptOnlyTheirCanonicalForms() {
        assertEquals(MusicBrainzFixtures.ARTIST_ID, MusicBrainzId.parse(MusicBrainzFixtures.ARTIST_ID.uppercase())!!.value)
        listOf(
            null, "", "0b30a7c9-3d47-4f5a-a6c6-5b5c0c0e7b8", "0b30a7c9-3d47-4f5a-a6c6-5b5c0c0e7b88 ",
            "{0b30a7c9-3d47-4f5a-a6c6-5b5c0c0e7b88}", "0b30a7c93d474f5aa6c65b5c0c0e7b88", "../../release/x",
            "0b30a7c9-3d47-4f5a-a6c6-5b5c0c0e7bzz"
        ).forEach { assertNull("Accepted MBID $it", MusicBrainzId.parse(it)) }
        assertEquals("MusicBrainzId", artist.toString())

        assertEquals("Q42", WikidataEntityId.parse("Q42")!!.value)
        assertEquals("Q123456789012", WikidataEntityId.parse("Q123456789012")!!.value)
        listOf(null, "", "q42", "Q0", "Q042", "P18", "L1", "Q42 ", "Q1234567890123", "Q-1").forEach {
            assertNull("Accepted entity $it", WikidataEntityId.parse(it))
        }
    }

    @Test fun theProviderIsSharedPacedAndIdentified() {
        val descriptor = MusicBrainzProvider.descriptor
        assertEquals("musicbrainz", descriptor.id)
        assertEquals(MusicBrainzProvider.FEATURES, descriptor.features)
        assertTrue(OnlineFeature.ARTIST_PICTURES in descriptor.features)
        assertEquals(setOf("musicbrainz.org"), descriptor.endpointPolicy.allowedHosts)
        assertEquals(1, descriptor.ratePolicy.maxConcurrentRequests)
        assertTrue("At most one request a second", descriptor.ratePolicy.minIntervalMillis >= 1_000L)
        assertTrue(descriptor.requiresIdentifyingUserAgent)
        assertTrue(descriptor.attribution.sourceReferenceRequired)
    }

    @Test fun theDescriptorDescribesOnlyTheCc0CoreDataThatIsRead() {
        val attribution = MusicBrainzProvider.descriptor.attribution
        assertEquals("CC0 1.0", attribution.license)
        assertFalse("CC0 requires no attribution", attribution.attributionRequired)
        // Supplementary data under other terms arrives in search results but is never read.
        val parser = listOf("src/main/java", "app/src/main/java")
            .map { java.io.File(it, "io/github/rsgarrido/sazanami/online/musicbrainz/MusicBrainzResponseParser.kt") }
            .first { it.isFile }
            .readText()
        listOf("\"tags\"", "\"rating\"", "\"annotation\"", "\"genres\"", "\"aliases\"").forEach { field ->
            assertFalse("The parser must not read $field", parser.contains(field))
        }
    }
}
