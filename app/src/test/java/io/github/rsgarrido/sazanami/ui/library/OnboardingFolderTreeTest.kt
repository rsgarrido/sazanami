package io.github.rsgarrido.sazanami.ui.library

import io.github.rsgarrido.sazanami.data.FolderSelection
import io.github.rsgarrido.sazanami.data.FolderSelectionMode
import io.github.rsgarrido.sazanami.data.FolderSelectionState
import io.github.rsgarrido.sazanami.data.LibraryFolder
import io.github.rsgarrido.sazanami.data.defaultInitialLibraryFolderSelection
import io.github.rsgarrido.sazanami.data.initialLibraryFolderSelectionWithRestoredHints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class OnboardingFolderTreeTest {
    @Test
    fun ordersSiblingsByRecursiveCountThenCaseInsensitiveNameThenPath() {
        val downloads = folder("/storage/emulated/0/Download", 20)
        val music = folder("/storage/emulated/0/Music", 0, total = 22)
        val zither = folder("${music.path}/Zither", 12, parent = music.path)
        val blues = folder("${music.path}/Blues", 10, parent = music.path)
        val internalJazz = folder("/storage/emulated/0/Jazz", 2)
        val sdJazz = folder("/storage/ABCD/jazz", 2)
        val rock = folder("/storage/ABCD/Rock", 2)
        val discovery = listOf(rock, internalJazz, blues, downloads, music, sdJazz, zither)

        for (snapshot in listOf(discovery, discovery.reversed())) {
            val tree = OnboardingFolderTree(snapshot)

            assertEquals(
                listOf(music, downloads, sdJazz, internalJazz, rock),
                tree.visibleFolders(emptySet())
            )
            assertEquals(
                listOf(music, zither, blues, downloads, sdJazz, internalJazz, rock),
                tree.visibleFolders(setOf(music.path))
            )
        }
    }

    @Test
    fun displayOrderingDoesNotDetermineMusicDefaultOrRestoredPreselection() {
        val music = folder("/storage/emulated/0/Music", 1)
        val sdMusic = folder("/storage/ABCD/music", 2)
        val other = folder("/storage/emulated/0/Archive", 100)
        val discovery = listOf(music, sdMusic, other)
        val ordered = OnboardingFolderTree(discovery).visibleFolders(emptySet())

        assertEquals(other, ordered.first())
        assertEquals(setOf(music.path, sdMusic.path), defaultInitialLibraryFolderSelection(ordered).customFolders)
        val restored = FolderSelection(FolderSelectionMode.CUSTOM, setOf(other.path))
        assertEquals(restored, initialLibraryFolderSelectionWithRestoredHints(ordered, restored))
    }

    @Test
    fun summaryCountsOnlyDirectSongsAdmittedByTheMostSpecificRule() {
        val music = folder("/Music", 2, total = 38)
        val album = folder("/Music/Album", 3, parent = music.path)
        val live = folder("/Music/Live", 8, total = 33, parent = music.path)
        val excluded = folder("/Music/Live/Concerts", 20, parent = live.path)
        val restored = folder("/Music/Live/Demos", 5, parent = live.path)
        val similarPrefix = folder("/Musical", 50)
        val discovery = listOf(music, album, live, excluded, restored, similarPrefix)
        val selection = FolderSelection(
            mode = FolderSelectionMode.CUSTOM,
            customFolders = setOf("/music", album.path, restored.path),
            excludedFolders = setOf(live.path)
        )
        val tree = OnboardingFolderTree(discovery)
        val result = tree.evaluate(selection)

        assertEquals(10, result.selectedSongCount)
        assertEquals(FolderSelectionState.PARTIAL, result.statesByPath[music.path])
        assertEquals(FolderSelectionState.PARTIAL, result.statesByPath[live.path])
        assertEquals(FolderSelectionState.UNSELECTED, result.statesByPath[excluded.path])
        assertEquals(FolderSelectionState.SELECTED, result.statesByPath[restored.path])
        assertEquals(0, tree.evaluate(FolderSelection(FolderSelectionMode.CUSTOM)).selectedSongCount)
        assertEquals(88, tree.evaluate(FolderSelection.All).selectedSongCount)
    }

    @Test
    fun triStateUsesSelectionPathAncestryEvenWhenDisplayHasSeparateRoots() {
        val parent = folder("/Music", 1)
        val child = folder("/music/Concerts", 2)
        val folders = listOf(parent, child)
        val selection = FolderSelection(FolderSelectionMode.CUSTOM, setOf(child.path))
        val result = OnboardingFolderTree(folders).evaluate(selection)

        assertEquals(2, result.selectedSongCount)
        folders.forEach { folder ->
            assertEquals(
                selection.stateFor(folder.path, folders.map(LibraryFolder::path)),
                result.statesByPath[folder.path]
            )
        }
    }

    @Test
    fun duplicateNamesKeepPathKeysAndUseParentOrStorageHints() {
        val artistOne = folder("/storage/emulated/0/Music/Artist One/Disc 1", 3)
        val artistTwo = folder("/storage/emulated/0/Music/Artist Two/Disc 1", 4)
        val internalMusic = folder("/storage/emulated/0/Music", 1)
        val firstCard = folder("/storage/ABCD/Music", 8)
        val secondCard = folder("/storage/EFGH/music", 2)
        val unique = folder("/storage/emulated/0/Other", 1)
        val tree = OnboardingFolderTree(listOf(artistOne, artistTwo, internalMusic, firstCard, secondCard, unique))

        assertEquals("Artist One", tree.locationHints.getValue(artistOne.path).parentLabel)
        assertEquals("Artist Two", tree.locationHints.getValue(artistTwo.path).parentLabel)
        assertEquals(OnboardingFolderStorage.INTERNAL, tree.locationHints.getValue(internalMusic.path).storage)
        assertEquals(OnboardingFolderStorage.REMOVABLE, tree.locationHints.getValue(firstCard.path).storage)
        assertEquals("ABCD", tree.locationHints.getValue(firstCard.path).volumeLabel)
        assertEquals("EFGH", tree.locationHints.getValue(secondCard.path).volumeLabel)
        assertFalse(unique.path in tree.locationHints)

        val result = tree.evaluate(FolderSelection(FolderSelectionMode.CUSTOM, setOf(firstCard.path)))
        assertEquals(8, result.selectedSongCount)
        assertEquals(FolderSelectionState.SELECTED, result.statesByPath[firstCard.path])
        assertEquals(FolderSelectionState.UNSELECTED, result.statesByPath[secondCard.path])
    }

    @Test
    fun duplicateNamesUseLongerParentHintsWhenShorterHintsCollide() {
        val first = folder("/storage/emulated/0/A/Music", 1)
        val second = folder("/storage/emulated/0/B/A/Music", 1)
        val third = folder("/storage/emulated/0/X/B/A/Music", 1)
        val hints = OnboardingFolderTree(listOf(first, second, third)).locationHints

        assertEquals("A", hints.getValue(first.path).parentLabel)
        assertEquals("B / A", hints.getValue(second.path).parentLabel)
        assertEquals("X / B / A", hints.getValue(third.path).parentLabel)
    }

    private fun folder(path: String, direct: Int, total: Int = direct, parent: String? = null) = LibraryFolder(
        path = path,
        name = path.substringAfterLast('/'),
        songCount = total,
        directSongCount = direct,
        parentPath = parent,
        depth = if (parent == null) 0 else 1,
        hasChildren = total > direct
    )
}
