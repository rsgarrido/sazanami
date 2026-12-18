package io.github.rsgarrido.sazanami

import android.app.Application
import android.content.res.Configuration
import coil.ImageLoader
import coil.ImageLoaderFactory
import io.github.rsgarrido.sazanami.localization.AppLocalePresentationRefresh
import io.github.rsgarrido.sazanami.localonly.newLocalOnlyImageLoader

class SazanamiApplication : Application(), ImageLoaderFactory {
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Includes system-language and external per-app-language changes while playback is active.
        AppLocalePresentationRefresh.request(this)
    }

    /** Coil's app-wide singleton (AsyncImage, Coil.imageLoader, context.imageLoader): local only. */
    override fun newImageLoader(): ImageLoader = newLocalOnlyImageLoader(this)
}
