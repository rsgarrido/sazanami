package io.github.rsgarrido.sazanami.data.visual

import io.github.rsgarrido.sazanami.data.AlbumArtworkAssignment
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.visualAssetIdentity
import io.github.rsgarrido.sazanami.data.visualAssetOwnerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Album artwork sides have their own asset namespaces, apart from each other and every existing owner. */
class AlbumArtworkVisualAssetNamespaceTest {
    @Test
    fun everyOwnerTypeHasItsOwnNamespace() {
        val namespaces = VisualAssetOwnerType.entries.map { it.cacheNamespace }
        assertEquals(namespaces.size, namespaces.distinct().size)
        // Existing namespaces, and so the paths of existing artist and playlist assets, are unchanged.
        assertEquals("playlist", VisualAssetOwnerType.PLAYLIST_IMAGE.cacheNamespace)
        assertEquals("artist", VisualAssetOwnerType.ARTIST_IMAGE.cacheNamespace)
        assertEquals("playlist-collage", VisualAssetOwnerType.PLAYLIST_COLLAGE.cacheNamespace)
        // Nor do they collide with the provider's other path namespaces.
        assertTrue(namespaces.none { it == "library-artwork" || it == "widget-artwork" })
    }

    @Test
    fun frontAndBackUseDifferentOwnerTypes() {
        assertEquals(VisualAssetOwnerType.ALBUM_FRONT_ARTWORK, AlbumArtworkSide.FRONT.visualAssetOwnerType)
        assertEquals(VisualAssetOwnerType.ALBUM_BACK_ARTWORK, AlbumArtworkSide.BACK.visualAssetOwnerType)
        assertEquals(2, AlbumArtworkSide.entries.map { it.visualAssetOwnerType }.distinct().size)
    }

    @Test
    fun bothSidesOfOneAlbumHaveDistinctCacheIdentitiesEvenWithTheSameReference() {
        val front = AlbumArtworkFixtures.assignment(AlbumArtworkSide.FRONT, "same.image").visualAssetIdentity()
        val back = AlbumArtworkFixtures.assignment(AlbumArtworkSide.BACK, "same.image").visualAssetIdentity()
        VisualAssetVariant.entries.forEach { variant ->
            assertNotEquals(front.cacheKey(variant), back.cacheKey(variant))
        }
        assertEquals(AlbumArtworkFixtures.ALBUM_KEY, front.ownerKey)
    }

    @Test
    fun newReferencesAreSafeAndNameTheirSide() {
        val key = AlbumArtworkFixtures.ALBUM_KEY
        val front = VisualAssetStore.newReference(AlbumArtworkSide.FRONT.visualAssetOwnerType, key)
        val back = VisualAssetStore.newReference(AlbumArtworkSide.BACK.visualAssetOwnerType, key)
        val safe = Regex("[A-Za-z0-9_.-]+")
        assertTrue(safe.matches(front) && safe.matches(back))
        assertTrue(front.startsWith("album-front-$key-"))
        assertTrue(back.startsWith("album-back-$key-"))
    }

    @Test
    fun assignmentsCarryTheAlbumKeyAsTheirOnlyOwner() {
        val assignment: AlbumArtworkAssignment = AlbumArtworkFixtures.assignment(AlbumArtworkSide.BACK, "back.image")
        val identity = assignment.visualAssetIdentity()
        assertEquals(VisualAssetIdentity(VisualAssetOwnerType.ALBUM_BACK_ARTWORK, assignment.albumKey, "back.image"), identity)
    }
}
