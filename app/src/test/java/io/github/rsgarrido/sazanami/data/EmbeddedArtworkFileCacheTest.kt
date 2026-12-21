package io.github.rsgarrido.sazanami.data

import android.net.Uri
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.BACK
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.FRONT
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.LEGACY
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock

/** Typed embedded front/back selection in the on-disk cache, including entries cached before it. */
class EmbeddedArtworkFileCacheTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var front: File
    private lateinit var back: File
    private lateinit var cache: EmbeddedArtworkFileCache
    private var typedReads = 0
    private var untypedReads = 0

    @Before fun setUp() {
        front = temporary.newFolder("embedded_album_art")
        back = temporary.newFolder("embedded_album_back_art")
        cache = EmbeddedArtworkFileCache(front, back)
    }

    private fun source(name: String = "track.mp3", id: Int = 1): EmbeddedArtworkSource {
        val uri = mock(Uri::class.java)
        doReturn("content://media/external/audio/media/$id").`when`(uri).toString()
        return EmbeddedArtworkSource(uri, name, 10L, 20L)
    }

    private fun image(side: EmbeddedArtworkSide, bytes: ByteArray, type: Int?) = EmbeddedArtworkImage(
        side = side,
        evidence = EmbeddedArtworkEvidence.TYPED,
        pictureType = type,
        mimeType = "image/png",
        description = "",
        bytes = bytes
    )

    private fun typed(
        frontBytes: ByteArray?,
        backBytes: ByteArray?,
        pictures: Int = listOfNotNull(frontBytes, backBytes).size,
        format: AudioMetadataFormat = AudioMetadataFormat.MP3
    ) = TypedEmbeddedArtwork(
        format = format,
        front = frontBytes?.let { image(EmbeddedArtworkSide.FRONT, it, EmbeddedPictureTypes.FRONT_COVER) },
        back = backBytes?.let { image(EmbeddedArtworkSide.BACK, it, EmbeddedPictureTypes.BACK_COVER) },
        backCoverSupported = true,
        pictureCount = pictures
    )

    private fun readTyped(result: TypedEmbeddedArtwork?): () -> TypedEmbeddedArtwork? = {
        typedReads += 1
        result
    }

    private fun readUntyped(bytes: ByteArray?): () -> ExtractedArtwork? = {
        untypedReads += 1
        bytes?.let { ExtractedArtwork(it, embeddedArtworkExtension(it)) }
    }

    /** An entry as the previous, untyped extraction cached it: no typed-selection mark. */
    private fun legacyEntry(source: EmbeddedArtworkSource, bytes: ByteArray): EmbeddedArtworkReference {
        val reference = EmbeddedArtworkReference(source, sha256Hex(bytes), "png")
        cache.frontFile(reference).writeBytes(bytes)
        return reference
    }

    @Test fun aTypedBackCoverIsNeverTheFrontCover() {
        val source = source()
        // The platform would have returned the back cover (the only picture): it is not consulted.
        val reference = cache.resolveFront(source, readTyped(typed(null, BACK)), readUntyped(BACK))
        assertNull(reference)
        assertEquals(0, untypedReads)
        assertArrayEquals(BACK, cache.resolveBack(source, readTyped(null))?.readBytes())
    }

    @Test fun theTypedFrontCoverIsSelectedWhateverThePictureOrder() {
        val source = source()
        val reference = cache.resolveFront(source, readTyped(typed(FRONT, BACK)), readUntyped(BACK))
        assertEquals(sha256Hex(FRONT), reference?.artworkHash)
        assertArrayEquals(FRONT, cache.frontFile(reference!!).readBytes())
        assertEquals(0, untypedReads)
    }

    @Test fun legacyExtractionIsKeptWhenTheTagCannotBeReadWithTypes() {
        val unreadable = source(id = 1)
        assertEquals(sha256Hex(LEGACY), cache.resolveFront(unreadable, readTyped(null), readUntyped(LEGACY))?.artworkHash)

        // No picture seen by the typed reader: the platform's picture, as before.
        val noPictures = source(id = 2)
        assertEquals(sha256Hex(LEGACY), cache.resolveFront(noPictures, readTyped(typed(null, null)), readUntyped(LEGACY))?.artworkHash)
    }

    @Test fun anOldEntryHoldingABackCoverIsReplacedByTheFrontCover() {
        val source = source()
        val stale = legacyEntry(source, BACK)

        val current = cache.resolveFront(source, readTyped(typed(FRONT, BACK)), readUntyped(BACK))

        assertEquals(sha256Hex(FRONT), current?.artworkHash)
        assertFalse(cache.isMaterialized(stale))
        // The provider no longer serves the old URI's back cover.
        assertNull(cache.resolveReference(stale, readTyped(typed(FRONT, BACK)), readUntyped(BACK)))
        assertArrayEquals(FRONT, cache.resolveReference(current!!, readTyped(null), readUntyped(null))?.readBytes())
    }

    @Test fun anOldEntryHoldingTheOnlyBackCoverIsRemoved() {
        val source = source(name = "track.flac")
        val stale = legacyEntry(source, BACK)

        assertNull(cache.resolveFront(source, readTyped(typed(null, BACK)), readUntyped(BACK)))
        assertFalse(cache.isMaterialized(stale))
        // Settled: later resolutions read nothing.
        typedReads = 0
        assertNull(cache.resolveFront(source, readTyped(typed(null, BACK)), readUntyped(BACK)))
        assertEquals(0, typedReads)
    }

    @Test fun anOldEntryStillHoldingTheFrontCoverIsKeptAndReadOnlyOnce() {
        val source = source()
        val entry = legacyEntry(source, FRONT)

        assertEquals(entry, cache.resolveFront(source, readTyped(typed(FRONT, BACK)), readUntyped(null)))
        assertEquals(entry, cache.resolveFront(source, readTyped(typed(FRONT, BACK)), readUntyped(null)))
        assertEquals(1, typedReads)
        assertTrue(cache.isMaterialized(entry))
    }

    @Test fun theProviderRevalidatesAnOldEntryBeforeServingIt() {
        val source = source()
        val entry = legacyEntry(source, FRONT)
        assertArrayEquals(FRONT, cache.resolveReference(entry, readTyped(typed(FRONT, null)), readUntyped(null))?.readBytes())
        assertEquals(1, typedReads)
        assertNotNull(cache.resolveReference(entry, readTyped(null), readUntyped(null)))
        assertEquals(1, typedReads)
    }

    @Test fun mp4KeepsItsExistingExtractionAndEntries() {
        val existing = source(name = "track.m4a", id = 1)
        val entry = legacyEntry(existing, FRONT)
        assertEquals(entry, cache.resolveFront(existing, readTyped(typed(null, BACK)), readUntyped(null)))

        val fresh = source(name = "track.m4a", id = 2)
        assertEquals(sha256Hex(FRONT), cache.resolveFront(fresh, readTyped(typed(null, BACK)), readUntyped(FRONT))?.artworkHash)
        assertEquals(0, typedReads)
        assertNull(cache.resolveBack(fresh, readTyped(typed(null, BACK))))
    }

    @Test fun theBackCoverFoundDuringFrontExtractionNeedsNoSecondRead() {
        val source = source(name = "track.flac")
        cache.resolveFront(source, readTyped(typed(FRONT, BACK)), readUntyped(null))
        assertEquals(1, typedReads)

        assertArrayEquals(BACK, cache.resolveBack(source, readTyped(null))?.readBytes())
        assertEquals(1, typedReads)
    }

    @Test fun aFileWithoutBackCoverIsReadOnceAndAnUnreadableFileIsRetried() {
        val none = source(id = 1)
        assertNull(cache.resolveBack(none, readTyped(typed(FRONT, null))))
        assertNull(cache.resolveBack(none, readTyped(typed(FRONT, null))))
        assertEquals(1, typedReads)

        val unreadable = source(id = 2)
        assertNull(cache.resolveBack(unreadable, readTyped(null)))
        assertArrayEquals(BACK, cache.resolveBack(unreadable, readTyped(typed(FRONT, BACK)))?.readBytes())
    }

    @Test fun backCoversAreOfferedOnlyWhereTheyCanBeTyped() {
        assertTrue(supportsEmbeddedBackArtwork("a.mp3"))
        assertTrue(supportsEmbeddedBackArtwork("a.FLAC"))
        assertFalse(supportsEmbeddedBackArtwork("a.m4a"))
        assertFalse(supportsEmbeddedBackArtwork("a.ogg"))
        assertNull(cache.resolveBack(source(name = "a.ogg"), readTyped(typed(FRONT, BACK))))
        assertEquals(0, typedReads)
    }

    @Test fun invalidationRemovesBothSidesOfOneFileRevision() {
        val source = source(name = "track.flac")
        val reference = cache.resolveFront(source, readTyped(typed(FRONT, BACK)), readUntyped(null))!!
        cache.invalidate(source)
        assertFalse(cache.isMaterialized(reference))
        assertTrue(front.listFiles().orEmpty().isEmpty())
        assertTrue(back.listFiles().orEmpty().isEmpty())
    }

    @Test fun frontSelectionNeverFallsBackWhenOnlyNonFrontPicturesExist() {
        assertNull(selectEmbeddedFrontArtwork(typed(null, BACK)) { error("The platform picture must not be used") })
        assertArrayEquals(FRONT, selectEmbeddedFrontArtwork(typed(FRONT, BACK)) { null }?.bytes)
        assertArrayEquals(LEGACY, selectEmbeddedFrontArtwork(null) { ExtractedArtwork(LEGACY, "png") }?.bytes)
    }
}
