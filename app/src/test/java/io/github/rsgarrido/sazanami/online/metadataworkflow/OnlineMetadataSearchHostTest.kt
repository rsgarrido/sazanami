package io.github.rsgarrido.sazanami.online.metadataworkflow

import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineMetadataOpening
import io.github.rsgarrido.sazanami.online.OnlineMetadataSearchHost
import io.github.rsgarrido.sazanami.online.metadata.FakeOnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFeatureAvailability
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OnlineMetadataSearchHostTest {
    @get:Rule val folder = TemporaryFolder()

    private val source = FakeOnlineMetadataSource()

    @Test fun whereTheFeatureIsUnavailableNothingIsOfferedOrCreated() = onlineClientTest(folder.root) { _ ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val host = OnlineMetadataSearchHost(
                // What the release and benchmark builds decide.
                availability = OnlineMetadataFeatureAvailability.decide(false, null),
                policy = { error("The policy is never needed") },
                createWorkflow = { error("Nothing is ever created") },
                library = { error("The library is never read") },
                libraryChanges = flowOf(Unit),
                hasUnsavedEdits = { error("The editor is never asked") },
                closedWrites = OnlineMetadataClosedWrites(),
                scope = scope
            )
            assertNull(host.source)
            assertFalse(host.entryAvailable.value)
            assertEquals(OnlineMetadataOpening.UNAVAILABLE, host.open(OnlineMetadataFixtures.song()))
            host.search("Title", "Artist", null)
            host.review()
            host.close()
            assertNull(host.state.value)
        } finally {
            scope.cancel()
        }
    }

    @Test fun everythingIsCreatedByTheFirstExplicitOpenWhichSendsNothing() = metadataWorkflowTest(folder, source) {
        assertSame(source, host.source)
        assertTrue(host.entryAvailable.first { it })
        assertEquals("Offering it creates nothing", 0, created.get())
        open()
        open()
        assertEquals(1, created.get())
        delay(50)
        assertTrue(source.calls.isEmpty())
    }

    @Test fun unsavedChangesInTheEditorComeFirst() = metadataWorkflowTest(folder, source) {
        hasUnsavedEdits = true
        assertEquals(OnlineMetadataOpening.UNSAVED_CHANGES, host.open(song))
        assertNull(state)
        assertEquals(0, created.get())
        hasUnsavedEdits = false
        open()
        assertUntouched()
    }

    @Test fun theEntryPointFollowsTheAuthorization() = metadataWorkflowTest(folder, source) {
        assertTrue(host.entryAvailable.first { it })
        env.policy.setFeatureEnabled(OnlineFeature.METADATA, false)
        assertFalse(host.entryAvailable.first { !it })
        assertEquals(OnlineMetadataOpening.UNAVAILABLE, host.open(song))
        assertEquals(0, created.get())
    }

    @Test fun theSessionIsAboutTheSongAsTheLibraryHasItAndEndsWithIt() = metadataWorkflowTest(folder, source) {
        val current = song.copy(title = "Changed since the editor was opened")
        library.value = listOf(current)
        open()
        assertSame(current, state!!.song)
        // As after a write of its own: the same track with other values.
        library.value = listOf(current.copy(title = "Written"))
        delay(50)
        assertTrue(state != null)
        library.value = emptyList()
        untilClosed()
        assertEquals(OnlineMetadataOpening.UNAVAILABLE, host.open(song))
    }
}
