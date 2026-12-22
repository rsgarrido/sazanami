package io.github.rsgarrido.sazanami.online.images

import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.jpeg
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.png
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.webpExtended
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.webpLossless
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.webpLossy
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureImageInspection
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureImageInspector
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureImageProblem
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The shared inspector on its own, and that artist pictures get exactly its answers. The detailed
 * structural cases stay in ArtistPictureImageInspectorTest, which runs through the same code.
 */
class OnlineImageInspectorTest {
    @get:Rule val folder = TemporaryFolder()

    private class Case(val bytes: ByteArray, val type: String?, val outcome: String)

    private val cases = listOf(
        Case(png(1200, 900), "image/png", "PNG 1200x900"),
        Case(jpeg(1200, 1180), "image/jpeg", "JPEG 1200x1180"),
        Case(jpeg(900, 1200, frameMarker = 0xC2, largeMetadata = true), "IMAGE/JPEG", "JPEG 900x1200"),
        Case(webpLossy(500, 400), "image/webp", "WEBP 500x400"),
        Case(webpLossless(500, 400), "image/webp", "WEBP 500x400"),
        Case(webpExtended(500, 400), "image/webp", "WEBP 500x400"),
        Case(ByteArray(0), "image/png", "EMPTY"),
        Case("%PDF-1.7 synthetic".toByteArray(), "application/pdf", "UNSUPPORTED_FORMAT"),
        Case("<html></html>".toByteArray(), "image/jpeg", "UNSUPPORTED_FORMAT"),
        Case(jpeg(100, 100, frameMarker = 0xC9), "image/jpeg", "UNSUPPORTED_FORMAT"),
        Case(png(100, 100), "image/jpeg", "TYPE_MISMATCH"),
        Case(png(100, 100), null, "TYPE_MISMATCH"),
        Case(png(100, 100).let { it.copyOf(it.size - 12) }, "image/png", "MALFORMED"),
        Case(jpeg(100, 100, endOfImage = false), "image/jpeg", "MALFORMED"),
        Case(webpLossy(100, 100) + byteArrayOf(0, 0), "image/webp", "MALFORMED"),
        Case(png(100, 100, animated = true), "image/png", "ANIMATED"),
        Case(webpExtended(100, 100, animated = true), "image/webp", "ANIMATED"),
        Case(png(8_193, 1), "image/png", "UNSAFE_DIMENSIONS"),
        Case(png(6_000, 6_000), "image/png", "UNSAFE_DIMENSIONS"),
        Case(png(0, 10), "image/png", "UNSAFE_DIMENSIONS")
    )

    private fun describe(facts: OnlineImageFacts) = "${facts.format} ${facts.width}x${facts.height}"

    private fun shared(result: OnlineImageInspection) = when (result) {
        is OnlineImageInspection.Valid -> describe(result.facts)
        is OnlineImageInspection.Invalid -> result.problem.name
    }

    private fun artist(result: ArtistPictureImageInspection) = when (result) {
        is ArtistPictureImageInspection.Valid -> describe(result.facts)
        is ArtistPictureImageInspection.Invalid -> result.problem.name
    }

    @Test fun bytesAndFilesAreJudgedAlikeForEveryFeature() {
        cases.forEachIndexed { index, case ->
            val file = File(folder.root, "case-$index").apply { writeBytes(case.bytes) }
            val label = "Case $index"
            assertEquals(label, case.outcome, shared(OnlineImageInspector.inspect(case.bytes, case.type)))
            assertEquals(label, case.outcome, shared(OnlineImageInspector.inspect(file, case.type)))
            assertEquals(label, case.outcome, artist(ArtistPictureImageInspector.inspect(case.bytes, case.type)))
            assertEquals(label, case.outcome, artist(ArtistPictureImageInspector.inspect(file, case.type)))
        }
    }

    @Test fun acceptedImagesHaveTheSameFacts() {
        val bytes = png(320, 240)
        val shared = (OnlineImageInspector.inspect(bytes, "image/png") as OnlineImageInspection.Valid).facts
        val artist = (ArtistPictureImageInspector.inspect(bytes, "image/png") as ArtistPictureImageInspection.Valid).facts
        assertEquals(shared.sha256, artist.sha256)
        assertEquals(bytes.size.toLong(), shared.sizeBytes)
        assertEquals(shared.sizeBytes, artist.sizeBytes)
    }

    @Test fun sizeLimitsAndUnreadableFilesMatch() {
        val bytes = png(64, 48)
        val file = folder.newFile().apply { writeBytes(bytes) }
        val limit = bytes.size - 1L
        assertEquals("TOO_LARGE", shared(OnlineImageInspector.inspect(bytes, "image/png", limit)))
        assertEquals("TOO_LARGE", shared(OnlineImageInspector.inspect(file, "image/png", limit)))
        assertEquals("TOO_LARGE", artist(ArtistPictureImageInspector.inspect(file, "image/png", limit)))
        assertEquals("PNG 64x48", shared(OnlineImageInspector.inspect(file, "image/png", bytes.size.toLong())))
        val missing = File(folder.root, "missing")
        assertEquals("UNREADABLE", shared(OnlineImageInspector.inspect(missing, "image/png")))
        assertEquals("UNREADABLE", artist(ArtistPictureImageInspector.inspect(missing, "image/png")))
    }

    @Test fun theLimitsAreUnchanged() {
        assertEquals(8L * 1024L * 1024L, OnlineImageInspector.MAX_BYTES)
        assertEquals(8_192, OnlineImageInspector.MAX_DIMENSION)
        assertEquals(24_000_000L, OnlineImageInspector.MAX_PIXELS)
        assertEquals(OnlineImageInspector.MAX_BYTES, ArtistPictureImageInspector.MAX_BYTES)
        assertEquals(OnlineImageInspector.MAX_DIMENSION, ArtistPictureImageInspector.MAX_DIMENSION)
        assertEquals(OnlineImageInspector.MAX_PIXELS, ArtistPictureImageInspector.MAX_PIXELS)
    }

    @Test fun onlyTheAnnouncedSizeCheckIsSpecificToArtistPictures() {
        val artistOnly = ArtistPictureImageProblem.entries.map { it.name } - OnlineImageProblem.entries.map { it.name }.toSet()
        assertEquals(listOf("DIMENSIONS_MISMATCH"), artistOnly)
        assertTrue(ArtistPictureImageProblem.entries.map { it.name }.containsAll(OnlineImageProblem.entries.map { it.name }))
    }
}
