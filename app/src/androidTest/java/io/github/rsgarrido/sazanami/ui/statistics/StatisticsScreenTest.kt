package io.github.rsgarrido.sazanami.ui.statistics

import android.content.res.Configuration
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.data.AnalyticsRangePreset
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AnalyticsRangeSelection
import io.github.rsgarrido.sazanami.data.ListeningOverview
import io.github.rsgarrido.sazanami.data.ListeningPlayCountBreakdown
import io.github.rsgarrido.sazanami.data.AnalyticsBucketGranularity
import io.github.rsgarrido.sazanami.data.ListeningAnalyticsCoverage
import io.github.rsgarrido.sazanami.data.ListeningDateRange
import io.github.rsgarrido.sazanami.data.ListeningRankingCategory
import io.github.rsgarrido.sazanami.data.ListeningTimeBreakdown
import io.github.rsgarrido.sazanami.data.ListeningTrendBucket
import io.github.rsgarrido.sazanami.data.ListeningTrendMetric
import io.github.rsgarrido.sazanami.data.ResolvedAnalyticsRange
import io.github.rsgarrido.sazanami.data.TrackListeningStats
import io.github.rsgarrido.sazanami.ui.state.ListeningAnalyticsError
import io.github.rsgarrido.sazanami.ui.state.ListeningAnalyticsErrorKind
import io.github.rsgarrido.sazanami.ui.state.ListeningAnalyticsUiState
import io.github.rsgarrido.sazanami.testing.EnglishComposeTestActivity
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class StatisticsScreenTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<EnglishComposeTestActivity>()

    @Test
    fun overviewFormatsMetricsAndDefaultRangeSemantics() {
        setStatisticsContent(
            state = ListeningAnalyticsUiState(overview = overview()),
            showNotCountedPlays = true
        )

        composeRule.onNodeWithContentDescription("Last 30 days").assertIsSelected()
        composeRule.onNodeWithText("3 hr 18 min").assertExists()
        composeRule.onNodeWithText("1,234").assertExists()
        composeRule.onNodeWithText("52").assertExists()
        composeRule.onNodeWithText("9").assertExists()
        composeRule.onNodeWithContentDescription(
            "Not counted, 9. Listening attempts of at least 5 seconds that did not qualify as a play"
        ).assertExists()
    }

    @Test
    fun overviewAndCustomRangeUseThePortuguesePresentationLocale() {
        val locale = Locale.forLanguageTag("pt-BR")
        val activity = composeRule.activity
        val configuration = Configuration(activity.resources.configuration).apply { setLocale(locale) }
        val resources = activity.createConfigurationContext(configuration).resources
        val start = LocalDate.of(2026, 7, 1)
        val end = LocalDate.of(2026, 7, 31)
        composeRule.setContent {
            CompositionLocalProvider(LocalConfiguration provides configuration, LocalResources provides resources) {
                MaterialTheme {
                    StatisticsScreen(
                        state = ListeningAnalyticsUiState(
                            overview = overview(), selectedRange = AnalyticsRangeSelection.Custom(start, end)
                        ),
                        onBackClick = {}, onPresetSelected = {}, onCustomRangeSelected = { _, _ -> }, onRetry = {},
                        listState = remember { LazyListState() }
                    )
                }
            }
        }

        val dateRange = formatCustomDateRange(start, end, locale)
        composeRule.onNodeWithContentDescription(
            resources.getString(R.string.statistics_custom_range_description, dateRange)
        ).assertExists()
        composeRule.onNodeWithText("1.234").assertExists()
    }

    @Test
    fun notCountedMetricIsHiddenByDefaultWhilePlaysAndCompletedRemain() {
        setStatisticsContent(
            state = ListeningAnalyticsUiState(overview = overview())
        )

        composeRule.onNodeWithTag("statistics_metric_not_counted").assertDoesNotExist()
        composeRule.onNodeWithTag("statistics_metric_plays").assertExists()
        composeRule.onNodeWithTag("statistics_metric_completed").assertExists()
        composeRule.onNodeWithText("1,234").assertExists()
        composeRule.onNodeWithText("52").assertExists()
    }

    @Test
    fun notCountedMetricIsVisibleWhenEnabled() {
        setStatisticsContent(
            state = ListeningAnalyticsUiState(overview = overview()),
            showNotCountedPlays = true
        )

        composeRule.onNodeWithTag("statistics_metric_not_counted").assertExists()
        composeRule.onNodeWithText("9").assertExists()
    }

    @Test
    fun wideLayoutRebalancesRemainingMetricsWhenNotCountedIsHidden() {
        composeRule.setContent {
            MaterialTheme {
                val currentConfiguration = LocalConfiguration.current
                val wideConfiguration = Configuration(currentConfiguration).apply {
                    screenWidthDp = 600
                }
                CompositionLocalProvider(LocalConfiguration provides wideConfiguration) {
                    Box(Modifier.width(600.dp).height(700.dp)) {
                        StatisticsScreen(
                            state = ListeningAnalyticsUiState(overview = overview()),
                            onBackClick = {},
                            onPresetSelected = {},
                            onCustomRangeSelected = { _, _ -> },
                            onRetry = {},
                            showNotCountedPlays = false,
                            listState = remember { LazyListState() }
                        )
                    }
                }
            }
        }

        val overviewWidth = composeRule.onNodeWithTag("statistics_overview")
            .fetchSemanticsNode().boundsInRoot.width
        val playsWidth = composeRule.onNodeWithTag("statistics_metric_plays")
            .fetchSemanticsNode().boundsInRoot.width
        val completedWidth = composeRule.onNodeWithTag("statistics_metric_completed")
            .fetchSemanticsNode().boundsInRoot.width

        assertEquals(playsWidth, completedWidth, 1f)
        assertTrue(playsWidth > overviewWidth * 0.4f)
        composeRule.onNodeWithTag("statistics_metric_not_counted").assertDoesNotExist()
    }

    @Test
    fun narrowLayoutRemovesNotCountedRowWithoutLeavingItsHeight() {
        val visibility = mutableStateOf(false)
        composeRule.setContent {
            MaterialTheme {
                val currentConfiguration = LocalConfiguration.current
                val currentDensity = LocalDensity.current
                val narrowConfiguration = Configuration(currentConfiguration).apply {
                    fontScale = 2f
                    screenWidthDp = 280
                }
                CompositionLocalProvider(
                    LocalConfiguration provides narrowConfiguration,
                    LocalDensity provides Density(currentDensity.density, fontScale = 2f)
                ) {
                    Box(Modifier.width(280.dp).height(700.dp)) {
                        StatisticsScreen(
                            state = ListeningAnalyticsUiState(overview = overview()),
                            onBackClick = {},
                            onPresetSelected = {},
                            onCustomRangeSelected = { _, _ -> },
                            onRetry = {},
                            showNotCountedPlays = visibility.value,
                            listState = remember { LazyListState() }
                        )
                    }
                }
            }
        }

        val hiddenHeight = composeRule.onNodeWithTag("statistics_overview")
            .fetchSemanticsNode().boundsInRoot.height
        composeRule.runOnIdle { visibility.value = true }
        composeRule.waitForIdle()
        val visibleHeight = composeRule.onNodeWithTag("statistics_overview")
            .fetchSemanticsNode().boundsInRoot.height

        assertTrue(visibleHeight > hiddenHeight)
        composeRule.runOnIdle { visibility.value = false }
        composeRule.onNodeWithTag("statistics_metric_not_counted").assertDoesNotExist()
        assertEquals(
            hiddenHeight,
            composeRule.onNodeWithTag("statistics_overview")
                .fetchSemanticsNode().boundsInRoot.height,
            1f
        )
    }

    @Test
    fun aboutStatisticsToggleReflectsAndUpdatesPreferenceAtLargeFontScale() {
        val visibility = mutableStateOf(false)
        var callbackValue: Boolean? = null
        composeRule.setContent {
            MaterialTheme {
                val currentConfiguration = LocalConfiguration.current
                val currentDensity = LocalDensity.current
                val largeConfiguration = Configuration(currentConfiguration).apply {
                    fontScale = 2f
                    screenWidthDp = 280
                }
                CompositionLocalProvider(
                    LocalConfiguration provides largeConfiguration,
                    LocalDensity provides Density(currentDensity.density, fontScale = 2f)
                ) {
                    Box(Modifier.width(280.dp).height(420.dp)) {
                        StatisticsScreen(
                            state = ListeningAnalyticsUiState(overview = overview()),
                            onBackClick = {},
                            onPresetSelected = {},
                            onCustomRangeSelected = { _, _ -> },
                            onRetry = {},
                            showNotCountedPlays = visibility.value,
                            onShowNotCountedPlaysChanged = { show ->
                                callbackValue = show
                                visibility.value = show
                            },
                            listState = remember { LazyListState() }
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithContentDescription("About Statistics").performClick()
        composeRule.onNodeWithText(
            "Listening attempts of at least 5 seconds that ended before qualifying as a play. " +
                "Very short skips are ignored."
        ).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("statistics_show_not_counted_toggle")
            .performScrollTo()
            .assertIsOff()
            .performClick()
            .assertIsOn()
        composeRule.runOnIdle { assertEquals(true, callbackValue) }
        composeRule.onNodeWithText("Close").assertIsDisplayed()
    }

    @Test
    fun presetAndCustomIntentsAreNarrowAndInclusive() {
        var preset: AnalyticsRangePreset? = null
        var custom: Pair<LocalDate, LocalDate>? = null
        setStatisticsContent(
            state = ListeningAnalyticsUiState(overview = overview()),
            onPresetSelected = { preset = it },
            onCustomRangeSelected = { start, end -> custom = start to end }
        )

        composeRule.onNodeWithText("Today").performClick()
        composeRule.runOnIdle { assertEquals(AnalyticsRangePreset.TODAY, preset) }
        composeRule.onNodeWithText("Custom").performScrollTo().performClick()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.runOnIdle { assertEquals(null, custom) }
    }

    @Test
    fun loadingErrorsRefreshAndEmptyStatesRemainExplicit() {
        val screenState = mutableStateOf(ListeningAnalyticsUiState(isInitialLoading = true))
        var retried = false
        composeRule.setContent {
            MaterialTheme {
                StatisticsScreen(
                    state = screenState.value,
                    onBackClick = {},
                    onPresetSelected = {},
                    onCustomRangeSelected = { _, _ -> },
                    onRetry = { retried = true },
                    listState = remember { LazyListState() }
                )
            }
        }
        composeRule.onNodeWithText("Loading listening statistics…").assertExists()

        composeRule.runOnIdle {
            screenState.value = ListeningAnalyticsUiState(
                error = ListeningAnalyticsError(
                    ListeningAnalyticsErrorKind.SNAPSHOT_LOAD,
                    retryable = true,
                    cause = IllegalStateException("not shown")
                )
            )
        }
        composeRule.onNodeWithText("Retry").performClick()
        composeRule.runOnIdle { assertTrue(retried) }

        composeRule.runOnIdle {
            screenState.value = ListeningAnalyticsUiState(overview = overview(), isRefreshing = true)
        }
        composeRule.onNodeWithTag("statistics_refresh_indicator").assertExists()
        composeRule.onNodeWithText("Refreshing this range.", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("1,234").assertExists()

        composeRule.runOnIdle {
            screenState.value = ListeningAnalyticsUiState(
                selectedRange = AnalyticsRangeSelection.Preset(AnalyticsRangePreset.ALL_TIME),
                overview = overview(plays = 0L, detailedEvents = 0L)
            )
        }
        composeRule.onNodeWithText("Your listening activity will appear here as you play music.")
            .assertExists()

        composeRule.runOnIdle {
            screenState.value = ListeningAnalyticsUiState(
                overview = overview(plays = 0L, detailedEvents = 0L)
            )
        }
        composeRule.onNodeWithText("No listening activity in this range.").assertExists()
    }

    @Test
    fun refreshUsesReservedSlotWithoutMovingMetrics() {
        val screenState = mutableStateOf(ListeningAnalyticsUiState(overview = overview()))
        composeRule.setContent {
            MaterialTheme {
                StatisticsScreen(
                    state = screenState.value,
                    onBackClick = {},
                    onPresetSelected = {},
                    onCustomRangeSelected = { _, _ -> },
                    onRetry = {},
                    listState = remember { LazyListState() }
                )
            }
        }

        composeRule.onNodeWithTag("statistics_refresh_slot").assertExists()
        composeRule.onNodeWithTag("statistics_refresh_indicator").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Last 30 days").assertIsSelected()
        val metric = composeRule.onNodeWithContentDescription(
            "Recorded listening, 3 hours, 18 minutes. Detailed history only"
        )
        val idleTop = metric.fetchSemanticsNode().boundsInRoot.top

        composeRule.runOnIdle {
            screenState.value = screenState.value.copy(isRefreshing = true)
        }

        composeRule.onNodeWithTag("statistics_refresh_indicator").assertExists()
        composeRule.onNodeWithText("Refreshing this range.", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("1,234").assertExists()
        val refreshingTop = metric.fetchSemanticsNode().boundsInRoot.top
        assertEquals(idleTop, refreshingTop, 0.5f)
    }

    @Test
    fun historyDialogDoesNotReplaceRememberedListState() {
        lateinit var listState: LazyListState
        composeRule.setContent {
            MaterialTheme {
                listState = remember { LazyListState() }
                StatisticsScreen(
                    state = ListeningAnalyticsUiState(overview = overview()),
                    onBackClick = {},
                    onPresetSelected = {},
                    onCustomRangeSelected = { _, _ -> },
                    onRetry = {},
                    listState = listState,
                    modifier = Modifier.height(300.dp)
                )
            }
        }
        // Keep the header action visible while exercising a real, nonzero scroll position.
        val headerScrollOffset = composeRule.runOnIdle {
            (listState.layoutInfo.visibleItemsInfo.single { it.index == 0 }.size / 8).coerceAtLeast(1)
        }
        composeRule.runOnIdle { listState.requestScrollToItem(0, headerScrollOffset) }
        composeRule.waitForIdle()
        val stateBeforeDialog = composeRule.runOnIdle { listState }
        val (indexBeforeDialog, offsetBeforeDialog) = composeRule.runOnIdle {
            listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }
        assertTrue(indexBeforeDialog > 0 || offsetBeforeDialog > 0)
        val visibleItemsBeforeDialog = composeRule.runOnIdle {
            listState.layoutInfo.visibleItemsInfo.map { Triple(it.index, it.offset, it.size) }
        }
        val about = composeRule.onNodeWithContentDescription("About Statistics").assertIsDisplayed()
        val aboutNode = about.fetchSemanticsNode()
        val aboutBoundsBeforeDialog = composeRule.runOnIdle { aboutNode.layoutInfo.coordinates.boundsInRoot() }
        composeRule.onNodeWithText("Statistics").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Last 30 days").assertIsSelected()
        about.performClick()
        composeRule.onNodeWithText("About Statistics").assertIsDisplayed()
        composeRule.onNodeWithTag("statistics_info_content").assertExists()
        composeRule.onNodeWithText("Close").performClick()
        composeRule.onNodeWithTag("statistics_info_content").assertDoesNotExist()
        val returnedAboutNode = about.assertIsDisplayed().fetchSemanticsNode()
        composeRule.onNodeWithText("Statistics").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Last 30 days").assertIsSelected()
        composeRule.runOnIdle {
            assertSame(stateBeforeDialog, listState)
            assertEquals(indexBeforeDialog, listState.firstVisibleItemIndex)
            assertEquals(offsetBeforeDialog, listState.firstVisibleItemScrollOffset)
            assertEquals(visibleItemsBeforeDialog,
                listState.layoutInfo.visibleItemsInfo.map { Triple(it.index, it.offset, it.size) })
            // Measure the placed control too: inspecting only a detached old state could miss a UI reset.
            assertEquals(aboutBoundsBeforeDialog, returnedAboutNode.layoutInfo.coordinates.boundsInRoot())
        }
    }

    @Test
    fun incompletePickerCannotConfirm() {
        composeRule.setContent {
            MaterialTheme {
                StatisticsDateRangeDialog(
                    initialStartDate = null,
                    initialEndDateInclusive = null,
                    onDismiss = {},
                    onConfirm = { _, _ -> }
                )
            }
        }
        composeRule.onNodeWithText("Confirm").assertIsNotEnabled()
    }

    @Test
    fun narrowTwoTimesFontKeepsCriticalStatisticsControlsAndValuesReachable() {
        val narrowState = ListeningAnalyticsUiState(
            overview = overview(),
            trend = listOf(
                ListeningTrendBucket(
                    index = 0,
                    startInclusive = 0L,
                    endExclusive = 86_400_000L,
                    granularity = AnalyticsBucketGranularity.DAY,
                    listenedMs = 60_000L,
                    qualifiedPlayCount = 1L,
                    totalAttemptCount = 1L,
                    naturalCompletionCount = 1L
                )
            ),
            topTracks = listOf(
                TrackListeningStats(
                    trackIdentityId = 1L,
                    title = "Narrow track",
                    artist = "Artist",
                    album = "Album",
                    albumArtist = null,
                    durationMs = null,
                    binding = null,
                    playCounts = ListeningPlayCountBreakdown(1L, 0L, 1L),
                    confirmedDetailedListeningMs = 60_000L,
                    detailedEventCount = 1L,
                    naturalCompletionCount = 1L,
                    nonQualifiedAttemptCount = 0L,
                    firstKnownPlayAt = null,
                    latestKnownPlayAt = null,
                    latestDetailedEventAt = null
                )
            ),
            coverage = ListeningAnalyticsCoverage(
                selectionCanIncludeLegacyPlays = false,
                hasLegacyPlays = false,
                legacyQualifiedPlayCount = 0L,
                detailedQualifiedPlayCount = 1L,
                hasDetailedEvents = true,
                earliestDetailedEventAt = 0L,
                latestDetailedEventAt = 0L
            )
        )
        lateinit var listState: LazyListState
        composeRule.setContent {
            MaterialTheme {
                val currentConfiguration = LocalConfiguration.current
                val currentDensity = LocalDensity.current
                val largeConfiguration = Configuration(currentConfiguration).apply {
                    fontScale = 2f
                    screenWidthDp = 280
                }
                CompositionLocalProvider(
                    LocalConfiguration provides largeConfiguration,
                    LocalDensity provides Density(currentDensity.density, fontScale = 2f)
                ) {
                    Box(Modifier.width(280.dp).height(700.dp)) {
                        listState = remember { LazyListState() }
                        StatisticsScreen(
                            state = narrowState,
                            onBackClick = {},
                            onPresetSelected = {},
                            onCustomRangeSelected = { _, _ -> },
                            onRetry = {},
                            listState = listState
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithContentDescription("Last 30 days")
            .performScrollTo()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("3 hr 18 min").performScrollTo().assertIsDisplayed()
        composeRule.runOnIdle { listState.requestScrollToItem(3) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Listening time").assertHeightIsAtLeast(48.dp)
        composeRule.runOnIdle { listState.requestScrollToItem(4) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Tracks").assertHeightIsAtLeast(48.dp)
        composeRule.runOnIdle { listState.requestScrollToItem(5) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Narrow track").assertIsDisplayed()
    }

    @Test
    fun trendAndRankingsFollowCoverageAndSelectionsPreserveRangeAndScroll() {
        val selected = AnalyticsRangeSelection.Preset(AnalyticsRangePreset.LAST_7_DAYS)
        val screenState = mutableStateOf(
            ListeningAnalyticsUiState(
                selectedRange = selected,
                resolvedRange = ResolvedAnalyticsRange(
                    selection = selected,
                    eventRange = ListeningDateRange(1L, 2L),
                    zoneId = ZoneId.of("UTC"),
                    resolvedAt = Instant.EPOCH
                ),
                overview = overview(),
                trend = List(7) { index ->
                    ListeningTrendBucket(
                        index = index,
                        startInclusive = index * 86_400_000L,
                        endExclusive = (index + 1L) * 86_400_000L,
                        granularity = AnalyticsBucketGranularity.DAY,
                        listenedMs = (index + 1L) * 60_000L,
                        qualifiedPlayCount = index + 1L,
                        totalAttemptCount = index + 1L,
                        naturalCompletionCount = index.toLong()
                    )
                },
                coverage = ListeningAnalyticsCoverage(
                    selectionCanIncludeLegacyPlays = false,
                    hasLegacyPlays = false,
                    legacyQualifiedPlayCount = 0L,
                    detailedQualifiedPlayCount = 28L,
                    hasDetailedEvents = true,
                    earliestDetailedEventAt = 1L,
                    latestDetailedEventAt = 2L
                )
            )
        )
        lateinit var listState: LazyListState
        composeRule.setContent {
            MaterialTheme {
                listState = remember { LazyListState() }
                StatisticsScreen(
                    state = screenState.value,
                    onBackClick = {},
                    onPresetSelected = {},
                    onCustomRangeSelected = { _, _ -> },
                    onRetry = {},
                    onTrendMetricSelected = {
                        screenState.value = screenState.value.copy(trendMetric = it)
                    },
                    onRankingCategorySelected = {
                        screenState.value = screenState.value.copy(rankingCategory = it)
                    },
                    listState = listState,
                    modifier = Modifier.height(420.dp)
                )
            }
        }

        composeRule.runOnIdle { listState.requestScrollToItem(3) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Listening trend").assertExists()
        val trendIndex = listState.firstVisibleItemIndex
        val trendOffset = listState.firstVisibleItemScrollOffset
        composeRule.onNode(hasText("Plays") and hasClickAction()).performClick().assertIsSelected()
        composeRule.runOnIdle {
            assertEquals(ListeningTrendMetric.QUALIFIED_PLAYS, screenState.value.trendMetric)
            assertEquals(selected, screenState.value.selectedRange)
            assertEquals(trendIndex, listState.firstVisibleItemIndex)
            assertEquals(trendOffset, listState.firstVisibleItemScrollOffset)
        }

        composeRule.runOnIdle { listState.requestScrollToItem(4) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Top listening").assertExists()
        val rankingIndex = listState.firstVisibleItemIndex
        composeRule.onNodeWithText("Artists").performClick().assertIsSelected()
        composeRule.runOnIdle {
            assertEquals(ListeningRankingCategory.ARTISTS, screenState.value.rankingCategory)
            assertEquals(selected, screenState.value.selectedRange)
            assertEquals(rankingIndex, listState.firstVisibleItemIndex)
        }
        composeRule.onNodeWithText("No top artists in this range.").performScrollTo().assertExists()
    }

    private fun setStatisticsContent(
        state: ListeningAnalyticsUiState,
        onPresetSelected: (AnalyticsRangePreset) -> Unit = {},
        onCustomRangeSelected: (LocalDate, LocalDate) -> Unit = { _, _ -> },
        onRetry: () -> Unit = {},
        showNotCountedPlays: Boolean = false
    ) {
        composeRule.setContent {
            MaterialTheme {
                StatisticsScreen(
                    state = state,
                    onBackClick = {},
                    onPresetSelected = onPresetSelected,
                    onCustomRangeSelected = onCustomRangeSelected,
                    onRetry = onRetry,
                    showNotCountedPlays = showNotCountedPlays,
                    listState = remember { LazyListState() }
                )
            }
        }
    }

    private fun overview(
        plays: Long = 1_234L,
        detailedEvents: Long = 70L
    ) = ListeningOverview(
        playCounts = ListeningPlayCountBreakdown(plays, 100L.coerceAtMost(plays), (plays - 100L).coerceAtLeast(0L)),
        listeningTime = ListeningTimeBreakdown(
            confirmedDetailedListeningMs = (3L * 60L + 18L) * 60_000L,
            legacyPlayCountWithoutKnownDuration = 100L.coerceAtMost(plays)
        ),
        qualifiedDetailedPlayCount = (plays - 100L).coerceAtLeast(0L),
        naturalCompletionCount = 52L,
        nonQualifiedAttemptCount = 9L,
        detailedEventCount = detailedEvents,
        firstDetailedEventAt = null,
        latestDetailedEventAt = null,
        firstKnownPlayAt = null,
        latestKnownPlayAt = null,
        hasLegacyBaseline = plays > 0L
    )
}
