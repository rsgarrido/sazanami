package io.github.rsgarrido.sazanami.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure front/back selection and front cover removal rules, without any file. */
class EmbeddedArtworkSelectionTest {
    private fun picture(type: Int?, size: Int = 16, linked: Boolean = false, seed: Int = type ?: -1) = EmbeddedPictureEntry(
        pictureType = type,
        mimeType = "image/png",
        description = "",
        data = if (linked) null else ByteArray(size) { (seed + it).toByte() },
        linkedUrl = if (linked) "https://example.invalid/cover.png" else null
    )

    private val front = EmbeddedPictureTypes.FRONT_COVER
    private val back = EmbeddedPictureTypes.BACK_COVER
    private val other = EmbeddedPictureTypes.OTHER
    private val media = 6

    // --- Selection ------------------------------------------------------------------------------

    @Test fun typedFrontAndBackAreFoundInAnyOrder() {
        listOf(AudioMetadataFormat.MP3, AudioMetadataFormat.FLAC).forEach { format ->
            val selection = selectEmbeddedArtwork(format, listOf(picture(back), picture(media), picture(front)))
            assertEquals(2, selection.frontIndex)
            assertEquals(EmbeddedArtworkEvidence.TYPED, selection.frontEvidence)
            assertEquals(0, selection.backIndex)
            assertTrue(selection.backCoverSupported)
        }
    }

    @Test fun aTypedFrontCoverWinsOverAnEarlierUntypedPicture() {
        val selection = selectEmbeddedArtwork(AudioMetadataFormat.MP3, listOf(picture(other), picture(front)))
        assertEquals(1, selection.frontIndex)
        assertEquals(EmbeddedArtworkEvidence.TYPED, selection.frontEvidence)
    }

    @Test fun legacyUntypedArtworkStaysTheFrontCover() {
        val selection = selectEmbeddedArtwork(AudioMetadataFormat.MP3, listOf(picture(other)))
        assertEquals(0, selection.frontIndex)
        assertEquals(EmbeddedArtworkEvidence.FIRST_NON_BACK_PICTURE, selection.frontEvidence)
        assertNull(selection.backIndex)
    }

    @Test fun aTypedBackCoverIsNeverTheFrontCover() {
        val onlyBack = selectEmbeddedArtwork(AudioMetadataFormat.FLAC, listOf(picture(back)))
        assertNull(onlyBack.frontIndex)
        assertEquals(0, onlyBack.backIndex)

        val backFirst = selectEmbeddedArtwork(AudioMetadataFormat.MP3, listOf(picture(back), picture(other)))
        assertEquals(1, backFirst.frontIndex)
        assertEquals(EmbeddedArtworkEvidence.FIRST_NON_BACK_PICTURE, backFirst.frontEvidence)

        // Formats without back cover support still never show a typed back cover as the front.
        val ogg = selectEmbeddedArtwork(AudioMetadataFormat.OGG, listOf(picture(back)))
        assertNull(ogg.frontIndex)
        assertNull(ogg.backIndex)
        assertFalse(ogg.backCoverSupported)
    }

    @Test fun theFirstOfSeveralTypedCoversIsChosen() {
        val selection = selectEmbeddedArtwork(
            AudioMetadataFormat.MP3,
            listOf(picture(back, seed = 1), picture(front, seed = 2), picture(back, seed = 3), picture(front, seed = 4))
        )
        assertEquals(1, selection.frontIndex)
        assertEquals(0, selection.backIndex)
    }

    @Test fun mp4UsesItsFirstCoverAndNeverGuessesABackCover() {
        val selection = selectEmbeddedArtwork(AudioMetadataFormat.MP4, listOf(picture(null, seed = 1), picture(null, seed = 2)))
        assertEquals(0, selection.frontIndex)
        assertEquals(EmbeddedArtworkEvidence.MP4_FIRST_COVER, selection.frontEvidence)
        assertNull(selection.backIndex)
        assertFalse(selection.backCoverSupported)
        assertEquals(EmbeddedArtworkSelection.NONE.frontIndex, selectEmbeddedArtwork(AudioMetadataFormat.MP4, emptyList()).frontIndex)
    }

    @Test fun otherContainersOfferNoBackCover() {
        listOf(AudioMetadataFormat.OGG, AudioMetadataFormat.WAV, AudioMetadataFormat.AIFF).forEach { format ->
            val selection = selectEmbeddedArtwork(format, listOf(picture(back), picture(front)))
            assertEquals(1, selection.frontIndex)
            assertNull(selection.backIndex)
            assertFalse(selection.backCoverSupported)
        }
    }

    @Test fun linkedEmptyAndOversizedPicturesAreNeverChosen() {
        val selection = selectEmbeddedArtwork(
            AudioMetadataFormat.MP3,
            listOf(
                picture(front, linked = true),
                picture(front, size = 0),
                picture(front, size = MAX_EMBEDDED_PICTURE_BYTES + 1),
                picture(back, linked = true),
                picture(front, seed = 9)
            )
        )
        assertEquals(4, selection.frontIndex)
        assertNull(selection.backIndex)
        assertNull(selectEmbeddedArtwork(AudioMetadataFormat.MP4, listOf(picture(null, size = 0))).frontIndex)
    }

