package io.github.rsgarrido.sazanami.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.mediaaccess.MediaAccessPolicy
import io.github.rsgarrido.sazanami.mediaaccess.MediaPermissions
import io.github.rsgarrido.sazanami.ui.library.OnboardingFolderSelectionScreen
import io.github.rsgarrido.sazanami.ui.state.LibraryUiState
import io.github.rsgarrido.sazanami.ui.theme.SazanamiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LibraryStartupRecoveryTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun disabledAnimationShowsAStaticIndeterminateWaveform() {
        composeRule.setContent { SazanamiTheme { LibraryPreparationScreen(animateWaveform = false) } }

        node(R.string.startup_getting_music_ready).assertIsDisplayed()
        composeRule.onNodeWithTag("preparation_waveform_static").assertIsDisplayed()
        composeRule.onNodeWithTag("preparation_waveform_animated").assertDoesNotExist()
        node(R.string.onboarding_music_preparing).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)
        )
    }

    @Test
    fun discoveryRetryClosesErrorWhenAnEmptyDiscoverySucceeds() {
        val library = mutableStateOf(LibraryUiState(errorMessage = "Failed"))
        var retries = 0
        composeRule.setContent {
            SazanamiTheme {
                RouteFixture(library.value) {
                    retries++
                    library.value = LibraryUiState(initialFolderDiscoveryCompleted = true)
                }
            }
        }

        node(R.string.startup_discovery_failed).assertIsDisplayed()
        node(R.string.startup_try_again).performClick()
        node(R.string.startup_discovery_failed).assertDoesNotExist()
        node(R.string.onboarding_music_no_folders).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(1, retries) }
    }

    @Test
    fun preparationRetryDismissesScreenOnFirstPublicationWhileEnrichmentContinues() {
        val library = mutableStateOf(
            LibraryUiState(
                initialFolderSelectionCompleted = true,
                isPreparingInitialLibrary = true,
                errorMessage = "Failed"
            )
        )
        var retries = 0
        composeRule.setContent {
            SazanamiTheme {
                RouteFixture(library.value) {
                    retries++
                    library.value = library.value.copy(errorMessage = null, isLoading = true)
                }
            }
        }

        node(R.string.startup_preparation_failed).assertIsDisplayed()
        node(R.string.startup_try_again).performClick()
        node(R.string.startup_getting_music_ready).assertIsDisplayed()

        composeRule.runOnIdle {
            assertEquals(1, retries)
            library.value = library.value.copy(
                hasPublishedInitialLibraryState = true,
                isLoading = false,
                isRefreshing = true
            )
        }
        composeRule.onNodeWithTag("startup_fixture_main").assertIsDisplayed()
        node(R.string.startup_getting_music_ready).assertDoesNotExist()
        composeRule.onNodeWithTag("preparation_waveform_static").assertDoesNotExist()
        composeRule.onNodeWithTag("preparation_waveform_animated").assertDoesNotExist()
    }

    @Composable
    private fun RouteFixture(library: LibraryUiState, onRetry: () -> Unit) {
        val stage = resolveLibraryStartupStage(hasAudioAccess = true, library = library)
        when (stage) {
            LibraryStartupStage.COMPLETE -> Text(stringResource(R.string.app_name), Modifier.testTag("startup_fixture_main"))
            LibraryStartupStage.FOLDER_SELECTION -> OnboardingFolderSelectionScreen(
                libraryFolders = library.folders,
                folderSelectionMode = library.folderSelectionMode,
                selectedLibraryFolders = library.selectedFolders,
                excludedLibraryFolders = library.excludedFolders,
                onFolderToggle = {},
                onClearSelectionClick = {},
                isDiscoveryLoading = !library.initialFolderDiscoveryCompleted,
                onContinueClick = {}
            )
            else -> LibraryStartupScreen(stage, audioAccess, {}, {}, onRetry)
        }
    }

    private fun node(resource: Int) = composeRule.onNodeWithText(composeRule.activity.getString(resource))

    private val audioAccess = MediaAccessPolicy.evaluate(
        sdkInt = 33,
        grantedPermissions = setOf(MediaPermissions.READ_MEDIA_AUDIO),
        requestedPermissions = emptySet(),
        permissionsWithRationale = emptySet()
    )
}
