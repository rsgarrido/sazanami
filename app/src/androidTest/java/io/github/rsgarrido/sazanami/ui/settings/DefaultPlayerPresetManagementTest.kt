package io.github.rsgarrido.sazanami.ui.settings

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.core.app.ApplicationProvider
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.preferences.AppPreferencesRepository
import io.github.rsgarrido.sazanami.data.preferences.AppPreferencesState
import io.github.rsgarrido.sazanami.data.preferences.DefaultPlayerPresetStorage
import io.github.rsgarrido.sazanami.data.preferences.DefaultPlayerPresetWriteResult
import io.github.rsgarrido.sazanami.data.preferences.StoredDefaultPlayerPresets
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerBuiltInPreset
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerLayoutRequest
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerPresetIdentity
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerPresetIdentity.User
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPresetCandidate
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPresetState
import io.github.rsgarrido.sazanami.ui.player.modern.ModernPlayerAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.configurationSnapshot
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class DefaultPlayerPresetManagementTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var repository: AppPreferencesRepository
    private lateinit var file: File
    private lateinit var job: Job
    private val presets get() = repository.defaultPlayerPresets
    private val defaultId = DefaultPlayerPresetIdentity.BuiltIn(DefaultPlayerBuiltInPreset.DEFAULT)
    private val minimalId = DefaultPlayerPresetIdentity.BuiltIn(DefaultPlayerBuiltInPreset.MINIMAL)
    private val customizationTargets = mutableListOf<Pair<DefaultPlayerPresetIdentity, Long>>()
    private var storageOverride by mutableStateOf<DefaultPlayerPresetStorage?>(null)
    private val submissions = mutableListOf<DefaultPlayerPresetManagementAction>()
    private var failNextOperation = false
    private var managerMounted = false
    private var renderedStorage: DefaultPlayerPresetStorage? = null

    @Before
    fun initialize() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val filename = "preset_management_${System.nanoTime()}.preferences_pb"
        file = context.preferencesDataStoreFile(filename)
        job = SupervisorJob()
        repository = AppPreferencesRepository.create(context, CoroutineScope(job + Dispatchers.IO), filename, emptyList())
        assertTrue(presets.initialize() is DefaultPlayerPresetWriteResult.Success)
    }

    @After
    fun removeTestStore() = runBlocking<Unit> {
        if (::job.isInitialized) job.cancelAndJoin()
        if (::file.isInitialized) check(!file.exists() || file.delete())
    }

    @Test
    fun groupsShowSelectedAndEmptyStatesThenCreateCommitsOnlyAfterConfirmation() {
        showManager()
        row("defaultPlayerPreset-builtIn-default").assertIsSelected()
        findListText(R.string.default_player_presets_built_in)
        findListText(R.string.default_player_presets_custom)
        findListText(R.string.default_player_presets_empty)

        listItem("defaultPlayerPresetCreate").performClick()
        compose.onNodeWithTag("defaultPlayerPresetName").performTextReplacement("Abandoned")
        compose.onNodeWithText(text(R.string.settings_cancel)).performClick()
        assertTrue(awaitWritable().catalog.state.customPresets.isEmpty())
        compose.runOnIdle { assertTrue(submissions.isEmpty()) }

        listItem("defaultPlayerPresetCreate").performClick()
        enterAndConfirm("  夜 🌊  ")
        val afterCreate = awaitWritable { it.customPresets.singleOrNull()?.name == "夜 🌊" }.catalog.state
        val created = afterCreate.customPresets.single()
        assertEquals(created.identity, afterCreate.selectedIdentity)
        assertEquals(DefaultPlayerBuiltInPreset.DEFAULT.configurationSnapshot(), created.configuration)
        row("defaultPlayerPreset-user-${created.identity.id}").assertIsSelected()
        row("defaultPlayerPreset-builtIn-default").assertIsNotSelected()
        row("defaultPlayerPreset-builtIn-minimal").performClick()
        val afterSelect = awaitWritable { it.selectedIdentity == minimalId }.catalog.state
        assertEquals(listOf(created), afterSelect.customPresets)
    }

    @Test
    fun groupedPresetsKeepCreateAndExistingNamesReachableAtLargeFontScale() {
        val custom = User("older-immersive")
        val longName = "A long custom preset for quiet evenings"
        val recovered = DefaultPlayerPresetState.recover(listOf(
            DefaultPlayerPresetCandidate(custom, "immersive", ModernPlayerAppearance.Default, DefaultPlayerLayoutRequest()),
            DefaultPlayerPresetCandidate(User("long"), longName, ModernPlayerAppearance.Default, DefaultPlayerLayoutRequest())
        ), defaultId)
        assertTrue(recovered.problems.isEmpty())
        runBlocking {
            repository.replaceAll(AppPreferencesState(), StoredDefaultPlayerPresets(recovered.state))
        }
        showManager(maxWidth = 280.dp, fontScale = 1.8f)
        for (id in listOf("default", "artwork_focus", "minimal", "colorful", "immersive")) {
            row("defaultPlayerPreset-builtIn-$id")
        }
        findListText(R.string.default_player_presets_custom)
        val create = listItem("defaultPlayerPresetCreate").assertIsDisplayed()
            .assert(hasContentDescription(text(R.string.default_player_presets_create)))
        val heading = compose.onNodeWithText(text(R.string.default_player_presets_custom)).assertIsDisplayed()
        assertTrue(!create.fetchSemanticsNode().boundsInRoot.overlaps(heading.fetchSemanticsNode().boundsInRoot))
        create.performClick()
        compose.onNodeWithTag("defaultPlayerPresetName").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.settings_cancel)).performClick()

        row("defaultPlayerPreset-user-long").assertTextContains(longName)
        val longRow = "defaultPlayerPreset-user-long"
        val shortcut = listItem("$longRow-customize").assertIsDisplayed().fetchSemanticsNode()
        val overflow = listItem("$longRow-actions").assertIsDisplayed().fetchSemanticsNode()
        val rowBounds = row(longRow).fetchSemanticsNode().boundsInRoot
        val minimumHitSize = with(shortcut.layoutInfo.density) { 48.dp.roundToPx().toFloat() }
        assertTrue(shortcut.boundsInRoot.width >= minimumHitSize && shortcut.boundsInRoot.height >= minimumHitSize)
        assertTrue(!shortcut.boundsInRoot.overlaps(rowBounds))
        assertTrue(!shortcut.boundsInRoot.overlaps(overflow.boundsInRoot))
        row("defaultPlayerPreset-user-older-immersive").assertTextContains("immersive").performClick()
        awaitWritable { it.selectedIdentity == custom }
        row("defaultPlayerPreset-user-older-immersive").assertIsSelected()
        row("defaultPlayerPreset-builtIn-immersive").assertIsNotSelected().performClick()
        val builtIn = DefaultPlayerPresetIdentity.BuiltIn(DefaultPlayerBuiltInPreset.IMMERSIVE)
        val after = awaitWritable { it.selectedIdentity == builtIn }
        row("defaultPlayerPreset-builtIn-immersive").assertIsSelected()
        assertEquals(recovered.state.customPresets, after.catalog.state.customPresets)
        customize("defaultPlayerPreset-user-older-immersive")
        compose.runOnIdle { assertEquals(listOf(custom to after.replacementEpoch), customizationTargets) }
    }

    @Test
    fun customizationOpensTheRequestedBuiltInOrCustomDraftWithoutSubmittingAMutation() {
        val custom = User("reading")
        runBlocking {
            assertTrue(presets.duplicate(minimalId, custom.id, "Reading") is DefaultPlayerPresetWriteResult.Success)
        }
        val before = awaitWritable()
        showManager()
        row("defaultPlayerPreset-builtIn-minimal")
        compose.onNodeWithTag("defaultPlayerPreset-builtIn-minimal-customize").assertDoesNotExist()
        menu("defaultPlayerPreset-builtIn-minimal", R.string.default_player_presets_customize_copy)
        compose.onNodeWithTag("defaultPlayerPresetName").assertDoesNotExist()
        customize("defaultPlayerPreset-user-reading")
        compose.runOnIdle {
            assertEquals(
                listOf(minimalId to before.replacementEpoch, custom to before.replacementEpoch),
                customizationTargets
            )
            assertTrue(submissions.isEmpty())
        }
        assertEquals(before, awaitWritable())
        row("defaultPlayerPreset-builtIn-default").assertIsSelected()
    }

    @Test
    fun renameDuplicateAndDeleteRespectTheirSelectionContracts() {
        runBlocking {
            assertTrue(presets.copyAndSelect(minimalId, "reading", "Reading") is DefaultPlayerPresetWriteResult.Success)
        }
        val catalog = awaitWritable()
        showManager()
        val created = catalog.catalog.state.customPresets.single()
        assertEquals(minimalId.preset.configurationSnapshot(), created.configuration)
        assertEquals(created.identity, catalog.catalog.state.selectedIdentity)

        val createdTag = "defaultPlayerPreset-user-${created.identity.id}"
        openMenu(createdTag)
        compose.onNodeWithText(text(R.string.default_player_presets_customize)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.default_player_presets_rename)).performClick()
        enterAndConfirm("READING")
        awaitWritable { it.customPresets.singleOrNull()?.name == "READING" }
        menu(createdTag, R.string.default_player_presets_duplicate)
        enterAndConfirm("Reading copy")
        val duplicated = awaitWritable { it.customPresets.size == 2 }.catalog.state
        val copy = duplicated.customPresets.last()
        assertEquals(created.configuration, copy.configuration)
        assertEquals(created.identity, duplicated.selectedIdentity)

        menu("defaultPlayerPreset-user-${copy.identity.id}", R.string.default_player_presets_delete)
        confirm()
        assertEquals(created.identity, awaitWritable { it.customPresets.size == 1 }.catalog.state.selectedIdentity)
        menu(createdTag, R.string.default_player_presets_delete)
        compose.onNodeWithText(text(R.string.default_player_presets_delete_active_message,
            "READING", text(R.string.modern_choice_default))).assertIsDisplayed()
        confirm()
        assertEquals(defaultId, awaitWritable { it.customPresets.isEmpty() }.catalog.state.selectedIdentity)
    }

    @Test
    fun nameValidationAndFailedPersistenceKeepInputAvailableWithoutOptimisticSelection() {
        runBlocking { presets.copyAndSelect(defaultId, "saved", "Saved") }
        showManager()
        listItem("defaultPlayerPresetCreate").performClick()
        enterAndConfirm(" ")
        awaitMessage(R.string.default_player_presets_name_blank)
        enterAndConfirm(" SAVED ")
        awaitMessage(R.string.default_player_presets_name_duplicate)
        enterAndConfirm(" ${text(R.string.modern_choice_default)} ")
        awaitMessage(R.string.default_player_presets_name_builtin)

        compose.runOnIdle { failNextOperation = true }
        enterAndConfirm("Retry this")
        awaitMessage(R.string.default_player_presets_write_failed)
        compose.onNodeWithTag("defaultPlayerPresetName").assertTextContains("Retry this")
        assertEquals(User("saved"), awaitWritable().catalog.state.selectedIdentity)
        confirm()
        val successful = awaitWritable { it.customPresets.size == 2 }.catalog.state
        assertEquals(successful.customPresets.last().identity, successful.selectedIdentity)
    }

    @Test
    fun replacementClosesObsoleteDialogAndReadOnlyDoesNotExposeWritableSelection() {
        runBlocking {
            assertTrue(presets.duplicate(defaultId, "archived", "Archived") is DefaultPlayerPresetWriteResult.Success)
        }
        val initialized = awaitWritable()
        showManager()
        listItem("defaultPlayerPresetCreate").performClick()
        compose.onNodeWithTag("defaultPlayerPresetName").performTextReplacement("Stale draft")
        compose.runOnIdle { storageOverride = initialized.copy(replacementEpoch = initialized.replacementEpoch + 1) }
        compose.onNodeWithTag("defaultPlayerPresetName").assertDoesNotExist()
        compose.runOnIdle { assertTrue(submissions.isEmpty()) }

        compose.runOnIdle {
            storageOverride = DefaultPlayerPresetStorage.ReadOnly(
                DefaultPlayerPresetStorage.Reason.LOSSY_RECOVERY, safeState = initialized.catalog.state
            )
        }
        compose.onNodeWithText(text(R.string.default_player_presets_read_only)).assertIsDisplayed()
        row("defaultPlayerPreset-builtIn-default").assertIsNotEnabled().assertIsNotSelected()
        row("defaultPlayerPreset-user-archived").assertIsNotEnabled()
        compose.onNodeWithTag("defaultPlayerPreset-user-archived-customize").assertDoesNotExist()
        listItem("defaultPlayerPresetCreate").assertIsNotEnabled()
        assertEquals(defaultId, awaitWritable().catalog.state.selectedIdentity)
    }

    private fun showManager(maxWidth: Dp? = null, fontScale: Float? = null) {
        compose.setContent {
            val storage by presets.storage.collectAsState(initial = null)
            val visibleStorage = storageOverride ?: storage
            SideEffect { renderedStorage = visibleStorage }
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale ?: density.fontScale)) {
                MaterialTheme {
                    DefaultPlayerPresetManagementScreen(
                        storage = visibleStorage,
                        onOperation = { action, epoch ->
                            submissions += action
                            if (failNextOperation) {
                                failNextOperation = false
                                DefaultPlayerPresetWriteResult.StorageFailed(IOException("test storage failure"))
                            } else {
                                presets.applyManagementAction(action, epoch)
                            }
                        },
                        onCustomize = { id, epoch -> customizationTargets += id to epoch },
                        onBackClick = {},
                        modifier = maxWidth?.let { Modifier.widthIn(max = it) } ?: Modifier
                    )
                }
            }
        }
        managerMounted = true
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasTestTag("defaultPlayerPresetList")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun listItem(tag: String) = compose.onNodeWithTag("defaultPlayerPresetList")
        .performScrollToNode(hasTestTag(tag)).let { compose.onNodeWithTag(tag) }

    private fun row(tag: String) = listItem(tag).assertIsDisplayed()

    private fun findListText(res: Int) {
        compose.onNodeWithTag("defaultPlayerPresetList").performScrollToNode(hasText(text(res)))
        compose.onNodeWithText(text(res)).assertIsDisplayed()
    }

    private fun customize(rowTag: String) {
        listItem("$rowTag-customize")
            .assert(hasContentDescription(text(R.string.default_player_presets_customize))).performClick()
    }

    private fun openMenu(rowTag: String) {
        val actionTag = "$rowTag-actions"
        listItem(actionTag)
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasTestTag(actionTag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(actionTag).performClick()
    }

    private fun menu(rowTag: String, choice: Int) {
        openMenu(rowTag)
        compose.onNodeWithText(text(choice)).performClick()
    }

    private fun enterAndConfirm(name: String) {
        compose.onNodeWithTag("defaultPlayerPresetName").performTextReplacement(name)
        confirm()
    }

    private fun confirm() {
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasTestTag("defaultPlayerPresetConfirm") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("defaultPlayerPresetConfirm").performClick()
    }

    private fun awaitMessage(res: Int) {
        val message = text(res)
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasText(message)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(message).assertIsDisplayed()
    }

    private fun awaitWritable(
        predicate: (DefaultPlayerPresetState) -> Boolean = { true }
    ): DefaultPlayerPresetStorage.Writable = runBlocking {
        withTimeout(5_000) {
            presets.storage.filterIsInstance<DefaultPlayerPresetStorage.Writable>()
                .first { predicate(it.catalog.state) }
        }
    }.also { writable ->
        if (managerMounted) compose.waitUntil(timeoutMillis = 5_000) {
            compose.runOnIdle { storageOverride != null || renderedStorage == writable }
        }
    }

    private fun text(res: Int, vararg args: Any) = compose.activity.getString(res, *args)
}
