package io.github.rsgarrido.sazanami.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class StoredWidgetConfiguration(
    val appearance: String?,
    val showAlbum: Boolean?
)

internal class NowPlayingWidgetPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    fun load(appWidgetId: Int): WidgetAppearanceMode {
        if (!appWidgetId.isValidWidgetId()) {
            return WidgetAppearanceMode.FOLLOW_PLAYER_THEME
        }
        return WidgetAppearanceMode.fromStorageValue(preferences.getString(key(appWidgetId), null))
    }

    fun showAlbum(appWidgetId: Int): Boolean = preferences.getBoolean(albumKey(appWidgetId), true)

    /** Synchronous persistence ensures the host never receives RESULT_OK before configuration. */
    fun save(appWidgetId: Int, mode: WidgetAppearanceMode, showAlbum: Boolean? = null): Boolean {
        if (!appWidgetId.isValidWidgetId()) return false
        return synchronized(preferences) {
            val editor = preferences.edit().putString(key(appWidgetId), mode.storageValue)
            if (showAlbum != null) editor.putBoolean(albumKey(appWidgetId), showAlbum)
            editor.commit()
        }
    }

    fun delete(appWidgetId: Int): Boolean {
        if (!appWidgetId.isValidWidgetId()) return false
        return synchronized(preferences) {
            preferences.edit().remove(key(appWidgetId)).remove(albumKey(appWidgetId)).commit()
        }
    }

    internal fun storedConfiguration(appWidgetId: Int): StoredWidgetConfiguration =
        synchronized(preferences) {
            val albumKey = albumKey(appWidgetId)
            StoredWidgetConfiguration(
                appearance = preferences.getString(key(appWidgetId), null),
                showAlbum = if (preferences.contains(albumKey)) preferences.getBoolean(albumKey, true) else null
            )
        }

    internal fun restoreConfiguration(
        appWidgetId: Int,
        previous: StoredWidgetConfiguration,
        attemptedMode: WidgetAppearanceMode,
        attemptedShowAlbum: Boolean?
    ) {
        synchronized(preferences) {
            val current = storedConfiguration(appWidgetId)
            if (current.appearance != attemptedMode.storageValue) return
            if (attemptedShowAlbum != null && current.showAlbum != attemptedShowAlbum) return
            val editor = preferences.edit().putString(key(appWidgetId), previous.appearance)
            if (attemptedShowAlbum != null) {
                val albumKey = albumKey(appWidgetId)
                val oldAlbum = previous.showAlbum
                if (oldAlbum == null) editor.remove(albumKey) else editor.putBoolean(albumKey, oldAlbum)
            }
            editor.commit()
        }
    }

    private fun key(appWidgetId: Int) = "appearance_mode_$appWidgetId"
    private fun albumKey(appWidgetId: Int) = "show_album_$appWidgetId"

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
