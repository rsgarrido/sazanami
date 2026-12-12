package io.github.rsgarrido.sazanami.ui

import io.github.rsgarrido.sazanami.ui.state.LibraryUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryStartupStageTest {
    @Test
    fun firstRunFolderOnboardingAppearsAfterPermission() {
        assertEquals(
            LibraryStartupStage.FOLDER_SELECTION,
            resolveLibraryStartupStage(
                hasAudioAccess = true,
                library = LibraryUiState()
            )
        )
    }

    @Test
    fun restoredPreferencesCannotBypassExplicitFolderConfirmation() {
        assertEquals(
            LibraryStartupStage.FOLDER_SELECTION,
            resolveLibraryStartupStage(
                hasAudioAccess = true,
                library = LibraryUiState(hasPublishedInitialLibraryState = true)
            )
        )
    }

    @Test
    fun configuredUserBypassesFolderOnboarding() {
        assertEquals(
            LibraryStartupStage.LIBRARY_LOADING,
            resolveLibraryStartupStage(
                hasAudioAccess = true,
                library = LibraryUiState(initialFolderSelectionCompleted = true)
            )
        )
    }

    @Test
    fun completedEmptySelectionDoesNotRestartFolderOnboarding() {
        assertEquals(
            LibraryStartupStage.COMPLETE,
            resolveLibraryStartupStage(
                hasAudioAccess = true,
                library = LibraryUiState(
                    initialFolderSelectionCompleted = true,
                    hasPublishedInitialLibraryState = true
                )
            )
        )
    }

    @Test
    fun initialPublicationOpensAppEvenWhileEnrichmentIsLoading() {
        val preparing = LibraryUiState(
            initialFolderSelectionCompleted = true,
            isPreparingInitialLibrary = true,
            isLoading = true
        )
        assertEquals(LibraryStartupStage.PREPARING_LIBRARY, resolveLibraryStartupStage(true, preparing))
        assertEquals(
            LibraryStartupStage.COMPLETE,
            resolveLibraryStartupStage(true, preparing.copy(hasPublishedInitialLibraryState = true))
        )
    }

    @Test
    fun discoveryErrorGivesWayToEmptyFolderPickerAfterRetry() {
        val error = LibraryUiState(errorMessage = "Failed")
        assertEquals(LibraryStartupStage.FOLDER_DISCOVERY_ERROR, resolveLibraryStartupStage(true, error))
        val emptyDiscovery = error.copy(initialFolderDiscoveryCompleted = true, errorMessage = null)
        assertEquals(LibraryStartupStage.FOLDER_SELECTION, resolveLibraryStartupStage(true, emptyDiscovery))
        assertTrue(emptyDiscovery.folders.isEmpty())
    }

    @Test
    fun confirmationFailuresBeforeOrAfterTheMarkerHavePreparationRecovery() {
        for (confirmed in listOf(false, true)) {
            val error = LibraryUiState(
                initialFolderDiscoveryCompleted = true,
                initialFolderSelectionCompleted = confirmed,
                isPreparingInitialLibrary = true,
                errorMessage = "Failed"
            )
            assertEquals(LibraryStartupStage.LIBRARY_ERROR, resolveLibraryStartupStage(true, error))
            val retrying = error.copy(isLoading = true, errorMessage = null)
            assertEquals(LibraryStartupStage.PREPARING_LIBRARY, resolveLibraryStartupStage(true, retrying))
            val published = retrying.copy(initialFolderSelectionCompleted = true, hasPublishedInitialLibraryState = true)
            assertEquals(LibraryStartupStage.COMPLETE, resolveLibraryStartupStage(true, published))
            assertEquals(LibraryStartupStage.PERMISSION, resolveLibraryStartupStage(false, published))
        }
    }

    @Test
    fun continuingWithoutArtworkChoiceRecordsOptionalSkipBeforeConfirmation() {
        var skipped = false
        var confirmed = false

        confirmInitialFolderOnboarding(
            folderArtworkOnboardingComplete = false,
            onSkipFolderArtwork = { skipped = true },
            onConfirmLibraryFolders = { confirmed = true }
        )

        assertTrue(skipped)
        assertTrue(confirmed)
    }

    @Test
    fun grantedArtworkChoiceIsPreservedWhenConfirmingFolders() {
        var skipped = false
        var confirmed = false

        confirmInitialFolderOnboarding(
            folderArtworkOnboardingComplete = true,
            onSkipFolderArtwork = { skipped = true },
            onConfirmLibraryFolders = { confirmed = true }
        )

        assertFalse(skipped)
        assertTrue(confirmed)
    }
}
