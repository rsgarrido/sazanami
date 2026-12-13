package io.github.rsgarrido.sazanami.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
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
    fun bothProvidersAreDiscoverableWithTheSharedConfigurationActivity() {
        val configuration = ComponentName(context, NowPlayingWidgetConfigurationActivity::class.java)
        val providers = AppWidgetManager.getInstance(context)
            .getInstalledProvidersForPackage(context.packageName, null)
        for (provider in PlaybackWidgetProvider.entries) {
            val info = providers.single { it.provider == provider.component(context) }
            assertEquals(configuration, info.configure)
            assertEquals(provider, PlaybackWidgetProvider.forComponent(context, info.provider))
        }
        assertEquals(
            R.drawable.widget_artwork_player_preview,
            providers.single { it.provider == PlaybackWidgetProvider.ARTWORK_PLAYER.component(context) }.previewImage
        )
        assertNull(PlaybackWidgetProvider.forComponent(context, ComponentName(context, MainActivity::class.java)))
    }

    @Test
    fun savingArtworkAppearanceRefreshesOnlyItsIdAndPreservesTheLegacyAppearance() = runBlocking {
        withIsolatedPreferences { isolated ->
            val preferences = NowPlayingWidgetPreferences(isolated)
            val legacyId = 42
            val artworkId = 43
            assertTrue(preferences.save(legacyId, WidgetAppearanceMode.POCKET_CASSETTE))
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
        }
    }

    @Test
    fun legacyColdSnapshotDefaultsNewFieldsAndUpdatedSnapshotRoundTripsPolicy() {
        withIsolatedPreferences { isolated ->
            isolated.getSharedPreferences("now_playing_widget_snapshot", Context.MODE_PRIVATE)
                .edit().putString("media_identity", "track|occurrence").putString("title", "Track").commit()
            val store = NowPlayingWidgetSnapshotStore(isolated)
            val legacy = store.readCold()
            assertEquals("Track", legacy.title)
            assertFalse(legacy.shuffleEnabled)
            assertEquals(RepeatMode.OFF, legacy.repeatMode)
            assertFalse(legacy.canShuffle)
            assertFalse(legacy.canRepeat)

            val playing = legacy.copy(
                isPlaying = true, shuffleEnabled = true, repeatMode = RepeatMode.ONE,
                canShuffle = true, canRepeat = true
            )
            store.write(playing)
            assertEquals(playing.asColdSnapshot(), NowPlayingWidgetSnapshotStore(isolated).readCold())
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
