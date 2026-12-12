package io.github.rsgarrido.sazanami.ui

import io.github.rsgarrido.sazanami.ui.state.LibraryUiState

internal enum class LibraryStartupStage {
    PERMISSION,
    FOLDER_SELECTION,
    FOLDER_DISCOVERY_ERROR,
    PREPARING_LIBRARY,
    LIBRARY_LOADING,
    LIBRARY_ERROR,
    COMPLETE
}

internal fun resolveLibraryStartupStage(
    hasAudioAccess: Boolean,
    library: LibraryUiState
): LibraryStartupStage = when {
    !hasAudioAccess -> LibraryStartupStage.PERMISSION
    library.initialFolderSelectionCompleted && library.hasPublishedInitialLibraryState ->
        LibraryStartupStage.COMPLETE
    library.isPreparingInitialLibrary || library.initialFolderSelectionCompleted -> when {
        library.errorMessage != null -> LibraryStartupStage.LIBRARY_ERROR
        library.isPreparingInitialLibrary -> LibraryStartupStage.PREPARING_LIBRARY
        else -> LibraryStartupStage.LIBRARY_LOADING
    }
    library.errorMessage != null -> LibraryStartupStage.FOLDER_DISCOVERY_ERROR
    else -> LibraryStartupStage.FOLDER_SELECTION
}

internal fun confirmInitialFolderOnboarding(
    folderArtworkOnboardingComplete: Boolean,
    onSkipFolderArtwork: () -> Unit,
    onConfirmLibraryFolders: () -> Unit
) {
    if (!folderArtworkOnboardingComplete) {
        onSkipFolderArtwork()
    }
    onConfirmLibraryFolders()
}
