package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.mockito.Mockito.mock

/** Back cover file names, their precedence, and matching them to songs like front covers. */
class FolderBackArtworkTest {
    @Test fun backCoverNamesAreExactAndCaseInsensitive() {
        assertEquals(0, albumBackArtworkFilenamePriority("back.jpg"))
        assertEquals(0, albumBackArtworkFilenamePriority("BACK.JPG"))
        assertEquals(1, albumBackArtworkFilenamePriority("Back.Jpeg"))
        assertEquals(2, albumBackArtworkFilenamePriority("back.PNG"))
        assertEquals(3, albumBackArtworkFilenamePriority("REAR.jpg"))
        assertEquals(4, albumBackArtworkFilenamePriority("rear.JPEG"))
        assertEquals(5, albumBackArtworkFilenamePriority("Rear.png"))
        listOf("back.webp", "backcover.jpg", "my-back.jpg", "rear .jpg", "back", "cover.jpg", "folder.jpg").forEach {
            assertNull(it, albumBackArtworkFilenamePriority(it))
        }
    }

    @Test fun backNamesAreNotFrontCoversAndFrontNamesAreUnchanged() {
        listOf("back.jpg", "rear.png").forEach { assertEquals(false, isLikelyAlbumCoverFile(it)) }
        listOf("cover.jpg", "folder.jpeg", "front.png", "album.jpg").forEach {
            assertEquals(true, isLikelyAlbumCoverFile(it))
            assertNull(albumBackArtworkFilenamePriority(it))
        }
    }

    @Test fun precedenceIsIndependentOfListingOrder() {
        val candidates = listOf(
            candidate(5, "rear.png"), candidate(3, "rear.jpg"), candidate(2, "back.png"),
            candidate(0, "back.jpg"), candidate(1, "back.jpeg"), candidate(4, "rear.jpeg")
        )
        val forward = candidates.fold(null as FolderBackArtworkCandidate?) { best, next -> preferFolderBackArtwork(best, next) }
        val backward = candidates.reversed().fold(null as FolderBackArtworkCandidate?) { best, next -> preferFolderBackArtwork(best, next) }
        assertEquals("back.jpg", forward?.orderKey)
        assertEquals("back.jpg", backward?.orderKey)
    }

    @Test fun equalPriorityNamesBreakTiesByTheirKey() {
        val upper = candidate(0, "tree/document/Album%2FBACK.JPG")
        val lower = candidate(0, "tree/document/Album%2Fback.jpg")
        assertSame(upper, preferFolderBackArtwork(lower, upper))
        assertSame(upper, preferFolderBackArtwork(upper, lower))
    }

    @Test fun backCoversMatchSongsExactlyAsFrontCoversDo() {
        val albumFront = mock(Uri::class.java)
        val albumBack = mock(Uri::class.java)
        val rootBack = mock(Uri::class.java)
        val snapshot = FolderArtworkSnapshot(
            covers = mapOf("Artist/Album" to albumFront),
            artists = emptyList(),
            backCovers = mapOf("Artist/Album" to albumBack, "" to rootBack)
        )
        val resolver = FolderArtworkResolver(mock(Context::class.java), mock(Uri::class.java), snapshot)

        val inAlbum = song(relativePath = "Music/Artist/Album/", folderPath = "/storage/emulated/0/Music/Artist/Album")
        assertSame(albumFront, resolver.resolve(inAlbum))
        assertSame(albumBack, resolver.resolveBack(inAlbum))

        val atRoot = song(relativePath = "", folderPath = "")
        assertNull(resolver.resolve(atRoot))
        assertSame(rootBack, resolver.resolveBack(atRoot))

        val elsewhere = song(relativePath = "Music/Other/Album/", folderPath = "/storage/emulated/0/Music/Other/Album")
        assertNull(resolver.resolveBack(elsewhere))
    }

    @Test fun noBackCoverWithoutFolderAccessOrBackFiles() {
        val front = mock(Uri::class.java)
        val snapshot = FolderArtworkSnapshot(covers = mapOf("Album" to front), artists = emptyList())
        val inAlbum = song(relativePath = "Music/Album/", folderPath = "/storage/emulated/0/Music/Album")

        assertSame(front, FolderArtworkResolver(mock(Context::class.java), mock(Uri::class.java), snapshot).resolve(inAlbum))
        assertNull(FolderArtworkResolver(mock(Context::class.java), mock(Uri::class.java), snapshot).resolveBack(inAlbum))
        assertNull(FolderArtworkResolver(mock(Context::class.java), null, snapshot.copy(backCovers = mapOf("Album" to front))).resolveBack(inAlbum))
    }

    private fun candidate(priority: Int, key: String) = FolderBackArtworkCandidate(priority, key, mock(Uri::class.java))

    private fun song(relativePath: String, folderPath: String) = Song(
        id = 1L,
        title = "Track",
        artist = "Artist",
        album = "Album",
        trackNumber = 1,
        duration = 1000L,
        uri = mock(Uri::class.java),
        filePath = "$folderPath/track.mp3",
        folderPath = folderPath,
        albumArtUri = null,
        relativePath = relativePath
    )
}
