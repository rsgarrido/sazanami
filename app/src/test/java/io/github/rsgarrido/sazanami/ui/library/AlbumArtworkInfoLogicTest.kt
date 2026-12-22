package io.github.rsgarrido.sazanami.ui.library

import android.net.Uri
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagedSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkOrigin
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.ResolvedAlbumArtwork
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenance
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenanceFixtures
import io.github.rsgarrido.sazanami.ui.settings.SettingsLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

/** Telling saved online artwork from the user's own files, and what may be linked for it. */
class AlbumArtworkInfoLogicTest {
    private fun side(
        origin: AlbumArtworkOrigin?,
        provenance: SavedAlbumArtworkProvenance? = null,
        unreadable: Boolean = false
    ) = AlbumArtworkManagedSide(
        side = AlbumArtworkSide.FRONT,
        shown = origin?.let { ResolvedAlbumArtwork(AlbumArtworkSide.FRONT, mock(Uri::class.java), it) },
        underlying = null,
        hasManagedArtwork = provenance != null || unreadable || origin == AlbumArtworkOrigin.APP_MANAGED,
        isCarriedOver = false,
        provenance = provenance,
        hasUnreadableProvenance = unreadable
    )

    @Test fun manualEmbeddedFolderAndOnlineArtworkAreToldApart() {
        val real = SavedAlbumArtworkProvenanceFixtures.provenance()
        val managed = AlbumArtworkOrigin.APP_MANAGED
        assertEquals(R.string.album_artwork_source_managed, albumArtworkSideSourceLabel(side(managed)))
        assertEquals(R.string.album_artwork_source_online, albumArtworkSideSourceLabel(side(managed, real)))
        assertEquals(
            R.string.album_artwork_source_synthetic,
            albumArtworkSideSourceLabel(side(managed, SavedAlbumArtworkProvenanceFixtures.synthetic()))
        )
        assertEquals("Never shown as a chosen file", R.string.album_artwork_source_online, albumArtworkSideSourceLabel(side(managed, unreadable = true)))
        assertEquals(R.string.album_artwork_source_embedded, albumArtworkSideSourceLabel(side(AlbumArtworkOrigin.EMBEDDED)))
        assertEquals(R.string.album_artwork_source_folder, albumArtworkSideSourceLabel(side(AlbumArtworkOrigin.FOLDER)))
        assertEquals(R.string.album_artwork_source_none, albumArtworkSideSourceLabel(side(null)))
        // The label is about the image on screen, not about a saved one that cannot be read.
        assertEquals(R.string.album_artwork_source_embedded, albumArtworkSideSourceLabel(side(AlbumArtworkOrigin.EMBEDDED, real)))
        assertFalse(side(managed).isFromOnlineSource)
        assertTrue(side(managed, unreadable = true).isFromOnlineSource)
    }

    @Test fun onlyRealArtworkCanBeLinkedToItsCatalogEntry() {
        assertNull(SavedAlbumArtworkProvenanceFixtures.synthetic().catalogReference)
        val reference = SavedAlbumArtworkProvenanceFixtures.provenance().catalogReference!!
        val release = "https://musicbrainz.org/release/${SavedAlbumArtworkProvenanceFixtures.RELEASE}"
        assertEquals(release, SettingsLinks.albumArtworkRelease(reference))
        assertEquals("$release/cover-art", SettingsLinks.albumArtworkReleaseImages(reference))
    }

    @Test fun reportedTypesAndFormatsAreNamedAndUnknownOnesKeptAsStated() {
        assertEquals(R.string.album_artwork_type_front, albumArtworkTypeRes("Front"))
        assertEquals(R.string.album_artwork_type_matrix, albumArtworkTypeRes("Matrix/Runout"))
        assertNull(albumArtworkTypeRes("Hologram"))
        assertEquals("JPEG", albumArtworkFormatName("image/jpeg"))
    }
}
