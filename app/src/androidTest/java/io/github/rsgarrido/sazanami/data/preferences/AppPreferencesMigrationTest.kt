package io.github.rsgarrido.sazanami.data.preferences

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.rsgarrido.sazanami.data.PlayerTheme
import io.github.rsgarrido.sazanami.data.PlaylistPickerSort
import io.github.rsgarrido.sazanami.data.TabletLandscapeTheme
import androidx.datastore.preferences.preferencesDataStoreFile
import io.github.rsgarrido.sazanami.data.FolderSelection
import io.github.rsgarrido.sazanami.data.FolderSelectionMode
import io.github.rsgarrido.sazanami.player.replaygain.ReplayGainMode
import io.github.rsgarrido.sazanami.player.audio.AudioOffloadPreference
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerBuiltInPreset
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerPresetIdentity.BuiltIn
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerPresetIdentity.User
import io.github.rsgarrido.sazanami.ui.library.LibraryViewCategory
import io.github.rsgarrido.sazanami.ui.library.LibraryViewMode
import io.github.rsgarrido.sazanami.ui.library.LibraryViewOption
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPresetEditorCommit
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkTransitionStyle
import io.github.rsgarrido.sazanami.ui.player.modern.ModernSeekbarStyle
import io.github.rsgarrido.sazanami.ui.player.modern.ModernLandscapeLayout
import io.github.rsgarrido.sazanami.ui.player.modern.ModernAppearanceChoice
import io.github.rsgarrido.sazanami.ui.player.modern.ModernAppearancePreset
import io.github.rsgarrido.sazanami.ui.player.modern.ModernPlayerAppearance
import io.github.rsgarrido.sazanami.data.backup.BackupPreferences
import io.github.rsgarrido.sazanami.data.backup.toModernAppearanceState
import io.github.rsgarrido.sazanami.ui.player.theme.PlayerThemeTokenOverrides
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppPreferencesMigrationTest {
    @Test
    fun explicitPlaylistPresentationPersistsAndOlderRestoreClearsIt() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val filename = "playlist_presentation_${System.nanoTime()}"
        val writer = SupervisorJob()
        val reader = SupervisorJob()
        try {
            val repository = AppPreferencesRepository.create(
                context, CoroutineScope(writer + Dispatchers.IO), filename, emptyList()
            )
            repository.setLibraryView(LibraryViewCategory.SONGS, LibraryViewMode.GRID, 3)
            repository.setPlaylistPresentation(LibraryViewOption.COMPACT_LIST)
            repository.setPlaylistPresentation(LibraryViewOption.GRID_2)
            writer.cancelAndJoin()

            val reopened = AppPreferencesRepository.create(
                context, CoroutineScope(reader + Dispatchers.IO), filename, emptyList()
            )
            val saved = withTimeout(5_000) { reopened.awaitLoadedState() }
            assertEquals(LibraryViewOption.GRID_2, saved.playlistPresentation)
            assertEquals(LibraryViewMode.GRID, saved.songsViewMode)
            assertEquals(3, saved.songsGridColumnCount)

            // Session 4E stores the active grid but has no separate remembered preference.
            reopened.replaceAll(saved.copy(rememberedPlaylistGrid = null))
            reopened.setPlaylistPresentation(LibraryViewOption.COMPACT_LIST)
            val compact = withTimeout(5_000) {
                reopened.state.first { it.playlistPresentation == LibraryViewOption.COMPACT_LIST }
            }
            assertEquals(LibraryViewOption.GRID_2, compact.rememberedPlaylistGrid)
            reopened.setPlaylistPresentation(LibraryViewOption.ADAPTIVE_GRID)
            val automatic = withTimeout(5_000) {
                reopened.state.first { it.playlistPresentation == LibraryViewOption.ADAPTIVE_GRID }
            }
            assertEquals(LibraryViewOption.ADAPTIVE_GRID, automatic.rememberedPlaylistGrid)
            reopened.replaceAll(compact)
            val restoredCompact = withTimeout(5_000) {
                reopened.state.first { it.playlistPresentation == LibraryViewOption.COMPACT_LIST }
            }
            assertEquals(LibraryViewOption.GRID_2, restoredCompact.rememberedPlaylistGrid)

            // An older backup supplies the legacy view and column count only.
            reopened.replaceAll(saved.copy(playlistPresentation = null, rememberedPlaylistGrid = null))
            val restored = withTimeout(5_000) { reopened.state.first { it.isLoaded && it.playlistPresentation == null } }
            assertEquals(2, restored.playlistsGridColumnCount)
            assertEquals(null, restored.rememberedPlaylistGrid)
            assertEquals(LibraryViewOption.ADAPTIVE_GRID,
                LibraryViewOption.playlistFromStorage(null, restored.playlistsViewMode))
            assertEquals(3, restored.songsGridColumnCount)
        } finally {
            writer.cancelAndJoin()
            reader.cancelAndJoin()
            context.preferencesDataStoreFile(filename).delete()
        }
    }

    @Test
    fun playlistPickerSortPersistsIndependentlyFromLibraryViewPreferences() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val filename = "playlist_picker_sort_${System.nanoTime()}"
        val writer = SupervisorJob()
        val reader = SupervisorJob()
        try {
            val repository = AppPreferencesRepository.create(
                context, CoroutineScope(writer + Dispatchers.IO), filename, emptyList()
            )
            assertEquals(
                PlaylistPickerSort.RECENTLY_MODIFIED,
                withTimeout(5_000) { repository.awaitLoadedState() }.playlistPickerSort
            )
            repository.setLibraryView(LibraryViewCategory.PLAYLISTS, LibraryViewMode.GRID, 3)
            repository.setPlaylistPickerSort(PlaylistPickerSort.NAME_DESCENDING)
            writer.cancelAndJoin()

            val reopened = AppPreferencesRepository.create(
                context, CoroutineScope(reader + Dispatchers.IO), filename, emptyList()
            )
            val restored = withTimeout(5_000) { reopened.awaitLoadedState() }
            assertEquals(PlaylistPickerSort.NAME_DESCENDING, restored.playlistPickerSort)
            assertEquals(LibraryViewMode.GRID, restored.playlistsViewMode)
            assertEquals(3, restored.playlistsGridColumnCount)
            assertEquals(
                PlaylistPickerSort.RECENTLY_MODIFIED,
                decodeAppPreferences(mutablePreferencesOf(stringPreferencesKey("playlist_picker_sort") to "unknown"))
                    .playlistPickerSort
            )
        } finally {
            writer.cancelAndJoin()
            reader.cancelAndJoin()
            context.preferencesDataStoreFile(filename).delete()
        }
    }

    @Test
    fun tabletLandscapePreferencePersistsAcrossReopenWithoutReplacingNormalThemeOrColors() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val filename = "tablet_landscape_theme_" + System.nanoTime() + ".preferences_pb"
        val firstJob = SupervisorJob()
        val reopenedJob = SupervisorJob()
        val overrides = PlayerThemeTokenOverrides(shellColor = Color(0xFF123456), accentColor = Color(0xFF456789))
        try {
            val repository = AppPreferencesRepository.create(context, CoroutineScope(firstJob + Dispatchers.IO), filename, emptyList())
            assertEquals(TabletLandscapeTheme.NORMAL_PLAYER, withTimeout(5_000) { repository.awaitLoadedState() }.tabletLandscapeTheme)
            repository.setSelectedPlayerTheme(PlayerTheme.CLASSIC_WHEEL)
            repository.setThemeTokenOverrides(PlayerTheme.CLASSIC_WHEEL, overrides)
            repository.setTabletLandscapeTheme(TabletLandscapeTheme.POCKET_ADVANCE)
            val selected = withTimeout(5_000) { repository.state.firstMatching {
                it.tabletLandscapeTheme == TabletLandscapeTheme.POCKET_ADVANCE &&
                    it.playerThemeTokenOverrides[PlayerTheme.CLASSIC_WHEEL] == overrides
            } }
            assertEquals(PlayerTheme.CLASSIC_WHEEL, selected.selectedPlayerTheme)
            repository.setSelectedPlayerTheme(PlayerTheme.POCKET_CASSETTE)
            withTimeout(5_000) { repository.state.firstMatching { it.selectedPlayerTheme == PlayerTheme.POCKET_CASSETTE } }
            firstJob.cancelAndJoin()

            val reopened = AppPreferencesRepository.create(context, CoroutineScope(reopenedJob + Dispatchers.IO), filename, emptyList())
            // The first loaded snapshot already contains both durable selections.
            val restored = withTimeout(5_000) { reopened.awaitLoadedState() }
            assertEquals(TabletLandscapeTheme.POCKET_ADVANCE, restored.tabletLandscapeTheme)
            assertEquals(PlayerTheme.POCKET_CASSETTE, restored.selectedPlayerTheme)
            assertEquals(overrides, restored.playerThemeTokenOverrides[PlayerTheme.CLASSIC_WHEEL])
            reopened.setTabletLandscapeTheme(TabletLandscapeTheme.NORMAL_PLAYER)
            val disabled = withTimeout(5_000) { reopened.state.firstMatching { it.tabletLandscapeTheme == TabletLandscapeTheme.NORMAL_PLAYER } }
            assertEquals(PlayerTheme.POCKET_CASSETTE, disabled.selectedPlayerTheme)
            assertEquals(restored.playerThemeTokenOverrides, disabled.playerThemeTokenOverrides)
        } finally {
            firstJob.cancelAndJoin()
            reopenedJob.cancelAndJoin()
            context.preferencesDataStoreFile(filename).delete()
        }
    }

    @Test
    fun replacementRestoresLandscapeChoiceAndOlderDefaultsWhileThemeResetsRemainIndependent() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val filename = "tablet_landscape_replace_" + System.nanoTime() + ".preferences_pb"
        val job = SupervisorJob()
        try {
            val repository = AppPreferencesRepository.create(context, CoroutineScope(job + Dispatchers.IO), filename, emptyList())
            withTimeout(5_000) { repository.awaitLoadedState() }
            val overrides = PlayerThemeTokenOverrides(shellColor = Color(0xFF876543))
            val restored = AppPreferencesState(selectedPlayerTheme = PlayerTheme.POCKET_CASSETTE,
                tabletLandscapeTheme = TabletLandscapeTheme.POCKET_ADVANCE,
                playerThemeTokenOverrides = mapOf(PlayerTheme.POCKET_CASSETTE to overrides))
            repository.replaceAll(restored)
            val selected = withTimeout(5_000) { repository.state.firstMatching { it.tabletLandscapeTheme == TabletLandscapeTheme.POCKET_ADVANCE } }
            assertEquals(restored.selectedPlayerTheme, selected.selectedPlayerTheme)
            assertEquals(restored.playerThemeTokenOverrides, selected.playerThemeTokenOverrides)
            val minimal = BuiltIn(DefaultPlayerBuiltInPreset.MINIMAL)
            assertTrue(repository.defaultPlayerPresets.select(minimal) is DefaultPlayerPresetWriteResult.Success)
            withTimeout(5_000) { repository.state.firstMatching { it.activeModernAppearanceChoice == ModernAppearanceChoice.MINIMAL } }
            val target = User("tablet-test")
            assertTrue(repository.defaultPlayerPresets.copyAndSelect(minimal, target.id, "Tablet preset")
                is DefaultPlayerPresetWriteResult.Success)
            withTimeout(5_000) { repository.state.firstMatching {
                it.activeModernAppearanceChoice == ModernAppearanceChoice.MY_PLAYER &&
                    it.modernPlayerAppearance == ModernAppearancePreset.MINIMAL.appearance()
            } }
            val catalog = repository.defaultPlayerPresets.storage.first() as DefaultPlayerPresetStorage.Writable
            val original = checkNotNull(catalog.catalog.state.resolve(target)).configuration
            assertTrue(repository.defaultPlayerPresets.commitEditor(DefaultPlayerPresetEditorCommit(
                sourceId = target,
                original = original,
                replacementEpoch = catalog.replacementEpoch,
                working = original.copy(appearance = ModernPlayerAppearance.Default),
                operation = DefaultPlayerPresetEditorCommit.Operation.Apply
            )) is DefaultPlayerPresetWriteResult.Success)
            val reset = withTimeout(5_000) { repository.state.firstMatching {
                it.modernPlayerAppearance == ModernPlayerAppearance.Default
            } }
            assertEquals(TabletLandscapeTheme.POCKET_ADVANCE, reset.tabletLandscapeTheme)
            assertEquals(restored.playerThemeTokenOverrides, reset.playerThemeTokenOverrides)
            repository.replaceAll(restored.copy(tabletLandscapeTheme = TabletLandscapeTheme.NORMAL_PLAYER))
            val oldDefault = withTimeout(5_000) { repository.state.firstMatching { it.tabletLandscapeTheme == TabletLandscapeTheme.NORMAL_PLAYER } }
            assertEquals(restored.selectedPlayerTheme, oldDefault.selectedPlayerTheme)
            assertEquals(restored.playerThemeTokenOverrides, oldDefault.playerThemeTokenOverrides)
        } finally {
            job.cancelAndJoin()
            context.preferencesDataStoreFile(filename).delete()
        }
    }

    @Test
    fun landscapeLayoutPersistsAcrossReopenAndFullRestoreWithoutChangingAppearanceChoice() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val filename = "landscape_layout_${System.nanoTime()}.preferences_pb"
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        val repository = AppPreferencesRepository.create(context, scope, filename, emptyList())
        try {
            assertEquals(ModernLandscapeLayout.BALANCED, repository.awaitLoadedState().modernLandscapeLayout)
            repository.selectModernAppearanceChoice(ModernAppearanceChoice.MINIMAL)
            repository.setModernLandscapeLayout(ModernLandscapeLayout.WIDE_WAVEFORM)
            val selected = withTimeout(5_000) { repository.state.firstMatching {
                it.modernLandscapeLayout == ModernLandscapeLayout.WIDE_WAVEFORM &&
                    it.activeModernAppearanceChoice == ModernAppearanceChoice.MINIMAL
            } }
            assertEquals(ModernAppearanceChoice.MINIMAL, selected.activeModernAppearanceChoice)
            repository.resetModernPlayerAppearance()
            val reset = withTimeout(5_000) { repository.state.firstMatching {
                it.activeModernAppearanceChoice == ModernAppearanceChoice.MY_PLAYER
            } }
            assertEquals(ModernLandscapeLayout.WIDE_WAVEFORM, reset.modernLandscapeLayout)
        } finally {
            job.cancelAndJoin()
        }
        val reopenedJob = SupervisorJob()
        val reopened = AppPreferencesRepository.create(context, CoroutineScope(reopenedJob + Dispatchers.IO), filename, emptyList())
        try {
            assertEquals(ModernLandscapeLayout.WIDE_WAVEFORM, reopened.awaitLoadedState().modernLandscapeLayout)
            // Full replacement uses the real repository path, including clearing previous keys.
            reopened.replaceAll(BackupPreferences().toModernAppearanceState())
            withTimeout(5_000) { reopened.state.firstMatching { it.modernLandscapeLayout == ModernLandscapeLayout.BALANCED } }
            reopened.replaceAll(BackupPreferences(modernLandscapeLayout = "wide_waveform",
                modernActiveAppearanceChoice = "COLORFUL").toModernAppearanceState())
            val restored = withTimeout(5_000) { reopened.state.firstMatching {
                it.modernLandscapeLayout == ModernLandscapeLayout.WIDE_WAVEFORM
            } }
            assertEquals(ModernAppearanceChoice.COLORFUL, restored.activeModernAppearanceChoice)
        } finally {
            reopenedJob.cancelAndJoin()
        }
    }

    @Test
    fun appAppearancePersistsAndPropagatesEveryChoice() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repository = AppPreferencesRepository.create(
            context = context,
            scope = scope,
            dataStoreFileName = "app_appearance_${System.nanoTime()}.preferences_pb",
            legacyStores = emptyList()
        )

        assertEquals(AppAppearance.DARK, repository.awaitLoadedState().appAppearance)
        AppAppearance.entries.forEach { appearance ->
            repository.setAppAppearance(appearance)
            val updated = withTimeout(5_000) {
                repository.state.firstMatching { it.appAppearance == appearance }
            }
            assertEquals(appearance, updated.appAppearance)
        }
        scope.cancel()
    }

    @Test
    fun notCountedVisibilityDefaultsOffAndRoundTrips() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repository = AppPreferencesRepository.create(
            context = context,
            scope = scope,
            dataStoreFileName =
                "not_counted_visibility_${System.nanoTime()}.preferences_pb",
            legacyStores = emptyList()
        )

        assertFalse(withTimeout(5_000) { repository.awaitLoadedState() }.showNotCountedPlays)

        repository.setShowNotCountedPlays(true)
        assertTrue(withTimeout(5_000) {
            repository.state.firstMatching { it.showNotCountedPlays }
        }.showNotCountedPlays)

        repository.setShowNotCountedPlays(false)
        assertFalse(withTimeout(5_000) {
            repository.state.firstMatching { !it.showNotCountedPlays }
        }.showNotCountedPlays)
        scope.cancel()
    }

    @Test
    fun confirmingMultipleInitialRootsPersistsTheExplicitSelection() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val suffix = System.nanoTime().toString()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repository = AppPreferencesRepository.create(
            context = context,
            scope = scope,
            dataStoreFileName = "initial_multiple_folder_selection_$suffix.preferences_pb",
            legacyStores = emptyList()
        )
        val selectedRoots = setOf(
            "/storage/emulated/0/Music",
            "/storage/emulated/0/Download",
            "/storage/1234-5678/My Collection"
        )

        repository.saveInitialLibraryFolderSelection(
            FolderSelection(FolderSelectionMode.CUSTOM, selectedRoots)
        )
        val confirmed = withTimeout(5_000) {
            repository.state.firstMatching { it.selectedLibraryFolders == selectedRoots }
        }

        assertEquals(selectedRoots, confirmed.selectedLibraryFolders)
        scope.cancel()
    }

    @Test
    fun savingInitialEmptyFolderSelectionPreservesItsExplicitCustomMode() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val suffix = System.nanoTime().toString()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repository = AppPreferencesRepository.create(
            context = context,
            scope = scope,
            dataStoreFileName = "initial_folder_selection_$suffix.preferences_pb",
            legacyStores = emptyList()
        )

        repository.saveInitialLibraryFolderSelection(
            FolderSelection(FolderSelectionMode.CUSTOM, emptySet())
        )
        val confirmed = withTimeout(5_000) {
            repository.state.firstMatching {
                it.folderSelectionMode == FolderSelectionMode.CUSTOM
            }
        }

        assertEquals(FolderSelectionMode.CUSTOM, confirmed.folderSelectionMode)
        assertTrue(confirmed.selectedLibraryFolders.isEmpty())
        scope.cancel()
    }

    @Test
    fun existingDataStoreValueWinsOverLegacyValue() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storeName = "existing_value_wins_${System.nanoTime()}"
        context.getSharedPreferences(storeName, Context.MODE_PRIVATE).edit()
            .putString("selected_player_theme", PlayerTheme.RETRO_RACK.id)
            .commit()
        val key = stringPreferencesKey("selected_player_theme")
        val currentData = mutablePreferencesOf(key to PlayerTheme.POCKET_FLIP.id)

        val migrated = SharedPreferencesMigration(context, storeName).migrate(currentData)

        assertEquals(PlayerTheme.POCKET_FLIP.id, migrated[key])
    }

    @Test
    fun legacyStoresMigrateAndDataStoreBecomesTheSingleSourceOfTruth() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val suffix = System.nanoTime().toString()
        val dataStoreFile = "app_preferences_migration_test_$suffix.preferences_pb"
        val legacyStores = legacyStoreNames("migration_$suffix")
        seedLegacyPreferences(context, legacyStores)
        val firstScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repository = AppPreferencesRepository.create(
            context = context,
            scope = firstScope,
            dataStoreFileName = dataStoreFile,
            legacyStores = legacyStores
        )

        val migrated = withTimeout(5_000) { repository.awaitLoadedState() }
        assertEquals(PlayerTheme.RETRO_RACK, migrated.selectedPlayerTheme)
        assertEquals(ModernArtworkTransitionStyle.SLIDE, migrated.modernArtworkTransitionStyle)
        assertEquals(ModernSeekbarStyle.THICK_CAPSULE, migrated.modernSeekbarStyle)
        assertEquals(ReplayGainMode.TRACK, migrated.replayGainMode)
        assertEquals(AudioOffloadPreference.DISABLED, migrated.audioOffloadPreference)
        assertEquals(setOf("Music", "Podcasts"), migrated.selectedLibraryFolders)
        val failedMarkerWrite = runCatching {
            repository.consumeLegacyInitialLibraryFolderSelectionCompletion { hadLegacyCompletion ->
                assertTrue(hadLegacyCompletion)
                error("Simulated failure to write the installation marker")
            }
        }
        assertTrue(failedMarkerWrite.exceptionOrNull() is IllegalStateException)
        assertTrue(repository.consumeLegacyInitialLibraryFolderSelectionCompletion())
        assertFalse(repository.consumeLegacyInitialLibraryFolderSelectionCompletion())
        assertEquals(LibraryViewMode.GRID, migrated.songsViewMode)
        assertEquals(4, migrated.songsGridColumnCount)
        assertEquals(
            Color(0xFF123456.toInt()),
            migrated.playerThemeTokenOverrides[PlayerTheme.RETRO_RACK]?.accentColor
        )

        repository.setSelectedPlayerTheme(PlayerTheme.POCKET_FLIP)
        repository.setLibraryView(LibraryViewCategory.SONGS, LibraryViewMode.GRID, 99)
        repository.setThemeTokenOverrides(
            PlayerTheme.RETRO_RACK,
            PlayerThemeTokenOverrides(accentColor = Color(0xFFA1B2C3.toInt()))
        )
        repeat(20) { index ->
            repository.setModernSeekbarStyle(
                if (index == 19) ModernSeekbarStyle.SEGMENTED else ModernSeekbarStyle.SLIM_LINE
            )
            repository.setAudioOffloadPreference(
                if (index == 19) {
                    AudioOffloadPreference.AUTOMATIC
                } else {
                    AudioOffloadPreference.DISABLED
                }
            )
        }
        val updated = withTimeout(5_000) {
            repository.state.firstMatching {
                it.selectedPlayerTheme == PlayerTheme.POCKET_FLIP &&
                    it.modernSeekbarStyle == ModernSeekbarStyle.SEGMENTED &&
                    it.audioOffloadPreference == AudioOffloadPreference.AUTOMATIC
            }
        }
        assertEquals(2, updated.songsGridColumnCount)
        assertEquals(
            Color(0xFFA1B2C3.toInt()),
            updated.playerThemeTokenOverrides[PlayerTheme.RETRO_RACK]?.accentColor
        )
        firstScope.cancel()
    }

    private fun seedLegacyPreferences(context: Context, stores: List<String>) {
        context.getSharedPreferences(stores[0], Context.MODE_PRIVATE).edit()
            .putString("selected_player_theme", PlayerTheme.RETRO_RACK.id).commit()
        context.getSharedPreferences(stores[1], Context.MODE_PRIVATE).edit()
            .putString("artwork_transition_style", "parallax")
            .putString("seekbar_style", "thick_capsule").commit()
        context.getSharedPreferences(stores[2], Context.MODE_PRIVATE).edit()
            .putString("replay_gain_mode", ReplayGainMode.TRACK.name).commit()
        context.getSharedPreferences(stores[3], Context.MODE_PRIVATE).edit()
            .putStringSet("selected_folders", setOf("Music", "Podcasts"))
            .putBoolean("initial_library_folder_selection_completed", true).commit()
        context.getSharedPreferences(stores[4], Context.MODE_PRIVATE).edit()
            .putString("songs_view_mode", "grid")
            .putInt("songs_view_mode_columns", 4).commit()
        context.getSharedPreferences(stores[5], Context.MODE_PRIVATE).edit()
            .putString("retro_rack.accent", "#FF123456").commit()
    }

    private fun legacyStoreNames(prefix: String): List<String> = listOf(
        "${prefix}_player_theme",
        "${prefix}_modern_player",
        "${prefix}_replay_gain",
        "${prefix}_library",
        "${prefix}_library_view",
        "${prefix}_theme_tokens"
    )
}

private suspend fun kotlinx.coroutines.flow.StateFlow<AppPreferencesState>.firstMatching(
    predicate: (AppPreferencesState) -> Boolean
): AppPreferencesState = first(predicate)
