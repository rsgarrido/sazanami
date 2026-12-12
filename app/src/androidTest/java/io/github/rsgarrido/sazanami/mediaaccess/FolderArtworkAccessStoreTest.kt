package io.github.rsgarrido.sazanami.mediaaccess

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.rsgarrido.sazanami.data.LocalArtistArtwork
import io.github.rsgarrido.sazanami.data.LocalArtistArtworkStore
import io.github.rsgarrido.sazanami.ui.LibraryStartupStage
import io.github.rsgarrido.sazanami.ui.resolveLibraryStartupStage
import io.github.rsgarrido.sazanami.ui.state.LibraryUiState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FolderArtworkAccessStoreTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Before
    @After
    fun clearPersistedState() {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        LocalArtistArtworkStore(context).clear()
    }

    @Test
    fun skippingOptionalAccessCompletesArtworkOnboardingWithoutTreeAccess() {
        val store = FolderArtworkAccessStore(context)

        store.skipOnboarding()
        val state = store.readState()

        assertTrue(state.onboardingComplete)
        assertFalse(state.hasFolderAccess)
        assertNull(state.treeUri)
    }

    @Test
    fun onboardingGrantAndSettingsReadTheSamePersistedTreeState() {
        val selectedTree = Uri.parse("content://documents/tree/primary%3AMusic")
        FolderArtworkAccessStore(context).setTreeUri(selectedTree)

        val settingsState = FolderArtworkAccessStore(context).readState()

        assertTrue(settingsState.onboardingComplete)
        assertTrue(settingsState.hasFolderAccess)
        assertEquals(selectedTree, settingsState.treeUri)
    }

    @Test
    fun restoredTreeWithoutPersistedReadPermissionIsResetToNotGranted() {
        val restoredTree = Uri.parse("content://documents/tree/primary%3AMusic")
        val store = FolderArtworkAccessStore(context)
        store.setTreeUri(restoredTree)

        val validated = store.readValidatedState { false }

        assertFalse(validated.hasFolderAccess)
        assertFalse(validated.onboardingComplete)
        assertNull(store.readState().treeUri)
    }

    @Test
    fun validPersistedReadPermissionKeepsRestoredTreeAccess() {
        val restoredTree = Uri.parse("content://documents/tree/primary%3AMusic")
        val store = FolderArtworkAccessStore(context)
        store.setTreeUri(restoredTree)

        val validated = store.readValidatedState { uri -> uri == restoredTree }

        assertTrue(validated.hasFolderAccess)
        assertTrue(validated.onboardingComplete)
        assertEquals(restoredTree, validated.treeUri)
    }

    @Test
    fun returningLibraryCanOpenAfterArtworkRevocationAndConfigureAReplacementInSettings() {
        val store = FolderArtworkAccessStore(context)
        val originalTree = Uri.parse("content://documents/tree/primary%3AMusic")
        val replacementTree = Uri.parse("content://documents/tree/primary%3AAlbums")
        val ready = LibraryUiState(initialFolderSelectionCompleted = true, hasPublishedInitialLibraryState = true)

        assertFalse(store.readState().hasFolderAccess)
        assertEquals(LibraryStartupStage.COMPLETE, resolveLibraryStartupStage(true, ready))
        store.setTreeUri(originalTree)
        assertEquals(originalTree, store.readValidatedState { it == originalTree }.treeUri)

        assertFalse(store.readValidatedState { false }.hasFolderAccess)
        assertEquals(LibraryStartupStage.COMPLETE, resolveLibraryStartupStage(true, ready))
        store.setTreeUri(replacementTree)
        assertEquals(replacementTree, store.readValidatedState { it == replacementTree }.treeUri)
    }

    @Test
    fun derivedArtistArtworkCannotBeReadWithoutThePersistedTreeGrant() {
        val tree = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AMusic")
        val artistImage = Uri.parse("content://com.android.externalstorage.documents/document/artist")
        FolderArtworkAccessStore(context).setTreeUri(tree)
        val derived = LocalArtistArtworkStore(context)
        derived.write(tree, mapOf("artist_test" to LocalArtistArtwork(artistImage, "revision")))

        assertTrue(derived.readActive().isEmpty())
        FolderArtworkAccessStore(context).clearTreeUri()
        assertTrue(derived.readActive().isEmpty())
    }

    private companion object {
        const val PREFERENCES_NAME = "folder_artwork_access"
    }
}
