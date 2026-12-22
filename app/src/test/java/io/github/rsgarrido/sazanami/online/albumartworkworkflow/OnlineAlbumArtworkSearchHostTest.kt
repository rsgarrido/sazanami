package io.github.rsgarrido.sazanami.online.albumartworkworkflow

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.BACK
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.FRONT
import io.github.rsgarrido.sazanami.online.OnlineAlbumArtworkSearchHost
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFeatureAvailability
import io.github.rsgarrido.sazanami.online.onlineClientTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OnlineAlbumArtworkSearchHostTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun whereTheFeatureIsUnavailableNothingIsOfferedOrCreated() = onlineClientTest(folder.root) { _ ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val host = OnlineAlbumArtworkSearchHost(
                // What the release and benchmark builds decide.
                availability = OnlineAlbumArtworkFeatureAvailability.decide(false, null),
                policy = { error("The policy is never needed") },
                createWorkflow = { error("Nothing is ever created") },
                library = { error("The library is never read") },
                libraryChanges = flowOf(Unit),
                scope = scope
            )
            assertNull(host.source)
            assertFalse(host.entryAvailable.value)
            assertFalse(host.open(AlbumArtworkWorkflowFixture.ALBUM, FRONT))
            host.search("Synthetic Tides", null)
            assertNull(host.state.value)
        } finally {
            scope.cancel()
        }
    }

    @Test fun everythingIsCreatedByTheFirstExplicitOpenWhichSendsNothing() {
        val source = AlbumArtworkWorkflowFixture.scriptedSource()
        albumArtworkWorkflowTest(folder.root, source) {
            assertSame(source, host.source)
            assertTrue(host.entryAvailable.first { it })
            assertEquals("Offering it creates nothing", 0, created)

            assertTrue(host.open(album, BACK))
            assertEquals(BACK, until { true }.side)
            host.open(album, FRONT)
            assertEquals(FRONT, until { it.side == FRONT }.side)
            assertEquals(1, created)
            delay(50)
            assertTrue(source.calls.isEmpty())
        }
    }

    @Test fun entryPointsFollowTheAlbumArtworkAuthorization() =
        albumArtworkWorkflowTest(folder.root, AlbumArtworkWorkflowFixture.scriptedSource()) {
            assertTrue(host.entryAvailable.first { it })
            env.policy.setFeatureEnabled(OnlineFeature.ALBUM_ARTWORK, false)
            assertFalse(host.entryAvailable.first { !it })
            assertFalse(host.open(album, FRONT))
        }

    @Test fun theSessionEndsWhenItsAlbumIsNoLongerInTheLibrary() =
        albumArtworkWorkflowTest(folder.root, AlbumArtworkWorkflowFixture.scriptedSource()) {
            list(FRONT)
            // A change that leaves the album as it is does not interrupt anything.
            libraryChanges.value++
            delay(100)
            assertNotNull(host.state.value)

            // Another album is in the same folder now.
            library = listOf(
                identityOf(listOf(song(31, AlbumArtworkWorkflowFixture.FOLDER, album = "Another Album", artist = "Someone", title = "Other")))
            )
            libraryChanges.value++
            untilClosed()
        }

    @Test fun reopeningIsNotEndedByWhatWatchedTheEarlierSession() =
        albumArtworkWorkflowTest(folder.root, AlbumArtworkWorkflowFixture.scriptedSource()) {
            host.open(album, FRONT)
            host.close()
            untilClosed()
            assertTrue(host.open(album, FRONT))
            libraryChanges.value++
            delay(100)
            assertNotNull(host.state.value)
        }
}
