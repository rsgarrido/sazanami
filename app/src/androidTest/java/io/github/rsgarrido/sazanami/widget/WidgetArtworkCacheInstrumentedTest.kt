package io.github.rsgarrido.sazanami.widget

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.rsgarrido.sazanami.data.visual.AndroidAutoArtworkCache
import io.github.rsgarrido.sazanami.data.visual.WidgetArtworkCache
import io.github.rsgarrido.sazanami.data.visual.WidgetArtworkTier
import java.io.File
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WidgetArtworkCacheInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun namedTiersUseTheRegisteredOriginalAndReuseItAcrossConcurrentRequests() = runBlocking {
        val original = WidgetArtworkFixtureProvider.uri("high")
        val sources = mutableListOf<Uri>()
        val derivatives = mutableListOf<Uri>()
        try {
            val source = register(original).also(sources::add)
            assertEquals(384 to 240, dimensions(source))
            val requests = List(3) {
                async {
                    checkNotNull(WidgetArtworkCache.prepare(context, source, WidgetArtworkTier.ARTWORK))
                }
            }
            val artworkResults = requests.awaitAll()
            val artwork = artworkResults.first().also(derivatives::add)
            assertEquals(setOf(artwork), artworkResults.toSet())
            assertEquals(960 to 600, dimensions(artwork))
            val expanded = checkNotNull(
                WidgetArtworkCache.prepare(context, source, WidgetArtworkTier.EXPANDED)
            ).also(derivatives::add)
            assertEquals(512 to 320, dimensions(expanded))
            assertNotEquals(artwork, expanded)

            val revised = register(original).also(sources::add)
            val updated = checkNotNull(
                WidgetArtworkCache.prepare(context, revised, WidgetArtworkTier.ARTWORK)
            ).also(derivatives::add)
            assertNotEquals(artwork, updated)
            assertEquals(960 to 600, dimensions(updated))
        } finally {
            derivatives.forEach(::deleteDerivative)
            sources.forEach(::deleteRegistration)
        }
    }

    @Test
    fun nativeSizeIsPreservedAndMissingOrCorruptArtRecoversSafely() = runBlocking {
        val sources = listOf("small", "corrupt", "missing").map { register(WidgetArtworkFixtureProvider.uri(it)) }
        val (small, corrupt, missing) = sources
        var derivative: Uri? = null
        try {
            derivative = checkNotNull(WidgetArtworkCache.prepare(context, small, WidgetArtworkTier.ARTWORK))
            assertEquals(120 to 80, dimensions(derivative))
            assertNull(WidgetArtworkCache.prepare(context, corrupt, WidgetArtworkTier.ARTWORK))
            assertNull(WidgetArtworkCache.prepare(context, missing, WidgetArtworkTier.ARTWORK))
            assertTrue(deleteDerivative(derivative))
            assertEquals(48 to 48, dimensions(derivative))
            assertEquals(derivative, WidgetArtworkCache.prepare(context, small, WidgetArtworkTier.ARTWORK))
            assertEquals(120 to 80, dimensions(derivative))
        } finally {
            derivative?.let(::deleteDerivative)
            sources.forEach(::deleteRegistration)
        }
    }

    @Test
    fun exifRotationPreservesTheIntendedNonSquareCover() = runBlocking {
        val source = register(WidgetArtworkFixtureProvider.uri("rotated"))
        var derivative: Uri? = null
        try {
            derivative = checkNotNull(WidgetArtworkCache.prepare(context, source, WidgetArtworkTier.ARTWORK))
            assertEquals(80 to 120, dimensions(derivative))
        } finally {
            derivative?.let(::deleteDerivative)
            deleteRegistration(source)
        }
    }

    private fun register(original: Uri): Uri =
        checkNotNull(AndroidAutoArtworkCache(context).externallyReadableUri(original, UUID.randomUUID().toString()))

    private fun dimensions(uri: Uri): Pair<Int, Int> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        checkNotNull(context.contentResolver.openInputStream(uri)).use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        return bounds.outWidth to bounds.outHeight
    }

    private fun deleteDerivative(uri: Uri): Boolean = WidgetArtworkCache.providerFile(context, uri)?.delete() == true

    private fun deleteRegistration(uri: Uri) {
        val name = checkNotNull(uri.lastPathSegment)
        File(context.cacheDir, "android_auto_artwork/$name").delete()
        File(context.cacheDir, "android_auto_artwork/${name.removeSuffix(".webp")}.meta").delete()
        File(context.filesDir, "android_auto_artwork_sources/${name.removeSuffix(".webp")}.source").delete()
    }
}
