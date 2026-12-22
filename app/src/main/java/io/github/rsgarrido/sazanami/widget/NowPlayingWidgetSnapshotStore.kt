package io.github.rsgarrido.sazanami.widget

import android.content.Context
import io.github.rsgarrido.sazanami.data.backup.SyntheticArtworkPolicy
import io.github.rsgarrido.sazanami.player.RepeatMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object NowPlayingWidgetLiveState {
    private val state = MutableStateFlow<NowPlayingWidgetSnapshot?>(null)
    val updates = state.asStateFlow()

    var snapshot: NowPlayingWidgetSnapshot?
        get() = state.value
        set(value) { state.value = value }
}

internal class NowPlayingWidgetSnapshotStore(
    context: Context,
    /** Decided by the build type; only tests pass another value. */
    private val presentsSynthetic: Boolean = SyntheticArtworkPolicy.PRESENTS_SYNTHETIC
) {
    private val appContext = context.applicationContext
    private val installation by lazy { WidgetInstallation.identity(appContext) }
    private val preferences = appContext.getSharedPreferences(
        "now_playing_widget_snapshot",
        Context.MODE_PRIVATE
    )

    fun readCold(): NowPlayingWidgetSnapshot {
        val identity = installation ?: return NowPlayingWidgetSnapshot.EMPTY
        if (preferences.getString(KEY_INSTALLATION, null) != identity) return NowPlayingWidgetSnapshot.EMPTY
        val mediaIdentity = preferences.getString(KEY_IDENTITY, "").orEmpty()
        if (mediaIdentity.isBlank()) return NowPlayingWidgetSnapshot.EMPTY
        return NowPlayingWidgetSnapshot(
            mediaIdentity = mediaIdentity,
            title = preferences.getString(KEY_TITLE, "").orEmpty(),
            artist = preferences.getString(KEY_ARTIST, "").orEmpty(),
            artworkUri = preferences.getString(KEY_ARTWORK_URI, null)
                ?.takeIf { isWidgetHostArtworkUri(appContext.packageName, it) }
                ?.takeIf {
                    isStoredWidgetArtworkDisplayable(
                        rawUri = it,
                        storedWithoutSynthetic = preferences.getBoolean(KEY_WITHOUT_SYNTHETIC_ARTWORK, false),
                        presentsSynthetic = presentsSynthetic
                    )
                },
            // A process-death snapshot is presentation fallback only. Never claim active playback.
            isPlaying = false,
            canPrevious = preferences.getBoolean(KEY_CAN_PREVIOUS, false),
            canPlayPause = preferences.getBoolean(KEY_CAN_PLAY_PAUSE, false),
            canNext = preferences.getBoolean(KEY_CAN_NEXT, false),
            shuffleEnabled = preferences.getBoolean(KEY_SHUFFLE_ENABLED, false),
            repeatMode = RepeatMode.fromMedia3(preferences.getInt(KEY_REPEAT_MODE, RepeatMode.OFF.toMedia3())),
            canShuffle = preferences.getBoolean(KEY_CAN_SHUFFLE, false),
            canRepeat = preferences.getBoolean(KEY_CAN_REPEAT, false),
            album = preferences.getString(KEY_ALBUM, null).orEmpty()
        )
    }

    fun write(snapshot: NowPlayingWidgetSnapshot) {
        val identity = installation ?: return
        preferences.edit()
            .putString(KEY_INSTALLATION, identity)
            .putString(KEY_IDENTITY, snapshot.mediaIdentity)
            .putString(KEY_TITLE, snapshot.title)
            .putString(KEY_ARTIST, snapshot.artist)
            .putString(KEY_ALBUM, snapshot.album.takeIf(String::isNotEmpty))
            .putString(KEY_ARTWORK_URI, snapshot.artworkUri)
            .putBoolean(KEY_WITHOUT_SYNTHETIC_ARTWORK, !presentsSynthetic)
            .remove(LEGACY_KEY_ARTWORK_CACHE_IDENTITY)
            .remove(LEGACY_KEY_ARTWORK_PATH)
            .putBoolean(KEY_CAN_PREVIOUS, snapshot.canPrevious)
            .putBoolean(KEY_CAN_PLAY_PAUSE, snapshot.canPlayPause)
            .putBoolean(KEY_CAN_NEXT, snapshot.canNext)
            .putBoolean(KEY_SHUFFLE_ENABLED, snapshot.shuffleEnabled)
            .putInt(KEY_REPEAT_MODE, snapshot.repeatMode.toMedia3())
            .putBoolean(KEY_CAN_SHUFFLE, snapshot.canShuffle)
            .putBoolean(KEY_CAN_REPEAT, snapshot.canRepeat)
            .apply()
    }

    private companion object {
        const val KEY_INSTALLATION = "installation"
        const val KEY_IDENTITY = "media_identity"
        const val KEY_TITLE = "title"
        const val KEY_ARTIST = "artist"
        const val KEY_ALBUM = "album"
        const val KEY_ARTWORK_URI = "artwork_uri"
        const val KEY_WITHOUT_SYNTHETIC_ARTWORK = "artwork_without_synthetic"
        const val LEGACY_KEY_ARTWORK_CACHE_IDENTITY = "artwork_cache_identity"
        const val LEGACY_KEY_ARTWORK_PATH = "artwork_path"
        const val KEY_CAN_PREVIOUS = "can_previous"
        const val KEY_CAN_PLAY_PAUSE = "can_play_pause"
        const val KEY_CAN_NEXT = "can_next"
        const val KEY_SHUFFLE_ENABLED = "shuffle_enabled"
        const val KEY_REPEAT_MODE = "repeat_mode"
        const val KEY_CAN_SHUFFLE = "can_shuffle"
        const val KEY_CAN_REPEAT = "can_repeat"
    }
}
