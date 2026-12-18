package io.github.rsgarrido.sazanami.localonly

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Data source, media source factory and session bitmap loader guards. Every remote host uses the
 * reserved .invalid TLD, and each negative case asserts the guard's own exception, which differs
 * from the failures a missing INTERNET permission or DNS lookup would produce.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class LocalOnlyPlaybackGuardTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var localFile: File
    private val localBytes = ByteArray(4096) { (it % 251).toByte() }

    @Before fun setUp() {
        localFile = File(context.cacheDir, "local_only_${System.nanoTime()}.bin").apply { writeBytes(localBytes) }
    }

    @After fun tearDown() {
        localFile.delete()
    }

    private fun assertRejected(source: DataSource, uri: String) {
        try {
            source.open(DataSpec(Uri.parse(uri)))
            fail("$uri must be rejected")
        } catch (expected: RemoteResourceRejectedException) {
            // Rejected before any I/O.
        } finally {
            source.close()
        }
    }

    private fun readAll(source: DataSource, uri: Uri): ByteArray {
        try {
            source.open(DataSpec(uri))
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(1024)
            while (true) {
                val read = source.read(buffer, 0, buffer.size)
                if (read == C.RESULT_END_OF_INPUT) break
                output.write(buffer, 0, read)
            }
            return output.toByteArray()
        } finally {
            source.close()
        }
    }

    @Test fun dataSourceRejectsRemoteAndVariantSchemes() {
        val factory = LocalOnlyDataSource.Factory(context)
        listOf(
            "https://example.invalid/track.flac",
            "http://example.invalid/track.flac",
            "HTTPS://example.invalid/track.flac",
            "rtmp://example.invalid/live",
            "udp://203.0.113.1:5000",
            "rtsp://example.invalid/stream",
            "data:audio/mpeg;base64,AAAA",
            "FILE://${localFile.absolutePath}",
            "CONTENT://media/external/audio/media/1"
        ).forEach { assertRejected(factory.createDataSource(), it) }
    }

    @Test fun dataSourceStillReadsLocalFiles() {
        val factory = LocalOnlyDataSource.Factory(context)
        assertArrayEquals(localBytes, readAll(factory.createDataSource(), Uri.fromFile(localFile)))
        assertArrayEquals(localBytes, readAll(factory.createDataSource(), Uri.parse(localFile.absolutePath)))
    }

    @Test fun networkFallbackOfDefaultDataSourceIsTheRejectingSource() {
        // Second layer on its own: even past the scheme check, DefaultDataSource's base source rejects.
        val source = DefaultDataSource(context, RejectingDataSource)
        assertRejected(source, "https://example.invalid/track.flac")
        assertRejected(source, "unknown-scheme://example.invalid/track.flac")
    }

    @Test fun playbackMediaSourceFactoryFailsRemoteItemsThroughTheGuard() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val error = AtomicReference<PlaybackException>()
        val failed = CountDownLatch(1)
        lateinit var player: ExoPlayer
        instrumentation.runOnMainSync {
            player = ExoPlayer.Builder(context)
                .setMediaSourceFactory(localOnlyMediaSourceFactory(context, DefaultExtractorsFactory()))
                .build()
            player.volume = 0f
            player.addListener(object : Player.Listener {
                override fun onPlayerError(playbackError: PlaybackException) {
                    error.set(playbackError)
                    failed.countDown()
                }
            })
            player.setMediaItem(MediaItem.fromUri("https://example.invalid/track.mp3"))
            player.prepare()
        }
        try {
            // Media3 retries load errors a few times before reporting them.
            assertTrue("Remote item did not fail", failed.await(30, TimeUnit.SECONDS))
            val causes = generateSequence(error.get() as Throwable?) { it.cause }.toList()
            assertTrue("$causes", causes.any { it is RemoteResourceRejectedException })
        } finally {
            instrumentation.runOnMainSync { player.release() }
        }
    }

    @Test fun sessionBitmapLoaderRejectsRemoteArtwork() {
        val loader = localOnlySessionBitmapLoader(context)
        listOf("https://example.invalid/cover.jpg", "http://example.invalid/cover.jpg").forEach { uri ->
            try {
                loader.loadBitmap(Uri.parse(uri)).get(10, TimeUnit.SECONDS)
                fail("$uri must be rejected")
            } catch (expected: ExecutionException) {
                assertTrue("${expected.cause}", expected.cause is RemoteResourceRejectedException)
            }
        }
        val metadata = MediaMetadata.Builder()
            .setArtworkUri(Uri.parse("https://example.invalid/cover.jpg"))
            .build()
        val future = loader.loadBitmapFromMetadata(metadata)
        assertNotNull(future)
        try {
            future!!.get(10, TimeUnit.SECONDS)
            fail("Remote metadata artwork must be rejected")
        } catch (expected: ExecutionException) {
            assertTrue("${expected.cause}", expected.cause is RemoteResourceRejectedException)
        }
    }

    @Test fun sessionBitmapLoaderStillLoadsLocalArtwork() {
        val image = File(context.cacheDir, "local_only_${System.nanoTime()}.png")
        try {
            image.outputStream().use { output ->
                Bitmap.createBitmap(16, 8, Bitmap.Config.ARGB_8888)
                    .apply { eraseColor(Color.BLUE) }
                    .compress(Bitmap.CompressFormat.PNG, 100, output)
            }
            val bitmap = localOnlySessionBitmapLoader(context)
                .loadBitmap(Uri.fromFile(image))
                .get(10, TimeUnit.SECONDS)
            assertEquals(16, bitmap.width)
            assertEquals(8, bitmap.height)
        } finally {
            image.delete()
        }
    }
}
