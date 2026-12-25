package io.github.rsgarrido.sazanami.online.metadatabatch

import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataOrigin
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlan
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanEntry

/**
 * One planned file with what the user decided for it. To begin with nothing is selected and the
 * song is not included. Neither follows from the other, and only both together have anything written.
 */
internal class OnlineMetadataBatchSong(
    val plan: OnlineMetadataPlan,
    val entry: OnlineMetadataPlanEntry,
    /** The one [entry] was planned with, with what is selected in it. */
    val comparison: OnlineMetadataComparison,
    val isIncluded: Boolean
) {
    /** Identifies the file within the session, as in the plan. */
    val key: String get() = entry.target.referenceKey

    val isWritten: Boolean get() = isIncluded && comparison.selected.isNotEmpty()

    /** Something can be selected that no shortcut selects, such as one of several dates. */
    val leavesChoicesToTheUser: Boolean get() = comparison.leavesChoicesToTheUser

    fun with(comparison: OnlineMetadataComparison = this.comparison, isIncluded: Boolean = this.isIncluded) =
        OnlineMetadataBatchSong(plan, entry, comparison, isIncluded)

    /** Never includes a path or a value. */
    override fun toString(): String = "OnlineMetadataBatchSong($comparison, included=$isIncluded)"
}

/**
 * Everything selected in the plans of one session at one moment. Immutable: selecting anything else
 * makes another one, and so does a plan that is made anew or loses a file.
 */
internal class OnlineMetadataBatchSelection(
    val origin: OnlineMetadataOrigin,
    /** Null while no session is open. */
    val sessionId: Long?,
    /** One for each group of files that has one by now. */
    val plans: List<OnlineMetadataPlan>,
    /** Every file with something to compare, in the order of the plans. */
    val songs: List<OnlineMetadataBatchSong>
) {
    /** The files something would be written to. */
    val written: List<OnlineMetadataBatchSong> = songs.filter { it.isWritten }

    /**
     * What stays of this for [plans]: the decisions on files that are planned with the same comparison
     * still. One that was compared anew, with another place or another read of it, is undecided again.
     */
    fun following(sessionId: Long?, plans: List<OnlineMetadataPlan>): OnlineMetadataBatchSelection {
        val decided = songs.associateBy { it.key }
        return OnlineMetadataBatchSelection(
            origin, sessionId, plans,
            plans.flatMap { plan ->
                plan.entries.mapNotNull { entry ->
                    val compared = entry.comparison ?: return@mapNotNull null
                    val before = decided[entry.target.referenceKey]?.takeIf { it.entry.comparison === compared }
                    OnlineMetadataBatchSong(plan, entry, before?.comparison ?: compared, before?.isIncluded ?: false)
                }
            }
        )
    }

    /** This with [change] made to each of [files], which returns null where nothing changes; null if that is everywhere. */
    fun changing(files: Set<String>, change: (OnlineMetadataBatchSong) -> OnlineMetadataBatchSong?): OnlineMetadataBatchSelection? {
        var isChanged = false
        val changed = songs.map { song ->
            val after = if (song.key in files) change(song) else null
            if (after != null) isChanged = true
            after ?: song
        }
        return if (isChanged) OnlineMetadataBatchSelection(origin, sessionId, plans, changed) else null
    }

    override fun toString(): String = "OnlineMetadataBatchSelection(${songs.size} songs, ${written.size} written)"
}
