package io.github.rsgarrido.sazanami.ui.library

import androidx.compose.runtime.saveable.SaverScope
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.ui.state.LibraryAppearanceUiState
import io.github.rsgarrido.sazanami.ui.state.LibraryCategoryAppearance
import io.github.rsgarrido.sazanami.ui.state.gridColumnCountFor
import io.github.rsgarrido.sazanami.ui.state.modeFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryCollectionModelTest {
    @Test
    fun ratedIsASecondarySongsCollection() {
        assertTrue(LibraryTab.RATED in songCollectionTabs)
        assertEquals(LibraryTab.SONGS, LibraryTab.RATED.primaryBrowseTab())
    }

    @Test
    fun songCollectionsShareTheSongsViewPreference() {
        assertEquals(LibraryViewCategory.SONGS, LibraryTab.SONGS.viewCategory())
        assertEquals(LibraryViewCategory.SONGS, LibraryTab.FAVORITES.viewCategory())
        assertEquals(LibraryViewCategory.SONGS, LibraryTab.RATED.viewCategory())
        assertEquals(LibraryViewCategory.SONGS, LibraryTab.RECENTLY_ADDED.viewCategory())

        val appearance = LibraryAppearanceUiState(
            songs = LibraryCategoryAppearance(
                viewMode = LibraryViewMode.GRID,
                gridColumnCount = 3
            )
        )
        listOf(
            LibraryTab.SONGS,
            LibraryTab.FAVORITES,
            LibraryTab.RATED,
            LibraryTab.RECENTLY_ADDED
        ).forEach { tab ->
            assertEquals(LibraryViewMode.GRID, appearance.modeFor(tab))
            assertEquals(3, appearance.gridColumnCountFor(tab))
        }
    }

    @Test
    fun ratingControlsAndSortsAreCollectionAware() {
        assertFalse(LibraryTab.SONGS.showsQuickRateAction())
        assertTrue(LibraryTab.RATED.showsQuickRateAction())
        assertFalse(LibraryTab.FAVORITES.showsQuickRateAction())

        val allOptions = librarySortOptionsFor(LibraryTab.SONGS)
        val ratedOptions = librarySortOptionsFor(LibraryTab.RATED)
        val favoriteOptions = librarySortOptionsFor(LibraryTab.FAVORITES)
        assertFalse(LibrarySortOption.RATING in allOptions)
        assertTrue(LibrarySortOption.RATING in ratedOptions)
        assertEquals(
            listOf(
                LibrarySortOption.TITLE,
                LibrarySortOption.ARTIST,
                LibrarySortOption.ALBUM,
                LibrarySortOption.YEAR,
                LibrarySortOption.DATE_ADDED
            ),
            allOptions
        )
        assertFalse(LibrarySortOption.DATE_ADDED in ratedOptions)
        assertFalse(LibrarySortOption.YEAR in ratedOptions)
        assertFalse(LibrarySortOption.DATE_ADDED in favoriteOptions)
        assertEquals(
            listOf(LibrarySortOption.DATE_ADDED),
            librarySortOptionsFor(LibraryTab.RECENTLY_ADDED)
        )
        assertEquals(
            R.string.library_sort_date_added,
            LibrarySortOption.DATE_ADDED.displayTitleFor(LibraryTab.RECENTLY_ADDED)
        )
    }

    @Test
    fun genresAreAPrimaryListOnlyCategoryWithoutSortControls() {
        assertEquals(
            listOf(
                LibraryTab.SONGS,
                LibraryTab.ALBUMS,
                LibraryTab.ARTISTS,
                LibraryTab.PLAYLISTS,
                LibraryTab.FOLDERS,
                LibraryTab.GENRES
            ),
            primaryLibraryTabs
        )
        assertEquals(LibraryTab.GENRES, LibraryTab.GENRES.primaryBrowseTab())
        assertEquals(null, LibraryTab.GENRES.viewCategory())
        assertTrue(librarySortOptionsFor(LibraryTab.GENRES).isEmpty())
        assertEquals(null, LibraryTab.FOLDERS.viewCategory())
        assertTrue(librarySortOptionsFor(LibraryTab.FOLDERS).isEmpty())
    }

    @Test
    fun sortChangeResetTrackerSkipsInitialAndRestoredStateButDetectsRealChanges() {
        val initial = LibrarySortState(
            LibrarySortOption.TITLE,
            LibrarySortDirection.ASCENDING
        )
        val tracker = SortChangeResetTracker(initial)

        assertFalse(tracker.shouldReset(initial))
        assertTrue(
            tracker.shouldReset(initial.copy(direction = LibrarySortDirection.DESCENDING))
        )
        assertTrue(
            tracker.shouldReset(
                LibrarySortState(
                    LibrarySortOption.ARTIST,
                    LibrarySortDirection.DESCENDING
                )
            )
        )

        val restoredState = LibrarySortState(
            LibrarySortOption.ARTIST,
            LibrarySortDirection.DESCENDING
        )
        assertFalse(SortChangeResetTracker(restoredState).shouldReset(restoredState))
    }

    @Test
    fun changingDirectionDoesNotChangeTheSelectedSortField() {
        val titleAscending = LibrarySortState(
            option = LibrarySortOption.TITLE,
            direction = LibrarySortDirection.ASCENDING
        )

        assertEquals(
            LibrarySortState(
                option = LibrarySortOption.TITLE,
                direction = LibrarySortDirection.DESCENDING
            ),
            titleAscending.toggleDirection()
        )
        assertEquals(
            LibrarySortDirection.ASCENDING,
            titleAscending.select(LibrarySortOption.ARTIST).direction
        )
    }

    @Test
    fun sortStateSavesEnumNamesAndRestoresBothDateAddedDirections() {
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any): Boolean = true
        }
        LibrarySortDirection.entries.forEach { direction ->
            val state = LibrarySortState(LibrarySortOption.DATE_ADDED, direction)
            val saved = requireNotNull(with(LibrarySortStateSaver) { scope.save(state) })

            assertEquals(listOf("DATE_ADDED", direction.name), saved)
            assertEquals(state, LibrarySortStateSaver.restore(saved))
        }
    }

    @Test
    fun sortStateRestoresExistingNamesAndLetsOwnersDefaultForUnknownValues() {
        listOf(
            LibrarySortOption.TITLE,
            LibrarySortOption.ARTIST,
            LibrarySortOption.ALBUM,
            LibrarySortOption.YEAR,
            LibrarySortOption.RATING,
            LibrarySortOption.NAME,
            LibrarySortOption.SONG_COUNT
        ).forEach { option ->
            assertEquals(
                LibrarySortState(option, LibrarySortDirection.DESCENDING),
                LibrarySortStateSaver.restore(listOf(option.name, "DESCENDING"))
            )
        }
        assertNull(LibrarySortStateSaver.restore(listOf("UNSUPPORTED", "ASCENDING")))
        assertNull(LibrarySortStateSaver.restore(listOf("DATE_ADDED", "UNSUPPORTED")))
        assertNull(LibrarySortStateSaver.restore(listOf("DATE_ADDED")))
    }

    @Test
    fun playlistViewOptionsKeepAdaptiveSeparateFromExplicitTwoColumns() {
        assertEquals(
            listOf(
                LibraryViewOption.LIST, LibraryViewOption.COMPACT_LIST, LibraryViewOption.ADAPTIVE_GRID,
                LibraryViewOption.GRID_2, LibraryViewOption.GRID_3, LibraryViewOption.GRID_4
            ),
            libraryViewOptions(playlists = true)
        )
        assertEquals(2, LibraryViewOption.GRID_2.gridColumnCount)
        assertNull(LibraryViewOption.ADAPTIVE_GRID.gridColumnCount)
        assertEquals(LibraryViewOption.ADAPTIVE_GRID, LibraryViewOption.playlistFromStorage(null, LibraryViewMode.GRID))
        assertEquals(LibraryViewOption.GRID_2, LibraryViewOption.playlistFromStorage("grid_2", LibraryViewMode.GRID))
        assertEquals(LibraryViewOption.ADAPTIVE_GRID, LibraryViewOption.storedPlaylistGridOption("adaptive_grid"))
        assertEquals(LibraryViewOption.GRID_4, LibraryViewOption.storedPlaylistGridOption("grid_4"))
        for (invalid in listOf(null, "grid_5", "compact_list", "unknown")) {
            assertNull(LibraryViewOption.storedPlaylistGridOption(invalid))
        }
    }

    @Test
    fun playlistsHaveTheirOwnPersistedViewCategory() {
        assertEquals(LibraryViewCategory.PLAYLISTS, LibraryTab.PLAYLISTS.viewCategory())
        assertEquals(LibraryViewMode.LIST, LibraryViewMode.fromStorageValue("missing"))
        assertEquals(LibraryViewMode.GRID, LibraryViewMode.fromStorageValue("grid"))
    }
}
