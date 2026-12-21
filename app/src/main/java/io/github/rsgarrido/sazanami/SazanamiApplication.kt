package io.github.rsgarrido.sazanami

import android.app.Application
import android.content.res.Configuration
import coil.ImageLoader
import coil.ImageLoaderFactory
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecovery
import io.github.rsgarrido.sazanami.data.PlaybackFileUsage
import io.github.rsgarrido.sazanami.localization.AppLocalePresentationRefresh
import io.github.rsgarrido.sazanami.localonly.newLocalOnlyImageLoader

class SazanamiApplication : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        // Every process start, including playback started without the interface: files an
        // interrupted journaled write (lyrics or artwork) may have left half written are refused until recovery checks
        // them. Only installs a lookup; the journals are read on the first playback load.
        PlaybackFileUsage.shared.installInterruptedWrites {
            EmbeddedLyricsRecovery.interruptedWriteTargets(EmbeddedLyricsRecovery.workRoot(noBackupFilesDir))
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Includes system-language and external per-app-language changes while playback is active.
        AppLocalePresentationRefresh.request(this)
    }

    /** Coil's app-wide singleton (AsyncImage, Coil.imageLoader, context.imageLoader): local only. */
    override fun newImageLoader(): ImageLoader = newLocalOnlyImageLoader(this)
}
