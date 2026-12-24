package io.github.rsgarrido.sazanami.online.metadatabatch

import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.OnlineAuthorizationTicket
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposal
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanController
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What the user selects in the plans of a planning session, by the rules of a single song: fields one
 * by one or with a shortcut, one of several alternatives only by choosing it, and each song by itself.
 * It belongs to the interface of that session, reads no file, sends nothing and writes nothing.
 *
 * It always follows the plans as they are. What was decided for a file is dropped with the comparison
 * it was decided in, and nothing is ever selected or included for the user.
 */
internal class OnlineMetadataBatchSelector(
    private val discovery: OnlineMetadataPlanController,
    /** The current library; called off the main thread. */
    val library: () -> List<Song>,
    scope: CoroutineScope
) {
    private val lock = Any()
    private val owner: Job? = scope.coroutineContext[Job]
    private val _state = MutableStateFlow(OnlineMetadataBatchSelection(discovery.state.value.origin, null, emptyList(), emptyList()))

    val state: StateFlow<OnlineMetadataBatchSelection> = _state.asStateFlow()

    init {
        scope.launch { discovery.state.collect { current() } }
    }

    // --- Selecting --------------------------------------------------------------------------------------

    /** What is selected in the plans as they are at this moment. */
    fun current(): OnlineMetadataBatchSelection = synchronized(lock) { followLocked() }

    /** Includes the songs of [files] in what is written, or leaves them out. Their selected fields stay. Returns whether anything changed. */
    fun setIncluded(files: Set<String>, included: Boolean): Boolean =
        change(files) { song -> if (song.isIncluded == included) null else song.with(isIncluded = included) }

    /** Selects [proposal], one of [file]'s, in place of any other for its field, or no longer. Returns whether anything changed. */
    fun setSelected(file: String, proposal: OnlineMetadataProposal, selected: Boolean): Boolean = change(setOf(file)) { song ->
        if (song.comparison.isSelected(proposal) == selected) null
        else song.comparison.withSelection(proposal, selected)?.let { song.with(comparison = it) }
    }

    /** Applies [shortcut] to each song of [files] as if it were the only one. Returns whether anything changed. */
    fun selectFields(files: Set<String>, shortcut: OnlineMetadataSelectionShortcut): Boolean =
        change(files) { song -> song.comparison.withShortcut(shortcut)?.let { song.with(comparison = it) } }

    private fun change(files: Set<String>, change: (OnlineMetadataBatchSong) -> OnlineMetadataBatchSong?): Boolean = synchronized(lock) {
        val changed = followLocked().changing(files, change) ?: return false
        _state.value = changed
        true
    }

    private fun followLocked(): OnlineMetadataBatchSelection {
        val session = discovery.state.value
        val plans = session.groups.mapNotNull { (it.plan as? OnlineMetadataPlanStatus.Ready)?.plan }
        val followed = _state.value
        val isSame = followed.sessionId == session.sessionId && followed.plans.size == plans.size &&
            followed.plans.indices.all { followed.plans[it] === plans[it] }
        return if (isSame) followed else followed.following(session.sessionId, plans).also { _state.value = it }
    }

    // --- What still holds -------------------------------------------------------------------------------

    /**
     * The authorization of each group something is written in, while [selection] is exactly what is
     * selected and each of its plans the one shown; null once anything it follows from ended or changed.
     */
    fun authorizationOf(selection: OnlineMetadataBatchSelection): Map<Long, OnlineAuthorizationTicket>? = synchronized(lock) {
        if (followLocked() !== selection) return null
        selection.written.map { it.plan }.distinct().associate { plan ->
            plan.groupId to (discovery.authorizationOf(plan) ?: return null)
        }
    }

    /**
     * Whether the user decided otherwise for [song], or its file, place or release changed, since it
     * was confirmed. What became of other files does not count, such as those the same batch has written
     * by now. Neither does the end of the session: what was confirmed in it was not taken back.
     */
    fun hasChanged(song: OnlineMetadataBatchSong): Boolean {
        val selection = current()
        if (selection.sessionId != song.plan.sessionId) return false
        val now = selection.songs.firstOrNull { it.key == song.key }
        return now == null || !now.isIncluded || now.comparison !== song.comparison
    }

    /** Runs [block] once whoever shows the session has ended for good. */
    fun onEnded(block: () -> Unit): DisposableHandle? = owner?.invokeOnCompletion { block() }
}
