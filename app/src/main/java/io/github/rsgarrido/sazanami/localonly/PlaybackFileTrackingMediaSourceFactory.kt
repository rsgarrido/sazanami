package io.github.rsgarrido.sazanami.localonly

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.CmcdConfiguration
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.util.ReleasableExecutor
import androidx.media3.extractor.text.SubtitleParser
import com.google.common.base.Supplier
import io.github.rsgarrido.sazanami.data.PlaybackFileUsage
import java.util.IdentityHashMap

/**
 * Records in [PlaybackFileUsage] which files an ExoPlayer may read: a media period holds its
 * item's file from creation until the player releases it, which covers paused, preloaded and
 * crossfade-standby periods alike. Playback itself is unchanged: every call is delegated, and
 * registering a hold never blocks.
 */
@OptIn(UnstableApi::class)
internal class PlaybackFileTrackingMediaSourceFactory(
    private val delegate: MediaSource.Factory,
    private val usage: PlaybackFileUsage = PlaybackFileUsage.shared
) : MediaSource.Factory {
    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory =
        apply { delegate.setDrmSessionManagerProvider(drmSessionManagerProvider) }

    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory =
        apply { delegate.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy) }

    override fun setCmcdConfigurationFactory(cmcdConfigurationFactory: CmcdConfiguration.Factory): MediaSource.Factory =
        apply { delegate.setCmcdConfigurationFactory(cmcdConfigurationFactory) }

    // Forwarded unchanged; only the wrapped factory acts on Media3's experimental options.
    @OptIn(ExperimentalApi::class)
    override fun experimentalParseSubtitlesDuringExtraction(parseSubtitlesDuringExtraction: Boolean): MediaSource.Factory =
        apply { delegate.experimentalParseSubtitlesDuringExtraction(parseSubtitlesDuringExtraction) }

    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): MediaSource.Factory =
        apply { delegate.setSubtitleParserFactory(subtitleParserFactory) }

    @OptIn(ExperimentalApi::class)
    override fun experimentalSetCodecsToParseWithinGopSampleDependencies(codecFlags: Int): MediaSource.Factory =
        apply { delegate.experimentalSetCodecsToParseWithinGopSampleDependencies(codecFlags) }

    override fun setDownloadExecutor(downloadExecutor: Supplier<ReleasableExecutor>): MediaSource.Factory =
        apply { delegate.setDownloadExecutor(downloadExecutor) }

    override fun getSupportedTypes(): IntArray = delegate.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource =
        TrackedMediaSource(delegate.createMediaSource(mediaItem), usage)

    private class TrackedMediaSource(source: MediaSource, private val usage: PlaybackFileUsage) : WrappingMediaSource(source) {
        // Accessed on the playback thread; synchronized because release may race a late create.
        private val holds = IdentityHashMap<MediaPeriod, PlaybackFileUsage.Holder>()

        override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod {
            val hold = usage.acquire(PlaybackFileUsage.keys(mediaItem.localConfiguration?.uri?.toString()))
            val period = try {
                super.createPeriod(id, allocator, startPositionUs)
            } catch (failure: Throwable) {
                hold.close()
                throw failure
            }
            synchronized(holds) { holds[period] = hold }
            return period
        }

        override fun releasePeriod(mediaPeriod: MediaPeriod) {
            try {
                super.releasePeriod(mediaPeriod)
            } finally {
                synchronized(holds) { holds.remove(mediaPeriod) }?.close()
            }
        }
    }
}
