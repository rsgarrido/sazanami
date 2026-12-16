package io.github.rsgarrido.sazanami.ui.queue

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeLeft
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.controller.PlaybackQueueCardUiState
import io.github.rsgarrido.sazanami.controller.PlaybackQueueEntryUiState
import io.github.rsgarrido.sazanami.controller.PlaybackQueueHubUiState
import io.github.rsgarrido.sazanami.ui.player.mini.MiniPlayerQueueButton
import io.github.rsgarrido.sazanami.testing.EnglishComposeTestActivity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class QueueHubSheetTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<EnglishComposeTestActivity>()

    @Test
    fun selectingInactiveCardDoesNotSwitchUntilResumeIsPressed() {
        var selectedQueueId by mutableStateOf("A")
        var switchCount = 0
        composeRule.setContent {
            MaterialTheme {
                QueueHubSheet(
                    state = state(selectedQueueId),
                    onDismiss = {},
                    onQueueSelected = { selectedQueueId = it },
                    onSwitchSelected = { switchCount += 1 },
                    onCreateFromCurrent = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    onMessageDismissed = {}
                )
            }
        }

        // A merged card's center can hit its overflow button instead of the queue title.
        composeRule.onNodeWithText("Queue 2", useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertEquals("B", selectedQueueId)
            assertEquals(0, switchCount)
        }
        composeRule.onNodeWithText("VIEWING").assertIsDisplayed()
        composeRule.onNodeWithText("Switch to this queue").assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(1, switchCount) }
    }

    @Test
    fun selectionLoadingKeepsPreviousAuthoritativeContentVisibleBehindBlockingOverlay() {
        composeRule.setContent {
            MaterialTheme {
                QueueHubSheet(
                    state = state("A").copy(isLoading = true),
                    onDismiss = {},
                    onQueueSelected = {},
                    onSwitchSelected = {},
                    onCreateFromCurrent = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    onMessageDismissed = {}
                )
            }
        }

        composeRule.onNodeWithText("PLAYING QUEUE - Current / Up Next").assertIsDisplayed()
        composeRule.onNodeWithTag("queue-hub-selection-loading-overlay").assertIsDisplayed()
    }

    @Test
    fun scrollingTheEntryListDoesNotDismissOrDragTheExpandedSheet() {
        var dismissCount = 0
        val entries = List(40) { index ->
            PlaybackQueueEntryUiState(
                entryId = "entry-$index",
                song = null,
                isCurrent = index == 0
            )
        }
        composeRule.setContent {
            MaterialTheme {
                QueueHubSheet(
                    state = state("A").copy(
                        selectedEntries = entries,
                        selectedQueueEntryCount = entries.size
                    ),
                    onDismiss = { dismissCount += 1 },
                    onQueueSelected = {},
                    onSwitchSelected = {},
                    onCreateFromCurrent = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    onMessageDismissed = {}
                )
            }
        }

        composeRule.onNodeWithTag("queue-hub-entry-list").performTouchInput { swipeUp() }

        composeRule.runOnIdle { assertEquals(0, dismissCount) }
    }

    @Test
    fun queueIconExposesTheQueueHubEntryAction() {
        var openCount = 0
        composeRule.setContent {
            MaterialTheme {
                MiniPlayerQueueButton(onClick = { openCount += 1 })
            }
        }

        composeRule.onNodeWithContentDescription("Open queues").performClick()

        composeRule.runOnIdle { assertEquals(1, openCount) }
    }

    @Test
    fun entryOverflowRemovesTheStableEntryId() {
        var removed: Pair<String, String>? = null
        composeRule.setContent {
            MaterialTheme {
                QueueHubSheet(
                    state = state("B").copy(
                        selectedEntries = listOf(
                            PlaybackQueueEntryUiState("duplicate-entry-2", null, false)
                        ),
                        selectedQueueEntryCount = 1
                    ),
                    onDismiss = {},
                    onQueueSelected = {},
                    onSwitchSelected = {},
                    onCreateFromCurrent = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    onRemoveEntry = { queueId, entryId -> removed = queueId to entryId },
                    onMessageDismissed = {}
                )
            }
        }

        composeRule.onAllNodesWithContentDescription("Actions for queue entry")[0].performClick()
        composeRule.onNodeWithText("Remove").performClick()

        composeRule.runOnIdle { assertEquals("B" to "duplicate-entry-2", removed) }
    }

    @Test
    fun shuffledQueueExposesDragReorderWithoutTheOldRestriction() {
        val shuffledState = state("B").let { original ->
            original.copy(
                queues = original.queues.map { queue ->
                    if (queue.queueId == "B") queue.copy(shuffleEnabled = true) else queue
                },
                selectedEntries = listOf(PlaybackQueueEntryUiState("entry", null, false)),
                selectedQueueEntryCount = 1
            )
        }
        composeRule.setContent {
            MaterialTheme {
                QueueHubSheet(
                    state = shuffledState,
                    onDismiss = {},
                    onQueueSelected = {},
                    onSwitchSelected = {},
                    onCreateFromCurrent = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    onMessageDismissed = {}
                )
            }
        }

        composeRule.onNodeWithText("Turn off shuffle to reorder this queue.").assertDoesNotExist()
        composeRule.onAllNodesWithContentDescription("Reorder queue entry").assertCountEquals(1)
    }

    @Test
    fun activeUpcomingRowTapPlaysStableEntryWhileInactiveTapDoesNothing() {
        var played: Pair<String, String>? = null
        var selected by mutableStateOf("A")
        composeRule.setContent {
            MaterialTheme {
                QueueHubSheet(
                    state = state(selected).copy(
                        selectedEntries = listOf(
                            PlaybackQueueEntryUiState("current", null, true),
                            PlaybackQueueEntryUiState("duplicate-2", null, false)
                        ),
                        selectedQueueEntryCount = 2
                    ),
                    onDismiss = {},
                    onQueueSelected = { selected = it },
                    onSwitchSelected = {},
                    onCreateFromCurrent = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    onPlayEntry = { queueId, entryId -> played = queueId to entryId },
                    onMessageDismissed = {}
                )
            }
        }

        composeRule.onAllNodesWithText("Unavailable track")[1].performClick()
        composeRule.runOnIdle { assertEquals("A" to "duplicate-2", played) }

        played = null
        composeRule.runOnIdle { selected = "B" }
        composeRule.onAllNodesWithText("Unavailable track")[1].performClick()
        composeRule.runOnIdle { assertEquals(null, played) }
    }

    @Test
    fun swipeRemovesUpcomingButNotCurrentEntry() {
        var removed: Pair<String, String>? = null
        var removeCount = 0
        composeRule.setContent {
            MaterialTheme {
                QueueHubSheet(
                    state = state("A").copy(
                        selectedEntries = listOf(
                            PlaybackQueueEntryUiState("current", null, true),
                            PlaybackQueueEntryUiState("upcoming", null, false)
                        ),
                        selectedQueueEntryCount = 2
                    ),
                    onDismiss = {},
                    onQueueSelected = {},
                    onSwitchSelected = {},
                    onCreateFromCurrent = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    onRemoveEntry = { queueId, entryId ->
                        removeCount += 1
                        removed = queueId to entryId
                    },
                    onMessageDismissed = {}
                )
            }
        }

        composeRule.onAllNodesWithText("Unavailable track")[0]
            .performTouchInput { swipeLeft() }
        composeRule.runOnIdle { assertEquals(null, removed) }

        composeRule.onAllNodesWithText("Unavailable track")[1]
            .performTouchInput { swipeLeft() }
        composeRule.runOnIdle {
            assertEquals("A" to "upcoming", removed)
            assertEquals(1, removeCount)
        }
        composeRule.onNodeWithTag("queue-swipe-background-upcoming").assertIsDisplayed()
        composeRule.onAllNodesWithContentDescription("Remove queue entry").assertCountEquals(1)
    }

    @Test
    fun restingSwipeRowsExposeOnlyNormalControls() {
        composeRule.setContent {
            MaterialTheme {
                QueueHubSheet(
                    state = state("B").copy(
                        selectedEntries = listOf(
                            PlaybackQueueEntryUiState("entry", null, false)
                        ),
                        selectedQueueEntryCount = 1
                    ),
                    onDismiss = {},
                    onQueueSelected = {},
                    onSwitchSelected = {},
                    onCreateFromCurrent = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    onMessageDismissed = {}
                )
            }
        }

        composeRule.onAllNodesWithContentDescription("Remove queue entry").assertCountEquals(0)
        composeRule.onAllNodesWithTag("queue-swipe-background-entry").assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription("Actions for queue entry").assertCountEquals(1)
    }

    @Test
    fun successfulUndoRecreatesOnlyRestoredSwipeStateAsSettled() {
        val restored = PlaybackQueueEntryUiState("restored", null, false)
        val untouched = PlaybackQueueEntryUiState("untouched", null, false)
        var hubState by mutableStateOf(
            state("B").copy(
                selectedEntries = listOf(restored, untouched),
                selectedQueueEntryCount = 2
            )
        )
        composeRule.setContent {
            MaterialTheme {
                QueueHubSheet(
                    state = hubState,
                    onDismiss = {},
                    onQueueSelected = {},
                    onSwitchSelected = {},
                    onCreateFromCurrent = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    onRemoveEntry = { _, entryId ->
                        hubState = hubState.copy(
                            selectedEntries = hubState.selectedEntries.filterNot {
                                it.entryId == entryId
                            },
                            removalUndoEventId = 1L
                        )
                    },
                    onUndoRemove = {
                        hubState = hubState.copy(
                            selectedEntries = listOf(restored, untouched),
                            removalUndoEventId = null,
                            swipeResetVersions = hubState.swipeResetVersions +
                                (restored.entryId to 1L)
                        )
                    },
                    onMessageDismissed = {}
                )
            }
        }

        composeRule.onNodeWithTag("queue-entry-restored")
            .performTouchInput { swipeLeft() }
        composeRule.onNodeWithText("Undo").assertIsDisplayed().performClick()

        composeRule.onNodeWithTag("queue-entry-restored").assertIsDisplayed()
        composeRule.onNodeWithTag("queue-entry-untouched").assertIsDisplayed()
        composeRule.onAllNodesWithTag("queue-swipe-background-restored").assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription("Remove queue entry").assertCountEquals(0)
        composeRule.runOnIdle {
            assertEquals(setOf("restored"), hubState.swipeResetVersions.keys)
            assertEquals(
                listOf("restored", "untouched"),
                hubState.selectedEntries.map { it.entryId }
            )
        }
    }

    @Test
    fun removalSnackbarExposesUndoAction() {
        assertEquals(SnackbarDuration.Short, queueRemovalSnackbarDuration)
        var undoCount = 0
        composeRule.setContent {
            MaterialTheme {
                QueueHubSheet(
                    state = state("A").copy(removalUndoEventId = 1L),
                    onDismiss = {},
                    onQueueSelected = {},
                    onSwitchSelected = {},
                    onCreateFromCurrent = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    onUndoRemove = { undoCount += 1 },
                    onMessageDismissed = {}
                )
            }
        }

        composeRule.onNodeWithTag("queue-hub-snackbar-overlay").assertIsDisplayed()
        composeRule.onNodeWithText("Undo").assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(1, undoCount) }
    }

    @Test
    fun removalSnackbarTimesOutConsumesEventAndDoesNotReappear() {
        var hubState by mutableStateOf(state("A").copy(removalUndoEventId = 1L))
        var dismissedCount = 0
        composeRule.setContent {
            MaterialTheme {
                QueueHubSheet(
                    state = hubState,
                    onDismiss = {},
                    onQueueSelected = {},
                    onSwitchSelected = {},
                    onCreateFromCurrent = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    onUndoDismissed = {
                        dismissedCount += 1
                        hubState = hubState.copy(removalUndoEventId = null)
                    },
                    onMessageDismissed = {}
                )
            }
        }

        composeRule.onNodeWithText("Undo").assertIsDisplayed()
        composeRule.mainClock.autoAdvance = false
        composeRule.mainClock.advanceTimeBy(20_000L)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        composeRule.runOnIdle { assertEquals(1, dismissedCount) }
        composeRule.onAllNodesWithText("Undo").assertCountEquals(0)
        composeRule.runOnIdle { hubState = hubState.copy(message = R.string.queue_message_partial_load) }
        composeRule.onAllNodesWithText("Undo").assertCountEquals(0)
    }

    @Test
    fun activeDragClampsUpcomingEntryAfterCurrent() {
        var reorder: Triple<String, String, Int>? = null
        val entries = listOf(
            PlaybackQueueEntryUiState("current", null, true),
            PlaybackQueueEntryUiState("next-1", null, false),
            PlaybackQueueEntryUiState("next-2", null, false)
        )
        composeRule.setContent {
            MaterialTheme {
                QueueHubSheet(
                    state = state("A").copy(
                        selectedEntries = entries,
                        selectedQueueEntryCount = entries.size
                    ),
                    onDismiss = {},
                    onQueueSelected = {},
                    onSwitchSelected = {},
                    onCreateFromCurrent = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    onReorderEntry = { queue, entry, order ->
                        reorder = Triple(queue, entry, order)
                    },
                    onMessageDismissed = {}
                )
            }
        }

        composeRule.onAllNodesWithContentDescription("Reorder queue entry", useUnmergedTree = true)
            .assertCountEquals(2)
        swipeToEntryRow(
            composeRule.onAllNodesWithContentDescription("Reorder queue entry", useUnmergedTree = true)[1],
            targetEntryId = "current",
            durationMillis = 150
        )

        composeRule.runOnIdle { assertEquals(Triple("A", "next-2", 1), reorder) }
    }

    @Test
    fun dragHandleStartsReorderImmediatelyAndRowItselfDoesNotDrag() {
        var reorder: Triple<String, String, Int>? = null
        val entries = listOf(
            PlaybackQueueEntryUiState("first", null, false),
            PlaybackQueueEntryUiState("second", null, false)
        )
        composeRule.setContent {
            MaterialTheme {
                QueueHubSheet(
                    state = state("B").copy(
                        selectedEntries = entries,
                        selectedQueueEntryCount = entries.size
                    ),
                    onDismiss = {},
                    onQueueSelected = {},
                    onSwitchSelected = {},
                    onCreateFromCurrent = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    onReorderEntry = { queue, entry, order ->
                        reorder = Triple(queue, entry, order)
                    },
                    onMessageDismissed = {}
                )
            }
        }

        swipeToEntryRow(
            composeRule.onAllNodesWithText("Unavailable track")[0],
            targetEntryId = "second",
            durationMillis = 100
        )
        composeRule.runOnIdle { assertEquals(null, reorder) }

        swipeToEntryRow(
            composeRule.onAllNodesWithContentDescription("Reorder queue entry", useUnmergedTree = true)[0],
            targetEntryId = "second",
            durationMillis = 100
        )
        composeRule.runOnIdle { assertEquals(Triple("B", "first", 1), reorder) }
    }

    private fun swipeToEntryRow(
        startNode: SemanticsNodeInteraction,
        targetEntryId: String,
        durationMillis: Long
    ) {
        val list = composeRule.onNodeWithTag("queue-hub-entry-list")
        val listBounds = list.fetchSemanticsNode().boundsInRoot
        val start = startNode.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
        val target = composeRule.onNodeWithTag("queue-entry-$targetEntryId")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
        // Default handle-local swipes are shorter than half a 64 dp row, even before touch slop.
        // Inject through the list so the pointer can travel from the handle across row boundaries.
        list.performTouchInput {
            swipe(
                start = start - listBounds.topLeft,
                end = Offset(start.x, target.y) - listBounds.topLeft,
                durationMillis = durationMillis
            )
        }
    }

    private fun state(selectedQueueId: String): PlaybackQueueHubUiState {
        val cards = listOf(
            card("A", "Queue 1", active = true, selected = selectedQueueId == "A"),
            card("B", "Queue 2", active = false, selected = selectedQueueId == "B")
        )
        return PlaybackQueueHubUiState(
            isLoading = false,
            queues = cards,
            activeQueueId = "A",
            selectedQueueId = selectedQueueId,
            selectedEntries = emptyList(),
            selectedQueueEntryCount = 0
        )
    }

    private fun card(
        id: String,
        name: String,
        active: Boolean,
        selected: Boolean
    ) = PlaybackQueueCardUiState(
        queueId = id,
        name = name,
        entryCount = 0,
        currentPosition = null,
        currentTrack = null,
        representativeTrack = null,
        lastActiveAt = 1L,
        isActive = active,
        isSelected = selected
    )
}
