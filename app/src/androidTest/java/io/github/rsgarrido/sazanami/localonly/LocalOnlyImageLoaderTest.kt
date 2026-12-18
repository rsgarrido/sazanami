package io.github.rsgarrido.sazanami.localonly

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.request.CachePolicy
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.ImageResult
import coil.request.SuccessResult
import io.github.rsgarrido.sazanami.R
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.URL

/**
 * Remote models must fail with [RemoteResourceRejectedException]. Without the guards they would
 * fail differently (missing INTERNET permission, DNS), so asserting the guard's own exception
 * shows the guard rejected the request rather than the current permission set.
 * No request leaves the device: every remote host is under the reserved .invalid TLD.
 */
@RunWith(AndroidJUnit4::class)
class LocalOnlyImageLoaderTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var loader: ImageLoader
    private lateinit var localImage: File

    @Before fun setUp() {
        loader = newLocalOnlyImageLoader(context)
        localImage = File(context.cacheDir, "local_only_${System.nanoTime()}.png").apply {
            outputStream().use { output ->
                Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
                    .apply { eraseColor(Color.RED) }
                    .compress(Bitmap.CompressFormat.PNG, 100, output)
            }
        }
    }

    @After fun tearDown() {
        loader.shutdown()
        localImage.delete()
    }

    private fun load(model: Any, imageLoader: ImageLoader = loader): ImageResult = runBlocking {
        imageLoader.execute(
            ImageRequest.Builder(context)
                .data(model)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.DISABLED)
                .build()
        )
    }

    private fun assertRejectedByGuard(model: Any, imageLoader: ImageLoader = loader) {
        val result = load(model, imageLoader)
        assertTrue("$model: $result", result is ErrorResult)
        val throwable = (result as ErrorResult).throwable
        assertTrue("$model: $throwable", throwable is RemoteResourceRejectedException)
    }

    @Test fun remoteStringModelsAreRejected() {
        listOf(
            "https://example.invalid/cover.jpg",
            "http://example.invalid/cover.jpg",
            "HTTPS://example.invalid/cover.jpg",
            "HtTp://example.invalid/cover.jpg",
            " https://example.invalid/cover.jpg",
            "rtsp://example.invalid/cover.jpg"
        ).forEach { assertRejectedByGuard(it) }
    }

    @Test fun remoteUriModelsAreRejected() {
        assertRejectedByGuard(Uri.parse("https://example.invalid/cover.jpg"))
        assertRejectedByGuard(Uri.parse("http://example.invalid/cover.jpg"))
        assertRejectedByGuard(
            Uri.Builder().scheme("https").authority("example.invalid").path("cover.jpg").build()
        )
    }

    @Test fun remoteUrlTypesAreRejected() {
        assertRejectedByGuard("https://example.invalid/cover.jpg".toHttpUrl())
        assertRejectedByGuard(URL("https://example.invalid/cover.jpg"))
    }

    @Test fun stringAndUriClassificationMatchesCoilMapping() {
        assertTrue(LocalImageModelPolicy.rejectionFor("content://media/external/audio/albumart/1") == null)
        assertTrue(LocalImageModelPolicy.rejectionFor(Uri.parse("content://media/external/audio/albumart/1")) == null)
        assertTrue(LocalImageModelPolicy.rejectionFor("/storage/emulated/0/Music/cover.jpg") == null)
        assertTrue(LocalImageModelPolicy.rejectionFor("https://example.invalid/a.jpg") != null)
    }

    @Test fun localFileModelsStillLoad() {
        listOf<Any>(localImage, Uri.fromFile(localImage), Uri.fromFile(localImage).toString(), localImage.absolutePath)
            .forEach { model ->
                val result = load(model)
                assertTrue("$model: $result", result is SuccessResult)
            }
    }

    @Test fun localResourceModelsStillLoad() {
        val resourceId = R.drawable.editor_sample_quiet_tide
        listOf<Any>(resourceId, "android.resource://${context.packageName}/$resourceId").forEach { model ->
            val result = load(model)
            assertTrue("$model: $result", result is SuccessResult)
        }
    }

    @Test fun httpFetcherBackstopRejectsWithoutTheInterceptor() {
        // Only the backstop: shows Coil's built-in HTTP fetcher cannot open a connection either.
        val backstopOnly = ImageLoader.Builder(context).callFactory(RejectingCallFactory).build()
        try {
            assertRejectedByGuard("https://example.invalid/cover.jpg", backstopOnly)
        } finally {
            backstopOnly.shutdown()
        }
    }

    @Test fun applicationSingletonIsTheLocalOnlyLoader() {
        val factory = context.applicationContext as ImageLoaderFactory
        val appLoader = factory.newImageLoader()
        try {
            assertTrue(LocalOnlyImageInterceptor in appLoader.components.interceptors)
            assertRejectedByGuard("https://example.invalid/cover.jpg", appLoader)
            assertTrue(load(localImage, appLoader) is SuccessResult)
        } finally {
            appLoader.shutdown()
        }
    }
}
