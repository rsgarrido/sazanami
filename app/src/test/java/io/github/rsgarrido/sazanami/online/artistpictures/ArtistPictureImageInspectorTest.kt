package io.github.rsgarrido.sazanami.online.artistpictures

import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.jpeg
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.png
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.webpExtended
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.webpLossless
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.webpLossy
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArtistPictureImageInspectorTest {
    @get:Rule val folder = TemporaryFolder()

    private fun facts(bytes: ByteArray, type: String): ArtistPictureImageFacts {
        val result = ArtistPictureImageInspector.inspect(bytes, type)
        assertTrue("Expected a valid image, got $result", result is ArtistPictureImageInspection.Valid)
        return (result as ArtistPictureImageInspection.Valid).facts
    }

    private fun problem(bytes: ByteArray, type: String?): ArtistPictureImageProblem {
        val result = ArtistPictureImageInspector.inspect(bytes, type)
        assertTrue("Expected a rejection, got $result", result is ArtistPictureImageInspection.Invalid)
        return (result as ArtistPictureImageInspection.Invalid).problem
    }

    @Test fun supportedFormatsAreReadFromTheirHeaders() {
        val png = facts(png(1280, 960), "image/png")
        assertEquals(ArtistPictureImageFormat.PNG, png.format)
        assertEquals(1280, png.width)
        assertEquals(960, png.height)

        val jpeg = facts(jpeg(1280, 853), "image/jpeg")
        assertEquals(ArtistPictureImageFormat.JPEG, jpeg.format)
        assertEquals(1280 to 853, jpeg.width to jpeg.height)
        // Progressive JPEGs and frame headers after large metadata segments are found too.
        assertEquals(960 to 1280, facts(jpeg(960, 1280, frameMarker = 0xC2, largeMetadata = true), "image/jpeg").let { it.width to it.height })

        assertEquals(1280 to 720, facts(webpLossy(1280, 720), "image/webp").let { it.width to it.height })
        assertEquals(1000 to 1500, facts(webpLossless(1000, 1500), "image/webp").let { it.width to it.height })
        assertEquals(1280 to 960, facts(webpExtended(1280, 960), "image/webp").let { it.width to it.height })
    }

    @Test fun factsIdentifyTheExactBytes() {
        val bytes = png(320, 240)
        val facts = facts(bytes, "IMAGE/PNG")
        assertEquals(bytes.size.toLong(), facts.sizeBytes)
        val expected = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals(expected, facts.sha256)
        assertEquals(64, facts.sha256.length)
    }

    @Test fun theContentTypeAloneIsNeverTrusted() {
        assertEquals(ArtistPictureImageProblem.TYPE_MISMATCH, problem(png(100, 100), "image/jpeg"))
        assertEquals(ArtistPictureImageProblem.TYPE_MISMATCH, problem(jpeg(100, 100), "image/webp"))
        assertEquals(ArtistPictureImageProblem.TYPE_MISMATCH, problem(webpLossy(100, 100), null))
        assertEquals(ArtistPictureImageProblem.UNSUPPORTED_FORMAT, problem("<html><body>Not an image</body></html>".toByteArray(), "image/png"))
        assertEquals(ArtistPictureImageProblem.UNSUPPORTED_FORMAT, problem("GIF89a\u0001\u0000\u0001\u0000".toByteArray(Charsets.ISO_8859_1), "image/gif"))
        assertEquals(ArtistPictureImageProblem.UNSUPPORTED_FORMAT, problem("<svg xmlns=\"x\"/>".toByteArray(), "image/png"))
        assertEquals(ArtistPictureImageProblem.EMPTY, problem(ByteArray(0), "image/png"))
    }

    @Test fun incompleteOrBrokenFilesAreMalformed() {
        val png = png(1280, 960)
        assertEquals(ArtistPictureImageProblem.MALFORMED, problem(png.copyOf(png.size - 12), "image/png"))
        assertEquals(ArtistPictureImageProblem.MALFORMED, problem(png.copyOf(20), "image/png"))
        assertEquals(ArtistPictureImageProblem.MALFORMED, problem(png + byteArrayOf(0, 0, 0), "image/png"))
        assertEquals(ArtistPictureImageProblem.MALFORMED, problem(png(10, 10, bitDepth = 3), "image/png"))

        assertEquals(ArtistPictureImageProblem.MALFORMED, problem(jpeg(100, 100, endOfImage = false), "image/jpeg"))
        assertEquals(ArtistPictureImageProblem.MALFORMED, problem(jpeg(100, 100, scanBeforeFrame = true), "image/jpeg"))
        assertEquals(ArtistPictureImageProblem.MALFORMED, problem(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()), "image/jpeg"))

        val webp = webpLossy(100, 100)
        assertEquals(ArtistPictureImageProblem.MALFORMED, problem(webp.copyOf(webp.size - 4), "image/webp"))
        assertEquals(ArtistPictureImageProblem.MALFORMED, problem(webp + byteArrayOf(0, 0), "image/webp"))
    }

    @Test fun animationsAndUnusualCodingsAreRefused() {
        assertEquals(ArtistPictureImageProblem.ANIMATED, problem(png(100, 100, animated = true), "image/png"))
        assertEquals(ArtistPictureImageProblem.ANIMATED, problem(webpExtended(100, 100, animated = true), "image/webp"))
        // Arithmetic-coded and lossless JPEG frames.
        assertEquals(ArtistPictureImageProblem.UNSUPPORTED_FORMAT, problem(jpeg(100, 100, frameMarker = 0xC9), "image/jpeg"))
        assertEquals(ArtistPictureImageProblem.UNSUPPORTED_FORMAT, problem(jpeg(100, 100, frameMarker = 0xC3), "image/jpeg"))
    }

    @Test fun dimensionsAreBoundedBeforeAnythingIsDecoded() {
        val max = ArtistPictureImageInspector.MAX_DIMENSION
        facts(png(max, 1), "image/png")
        assertEquals(ArtistPictureImageProblem.UNSAFE_DIMENSIONS, problem(png(max + 1, 1), "image/png"))
        assertEquals(ArtistPictureImageProblem.UNSAFE_DIMENSIONS, problem(png(20_000, 20_000), "image/png"))
        // Within each side's limit, but too many pixels in total.
        assertEquals(ArtistPictureImageProblem.UNSAFE_DIMENSIONS, problem(png(6_000, 6_000), "image/png"))
        assertEquals(ArtistPictureImageProblem.UNSAFE_DIMENSIONS, problem(png(0, 10), "image/png"))
        assertEquals(ArtistPictureImageProblem.UNSAFE_DIMENSIONS, problem(png(-1, 10), "image/png"))
        assertEquals(ArtistPictureImageProblem.UNSAFE_DIMENSIONS, problem(jpeg(0, 100), "image/jpeg"))
        assertEquals(ArtistPictureImageProblem.UNSAFE_DIMENSIONS, problem(webpExtended(9_000, 100), "image/webp"))
    }

    @Test fun sizeIsBoundedAndFilesAreOnlyRead() {
        val oversized = png(10, 10) + ByteArray(32)
        assertEquals(
            ArtistPictureImageProblem.TOO_LARGE,
            (ArtistPictureImageInspector.inspect(oversized, "image/png", maxBytes = 64L) as ArtistPictureImageInspection.Invalid).problem
        )

        val bytes = png(64, 48)
        val file = folder.newFile("staged.png").apply { writeBytes(bytes) }
        val modified = file.lastModified()
        val result = ArtistPictureImageInspector.inspect(file, "image/png")
        assertTrue(result is ArtistPictureImageInspection.Valid)
        assertArrayEquals("The file is never changed", bytes, file.readBytes())
        assertEquals(modified, file.lastModified())

        assertEquals(
            ArtistPictureImageProblem.UNREADABLE,
            (ArtistPictureImageInspector.inspect(File(folder.root, "missing.png"), "image/png") as ArtistPictureImageInspection.Invalid).problem
        )
        assertEquals(
            ArtistPictureImageProblem.TOO_LARGE,
            (ArtistPictureImageInspector.inspect(file, "image/png", maxBytes = 16L) as ArtistPictureImageInspection.Invalid).problem
        )
    }
}
