package io.github.rsgarrido.sazanami.widget

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import androidx.glance.ExperimentalGlanceApi
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.provideContent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.preferences.AppPreferencesState
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 31)
@OptIn(ExperimentalGlanceApi::class)
class PlayerWidgetHostLayoutInstrumentedTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val snapshot = NowPlayingWidgetSnapshot.EMPTY.copy(
        mediaIdentity = "test-track|occurrence",
        title = "長い曲のタイトル ".repeat(12),
        artist = "Artista con un nombre largo ".repeat(6),
        album = "The album",
        canPrevious = true,
        canPlayPause = true,
        canNext = true,
        canShuffle = true,
        canRepeat = true
    )

    @Test
    fun growingTheSameWidthToNearSquareSelectsStackedArtworkInTheAndroidHost() = runBlocking {
        val provider = PlaybackWidgetProvider.ARTWORK_PLAYER
        val context = withFontScale(1f)
        val views = composePlayer(provider, context)
        withContext(Dispatchers.Main) {
            val host = hostFor(provider, context, views, width = 480, height = 216)
            val wide = artwork(host)
            val wideWidth = wide.width
            val wideEdge = min(wide.width, wide.height)
            assertTrue(wideEdge > 0)
            assertFiveControls(host)

            measureHost(host, width = 480, height = 408)
            val stacked = artwork(host)
            assertEquals(ImageView.ScaleType.FIT_CENTER, stacked.scaleType)
            assertTrue(stacked.width > wideWidth)
            assertTrue(min(stacked.width, stacked.height) > wideEdge)
            assertFiveControls(host)
        }
    }

    @Test
    fun expandedHostKeepsAccessibleControlsAndNavigationWithLongTextAndLargeFonts() = runBlocking {
        val provider = PlaybackWidgetProvider.EXPANDED_PLAYER
        val context = withFontScale(2f)
        val views = composePlayer(provider, context)
        withContext(Dispatchers.Main) {
            val host = hostFor(provider, context, views, width = 280, height = 144)
            val texts = host.hierarchy().filterIsInstance<TextView>().toList()
            val title = texts.first { it.text.toString() == snapshot.title }
            assertEquals(1, title.maxLines)
            assertTrue(title.height > 0)
            assertTrue(texts.any { it.text.toString() == snapshot.artist && it.height > 0 })
            assertTrue(title.clickRegion() != null)
            assertTrue(artwork(host).clickRegion() != null)
            assertFiveControls(host)

            measureHost(host, width = 352, height = 184)
            assertFalse(host.hasAlbumText())
            assertFiveControls(host)
        }
    }

    @Test
    fun expandedHostShowsTheAlbumAtTallSizesOnlyWhenEnabled() = runBlocking {
        val provider = PlaybackWidgetProvider.EXPANDED_PLAYER
        val context = withFontScale(1f)
        val withAlbum = composePlayer(provider, context)
        val withoutAlbum = composePlayer(provider, context, showAlbum = false)
        withContext(Dispatchers.Main) {
            val host = hostFor(provider, context, withAlbum, width = 280, height = 144)
            assertFalse(host.hasAlbumText())
            measureHost(host, width = 288, height = 184)
            assertTrue(host.hasAlbumText())
            host.updateAppWidget(withoutAlbum)
            measureHost(host, width = 288, height = 184)
            assertFalse(host.hasAlbumText())
            assertFiveControls(host)
        }
    }

    private suspend fun composePlayer(
        provider: PlaybackWidgetProvider,
        context: Context,
        showAlbum: Boolean = true
    ): RemoteViews {
        val player = provider.createWidget()
        val appearance = resolveWidgetAppearance(WidgetAppearanceMode.SAZANAMI_DEFAULT, AppPreferencesState())
        return object : GlanceAppWidget() {
            override val sizeMode = player.sizeMode

            override suspend fun provideGlance(context: Context, id: GlanceId) {
                provideContent { player.Content(snapshot, appearance, showAlbum) }
            }
        }.compose(context)
    }

    private fun withFontScale(scale: Float): Context =
        app.createConfigurationContext(Configuration(app.resources.configuration).apply { fontScale = scale })

    private fun hostFor(
        provider: PlaybackWidgetProvider,
        context: Context,
        views: RemoteViews,
        width: Int,
        height: Int
    ): AppWidgetHostView {
        val info = AppWidgetManager.getInstance(context).getInstalledProvidersForPackage(context.packageName, null)
            .single { it.provider == provider.component(context) }
        return AppWidgetHostView(context).apply {
            setAppWidget(AppWidgetManager.INVALID_APPWIDGET_ID, info)
            setPadding(0, 0, 0, 0)
            measureHost(this, width, height)
            updateAppWidget(views)
            measureHost(this, width, height)
        }
    }

    private fun measureHost(host: AppWidgetHostView, width: Int, height: Int) {
        val density = host.resources.displayMetrics.density
        val widthPx = (width * density).roundToInt()
        val heightPx = (height * density).roundToInt()
        host.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        )
        host.layout(0, 0, widthPx, heightPx)
    }

    private fun artwork(host: AppWidgetHostView): ImageView =
        host.hierarchy().filterIsInstance<ImageView>().first {
            it.contentDescription?.toString() == host.context.getString(R.string.widget_open_player_artwork)
        }

    private fun AppWidgetHostView.hasAlbumText(): Boolean =
        hierarchy().filterIsInstance<TextView>().any { it.text.toString() == snapshot.album }

    private fun assertFiveControls(host: AppWidgetHostView) {
        val descriptions = listOf(
            R.string.widget_shuffle_off_action, R.string.widget_previous, R.string.widget_play,
            R.string.widget_next, R.string.widget_repeat_off_action
        ).map(host.context::getString)
        val targetPx = (48 * host.resources.displayMetrics.density).roundToInt()
        val bounds = mutableListOf<Rect>()
        for (description in descriptions) {
            val icon = host.hierarchy().first { it.contentDescription?.toString() == description }
            val button = checkNotNull(icon.clickRegion()) { description }
            assertTrue(description, button.width >= targetPx && button.height >= targetPx)
            val area = Rect(0, 0, button.width, button.height)
            host.offsetDescendantRectToMyCoords(button, area)
            assertTrue(description, Rect(0, 0, host.width, host.height).contains(area))
            assertFalse(description, bounds.any { Rect.intersects(it, area) })
            bounds.add(area)
        }
    }

    private fun View.clickRegion(): View? =
        generateSequence(this) { it.parent as? View }.firstOrNull { it.hasOnClickListeners() }

    private fun View.hierarchy(): Sequence<View> = sequence {
        yield(this@hierarchy)
        val group = this@hierarchy as? ViewGroup ?: return@sequence
        for (child in 0 until group.childCount) yieldAll(group.getChildAt(child).hierarchy())
    }
}
