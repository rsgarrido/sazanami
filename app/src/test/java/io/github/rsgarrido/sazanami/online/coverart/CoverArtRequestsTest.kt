package io.github.rsgarrido.sazanami.online.coverart

import io.github.rsgarrido.sazanami.online.OnlineEndpointPolicy
import io.github.rsgarrido.sazanami.online.OnlineEndpointRejectedException
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineHttpRequest
import io.github.rsgarrido.sazanami.online.OnlineSearchCachePolicy
import io.github.rsgarrido.sazanami.online.OnlineTransmittedData
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.IMAGE
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.IMAGE_ID
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.ITEM
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.OTHER_IMAGE
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.OTHER_RELEASE
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.RELEASE
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.RELEASE_ID
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.STORED_LISTING
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.olderStoredImage
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures.storedImage
import io.github.rsgarrido.sazanami.online.lyrics.LrclibProvider
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzProvider
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CoverArtRequestsTest {
    private val feature = OnlineFeature.ALBUM_ARTWORK
    private val listing = CoverArtRequests.listing(feature, RELEASE_ID)
    private val image = CoverArtRequests.image(feature, RELEASE_ID, IMAGE_ID, CoverArtSize.LARGE)

    private fun assertRejected(message: String, block: () -> Unit) {
        try {
            block()
            fail("Expected rejection: $message")
        } catch (_: OnlineEndpointRejectedException) {
        }
    }

    private fun redirect(request: OnlineHttpRequest, location: String) =
        request.endpointPolicy.resolveRedirect(request.endpointPolicy.validate(request.url), location)

    @Test fun requestsNameExactlyTheDocumentedEndpoints() {
        assertEquals("https://coverartarchive.org/release/$RELEASE", listing.url)
        assertEquals(setOf("application/json"), listing.acceptedContentTypes)
        assertEquals(CoverArtArchiveProvider.MAX_LISTING_RESPONSE_BYTES, listing.maxResponseBytes)

        assertEquals(
            listOf(250, 500, 1200).map { "https://coverartarchive.org/release/$RELEASE/$IMAGE-$it" },
            CoverArtSize.entries.map { CoverArtRequests.image(feature, RELEASE_ID, IMAGE_ID, it).url }
        )
        assertEquals(setOf("image/jpeg"), image.acceptedContentTypes)
        assertEquals(CoverArtArchiveProvider.MAX_IMAGE_BYTES, image.maxResponseBytes)
        listOf(listing, image).forEach { request ->
            assertEquals(feature, request.feature)
            assertTrue("No extra headers", request.headers.isEmpty())
            assertTrue(request.endpointPolicy.isWithin(CoverArtArchiveProvider.descriptor.endpointPolicy))
            request.endpointPolicy.validate(request.url)
        }
    }

    @Test fun requestsAreBuiltOnlyForAlbumArtwork() {
        OnlineFeature.entries.filter { it != feature }.forEach { other ->
            listOf<() -> Unit>(
                { CoverArtRequests.listing(other, RELEASE_ID) },
                { CoverArtRequests.image(other, RELEASE_ID, IMAGE_ID, CoverArtSize.SMALL) }
            ).forEach { build ->
                try {
                    build()
                    fail("Expected a refusal for $other")
                } catch (_: IllegalArgumentException) {
                }
            }
        }
        assertEquals(setOf(feature), CoverArtArchiveProvider.descriptor.features)
    }

    @Test fun imageIdentifiersAreOpaqueDigits() {
        assertNotNull(CoverArtImageId.parse("1"))
        assertNotNull(CoverArtImageId.parse("9".repeat(19)))
        listOf(null, "", "0", "01", "-1", "1 ", "1.0", "1e3", "12a", "1/2", "../1", "front", "١٢", "9".repeat(20)).forEach {
            assertNull("Accepted image id $it", CoverArtImageId.parse(it))
        }
        assertEquals("CoverArtImageId", IMAGE_ID.toString())
    }

    @Test fun redirectsReachOnlyTheFileThatWasAskedFor() {
        assertEquals("archive.org", redirect(listing, STORED_LISTING).host)
        CoverArtSize.entries.forEach { size ->
            val request = CoverArtRequests.image(feature, RELEASE_ID, IMAGE_ID, size)
            listOf(storedImage(size.pixels), olderStoredImage(size.pixels)).forEach { stored ->
                assertEquals(stored, redirect(request, stored).url.toString())
            }
            // Exactly these two files, and nothing else on that host.
            val prefix = "/download/mbid-$RELEASE/mbid-$RELEASE-$IMAGE"
            assertEquals(
                mapOf("archive.org" to setOf("$prefix-${size.pixels}.jpg", "${prefix}_thumb${size.pixels}.jpg")),
                request.endpointPolicy.redirectOnlyPaths
            )
        }
        assertEquals(mapOf("archive.org" to setOf("/download/mbid-$RELEASE/index.json")), listing.endpointPolicy.redirectOnlyPaths)
        // The same destination, written without the scheme or with the default port.
        redirect(listing, STORED_LISTING.removePrefix("https:"))
        redirect(listing, STORED_LISTING.replace("archive.org/", "archive.org:443/"))
    }

    @Test fun redirectsToAnythingElseAreRefused() {
        val otherItem = "https://archive.org/download/mbid-$OTHER_RELEASE"
        val forListing = listOf("$otherItem/index.json", storedImage(), olderStoredImage(), "$ITEM/", ITEM, "$ITEM/mbid-${RELEASE}_meta.xml", "$ITEM/index.json/")
        val forImage = listOf(
            STORED_LISTING,
            storedImage(500),
            storedImage(250),
            storedImage(image = OTHER_IMAGE),
            olderStoredImage(500),
            olderStoredImage(250),
            olderStoredImage(image = OTHER_IMAGE),
            // The unrestricted original, in any format.
            "$ITEM/mbid-$RELEASE-$IMAGE.jpg",
            "$ITEM/mbid-$RELEASE-$IMAGE.png",
            "$ITEM/mbid-$RELEASE-$IMAGE.pdf",
            // Another release's item, file or both, under either name.
            "$otherItem/mbid-$OTHER_RELEASE-$IMAGE-1200.jpg",
            "$otherItem/mbid-$OTHER_RELEASE-${IMAGE}_thumb1200.jpg",
            "$ITEM/mbid-$OTHER_RELEASE-$IMAGE-1200.jpg",
            "$ITEM/mbid-$OTHER_RELEASE-${IMAGE}_thumb1200.jpg",
            "$otherItem/mbid-$RELEASE-$IMAGE-1200.jpg",
            "$otherItem/mbid-$RELEASE-${IMAGE}_thumb1200.jpg",
            // Near misses of the two names.
            "$ITEM/mbid-$RELEASE-$IMAGE-1200",
            "$ITEM/mbid-$RELEASE-$IMAGE-1200.png",
            "$ITEM/mbid-$RELEASE-$IMAGE-1200.jpeg",
            "$ITEM/mbid-$RELEASE-$IMAGE-1200.jpg.exe",
            "$ITEM/mbid-$RELEASE-$IMAGE-12000.jpg",
            "$ITEM/mbid-$RELEASE-$IMAGE-01200.jpg",
            "$ITEM/mbid-$RELEASE-${IMAGE}0-1200.jpg",
            "$ITEM/mbid-$RELEASE-${IMAGE}_1200.jpg",
            "$ITEM/mbid-$RELEASE-$IMAGE-thumb1200.jpg",
            "$ITEM/mbid-$RELEASE-${IMAGE}_thumb1200.png",
            "$ITEM/mbid-$RELEASE-${IMAGE}_thumb-1200.jpg",
            "$ITEM/mbid-$RELEASE-front-1200.jpg",
            "$ITEM/$IMAGE-1200.jpg",
            "$ITEM/other/mbid-$RELEASE-$IMAGE-1200.jpg",
            "https://coverartarchive.org/release/$RELEASE/$IMAGE-500",
            "https://coverartarchive.org/release/$RELEASE/$IMAGE.jpg",
            "https://coverartarchive.org/release/$RELEASE/$OTHER_IMAGE-1200",
            "/release/$OTHER_RELEASE/$IMAGE-1200"
        )
        val forBoth = listOf(
            "https://coverartarchive.org/release/$RELEASE/front",
            "https://coverartarchive.org/release-group/$RELEASE/front-1200",
            "https://archive.org/",
            "https://archive.org/details/mbid-$RELEASE",
            "https://musicbrainz.org/release/$RELEASE",
            "https://example.net/"
        )
        (forListing + forBoth).forEach { assertRejected("listing to $it") { redirect(listing, it) } }
        (forImage + forBoth).forEach { assertRejected("image to $it") { redirect(image, it) } }
    }

    @Test fun lookalikeAndAmbiguousDestinationsAreRefused() {
        listOf(listing to STORED_LISTING, image to storedImage(), image to olderStoredImage()).forEach { (request, stored) ->
            val path = stored.removePrefix("https://archive.org")
            listOf(
                "http://archive.org$path",
                "http://coverartarchive.org${request.url.removePrefix("https://coverartarchive.org")}",
                "ftp://archive.org$path",
                "https://www.archive.org$path",
                "https://archive.org.example.net$path",
                "https://evilarchive.org$path",
                "https://archive.org.$path",
                "https://archive.org@example.net$path",
                "https://user@archive.org$path",
                "https://user:secret@archive.org$path",
                "https://archive.org:8443$path",
                "https://archive.org:80$path",
                // Storage hosts are not documented by the Cover Art Archive: refused until reviewed.
                "https://ia800100.us.archive.org/1/items${path.removePrefix("/download")}",
                "https://ia800100.us.archive.org$path",
                "https://dn790000.ca.archive.org$path",
                "https://archive.org/download/..$path",
                "https://archive.org/download/x/../${path.removePrefix("/download/")}",
                "https://archive.org/download/%2e%2e$path",
                "https://archive.org/$path",
                "https://archive.org${path.replaceFirst("mbid-", "mbid%2D")}",
                "https://archive.org${path.replaceFirst("/mbid-", "%2Fmbid-")}",
                "https://archive.org${path.uppercase()}",
                "$stored?x=1",
                "$stored?",
                "$stored#x",
                "$stored\\x",
                " ",
                ""
            ).forEach { location -> assertRejected(location) { redirect(request, location) } }
        }
    }

    @Test fun theInternetArchiveIsNeverRequestedDirectly() {
        val provider = CoverArtArchiveProvider.descriptor.endpointPolicy
        listOf(STORED_LISTING, storedImage(), olderStoredImage(), "https://archive.org/").forEach { url ->
            listOf(listing.endpointPolicy, image.endpointPolicy, provider).forEach { policy ->
                assertRejected("direct request") { policy.validate(url) }
            }
        }
        // Even a redirect needs a request that names its own destination.
        val from = provider.validate(listing.url)
        listOf(STORED_LISTING, storedImage(), olderStoredImage()).forEach { stored ->
            assertRejected("provider policy") { provider.resolveRedirect(from, stored) }
        }
        assertRejected("provider policy") { provider.resolveRedirect(from, "https://archive.org/download/") }
    }

    @Test fun otherProvidersReachNeitherTheArchiveNorItsStorage() {
        val policies: List<OnlineEndpointPolicy> = listOf(
            LrclibProvider.descriptor.endpointPolicy,
            MusicBrainzProvider.descriptor.endpointPolicy,
            MusicBrainzProvider.releaseEndpoints,
            MusicBrainzProvider.artistEndpoints,
            WikimediaProvider.descriptor.endpointPolicy
        )
        policies.forEach { policy ->
            assertTrue("No provider gained redirect-only hosts", policy.redirectOnlyPaths.isEmpty())
            listOf(listing.url, STORED_LISTING).forEach { url -> assertRejected(url) { policy.validate(url) } }
        }
    }

    @Test fun theProviderIsPacedIdentifiedAndClaimsNoLicense() {
        val descriptor = CoverArtArchiveProvider.descriptor
        assertEquals("cover_art_archive", descriptor.id)
        assertEquals(setOf("coverartarchive.org"), descriptor.endpointPolicy.allowedHosts)
        assertEquals(setOf("archive.org"), descriptor.endpointPolicy.redirectOnlyPaths.keys)
        assertEquals(1, descriptor.ratePolicy.maxConcurrentRequests)
        assertTrue(descriptor.ratePolicy.minIntervalMillis >= 1_000L)
        assertTrue(descriptor.requiresIdentifyingUserAgent)
        assertEquals(OnlineSearchCachePolicy.Disabled, descriptor.cachePolicy)
        assertEquals(
            setOf(OnlineTransmittedData.CATALOG_IDENTIFIERS, OnlineTransmittedData.APP_IDENTITY_AND_IP_ADDRESS),
            descriptor.transmittedData
        )
        assertNull("The archive states no license", descriptor.attribution.license)
        assertTrue(descriptor.attribution.attributionRequired)
        assertTrue(descriptor.attribution.sourceReferenceRequired)
    }
}
