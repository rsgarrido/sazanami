package io.github.rsgarrido.sazanami.data

import android.net.Uri
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.ui.library.ArtistPictureOrigin
import io.github.rsgarrido.sazanami.ui.library.ArtistPictureUiEnvironment
import io.github.rsgarrido.sazanami.ui.library.albumArtworkSideSourceLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

/**
 * Synthetic artwork already stored by a debug build, in a build that displays none (release and
 * benchmark): the ordinary local artwork shows, and the assignment stays available to manage.
 */
class SyntheticArtworkPresentationTest {
    private val embedded = mock(Uri::class.java)
    private val saved = mock(Uri::class.java)
    private val songs = listOf(song(1, "Music/A").copy(albumArtUri = embedded), song(2, "Music/A").copy(albumArtUri = embedded))
    private val identity = AlbumArtworkFixtures.identityOf(songs)

    private fun front(provenance: SavedAlbumArtworkProvenance?) = AlbumArtworkAssignment(
        identity.ownerKey, AlbumArtworkSide.FRONT, "a", 1L, descriptor = identity.descriptor, provenance = provenance
    )

    private val synthetic = front(SavedAlbumArtworkProvenanceFixtures.synthetic())
    private val online = front(SavedAlbumArtworkProvenanceFixtures.provenance())
    private val manual = front(null)

    /** As [ManagedAlbumArtworkUris] decides, for an image that can be read. */
    private fun uris(presentsSynthetic: Boolean): (AlbumArtworkAssignment) -> Uri? =
        { assignment -> saved.takeIf { assignment.isPresentable(presentsSynthetic) } }

    @Test fun onlySyntheticAlbumArtworkIsHiddenAndOnlyWhereItIsNotDisplayed() {
        assertFalse(synthetic.isPresentable(presentsSynthetic = false))
        assertTrue(synthetic.isPresentable(presentsSynthetic = true))
        listOf(online, manual).forEach { assertTrue(it.isPresentable(presentsSynthetic = false)) }
    }

    @Test fun theLibraryFallsBackToTheAlbumsOwnArtwork() {
        fun shown(assignment: AlbumArtworkAssignment, presentsSynthetic: Boolean) = songs
            .withManagedAlbumArtwork(managedFrontArtworkByMembership(songs, listOf(assignment), uris(presentsSynthetic)))
            .map(Song::displayArtworkUri)
        assertEquals(listOf(embedded, embedded), shown(synthetic, presentsSynthetic = false))
        assertEquals(listOf(saved, saved), shown(synthetic, presentsSynthetic = true))
        assertEquals(listOf(saved, saved), shown(online, presentsSynthetic = false))
        assertEquals(listOf(saved, saved), shown(manual, presentsSynthetic = false))
    }

    @Test fun viewersFallBackOnBothSides() {
        val album = resolveLibraryAlbums(songs).single()
        val folderBack = mock(Uri::class.java)
        val resolver = AlbumArtworkSideResolver(
            managedUri = uris(presentsSynthetic = false),
            embeddedBack = { null },
            folderBack = { folderBack },
            isEmbeddedArtwork = { it === embedded }
        )
        assertEquals(ResolvedAlbumArtwork(AlbumArtworkSide.FRONT, embedded, AlbumArtworkOrigin.EMBEDDED), resolver.resolveFront(album, synthetic))
        assertEquals(
            ResolvedAlbumArtwork(AlbumArtworkSide.BACK, folderBack, AlbumArtworkOrigin.FOLDER),
            resolver.resolveBack(album, synthetic.copy(side = AlbumArtworkSide.BACK))
        )
        assertSame(saved, resolver.resolveFront(album, online)?.uri)
    }

    @Test fun hiddenAlbumArtworkCanStillBeManagedAndIsNotCalledUnreadable() {
        val plan = AlbumArtworkManagementPlanner.plan(identity, AlbumArtworkSide.FRONT, listOf(synthetic), listOf(identity))
        assertEquals(synthetic, plan.applied)
        assertTrue(plan.hasManagedArtwork)
        val file = ResolvedAlbumArtwork(AlbumArtworkSide.FRONT, embedded, AlbumArtworkOrigin.EMBEDDED)
        val side = AlbumArtworkManagedSide(
            AlbumArtworkSide.FRONT, file, file, hasManagedArtwork = true, isCarriedOver = false,
            provenance = synthetic.provenance, isSyntheticHidden = true
        )
        assertFalse(side.isManagedArtworkUnreadable)
        assertTrue("Its information stays available", side.isFromOnlineSource)
        // The image shown is the file's, and is described as such.
        assertEquals(R.string.album_artwork_source_embedded, albumArtworkSideSourceLabel(side))
    }

    private fun picture(key: String, provenance: SavedArtistPictureProvenance?) =
        ArtistPictureAssignment(key, key, "$key.image", 1L, provenance)

    private val madeUp = picture(
        "made", SavedArtistPictureProvenanceFixtures.provenance().copy(sourceId = SavedArtistPictureProvenance.SOURCE_SYNTHETIC)
    )
    private val commons = picture("online", SavedArtistPictureProvenanceFixtures.provenance())
    private val chosen = picture("manual", null)
    private val pictures = listOf(madeUp, commons, chosen)

    @Test fun androidAutoLeavesOutOnlySyntheticArtistPictures() {
        assertEquals(setOf("online", "manual"), pictures.presentableByArtistKey(presentsSynthetic = false).keys)
        assertEquals(setOf("made", "online", "manual"), pictures.presentableByArtistKey(presentsSynthetic = true).keys)
    }

    @Test fun artistScreensHideASyntheticPictureButKeepItsAssignment() {
        val assignments = pictures.associateBy { it.artistKey }
        val release = ArtistPictureUiEnvironment(assignments = assignments, presentsSynthetic = false)
        assertNull(release.displayedAssignment("made"))
        assertFalse(release.hasDisplayedPicture("made"))
        assertEquals(commons, release.displayedAssignment("online"))
        assertEquals(chosen, release.displayedAssignment("manual"))
        assertTrue(release.hasDisplayedPicture("manual"))
        assertFalse(release.hasDisplayedPicture("unknown"))
        // Change, remove and Picture info work from the assignment, which is still there.
        assertTrue("made" in release.assignments)
        assertTrue((ArtistPictureOrigin.of(release.assignments["made"], false) as ArtistPictureOrigin.Online).attribution.isSynthetic)

        val debug = release.copy(presentsSynthetic = true)
        assertEquals(madeUp, debug.displayedAssignment("made"))
        assertTrue(debug.hasDisplayedPicture("made"))
    }
}
