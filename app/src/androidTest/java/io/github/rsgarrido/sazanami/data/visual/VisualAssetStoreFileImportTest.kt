package io.github.rsgarrido.sazanami.data.visual

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The file-based import shares the manual import's validation, decoding and atomic publication,
 * and only ever reads its source.
 */
@RunWith(AndroidJUnit4::class)
class VisualAssetStoreFileImportTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = VisualAssetStore(context)
    private val ownerKey = "file_import_test_${System.nanoTime()}"
    private lateinit var sourceDirectory: File
    private val ownerDirectory get() = File(context.filesDir, "visual_assets/artist/$ownerKey")

    @Before
    fun setUp() {
        sourceDirectory = File(context.cacheDir, "visual_asset_file_import_test").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        ownerDirectory.deleteRecursively()
        sourceDirectory.deleteRecursively()
    }

    private fun image(name: String, width: Int, height: Int, format: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 90, 160)) }
        return File(sourceDirectory, name).apply { outputStream().use { bitmap.compress(format, 90, it) } }
    }

    @Test
    fun aFileIsImportedAsBoundedWebpVariantsAndLeftUntouched() {
        val source = image("staged.png", 1280, 960)
        val original = source.readBytes()
        val modified = source.lastModified()

        val imported = store.importFile(VisualAssetOwnerType.ARTIST_IMAGE, ownerKey, source)

        assertArrayEquals("The source is only read", original, source.readBytes())
        assertEquals(modified, source.lastModified())
        assertTrue(imported.thumbnailFile.isFile)
        assertTrue(imported.displayFile.isFile)
        val thumbnail = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            .also { BitmapFactory.decodeFile(imported.thumbnailFile.absolutePath, it) }
        assertEquals(VisualAssetVariant.THUMBNAIL.maximumDimensionPx, maxOf(thumbnail.outWidth, thumbnail.outHeight))
        assertEquals("image/webp", thumbnail.outMimeType)
        val display = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            .also { BitmapFactory.decodeFile(imported.displayFile.absolutePath, it) }
        assertEquals(1280 to 960, display.outWidth to display.outHeight)
        assertEquals(imported.thumbnailFile, store.file(VisualAssetOwnerType.ARTIST_IMAGE, ownerKey, imported.reference, VisualAssetVariant.THUMBNAIL))
        assertEquals("Only the published asset remains", listOf(imported.reference), ownerDirectory.list()!!.toList())
    }

    @Test
    fun anUndecodableFileLeavesNothingBehind() {
        val source = File(sourceDirectory, "broken.png").apply { writeBytes(ByteArray(64) { it.toByte() }) }
        try {
            store.importFile(VisualAssetOwnerType.ARTIST_IMAGE, ownerKey, source)
            fail("Expected the import to fail")
        } catch (_: IOException) {
        }
        assertTrue(source.isFile)
        assertTrue(ownerDirectory.list().isNullOrEmpty())
    }

    @Test
    fun onlyRegularFilesOutsideTheStoreAreAccepted() {
        try {
            store.importFile(VisualAssetOwnerType.ARTIST_IMAGE, ownerKey, File(sourceDirectory, "missing.png"))
            fail("Expected a missing file to be refused")
        } catch (_: IOException) {
        }
        val imported = store.importFile(VisualAssetOwnerType.ARTIST_IMAGE, ownerKey, image("first.jpg", 600, 400, Bitmap.CompressFormat.JPEG))
        try {
            store.importFile(VisualAssetOwnerType.ARTIST_IMAGE, ownerKey, imported.displayFile)
            fail("Expected a file inside the store to be refused")
        } catch (_: IllegalArgumentException) {
        }
        assertFalse("Collages are never imported", runCatching {
            store.importFile(VisualAssetOwnerType.PLAYLIST_COLLAGE, ownerKey, image("collage.png", 10, 10))
        }.isSuccess)
    }

    @Test
    fun theManualImportStillPublishesTheSameWay() {
        val source = image("picked.png", 2000, 1000)
        val imported = store.import(VisualAssetOwnerType.ARTIST_IMAGE, ownerKey, Uri.fromFile(source))
        assertTrue(imported.thumbnailFile.isFile)
        assertTrue(imported.displayFile.isFile)
        val display = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            .also { BitmapFactory.decodeFile(imported.displayFile.absolutePath, it) }
        assertEquals(VisualAssetVariant.DISPLAY.maximumDimensionPx, display.outWidth)
        assertTrue(source.isFile)
    }
}
