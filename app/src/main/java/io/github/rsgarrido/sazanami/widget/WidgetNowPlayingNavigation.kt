package io.github.rsgarrido.sazanami.widget

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.glance.appwidget.action.actionStartActivity
import io.github.rsgarrido.sazanami.MainActivity

internal const val OPEN_WIDGET_NOW_PLAYING =
    "io.github.rsgarrido.sazanami.action.OPEN_WIDGET_NOW_PLAYING"

internal fun widgetNowPlayingIntent(context: Context): Intent =
    Intent(context, MainActivity::class.java)
        .setAction(OPEN_WIDGET_NOW_PLAYING)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

internal fun openWidgetNowPlaying(context: Context) = actionStartActivity(widgetNowPlayingIntent(context))

/** Consume the action before Android can reuse this Activity intent on recreation. */
internal fun Intent.consumeWidgetNowPlayingAction(): Boolean {
    if (action != OPEN_WIDGET_NOW_PLAYING) return false
    action = null
    return true
}

internal class WidgetPlayerLaunch {
    private val expiresAt = SystemClock.elapsedRealtime() + 8_000L

    fun remainingMillis(): Long = (expiresAt - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
}

internal enum class WidgetPlayerDestination { WAIT, LIBRARY, PLAYER }

internal fun widgetPlayerDestination(
    hasCurrentSong: Boolean,
    liveSnapshot: NowPlayingWidgetSnapshot?
): WidgetPlayerDestination = when {
    liveSnapshot?.hasMedia == false -> WidgetPlayerDestination.LIBRARY
    hasCurrentSong && liveSnapshot?.hasMedia == true -> WidgetPlayerDestination.PLAYER
    else -> WidgetPlayerDestination.WAIT
}
