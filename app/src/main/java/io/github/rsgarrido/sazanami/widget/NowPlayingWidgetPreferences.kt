package io.github.rsgarrido.sazanami.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class NowPlayingWidgetPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    fun load(appWidgetId: Int): WidgetAppearanceMode {
        if (!appWidgetId.isValidWidgetId()) {
            return WidgetAppearanceMode.FOLLOW_PLAYER_THEME
        }
        return WidgetAppearanceMode.fromStorageValue(storedValue(appWidgetId))
    }

    /** Synchronous persistence ensures the host never receives RESULT_OK before configuration. */
    fun save(appWidgetId: Int, mode: WidgetAppearanceMode): Boolean {
        if (!appWidgetId.isValidWidgetId()) return false
        return synchronized(preferences) {
            preferences.edit().putString(key(appWidgetId), mode.storageValue).commit()
        }
    }

    fun delete(appWidgetId: Int): Boolean {
        if (!appWidgetId.isValidWidgetId()) return false
        return synchronized(preferences) { preferences.edit().remove(key(appWidgetId)).commit() }
    }

    internal fun storedValue(appWidgetId: Int): String? =
        preferences.getString(key(appWidgetId), null)

    internal fun restoreAppearance(
        appWidgetId: Int,
        previous: String?,
        attempted: WidgetAppearanceMode
    ) {
        synchronized(preferences) {
            if (storedValue(appWidgetId) != attempted.storageValue) return
            val key = key(appWidgetId)
            val editor = preferences.edit()
            if (previous == null) editor.remove(key) else editor.putString(key, previous)
            editor.commit()
        }
    }

    private fun key(appWidgetId: Int) = "appearance_mode_$appWidgetId"

    private companion object {
        const val PREFERENCES_NAME = "now_playing_widget_preferences"
    }
}

private fun Int.isValidWidgetId(): Boolean =
    this > 0 && this != AppWidgetManager.INVALID_APPWIDGET_ID

/** Keeps the host result behind durable persistence and the targeted Glance refresh. */
internal suspend fun saveAndRefreshWidgetAppearance(
    appWidgetId: Int,
    mode: WidgetAppearanceMode,
    persist: suspend (Int, WidgetAppearanceMode) -> Boolean,
    refresh: suspend (Int) -> Unit,
    rollback: suspend () -> Unit = {}
): Boolean {
    var saved = false
    return try {
        // Finish a commit that has started so cancellation can compensate for it.
        withContext(NonCancellable) { saved = persist(appWidgetId, mode) }
        currentCoroutineContext().ensureActive()
        if (!saved) {
            withContext(NonCancellable) { rollback() }
            return false
        }
        refresh(appWidgetId)
        currentCoroutineContext().ensureActive()
        true
    } catch (cancelled: CancellationException) {
        if (saved) withContext(NonCancellable) { rollback() }
        throw cancelled
    } catch (_: Exception) {
        if (saved) withContext(NonCancellable) { rollback() }
        false
    }
}
