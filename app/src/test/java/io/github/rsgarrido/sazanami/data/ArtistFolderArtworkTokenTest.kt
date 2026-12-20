package io.github.rsgarrido.sazanami.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ArtistFolderArtworkTokenTest {
    private val location = "content://synthetic.documents/tree/music/document/music%2Fartist%2Ffolder.jpg"
    private val revision = "0123456789abcdef"
    private val metadata = ArtistFolderArtworkToken.Metadata(sizeBytes = 2_048L, lastModified = 1_700_000_000_000L)

    private fun token(
        location: String = this.location,
        revision: String = this.revision,
        metadata: ArtistFolderArtworkToken.Metadata? = this.metadata
    ) = ArtistFolderArtworkToken.of(location, revision, metadata)

    @Test
    fun theSameArtworkHasTheSameToken() {
        assertEquals(token(), token())
    }

    @Test
    fun replacingEditingOrMovingTheArtworkChangesTheToken() {
        assertNotEquals(token(), token(metadata = metadata.copy(sizeBytes = 2_049L)))
        assertNotEquals(token(), token(metadata = metadata.copy(lastModified = 1_700_000_000_001L)))
        assertNotEquals(token(), token(revision = "fedcba9876543210"))
        assertNotEquals(token(), token(location = "$location.png"))
    }

    @Test
    fun unreadableOrPartialMetadataIsNeverMistakenForTheArtworkAsSeen() {
        assertNotEquals(token(), token(metadata = null))
        assertNotEquals(token(), token(metadata = ArtistFolderArtworkToken.Metadata(sizeBytes = 2_048L, lastModified = null)))
        // A provider that never reports a value still yields a stable token.
        val partial = ArtistFolderArtworkToken.Metadata(sizeBytes = null, lastModified = null)
        assertEquals(token(metadata = partial), token(metadata = partial))
        assertNotEquals(token(metadata = partial), token(metadata = null))
    }
}
