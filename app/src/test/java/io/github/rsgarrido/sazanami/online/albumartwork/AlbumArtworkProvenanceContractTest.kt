package io.github.rsgarrido.sazanami.online.albumartwork

import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenance
import io.github.rsgarrido.sazanami.online.coverart.CoverArtResponseParser
import io.github.rsgarrido.sazanami.online.coverart.CoverArtSize
import io.github.rsgarrido.sazanami.online.images.OnlineImageFormat
import io.github.rsgarrido.sazanami.online.images.OnlineImageInspector
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Saved provenance is local data and knows no online code, so it repeats the bounds of what the
 * source and the image checks accept. They must agree, or accepted artwork could not be saved.
 */
class AlbumArtworkProvenanceContractTest {
    @Test fun sourcesAreNamedAlike() {
        assertEquals(MusicBrainzCoverArtSource.SOURCE_ID, SavedAlbumArtworkProvenance.SOURCE_MUSICBRAINZ_COVER_ART)
        assertEquals(OnlineAlbumArtworkFeatureAvailability.SYNTHETIC_SOURCE_ID, SavedAlbumArtworkProvenance.SOURCE_SYNTHETIC)
    }

    @Test fun reportedTextHasTheSameBounds() {
        assertEquals(CoverArtResponseParser.MAX_TYPES, SavedAlbumArtworkProvenance.MAX_TYPES)
        assertEquals(CoverArtResponseParser.MAX_TYPE_LENGTH, SavedAlbumArtworkProvenance.MAX_TYPE_LENGTH)
        assertEquals(CoverArtResponseParser.MAX_TEXT_FIELD_LENGTH, SavedAlbumArtworkProvenance.MAX_COMMENT_LENGTH)
    }

    @Test fun imagesHaveTheSameSizesFormatsAndDimensions() {
        assertEquals(CoverArtSize.entries.map { it.pixels }.toSet(), SavedAlbumArtworkProvenance.REQUESTED_SIZES)
        assertEquals(OnlineImageFormat.entries.map { it.mediaType }.toSet(), SavedAlbumArtworkProvenance.RETRIEVED_MEDIA_TYPES)
        assertEquals(OnlineImageInspector.MAX_DIMENSION, SavedAlbumArtworkProvenance.MAX_RETRIEVED_DIMENSION)
        assertEquals(OnlineImageInspector.MAX_PIXELS, SavedAlbumArtworkProvenance.MAX_RETRIEVED_PIXELS)
    }
}
