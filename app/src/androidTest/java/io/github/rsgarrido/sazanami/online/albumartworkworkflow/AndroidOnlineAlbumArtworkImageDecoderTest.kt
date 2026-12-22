package io.github.rsgarrido.sazanami.online.albumartworkworkflow

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidOnlineAlbumArtworkImageDecoderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File(context.cacheDir, "album_artwork_decoder_${System.nanoTime()}.png")

    @After fun tearDown() {
        file.delete()
    }

    private fun write(width: Int, height: Int) = file.outputStream().use {
        assertTrue(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it))
    }

    @Test fun aNarrowImageIsDecodedWhole() {
        write(20, 400)
        val image = AndroidOnlineAlbumArtworkImageDecoder.decode(file, 1_200)!!
        assertEquals(20 to 400, image.width to image.height)
        assertEquals(20 to 400, image.bitmap.width to image.bitmap.height)
    }

    @Test fun aLargeImageIsReducedInItsOwnShape() {
        write(1_600, 800)
        val image = AndroidOnlineAlbumArtworkImageDecoder.decode(file, 400)!!
        assertEquals(400 to 200, image.width to image.height)
    }

    @Test fun whatCannotBeDecodedIsNotShown() {
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertNull(AndroidOnlineAlbumArtworkImageDecoder.decode(file, 1_200))
        file.delete()
        assertNull(AndroidOnlineAlbumArtworkImageDecoder.decode(file, 1_200))
    }
}
