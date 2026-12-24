package io.github.rsgarrido.sazanami.ui.library

import androidx.compose.ui.graphics.ImageBitmap
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbedStatus
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingProblem
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkEmbeddingState
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkImage
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkImageProblem
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkImageStatus
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

/** What is said about embedding an image from the device; the rest is shared with online images. */
class AlbumArtworkEmbeddingPresentationTest {
    private val opened = LocalAlbumArtworkEmbeddingState(identityOf(listOf(song(1, "Music/Album"))), AlbumArtworkSide.BACK)
    private val ready = opened.copy(
        image = LocalAlbumArtworkImageStatus.Ready(
            LocalAlbumArtworkImage(ByteArray(1), "image/png", 1, 1, mock(ImageBitmap::class.java))
        )
    )

    @Test fun everyRefusedImageSaysWhy() {
        val messages = LocalAlbumArtworkImageProblem.entries.map { problem ->
            val state = opened.copy(image = LocalAlbumArtworkImageStatus.Refused(problem))
            assertFalse(localAlbumArtworkEmbedIsBusy(state))
            localAlbumArtworkEmbedMessage(state)!!
        }
        assertTrue(messages.all { it.error })
        assertEquals(messages.size, messages.map { it.res }.distinct().size)
    }

    @Test fun nothingSuggestsAnOnlineSourceForAnImageFromTheDevice() {
        val online = setOf(
            R.string.online_album_artwork_embed_problem_source, R.string.online_album_artwork_embed_problem_not_authorized,
            R.string.online_album_artwork_embed_problem_preview, R.string.online_album_artwork_embed_problem_altered
        )
        AlbumArtworkEmbeddingProblem.entries.forEach { problem ->
            val message = localAlbumArtworkEmbedMessage(ready.copy(embed = AlbumArtworkEmbedStatus.NotEmbedded(problem)))!!
            assertTrue(message.error)
            assertFalse("$problem", message.res in online)
        }
        assertEquals(
            R.string.online_album_artwork_embed_problem_access,
            localAlbumArtworkNotEmbeddedRes(AlbumArtworkEmbeddingProblem.ACCESS_DENIED)
        )
    }

    @Test fun eachStepIsAnnounced() {
        assertEquals(ArtistPictureMessage.text(R.string.album_artwork_embed_local_checking), localAlbumArtworkEmbedMessage(opened))
        assertTrue(localAlbumArtworkEmbedIsBusy(opened))
        val reviewing = ready.copy(embed = AlbumArtworkEmbedStatus.Reviewing)
        assertEquals(ArtistPictureMessage.text(R.string.online_album_artwork_embed_reviewing), localAlbumArtworkEmbedMessage(reviewing))
        assertTrue(localAlbumArtworkEmbedIsBusy(reviewing))
        assertNull("Shown as progress", localAlbumArtworkEmbedMessage(ready.copy(embed = AlbumArtworkEmbedStatus.Embedding(1, 2))))
        assertTrue(ready.copy(embed = AlbumArtworkEmbedStatus.NotEmbedded(AlbumArtworkEmbeddingProblem.ACCESS_DENIED)).canReviewAgain)
        assertFalse(ready.copy(embed = AlbumArtworkEmbedStatus.Embedding(1, 2)).canReviewAgain)
    }
}
