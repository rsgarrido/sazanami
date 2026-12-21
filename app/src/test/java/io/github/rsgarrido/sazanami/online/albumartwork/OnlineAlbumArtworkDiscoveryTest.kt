package io.github.rsgarrido.sazanami.online.albumartwork

import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.completed
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.OTHER_RELEASE
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.RELEASE
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.image
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.imageId
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.indicators
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.listing
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.release
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.coverart.CoverArtArchiveProvider
import io.github.rsgarrido.sazanami.online.coverart.CoverArtDownloadResult
import io.github.rsgarrido.sazanami.online.coverart.CoverArtSize
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtworkIndicators
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseLookup
import io.github.rsgarrido.sazanami.online.onlineClientTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OnlineAlbumArtworkDiscoveryTest {
    @get:Rule val folder = TemporaryFolder()

    private val album = OnlineFeature.ALBUM_ARTWORK
    private val source = FakeOnlineAlbumArtworkSource()

    private fun discoveryTest(block: suspend OnlineClientTestEnvironment.() -> Unit) =
        onlineClientTest(folder.root, record = consented(setOf(album, OnlineFeature.ARTIST_PICTURES))) { env -> env.block() }

    private suspend fun OnlineClientTestEnvironment.discover(): OnlineAlbumArtworkDiscovery =
        completed(start(album) { OnlineAlbumArtworkDiscoverer.discover(source, this, RELEASE) }.await())

    private suspend fun OnlineClientTestEnvironment.found(): OnlineAlbumArtworkDiscovery.Found {
        val result = discover()
        assertTrue("Expected artwork, got $result", result is OnlineAlbumArtworkDiscovery.Found)
        return result as OnlineAlbumArtworkDiscovery.Found
    }

    private suspend fun OnlineClientTestEnvironment.unavailable(): OnlineAlbumArtworkDiscovery.Unavailable {
        val result = discover()
        assertTrue("Expected no artwork, got $result", result is OnlineAlbumArtworkDiscovery.Unavailable)
        return result as OnlineAlbumArtworkDiscovery.Unavailable
    }

    private fun matched(artwork: MusicBrainzArtworkIndicators?) =
        OnlineCatalogResult.Found(MusicBrainzReleaseLookup.Matched(release(artwork = artwork)))

    // --- Release identity ----------------------------------------------------------------------

    @Test fun onlyTheChosenReleaseIsLookedUpAndListedWithoutDownloading() = discoveryTest {
        source.listing = { listing(image(), skipped = 2, truncated = true) }
        val result = found()
        assertEquals(RELEASE, result.release.id)
        assertEquals(listOf(RELEASE), source.lookedUp.toList())
        assertEquals(listOf(RELEASE), source.listed.toList())
        assertEquals(listOf("lookup", "listing"), source.calls.toList())
        assertEquals(2, result.skippedRecords)
        assertTrue(result.truncated)
        assertEquals(0, manager.staging().stagedCount)
    }

    @Test fun anotherReleaseIsNeverUsedInstead() = discoveryTest {
        listOf(
            MusicBrainzReleaseLookup.DifferentRelease(OTHER_RELEASE),
            // A source that wrongly claims a match.
            MusicBrainzReleaseLookup.Matched(release(OTHER_RELEASE))
        ).forEach { answer ->
            source.lookup = { OnlineCatalogResult.Found(answer) }
            val result = unavailable()
            assertEquals(OnlineAlbumArtworkUnavailability.RELEASE_REPLACED, result.reason)
            assertNull("The other release's details are not offered", result.release)
        }
        source.lookup = { OnlineCatalogResult.NotFound }
        assertEquals(OnlineAlbumArtworkUnavailability.RELEASE_NOT_FOUND, unavailable().reason)
        assertTrue("No artwork is looked up", source.listed.isEmpty())
    }

    @Test fun aListingOfAnotherReleaseIsRefused() = discoveryTest {
        listOf(
            listing(image(release = OTHER_RELEASE), release = OTHER_RELEASE),
            listing(image(), image(2, release = OTHER_RELEASE))
        ).forEach { answer ->
            source.listing = { answer }
            val result = discover()
            assertEquals(OnlineCatalogFailureReason.MALFORMED_RESPONSE, (result as OnlineAlbumArtworkDiscovery.Failed).failure.reason)
        }
    }

    @Test fun missingArtworkIsReportedWithoutLookingElsewhere() = discoveryTest {
        assertEquals(OnlineAlbumArtworkUnavailability.NO_ARTWORK, unavailable().reason)
        source.listing = { listing() }
        assertEquals(OnlineAlbumArtworkUnavailability.NO_ARTWORK, unavailable().reason)
        assertEquals(listOf(RELEASE, RELEASE), source.listed.toList())
    }

    @Test fun whatMusicBrainzRulesOutIsNotAskedOfTheArchive() = discoveryTest {
        source.listing = { listing(image()) }
        source.lookup = { matched(indicators(hasArtwork = true, isDarkened = true)) }
        assertEquals(OnlineAlbumArtworkUnavailability.ARTWORK_WITHDRAWN, unavailable().reason)
        source.lookup = { matched(indicators(hasArtwork = false)) }
        assertEquals(OnlineAlbumArtworkUnavailability.NO_ARTWORK, unavailable().reason)
        assertTrue(source.listed.isEmpty())
        // Unstated indicators rule out nothing.
        source.lookup = { matched(indicators(hasArtwork = null, isDarkened = null)) }
        assertEquals(1, found().candidates.size)
    }

    @Test fun failuresAreReportedAndEndDiscovery() = discoveryTest {
        val offline = OnlineCatalogResult.Failed(OnlineCatalogFailure(OnlineCatalogFailureReason.OFFLINE))
        source.lookup = { offline }
        assertSame(offline.failure, (discover() as OnlineAlbumArtworkDiscovery.Failed).failure)
        assertTrue(source.listed.isEmpty())
        source.lookup = { matched(null) }
        source.listing = { offline }
        assertSame(offline.failure, (discover() as OnlineAlbumArtworkDiscovery.Failed).failure)
    }

    // --- Candidates ----------------------------------------------------------------------------

    @Test fun onlyCommunityApprovedImagesWithASupportedSizeAreOffered() = discoveryTest {
        source.listing = {
            listing(
                image(1, approved = false),
                image(2),
                image(3, approved = null),
                image(4, sizes = emptySet()),
                image(5, approved = false, sizes = emptySet()),
                image(6)
            )
        }
        val result = found()
        assertEquals("The archive's order is kept", listOf(imageId(2), imageId(6)), result.candidates.map { it.id })
        assertEquals(
            mapOf(
                OnlineAlbumArtworkWithholding.APPROVAL_PENDING to 2,
                OnlineAlbumArtworkWithholding.APPROVAL_UNKNOWN to 1,
                OnlineAlbumArtworkWithholding.NO_SUPPORTED_SIZE to 1
            ),
            result.withheld
        )

        source.listing = { listing(image(1, approved = false)) }
        val nothing = unavailable()
        assertEquals(OnlineAlbumArtworkUnavailability.NOTHING_OFFERED, nothing.reason)
        assertEquals(mapOf(OnlineAlbumArtworkWithholding.APPROVAL_PENDING to 1), nothing.withheld)
        assertEquals(RELEASE, nothing.release?.id)
        // Approval is not a license: none is stated for the provider's images either.
        assertNull(CoverArtArchiveProvider.descriptor.attribution.license)
    }

    @Test fun sidesAndMultipleTypesAreClassifiedFromWhatIsStated() {
        fun kind(vararg types: String, front: Boolean? = null, back: Boolean? = null) =
            OnlineAlbumArtworkKind.of(image(types = types.toList(), front = front, back = back))
        assertEquals(OnlineAlbumArtworkKind.FRONT, kind("Front"))
        assertEquals(OnlineAlbumArtworkKind.BACK, kind("Back", "Spine"))
        assertEquals(OnlineAlbumArtworkKind.FRONT_AND_BACK, kind("Front", "Back"))
        assertEquals(OnlineAlbumArtworkKind.OTHER, kind("Booklet", "Medium", front = false, back = false))
        assertEquals(OnlineAlbumArtworkKind.UNKNOWN, kind())
        assertEquals("The archive's flag counts as stated", OnlineAlbumArtworkKind.FRONT, kind(front = true))
        assertEquals("Neither statement is dropped", OnlineAlbumArtworkKind.FRONT_AND_BACK, kind("Back", front = true))
    }

    @Test fun candidatesKeepEverythingStatedAboutTheImage() = discoveryTest {
        source.listing = {
            listing(
                image(1, listOf("Front", "Spine"), front = true, back = false, comment = "Obi strip"),
                image(2, emptyList(), sizes = setOf(CoverArtSize.SMALL))
            )
        }
        val (first, second) = found().candidates
        assertEquals(listOf("Front", "Spine"), first.types)
        assertTrue(first.hasMultipleTypes)
        assertEquals(OnlineAlbumArtworkKind.FRONT, first.kind)
        assertEquals(true, first.isMainFront)
        assertEquals(false, first.isMainBack)
        assertEquals("Obi strip", first.comment)
        assertEquals(RELEASE, first.release)
        assertEquals(source.origin, first.origin)
        assertFalse("$first".contains("Obi"))
        assertFalse(second.hasMultipleTypes)
        assertNull(second.isMainFront)
        assertNull(second.comment)
    }

    @Test fun theLargestAdvertisedSizeComesFirstAndNeverExceeds1200() {
        fun sizes(vararg sizes: CoverArtSize) = OnlineAlbumArtworkCandidate(image(sizes = sizes.toSet()), source.origin)
        assertEquals(CoverArtSize.LARGE, sizes(CoverArtSize.SMALL, CoverArtSize.LARGE, CoverArtSize.MEDIUM).largestSize)
        assertEquals(CoverArtSize.MEDIUM, sizes(CoverArtSize.SMALL, CoverArtSize.MEDIUM).largestSize)
        assertEquals(listOf(CoverArtSize.SMALL), sizes(CoverArtSize.SMALL).sizes)
        assertEquals(1_200, CoverArtSize.entries.maxOf { it.pixels })
    }

    // --- Acquisition and authorization ------------------------------------------------------------

    @Test fun onlyAdvertisedSizesOfTheSourcesOwnCandidatesAreRequested() = discoveryTest {
        val candidate = OnlineAlbumArtworkCandidate(image(sizes = setOf(CoverArtSize.SMALL)), source.origin)
        val refused = completed(
            start(album) { OnlineAlbumArtworkPreviews.acquire(source, this, candidate, CoverArtSize.LARGE) }.await()
        )
        assertEquals(OnlineCatalogFailureReason.INVALID_REQUEST, (refused as CoverArtDownloadResult.Failed).failure.reason)

        val foreign = OnlineAlbumArtworkCandidate(image(), OnlineAlbumArtworkOrigin("synthetic", isSynthetic = true))
        val mixed = start(album) { OnlineAlbumArtworkPreviews.acquire(source, this, foreign, CoverArtSize.SMALL) }.await()
        assertTrue("Synthetic and real results never mix", mixed is OnlineOperationResult.Failed)
        assertTrue(source.staged.isEmpty())
    }

    @Test fun otherFeaturesOperationsAreRefused() = discoveryTest {
        val candidate = OnlineAlbumArtworkCandidate(image(), source.origin)
        val other = OnlineFeature.ARTIST_PICTURES
        val discovery = start(other) { OnlineAlbumArtworkDiscoverer.discover(source, this, RELEASE) }.await()
        val preview = start(other) { OnlineAlbumArtworkPreviews.acquire(source, this, candidate, CoverArtSize.SMALL) }.await()
        assertTrue(discovery is OnlineOperationResult.Failed)
        assertTrue(preview is OnlineOperationResult.Failed)
        assertTrue(source.calls.isEmpty())
    }

    @Test fun revocationAfterTheLookupPreventsTheListing() = discoveryTest {
        source.lookup = {
            policy.setFeatureEnabled(album, false)
            matched(null)
        }
        val result = start(album) { OnlineAlbumArtworkDiscoverer.discover(source, this, RELEASE) }.await()
        assertSame(OnlineOperationResult.NotAuthorized, result)
        assertTrue(source.listed.isEmpty())
    }
}
