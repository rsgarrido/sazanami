package io.github.rsgarrido.sazanami.ui

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.test.espresso.Espresso
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.controller.PlaybackQueueCardUiState
import io.github.rsgarrido.sazanami.controller.PlaybackQueueHubUiState
import io.github.rsgarrido.sazanami.data.Playlist
import io.github.rsgarrido.sazanami.data.PlaylistAdditionResult
import io.github.rsgarrido.sazanami.data.PlaylistDestinationAddition
import io.github.rsgarrido.sazanami.data.PlaylistFolder
import io.github.rsgarrido.sazanami.data.PlaylistPickerSort
import io.github.rsgarrido.sazanami.data.PlaylistType
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.ui.player.NowPlayingMoreDialogTag
import io.github.rsgarrido.sazanami.ui.player.rememberNowPlayingMoreActionDispatcher
import io.github.rsgarrido.sazanami.ui.player.rememberNowPlayingWorkflowOpeners
import io.github.rsgarrido.sazanami.ui.playlist.playlistLazyListKey
import io.github.rsgarrido.sazanami.ui.playlist.playlistPickerNameComparator
import io.github.rsgarrido.sazanami.ui.playlist.LocalPlaylistAdditions
import io.github.rsgarrido.sazanami.ui.playlist.PlaylistAdditionSource
import io.github.rsgarrido.sazanami.ui.playlist.PlaylistAdditions
import io.github.rsgarrido.sazanami.ui.playlist.PlaylistAddSongsScreen
import io.github.rsgarrido.sazanami.ui.playlist.committedPlaylistAdditionMessage
import io.github.rsgarrido.sazanami.ui.playlist.rememberPlaylistSnackbarActions
import io.github.rsgarrido.sazanami.ui.ratings.LocalSongRatingUi
import io.github.rsgarrido.sazanami.ui.ratings.SongRatingUiEnvironment
import io.github.rsgarrido.sazanami.ui.state.SLEEP_TIMER_OPTIONS_MINUTES
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class MusicTransientOverlaysTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun moreMountsForItsCapturedTargetAndBackRestoresUnderlyingInput() {
        val fixture = fixture()
        composeRule.setContent { fixture.Content() }
        composeRule.onNodeWithTag(NowPlayingMoreDialogTag).assertDoesNotExist()
        composeRule.runOnIdle { fixture.overlays.openNowPlayingMore(fixture.first) }
        composeRule.onNodeWithTag(NowPlayingMoreDialogTag).assertExists()
        composeRule.onNodeWithTag(PlayerActionTag).assertDoesNotExist()
        Espresso.pressBack()
        composeRule.onNodeWithTag(NowPlayingMoreDialogTag).assertDoesNotExist()
        composeRule.onNodeWithTag(PlayerActionTag).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("more-dismiss"), fixture.calls)
            assertEquals(1, fixture.playerClicks)
            assertNull(fixture.overlays.nowPlayingMoreTarget)
        }
    }

    @Test
    fun moreReplacesItselfWithTheExistingPickerAndKeepsTheSelectedSong() {
        val fixture = fixture()
        composeRule.setContent { fixture.Content() }
        composeRule.runOnIdle { fixture.overlays.openNowPlayingMore(fixture.first) }
        composeRule.onNodeWithText(text(R.string.library_song_add_to_playlist)).performClick()
        composeRule.onNodeWithTag(NowPlayingMoreDialogTag).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.playlist_add_to_title)).assertExists()
        composeRule.runOnIdle {
            assertSame(fixture.first, fixture.singleTarget.value)
            fixture.current.value = fixture.second
        }
        val destination = awaitPlaylistDestination(fixture.playlists.value.single().name)
        composeRule.onNode(destination).assertIsOff()
        pickerAction(text(R.string.playlist_picker_confirm_empty)).assertIsNotEnabled()
        composeRule.onNode(destination).performClick().assertIsOn()
        composeRule.onNodeWithText(quantity(R.plurals.playlist_picker_selected_destinations, 1)).assertExists()
        composeRule.runOnIdle { assertTrue(fixture.submitted.isEmpty()) }
        pickerAction(quantity(R.plurals.playlist_picker_confirm_destinations, 1)).performClick()
        composeRule.runOnIdle {
            assertSame(fixture.first, fixture.added.single().songs.single())
            assertNull(fixture.singleTarget.value)
            assertEquals(listOf("playlist-open", "add-single", "single-dismiss"), fixture.calls)
        }
    }

    @Test
    fun moreSleepTimerReplacementDismissesMoreBeforeTheTimerOpens() {
        val fixture = fixture()
        composeRule.setContent { fixture.Content() }
        composeRule.runOnIdle { fixture.overlays.openNowPlayingMore(fixture.first) }
        composeRule.onNodeWithContentDescription(text(R.string.sleep_timer_title)).performClick()
        composeRule.onNodeWithTag(NowPlayingMoreDialogTag).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.sleep_timer_title)).assertExists()
        composeRule.runOnIdle {
            assertEquals(listOf("timer-open"), fixture.calls)
            assertTrue(fixture.overlays.isSleepTimerDialogVisible.value)
            assertNull(fixture.overlays.nowPlayingMoreTarget)
        }
    }

    @Test
    fun upNextUsesTheExistingQueueAndDismissalCallbacks() {
        val fixture = fixture()
        composeRule.setContent { fixture.Content() }
        composeRule.runOnIdle { fixture.overlays.isExpandedUpNextSheetVisible.value = true }
        composeRule.onNodeWithText(fixture.second.title).assertExists()
        composeRule.onNodeWithContentDescription(text(R.string.queue_remove_named, fixture.second.title)).performClick()
        composeRule.onNodeWithContentDescription(text(R.string.queue_back)).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("remove-index:0", "up-next-dismiss"), fixture.calls)
            assertFalse(fixture.overlays.isExpandedUpNextSheetVisible.value)
        }
        composeRule.onNodeWithTag(PlayerActionTag).performClick()
        composeRule.runOnIdle { assertEquals(1, fixture.playerClicks) }
    }

    @Test
    fun queueHubUsesLatestCardsAndForwardsSelectSwitchCreateAndDismiss() {
        val fixture = fixture()
        composeRule.setContent { fixture.Content() }
        val latestQueueName = "Updated saved queue"
        composeRule.runOnIdle {
            fixture.queueState.value = fixture.queueState.value.copy(
                queues = fixture.queueState.value.queues.map {
                    if (it.queueId == "B") it.copy(name = latestQueueName) else it
                }
            )
            fixture.overlays.isQueueHubVisible.value = true
        }
        composeRule.onNodeWithText("Saved queue", useUnmergedTree = true).assertDoesNotExist()
        // Click the title itself; the merged card's center can hit its nested overflow button.
        composeRule.onNodeWithText(latestQueueName, useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("select:B"), fixture.calls)
            assertEquals("B", fixture.queueState.value.selectedQueueId)
            assertTrue(fixture.queueState.value.queues.single { it.queueId == "B" }.isSelected)
            assertEquals("A", fixture.queueState.value.activeQueueId)
        }
        composeRule.onNodeWithText(text(R.string.queue_hub_switch)).performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithContentDescription(text(R.string.queue_hub_new_from_current)).performClick()
        composeRule.onNodeWithContentDescription(text(R.string.queue_hub_close)).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("select:B", "switch", "create-queue", "queue-hub-dismiss", "clear-undo"), fixture.calls)
            assertEquals("B", fixture.queueState.value.selectedQueueId)
            assertFalse(fixture.overlays.isQueueHubVisible.value)
        }
    }

    @Test
    fun playlistCreationRetainsFolderContextAndCallsCreateBeforeDismissal() {
        val fixture = fixture()
        composeRule.setContent { fixture.Content() }
        composeRule.runOnIdle {
            fixture.folderId.value = 42L
            fixture.overlays.isCreatePlaylistDialogVisible.value = true
        }
        composeRule.onNode(hasSetTextAction()).performTextReplacement("New playlist")
        composeRule.onNodeWithText(text(R.string.playlist_create_action)).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("create-playlist:New playlist:42", "create-playlist-dismiss"), fixture.calls)
            assertNull(fixture.folderId.value)
            assertFalse(fixture.overlays.isCreatePlaylistDialogVisible.value)
        }
    }

    @Test
    fun pickerCreationCancellationPreservesPendingSelectionAndCreationKeepsItsCapturedSong() {
        val fixture = fixture()
        fixture.singleTarget.value = fixture.first
        composeRule.setContent { fixture.Content() }
        val destination = awaitPlaylistDestination(fixture.playlists.value.single().name)
        composeRule.onNode(destination).performClick().assertIsOn()
        pickerAction(text(R.string.playlist_create_new)).performClick()
        composeRule.onNodeWithText(text(R.string.playlist_picker_create_separately)).assertExists()
        composeRule.onNode(hasSetTextAction()).performTextReplacement("Cancel this name")
        pickerAction(text(R.string.settings_cancel)).performClick()
        composeRule.onNode(destination).assertIsOn()
        composeRule.onNodeWithText(quantity(R.plurals.playlist_picker_selected_destinations, 1)).assertExists()
        composeRule.runOnIdle {
            assertTrue(fixture.submitted.isEmpty())
            assertTrue(fixture.createdWithSongs.isEmpty())
        }

        pickerAction(text(R.string.playlist_create_new)).performClick()
        composeRule.onNode(hasSetTextAction()).performTextReplacement("From picker")
        composeRule.runOnIdle { fixture.current.value = fixture.second }
        composeRule.onNodeWithText(text(R.string.playlist_create_action)).performClick()
        composeRule.runOnIdle {
            assertEquals("From picker", fixture.createdWithSongs.single().name)
            assertSame(fixture.first, fixture.createdWithSongs.single().songs.single())
            assertNull(fixture.createdWithSongs.single().folderId)
            assertNull(fixture.singleTarget.value)
            assertTrue(fixture.submitted.isEmpty())
            assertEquals(listOf("create-with-songs", "single-dismiss"), fixture.calls)
        }
    }

    @Test
    fun bulkPickerSubmitsDistinctCapturedSongsAndWaitsForTheCommittedResult() {
        val fixture = fixture()
        fixture.bulkTargets.value = listOf(fixture.first, fixture.first.copy(title = "Same identity"), fixture.second)
        fixture.playlists.value = listOf(fixture.playlists.value.single().copy(
            songCount = 1, songMembershipKeys = setOf(fixture.first.membershipKey())
        ))
        composeRule.setContent { fixture.Content() }
        val destination = awaitPlaylistDestination(fixture.playlists.value.single().name)
        composeRule.onNodeWithText(
            composeRule.activity.resources.getQuantityString(R.plurals.playlist_song_count_part_added, 1, 1, 1)
        ).assertExists()
        composeRule.onNode(destination).assertIsOff().performClick().assertIsOn()
        val pending = CompletableDeferred<PlaylistAdditionResult?>()
        composeRule.runOnIdle {
            assertTrue(fixture.submitted.isEmpty())
            fixture.pendingResult = pending
        }
        pickerAction(quantity(R.plurals.playlist_picker_confirm_destinations, 1)).performClick()
        pickerAction(text(R.string.playlist_addition_in_progress)).assertIsNotEnabled()
        composeRule.runOnIdle {
            assertEquals(1, fixture.submitted.size)
            assertTrue(fixture.added.isEmpty())
            assertTrue(fixture.bulkTargets.value.isNotEmpty())
            pending.complete(null)
        }
        composeRule.runOnIdle {
            assertEquals(listOf(fixture.first, fixture.second), fixture.submitted.single().second)
            assertEquals(listOf(fixture.second), fixture.added.single().songs)
            assertEquals(listOf("add-bulk", "bulk-dismiss"), fixture.calls)
            assertTrue(fixture.bulkTargets.value.isEmpty())
        }
    }

    @Test
    fun multipleSelectionSurvivesFolderSearchSortAndRestorationUntilConfirmation() {
        val fixture = fixture()
        fixture.singleTarget.value = fixture.first
        fixture.folders.value = listOf(PlaylistFolder(9, "Road trips", 2, 0, 0))
        fixture.playlists.value = listOf(
            Playlist(7, "Root Mix", 0),
            Playlist(8, "Driving Mix", 0, folderId = 9),
            Playlist(10, "Complete Mix", 1, folderId = 9, songMembershipKeys = setOf(fixture.first.membershipKey()))
        )
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        val rootMix = awaitPlaylistDestination("Root Mix")
        val drivingMix = playlistDestination("Driving Mix")
        pickerAction(text(R.string.playlist_picker_confirm_empty)).assertIsNotEnabled()
        composeRule.onNodeWithText(quantity(R.plurals.playlist_picker_selected_destinations, 0)).assertExists()
        composeRule.onNode(rootMix).performClick()
        composeRule.onNode(rootMix).assertIsOn()
        composeRule.onNodeWithText("Road trips").performClick()
        composeRule.onNodeWithText("Complete Mix").assertIsNotEnabled()
        composeRule.onNode(playlistDestination("Complete Mix")).assertDoesNotExist()
        composeRule.onNodeWithText(
            composeRule.activity.resources.getQuantityString(R.plurals.playlist_song_count_all_added, 1, 1)
        ).assertExists()
        composeRule.onNode(drivingMix).performClick()
        composeRule.onNode(drivingMix).performClick().assertIsOff()
        composeRule.onNodeWithText(quantity(R.plurals.playlist_picker_selected_destinations, 1)).assertExists()
        composeRule.onNode(drivingMix).performClick()
        composeRule.onNode(hasSetTextAction()).performTextReplacement("Root Mix")
        awaitPlaylistDestination("Root Mix")
        composeRule.onNodeWithContentDescription(
            text(R.string.playlist_picker_sort, text(R.string.playlist_picker_sort_recent))
        ).performClick()
        composeRule.onNodeWithText(text(R.string.playlist_picker_sort_descending)).performClick()
        composeRule.runOnIdle { assertTrue(fixture.submitted.isEmpty()) }

        restoration.emulateSavedInstanceStateRestore()
        awaitPlaylistDestination("Root Mix")
        composeRule.onNode(rootMix).assertIsOn()
        composeRule.onNodeWithContentDescription(text(R.string.library_search_clear)).performClick()
        awaitPlaylistDestination("Driving Mix")
        composeRule.onNode(drivingMix).assertIsOn()
        pickerAction(quantity(R.plurals.playlist_picker_confirm_destinations, 2)).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(7L, 8L), fixture.submitted.single().first)
            assertEquals(listOf(fixture.first), fixture.submitted.single().second)
            assertNull(fixture.singleTarget.value)
        }
    }

    @Test
    fun cancellationAndUnavailableRetryNeverSubmitAnUnselectedDestination() {
        val fixture = fixture()
        fixture.bulkTargets.value = listOf(fixture.first, fixture.second)
        fixture.playlists.value = listOf(Playlist(7, "Active Mix", 0), Playlist(8, "Deleted Mix", 0))
        composeRule.setContent { fixture.Content() }
        val activeMix = awaitPlaylistDestination("Active Mix")
        composeRule.onNode(activeMix).performClick()
        pickerAction(text(R.string.settings_cancel)).performClick()
        composeRule.runOnIdle {
            assertTrue(fixture.submitted.isEmpty())
            assertTrue(fixture.bulkTargets.value.isEmpty())
            fixture.bulkTargets.value = listOf(fixture.first, fixture.second)
        }

        awaitPlaylistDestination("Active Mix")
        composeRule.onNode(activeMix).assertIsOff()
        pickerAction(text(R.string.playlist_picker_confirm_empty)).assertIsNotEnabled()
        composeRule.onNode(activeMix).performClick()
        val deletedMix = playlistDestination("Deleted Mix")
        composeRule.onNode(deletedMix).performClick()
        val unavailable = CompletableDeferred<PlaylistAdditionResult?>()
        composeRule.runOnIdle { fixture.pendingResult = unavailable }
        pickerAction(quantity(R.plurals.playlist_picker_confirm_destinations, 2)).performClick()
        pickerAction(text(R.string.playlist_addition_in_progress)).assertIsNotEnabled()
        composeRule.onNode(activeMix).assertIsNotEnabled()
        composeRule.runOnIdle {
            assertEquals(1, fixture.submitted.size)
            assertTrue(fixture.added.isEmpty())
            unavailable.complete(PlaylistAdditionResult.Unavailable(setOf(8L)))
        }
        awaitText(quantity(R.plurals.playlist_addition_unavailable, 1))
        composeRule.onAllNodesWithText("Deleted Mix", useUnmergedTree = true).assertCountEquals(2)
        composeRule.onNode(activeMix).assertIsOn()
        composeRule.onNode(deletedMix).assertIsNotEnabled()
        composeRule.runOnIdle {
            assertEquals(listOf(fixture.first, fixture.second), fixture.bulkTargets.value)
            fixture.pendingResult = null
        }
        pickerAction(quantity(R.plurals.playlist_picker_confirm_destinations, 1)).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(listOf(7L, 8L), listOf(7L)), fixture.submitted.map { it.first })
            assertEquals(listOf("bulk-dismiss", "add-bulk", "bulk-dismiss"), fixture.calls)
        }
    }

    @Test
    fun pickerWriteFailureKeepsTheCheckedDestinationAvailableForRetry() {
        val fixture = fixture()
        fixture.singleTarget.value = fixture.first
        val failed = CompletableDeferred<PlaylistAdditionResult?>(PlaylistAdditionResult.Failed)
        fixture.pendingResult = failed
        composeRule.setContent { fixture.Content() }
        val destination = awaitPlaylistDestination(fixture.playlists.value.single().name)
        composeRule.onNode(destination).performClick()
        val confirm = quantity(R.plurals.playlist_picker_confirm_destinations, 1)
        pickerAction(confirm).performClick()
        awaitText(text(R.string.playlist_addition_failed))
        composeRule.onNode(destination).assertIsOn()
        composeRule.runOnIdle {
            assertSame(fixture.first, fixture.singleTarget.value)
            assertEquals(1, fixture.submitted.size)
            assertTrue(fixture.added.isEmpty())
            fixture.pendingResult = null
        }
        pickerAction(confirm).performClick()
        composeRule.runOnIdle {
            assertEquals(2, fixture.submitted.size)
            assertEquals(fixture.submitted.first(), fixture.submitted.last())
            assertEquals(listOf("add-single", "single-dismiss"), fixture.calls)
        }
    }

    @Test
    fun detailAddSongsKeepsItsSelectionAfterFailureAndReportsOnlyTheCommit() {
        val fixture = fixture()
        val destination = Playlist(7, "Detail Mix", 0)
        val visible = mutableStateOf(true)
        val calls = mutableListOf<List<Song>>()
        val firstResult = CompletableDeferred<PlaylistAdditionResult>()
        val secondResult = CompletableDeferred<PlaylistAdditionResult>()
        composeRule.setContent {
            val scope = rememberCoroutineScope()
            val additions = remember(scope) {
                PlaylistAdditions(scope) { source, ids, songs ->
                    assertEquals(PlaylistAdditionSource.Detail(7L), source)
                    assertEquals(listOf(7L), ids)
                    calls.add(songs)
                    if (calls.size == 1) firstResult.await() else secondResult.await()
                }
            }
            val snackbar = remember { SnackbarHostState() }
            CompositionLocalProvider(LocalPlaylistAdditions provides additions) {
                MaterialTheme {
                    val actions = rememberPlaylistSnackbarActions(snackbar, onRemovePlaylistSongClick = {})
                    SnackbarHost(snackbar)
                    if (visible.value) {
                        PlaylistAddSongsScreen(
                            destination.playlistId, destination.name, listOf(fixture.first, fixture.second),
                            setOf(fixture.second.membershipKey()), onDismiss = { visible.value = false },
                            onAddSongs = { actions.addSongsToPlaylist(destination, it) }
                        )
                    }
                }
            }
        }
        composeRule.onNodeWithText(fixture.second.title).assertIsNotEnabled()
        composeRule.onNodeWithText(fixture.first.title).performClick()
        val addSelected = text(R.string.playlist_add_selected, 1)
        composeRule.onNodeWithText(addSelected).performClick()
        composeRule.onNodeWithText(text(R.string.playlist_addition_in_progress)).assertIsNotEnabled()
        val success = composeRule.activity.resources.getQuantityString(
            R.plurals.playlist_picker_added_songs, 1, 1, destination.name
        )
        composeRule.onNodeWithText(success).assertDoesNotExist()
        composeRule.runOnIdle { firstResult.complete(PlaylistAdditionResult.Failed) }
        composeRule.onNodeWithText(text(R.string.playlist_addition_failed)).assertExists()
        composeRule.onNodeWithText(fixture.first.title).assertIsOn()
        composeRule.onNodeWithText(success).assertDoesNotExist()
        composeRule.onNodeWithText(addSelected).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(listOf(fixture.first), listOf(fixture.first)), calls)
            secondResult.complete(PlaylistAdditionResult.Committed(listOf(PlaylistDestinationAddition(7, destination.name, 1, 0))))
        }
        awaitText(success)
        composeRule.onNodeWithText(text(R.string.playlist_add_songs_title)).assertDoesNotExist()
    }

    @Test
    fun feedbackUsesActualCountsAndAvoidsImplyingEveryPlaylistReceivedTheSameSongs() {
        val resources = composeRule.activity.resources
        fun message(vararg destinations: PlaylistDestinationAddition) =
            committedPlaylistAdditionMessage(resources, PlaylistAdditionResult.Committed(destinations.toList()))

        val first = PlaylistDestinationAddition(1, "One", 2, 0)
        val second = PlaylistDestinationAddition(2, "Two", 1, 1)
        val unchanged = PlaylistDestinationAddition(3, "Three", 0, 2)
        assertEquals(text(R.string.playlist_addition_multiple_destinations, 2), message(first, second, unchanged))
        assertEquals(resources.getQuantityString(R.plurals.playlist_addition_same_songs, 2, 2, 2),
            message(first, second.copy(insertedCount = 2, alreadyPresentCount = 0)))
        assertEquals(resources.getQuantityString(R.plurals.playlist_picker_added_songs, 1, 1, second.playlistName),
            message(second, unchanged))
        assertEquals(resources.getQuantityString(R.plurals.playlist_addition_already_present, 1, 1), message(unchanged))
    }

    @Test
    fun pickerRestoresFolderAndSearchThenBackReturnsThroughThemWithoutAddingSongs() {
        val fixture = fixture()
        fixture.singleTarget.value = fixture.first
        fixture.folders.value = listOf(PlaylistFolder(9, "Road trips", 2, 0, 0))
        fixture.playlists.value = listOf(
            Playlist(7, "Root Mix", 0),
            Playlist(8, "Café Mix", 0, folderId = 9),
            Playlist(10, "Smart Mix", 0, folderId = 9, type = PlaylistType.SMART)
        )
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        awaitText("Road trips")
        composeRule.onNodeWithText("Road trips").performClick()
        val cafeMix = awaitPlaylistDestination("Café Mix")
        composeRule.onNode(cafeMix).performClick().assertIsOn()
        composeRule.onNodeWithText("Smart Mix").assertDoesNotExist()
        composeRule.onNode(hasSetTextAction()).performTextReplacement("ROOT MIX")
        awaitPlaylistDestination("Root Mix")
        composeRule.onNodeWithText(text(R.string.playlist_picker_root)).assertExists()

        restoration.emulateSavedInstanceStateRestore()
        awaitPlaylistDestination("Root Mix")
        composeRule.onNode(hasSetTextAction()).assertExists()
        Espresso.closeSoftKeyboard()
        Espresso.pressBack()
        awaitPlaylistDestination("Café Mix")
        composeRule.onNode(cafeMix).assertIsOn()
        Espresso.pressBack()
        awaitPlaylistDestination("Root Mix")
        Espresso.pressBack()
        composeRule.runOnIdle {
            assertNull(fixture.singleTarget.value)
            assertTrue(fixture.submitted.isEmpty())
            assertTrue(fixture.added.isEmpty())
            assertTrue(fixture.createdWithSongs.isEmpty())
        }
    }

    @Test
    fun pickerCreationUsesTheBrowsedFolderDuringGlobalSearchAndKeepsItsIdIfDeleted() {
        val fixture = fixture()
        fixture.singleTarget.value = fixture.first
        fixture.folders.value = listOf(PlaylistFolder(9, "Road trips", 1, 0, 0))
        fixture.playlists.value = listOf(
            Playlist(7, "Root Mix", 0),
            Playlist(8, "Smart Mix", 0, folderId = 9, type = PlaylistType.SMART)
        )
        composeRule.setContent { fixture.Content() }
        awaitText("Road trips")
        composeRule.onNodeWithText("Road trips").performClick()
        awaitText(text(R.string.playlist_picker_folder_empty))
        composeRule.onNode(hasSetTextAction()).performTextReplacement("root")
        val rootMix = awaitPlaylistDestination("Root Mix")
        composeRule.onNode(rootMix).performClick()
        Espresso.closeSoftKeyboard()
        pickerAction(text(R.string.playlist_create_new)).performClick()
        composeRule.runOnIdle { fixture.folders.value = emptyList() }
        composeRule.onNode(hasSetTextAction()).performTextReplacement("From folder")
        composeRule.onNodeWithText(text(R.string.playlist_create_action)).performClick()
        composeRule.runOnIdle {
            assertEquals(CapturedPlaylistCreation("From folder", listOf(fixture.first), 9), fixture.createdWithSongs.single())
            assertTrue(fixture.submitted.isEmpty())
            assertEquals(listOf("create-with-songs", "single-dismiss"), fixture.calls)
        }
    }

    @Test
    fun pickerTracksFolderRenameAndDeletionAndDisablesFullyPopulatedDestinations() {
        val fixture = fixture()
        fixture.singleTarget.value = fixture.first
        fixture.folders.value = listOf(PlaylistFolder(9, "Archive", 1, 0, 0))
        fixture.playlists.value = listOf(
            Playlist(7, "Already added destination", 1, folderId = 9, songMembershipKeys = setOf(fixture.first.membershipKey()))
        )
        composeRule.setContent { fixture.Content() }
        awaitText("Archive")
        composeRule.onNodeWithText("Archive").performClick()
        awaitText("Already added destination")
        composeRule.onNodeWithText("Already added destination").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(
            text(R.string.playlist_artwork_for, "Already added destination")
        ).assertDoesNotExist()
        composeRule.runOnIdle {
            fixture.folders.value = fixture.folders.value.map { it.copy(name = "Renamed archive") }
        }
        awaitText("Renamed archive")
        composeRule.runOnIdle {
            fixture.folders.value = emptyList()
            fixture.playlists.value = fixture.playlists.value.map { it.copy(folderId = null) }
        }
        awaitText(text(R.string.playlist_add_to_title))
        awaitText("Already added destination")
        composeRule.onNodeWithContentDescription(text(R.string.playlist_folder_back)).assertDoesNotExist()
        composeRule.runOnIdle { assertTrue(fixture.added.isEmpty()) }
    }

    @Test
    fun largeFontPickerCanChangeSortAndScrollToStableKeysInALargeCollection() {
        val fixture = fixture()
        fixture.singleTarget.value = fixture.first
        fixture.playlists.value = (1L..200L).map { Playlist(it, "Mix $it", 0, modifiedAt = it) }
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.6f)) {
                fixture.Content()
            }
        }
        awaitText("Mix 200")
        val firstSortLabel = text(R.string.playlist_picker_sort, text(R.string.playlist_picker_sort_recent))
        composeRule.onNodeWithContentDescription(firstSortLabel).performClick()
        composeRule.onNodeWithText(text(R.string.playlist_picker_sort_ascending)).performClick()
        composeRule.runOnIdle { assertEquals(PlaylistPickerSort.NAME_ASCENDING, fixture.pickerSort.value) }
        awaitText("Mix 1")
        composeRule.onNode(hasScrollToKeyAction()).performScrollToKey(playlistLazyListKey(165))
        composeRule.onNode(playlistDestination("Mix 165")).assertIsDisplayed().performClick()
        pickerAction(quantity(R.plurals.playlist_picker_confirm_destinations, 1)).assertIsDisplayed()
        composeRule.runOnIdle { assertTrue(fixture.added.isEmpty()) }
    }

    @Test
    fun androidCollationUsesNumericOrderCaseInsensitiveTiesAndCanonicalAccents() {
        val compare = playlistPickerNameComparator(Locale.forLanguageTag("es"))
        assertTrue(compare.compare("Álbum 2", "Álbum 10") < 0)
        assertEquals(0, compare.compare("Álbum 2", "A\u0301LBUM 2"))
        assertTrue(compare.compare("Album", "Álbum") != 0)
    }

    @Test
    fun sleepTimerUsesLiveDisplayAndStartCancelCallbacksBeforeDismissal() {
        val fixture = fixture()
        composeRule.setContent { fixture.Content() }
        composeRule.runOnIdle { fixture.overlays.isSleepTimerDialogVisible.value = true }
        val minutes = SLEEP_TIMER_OPTIONS_MINUTES.first()
        val option = composeRule.activity.resources.getQuantityString(R.plurals.sleep_timer_minutes_option, minutes, minutes)
        composeRule.onNodeWithText(option).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("timer-start:$minutes", "timer-dismiss"), fixture.calls)
            fixture.timerDisplay.value = "Remaining 12:34"
            fixture.overlays.isSleepTimerDialogVisible.value = true
        }
        composeRule.onNodeWithText("Remaining 12:34").assertExists()
        composeRule.onNodeWithText(text(R.string.sleep_timer_cancel)).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("timer-start:$minutes", "timer-dismiss", "timer-cancel", "timer-dismiss"), fixture.calls)
            assertFalse(fixture.timerActive.value)
            assertFalse(fixture.overlays.isSleepTimerDialogVisible.value)
        }
    }

    @Test
    fun independentPendingPickersKeepTheirOriginalOrderAboveSleepTimer() {
        val fixture = fixture()
        composeRule.setContent { fixture.Content() }
        composeRule.runOnIdle {
            fixture.overlays.isSleepTimerDialogVisible.value = true
            fixture.singleTarget.value = fixture.first
            fixture.bulkTargets.value = listOf(fixture.second)
        }
        // These independent owners were never universally exclusive. Bulk was composed last.
        composeRule.onAllNodesWithText(text(R.string.playlist_add_to_title)).assertCountEquals(2)
        Espresso.pressBack()
        composeRule.runOnIdle {
            assertTrue(fixture.bulkTargets.value.isEmpty())
            assertSame(fixture.first, fixture.singleTarget.value)
            assertTrue(fixture.overlays.isSleepTimerDialogVisible.value)
        }
        Espresso.pressBack()
        composeRule.runOnIdle {
            assertNull(fixture.singleTarget.value)
            assertTrue(fixture.overlays.isSleepTimerDialogVisible.value)
        }
        Espresso.pressBack()
        composeRule.runOnIdle {
            assertFalse(fixture.overlays.isSleepTimerDialogVisible.value)
            assertEquals(listOf("bulk-dismiss", "single-dismiss", "timer-dismiss"), fixture.calls)
        }
    }

    @Test
    fun playerWorkAndInputPoliciesRetainExactlyTheirExistingVisibilityConditions() {
        fun work(flags: List<Boolean>) = shouldAllowExpandedPlayerVisualizerWork(
            isLyricsVisible = flags[0], isExpandedUpNextSheetVisible = flags[1], isQueueHubVisible = flags[2],
            isNowPlayingMorePresented = flags[3], isArtworkViewerVisible = flags[4],
            isSleepTimerDialogVisible = flags[5], isCreatePlaylistDialogVisible = flags[6],
            hasPendingPlaylistAdd = flags[7], hasPendingBulkPlaylistAdd = flags[8]
        )
        assertTrue(work(List(9) { false }))
        repeat(9) { active -> assertFalse(work(List(9) { it == active })) }
        assertFalse(work(List(9) { true }))
        assertFalse(shouldBlockExpandedPlayerInput(false, false, false))
        assertTrue(shouldBlockExpandedPlayerInput(true, false, false))
        assertTrue(shouldBlockExpandedPlayerInput(false, true, false))
        assertTrue(shouldBlockExpandedPlayerInput(false, false, true))
    }

    private fun fixture() = Fixture(song(1), song(2))
    private fun awaitText(value: String) {
        composeRule.waitUntil { composeRule.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun playlistDestination(name: String) =
        hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState)

    private fun awaitPlaylistDestination(name: String): SemanticsMatcher {
        val matcher = playlistDestination(name)
        composeRule.waitUntil { composeRule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return matcher
    }

    private fun pickerAction(label: String) =
        composeRule.onNode(hasClickAction() and (hasText(label) or hasContentDescription(label)))
    private fun text(resource: Int, vararg args: Any) = composeRule.activity.getString(resource, *args)

    private fun quantity(resource: Int, count: Int) =
        composeRule.activity.resources.getQuantityString(resource, count, count)

    private fun song(id: Long) = Song(
        id, "Track $id", "Artist", "Album", 1, 120_000L,
        Uri.parse("content://media/external/audio/media/$id"), "/music/$id.flac", "/music", null,
        volumeName = "external"
    )

    private data class PlaylistAddition(val playlist: Playlist, val songs: List<Song>)
    private data class CapturedPlaylistCreation(val name: String, val songs: List<Song>, val folderId: Long?)

    private class Fixture(val first: Song, val second: Song) {
        val current = mutableStateOf<Song?>(first)
        val singleTarget = mutableStateOf<Song?>(null)
        val bulkTargets = mutableStateOf(emptyList<Song>())
        val folderId = mutableStateOf<Long?>(null)
        val playlists = mutableStateOf(listOf(Playlist(7, "Manual playlist", 0)))
        val folders = mutableStateOf(emptyList<PlaylistFolder>())
        val pickerSort = mutableStateOf(PlaylistPickerSort.RECENTLY_MODIFIED)
        val timerActive = mutableStateOf(false)
        val timerDisplay = mutableStateOf("Inactive timer")
        val lyricsVisible = mutableStateOf(false)
        val ratingTarget = mutableStateOf<Song?>(null)
        val calls = mutableListOf<String>()
        val added = mutableListOf<PlaylistAddition>()
        val submitted = mutableListOf<Pair<List<Long>, List<Song>>>()
        var pendingResult: CompletableDeferred<PlaylistAdditionResult?>? = null
        val createdWithSongs = mutableListOf<CapturedPlaylistCreation>()
        val queueState = mutableStateOf(PlaybackQueueHubUiState(
            isLoading = false, queues = listOf(card("A", "Live queue", true), card("B", "Saved queue", false)),
            activeQueueId = "A", selectedQueueId = "A"
        ))
        lateinit var overlays: MusicOverlayState
        var playerClicks = 0

        private fun replacedMore(name: String) {
            assertFalse("More must dismiss before $name", overlays.isNowPlayingMoreVisible.value)
            assertNull(overlays.nowPlayingMoreTarget)
            calls += name
        }

        @Composable
        fun Content() {
            overlays = rememberMusicOverlayState()
            val scope = rememberCoroutineScope()
            val additions = remember(scope) {
                PlaylistAdditions(scope) { source, ids, songs ->
                    submitted += ids to songs
                    pendingResult?.await() ?: PlaylistAdditionResult.Committed(ids.map { id ->
                        val playlist = playlists.value.single { it.playlistId == id }
                        val missing = songs.filter { it.membershipKey() !in playlist.songMembershipKeys }
                        calls += if (source == PlaylistAdditionSource.SinglePicker) "add-single" else "add-bulk"
                        added += PlaylistAddition(playlist, missing)
                        PlaylistDestinationAddition(id, playlist.name, missing.size, songs.size - missing.size)
                    })
                }
            }
            val moreTarget = overlays.currentNowPlayingMoreTarget(current.value)
            LaunchedEffect(current.value?.membershipKey(), overlays.nowPlayingMoreTarget) {
                overlays.reconcileNowPlayingMore(current.value, canPresent = true)
            }
            CompositionLocalProvider(
                LocalPlaylistAdditions provides additions,
                LocalSongRatingUi provides SongRatingUiEnvironment(onOpen = {
                    replacedMore("rating-open"); ratingTarget.value = it
                })
            ) {
                val workflows = rememberNowPlayingWorkflowOpeners(current.value, true) {
                    replacedMore("playlist-open"); singleTarget.value = it
                }
                val moreAction = rememberNowPlayingMoreActionDispatcher(
                    currentSong = current.value, librarySongs = listOf(first, second),
                    favoriteMembershipKeys = emptySet(), canPresent = true, overlayState = overlays,
                    onToggleFavorite = { replacedMore("favorite") }, onOpenAlbum = { replacedMore("album") },
                    onOpenLyrics = { replacedMore("lyrics"); lyricsVisible.value = true }, onFavoriteFeedback = {},
                    onOpenArtist = { replacedMore("artist") },
                    onTrackInfoClick = { replacedMore("info"); overlays.openTrackInformation(it) },
                    onAddToPlaylist = workflows.addToPlaylist, onRateSong = workflows.rateSong,
                    onOpenSleepTimer = { replacedMore("timer-open"); overlays.isSleepTimerDialogVisible.value = true }
                )
                MaterialTheme {
                    Box(Modifier.blockPlayerInput(shouldBlockExpandedPlayerInput(
                        lyricsOwnsInput = lyricsVisible.value, isNowPlayingMorePresented = moreTarget != null,
                        isArtworkViewerVisible = overlays.isArtworkViewerVisible.value
                    ))) {
                        Button(onClick = { playerClicks++ }, modifier = Modifier.testTag(PlayerActionTag)) {
                            Text("Player action")
                        }
                    }
                    MusicTransientOverlays(
                        nowPlayingMoreTarget = moreTarget, favoriteMembershipKeys = emptySet(), songs = listOf(first, second),
                        onDismissNowPlayingMore = { calls += "more-dismiss"; overlays.dismissNowPlayingMore() },
                        onNowPlayingMoreAction = moreAction,
                        isExpandedUpNextSheetVisible = overlays.isExpandedUpNextSheetVisible.value,
                        queuedSongs = listOf(second), upcomingSongs = emptyList(), isShuffleEnabled = false,
                        onDismissExpandedUpNextSheet = { calls += "up-next-dismiss"; overlays.isExpandedUpNextSheetVisible.value = false },
                        onRemoveFromQueueClick = { calls += "remove-index:$it" },
                        onMoveQueueItemUpClick = { calls += "move-up:$it" },
                        onMoveQueueItemDownClick = { calls += "move-down:$it" }, onClearQueueClick = { calls += "clear" },
                        isQueueHubVisible = overlays.isQueueHubVisible.value, playbackQueueHubUiState = queueState.value,
                        onDismissQueueHub = { calls += "queue-hub-dismiss"; overlays.isQueueHubVisible.value = false },
                        onPlaybackQueueSelected = { id ->
                            calls += "select:$id"
                            queueState.value = queueState.value.copy(selectedQueueId = id,
                                queues = queueState.value.queues.map { it.copy(isSelected = it.queueId == id) })
                        },
                        onSwitchSelectedPlaybackQueue = { calls += "switch" },
                        onCreatePlaybackQueueFromCurrent = { calls += "create-queue" },
                        onRenamePlaybackQueue = { id, name -> calls += "rename:$id:$name" },
                        onDeletePlaybackQueue = { calls += "delete:$it" },
                        onRemovePlaybackQueueEntry = { id, entry -> calls += "remove-entry:$id:$entry" },
                        onPlayPlaybackQueueEntry = { id, entry -> calls += "play-entry:$id:$entry" },
                        onUndoPlaybackQueueEntryRemoval = { calls += "undo" },
                        onClearPlaybackQueueEntryRemovalUndo = { calls += "clear-undo" },
                        onReorderPlaybackQueueEntry = { id, entry, index -> calls += "reorder:$id:$entry:$index" },
                        onClearPlaybackQueueMessage = { calls += "clear-message" },
                        isCreatePlaylistDialogVisible = overlays.isCreatePlaylistDialogVisible.value,
                        createPlaylistFolderId = folderId.value, playlists = playlists.value,
                        onDismissCreatePlaylistDialog = {
                            calls += "create-playlist-dismiss"; overlays.isCreatePlaylistDialogVisible.value = false; folderId.value = null
                        },
                        onCreatePlaylistClick = { name, folder -> calls += "create-playlist:$name:$folder" },
                        playlistFolders = folders.value,
                        playlistPickerSort = pickerSort.value,
                        onPlaylistPickerSortSelected = { pickerSort.value = it },
                        onCreatePlaylistWithSongsClick = { name, targets, targetFolderId ->
                            calls += "create-with-songs"
                            createdWithSongs += CapturedPlaylistCreation(name, targets, targetFolderId)
                        },
                        songPendingPlaylistAdd = singleTarget.value,
                        onDismissAddToPlaylistDialog = { calls += "single-dismiss"; singleTarget.value = null },
                        songsPendingPlaylistAdd = bulkTargets.value,
                        onDismissBulkAddToPlaylistDialog = { calls += "bulk-dismiss"; bulkTargets.value = emptyList() },
                        isSleepTimerDialogVisible = overlays.isSleepTimerDialogVisible.value,
                        isSleepTimerActive = timerActive.value, sleepTimerDisplayText = timerDisplay.value,
                        onStartSleepTimerClick = { calls += "timer-start:$it"; timerActive.value = true },
                        onCancelSleepTimerClick = { calls += "timer-cancel"; timerActive.value = false },
                        onDismissSleepTimerDialog = { calls += "timer-dismiss"; overlays.isSleepTimerDialogVisible.value = false }
                    )
                }
            }
        }

        private fun card(id: String, name: String, active: Boolean) = PlaybackQueueCardUiState(
            queueId = id, name = name, entryCount = 0, currentPosition = null, currentTrack = null,
            representativeTrack = null, lastActiveAt = 1L, isActive = active, isSelected = active
        )
    }

    companion object {
        private const val PlayerActionTag = "transient-boundary-player-action"
    }
}
