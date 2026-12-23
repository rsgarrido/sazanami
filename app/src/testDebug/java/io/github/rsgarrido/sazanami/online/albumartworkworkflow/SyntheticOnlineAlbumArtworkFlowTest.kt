package io.github.rsgarrido.sazanami.online.albumartworkworkflow

import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbedStatus
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingAcknowledgement
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.BACK
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.FRONT
import io.github.rsgarrido.sazanami.online.albumartwork.SyntheticOnlineAlbumArtworkSource
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkPreviewStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The debug build's whole flow with its own synthetic source: search, release, preview, save. */
class SyntheticOnlineAlbumArtworkFlowTest {
    @get:Rule val folder = TemporaryFolder()

    private val source = SyntheticOnlineAlbumArtworkSource

    @Test fun frontAndBackAreFoundAndSavedAsSyntheticArtwork() = albumArtworkWorkflowTest(folder.root, source) {
        listOf(FRONT to 1, BACK to 2).forEach { (side, image) ->
            list(side, source.releaseId(1))
            show(source.imageId(1, image))
            val confirming = review()
            assertTrue(confirming.review.required.isEmpty())
            assertEquals(OnlineAlbumArtworkSaveStatus.Saved(side), acceptAndConfirm(confirming))
            host.close()
            untilClosed()
        }
        val saved = repository.getAll()
        assertEquals(setOf(FRONT, BACK), saved.map { it.side }.toSet())
        saved.forEach { row ->
            assertTrue(row.provenance!!.isSynthetic)
            assertNull("No link can be made to a made-up release", row.provenance!!.catalogReference)
        }
        assertEquals("Exactly what was downloaded", 2, assets.files.size)
        assertEquals(0, env.manager.staging().stagedCount)
    }

    @Test fun aSyntheticFrontIsEmbeddedOnlyWithItsWarningAccepted() = embedsOnlyWithItsWarningAccepted(FRONT, image = 1)

    @Test fun aSyntheticBackIsEmbeddedOnlyWithItsWarningAccepted() = embedsOnlyWithItsWarningAccepted(BACK, image = 2)

    private fun embedsOnlyWithItsWarningAccepted(side: AlbumArtworkSide, image: Int) = albumArtworkWorkflowTest(folder.root, source) {
        list(side, source.releaseId(1))
        show(source.imageId(1, image))
        host.reviewEmbedding()
        val confirming = until { it.embed is AlbumArtworkEmbedStatus.Confirming }.embed as AlbumArtworkEmbedStatus.Confirming
        val synthetic = AlbumArtworkEmbeddingAcknowledgement.SYNTHETIC_BECOMES_PART_OF_FILES
        assertEquals(setOf(synthetic), confirming.required)
        assertNull(host.confirmEmbedding(confirming.review))
        host.acknowledgeEmbedding(confirming.review, synthetic, true)
        host.onFileAccess(host.confirmEmbedding(confirming.review)!!.id, granted = true)
        until { it.embed is AlbumArtworkEmbedStatus.Finished }
        assertEquals(2, files.committed.size)
        assertEquals(List(2) { side }, files.sides.toList())
        assertTrue("It is not recorded as saved artwork", repository.getAll().isEmpty())
    }

    @Test fun aDamagedDownloadIsRejectedAndNeverOfferedForSaving() = albumArtworkWorkflowTest(folder.root, source) {
        list(BACK, source.releaseId(5))
        host.selectArtwork(source.imageId(5, 2))
        val rejected = until { it.session.selection?.preview is OnlineAlbumArtworkPreviewStatus.Rejected }
        assertEquals(false, rejected.canReview)
        host.review()
        assertEquals(OnlineAlbumArtworkSaveStatus.Idle, current?.save)
        assertTrue(repository.getAll().isEmpty())
    }
}
