package io.github.rsgarrido.sazanami.data.visual

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentities
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.VisualAlbumArtworkAssetStore
import java.io.File
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Album artwork assets in the real visual asset store: each side in its own namespace, only the
 * bounded variants kept, and no other side's or owner's assets reachable by a deletion.
 */
@RunWith(AndroidJUnit4::class)
class AlbumArtworkVisualAssetStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = VisualAssetStore(context)
    private val albums = VisualAlbumArtworkAssetStore(store)
    private val albumKey = AlbumArtworkIdentities.ownerKeyFor(listOf("rel:test|album-artwork-${System.nanoTime()}"))
    private val artistKey = "artist_album_artwork_test_${System.nanoTime()}"
    private lateinit var sourceDirectory: File

    private fun ownerDirectory(namespace: String, key: String) = File(context.filesDir, "visual_assets/$namespace/$key")

    @Before
    fun setUp() {
        sourceDirectory = File(context.cacheDir, "album_artwork_store_test_${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        ownerDirectory("album-front", albumKey).deleteRecursively()
        ownerDirectory("album-back", albumKey).deleteRecursively()
        ownerDirectory("artist", artistKey).deleteRecursively()
        sourceDirectory.deleteRecursively()
    }

    private fun image(name: String, width: Int, height: Int, color: Int): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return File(sourceDirectory, name).apply { outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun import(side: AlbumArtworkSide, source: File): ImportedVisualAsset =
        albums.importFile(albumKey, side, source, albums.newReference(albumKey, side))

    @Test
    fun eachSideIsStoredInItsOwnNamespaceWithOnlyTheBoundedVariants() {
        val source = image("front.png", 3000, 3000, Color.RED)
        val original = source.readBytes()
        val front = import(AlbumArtworkSide.FRONT, source)
        val back = import(AlbumArtworkSide.BACK, image("back.png", 800, 600, Color.BLUE))

        assertArrayEquals("The chosen image is only read", original, source.readBytes())
        assertEquals(VisualAssetOwnerType.ALBUM_FRONT_ARTWORK, front.identity.ownerType)
        assertEquals(VisualAssetOwnerType.ALBUM_BACK_ARTWORK, back.identity.ownerType)
        assertTrue(front.displayFile.startsWith(ownerDirectory("album-front", albumKey)))
        assertTrue(back.displayFile.startsWith(ownerDirectory("album-back", albumKey)))
        // Only the thumbnail and display variants are kept: no unbounded original.
        assertEquals(
            setOf(VisualAssetVariant.THUMBNAIL.fileName, VisualAssetVariant.DISPLAY.fileName),
            File(ownerDirectory("album-front", albumKey), front.reference).list()!!.toSet()
        )
        val display = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            .also { BitmapFactory.decodeFile(front.displayFile.absolutePath, it) }
        assertEquals(VisualAssetVariant.DISPLAY.maximumDimensionPx, maxOf(display.outWidth, display.outHeight))
        assertNotEquals(front.identity.cacheKey(VisualAssetVariant.DISPLAY), back.identity.cacheKey(VisualAssetVariant.DISPLAY))
    }

    @Test
    fun anImageFileThatCannotBeDecodedLeavesNothingBehind() {
        // A complete header alone passes no decoder, whatever the file claims to be.
        val source = image("whole.png", 64, 64, Color.RED).let { whole ->
            File(sourceDirectory, "header.png").apply { writeBytes(whole.readBytes().copyOf(33)) }
        }
        assertThrows(IOException::class.java) { import(AlbumArtworkSide.FRONT, source) }
        assertTrue("Neither an asset nor its staging remains", ownerDirectory("album-front", albumKey).list().isNullOrEmpty())
        assertTrue("The source is its owner's to delete", source.isFile)
    }

    @Test
    fun deletingOneSideNeverDeletesTheOtherSideOrAnArtistPicture() {
        val front = import(AlbumArtworkSide.FRONT, image("front.png", 600, 600, Color.RED))
        val back = import(AlbumArtworkSide.BACK, image("back.png", 600, 600, Color.BLUE))
        val artist = store.importFile(VisualAssetOwnerType.ARTIST_IMAGE, artistKey, image("artist.png", 400, 400, Color.GREEN))

        // A deletion names its side; even the other side's reference cannot reach across.
        albums.delete(albumKey, AlbumArtworkSide.FRONT, back.reference)
        assertTrue(back.displayFile.isFile)
        albums.delete(albumKey, AlbumArtworkSide.FRONT, front.reference)

        assertFalse(front.displayFile.exists())
        assertNull(store.file(VisualAssetOwnerType.ALBUM_FRONT_ARTWORK, albumKey, front.reference, VisualAssetVariant.DISPLAY))
        assertEquals(back.displayFile, store.file(VisualAssetOwnerType.ALBUM_BACK_ARTWORK, albumKey, back.reference, VisualAssetVariant.DISPLAY))
        assertTrue(back.thumbnailFile.isFile)
        assertTrue(artist.displayFile.isFile)
        assertTrue(artist.thumbnailFile.isFile)
    }

    @Test
    fun replacingOneSideLeavesTheOtherIntactUntilItsOwnReplacedAssetIsDeleted() {
        val oldFront = import(AlbumArtworkSide.FRONT, image("front-1.png", 500, 500, Color.RED))
        val back = import(AlbumArtworkSide.BACK, image("back.png", 500, 500, Color.BLUE))
        val newFront = import(AlbumArtworkSide.FRONT, image("front-2.png", 500, 500, Color.YELLOW))

        assertTrue("Replaced assets stay until the replacement is committed", oldFront.displayFile.isFile)
        albums.delete(albumKey, AlbumArtworkSide.FRONT, oldFront.reference)

        assertFalse(oldFront.displayFile.exists())
        assertTrue(newFront.displayFile.isFile)
        assertTrue(back.displayFile.isFile)
    }
}
