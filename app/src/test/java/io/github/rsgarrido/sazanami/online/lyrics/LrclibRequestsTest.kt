package io.github.rsgarrido.sazanami.online.lyrics

import io.github.rsgarrido.sazanami.online.OnlineEndpointRejectedException
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineHttpRequest
import io.github.rsgarrido.sazanami.online.OnlineSearchCachePolicy
import io.github.rsgarrido.sazanami.online.OnlineTransmittedData
import io.github.rsgarrido.sazanami.online.lyrics.LrclibFixtures.parameters
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LrclibRequestsTest {
    private val documentedLookupParameters = setOf("track_name", "artist_name", "album_name", "duration")
    private val documentedSearchParameters = setOf("q", "track_name", "artist_name", "album_name")

    private fun valid(result: LrclibRequestResult): OnlineHttpRequest {
        assertTrue("Expected a valid request, got $result", result is LrclibRequestResult.Valid)
        return (result as LrclibRequestResult.Valid).request
    }

    private fun problem(result: LrclibRequestResult): LrclibQueryProblem {
        assertTrue("Expected an invalid query, got $result", result is LrclibRequestResult.Invalid)
        return (result as LrclibRequestResult.Invalid).problem
    }

    private fun lookup(
        trackName: String = "Tide",
        artistName: String = "Sazanami Test Ensemble",
        albumName: String? = null,
        durationMillis: Long? = null
    ) = LrclibRequests.lookup(LrclibLookupQuery(trackName, artistName, albumName, durationMillis))

    private fun assertLrclibEndpoint(request: OnlineHttpRequest, path: String) {
        val uri = URI(request.url)
        assertEquals("https", uri.scheme)
        assertEquals("lrclib.net", uri.host)
        assertEquals(-1, uri.port)
        assertNull(uri.rawUserInfo)
        assertNull(uri.rawFragment)
        assertEquals(path, uri.rawPath)
        // The transport's own validation accepts it, with the provider's exact host.
        assertEquals("lrclib.net", request.endpointPolicy.validate(request.url).host)
    }

    // --- Provider configuration --------------------------------------------------------------

    @Test fun descriptorIdentifiesTheProviderAndWhatIsSent() {
        val provider = LrclibProvider.descriptor
        assertEquals("lrclib", provider.id)
        assertEquals("LRCLIB", provider.displayName)
        assertEquals(setOf(OnlineFeature.LYRICS), provider.features)
        assertEquals(
            setOf(
                OnlineTransmittedData.TRACK_TITLE,
                OnlineTransmittedData.ARTIST_NAME,
                OnlineTransmittedData.ALBUM_TITLE,
                OnlineTransmittedData.TRACK_DURATION,
                OnlineTransmittedData.SEARCH_TEXT,
                OnlineTransmittedData.APP_IDENTITY_AND_IP_ADDRESS
            ),
            provider.transmittedData
        )
        assertEquals("LRCLIB", provider.attribution.sourceName)
        assertEquals("https://lrclib.net", provider.attribution.sourceUrl)
        assertNull("No license is asserted while the terms are unconfirmed", provider.attribution.license)
        assertTrue(provider.attribution.attributionRequired)
        assertTrue(provider.attribution.sourceReferenceRequired)
        assertSame("Search results are not cached", OnlineSearchCachePolicy.Disabled, provider.cachePolicy)
    }

    @Test fun ratePolicyIsSequentialPacedAndJittered() {
        val rate = LrclibProvider.descriptor.ratePolicy
        assertEquals(1, rate.maxConcurrentRequests)
        assertTrue(rate.minIntervalMillis >= 1_000L)
        assertEquals(500L, rate.minGapAfterCompletionMillis)
        assertEquals(0.3, rate.cooldownJitterRatio, 0.0)
    }

    @Test fun onlyTheExactHostOverHttpsIsAllowed() {
        val policy = LrclibProvider.descriptor.endpointPolicy
        assertEquals(setOf("lrclib.net"), policy.allowedHosts)
        assertEquals("lrclib.net", policy.validate("https://lrclib.net/api/get?track_name=a&artist_name=b").host)
        listOf(
            "http://lrclib.net/api/get",
            "https://www.lrclib.net/api/get",
            "https://api.lrclib.net/api/get",
            "https://lrclib.net.example.org/api/get",
            "https://lrclib.net:8443/api/get",
            "https://user@lrclib.net/api/get",
            "https://lrclib.net/api/get#fragment",
            "ftp://lrclib.net/api/get"
        ).forEach { url ->
            try {
                policy.validate(url)
                fail("$url must be rejected")
            } catch (_: OnlineEndpointRejectedException) {
                // Expected.
            }
        }
    }

    // --- Lookup ------------------------------------------------------------------------------

    @Test fun lookupUsesTheDocumentedEndpointAndParameters() {
        val request = valid(lookup(albumName = "Shoreline", durationMillis = 215_400L))
        assertLrclibEndpoint(request, "/api/get")
        assertEquals(
            listOf(
                "track_name" to "Tide",
                "artist_name" to "Sazanami Test Ensemble",
                "album_name" to "Shoreline",
                "duration" to "215"
            ),
            parameters(request.url)
        )
        assertEquals("https://lrclib.net/api/get?track_name=Tide&artist_name=Sazanami%20Test%20Ensemble&album_name=Shoreline&duration=215", request.url)
        assertEquals(OnlineFeature.LYRICS, request.feature)
        assertSame(LrclibProvider.descriptor.endpointPolicy, request.endpointPolicy)
        assertEquals(setOf("application/json"), request.acceptedContentTypes)
        assertEquals(LrclibProvider.MAX_LOOKUP_RESPONSE_BYTES, request.maxResponseBytes)
        assertTrue("No credentials, keys or app identifiers are sent", request.headers.isEmpty())
    }

    @Test fun optionalLookupParametersAreOmittedWhenAbsentOrBlank() {
        val request = valid(lookup(albumName = "   ", durationMillis = null))
        assertEquals(listOf("track_name" to "Tide", "artist_name" to "Sazanami Test Ensemble"), parameters(request.url))
    }

    @Test fun requiredLookupParametersMustBePresent() {
        assertEquals(LrclibQueryProblem.MISSING_TRACK_NAME, problem(lookup(trackName = "")))
        assertEquals(LrclibQueryProblem.MISSING_TRACK_NAME, problem(lookup(trackName = " \t ")))
        assertEquals(LrclibQueryProblem.MISSING_ARTIST_NAME, problem(lookup(artistName = "  ")))
    }

    @Test fun durationIsRoundedToWholeSecondsWithinTheDocumentedRange() {
        fun duration(millis: Long) = parameters(valid(lookup(durationMillis = millis)).url).toMap()["duration"]
        assertEquals("1", duration(500L))
        assertEquals("1", duration(1_499L))
        assertEquals("2", duration(1_500L))
        assertEquals("3600", duration(3_600_499L))

        listOf(-1L, 0L, 499L, 3_600_500L, 7_200_000L, Long.MAX_VALUE, Long.MIN_VALUE).forEach { millis ->
            assertEquals("Duration $millis", LrclibQueryProblem.INVALID_DURATION, problem(lookup(durationMillis = millis)))
        }
    }

    @Test fun valuesAreTrimmed() {
        val request = valid(lookup(trackName = "  Tide \n", artistName = "\tEnsemble  "))
        assertEquals(listOf("track_name" to "Tide", "artist_name" to "Ensemble"), parameters(request.url))
    }

    @Test fun internationalCharactersArePreservedAndEncodedAsUtf8() {
        val title = "夜に駆ける 🌊"
        val artist = "Sigur Rós & Beyoncé"
        val album = "Ágætis byrjun / Ünïcödé"
        val request = valid(lookup(trackName = title, artistName = artist, albumName = album))
        assertEquals(
            listOf("track_name" to title, "artist_name" to artist, "album_name" to album),
            parameters(request.url)
        )
        assertTrue("UTF-8 percent-encoding", request.url.contains("track_name=%E5%A4%9C%E3%81%AB"))
        assertTrue("Four-byte characters", request.url.contains("%F0%9F%8C%8A"))
        assertTrue("Only ASCII is sent", request.url.all { it.code < 128 })
        assertLrclibEndpoint(request, "/api/get")
    }

    @Test fun reservedCharactersCannotChangeTheEndpointOrAddParameters() {
        val hostile = listOf(
            "AC/DC",
            "Rock & Roll",
            "a=b",
            "100%",
            "What?",
            "#1 Hit",
            "C++ + more",
            "user@evil.example",
            "../../api/flag",
            "x&duration=1&q=injected",
            "https://evil.example/path?x=1#y",
            "semi;colon,comma'quote\"double",
            "%2F%26 already encoded"
        )
        hostile.forEach { value ->
            val request = valid(lookup(trackName = value, artistName = value, albumName = value))
            assertLrclibEndpoint(request, "/api/get")
            assertEquals(
                "Value: $value",
                listOf("track_name" to value, "artist_name" to value, "album_name" to value),
                parameters(request.url)
            )
            val rawQuery = URI(request.url).rawQuery
            assertFalse("Spaces are %20, never '+'", rawQuery.contains('+'))
            assertEquals("Exactly three parameters", 2, rawQuery.count { it == '&' })
        }
    }

    @Test fun controlCharactersAndBrokenUnicodeAreRejected() {
        listOf("Ti\u0000de", "Ti\nde", "Ti\u001Bde", "Ti\u007Fde", "Ti\u0085de", "Ti\uD800de", "Ti\uDC00de", "Tide\uD83C").forEach { value ->
            assertEquals(LrclibQueryProblem.INVALID_CHARACTERS, problem(lookup(trackName = value)))
        }
        assertEquals(
            "An invalid optional value rejects the query instead of being dropped",
            LrclibQueryProblem.INVALID_CHARACTERS,
            problem(lookup(albumName = "Shore\u0000line"))
        )
    }

    @Test fun overlongValuesAreRejected() {
        val limit = LrclibRequests.MAX_TEXT_LENGTH
        valid(lookup(trackName = "a".repeat(limit)))
        // Counted in code points: 256 emoji are 512 UTF-16 units.
        valid(lookup(trackName = "🌊".repeat(limit)))
        assertEquals(LrclibQueryProblem.TEXT_TOO_LONG, problem(lookup(trackName = "a".repeat(limit + 1))))
        assertEquals(LrclibQueryProblem.TEXT_TOO_LONG, problem(lookup(albumName = "🌊".repeat(limit + 1))))
    }

    // --- Search ------------------------------------------------------------------------------

    @Test fun structuredSearchUsesTheDocumentedEndpointAndParameters() {
        val request = valid(LrclibRequests.search(LrclibSearchQuery.Fields("Tide", "Ensemble", "Shoreline")))
        assertLrclibEndpoint(request, "/api/search")
        assertEquals(
            listOf("track_name" to "Tide", "artist_name" to "Ensemble", "album_name" to "Shoreline"),
            parameters(request.url)
        )
        assertEquals(LrclibProvider.MAX_SEARCH_RESPONSE_BYTES, request.maxResponseBytes)
        assertSame(LrclibProvider.descriptor.endpointPolicy, request.endpointPolicy)

        val titleOnly = valid(LrclibRequests.search(LrclibSearchQuery.Fields("Tide", artistName = " ", albumName = null)))
        assertEquals(listOf("track_name" to "Tide"), parameters(titleOnly.url))
    }

    @Test fun keywordSearchSendsOnlyTheExplicitQuery() {
        val request = valid(LrclibRequests.search(LrclibSearchQuery.Keywords("tide ensemble shoreline")))
        assertLrclibEndpoint(request, "/api/search")
        assertEquals(listOf("q" to "tide ensemble shoreline"), parameters(request.url))
    }

    @Test fun searchNeedsATitleOrSearchText() {
        assertEquals(LrclibQueryProblem.MISSING_TRACK_NAME, problem(LrclibRequests.search(LrclibSearchQuery.Fields("  ", "Ensemble"))))
        assertEquals(LrclibQueryProblem.MISSING_SEARCH_TEXT, problem(LrclibRequests.search(LrclibSearchQuery.Keywords(""))))
        assertEquals(LrclibQueryProblem.INVALID_CHARACTERS, problem(LrclibRequests.search(LrclibSearchQuery.Keywords("a\u0000"))))
        assertEquals(
            LrclibQueryProblem.TEXT_TOO_LONG,
            problem(LrclibRequests.search(LrclibSearchQuery.Fields("Tide", artistName = "a".repeat(LrclibRequests.MAX_TEXT_LENGTH + 1))))
        )
    }

    // --- Privacy -----------------------------------------------------------------------------

    @Test fun requestsCarryOnlyDocumentedParametersAndNoLocalInformation() {
        val requests = listOf(
            valid(lookup(albumName = "Shoreline", durationMillis = 215_000L)),
            valid(LrclibRequests.search(LrclibSearchQuery.Fields("Tide", "Ensemble", "Shoreline"))),
            valid(LrclibRequests.search(LrclibSearchQuery.Keywords("tide")))
        )
        requests.forEach { request ->
            val names = parameters(request.url).map { it.first }.toSet()
            val documented = if (URI(request.url).rawPath == "/api/get") documentedLookupParameters else documentedSearchParameters
            assertTrue("Undocumented parameters in ${URI(request.url).rawPath}: $names", documented.containsAll(names))
            assertTrue(request.headers.isEmpty())
            listOf("content", "file", "storage", "uri", "path", "device", "history").forEach { term ->
                assertFalse(request.url.contains(term, ignoreCase = true))
            }
        }
    }

    @Test fun descriptionsNeverIncludeMetadata() {
        val query = LrclibLookupQuery("Secret Title", "Secret Artist", "Secret Album", 1_000L)
        val request = valid(LrclibRequests.lookup(query))
        listOf(
            query.toString(),
            request.toString(),
            LrclibSearchQuery.Keywords("Secret Title").toString(),
            LrclibSearchQuery.Fields("Secret Title").toString()
        ).forEach { description ->
            assertFalse(description, description.contains("Secret"))
        }
    }
}
