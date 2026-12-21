package io.github.rsgarrido.sazanami.data

import android.net.Uri
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.mockito.Mockito.mock

/** Front and back resolution chains for artwork viewers: precedence, independence, determinism. */
class AlbumArtworkSideResolverTest {
    private val embeddedFront = mock(Uri::class.java)
    private val folderFront = mock(Uri::class.java)
    private val managedFront = mock(Uri::class.java)
    private val managedBack = mock(Uri::class.java)

    private fun album(vararg songs: Song): ResolvedLibraryAlbum = resolveLibraryAlbums(songs.toList()).single()

    private fun assignment(side: AlbumArtworkSide, reference: String) =
        AlbumArtworkFixtures.assignment(side, reference)

    private fun resolver(
        managed: Map<String, Uri> = emptyMap(),
        embeddedBack: Map<Long, Uri> = emptyMap(),
        folderBack: Map<String, Uri> = emptyMap(),
        embeddedCalls: MutableList<Long> = mutableListOf()
    ) = AlbumArtworkSideResolver(
        managedUri = { assignment -> managed[assignment.assetReference] },
        embeddedBack = { song -> embeddedCalls += song.id; embeddedBack[song.id] },
        folderBack = { song -> folderBack[song.folderPath] },
        isEmbeddedArtwork = { uri -> uri === embeddedFront }
    )

    @Test fun frontPrecedenceIsManagedThenEmbeddedThenFolderThenNone() {
        val withEmbedded = album(song(1, "Music/A").copy(albumArtUri = embeddedFront))
        val withFolder = album(song(2, "Music/B").copy(albumArtUri = folderFront))
        val without = album(song(3, "Music/C"))
        val resolver = resolver(managed = mapOf("front" to managedFront))

        val managed = resolver.resolveFront(withEmbedded, assignment(AlbumArtworkSide.FRONT, "front"))
        assertEquals(ResolvedAlbumArtwork(AlbumArtworkSide.FRONT, managedFront, AlbumArtworkOrigin.APP_MANAGED), managed)
        assertEquals(AlbumArtworkOrigin.EMBEDDED, resolver.resolveFront(withEmbedded, null)?.origin)
        assertSame(embeddedFront, resolver.resolveFront(withEmbedded, null)?.uri)
        assertEquals(AlbumArtworkOrigin.FOLDER, resolver.resolveFront(withFolder, null)?.origin)
        assertNull(resolver.resolveFront(without, null))
    }

    @Test fun backPrecedenceIsManagedThenTypedEmbeddedThenFolderThenNone() {
        val track = song(1, "Music/A").copy(albumArtUri = embeddedFront)
        val embeddedBack = mock(Uri::class.java)
        val folderBack = mock(Uri::class.java)
        val full = resolver(
            managed = mapOf("back" to managedBack),
            embeddedBack = mapOf(1L to embeddedBack),
            folderBack = mapOf(track.folderPath to folderBack)
        )
        val album = album(track)

        assertEquals(AlbumArtworkOrigin.APP_MANAGED, full.resolveBack(album, assignment(AlbumArtworkSide.BACK, "back"))?.origin)
        assertSame(embeddedBack, full.resolveBack(album, null)?.uri)
        assertEquals(AlbumArtworkOrigin.EMBEDDED, full.resolveBack(album, null)?.origin)

        val folderOnly = resolver(folderBack = mapOf(track.folderPath to folderBack))
        assertEquals(ResolvedAlbumArtwork(AlbumArtworkSide.BACK, folderBack, AlbumArtworkOrigin.FOLDER), folderOnly.resolveBack(album, null))

        // The front artwork is never offered as the back.
        assertNull(resolver().resolveBack(album, null))
    }

    @Test fun sidesAreIndependent() {
        val album = album(song(1, "Music/A").copy(albumArtUri = embeddedFront))
        val resolver = resolver(managed = mapOf("front" to managedFront, "back" to managedBack))

        val frontOnly = resolver.resolve(album, mapOf(AlbumArtworkSide.FRONT to assignment(AlbumArtworkSide.FRONT, "front")))
        assertSame(managedFront, frontOnly.front?.uri)
        assertNull(frontOnly.back)

        val backOnly = resolver.resolve(album, mapOf(AlbumArtworkSide.BACK to assignment(AlbumArtworkSide.BACK, "back")))
        assertSame(embeddedFront, backOnly.front?.uri)
        assertEquals(AlbumArtworkOrigin.EMBEDDED, backOnly.front?.origin)
        assertSame(managedBack, backOnly.back?.uri)

        // An assignment of the other side is never used for a side.
        assertNull(resolver.resolveBack(album, assignment(AlbumArtworkSide.FRONT, "front")))
    }

    @Test fun missingManagedAssetsFallBackOnEachSide() {
        val track = song(1, "Music/A").copy(albumArtUri = embeddedFront)
        val folderBack = mock(Uri::class.java)
        val resolver = resolver(folderBack = mapOf(track.folderPath to folderBack))
        val sides = resolver.resolve(
            album(track),
            mapOf(
                AlbumArtworkSide.FRONT to assignment(AlbumArtworkSide.FRONT, "gone-front"),
                AlbumArtworkSide.BACK to assignment(AlbumArtworkSide.BACK, "gone-back")
            )
        )
        assertEquals(AlbumArtworkOrigin.EMBEDDED, sides.front?.origin)
        assertEquals(AlbumArtworkOrigin.FOLDER, sides.back?.origin)
    }

    @Test fun differentBackCoversAcrossTracksAndDiscsResolveDeterministically() {
        val disc1 = song(5, "Music/Band/Set/CD1", album = "Set", disc = 1, track = 2)
        val disc1First = song(6, "Music/Band/Set/CD1", album = "Set", disc = 1, track = 1)
        val disc2 = song(7, "Music/Band/Set/CD2", album = "Set", disc = 2, track = 1)
        val backs = mapOf(5L to mock(Uri::class.java), 6L to mock(Uri::class.java), 7L to mock(Uri::class.java))
        val folders = mapOf(disc1.folderPath to mock(Uri::class.java), disc2.folderPath to mock(Uri::class.java))

        listOf(listOf(disc2, disc1, disc1First), listOf(disc1First, disc2, disc1), listOf(disc1, disc1First, disc2)).forEach { order ->
            val album = resolveLibraryAlbums(order).single()
            val calls = mutableListOf<Long>()
            // Disc 1, track 1 first, whatever order the songs were listed in.
            assertSame(backs.getValue(6L), resolver(embeddedBack = backs, embeddedCalls = calls).resolveBack(album, null)?.uri)
            assertEquals(listOf(6L), calls)
            assertSame(folders.getValue(disc1.folderPath), resolver(folderBack = folders).resolveBack(album, null)?.uri)
        }
    }

    @Test fun deterministicAlbumOrderBreaksTiesByMembershipKey() {
        val a = song(8, "Music/A", track = 1, title = "Same")
        val b = song(9, "Music/A", track = 1, title = "Same")
        assertEquals(deterministicAlbumOrder(listOf(a, b)), deterministicAlbumOrder(listOf(b, a)))
    }
}
