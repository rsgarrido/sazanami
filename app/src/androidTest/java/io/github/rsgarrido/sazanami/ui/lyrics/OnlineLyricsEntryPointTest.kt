package io.github.rsgarrido.sazanami.ui.lyrics

import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.lyrics.LyricsPlaybackUiState
import io.github.rsgarrido.sazanami.lyrics.LyricsUnavailableReason
import io.github.rsgarrido.sazanami.online.OnlineAccessPolicy
import io.github.rsgarrido.sazanami.online.OnlineConsentPersistence
import io.github.rsgarrido.sazanami.online.OnlineConsentRecord
import io.github.rsgarrido.sazanami.online.OnlineDisclosure
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineLyricsSearchHost
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.lyrics.LrclibLookupQuery
import io.github.rsgarrido.sazanami.online.lyrics.LrclibSearchQuery
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsLookupResult
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsSearchResult
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsTrack
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFeatureAvailability
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsOrigin
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSource
import io.github.rsgarrido.sazanami.testing.EnglishComposeTestActivity
import io.github.rsgarrido.sazanami.ui.player.rememberPlayerLyricsTransitionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The lyrics screen offers online search only where the feature exists in the build and the user
 * has authorized it. No search controller is created and nothing is sent by showing the screen.
 */
class OnlineLyricsEntryPointTest {
    @get:Rule val compose = createAndroidComposeRule<EnglishComposeTestActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var controllers = 0

    @After fun closeScope() = scope.cancel()

    private fun text(id: Int) = compose.activity.getString(id)

    /** Answers nothing: these tests never open a search. */
    private object UnusedSource : OnlineLyricsSource {
        override val providerId = OnlineLyricsOrigin.SYNTHETIC_PROVIDER_ID
        override val displayName = "Synthetic"
        override val isSynthetic = true
        override val developmentNoticeRes: Int? = null
        override suspend fun lookup(operation: OnlineOperationScope, query: LrclibLookupQuery, target: OnlineLyricsTrack):
            OnlineLyricsLookupResult = error("No search is opened")
        override suspend fun search(operation: OnlineOperationScope, query: LrclibSearchQuery, target: OnlineLyricsTrack):
            OnlineLyricsSearchResult = error("No search is opened")
    }

    private class MemoryConsent(initial: OnlineConsentRecord) : OnlineConsentPersistence {
        private val stored = MutableStateFlow(initial)
        override val records = stored
        override suspend fun update(transform: (OnlineConsentRecord) -> OnlineConsentRecord): OnlineConsentRecord =
            transform(stored.value).let { it.copy(revision = stored.value.revision + 1) }.also { stored.value = it }
        override suspend fun reset(): OnlineConsentRecord = OnlineConsentRecord(revision = stored.value.revision + 1).also { stored.value = it }
    }

    private fun policy(lyrics: Boolean): OnlineAccessPolicy {
        val record = OnlineConsentRecord(
            masterEnabled = true,
            enabledFeatures = if (lyrics) setOf(OnlineFeature.LYRICS) else emptySet(),
            acknowledgedDisclosureVersion = OnlineDisclosure.CURRENT_VERSION,
            revision = 1L
        )
        return OnlineAccessPolicy(MemoryConsent(record), scope).also { runBlocking { withTimeout(5_000) { it.awaitLoadAttempt() } } }
    }

    private fun host(availability: OnlineLyricsFeatureAvailability, access: OnlineAccessPolicy?) = OnlineLyricsSearchHost(
        availability = availability,
        policy = { access ?: error("The policy is never needed") },
        createController = { controllers++; error("No search is opened") },
        currentTrackKey = flowOf(null),
        scope = scope
    )

    private val song = Song(
        id = 1, title = "Tide", artist = "Sazanami Test Ensemble", album = "Shoreline", trackNumber = 1,
        duration = 215_000, uri = Uri.parse("content://song"), filePath = "/Music/01 Tide.flac",
        folderPath = "/Music", albumArtUri = null, displayName = "01 Tide.flac", relativePath = "Music/"
    )

    private fun show(host: OnlineLyricsSearchHost?) {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalOnlineLyricsSearch provides host) {
                    LyricsScreen(
                        state = LyricsPlaybackUiState.Unavailable(song, LyricsUnavailableReason.NotFound),
                        isPlaying = false,
                        transitionState = rememberPlayerLyricsTransitionState(true) {},
                        interactive = true,
                        onBack = {},
                        onPlayPause = {},
                        onSeek = {},
                        onSuspendAutoFollow = {},
                        onReturnToCurrentLine = {},
                        onRescan = {},
                        onOpenSettings = {}
                    )
                }
            }
        }
    }

    private fun assertNoEntryPoint() {
        compose.onNodeWithText(text(R.string.online_lyrics_search_entry)).assertDoesNotExist()
        // Without the lyrics editor either, the header has no overflow menu at all.
        compose.onNodeWithTag(LyricsActionsTag).assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, controllers) }
    }

    @Test fun nothingIsOfferedWithoutTheSearchHost() {
        show(null)
        assertNoEntryPoint()
    }

    @Test fun nothingIsOfferedWhereTheFeatureIsUnavailable() {
        show(host(OnlineLyricsFeatureAvailability.Unavailable, access = null))
        assertNoEntryPoint()
    }

    @Test fun nothingIsOfferedUntilLyricsAreAuthorized() {
        show(host(OnlineLyricsFeatureAvailability.decide(false, UnusedSource), policy(lyrics = false)))
        assertNoEntryPoint()
    }

    @Test fun authorizedLyricsOfferBothEntryPointsWithoutOpeningAnything() {
        show(host(OnlineLyricsFeatureAvailability.decide(false, UnusedSource), policy(lyrics = true)))
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTagCount(LyricsActionsTag) == 1
        }
        // The no-lyrics state offers a button, and the header menu an item.
        compose.onNodeWithText(text(R.string.online_lyrics_search_entry)).assertExists()
        compose.onNodeWithTag(LyricsActionsTag).performClick()
        compose.onAllNodesWithTextCount(text(R.string.online_lyrics_search_entry)).let { assertEquals(2, it) }
        compose.runOnIdle { assertEquals("Showing entry points opens nothing", 0, controllers) }
    }

    @Test fun revokingLyricsRemovesTheEntryPoints() {
        val access = policy(lyrics = true)
        show(host(OnlineLyricsFeatureAvailability.decide(false, UnusedSource), access))
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(LyricsActionsTag) == 1 }
        runBlocking { access.setFeatureEnabled(OnlineFeature.LYRICS, false) }
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(LyricsActionsTag) == 0 }
        assertNoEntryPoint()
    }
}

private fun androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, *>.onAllNodesWithTagCount(tag: String): Int =
    onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size

private fun androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, *>.onAllNodesWithTextCount(text: String): Int =
    onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size
