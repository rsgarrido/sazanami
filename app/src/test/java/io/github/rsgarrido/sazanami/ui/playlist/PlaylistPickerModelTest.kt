package io.github.rsgarrido.sazanami.ui.playlist

import io.github.rsgarrido.sazanami.data.Playlist
import io.github.rsgarrido.sazanami.data.PlaylistFolder
import io.github.rsgarrido.sazanami.data.PlaylistPickerSort
import io.github.rsgarrido.sazanami.data.PlaylistType
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistPickerModelTest {
    @Test
    fun savedSortHasAStableDefaultAndRoundTripsEveryOption() {
        assertEquals(PlaylistPickerSort.RECENTLY_MODIFIED, PlaylistPickerSort.fromStorageValue(null))
        assertEquals(PlaylistPickerSort.RECENTLY_MODIFIED, PlaylistPickerSort.fromStorageValue("unknown"))
        for (sort in PlaylistPickerSort.entries) {
            assertEquals(sort, PlaylistPickerSort.fromStorageValue(sort.storageValue))
        }
    }

    @Test
    fun alphabeticalOrderUsesStableTiesEvenAfterMembershipChangesModificationTime() {
        val playlists = listOf(
            Playlist(2, "a mix", 0, modifiedAt = 30),
            Playlist(3, "Zulu", 0, modifiedAt = 20),
            Playlist(1, "A MIX", 0, modifiedAt = 30)
        )
        val changed = playlists.map { if (it.playlistId == 3L) it.copy(modifiedAt = 40L, songCount = 1) else it }
        val before = catalog(playlists)
        val after = catalog(changed)
        assertEquals(listOf(1L, 2L, 3L), before.ids(PlaylistPickerSort.RECENTLY_MODIFIED))
        assertEquals(listOf(3L, 1L, 2L), after.ids(PlaylistPickerSort.RECENTLY_MODIFIED))
        assertEquals(listOf(1L, 2L, 3L), before.ids(PlaylistPickerSort.NAME_ASCENDING))
        assertEquals(before.ids(PlaylistPickerSort.NAME_ASCENDING), after.ids(PlaylistPickerSort.NAME_ASCENDING))
        assertEquals(listOf(3L, 1L, 2L), after.ids(PlaylistPickerSort.NAME_DESCENDING))
    }

    @Test
    fun globalSearchKeepsFolderContextAndClearingRestoresTheBrowsedFolder() {
        val root = Playlist(1, "Café mixes", 0)
        val nested = Playlist(2, "CAFE\u0301", 1, folderId = 10, songMembershipKeys = setOf("song-a"))
        val smart = Playlist(3, "Cafe rules", 0, type = PlaylistType.SMART, folderId = 20)
        val catalog = catalog(
            listOf(root, nested, smart),
            listOf(folder(10, "Road trips"), folder(20, "Smart only"), folder(30, "Empty")),
            setOf("song-a", "song-b")
        )
        assertEquals(listOf("Empty", "Road trips", "Smart only"), catalog.folders.map { it.folder.name })
        assertEquals(listOf(0, 1, 0), catalog.folders.map { it.eligibleCount })
        val browse = catalog.visibleDestinations(10, "", PlaylistPickerSort.NAME_ASCENDING)
        val search = catalog.visibleDestinations(10, "Ｃａｆé", PlaylistPickerSort.NAME_DESCENDING)
        assertEquals(listOf(1L, 2L), search.map { it.playlist.playlistId })
        assertEquals(listOf(null, "Road trips"), search.map { it.folderName })
        assertEquals(listOf(0, 1), search.map { it.matchedCount })
        assertEquals(setOf(1L, 2L), catalog.eligiblePlaylistIds)
        assertSame(browse.single(), search.last())
        assertSame(browse.single(), catalog.visibleDestinations(10, " ", PlaylistPickerSort.NAME_ASCENDING).single())
        assertTrue(catalog.visibleDestinations(20, "", PlaylistPickerSort.NAME_ASCENDING).isEmpty())
        assertTrue(catalog.visibleDestinations(10, "missing", PlaylistPickerSort.NAME_ASCENDING).isEmpty())
        assertEquals("cafe", normalizePlaylistPickerQuery(" CAFÉ ", Locale.forLanguageTag("es")))
    }

    @Test
    fun selectionEligibilityTracksCurrentMembershipAndExcludesSmartDestinations() {
        val keys = setOf("song-a", "song-b")
        val playlists = listOf(
            Playlist(1, "All", 2, songMembershipKeys = keys),
            Playlist(2, "Some", 1, songMembershipKeys = setOf("song-a")),
            Playlist(3, "None", 0),
            Playlist(4, "Smart", 0, type = PlaylistType.SMART)
        )
        assertEquals(setOf(2L, 3L), catalog(playlists, keys = keys).eligiblePlaylistIds)
        assertTrue(catalog(playlists, keys = emptySet()).eligiblePlaylistIds.isEmpty())
    }

    @Test
    fun sortingSearchingAndBrowsingReuseMembershipForSmallAndLargeCollections() {
        for (size in listOf(10, 200, 500, 1_000)) {
            var membershipChecks = 0
            val members = setOf("song-a", "song-c")
            val countedMembership = object : Set<String> by members {
                override fun contains(element: String): Boolean {
                    membershipChecks++
                    return members.contains(element)
                }
            }
            val playlists = (1L..size.toLong()).map { id ->
                Playlist(
                    id, "Mix ${id.toString().padStart(4, '0')}", 2,
                    folderId = 1L.takeIf { id % 2 == 0L }, songMembershipKeys = countedMembership
                )
            }
            val catalog = catalog(playlists, listOf(folder(1, "Folder")), setOf("song-a", "song-b"))
            assertEquals(size * 2, membershipChecks)
            assertEquals(size, catalog.visibleDestinations(null, "mix", PlaylistPickerSort.NAME_ASCENDING).size)
            assertEquals(size / 2, catalog.visibleDestinations(1, "", PlaylistPickerSort.RECENTLY_MODIFIED).size)
            assertEquals(size.toLong(), catalog.visibleDestinations(1, "mix", PlaylistPickerSort.NAME_DESCENDING).first().playlist.playlistId)
            assertEquals(size * 2, membershipChecks)
        }
    }

    private fun catalog(
        playlists: List<Playlist>,
        folders: List<PlaylistFolder> = emptyList(),
        keys: Set<String> = emptySet()
    ) = PlaylistPickerCatalog(playlists, folders, keys, Locale.ENGLISH, String.CASE_INSENSITIVE_ORDER)

    private fun PlaylistPickerCatalog.ids(sort: PlaylistPickerSort) =
        visibleDestinations(null, "", sort).map { it.playlist.playlistId }

    private fun folder(id: Long, name: String) = PlaylistFolder(id, name, 1, 0, 0)
}
