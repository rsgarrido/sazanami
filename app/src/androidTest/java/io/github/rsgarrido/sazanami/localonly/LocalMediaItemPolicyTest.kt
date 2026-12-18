package io.github.rsgarrido.sazanami.localonly

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.util.concurrent.SettableFuture
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class LocalMediaItemPolicyTest {

    private fun item(id: String, uri: String, artwork: String? = null): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Track $id")
                    .setArtworkUri(artwork?.let(Uri::parse))
                    .build()
            )
            .build()

    private val localItems = listOf(
        item("1", "content://media/external/audio/media/1", "content://io.github.rsgarrido.sazanami.embeddedartwork/1"),
        item("2", "file:///storage/emulated/0/Music/track.flac", "file:///data/user/0/app/files/cover.jpg"),
        item("3", "/storage/emulated/0/Music/track.mp3"),
        item("4", "android.resource://io.github.rsgarrido.sazanami/raw/sample")
    )

    @Test fun localItemsAreAcceptedUnchanged() {
        assertNull(LocalMediaItemPolicy.firstRejection(localItems))
        val accepted = LocalMediaItemPolicy.requireLocal(localItems)
        assertEquals(localItems.size, accepted.size)
        localItems.indices.forEach { assertSame(localItems[it], accepted[it]) }
    }

    @Test fun mediaIdOnlyRequestsAreLeftForLibraryResolution() {
        val browse = MediaItem.Builder().setMediaId("song:42").build()
        val search = MediaItem.Builder()
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery("tide").build())
            .build()
        assertNull(LocalMediaItemPolicy.firstRejection(listOf(browse, search)))
    }

    @Test fun remoteMediaUrisAreRejected() {
        listOf(
            "https://example.invalid/track.flac",
            "http://example.invalid/track.flac",
            "HTTPS://example.invalid/track.flac",
            "Http://example.invalid/track.flac",
            "rtsp://example.invalid/stream",
            "rtmp://example.invalid/live",
            "udp://203.0.113.1:5000",
            "data:audio/mpeg;base64,AAAA",
            " content://media/external/audio/media/1",
            "CONTENT://media/external/audio/media/1"
        ).forEach { uri ->
            val rejection = LocalMediaItemPolicy.rejectionFor(item("x", uri))
            assertNotNull(uri, rejection)
        }
    }

    @Test fun remoteRequestedMediaUriIsRejected() {
        val remote = MediaItem.Builder()
            .setRequestMetadata(
                MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse("https://example.invalid/a.mp3")).build()
            )
            .build()
        val local = MediaItem.Builder()
            .setRequestMetadata(
                MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse("content://media/external/audio/media/1")).build()
            )
            .build()
        assertNotNull(LocalMediaItemPolicy.rejectionFor(remote))
        assertNull(LocalMediaItemPolicy.rejectionFor(local))
    }

    @Test fun secondaryConfigurationsCannotBypassThePolicy() {
        val remoteSubtitle = MediaItem.Builder()
            .setUri("content://media/external/audio/media/1")
            .setSubtitleConfigurations(
                listOf(
                    MediaItem.SubtitleConfiguration.Builder(Uri.parse("https://example.invalid/lyrics.vtt"))
                        .setMimeType(MimeTypes.TEXT_VTT)
                        .build()
                )
            )
            .build()
        val localSubtitle = remoteSubtitle.buildUpon()
            .setSubtitleConfigurations(
                listOf(
                    MediaItem.SubtitleConfiguration.Builder(Uri.parse("file:///storage/emulated/0/Music/track.vtt"))
                        .setMimeType(MimeTypes.TEXT_VTT)
                        .build()
                )
            )
            .build()
        val drm = MediaItem.Builder()
            .setUri("content://media/external/audio/media/1")
            .setDrmConfiguration(
                MediaItem.DrmConfiguration.Builder(C.WIDEVINE_UUID)
                    .setLicenseUri("https://example.invalid/license")
                    .build()
            )
            .build()
        val drmWithoutLicenseUri = drm.buildUpon()
            .setDrmConfiguration(MediaItem.DrmConfiguration.Builder(C.WIDEVINE_UUID).build())
            .build()
        val ads = MediaItem.Builder()
            .setUri("content://media/external/audio/media/1")
            .setAdsConfiguration(
                MediaItem.AdsConfiguration.Builder(Uri.parse("https://example.invalid/ads.xml")).build()
            )
            .build()

        assertNotNull(LocalMediaItemPolicy.rejectionFor(remoteSubtitle))
        assertNull(LocalMediaItemPolicy.rejectionFor(localSubtitle))
        assertNotNull(LocalMediaItemPolicy.rejectionFor(drm))
        assertNotNull(LocalMediaItemPolicy.rejectionFor(drmWithoutLicenseUri))
        assertNotNull(LocalMediaItemPolicy.rejectionFor(ads))
    }

    @Test fun mixedRequestsAreRejectedAsAWhole() {
        val mixed = localItems.take(2) + item("remote", "https://example.invalid/track.flac") + localItems.drop(2)
        assertNotNull(LocalMediaItemPolicy.firstRejection(mixed))
        try {
            LocalMediaItemPolicy.requireLocal(mixed)
            fail("Mixed request must be rejected")
        } catch (expected: RemoteResourceRejectedException) {
            assertEquals("https", expected.scheme)
        }
    }

    @Test fun remoteArtworkIsRemovedWithoutChangingQueueShape() {
        val artworkBytes = byteArrayOf(1, 2, 3)
        val withRemoteArtwork = item("2", "content://media/external/audio/media/2", "https://example.invalid/cover.jpg")
            .let {
                it.buildUpon()
                    .setMediaMetadata(
                        it.mediaMetadata.buildUpon()
                            .setArtworkData(artworkBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                            .build()
                    )
                    .build()
            }
        val input = listOf(localItems[0], withRemoteArtwork, localItems[1])

        val accepted = LocalMediaItemPolicy.requireLocal(input)

        assertEquals(input.map { it.mediaId }, accepted.map { it.mediaId })
        assertSame(input[0], accepted[0])
        assertSame(input[2], accepted[2])
        val sanitized = accepted[1]
        assertNull(sanitized.mediaMetadata.artworkUri)
        assertArrayEquals(artworkBytes, sanitized.mediaMetadata.artworkData)
        assertEquals("Track 2", sanitized.mediaMetadata.title.toString())
        assertEquals(withRemoteArtwork.localConfiguration, sanitized.localConfiguration)
    }

    @Test fun resolvedItemsAreRevalidatedAfterResolution() {
        // Models a media ID or search resolution that produced a remote URI.
        val resolved = SettableFuture.create<List<MediaItem>>()
        val guarded = LocalMediaItemPolicy.requireLocalResolved(resolved)
        resolved.set(listOf(localItems[0], item("resolved", "https://example.invalid/track.flac")))
        try {
            guarded.get(5, TimeUnit.SECONDS)
            fail("Remote resolved item must fail the request")
        } catch (expected: ExecutionException) {
            assertTrue("${expected.cause}", expected.cause is RemoteResourceRejectedException)
        }

        val localResolved = SettableFuture.create<List<MediaItem>>()
        val localGuarded = LocalMediaItemPolicy.requireLocalResolved(localResolved)
        localResolved.set(localItems)
        assertEquals(localItems, localGuarded.get(5, TimeUnit.SECONDS))
    }

    @Test fun resolvedStartPositionIsPreservedForLocalItems() {
        val resolved = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
        val guarded = LocalMediaItemPolicy.requireLocalResolvedWithStartPosition(resolved)
        resolved.set(MediaSession.MediaItemsWithStartPosition(localItems, 2, 12_345L))

        val result = guarded.get(5, TimeUnit.SECONDS)

        assertEquals(localItems, result.mediaItems)
        assertEquals(2, result.startIndex)
        assertEquals(12_345L, result.startPositionMs)
    }

    @Test fun resolvedStartPositionRequestFailsWhenAnyItemIsRemote() {
        val resolved = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
        val guarded = LocalMediaItemPolicy.requireLocalResolvedWithStartPosition(resolved)
        resolved.set(
            MediaSession.MediaItemsWithStartPosition(
                localItems + item("resolved", "http://example.invalid/track.flac"),
                0,
                C.TIME_UNSET
            )
        )
        try {
            guarded.get(5, TimeUnit.SECONDS)
            fail("Remote resolved item must fail the request")
        } catch (expected: ExecutionException) {
            assertTrue("${expected.cause}", expected.cause is RemoteResourceRejectedException)
        }
        assertFalse(guarded.isCancelled)
    }
}
