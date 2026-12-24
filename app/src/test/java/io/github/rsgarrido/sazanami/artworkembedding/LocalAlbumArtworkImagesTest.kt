package io.github.rsgarrido.sazanami.artworkembedding

import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.jpeg
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.png
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.webpLossy
import io.github.rsgarrido.sazanami.online.images.OnlineImageInspector
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

/** Reading an image from the device for embedding: bounded, told from its bytes, and checked before it is decoded. */
class LocalAlbumArtworkImagesTest {
    private val uri = mock(Uri::class.java)
    private val picture = mock(ImageBitmap::class.java)
    private var decoded: ByteArray? = null

    private fun load(open: (Uri) -> InputStream?): LocalAlbumArtworkImageLoad = LocalAlbumArtworkImages(open) { bytes ->
        decoded = bytes
        picture
    }.load(uri)

    private fun load(bytes: ByteArray): LocalAlbumArtworkImageLoad = load { ByteArrayInputStream(bytes) }

    private fun problem(load: LocalAlbumArtworkImageLoad) = (load as? LocalAlbumArtworkImageLoad.Refused)?.problem

    private fun assertRefused(problem: LocalAlbumArtworkImageProblem, bytes: ByteArray) {
        assertEquals(problem, problem(load(bytes)))
        assertEquals("Nothing is decoded before it was checked", null, decoded)
    }

    @Test fun whatIsShownIsDecodedFromTheVeryBytesThatAreEmbedded() {
        listOf(
            Triple(jpeg(1_200, 800), "image/jpeg", 1_200 to 800),
            Triple(png(700, 650), "image/png", 700 to 650)
        ).forEach { (bytes, type, size) ->
            val image = (load(bytes) as LocalAlbumArtworkImageLoad.Loaded).image
            assertEquals(type to size, image.mediaType to (image.width to image.height))
            assertSame(picture, image.picture)
            val artwork = image.artwork()
            assertArrayEquals("Never converted", bytes, artwork.bytes)
            assertSame(decoded, artwork.bytes)
            assertEquals(Triple(type, size.first, size.second), Triple(artwork.mimeType, artwork.width, artwork.height))
        }
    }

    @Test fun noMoreThanTheLimitIsReadWhateverTheSourceSends() {
        var read = 0L
        val endless = object : InputStream() {
            override fun read(): Int = 0xFF.also { read++ }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = length.also { read += it }
        }
        assertEquals(LocalAlbumArtworkImageProblem.TOO_LARGE, problem(load { endless }))
        assertEquals(OnlineImageInspector.MAX_BYTES + 1, read)
    }

    @Test fun aStreamThatDeliversLittleAtATimeIsReadWhole() {
        val bytes = png(300, 300)
        val slow = object : InputStream() {
            private val all = ByteArrayInputStream(bytes)
            override fun read(): Int = all.read()
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = all.read(buffer, offset, minOf(length, 3))
        }
        assertArrayEquals(bytes, (load { slow } as LocalAlbumArtworkImageLoad.Loaded).image.artwork().bytes)
    }

    @Test fun onlyStillJpegAndPngImagesAreAccepted() {
        assertRefused(LocalAlbumArtworkImageProblem.UNSUPPORTED_FORMAT, webpLossy(500, 500))
        assertRefused(LocalAlbumArtworkImageProblem.UNSUPPORTED_FORMAT, png(500, 500, animated = true))
        assertRefused(LocalAlbumArtworkImageProblem.UNSUPPORTED_FORMAT, "GIF89a".toByteArray() + ByteArray(40))
        assertRefused(LocalAlbumArtworkImageProblem.UNSUPPORTED_FORMAT, "<svg/>".toByteArray())
    }

    @Test fun unsafeDimensionsAreRefusedBeforeDecoding() {
        assertRefused(LocalAlbumArtworkImageProblem.TOO_LARGE, jpeg(8_193, 100))
        assertRefused(LocalAlbumArtworkImageProblem.TOO_LARGE, png(8_000, 8_000))
    }

    @Test fun incompleteImagesAndThoseWithOtherDataAttachedAreRefused() {
        assertRefused(LocalAlbumArtworkImageProblem.INCOMPLETE, jpeg(500, 500, endOfImage = false))
        assertRefused(LocalAlbumArtworkImageProblem.INCOMPLETE, jpeg(500, 500) + "attached video".toByteArray())
        assertRefused(LocalAlbumArtworkImageProblem.INCOMPLETE, png(500, 500).dropLast(6).toByteArray())
    }

    @Test fun whatCannotBeOpenedReadOrShownIsRefused() {
        val unreadable = LocalAlbumArtworkImageProblem.UNREADABLE
        assertEquals(unreadable, problem(load { null }))
        assertEquals(unreadable, problem(load(ByteArray(0))))
        listOf(FileNotFoundException(), SecurityException("revoked"), IllegalStateException()).forEach { failure ->
            assertEquals(unreadable, problem(load { throw failure }))
        }
        val failing = object : InputStream() {
            var closed = false
            override fun read(): Int = throw IOException()
            override fun close() {
                closed = true
            }
        }
        assertEquals(unreadable, problem(load { failing }))
        assertTrue(failing.closed)

        val bytes = jpeg(500, 500)
        assertEquals(unreadable, problem(LocalAlbumArtworkImages({ ByteArrayInputStream(bytes) }, { null }).load(uri)))
        assertEquals(
            unreadable, problem(LocalAlbumArtworkImages({ ByteArrayInputStream(bytes) }, { throw OutOfMemoryError() }).load(uri))
        )
    }
}
