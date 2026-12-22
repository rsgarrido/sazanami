package io.github.rsgarrido.sazanami.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.rsgarrido.sazanami.MainActivity
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.player.PlaybackService
import io.github.rsgarrido.sazanami.player.RepeatMode
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class ArtworkPlayerWidgetInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun allProvidersAreDiscoverableWithTheSharedConfigurationActivity() {
        val configuration = ComponentName(context, NowPlayingWidgetConfigurationActivity::class.java)
        val providers = AppWidgetManager.getInstance(context)
            .getInstalledProvidersForPackage(context.packageName, null)
        val previews = mapOf(
            PlaybackWidgetProvider.NOW_PLAYING to R.drawable.widget_compact_player_preview,
            PlaybackWidgetProvider.EXPANDED_PLAYER to R.drawable.widget_expanded_player_preview,
            PlaybackWidgetProvider.ARTWORK_PLAYER to R.drawable.widget_artwork_player_preview
        )
        assertEquals(previews.keys, PlaybackWidgetProvider.entries.toSet())
        for ((provider, preview) in previews) {
            val info = providers.single { it.provider == provider.component(context) }
            assertEquals(configuration, info.configure)
            assertEquals(provider, PlaybackWidgetProvider.forComponent(context, info.provider))
            assertEquals(context.getString(provider.label), info.loadLabel(context.packageManager))
            assertEquals(preview, info.previewImage)
        }
        assertNull(PlaybackWidgetProvider.forComponent(context, ComponentName(context, MainActivity::class.java)))
    }

    @Test
    fun savingArtworkAppearanceRefreshesOnlyItsIdAndPreservesTheLegacyAppearance() = runBlocking {
        withIsolatedPreferences { isolated ->
            val preferences = NowPlayingWidgetPreferences(isolated)
            val legacyId = 42
            val artworkId = 43
            val expandedId = 44
            assertTrue(preferences.save(legacyId, WidgetAppearanceMode.POCKET_CASSETTE))
            assertTrue(preferences.showAlbum(expandedId))
            assertTrue(preferences.save(expandedId, WidgetAppearanceMode.RETRO_RACK, showAlbum = false))
            val refreshed = mutableListOf<Int>()
            assertTrue(saveAndRefreshWidgetAppearance(
                artworkId,
                WidgetAppearanceMode.SYSTEM_DYNAMIC,
                persist = { id, mode -> preferences.save(id, mode) },
                refresh = { refreshed.add(it) }
            ))
            assertEquals(listOf(artworkId), refreshed)
            assertEquals(WidgetAppearanceMode.POCKET_CASSETTE, preferences.load(legacyId))
            assertEquals(WidgetAppearanceMode.SYSTEM_DYNAMIC, preferences.load(artworkId))
            assertEquals(WidgetAppearanceMode.RETRO_RACK, preferences.load(expandedId))
            assertFalse(preferences.showAlbum(expandedId))
            assertTrue(preferences.delete(expandedId))
            assertTrue(preferences.showAlbum(expandedId))
        }
    }

    @Test
    fun cancelledRefreshRestoresTheStoredAppearanceAndAbsentAlbumSetting() = runBlocking {
        withIsolatedPreferences { isolated ->
            val preferences = NowPlayingWidgetPreferences(isolated)
            val expandedId = 44
            val before = preferences.storedConfiguration(expandedId)
            val attempted = WidgetAppearanceMode.CLASSIC_WHEEL

            try {
                saveAndRefreshWidgetAppearance(
                    appWidgetId = expandedId,
                    mode = attempted,
                    persist = { id, mode -> preferences.save(id, mode, showAlbum = false) },
                    refresh = { throw CancellationException("Configuration closed") },
                    rollback = { preferences.restoreConfiguration(expandedId, before, attempted, false) }
                )
                throw AssertionError("Configuration cancellation was swallowed")
            } catch (_: CancellationException) {
                assertEquals(before, preferences.storedConfiguration(expandedId))
                assertTrue(preferences.showAlbum(expandedId))
            }
        }
    }

    @Test
    fun legacyColdSnapshotDefaultsNewFieldsAndUpdatedSnapshotRoundTripsPolicy() {
        withIsolatedPreferences { isolated ->
            val store = NowPlayingWidgetSnapshotStore(isolated)
            val raw = isolated.getSharedPreferences("now_playing_widget_snapshot", Context.MODE_PRIVATE)
            raw.edit().putString("media_identity", "track|occurrence").putString("title", "Track")
                .putBoolean("can_play_pause", true).commit()
            // Old backups contain no installation identity. Their display and actions are stale.
            assertEquals(NowPlayingWidgetSnapshot.EMPTY, store.readCold())
            store.write(NowPlayingWidgetSnapshot.EMPTY)
            raw.edit().putString("media_identity", "track|occurrence").putString("title", "Track")
                .remove("shuffle_enabled").remove("repeat_mode").remove("can_shuffle").remove("can_repeat")
                .commit()
            val legacy = store.readCold()
            assertEquals("Track", legacy.title)
            assertEquals("", legacy.album)
            assertFalse(legacy.shuffleEnabled)
            assertEquals(RepeatMode.OFF, legacy.repeatMode)
            assertFalse(legacy.canShuffle)
            assertFalse(legacy.canRepeat)

            val playing = legacy.copy(
                isPlaying = true, shuffleEnabled = true, repeatMode = RepeatMode.ONE,
                canShuffle = true, canRepeat = true, album = "Album"
            )
            store.write(playing)
            assertEquals(playing.asColdSnapshot(), NowPlayingWidgetSnapshotStore(isolated).readCold())
            raw.edit().putString("installation", "another-installation").commit()
            assertEquals(NowPlayingWidgetSnapshot.EMPTY, store.readCold())
        }
    }

    @Test
    fun coldArtworkStoredByABuildThatShowsSyntheticArtworkIsNotShownByOneThatDoesNot() {
        withIsolatedPreferences { isolated ->
            val debug = NowPlayingWidgetSnapshotStore(isolated, presentsSynthetic = true)
            val release = NowPlayingWidgetSnapshotStore(isolated, presentsSynthetic = false)
            val saved = "content://${isolated.packageName}.visualassets/album-front/album_key/ref.image/display"
            val embedded = "content://${isolated.packageName}.embeddedartwork/v2/source/art.png"
            val snapshot = NowPlayingWidgetSnapshot.EMPTY.copy(mediaIdentity = "track|occurrence", title = "Track", artworkUri = saved)

            debug.write(snapshot)
            assertEquals(saved, debug.readCold().artworkUri)
            assertNull(release.readCold().artworkUri)
            assertEquals("Only the image is left out", "Track", release.readCold().title)

            debug.write(snapshot.copy(artworkUri = embedded))
            assertEquals(embedded, release.readCold().artworkUri)

            // Published by the release build itself: resolved without synthetic artwork.
            release.write(snapshot)
            assertEquals(saved, release.readCold().artworkUri)
        }
    }

    @Test
    fun restoreRemapsOverlappingIdsAcrossProvidersWithoutReplayingOverUserEdits() {
        withIsolatedPreferences { isolated ->
            val prefs = NowPlayingWidgetPreferences(isolated)
            val compact = PlaybackWidgetProvider.NOW_PLAYING
            val expanded = PlaybackWidgetProvider.EXPANDED_PLAYER
            val artwork = PlaybackWidgetProvider.ARTWORK_PLAYER
            val bound = mapOf(12 to compact, 13 to compact, 20 to expanded, 21 to artwork, 30 to artwork)
            fun remap(provider: PlaybackWidgetProvider, from: IntArray, to: IntArray) =
                prefs.remapRestoredWidgets(provider, from, to, { bound[it] == provider }, { it in bound })

            assertTrue(prefs.save(11, WidgetAppearanceMode.SYSTEM_DYNAMIC)) // v1.4.0 has no owner key.
            assertTrue(prefs.save(12, WidgetAppearanceMode.RETRO_RACK, provider = compact))
            assertTrue(prefs.save(13, WidgetAppearanceMode.POCKET_CASSETTE, false, expanded))
            assertTrue(prefs.save(30, WidgetAppearanceMode.CLASSIC_WHEEL, provider = artwork))
            assertTrue(remap(compact, intArrayOf(11, 12), intArrayOf(12, 13)))
            assertEquals(StoredWidgetConfiguration(null, null), prefs.storedConfiguration(11))
            assertEquals(WidgetAppearanceMode.SYSTEM_DYNAMIC, prefs.load(12, compact))
            assertEquals(WidgetAppearanceMode.RETRO_RACK, prefs.load(13, compact))

            assertTrue(remap(expanded, intArrayOf(13), intArrayOf(20)))
            assertEquals(WidgetAppearanceMode.POCKET_CASSETTE, prefs.load(20, expanded))
            assertFalse(prefs.showAlbum(20, expanded))
            assertEquals(WidgetAppearanceMode.RETRO_RACK, prefs.load(13, compact))
            assertEquals(WidgetAppearanceMode.CLASSIC_WHEEL, prefs.load(30, artwork))

            assertTrue(prefs.save(20, WidgetAppearanceMode.POCKET_DISC, true, expanded))
            assertTrue(remap(expanded, intArrayOf(13), intArrayOf(20)))
            assertEquals(WidgetAppearanceMode.POCKET_DISC, prefs.load(20, expanded))
            assertTrue(prefs.showAlbum(20, expanded))
            assertFalse(remap(expanded, intArrayOf(13), intArrayOf(21)))
            assertFalse(remap(compact, intArrayOf(11, 11), intArrayOf(12, 13)))
            assertEquals(WidgetAppearanceMode.RETRO_RACK, prefs.load(13, compact))
        }
    }

    @Test
    fun missingInvalidAndMismatchedRestoreSourcesUseOnlyCompatiblePreferences() {
        withIsolatedPreferences { isolated ->
            val provider = PlaybackWidgetProvider.EXPANDED_PLAYER
            val other = PlaybackWidgetProvider.ARTWORK_PLAYER
            val prefs = NowPlayingWidgetPreferences(isolated)
            isolated.getSharedPreferences("now_playing_widget_preferences", Context.MODE_PRIVATE)
                .edit().putString("appearance_mode_42", "unknown-theme").putBoolean("show_album_42", false)
                .commit()
            assertTrue(prefs.save(43, WidgetAppearanceMode.POCKET_FLIP, provider = other))
            assertTrue(prefs.remapRestoredWidgets(
                provider, intArrayOf(41, 42, 43), intArrayOf(51, 52, 53),
                ownsRestoredId = { it in 51..53 }, isBound = { false }
            ))
            for (id in 51..53) assertEquals(WidgetAppearanceMode.FOLLOW_PLAYER_THEME, prefs.load(id, provider))
            assertTrue(prefs.showAlbum(51, provider))
            assertFalse(prefs.showAlbum(52, provider))
            assertTrue(prefs.showAlbum(53, provider))
            assertEquals(StoredWidgetConfiguration(null, null), prefs.storedConfiguration(42))
            assertEquals(WidgetAppearanceMode.POCKET_FLIP, prefs.load(43, other))
        }
    }

    @Test
    fun failedRestoreCommitRollsBackAndThePlatformMappingCanBeRetried() {
        withIsolatedPreferences { isolated ->
            val original = NowPlayingWidgetPreferences(isolated)
            val provider = PlaybackWidgetProvider.EXPANDED_PLAYER
            assertTrue(original.save(42, WidgetAppearanceMode.POCKET_DISC, false, provider))
            val prefs = isolated.getSharedPreferences("now_playing_widget_preferences", Context.MODE_PRIVATE)
            var failNextCommit = true
            val failingPrefs = object : SharedPreferences by prefs {
                override fun edit(): SharedPreferences.Editor {
                    val editor = prefs.edit()
                    return object : SharedPreferences.Editor by editor {
                        override fun commit(): Boolean {
                            val committed = editor.commit()
                            if (!failNextCommit) return committed
                            failNextCommit = false
                            return false
                        }
                    }
                }
            }
            val failureContext = object : ContextWrapper(isolated) {
                override fun getApplicationContext(): Context = this
                override fun getSharedPreferences(name: String, mode: Int) = failingPrefs
            }
            val receiverPreferences = NowPlayingWidgetPreferences(failureContext)
            fun restore() = receiverPreferences.remapRestoredWidgets(
                provider, intArrayOf(42), intArrayOf(52),
                ownsRestoredId = { it == 52 }, isBound = { it == 52 }
            )

            assertFalse(restore())
            assertEquals(WidgetAppearanceMode.POCKET_DISC, original.load(42, provider))
            assertFalse(original.showAlbum(42, provider))
            assertEquals(StoredWidgetConfiguration(null, null), original.storedConfiguration(52))
            assertTrue(restore())
            assertEquals(WidgetAppearanceMode.POCKET_DISC, original.load(52, provider))
            assertFalse(original.showAlbum(52, provider))
            assertEquals(StoredWidgetConfiguration(null, null), original.storedConfiguration(42))
        }
    }

    @Test
    fun explicitPlayerLaunchActionIsConsumedOnlyOncePerDelivery() {
        val coldStart = widgetNowPlayingIntent(context)
        val warmDelivery = widgetNowPlayingIntent(context)

        assertEquals(ComponentName(context, MainActivity::class.java), coldStart.component)
        assertTrue(coldStart.filterEquals(warmDelivery))
        assertTrue(coldStart.consumeWidgetNowPlayingAction())
        assertFalse(coldStart.consumeWidgetNowPlayingAction())
        assertTrue(warmDelivery.consumeWidgetNowPlayingAction())
        assertFalse(warmDelivery.consumeWidgetNowPlayingAction())
    }

    @Test
    fun coldAndWarmActivityEntryConsumeWidgetActionBeforeRecreation() {
        val coldData = Uri.parse("sazanami-test://widget/cold")
        val warmData = Uri.parse("sazanami-test://widget/warm")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        val launchedActivities = mutableSetOf<MainActivity>()
        val resumedActivities = LinkedBlockingQueue<Pair<MainActivity, Intent>>()
        // ActivityScenario matches against the launch Intent, whose action MainActivity consumes.
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (activity !is MainActivity) return@ActivityLifecycleCallback
            when {
                stage == Stage.PRE_ON_CREATE -> launchedActivities.add(activity)
                stage == Stage.RESUMED && activity in launchedActivities ->
                    resumedActivities.add(activity to Intent(activity.intent))
                stage == Stage.DESTROYED -> launchedActivities.remove(activity)
                else -> Unit
            }
        }

        fun awaitResume(step: String, action: () -> Unit): Pair<MainActivity, Intent> {
            instrumentation.runOnMainSync {
                resumedActivities.clear()
                action()
            }
            return resumedActivities.poll(45, TimeUnit.SECONDS)
                ?: throw AssertionError("MainActivity did not resume after $step")
        }

        instrumentation.runOnMainSync { monitor.addLifecycleCallback(callback) }
        try {
            val (coldActivity, coldIntent) = awaitResume("cold launch") {
                context.startActivity(
                    widgetNowPlayingIntent(context).setData(coldData)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                )
            }
            assertEquals(coldData, coldIntent.data)
            assertNull(coldIntent.action)

            val (warmActivity, warmIntent) = awaitResume("warm launch") {
                coldActivity.startActivity(widgetNowPlayingIntent(coldActivity).setData(warmData))
            }
            assertSame(coldActivity, warmActivity)
            assertEquals(warmData, warmIntent.data)
            assertNull(warmIntent.action)

            val (recreatedActivity, recreatedIntent) = awaitResume("recreation", warmActivity::recreate)
            assertNotSame(warmActivity, recreatedActivity)
            assertNull(recreatedIntent.action)
        } finally {
            instrumentation.runOnMainSync {
                monitor.removeLifecycleCallback(callback)
                launchedActivities.forEach { it.finish() }
            }
            instrumentation.waitForIdleSync()
        }
    }

    @Test
    fun policySessionCommandsAreAdvertisedOnlyToTheWidgetController() = runBlocking {
        withContext(Dispatchers.Main) {
            val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
            for (widgetHint in listOf(false, true)) {
                val future = MediaController.Builder(context, token)
                    .setConnectionHints(Bundle().apply { putBoolean(WIDGET_POLICY_CONTROLLER_HINT, widgetHint) })
                    .buildAsync()
                try {
                    val controller = withContext(Dispatchers.IO) { future.get(8, TimeUnit.SECONDS) }
                    WidgetPolicyCommand.entries.forEach { command ->
                        assertEquals(widgetHint, controller.isSessionCommandAvailable(command.sessionCommand))
                    }
                } finally {
                    MediaController.releaseFuture(future)
                }
            }
        }
    }

    private inline fun withIsolatedPreferences(block: (Context) -> Unit) {
        val isolatedName = "artwork_widget_test_${UUID.randomUUID()}"
        val isolated = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this

            override fun getSharedPreferences(name: String, mode: Int) =
                context.getSharedPreferences(isolatedName, mode)
        }
        try {
            block(isolated)
        } finally {
            context.deleteSharedPreferences(isolatedName)
        }
    }
}
