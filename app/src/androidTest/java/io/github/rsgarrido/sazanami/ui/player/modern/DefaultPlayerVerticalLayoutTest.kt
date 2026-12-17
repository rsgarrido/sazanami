package io.github.rsgarrido.sazanami.ui.player.modern

import android.net.Uri
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.player.RepeatMode
import io.github.rsgarrido.sazanami.player.audioquality.AudioQualityInfo
import io.github.rsgarrido.sazanami.player.audioquality.AudioQualityRepository
import io.github.rsgarrido.sazanami.player.audioquality.toDisplayText
import io.github.rsgarrido.sazanami.player.customization.*
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerElement.*
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerSection
import io.github.rsgarrido.sazanami.ui.formatDuration
import io.github.rsgarrido.sazanami.ui.player.ArtworkViewerEntryTag
import io.github.rsgarrido.sazanami.ui.state.*
import io.github.rsgarrido.sazanami.testing.EnglishComposeTestActivity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Isolated slots with real visual leaves and a fake seek sink. Never installs a morph publisher. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
class DefaultPlayerVerticalLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<EnglishComposeTestActivity>()
    private val snapshot = mutableStateOf(configuration())
    private val height = mutableStateOf(850)
    private val fontScale = mutableStateOf(1f)
    private val planned = mutableStateOf(true)
    private val quality = mutableStateOf<AudioQualityInfo?>(null)
    private val displayedSong = mutableStateOf(song())
    private val bounds = mutableMapOf<DefaultPlayerSection, Rect>()
    private val slotOwners = mutableMapOf<DefaultPlayerSection, Any>()
    private val sizes = mutableListOf<IntSize>()
    private val calls = mutableListOf<String>()
    private val seeks = mutableListOf<Int>()
    private lateinit var carousel: ModernArtworkCarouselPresentation
    private lateinit var scroll: ScrollState
    private lateinit var seekInput: ModernSeekbarInput
    private val seekEnvironment = DirectSeekGestureEnvironment({ DirectScrubAuthority(true, 1, 0, true) }) {}

    private fun content(useUtilityRow: Boolean = false, width: Int = 412) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(0.5f, fontScale.value),
                LocalDirectSeekGestureEnvironment provides seekEnvironment) {
                MaterialTheme {
                    val current = snapshot.value
                    val plan = DefaultPlayerRuntimePlan.from(current, DefaultPlayerArrangement.Vertical)
                    val style = ModernPlayerDefaults.style()
                    val pillHeight = if (useUtilityRow) modernAudioQualityPillHeight() else null
                    val layout = resolveDefaultPlayerLayout(width.dp, height.value.dp,
                        fontScale = fontScale.value, appearance = current.appearance,
                        layoutConfiguration = current.layout.takeIf { useUtilityRow },
                        verticalPillHeight = pillHeight).copy(artworkSize = 112.dp)
                    carousel = rememberModernArtworkCarouselPresentation(displayedSong.value, null, null,
                        { calls += "previous" }, { calls += "next" })
                    scroll = rememberScrollState()
                    Box(Modifier.requiredSize(width.dp, height.value.dp)
                        .consumeWindowInsets(WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout))) {
                        DefaultPlayerPresentation(current.appearance, layout, scrollState = scroll,
                            runtimePlan = plan.takeIf { planned.value },
                            artwork = {
                                Slot(DefaultPlayerSection.ARTWORK) {
                                    ModernPlayerArtwork(carousel.songs, carousel.state, 112.dp,
                                        ModernArtworkTransitionStyle.SLIDE, style, gesturesEnabled = false,
                                        onViewArtwork = { calls += "artwork" })
                                }
                            },
                            metadata = {
                                Slot(DefaultPlayerSection.METADATA) {
                                    ModernPlayerMetadataContent(displayedSong.value, quality.value, style,
                                        current.appearance.layout, runtimePlan = plan,
                                        metadataAppearance = current.appearance.metadata,
                                        onPersistentContentSizeChanged = { sizes += it },
                                        onOpenArtistClick = { calls += "artist" },
                                        onOpenAlbumClick = { calls += "album" },
                                        onTrackInfoClick = { calls += "quality" },
                                        verticalMetadata = useUtilityRow)
                                }
                            },
                            utilityActions = {
                                Slot(DefaultPlayerSection.UTILITY_ACTIONS) {
                                    val utility = layout.verticalUtilityHeight
                                    if (utility != null) DefaultPlayerVerticalUtilityRow(
                                        utility, style, { calls += "more" }, { calls += "queue" }
                                    ) else ModernPlayerUtilityActions({ calls += "more" }, { calls += "queue" }, style.contentColor)
                                }
                            },
                            progress = {
                                Slot(DefaultPlayerSection.PROGRESS) {
                                    ModernPlayerSeekBarContent(20_000, 180_000, current.appearance.seekbar,
                                        "vertical-fixture", style = style,
                                        showElapsedTime = plan.isVisible(ELAPSED_TIME),
                                        showTotalTime = plan.isVisible(TOTAL_TIME),
                                        inputFactory = { position, duration ->
                                            val input = rememberLiveModernSeekbarInput(position, duration) { seeks += it }
                                            SideEffect { seekInput = input }
                                            input
                                        })
                                }
                            },
                            controls = {
                                Slot(DefaultPlayerSection.PLAYBACK_CONTROLS) {
                                    ModernPlayerControlsContent(false, false, RepeatMode.OFF,
                                        { calls += "play" }, { calls += "previous" }, { calls += "next" },
                                        { calls += "shuffle" }, { calls += "repeat" }, style,
                                        appearance = current.appearance.controls)
                                }
                            })
                    }
                }
            }
        }
    }

    @Test fun metadataPillFollowsTheLastVisibleLineAndKeepsBoundsStableAcrossQualityChanges() {
        val available = AudioQualityInfo("FLAC", 16, 44_100, 830)
        quality.value = available
        content(useUtilityRow = true)
        val queue = compose.onNodeWithContentDescription(compose.activity.getString(R.string.player_open_queues))
        val more = compose.onNodeWithContentDescription(compose.activity.getString(R.string.player_more_actions))
        val pill = compose.onNodeWithTag(DefaultPlayerMetadataPillTag, useUnmergedTree = true)
        val row = compose.onNodeWithTag(DefaultPlayerUtilityRowTag, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val queueBounds = queue.assertHasClickAction().fetchSemanticsNode().boundsInRoot
        val moreBounds = more.assertHasClickAction().fetchSemanticsNode().boundsInRoot
        for (target in listOf(queueBounds, moreBounds)) {
            assertEquals(24f, target.width, .5f)
            assertEquals(24f, target.height, .5f)
        }
        assertEquals(row.left, queueBounds.left, 1f)
        assertEquals(row.right, moreBounds.right, 1f)
        assertEquals(queueBounds.center.y, moreBounds.center.y, 1f)
        assertTrue(queueBounds.right < moreBounds.left)
        val lastLines = listOf(emptyList<DefaultPlayerElement>() to song().album,
            listOf(ALBUM) to song().artist, listOf(ALBUM, ARTIST) to song().title)
        for (alignment in ModernMetadataAlignment.entries) for ((hidden, lastLine) in lastLines) {
            compose.runOnIdle {
                val base = ModernPlayerAppearance.Default
                snapshot.value = configuration(hidden, appearance = base.copy(
                    layout = base.layout.copy(metadataAlignment = alignment)))
                quality.value = available
            }
            val baseline = compose.runOnIdle { bounds.toMap() }
            val metadata = baseline.getValue(DefaultPlayerSection.METADATA)
            val textBounds = compose.onNodeWithText(lastLine, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            for (result in listOf(available, AudioQualityInfo(null, null, null, null), null,
                AudioQualityInfo("ALAC", 32, 384_000, 9_216))) {
                compose.runOnIdle { quality.value = result }
                if (result?.format == null) pill.assertDoesNotExist() else {
                    val pillBounds = pill.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                    assertEquals(textBounds.bottom + 2f, pillBounds.top, 1f)
                    if (alignment == ModernMetadataAlignment.LEFT) {
                        assertEquals(metadata.left, pillBounds.left, 1f)
                    } else assertEquals(metadata.center.x, pillBounds.center.x, 1f)
                    assertTrue(pillBounds.bottom <= baseline.getValue(DefaultPlayerSection.UTILITY_ACTIONS).top)
                }
                compose.runOnIdle {
                    baseline.forEach { (section, rect) -> assertRectEquals(rect, bounds.getValue(section)) }
                }
            }
        }
        pill.performClick()
        queue.performClick()
        more.performClick()
        compose.runOnIdle { assertEquals(listOf("quality", "queue", "more"), calls) }
        val withPill = compose.runOnIdle { bounds.getValue(DefaultPlayerSection.METADATA).height }
        compose.runOnIdle {
            val current = snapshot.value
            snapshot.value = current.copy(appearance = current.appearance.copy(
                layout = current.appearance.layout.copy(showAudioQualityBadge = false)))
        }
        pill.assertDoesNotExist()
        compose.runOnIdle { assertTrue(bounds.getValue(DefaultPlayerSection.METADATA).height < withPill) }
    }

    @Test fun pillOnlyMetadataKeepsItsReorderedSlotUntilDisabled() {
        val hidden = listOf(ARTWORK, TITLE, ARTIST, ALBUM, ELAPSED_TIME, TOTAL_TIME)
        val order = DefaultPlayerSection.entries.reversed()
        snapshot.value = configuration(hidden, order)
        fontScale.value = 1.8f
        content(useUtilityRow = true, width = 260)
        val row = compose.onNodeWithTag(DefaultPlayerUtilityRowTag)
        val pill = compose.onNodeWithTag(DefaultPlayerMetadataPillTag, useUnmergedTree = true)
        val more = compose.onNodeWithContentDescription(compose.activity.getString(R.string.player_more_actions))
        val queue = compose.onNodeWithContentDescription(compose.activity.getString(R.string.player_open_queues))
        val initial = row.fetchSemanticsNode().boundsInRoot
        val initialQueue = queue.fetchSemanticsNode().boundsInRoot
        val initialMore = more.fetchSemanticsNode().boundsInRoot
        val longQuality = AudioQualityInfo("FLAC", Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE)
        pill.assertDoesNotExist()
        compose.onNodeWithTag(DefaultPlayerSection.ARTWORK.id).assertDoesNotExist()
        val reserved = compose.runOnIdle {
            assertOrder(listOf(DefaultPlayerSection.PLAYBACK_CONTROLS, DefaultPlayerSection.PROGRESS,
                DefaultPlayerSection.UTILITY_ACTIONS, DefaultPlayerSection.METADATA))
            bounds.getValue(DefaultPlayerSection.METADATA)
        }
        compose.runOnIdle {
            quality.value = longQuality
        }
        val pillBounds = pill.fetchSemanticsNode().boundsInRoot
        assertEquals(reserved.left, pillBounds.left, 1f)
        assertEquals(reserved.top, pillBounds.top, 1f)
        assertTrue(initialQueue.bottom <= pillBounds.top)
        compose.runOnIdle { assertRectEquals(reserved, bounds.getValue(DefaultPlayerSection.METADATA)) }
        assertRectEquals(initialQueue, queue.fetchSemanticsNode().boundsInRoot)
        assertRectEquals(initialMore, more.fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithText(requireNotNull(longQuality.toDisplayText()), useUnmergedTree = true).assertExists()
        slider().assertExists()
        compose.onNodeWithText(formatDuration(20_000)).assertDoesNotExist()
        compose.onNodeWithText(formatDuration(180_000)).assertDoesNotExist()
        compose.runOnIdle { snapshot.value = configuration(hidden, order, badge = false) }
        pill.assertDoesNotExist()
        compose.onNodeWithTag(DefaultPlayerSection.METADATA.id).assertDoesNotExist()
        assertEquals(24f, row.fetchSemanticsNode().boundsInRoot.height, .5f)
        assertEquals(initial.height, row.fetchSemanticsNode().boundsInRoot.height, .5f)
        assertEquals(initialQueue.center.x, queue.fetchSemanticsNode().boundsInRoot.center.x, 1f)
        assertEquals(initialMore.center.x, more.fetchSemanticsNode().boundsInRoot.center.x, 1f)
    }

    @Composable private fun Slot(section: DefaultPlayerSection, content: @Composable () -> Unit) {
        val owner = remember { Any() }
        SideEffect { slotOwners[section] = owner }
        DisposableEffect(Unit) {
            onDispose { bounds.remove(section); slotOwners.remove(section) }
        }
        Column(Modifier.testTag(section.id).onGloballyPositioned {
            bounds[section] = it.defaultPlayerDestinationBounds(unclipped = true)
        }) { content() }
    }

    @Test fun titleGapAppliesOnlyWhenVisibleTitleDirectlyFollowsArtwork() {
        val standard = ModernPlayerAppearance.Default
        height.value = 390
        content(useUtilityRow = true)
        val artwork = compose.onNodeWithTag(ArtworkViewerEntryTag, useUnmergedTree = true)
        val title = compose.onNodeWithText(song().title, useUnmergedTree = true)
        val artist = compose.onNodeWithText(song().artist, useUnmergedTree = true)
        val play = compose.onNodeWithContentDescription(compose.activity.getString(R.string.player_play))
        fun artworkBottom() = artwork.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.bottom
        fun titleTop() = title.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        assertEquals(16f, titleTop() - artworkBottom(), 1f)
        play.performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(scroll.maxValue > 0)
            snapshot.value = configuration(order = listOf(DefaultPlayerSection.ARTWORK,
                DefaultPlayerSection.UTILITY_ACTIONS, DefaultPlayerSection.METADATA,
                DefaultPlayerSection.PROGRESS, DefaultPlayerSection.PLAYBACK_CONTROLS), appearance = standard)
        }
        artwork.performScrollTo().assertIsDisplayed()
        val utility = compose.onNodeWithTag(DefaultPlayerUtilityRowTag, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertEquals(9f, utility.top - artworkBottom(), 1f)
        assertEquals(9f, titleTop() - utility.bottom, 1f)

        compose.runOnIdle { snapshot.value = configuration(hidden = listOf(TITLE), appearance = standard) }
        title.assertDoesNotExist()
        artwork.performScrollTo().assertIsDisplayed()
        assertEquals(12f, artist.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top - artworkBottom(), 1f)
    }

    @Test fun explicitLegacyPlanMatchesUnplannedBoundsForEveryRecipeAndDensity() {
        content()
        for (preset in ModernAppearancePreset.entries) for (density in ModernLayoutDensity.entries) {
            compose.runOnIdle {
                val appearance = preset.appearance()
                snapshot.value = DefaultPlayerConfigurationSnapshot.fromLegacy(
                    appearance.copy(layout = appearance.layout.copy(density = density)))
                planned.value = false
            }
            val legacy = compose.runOnIdle { bounds.toMap() }
            compose.runOnIdle { planned.value = true }
            compose.runOnIdle {
                assertEquals(DefaultPlayerSection.entries.toSet(), bounds.keys)
                legacy.forEach { (section, expected) -> assertRectEquals(expected, bounds.getValue(section)) }
                assertOrder(DefaultPlayerSection.entries)
                assertEquals(bounds.getValue(DefaultPlayerSection.ARTWORK).bottom + 12f,
                    bounds.getValue(DefaultPlayerSection.METADATA).top, 1f) // 24 dp at fixture density
                assertEquals(bounds.getValue(DefaultPlayerSection.PROGRESS).bottom + 9f,
                    bounds.getValue(DefaultPlayerSection.PLAYBACK_CONTROLS).top, 1f)
            }
        }
    }

    @Test fun reorderedSectionsUseRealBoundsAndRetainSlotCarouselSeekAndScrollOwners() {
        content()
        val originalSlots = compose.runOnIdle { slotOwners.toMap() }
        val originalCarousel = carousel.state
        val originalState = seekInput.state
        val originalInteractions = seekInput.interactions
        val originalScroll = scroll
        val orders = listOf(
            listOf(DefaultPlayerSection.PROGRESS, DefaultPlayerSection.ARTWORK, DefaultPlayerSection.PLAYBACK_CONTROLS,
                DefaultPlayerSection.METADATA, DefaultPlayerSection.UTILITY_ACTIONS),
            listOf(DefaultPlayerSection.UTILITY_ACTIONS, DefaultPlayerSection.METADATA, DefaultPlayerSection.ARTWORK,
                DefaultPlayerSection.PROGRESS, DefaultPlayerSection.PLAYBACK_CONTROLS))
        for (order in orders) {
            compose.runOnIdle { snapshot.value = configuration(order = order) }
            compose.runOnIdle {
                assertOrder(order)
                originalSlots.forEach { (section, owner) -> assertSame(owner, slotOwners[section]) }
                assertSame(originalCarousel, carousel.state)
                assertSame(originalState, seekInput.state)
                assertSame(originalInteractions, seekInput.interactions)
                assertSame(originalScroll, scroll)
                assertTrue(calls.isEmpty() && seeks.isEmpty())
            }
        }
    }

    @Test fun artworkRemovalEliminatesBothTheSurfaceAndViewerWithoutLeavingItsOldGap() {
        content()
        compose.onNodeWithTag(DefaultPlayerSection.ARTWORK.id).assertExists()
        compose.onAllNodesWithTag(ArtworkViewerEntryTag).assertCountEquals(1)
        compose.onNodeWithTag(ArtworkViewerEntryTag).performClick()
        val before = compose.runOnIdle { bounds.getValue(DefaultPlayerSection.METADATA).top }
        compose.runOnIdle { snapshot.value = configuration(hidden = listOf(ARTWORK)) }
        compose.onNodeWithTag(DefaultPlayerSection.ARTWORK.id).assertDoesNotExist()
        compose.onAllNodesWithTag(ArtworkViewerEntryTag).assertCountEquals(0)
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.player_album_art_for, song().title))
            .assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(before - 56f - 12f, bounds.getValue(DefaultPlayerSection.METADATA).top, 1f)
            assertEquals(listOf("artwork"), calls)
        }
        val order = listOf(DefaultPlayerSection.PROGRESS, DefaultPlayerSection.UTILITY_ACTIONS,
            DefaultPlayerSection.PLAYBACK_CONTROLS, DefaultPlayerSection.METADATA, DefaultPlayerSection.ARTWORK)
        compose.runOnIdle { snapshot.value = configuration(hidden = listOf(ARTWORK), order = order) }
        compose.runOnIdle { assertOrder(order.filter { it != DefaultPlayerSection.ARTWORK }) }
    }

    @Test fun metadataChildrenActuallyDisappearAndAbsentDestinationsPublishNoFakeSizes() {
        // Use both title lines so the size checks isolate the fields removed by customization.
        val track = song().copy(title = "Title first line\nTitle second line")
        displayedSong.value = track
        snapshot.value = configuration(badge = false)
        content()
        val fullHeight = compose.runOnIdle { bounds.getValue(DefaultPlayerSection.METADATA).height }
        val cases = listOf(listOf(TITLE), listOf(ARTIST), listOf(ALBUM), listOf(TITLE, ARTIST),
            listOf(ARTIST, ALBUM), listOf(TITLE, ALBUM), listOf(TITLE, ARTIST, ALBUM))
        for (hidden in cases) {
            compose.runOnIdle { sizes.clear(); snapshot.value = configuration(hidden = hidden, badge = false) }
            for ((element, text) in listOf(TITLE to track.title, ARTIST to track.artist, ALBUM to track.album)) {
                if (element in hidden) compose.onNodeWithText(text).assertDoesNotExist()
                else compose.onNodeWithText(text).assertExists()
            }
            val textHeight = listOf(TITLE to track.title, ARTIST to track.artist, ALBUM to track.album)
                .filter { it.first !in hidden }
                .sumOf { compose.onNodeWithText(it.second).fetchSemanticsNode().boundsInRoot.height.toDouble() }.toFloat()
            val internalGaps = (if (TITLE !in hidden && ARTIST !in hidden) 3f else 0f) +
                (if (ALBUM !in hidden && (TITLE !in hidden || ARTIST !in hidden)) 1.5f else 0f)
            compose.runOnIdle {
                if (TITLE in hidden && ARTIST in hidden) assertTrue(sizes.isEmpty())
                if (hidden.size == 3) {
                    assertFalse(bounds.containsKey(DefaultPlayerSection.METADATA))
                    assertEquals(bounds.getValue(DefaultPlayerSection.ARTWORK).bottom + 9f,
                        bounds.getValue(DefaultPlayerSection.UTILITY_ACTIONS).top, 1f)
                }
                else {
                    val actual = bounds.getValue(DefaultPlayerSection.METADATA).height
                    assertTrue(actual < fullHeight)
                    assertEquals(textHeight + internalGaps, actual, 1f)
                }
            }
        }
        compose.runOnIdle { snapshot.value = configuration(hidden = listOf(TITLE, ARTIST), badge = false) }
        compose.onNodeWithText(song().album).performClick()
        compose.runOnIdle { assertEquals(listOf("album"), calls) }
        compose.runOnIdle { snapshot.value = configuration(hidden = listOf(TITLE, ALBUM), badge = false) }
        compose.onNodeWithText(song().artist).performClick()
        compose.runOnIdle { assertEquals(listOf("album", "artist"), calls) }
    }

    @Test fun badgeOnlyMetadataReservesALineWithoutLeadingPaddingOrFakeTitleArtistMeasurements() {
        compose.runOnIdle { snapshot.value = configuration(hidden = listOf(TITLE, ARTIST, ALBUM)) }
        content()
        val loading = compose.runOnIdle {
            assertTrue(sizes.isEmpty())
            bounds.getValue(DefaultPlayerSection.METADATA)
        }
        compose.runOnIdle { quality.value = AudioQualityInfo("FLAC", 16, 44_100, 830) }
        val badge = compose.onNodeWithText("16 bit  44.1 kHz  830 kbps  FLAC")
        badge.assertExists().performClick()
        compose.runOnIdle {
            assertRectEquals(loading, bounds.getValue(DefaultPlayerSection.METADATA))
            assertTrue(loading.height > 0f)
            assertTrue(sizes.isEmpty())
            assertEquals(listOf("quality"), calls)
        }
        // The badge action box begins at the section top: no title/artist/album padding survives.
        assertEquals(loading.top, badge.fetchSemanticsNode().boundsInRoot.top, 1f)
        compose.runOnIdle { snapshot.value = configuration(hidden = listOf(TITLE, ARTIST, ALBUM), badge = false) }
        compose.onNodeWithTag(DefaultPlayerSection.METADATA.id).assertDoesNotExist()
        badge.assertDoesNotExist()
    }

    @Test fun qualityResultsKeepDownstreamBoundsInEveryDensityAndWithHiddenTitle() {
        content()
        val badge = compose.onNodeWithText("16 bit  44.1 kHz  830 kbps  FLAC")
        val sections = listOf(DefaultPlayerSection.METADATA, DefaultPlayerSection.UTILITY_ACTIONS,
            DefaultPlayerSection.PROGRESS, DefaultPlayerSection.PLAYBACK_CONTROLS)
        val loadedQuality = AudioQualityInfo("FLAC", 16, 44_100, 830)
        val unavailableQuality = AudioQualityInfo(null, null, null, null)

        for (density in ModernLayoutDensity.entries) for (hideTitle in listOf(false, true)) {
            compose.runOnIdle {
                val appearance = ModernPlayerAppearance.Default
                quality.value = null
                // Exercise a fitting legacy recipe and a customized overflow viewport.
                height.value = if (hideTitle) 330 else 850
                fontScale.value = if (hideTitle) 1.6f else 1f
                snapshot.value = configuration(
                    hidden = if (hideTitle) listOf(TITLE) else emptyList(),
                    appearance = appearance.copy(
                        layout = appearance.layout.copy(density = density),
                        metadata = appearance.metadata.copy(
                            size = if (hideTitle) ModernMetadataSize.LARGE else ModernMetadataSize.STANDARD
                        )
                    )
                )
            }
            badge.assertDoesNotExist()
            if (hideTitle) compose.onNodeWithText(song().title).assertDoesNotExist()
            else compose.onNodeWithText(song().title).assertExists()
            val expected = compose.runOnIdle { sections.associateWith { bounds.getValue(it) } }
            val scrollRange = if (hideTitle) compose.runOnIdle { scroll.maxValue } else null
            if (scrollRange != null) assertTrue(scrollRange in 1 until Int.MAX_VALUE)
            fun assertStableBounds() {
                compose.runOnIdle {
                    expected.forEach { (section, rect) ->
                        assertRectEquals(rect, bounds.getValue(section), "$density hideTitle=$hideTitle $section")
                    }
                    if (scrollRange != null) assertEquals(scrollRange, scroll.maxValue)
                }
            }

            // Publish results after the loading layout has been measured.
            compose.runOnIdle { quality.value = loadedQuality }
            badge.assertExists()
            assertStableBounds()
            compose.runOnIdle { quality.value = unavailableQuality }
            badge.assertDoesNotExist()
            assertStableBounds()
        }
    }

    @Test fun spareTitleHeightFollowsMetadataAtEachDensityAndFontScale() {
        val short = song()
        val long = short.copy(title = "Title first line\nTitle second line")
        val badge = compose.onNodeWithText("16 bit  44.1 kHz  830 kbps  FLAC")
        quality.value = AudioQualityInfo("FLAC", 16, 44_100, 830)
        content()

        val sections = listOf(DefaultPlayerSection.METADATA, DefaultPlayerSection.UTILITY_ACTIONS,
            DefaultPlayerSection.PROGRESS, DefaultPlayerSection.PLAYBACK_CONTROLS)
        for (density in ModernLayoutDensity.entries) for (scale in listOf(1f, 1.6f)) {
            val largeText = scale > 1f
            val base = ModernPlayerAppearance.Default
            val metadata = if (largeText) {
                ModernMetadataAppearance(size = ModernMetadataSize.LARGE, spacing = ModernMetadataSpacing.SPACIOUS)
            } else ModernMetadataAppearance(spacing = ModernMetadataSpacing.COMPACT)
            val appearance = base.copy(layout = base.layout.copy(density = density), metadata = metadata)
            compose.runOnIdle {
                fontScale.value = scale
                height.value = if (largeText) 450 else 850
                displayedSong.value = short
                snapshot.value = configuration(appearance = appearance)
            }
            fun assertVisibleSpacing(track: Song, lines: Int) {
                val title = compose.onNodeWithText(track.title)
                val layouts = mutableListOf<TextLayoutResult>()
                title.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
                val text = layouts.single()
                assertEquals(lines, text.lineCount)
                val titleBottom = title.fetchSemanticsNode().boundsInRoot.top + text.getLineBottom(lines - 1)
                val artist = compose.onNodeWithText(track.artist).fetchSemanticsNode().boundsInRoot
                val album = compose.onNodeWithText(track.album).fetchSemanticsNode().boundsInRoot
                val badgeTop = badge.fetchSemanticsNode().boundsInRoot.top
                with(Density(0.5f, scale)) {
                    assertEquals("Artist spacing after a $lines-line title",
                        metadata.spacing.titleArtistGapDp.dp.roundToPx().toFloat(), artist.top - titleBottom, 1f)
                    assertEquals("Album spacing", metadata.spacing.albumGapDp.dp.roundToPx().toFloat(),
                        album.top - artist.bottom, 1f)
                    assertEquals("Badge spacing", 12.dp.roundToPx().toFloat(), badgeTop - album.bottom, 1f)
                }
            }

            assertVisibleSpacing(short, lines = 1)
            val baseline = compose.runOnIdle { sections.associateWith { bounds.getValue(it) } }
            val scrollRange = if (largeText) compose.runOnIdle { scroll.maxValue } else null
            if (scrollRange != null) assertTrue(scrollRange in 1 until Int.MAX_VALUE)
            compose.runOnIdle { displayedSong.value = long }
            assertVisibleSpacing(long, lines = 2)
            compose.runOnIdle {
                baseline.forEach { (section, expected) ->
                    assertRectEquals(expected, bounds.getValue(section), "$density fontScale=$scale $section")
                }
                if (scrollRange != null) assertEquals(scrollRange, scroll.maxValue)
                snapshot.value = configuration(hidden = listOf(TITLE), appearance = appearance)
            }
            compose.onNodeWithText(long.title).assertDoesNotExist()
            val artistTop = compose.onNodeWithText(long.artist).fetchSemanticsNode().boundsInRoot.top
            compose.runOnIdle {
                val hiddenTitle = bounds.getValue(DefaultPlayerSection.METADATA)
                assertEquals(hiddenTitle.top, artistTop, 1f)
                assertTrue(hiddenTitle.height < baseline.getValue(DefaultPlayerSection.METADATA).height)
            }
        }
    }

    @Test fun partialMetadataKeepsItsConfiguredAlignmentAndOnlyVisibleNavigationActions() {
        compose.runOnIdle { snapshot.value = configuration(hidden = listOf(TITLE), badge = false) }
        content()
        for (alignment in ModernMetadataAlignment.entries) {
            compose.runOnIdle {
                val appearance = snapshot.value.appearance
                snapshot.value = snapshot.value.copy(appearance = appearance.copy(
                    layout = appearance.layout.copy(metadataAlignment = alignment)))
            }
            val metadata = compose.runOnIdle { bounds.getValue(DefaultPlayerSection.METADATA) }
            for (text in listOf(song().artist, song().album)) {
                val child = compose.onNodeWithText(text).assertHasClickAction().fetchSemanticsNode().boundsInRoot
                if (alignment == ModernMetadataAlignment.CENTER) assertEquals(metadata.center.x, child.center.x, 1f)
                else assertEquals(metadata.left, child.left, 1f)
            }
            compose.onNodeWithText(song().title).assertDoesNotExist()
        }
    }

    @Test fun allSeekStylesRemoveTimingRowsWithoutReplacingInputOrLosingSeekCompletion() {
        content()
        for (style in ModernSeekbarStyle.entries) {
            compose.runOnIdle {
                snapshot.value = configuration(appearance = ModernPlayerAppearance.Default.copy(
                    seekbar = ModernPlayerAppearance.Default.seekbar.copy(style = style)))
            }
            val (state, interactions) = compose.runOnIdle { seekInput.state to seekInput.interactions }
            val full = compose.runOnIdle { bounds.getValue(DefaultPlayerSection.PROGRESS) }
            val elapsed = compose.onNodeWithText(formatDuration(20_000))
            val total = compose.onNodeWithText(formatDuration(180_000))
            val leading = elapsed.fetchSemanticsNode().boundsInRoot.left
            val trailing = total.fetchSemanticsNode().boundsInRoot.right
            for (hidden in listOf(listOf(ELAPSED_TIME), listOf(TOTAL_TIME), listOf(ELAPSED_TIME, TOTAL_TIME))) {
                compose.runOnIdle {
                    snapshot.value = configuration(hidden = hidden, appearance = snapshot.value.appearance)
                }
                if (ELAPSED_TIME in hidden) elapsed.assertDoesNotExist()
                else assertEquals(leading, elapsed.fetchSemanticsNode().boundsInRoot.left, 1f)
                if (TOTAL_TIME in hidden) total.assertDoesNotExist()
                else assertEquals(trailing, total.fetchSemanticsNode().boundsInRoot.right, 1f)
                compose.runOnIdle {
                    assertSame(state, seekInput.state)
                    assertSame(interactions, seekInput.interactions)
                    val current = bounds.getValue(DefaultPlayerSection.PROGRESS)
                    if (hidden.size == 2) assertTrue(current.height < full.height)
                    else assertEquals(full.height, current.height, 1f)
                }
                slider().performSemanticsAction(SemanticsActions.SetProgress) { it(90_000f) }
            }
        }
        compose.runOnIdle {
            assertEquals(ModernSeekbarStyle.entries.size * 3, seeks.size)
            assertTrue(seeks.all { it == 90_000 })
        }
    }

    @Test fun activeSeekSurvivesLabelVisibilityChangeAndCommitsOnlyOnCompletion() {
        content()
        val original = compose.runOnIdle { seekInput.state }
        slider().performTouchInput { down(Offset(width * 0.2f, centerY)); moveTo(Offset(width * 0.4f, centerY)) }
        compose.runOnIdle {
            assertTrue(seeks.isEmpty())
            snapshot.value = configuration(hidden = listOf(ELAPSED_TIME, TOTAL_TIME))
        }
        slider().performTouchInput { moveTo(Offset(width * 0.8f, centerY)); up() }
        compose.runOnIdle { assertSame(original, seekInput.state); assertEquals(1, seeks.size) }
    }

    @Test fun minimalFlowKeepsExactlyOneOfEveryProtectedActionInEstablishedInternalOrder() {
        compose.runOnIdle { snapshot.value = configuration(hidden = DefaultPlayerElement.entries, badge = false) }
        content()
        compose.onNodeWithTag(DefaultPlayerSection.ARTWORK.id).assertDoesNotExist()
        compose.onNodeWithTag(DefaultPlayerSection.METADATA.id).assertDoesNotExist()
        val ids = listOf(R.string.player_shuffle_off, R.string.player_previous_song, R.string.player_play,
            R.string.player_next_song, R.string.player_repeat_off)
        var previousRight = Float.NEGATIVE_INFINITY
        ids.forEach { id ->
            val description = compose.activity.getString(id)
            compose.onAllNodesWithContentDescription(description).assertCountEquals(1)
            val node = compose.onNodeWithContentDescription(description).assertHasClickAction()
            assertTrue(node.fetchSemanticsNode().boundsInRoot.left >= previousRight - 1f)
            previousRight = node.fetchSemanticsNode().boundsInRoot.right
            node.performClick()
        }
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.player_more_actions)).performClick()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.player_open_queues)).performClick()
        compose.runOnIdle { assertEquals(listOf("shuffle", "previous", "play", "next", "repeat", "more", "queue"), calls) }
        slider().assertExists()
    }

    @Test fun shortLargeFontFlowScrollsWithoutOverlapAndCollapsesNeighboringHiddenSections() {
        compose.runOnIdle {
            height.value = 330
            fontScale.value = 1.6f
            displayedSong.value = song().copy(title = "A long title ".repeat(25))
            snapshot.value = configuration(order = DefaultPlayerSection.entries.reversed(), badge = false)
        }
        content()
        compose.runOnIdle {
            assertOrder(DefaultPlayerSection.entries.reversed())
            assertTrue(scroll.maxValue > 0)
        }
        compose.onNodeWithTag(DefaultPlayerSection.ARTWORK.id).performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            snapshot.value = configuration(hidden = listOf(ARTWORK, TITLE, ARTIST, ALBUM), badge = false)
        }
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.player_play))
            .performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(setOf(DefaultPlayerSection.UTILITY_ACTIONS, DefaultPlayerSection.PROGRESS,
                DefaultPlayerSection.PLAYBACK_CONTROLS), bounds.keys)
            assertOrder(listOf(DefaultPlayerSection.UTILITY_ACTIONS, DefaultPlayerSection.PROGRESS,
                DefaultPlayerSection.PLAYBACK_CONTROLS))
        }
    }

    @Test fun carouselPagesShareChildVisibilityAndNeverPublishAbsentMetadataDestinations() {
        val hidden = mutableStateOf(listOf(TITLE))
        val published = mutableListOf<Rect>()
        compose.setContent {
            MaterialTheme {
                val current = configuration(hidden = hidden.value, badge = false)
                val plan = DefaultPlayerRuntimePlan.from(current, DefaultPlayerArrangement.Vertical)
                val presentation = rememberModernArtworkCarouselPresentation(song(), song(2), song(3), {}, {})
                ModernPlayerMetadataCarousel(presentation.songs, presentation.state,
                    remember { AudioQualityRepository(compose.activity) }, ModernArtworkTransitionStyle.SLIDE,
                    ModernPlayerDefaults.style(), runtimePlan = plan, loadExpandedMetadata = false,
                    onPersistentContentBoundsChanged = { published += it })
            }
        }
        for (id in 1L..3L) compose.onAllNodesWithText(song(id).title, useUnmergedTree = true).assertCountEquals(0)
        compose.runOnIdle { assertTrue(published.isNotEmpty()); published.clear(); hidden.value = listOf(TITLE, ARTIST) }
        compose.runOnIdle { assertTrue(published.isEmpty()) }
        compose.runOnIdle { hidden.value = listOf(ARTIST) }
        compose.runOnIdle { assertTrue(published.isNotEmpty()); assertTrue(published.all { it.height > 0f }) }
    }

    private fun slider() = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))

    private fun assertOrder(order: List<DefaultPlayerSection>) {
        order.zipWithNext().forEach { (before, after) ->
            assertTrue("$before must precede $after", bounds.getValue(before).bottom <= bounds.getValue(after).top + 1f)
        }
    }

    private fun assertRectEquals(expected: Rect, actual: Rect, label: String = "bounds") {
        assertEquals("$label left", expected.left, actual.left, 1f)
        assertEquals("$label top", expected.top, actual.top, 1f)
        assertEquals("$label right", expected.right, actual.right, 1f)
        assertEquals("$label bottom", expected.bottom, actual.bottom, 1f)
    }

    companion object {
        private fun configuration(
            hidden: List<DefaultPlayerElement> = emptyList(),
            order: List<DefaultPlayerSection> = DefaultPlayerSection.entries,
            badge: Boolean = true,
            appearance: ModernPlayerAppearance = ModernPlayerAppearance.Default
        ) = DefaultPlayerConfigurationSnapshot(
            appearance.copy(layout = appearance.layout.copy(showAudioQualityBadge = badge)),
            normalizeDefaultPlayerLayout(DefaultPlayerLayoutRequest(
                sections = order.map { DefaultPlayerSectionRequest(it.id) },
                hiddenElementIds = hidden.map { it.id })).configuration)

        private fun song(id: Long = 1) = Song(id, "Title $id", "Artist $id", "Album $id", 1, 180_000,
            Uri.parse("content://media/$id"), "/fixture/$id.flac", "/fixture", Uri.parse("content://art/$id"))
    }
}
