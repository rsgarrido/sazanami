package io.github.rsgarrido.sazanami.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class StoredWidgetConfiguration(
    val appearance: String?,
    val showAlbum: Boolean?,
    val provider: String? = null
)

internal class NowPlayingWidgetPreferences(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    fun load(appWidgetId: Int, provider: PlaybackWidgetProvider? = null): WidgetAppearanceMode {
        if (!appWidgetId.isValidWidgetId()) {
            return WidgetAppearanceMode.FOLLOW_PLAYER_THEME
        }
        return WidgetAppearanceMode.fromStorageValue(configurationFor(appWidgetId, provider)?.appearance)
    }

    fun showAlbum(appWidgetId: Int, provider: PlaybackWidgetProvider? = null): Boolean =
        configurationFor(appWidgetId, provider)?.showAlbum ?: true

    private fun configurationFor(id: Int, provider: PlaybackWidgetProvider?): StoredWidgetConfiguration? =
        storedConfiguration(id).takeIf { provider == null || it.provider == null || it.provider == provider.name }

    /** Synchronous persistence ensures the host never receives RESULT_OK before configuration. */
    fun save(
        appWidgetId: Int,
        mode: WidgetAppearanceMode,
        showAlbum: Boolean? = null,
        provider: PlaybackWidgetProvider? = null
    ): Boolean {
        if (!appWidgetId.isValidWidgetId()) return false
        return synchronized(preferences) {
            val editor = preferences.edit().putString(key(appWidgetId), mode.storageValue)
            if (showAlbum != null) editor.putBoolean(albumKey(appWidgetId), showAlbum)
            if (provider != null) editor.putString(providerKey(appWidgetId), provider.name)
            editor.commit()
        }
    }

    fun delete(appWidgetId: Int): Boolean {
        if (!appWidgetId.isValidWidgetId()) return false
        return synchronized(preferences) {
            preferences.edit().putConfiguration(appWidgetId, StoredWidgetConfiguration(null, null)).commit()
        }
    }

    internal fun storedConfiguration(appWidgetId: Int): StoredWidgetConfiguration =
        synchronized(preferences) {
            StoredWidgetConfiguration(
                appearance = readString(key(appWidgetId)),
                showAlbum = if (preferences.contains(albumKey(appWidgetId))) {
                    try {
                        preferences.getBoolean(albumKey(appWidgetId), true)
                    } catch (_: ClassCastException) {
                        null
                    }
                } else null,
                provider = readString(providerKey(appWidgetId))
            )
        }

    private fun readString(key: String): String? = try {
        preferences.getString(key, null)
    } catch (_: ClassCastException) {
        null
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
            preferences.edit().putConfiguration(
                appWidgetId,
                previous.copy(showAlbum = if (attemptedShowAlbum != null) previous.showAlbum else current.showAlbum)
            ).commit()
        }
    }

    internal fun remapRestoredWidgets(
        provider: PlaybackWidgetProvider,
        oldIds: IntArray,
        newIds: IntArray,
        ownsRestoredId: (Int) -> Boolean,
        isBound: (Int) -> Boolean
    ): Boolean {
        if (oldIds.isEmpty() || oldIds.size != newIds.size ||
            oldIds.toSet().size != oldIds.size || newIds.toSet().size != newIds.size ||
            oldIds.any { !it.isValidWidgetId() } ||
            newIds.any { !it.isValidWidgetId() || !ownsRestoredId(it) }
        ) return false
        val installation = WidgetInstallation.identity(appContext) ?: return false
        return synchronized(preferences) {
            val before = preferences.all
            val rawJournal = before[RESTORE_JOURNAL] as? String
            val journal = rawJournal?.let { runCatching { JSONObject(it) }.getOrNull() }
                ?.takeIf { it.optString("installation") == installation }
                ?: JSONObject().put("installation", installation)
            val originals = journal.optJSONObject("originals") ?: JSONObject()
            val restored = journal.optJSONObject("restored") ?: JSONObject()
            val pending = oldIds.zip(newIds).filter { (oldId, newId) ->
                val previousSource = restored.optString(newId.toString())
                if (previousSource.isNotEmpty() && previousSource != "${provider.name}:$oldId") return false
                previousSource.isEmpty()
            }
            if (pending.isEmpty()) return true

            // Capture both sides before writing any destination. The same numeric ID can be
            // an old ID in a later callback for another provider or launcher host.
            val affected = (pending.map { it.first } + pending.map { it.second }).toSet()
            for (id in affected) {
                if (!originals.has(id.toString())) {
                    val original = before.configuration(id)
                    originals.put(id.toString(), JSONObject()
                        .put("appearance", original.appearance)
                        .put("album", original.showAlbum)
                        .put("provider", original.provider))
                }
            }
            val editor = preferences.edit()
            for ((oldId, newId) in pending) {
                val original = originals.getJSONObject(oldId.toString())
                val sourceProvider = original.opt("provider") as? String
                val canCopy = sourceProvider == null || sourceProvider == provider.name
                val appearance = (original.opt("appearance") as? String)
                    ?.takeIf { value -> WidgetAppearanceMode.entries.any { it.storageValue == value } }
                    ?.takeIf { canCopy }
                val showAlbum = (original.opt("album") as? Boolean)
                    ?.takeIf { canCopy && provider.supportsAlbum }
                editor.putConfiguration(newId, StoredWidgetConfiguration(appearance, showAlbum, provider.name))
                if (canCopy && oldId !in newIds && !isBound(oldId)) {
                    editor.putConfiguration(oldId, StoredWidgetConfiguration(null, null))
                }
                restored.put(newId.toString(), "${provider.name}:$oldId")
            }
            journal.put("originals", originals).put("restored", restored)
            editor.putString(RESTORE_JOURNAL, journal.toString())
            if (editor.commit()) return true

            // A failed disk commit may still change SharedPreferences' in-process values.
            val rollback = preferences.edit()
            rollback.putString(RESTORE_JOURNAL, rawJournal)
            for (id in affected) rollback.putConfiguration(id, before.configuration(id))
            rollback.commit()
            false
        }
    }

    private fun Map<String, *>.configuration(id: Int) = StoredWidgetConfiguration(
        appearance = get(key(id)) as? String,
        showAlbum = get(albumKey(id)) as? Boolean,
        provider = get(providerKey(id)) as? String
    )

    private fun SharedPreferences.Editor.putConfiguration(id: Int, configuration: StoredWidgetConfiguration) =
        putString(key(id), configuration.appearance)
            .putString(providerKey(id), configuration.provider)
            .apply {
                val showAlbum = configuration.showAlbum
                if (showAlbum == null) remove(albumKey(id)) else putBoolean(albumKey(id), showAlbum)
            }

    private fun key(appWidgetId: Int) = "appearance_mode_$appWidgetId"
    private fun albumKey(appWidgetId: Int) = "show_album_$appWidgetId"
    private fun providerKey(appWidgetId: Int) = "widget_provider_$appWidgetId"

    private companion object {
        const val PREFERENCES_NAME = "now_playing_widget_preferences"
        const val RESTORE_JOURNAL = "widget_restore_journal"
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
