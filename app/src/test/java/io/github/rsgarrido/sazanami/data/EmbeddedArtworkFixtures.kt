package io.github.rsgarrido.sazanami.data

import kotlin.random.Random

/** Distinct synthetic images for typed artwork tests. They carry image signatures only. */
internal object EmbeddedArtworkFixtures {
    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
    private val JPEG_SIGNATURE = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte())

    val FRONT: ByteArray = PNG_SIGNATURE + Random(11).nextBytes(240)
    val BACK: ByteArray = PNG_SIGNATURE + Random(12).nextBytes(260)
    val MEDIA: ByteArray = PNG_SIGNATURE + Random(13).nextBytes(220)
    val LEGACY: ByteArray = PNG_SIGNATURE + Random(14).nextBytes(230)
    val LEGACY_SECOND: ByteArray = PNG_SIGNATURE + Random(15).nextBytes(210)

    /** The replacement a user would choose (the editor embeds JPEG). */
    val REPLACEMENT: ByteArray = JPEG_SIGNATURE + Random(16).nextBytes(300)

    fun replacementArtwork() = PreparedBatchArtwork(
        bytes = REPLACEMENT.copyOf(),
        mimeType = "image/jpeg",
        width = 1,
        height = 1,
        hash = sha256Hex(REPLACEMENT)
    )
}
