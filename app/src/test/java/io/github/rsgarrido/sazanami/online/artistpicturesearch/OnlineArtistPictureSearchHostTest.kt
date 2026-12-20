package io.github.rsgarrido.sazanami.online.artistpicturesearch

import io.github.rsgarrido.sazanami.data.ArtistPictureRepository
import io.github.rsgarrido.sazanami.data.FakeArtistPictureStorage
import io.github.rsgarrido.sazanami.data.artistIdentity
import io.github.rsgarrido.sazanami.data.visual.ImportedVisualAsset
import io.github.rsgarrido.sazanami.online.OnlineArtistPictureSearchHost
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.artistpictureassignment.OnlineArtistPictureAssigner
import io.github.rsgarrido.sazanami.online.artistpictureassignment.RepositoryArtistPictureAssignments
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureAssetStore
import io.github.rsgarrido.sazanami.online.artistpictures.FakeArtistPictureSource
import io.github.rsgarrido.sazanami.online.artistpictures.OnlineArtistPicturesFeatureAvailability
import io.github.rsgarrido.sazanami.online.onlineClientTest
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OnlineArtistPictureSearchHostTest {
    @get:Rule val folder = TemporaryFolder()

    private val target = artistIdentity("Synthetic Artist")

    private object NoStore : ArtistPictureAssetStore {
        override fun importFile(ownerKey: String, source: File): ImportedVisualAsset = error("Nothing is saved in these tests")
        override fun delete(ownerKey: String, reference: String) = Unit
    }

    @Test
    fun whereTheFeatureIsUnavailableNothingIsOfferedOrCreated() = onlineClientTest(folder.root) { _ ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var policies = 0
            var controllers = 0
            val host = OnlineArtistPictureSearchHost(
                availability = OnlineArtistPicturesFeatureAvailability.Unavailable,
                policy = { policies++; error("The policy is never needed") },
                createController = { controllers++; error("No controller is ever created") },
                scope = scope
            )
            assertNull(host.source)
            assertFalse(host.entryAvailable.value)
            assertFalse(host.open(target, "Synthetic Artist"))
            host.search("Synthetic Artist")
            assertFalse(host.visible.value)
            assertEquals(0, policies)
            assertEquals(0, controllers)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun releaseAndBenchmarkBuildsHaveNoSourceWhileDebugBuildsHaveOnlySyntheticResults() {
        assertFalse(OnlineArtistPicturesFeatureAvailability.PROVIDER_APPROVED_FOR_RELEASE)
        // The release and benchmark hooks declare no source.
        assertEquals(OnlineArtistPicturesFeatureAvailability.Unavailable, OnlineArtistPicturesFeatureAvailability.decide(false, null))
        // Whatever this build is, it never offers the real providers.
        val current = OnlineArtistPicturesFeatureAvailability.current.sourceOrNull
        if (current != null) {
            assertTrue(current.isSynthetic)
            assertEquals(OnlineArtistPicturesFeatureAvailability.SYNTHETIC_SOURCE_ID, current.sourceId)
        }
    }

    @Test
    fun openingIsExplicitAndRevocationClosesTheSession() = onlineClientTest(folder.root) { env ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val source = FakeArtistPictureSource()
            var controllers = 0
            val availability = OnlineArtistPicturesFeatureAvailability.Available(source)
            val host = OnlineArtistPictureSearchHost(
                availability = availability,
                policy = { env.policy },
                createController = { pictures ->
                    controllers++
                    val storage = FakeArtistPictureStorage()
                    OnlineArtistPictureSearchController(
                        manager = env.manager,
                        source = pictures,
                        assigner = OnlineArtistPictureAssigner(
                            manager = env.manager,
                            source = pictures,
                            assignments = RepositoryArtistPictureAssignments(ArtistPictureRepository(storage, storage)),
                            assets = NoStore,
                            folderArtwork = { null },
                            scope = scope,
                            clock = { OnlineClientTestEnvironment.NOW }
                        ),
                        previews = { _, _ -> null },
                        scope = scope
                    )
                },
                scope = scope
            )
            assertSame(source, host.source)
            assertEquals(0, controllers)

            assertTrue(host.open(target, "Synthetic Artist"))
            assertTrue(host.visible.value)
            assertEquals(1, controllers)
            env.eventually { host.session.value.target != null }
            // Opening sends nothing.
            delay(50)
            assertEquals(emptyList<String>(), source.calls.toList())
            // Unknown Artist has no picture of its own to search for.
            assertFalse(host.open(artistIdentity(""), "Unknown"))

            env.policy.setFeatureEnabled(OnlineFeature.ARTIST_PICTURES, false)
            env.eventually { !host.visible.value }
            env.eventually { host.session.value.target == null }
            assertFalse("Not reopened without authorization", host.open(target, "Synthetic Artist"))
        } finally {
            scope.cancel()
        }
    }
}