    @Test fun unreadablePictureFramesAreNeverChosen() {
        val unreadable = EmbeddedPictureEntry(null, "", "unreadable:APIC", ByteArray(8) { 1 }, readable = false)
        assertNull(selectEmbeddedArtwork(AudioMetadataFormat.MP3, listOf(unreadable)).frontIndex)
        assertEquals(1, selectEmbeddedArtwork(AudioMetadataFormat.MP3, listOf(unreadable, picture(other))).frontIndex)
    }

    @Test fun picturesBeyondTheBoundAreIgnored() {
        val pictures = List(MAX_EMBEDDED_PICTURES_CONSIDERED) { picture(media, seed = it) } + picture(back)
        val selection = selectEmbeddedArtwork(AudioMetadataFormat.MP3, pictures)
        assertEquals(0, selection.frontIndex)
        assertNull(selection.backIndex)
    }

    // --- Front cover removal plan ---------------------------------------------------------------

    private val replace = FrontArtworkChange.Replace(FrontArtworkImageData(byteArrayOf(1, 2, 3), "image/jpeg", 1, 1))
    private val id3 = EmbeddedPictureContainer.ID3V2

    @Test fun everyTypedFrontCoverIsRemovedAndNothingElse() {
        val pictures = listOf(picture(front, seed = 1), picture(back), picture(other), picture(media), picture(front, seed = 2))
        assertEquals(FrontArtworkRemovalPlan.Remove(setOf(0, 4)), planFrontArtworkRemoval(id3, pictures, replace))
    }

    @Test fun aSingleUntypedPictureIsTheLegacyFrontCover() {
        val pictures = listOf(picture(back), picture(other))
        assertEquals(FrontArtworkRemovalPlan.Remove(setOf(1)), planFrontArtworkRemoval(id3, pictures, replace))
        assertEquals(FrontArtworkRemovalPlan.Remove(setOf(1)), planFrontArtworkRemoval(id3, pictures, FrontArtworkChange.Clear))
        assertEquals(
            FrontArtworkRemovalPlan.Remove(setOf(0)),
            planFrontArtworkRemoval(EmbeddedPictureContainer.VORBIS, listOf(picture(null)), FrontArtworkChange.Clear)
        )
    }

    @Test fun severalUntypedPicturesAreKeptOnReplaceAndRefusedOnClear() {
        val pictures = listOf(picture(other, seed = 1), picture(other, seed = 2))
        assertEquals(FrontArtworkRemovalPlan.Remove(emptySet()), planFrontArtworkRemoval(id3, pictures, replace))
        assertEquals(
            FrontArtworkRemovalPlan.Refuse(FrontArtworkRefusal.AMBIGUOUS_FRONT_COVER),
            planFrontArtworkRemoval(id3, pictures, FrontArtworkChange.Clear)
        )
    }

    @Test fun clearingIsRefusedWhenAnotherPictureWouldStillShowAsTheFrontCover() {
        val pictures = listOf(picture(front), picture(media))
        assertEquals(
            FrontArtworkRemovalPlan.Refuse(FrontArtworkRefusal.AMBIGUOUS_FRONT_COVER),
            planFrontArtworkRemoval(EmbeddedPictureContainer.FLAC, pictures, FrontArtworkChange.Clear)
        )
        // A replacement keeps the media picture after the new front cover.
        assertEquals(FrontArtworkRemovalPlan.Remove(setOf(0)), planFrontArtworkRemoval(EmbeddedPictureContainer.FLAC, pictures, replace))
    }

    @Test fun clearingKeepsBackCovers() {
        val pictures = listOf(picture(back), picture(front))
        assertEquals(FrontArtworkRemovalPlan.Remove(setOf(1)), planFrontArtworkRemoval(id3, pictures, FrontArtworkChange.Clear))
        assertEquals(FrontArtworkRemovalPlan.Remove(emptySet()), planFrontArtworkRemoval(id3, listOf(picture(back)), FrontArtworkChange.Clear))
    }

    @Test fun mp4ReplacesItsFirstCoverAndRefusesToClearOneOfSeveral() {
        val mp4 = EmbeddedPictureContainer.MP4
        val two = listOf(picture(null, seed = 1), picture(null, seed = 2))
        assertEquals(FrontArtworkRemovalPlan.Remove(setOf(0)), planFrontArtworkRemoval(mp4, two, replace))
        assertEquals(FrontArtworkRemovalPlan.Remove(emptySet()), planFrontArtworkRemoval(mp4, emptyList(), replace))
        assertEquals(FrontArtworkRemovalPlan.Remove(setOf(0)), planFrontArtworkRemoval(mp4, two.take(1), FrontArtworkChange.Clear))
        assertEquals(
            FrontArtworkRemovalPlan.Refuse(FrontArtworkRefusal.AMBIGUOUS_FRONT_COVER),
            planFrontArtworkRemoval(mp4, two, FrontArtworkChange.Clear)
        )
    }

    @Test fun signaturesDistinguishTypeDescriptionAndContentButNotMimeType() {
        val base = EmbeddedPictureEntry(4, "image/jpeg", "Back", byteArrayOf(1, 2))
        assertEquals(base.signature, EmbeddedPictureEntry(4, "image/jpg", "Back", byteArrayOf(1, 2)).signature)
        assertFalse(base.signature == EmbeddedPictureEntry(3, "image/jpeg", "Back", byteArrayOf(1, 2)).signature)
        assertFalse(base.signature == EmbeddedPictureEntry(4, "image/jpeg", "Rear", byteArrayOf(1, 2)).signature)
        assertFalse(base.signature == EmbeddedPictureEntry(4, "image/jpeg", "Back", byteArrayOf(1, 3)).signature)
    }
}
