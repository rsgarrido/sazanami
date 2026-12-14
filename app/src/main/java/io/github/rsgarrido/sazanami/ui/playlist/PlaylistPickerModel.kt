package io.github.rsgarrido.sazanami.ui.playlist

import android.icu.text.Collator
import android.icu.text.RuleBasedCollator
import androidx.compose.runtime.mutableStateOf
import io.github.rsgarrido.sazanami.data.Playlist
import io.github.rsgarrido.sazanami.data.PlaylistFolder
import io.github.rsgarrido.sazanami.data.PlaylistPickerSort
import io.github.rsgarrido.sazanami.data.PlaylistType
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.ui.state.LibrarySelectionUiState
import java.text.Normalizer
import java.util.Locale

/** Owned by the ViewModel so captured songs survive rotation without being saved in a Bundle. */
internal class PlaylistPickerRequests {
    val singleSong = mutableStateOf<Song?>(null)
    val bulkSongs = mutableStateOf<List<Song>>(emptyList())
    var bulkLibrarySelection: LibrarySelectionUiState? = null
}

internal data class PlaylistPickerFolder(val folder: PlaylistFolder, val eligibleCount: Int)

internal data class PlaylistPickerDestination(
    val playlist: Playlist,
    val matchedCount: Int,
    val folderName: String?,
    val searchableName: String
)

internal class PlaylistPickerCatalog(
    playlists: List<Playlist>,
    playlistFolders: List<PlaylistFolder>,
    selectedKeys: Set<String>,
    private val locale: Locale,
    compareNames: Comparator<String>
) {
    val selectedCount: Int = selectedKeys.size
    private val foldersById = playlistFolders.associateBy(PlaylistFolder::folderId)
    private val destinations = playlists.asSequence()
        .filter { it.type == PlaylistType.MANUAL }
        .map { playlist ->
            val members = playlist.songMembershipKeys
            val matched = if (selectedKeys.size <= members.size) {
                selectedKeys.count { it in members }
            } else {
                members.count { it in selectedKeys }
            }
            PlaylistPickerDestination(
                playlist, matched, playlist.folderId?.let(foldersById::get)?.name,
                normalizePlaylistPickerQuery(playlist.name, locale)
            )
        }.toList()
    val eligiblePlaylistIds: Set<Long> = destinations.asSequence()
        .filter { selectedCount > 0 && it.matchedCount < selectedCount }
        .mapTo(hashSetOf()) { it.playlist.playlistId }
    val folders: List<PlaylistPickerFolder> = run {
        val counts = destinations.groupingBy { it.playlist.folderId }.eachCount()
        playlistFolders.sortedWith { left, right ->
            compareNames.compare(left.name, right.name).takeIf { it != 0 }
                ?: left.folderId.compareTo(right.folderId)
        }.map { PlaylistPickerFolder(it, counts[it.folderId] ?: 0) }
    }
    private val sortedDestinations = PlaylistPickerSort.entries.associateWith { sort ->
        destinations.sortedWith { left, right ->
            val first = left.playlist
            val second = right.playlist
            val comparison = when (sort) {
                PlaylistPickerSort.RECENTLY_MODIFIED -> second.modifiedAt.compareTo(first.modifiedAt)
                PlaylistPickerSort.NAME_ASCENDING -> compareNames.compare(first.name, second.name)
                PlaylistPickerSort.NAME_DESCENDING -> compareNames.compare(second.name, first.name)
            }
            comparison.takeIf { it != 0 } ?: first.playlistId.compareTo(second.playlistId)
        }
    }

    fun visibleDestinations(folderId: Long?, query: String, sort: PlaylistPickerSort): List<PlaylistPickerDestination> {
        val ordered = sortedDestinations.getValue(sort)
        val normalized = normalizePlaylistPickerQuery(query, locale)
        return if (query.isBlank()) {
            ordered.filter { it.playlist.folderId == folderId }
        } else {
            ordered.filter { normalized.isNotEmpty() && it.searchableName.contains(normalized) }
        }
    }
}

internal fun playlistPickerNameComparator(locale: Locale): Comparator<String> {
    val collator = Collator.getInstance(locale).apply {
        strength = Collator.SECONDARY
        decomposition = Collator.CANONICAL_DECOMPOSITION
        if (this is RuleBasedCollator) {
            setCaseLevel(false)
            setNumericCollation(true)
        }
    }
    return Comparator { left, right -> collator.compare(left.trim(), right.trim()) }
}

private val playlistPickerCombiningMarks = Regex("\\p{M}+")

internal fun normalizePlaylistPickerQuery(text: String, locale: Locale): String =
    Normalizer.normalize(text.trim().lowercase(locale), Normalizer.Form.NFKD)
        .replace(playlistPickerCombiningMarks, "")
