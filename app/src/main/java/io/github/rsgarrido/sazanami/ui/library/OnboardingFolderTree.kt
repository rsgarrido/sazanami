package io.github.rsgarrido.sazanami.ui.library

import io.github.rsgarrido.sazanami.data.FolderSelection
import io.github.rsgarrido.sazanami.data.FolderSelectionState
import io.github.rsgarrido.sazanami.data.LibraryFolder
import io.github.rsgarrido.sazanami.data.normalizeLibraryFolderPath
import java.util.Locale
import java.util.TreeMap

internal enum class OnboardingFolderStorage { INTERNAL, REMOVABLE }

internal data class OnboardingFolderLocationHint(
    val parentLabel: String?,
    val storage: OnboardingFolderStorage?,
    val volumeLabel: String?
)

internal data class OnboardingFolderSelection(
    val selectedSongCount: Int,
    val statesByPath: Map<String, FolderSelectionState>
)

/** Presentation projections computed from a single discovery snapshot. */
internal class OnboardingFolderTree(folders: List<LibraryFolder>) {
    private val uniqueFolders = folders.distinctBy(LibraryFolder::path)
    private val childrenByParent = uniqueFolders.groupBy(LibraryFolder::parentPath)
        .mapValues { (_, siblings) ->
            siblings.sortedWith(
                compareByDescending(LibraryFolder::songCount)
                    .thenBy(String.CASE_INSENSITIVE_ORDER, LibraryFolder::name)
                    .thenBy(LibraryFolder::path)
            )
        }
    private val selectionPaths = buildSelectionPaths(uniqueFolders)
    val locationHints = duplicateFolderLocationHints(uniqueFolders)

    fun visibleFolders(expandedPaths: Set<String>): List<LibraryFolder> = buildList {
        fun appendChildren(parentPath: String?) {
            childrenByParent[parentPath].orEmpty().forEach { folder ->
                add(folder)
                if (folder.path in expandedPaths) appendChildren(folder.path)
            }
        }
        appendChildren(null)
    }

    fun evaluate(selection: FolderSelection): OnboardingFolderSelection {
        val subtreeStates = arrayOfNulls<FolderSelectionState>(selectionPaths.size)
        val statesByPath = HashMap<String, FolderSelectionState>(uniqueFolders.size)
        var selectedSongCount = 0

        // Path prefixes can differ from displayed parents. Use the same descendants as stateFor.
        for (index in selectionPaths.indices.reversed()) {
            val path = selectionPaths[index]
            val included = selection.includes(path.normalizedPath)
            val ownState = if (included) FolderSelectionState.SELECTED else FolderSelectionState.UNSELECTED
            val state = combinedState(subtreeStates[index], ownState)
            for (folder in path.folders) {
                statesByPath[folder.path] = state
                if (included) selectedSongCount += folder.directSongCount
            }
            path.parentIndex?.let { parent ->
                subtreeStates[parent] = combinedState(subtreeStates[parent], state)
            }
        }
        return OnboardingFolderSelection(selectedSongCount, statesByPath)
    }
}

private data class SelectionPath(
    val normalizedPath: String,
    val folders: List<LibraryFolder>,
    val parentIndex: Int?
)

private fun buildSelectionPaths(folders: List<LibraryFolder>): List<SelectionPath> {
    val foldersByPath = TreeMap<String, MutableList<LibraryFolder>>(String.CASE_INSENSITIVE_ORDER)
    folders.forEach { folder ->
        val path = normalizeLibraryFolderPath(folder.path)
        foldersByPath.getOrPut(path) { mutableListOf() }.add(folder)
    }
    val indexByPath = TreeMap<String, Int>(String.CASE_INSENSITIVE_ORDER)
    foldersByPath.keys.forEachIndexed { index, path -> indexByPath[path] = index }

    // In this order path prefixes precede descendants, even across case variants.
    return foldersByPath.map { (path, rows) ->
        var prefix = path.substringBeforeLast('/', "")
        while (prefix.isNotEmpty() && prefix !in indexByPath) {
            prefix = prefix.substringBeforeLast('/', "")
        }
        SelectionPath(path, rows, indexByPath[prefix].takeIf { prefix.isNotEmpty() })
    }
}

private fun combinedState(
    first: FolderSelectionState?,
    second: FolderSelectionState
): FolderSelectionState = if (first == null || first == second) second else FolderSelectionState.PARTIAL

private data class FolderLocation(
    val parents: List<String>,
    val storage: OnboardingFolderStorage? = null,
    val volumeLabel: String? = null
)

private fun duplicateFolderLocationHints(folders: List<LibraryFolder>): Map<String, OnboardingFolderLocationHint> =
    buildMap {
        val nameGroups = folders.groupBy { it.name.lowercase(Locale.ROOT) }
        for (group in nameGroups.values) {
            if (group.size < 2) continue
            val locations = group.associate { folder -> folder.path to folderLocation(folder.path) }
            val suffixCounts = mutableMapOf<List<String>, Int>()
            val sameLocationCounts = mutableMapOf<Pair<List<String>, OnboardingFolderStorage?>, Int>()
            for (location in locations.values) {
                val parents = location.parents.map { it.lowercase(Locale.ROOT) }
                for (length in 1..parents.size) {
                    val suffix = parents.takeLast(length)
                    suffixCounts[suffix] = suffixCounts.getOrDefault(suffix, 0) + 1
                }
                val key = parents to location.storage
                sameLocationCounts[key] = sameLocationCounts.getOrDefault(key, 0) + 1
            }
            for ((path, location) in locations) {
                val parents = location.parents.map { it.lowercase(Locale.ROOT) }
                val uniqueSuffixLength = (1..parents.size).firstOrNull { length ->
                    suffixCounts[parents.takeLast(length)] == 1
                }
                val parentLabel = location.parents
                    .takeLast(uniqueSuffixLength ?: parents.size)
                    .joinToString(" / ")
                    .ifEmpty { null }
                val storage = location.storage.takeIf { uniqueSuffixLength == null }
                val sameLocationCount = sameLocationCounts.getOrDefault(parents to storage, 0)
                put(path, OnboardingFolderLocationHint(
                    parentLabel = parentLabel,
                    storage = storage,
                    volumeLabel = location.volumeLabel.takeIf { storage != null && sameLocationCount > 1 }
                ))
            }
        }
    }

private fun folderLocation(path: String): FolderLocation {
    val normalized = normalizeLibraryFolderPath(path)
    val segments = normalized.split('/').filter(String::isNotEmpty)
    val first = segments.getOrNull(0)?.lowercase(Locale.ROOT)
    val second = segments.getOrNull(1)?.lowercase(Locale.ROOT)
    val third = segments.getOrNull(2)
    val parents = segments.dropLast(1)
    if (!normalized.startsWith('/') || parents.isEmpty()) return FolderLocation(parents)

    return when {
        first == "storage" && (second == "emulated" || second == "self") && third != null ->
            FolderLocation(parents.drop(3), OnboardingFolderStorage.INTERNAL, third)
        first == "data" && second == "media" && third != null ->
            FolderLocation(parents.drop(3), OnboardingFolderStorage.INTERNAL, third)
        first == "sdcard" -> FolderLocation(parents.drop(1), OnboardingFolderStorage.INTERNAL)
        first == "storage" && second != null ->
            FolderLocation(parents.drop(2), OnboardingFolderStorage.REMOVABLE, segments[1])
        first == "mnt" && second == "media_rw" && third != null ->
            FolderLocation(parents.drop(3), OnboardingFolderStorage.REMOVABLE, third)
        else -> FolderLocation(parents)
    }
}
