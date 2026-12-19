package io.github.rsgarrido.sazanami.localonly

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.drm.DrmSessionManager
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.session.MediaSession
import io.github.rsgarrido.sazanami.data.PlaybackFileUsage

/**
 * Media3 [DataSource] that only opens local resources.
 *
 * Two independent layers:
 * 1. Every [open] checks the requested scheme against [LocalResourcePolicy] before delegating.
 * 2. The delegate is a [DefaultDataSource] whose base (network) source is [RejectingDataSource],
 *    so even a scheme that DefaultDataSource does not route locally can never reach an HTTP stack.
 *
 * DefaultDataSource's other non-local routes (rtmp, udp, data) are excluded by layer 1.
 * Local content, file and android.resource URIs use exactly the same DefaultDataSource readers as
 * before, so local playback, seeking and extraction are unchanged.
 */
@OptIn(UnstableApi::class)
class LocalOnlyDataSource internal constructor(
    private val delegate: DataSource
) : DataSource {

    @OptIn(UnstableApi::class)
    class Factory(context: Context) : DataSource.Factory {
        private val localDataSourceFactory =
            DefaultDataSource.Factory(context.applicationContext, RejectingDataSource.Factory)

        override fun createDataSource(): DataSource =
            LocalOnlyDataSource(localDataSourceFactory.createDataSource())
    }

    override fun addTransferListener(transferListener: TransferListener) {
        delegate.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        LocalResourcePolicy.requireLocalScheme(dataSpec.uri.scheme)
        // On a loading thread: an in-app write committing this file finishes before any read.
        PlaybackFileUsage.shared.awaitUnfenced(PlaybackFileUsage.keys(dataSpec.uri.toString()))
        return delegate.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        delegate.read(buffer, offset, length)

    override fun getUri(): Uri? = delegate.uri

    override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders

    override fun close() {
        delegate.close()
    }
}

/**
 * Playback media source factory: DefaultMediaSourceFactory reading through [LocalOnlyDataSource]
 * (media and any subtitle sidecars), with DRM disabled. Sazanami plays no DRM content, and DRM
 * license requests use Media3's own HTTP data source rather than the player's DataSource.
 * Items without a DRM configuration already resolve to DRM_UNSUPPORTED, so local playback is
 * unchanged. Every player built with it records the files it holds ([PlaybackFileTrackingMediaSourceFactory]).
 */
@OptIn(UnstableApi::class)
fun localOnlyMediaSourceFactory(
    context: Context,
    extractorsFactory: ExtractorsFactory
): MediaSource.Factory = PlaybackFileTrackingMediaSourceFactory(
    DefaultMediaSourceFactory(LocalOnlyDataSource.Factory(context), extractorsFactory)
        .setDrmSessionManagerProvider { DrmSessionManager.DRM_UNSUPPORTED }
)

/** Stand-in for DefaultDataSource's network source: refuses every request before any I/O. */
@OptIn(UnstableApi::class)
internal object RejectingDataSource : DataSource {
    object Factory : DataSource.Factory {
        override fun createDataSource(): DataSource = RejectingDataSource
    }

    override fun addTransferListener(transferListener: TransferListener) = Unit

    override fun open(dataSpec: DataSpec): Long =
        throw RemoteResourceRejectedException(dataSpec.uri.scheme)

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        throw IllegalStateException("RejectingDataSource is never opened")

    override fun getUri(): Uri? = null

    override fun close() = Unit
}

/**
 * Bitmap loader for the media session (notification, lock screen, Android Auto and legacy
 * session artwork). Media3's default reads artwork URIs through DefaultDataSource, which would
 * fetch http(s) artwork once the app holds INTERNET; this one reads only local URIs.
 *
 * Decoding mirrors Media3's default session loader (session dimension limit, shared bitmaps);
 * the session still adds its usual size limiting, API 29 workaround and caching when built.
 */
@OptIn(UnstableApi::class)
fun localOnlySessionBitmapLoader(context: Context): BitmapLoader =
    DataSourceBitmapLoader.Builder(context.applicationContext)
        .setDataSourceFactory(LocalOnlyDataSource.Factory(context))
        .setMaximumOutputDimension(MediaSession.getBitmapDimensionLimit(context.applicationContext))
        .setMakeShared(true)
        .build()
