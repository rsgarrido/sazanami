package io.github.rsgarrido.sazanami.ui.library

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.FolderSelectionMode
import io.github.rsgarrido.sazanami.data.LibraryFolder
import io.github.rsgarrido.sazanami.ui.theme.SazanamiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FolderSelectionOnboardingTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun preselectedMusicStillWaitsForExplicitConfirmation() {
        var confirmations = 0
        composeRule.setContent {
            SazanamiTheme {
                Onboarding(onContinue = { confirmations++ })
            }
        }

        composeRule.onNodeWithText(text(R.string.onboarding_music_title)).assertIsDisplayed()
        composeRule.onNodeWithTag(rowTag(music)).assertIsOn()
        val summary = composeRule.activity.resources.getQuantityString(
            R.plurals.onboarding_music_selected_songs,
            music.songCount,
            music.songCount
        )
        composeRule.onNodeWithText(summary).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, confirmations) }

        composeRule.onNodeWithTag(continueTag)
            .assert(hasText(text(R.string.onboarding_music_build)))
            .assertIsEnabled()
            .performClick()
        composeRule.runOnIdle { assertEquals(1, confirmations) }
    }

    @Test
    fun discoveryDisablesConfirmationAndEmptyLibraryCanContinue() {
        val isDiscovering = mutableStateOf(true)
        var confirmations = 0
        composeRule.setContent {
            SazanamiTheme {
                Onboarding(
                    folders = emptyList(),
                    selected = emptySet(),
                    isDiscoveryLoading = isDiscovering.value,
                    onContinue = { confirmations++ }
                )
            }
        }

        composeRule.onNodeWithTag(continueTag)
            .assert(hasText(text(R.string.onboarding_music_finding)))
            .assertIsDisplayed()
            .assertIsNotEnabled()

        composeRule.runOnIdle { isDiscovering.value = false }
        composeRule.onNodeWithText(text(R.string.onboarding_music_no_folders)).assertIsDisplayed()
        composeRule.onNodeWithTag(continueTag)
            .assert(hasText(text(R.string.onboarding_music_continue_empty)))
            .assertIsEnabled()
            .performClick()
        composeRule.runOnIdle { assertEquals(1, confirmations) }
    }

    @Test
    fun clearingDetectedMusicUpdatesTheFooterWithoutConfirming() {
        val selected = mutableStateOf(setOf(music.path))
        var confirmations = 0
        composeRule.setContent {
            SazanamiTheme {
                Onboarding(
                    selected = selected.value,
                    onClear = { selected.value = emptySet() },
                    onContinue = { confirmations++ }
                )
            }
        }

        composeRule.onNodeWithTag(clearTag).assertIsEnabled().performClick()
        composeRule.onNodeWithTag(rowTag(music)).assertIsOff()
        composeRule.onNodeWithTag(continueTag)
            .assert(hasText(text(R.string.onboarding_music_continue_empty)))
            .assertIsEnabled()
        composeRule.runOnIdle { assertEquals(0, confirmations) }
    }

    @Test
    fun repeatedConfirmationSubmitsOnceAndARecoveryAttemptCanSave() {
        val isSaving = mutableStateOf(false)
        var confirmations = 0
        composeRule.setContent {
            SazanamiTheme {
                Onboarding(
                    isSaving = isSaving.value,
                    onContinue = {
                        confirmations++
                        if (confirmations == 2) isSaving.value = true
                    }
                )
            }
        }

        val list = composeRule.onNodeWithTag(listTag)
        list.performScrollToNode(hasTestTag(artworkTag))
        composeRule.onNodeWithTag(artworkTag).performClick()
        list.performScrollToNode(hasTestTag(artworkChooseTag))
        composeRule.onNodeWithTag(artworkChooseTag).assertIsEnabled()
        val continueButton = composeRule.onNodeWithTag(continueTag).assertIsEnabled()
        val submit = requireNotNull(
            continueButton.fetchSemanticsNode().config[SemanticsActions.OnClick].action
        )
        // Two activations of the same displayed action can arrive before state reaches the screen.
        composeRule.runOnIdle {
            submit()
            submit()
            assertEquals(1, confirmations)
        }

        // The first callback did not enter saving. A later, deliberate retry can still proceed.
        continueButton.assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals(2, confirmations) }
        continueButton
            .assert(hasText(text(R.string.onboarding_music_preparing)))
            .assertIsNotEnabled()
        composeRule.onNodeWithTag(artworkChooseTag).assertIsNotEnabled()
        list.performScrollToNode(hasTestTag(rowTag(music)))
        composeRule.onNodeWithTag(rowTag(music)).assertIsNotEnabled()
        list.performScrollToNode(hasTestTag(artworkTag))
        composeRule.onNodeWithTag(artworkTag).assertIsNotEnabled()
        composeRule.onNodeWithTag(clearTag).assertIsNotEnabled()
    }

    @Test
    fun artworkIsCollapsedAndChooserWithoutResultLeavesOnboardingUnchanged() {
        var chooserRequests = 0
        var confirmations = 0
        composeRule.setContent {
            SazanamiTheme {
                // The host supplies no new artwork URI, as when the system chooser is canceled.
                Onboarding(
                    onChooseArtwork = { chooserRequests++ },
                    onContinue = { confirmations++ }
                )
            }
        }

        val list = composeRule.onNodeWithTag(listTag)
        list.performScrollToNode(hasTestTag(artworkTag))
        val artwork = composeRule.onNodeWithTag(artworkTag)
            .assert(hasText(text(R.string.folder_selection_artwork_optional)))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    text(R.string.onboarding_music_artwork_collapsed)
                )
            )
            .assertIsDisplayed()
        composeRule.onNodeWithTag(artworkChooseTag).assertDoesNotExist()

        artwork.performClick().assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                text(R.string.onboarding_music_artwork_expanded)
            )
        )
        list.performScrollToNode(hasTestTag(artworkChooseTag))
        val chooseArtwork = composeRule.onNodeWithTag(artworkChooseTag)
        chooseArtwork.assert(hasText(text(R.string.folder_selection_allow_artwork))).performClick()
        composeRule.runOnIdle {
            assertEquals(1, chooserRequests)
            assertEquals(0, confirmations)
        }
        chooseArtwork.assert(hasText(text(R.string.folder_selection_allow_artwork))).assertIsEnabled()
        list.performScrollToNode(hasTestTag(rowTag(music)))
        composeRule.onNodeWithTag(rowTag(music)).assertIsOn()
        composeRule.onNodeWithTag(continueTag).assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals(1, confirmations) }
    }

    @Test
    fun artworkGrantUpdatesTheOptionalSectionWithoutConfirming() {
        val selectedArtwork = mutableStateOf<Uri?>(null)
        val treeUri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AMusic")
        var confirmations = 0
        composeRule.setContent {
            SazanamiTheme {
                Onboarding(
                    artworkTreeUri = selectedArtwork.value,
                    onChooseArtwork = { selectedArtwork.value = treeUri },
                    onContinue = { confirmations++ }
                )
            }
        }

        val list = composeRule.onNodeWithTag(listTag)
        list.performScrollToNode(hasTestTag(artworkTag))
        composeRule.onNodeWithTag(artworkTag).performClick()
        list.performScrollToNode(hasTestTag(artworkChooseTag))
        val chooseArtwork = composeRule.onNodeWithTag(artworkChooseTag)
        chooseArtwork.performClick()
        list.performScrollToNode(hasTestTag(artworkChooseTag))
        chooseArtwork.assert(hasText(text(R.string.folder_selection_change_artwork)))
        val enabledLocation = composeRule.activity.getString(R.string.folder_artwork_named_location, "Music")
        list.performScrollToNode(hasText(enabledLocation))
        composeRule.onNodeWithText(enabledLocation).assertIsDisplayed()
        composeRule.onNodeWithTag(continueTag).assertIsEnabled()
        composeRule.runOnIdle { assertEquals(0, confirmations) }
    }

    @Test
    fun partialFolderHasCheckboxSemanticsAndExpandsWithoutSelecting() {
        val parent = music.copy(songCount = 4, directSongCount = 1, hasChildren = true)
        val child = LibraryFolder(
            path = "${parent.path}/Albums",
            name = "Albums",
            songCount = 3,
            parentPath = parent.path,
            depth = 1
        )
        val toggledPaths = mutableListOf<String>()
        composeRule.setContent {
            SazanamiTheme {
                Onboarding(
                    folders = listOf(parent, child),
                    selected = setOf(child.path),
                    onFolderToggle = { toggledPaths += it }
                )
            }
        }

        val row = composeRule.onNodeWithTag(rowTag(parent))
        row.assert(hasText(parent.name))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ToggleableState,
                    ToggleableState.Indeterminate
                )
            )
        composeRule.onNodeWithTag(rowTag(child)).assertDoesNotExist()
        composeRule.onNodeWithTag("onboarding_folder_expand:${parent.path}").performClick()
        composeRule.onNodeWithTag(rowTag(child)).assertIsOn()
        composeRule.runOnIdle { assertTrue(toggledPaths.isEmpty()) }

        row.performClick()
        composeRule.runOnIdle { assertEquals(listOf(parent.path), toggledPaths) }
    }

    @Test
    fun duplicateFolderNamesShowLocationsAndSendDistinctPaths() {
        val removableMusic = music.copy(path = "/storage/ABCD/Music")
        val toggledPaths = mutableListOf<String>()
        composeRule.setContent {
            SazanamiTheme {
                Onboarding(
                    folders = listOf(music, removableMusic),
                    onFolderToggle = { toggledPaths += it }
                )
            }
        }

        val internalRow = composeRule.onNodeWithTag(rowTag(music))
        val removableRow = composeRule.onNodeWithTag(rowTag(removableMusic))
        internalRow.assert(hasText(text(R.string.library_folder_internal_storage))).assertIsOn()
        removableRow.assert(hasText(text(R.string.onboarding_music_removable_storage))).assertIsOff()
        composeRule.onNodeWithText(music.path, substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(removableMusic.path, substring = true).assertDoesNotExist()
        internalRow.performClick()
        removableRow.performClick()
        composeRule.runOnIdle { assertEquals(listOf(music.path, removableMusic.path), toggledPaths) }
    }

    @Test
    fun rowCountsUseTheSummaryGroupingAndSelectionAlignsWithOrWithoutDisclosure() {
        val parent = music.copy(songCount = 1179, directSongCount = 179, hasChildren = true)
        val child = LibraryFolder(
            path = "${parent.path}/Albums", name = "Albums", songCount = 1000,
            parentPath = parent.path, depth = 1
        )
        val leaf = LibraryFolder(path = "/Other", name = "Other", songCount = 3)
        composeRule.setContent {
            SazanamiTheme {
                Onboarding(folders = listOf(parent, child, leaf))
            }
        }

        val resources = composeRule.activity.resources
        val count = parent.songCount
        val rowCount = resources.getQuantityString(R.plurals.onboarding_folder_song_count, count, count)
        val summary = resources.getQuantityString(R.plurals.onboarding_music_selected_songs, count, count)
        val number = String.format(resources.configuration.locales[0], "%,d", count)
        assertTrue(rowCount.contains(number))
        assertTrue(summary.contains(number))
        val parentSelection = composeRule.onNodeWithTag(rowTag(parent)).assert(hasText(rowCount))
        val leafSelection = composeRule.onNodeWithTag(rowTag(leaf)).assertIsDisplayed()
        composeRule.onNodeWithText(summary).assertIsDisplayed()
        assertEquals(
            parentSelection.fetchSemanticsNode().boundsInRoot.right,
            leafSelection.fetchSemanticsNode().boundsInRoot.right,
            0.5f
        )
    }

    @Test
    fun largeTextAndCompactHeightKeepFooterVisibleWhileFoldersScroll() {
        val folders = List(30) { index ->
            LibraryFolder(
                path = "/storage/emulated/0/Folder-${index + 1}",
                name = "Folder ${index + 1}",
                songCount = 1
            )
        }
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(0.5f, fontScale = 2f)) {
                SazanamiTheme {
                    Box(
                        Modifier.requiredSize(420.dp, 280.dp)
                            .consumeWindowInsets(WindowInsets.safeDrawing)
                    ) {
                        Onboarding(folders = folders, selected = setOf(folders.first().path))
                    }
                }
            }
        }

        val footer = composeRule.onNodeWithTag(footerTag).assertIsDisplayed()
        val continueButton = composeRule.onNodeWithTag(continueTag).assertIsDisplayed()
        val footerBeforeScroll = footer.fetchSemanticsNode().boundsInRoot
        val buttonBeforeScroll = continueButton.fetchSemanticsNode().boundsInRoot
        val lastFolderTag = rowTag(folders.last())

        composeRule.onNodeWithTag(lastFolderTag).assertDoesNotExist()
        composeRule.onNodeWithTag(listTag).performScrollToNode(hasTestTag(lastFolderTag))
        val lastFolder = composeRule.onNodeWithTag(lastFolderTag).assertIsDisplayed()
        assertTrue(lastFolder.fetchSemanticsNode().boundsInRoot.bottom <= footerBeforeScroll.top)
        assertEquals(footerBeforeScroll, footer.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        assertEquals(
            buttonBeforeScroll,
            continueButton.assertIsDisplayed().assertIsEnabled().fetchSemanticsNode().boundsInRoot
        )
    }

    @Test
    fun settingsKeepsFolderOrderAndAppliesEachActionImmediately() {
        val first = LibraryFolder(path = "/A", name = "A selection", songCount = 1)
        val last = LibraryFolder(path = "/Z", name = "Z selection", songCount = 50)
        val actions = mutableListOf<String>()
        composeRule.setContent {
            SazanamiTheme {
                FolderSelectionScreen(
                    libraryFolders = listOf(first, last),
                    folderSelectionMode = FolderSelectionMode.CUSTOM,
                    selectedLibraryFolders = emptySet(),
                    excludedLibraryFolders = emptySet(),
                    onBackClick = { actions += "back" },
                    onFolderToggle = { actions += it },
                    onSelectAllClick = { actions += "all" },
                    onClearSelectionClick = { actions += "clear" }
                )
            }
        }

        val firstRowY = composeRule.onNodeWithText(first.name).fetchSemanticsNode().boundsInRoot.top
        val lastRowY = composeRule.onNodeWithText(last.name).fetchSemanticsNode().boundsInRoot.top
        assertTrue(firstRowY < lastRowY)
        composeRule.onNodeWithTag(footerTag).assertDoesNotExist()

        composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState))[0]
            .performClick()
        composeRule.runOnIdle { assertEquals(listOf(first.path), actions) }
        composeRule.onNodeWithText(text(R.string.folder_selection_include_all)).performClick()
        composeRule.runOnIdle { assertEquals(listOf(first.path, "all"), actions) }
        composeRule.onNodeWithText(text(R.string.folder_selection_clear)).performClick()
        composeRule.runOnIdle { assertEquals(listOf(first.path, "all", "clear"), actions) }
        composeRule.onNodeWithContentDescription(text(R.string.folder_selection_back)).performClick()
        composeRule.runOnIdle { assertEquals(listOf(first.path, "all", "clear", "back"), actions) }
    }

    @Composable
    private fun Onboarding(
        folders: List<LibraryFolder> = listOf(music),
        selected: Set<String> = setOf(music.path),
        artworkTreeUri: Uri? = null,
        isDiscoveryLoading: Boolean = false,
        isSaving: Boolean = false,
        onFolderToggle: (String) -> Unit = {},
        onClear: () -> Unit = {},
        onChooseArtwork: () -> Unit = {},
        onContinue: () -> Unit = {}
    ) {
        OnboardingFolderSelectionScreen(
            libraryFolders = folders,
            folderSelectionMode = FolderSelectionMode.CUSTOM,
            selectedLibraryFolders = selected,
            excludedLibraryFolders = emptySet(),
            onFolderToggle = onFolderToggle,
            onClearSelectionClick = onClear,
            folderArtworkTreeUri = artworkTreeUri,
            onChooseFolderArtwork = onChooseArtwork,
            isDiscoveryLoading = isDiscoveryLoading,
            isSaving = isSaving,
            onContinueClick = onContinue
        )
    }

    private fun text(id: Int): String = composeRule.activity.getString(id)

    private fun rowTag(folder: LibraryFolder): String = "onboarding_folder_row:${folder.path}"

    private companion object {
        const val listTag = "onboarding_folder_list"
        const val footerTag = "onboarding_folder_footer"
        const val continueTag = "onboarding_folder_continue"
        const val clearTag = "onboarding_folder_clear"
        const val artworkTag = "onboarding_folder_artwork"
        const val artworkChooseTag = "onboarding_folder_artwork_choose"

        val music = LibraryFolder(path = "/storage/emulated/0/Music", name = "Music", songCount = 3)
    }
}
