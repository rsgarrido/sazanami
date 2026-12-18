package io.github.rsgarrido.sazanami.localonly

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors

/**
 * Validates media items that controllers hand to the playback session.
 *
 * Media3 controllers send [MediaItem.localConfiguration] across processes, so without this check
 * any connected controller could queue an http(s) or other network URI straight into ExoPlayer.
 *
 * Requests are all-or-nothing: if any item is non-local the whole request is rejected, so the
 * queue is never partially modified and start indices keep their meaning. Accepted items keep
 * their order and count; only a non-local artwork URI is removed (the session bitmap loader would
 * refuse it anyway, and other artwork consumers then never see it).
 */
@OptIn(UnstableApi::class)
object LocalMediaItemPolicy {

    /** The first reason [items] must be rejected, or null when every item is local. */
    fun firstRejection(items: List<MediaItem>): RemoteResourceRejectedException? {
        for (item in items) rejectionFor(item)?.let { return it }
        return null
    }

    fun rejectionFor(item: MediaItem): RemoteResourceRejectedException? {
        // A legacy playFromUri request: never played directly, but an explicit remote request
        // must not silently fall back to resolving something else.
        item.requestMetadata.mediaUri?.let { uri ->
            if (!LocalResourcePolicy.isLocalScheme(uri.scheme)) {
                return RemoteResourceRejectedException(uri.scheme, "Non-local requested media URI")
            }
        }
        val configuration = item.localConfiguration ?: return null
        if (!LocalResourcePolicy.isLocalScheme(configuration.uri.scheme)) {
            return RemoteResourceRejectedException(configuration.uri.scheme, "Non-local media URI")
        }
        for (subtitle in configuration.subtitleConfigurations) {
            if (!LocalResourcePolicy.isLocalScheme(subtitle.uri.scheme)) {
                return RemoteResourceRejectedException(subtitle.uri.scheme, "Non-local subtitle URI")
            }
        }
        // DRM license requests use Media3's own HTTP data source, not the player's DataSource, and
        // ad tags are network-only. Sazanami plays neither, so any such configuration is rejected.
        configuration.drmConfiguration?.let { drm ->
            return RemoteResourceRejectedException(drm.licenseUri?.scheme, "DRM configuration")
        }
        configuration.adsConfiguration?.let { ads ->
            return RemoteResourceRejectedException(ads.adTagUri.scheme, "Ads configuration")
        }
        return null
    }

    /**
     * Returns [items] with non-local artwork removed, or throws [RemoteResourceRejectedException]
     * if any item is non-local. Apply this to the final, resolved items handed to the player.
     */
    fun requireLocal(items: List<MediaItem>): List<MediaItem> {
        firstRejection(items)?.let { throw it }
        return items.map(::withoutNonLocalArtwork)
    }

    /** Applies [requireLocal] to resolved session items; a rejection fails the returned future. */
    fun requireLocalResolved(resolved: ListenableFuture<List<MediaItem>>): ListenableFuture<List<MediaItem>> =
        Futures.transform(resolved, { items -> requireLocal(items) }, MoreExecutors.directExecutor())

    /** As [requireLocalResolved]; the start index and position are kept because the item count is. */
    fun requireLocalResolvedWithStartPosition(
        resolved: ListenableFuture<MediaSession.MediaItemsWithStartPosition>
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
        Futures.transform(
            resolved,
            { result ->
                MediaSession.MediaItemsWithStartPosition(
                    requireLocal(result.mediaItems),
                    result.startIndex,
                    result.startPositionMs
                )
            },
            MoreExecutors.directExecutor()
        )

    internal fun withoutNonLocalArtwork(item: MediaItem): MediaItem {
        val artworkUri = item.mediaMetadata.artworkUri ?: return item
        if (LocalResourcePolicy.isLocalScheme(artworkUri.scheme)) return item
        return item.buildUpon()
            .setMediaMetadata(item.mediaMetadata.buildUpon().setArtworkUri(null).build())
            .build()
    }
}
