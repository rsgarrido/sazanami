package io.github.rsgarrido.sazanami.online.metadataworkflow

import io.github.rsgarrido.sazanami.data.ResolvedLibraryAlbum
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposal
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchAcknowledgement
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchApplier
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchConfirmation
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchProblem
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchReview
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchReviewOutcome
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchSelector
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchState
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanController
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanState
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanFileStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanOpening
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineTrackAssignment
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataFinding
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataSearchController
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Keeps the search for the songs of an album, or for selected ones, in step with what is selected in
 * its plans, with the search for one of the songs alone, and with the batch that writes what the user
 * confirms. It adds no request, authorization or write path of its own: every action is checked again by
 * whichever of them carries it out.
 *
 * What is found and selected can be changed until the user asks for the review, and again once they
 * declined it or their batch has ended. The batch itself belongs to the process: closing the search
 * neither stops it nor loses what became of it.
 */
internal class OnlineMetadataBatchWorkflow(
    private val discovery: OnlineMetadataPlanController,
    private val selector: OnlineMetadataBatchSelector,
    /** For one song at a time. Nothing is ever written from it: what is found goes into a plan. */
    private val single: OnlineMetadataSearchController,
    private val applier: OnlineMetadataBatchApplier,
    private val scope: CoroutineScope
) {
    private val lock = Any()
    private val _state = MutableStateFlow<OnlineMetadataBatchWorkflowState?>(null)

    /** Null while no search is open. */
    val state: StateFlow<OnlineMetadataBatchWorkflowState?> = _state.asStateFlow()

    // Guarded by [lock].
    /** The library's songs the search was opened for, by key; null while there is none. */
    private var opened: Map<String, Song>? = null
    private var decision: OnlineMetadataBatchDecision = OnlineMetadataBatchDecision.None
    private var lookedUp: Song? = null
    private var handover = OnlineMetadataHandover.NONE
    private var adopting: Job? = null

    /** The batch last confirmed here, with the keys of its files in its order. */
    private var confirmed: Pair<String, List<String>>? = null
    private var written: Set<String> = emptySet()
    private var batched: Set<String> = emptySet()

    init {
        scope.launch { applier.state.collect { followBatch(it) } }
        scope.launch { discovery.state.collect { sync() } }
        scope.launch { selector.state.collect { sync() } }
        scope.launch { single.state.collect { sync() } }
    }

    // --- Session ---------------------------------------------------------------------------------

    /** Starts over for all songs of [album], ending whatever was open. Reads their files and sends nothing. */
    fun openAlbum(album: ResolvedLibraryAlbum): OnlinePlanOpening = open(album.songs) { discovery.openAlbum(album) }

    /** Likewise for exactly [selection], kept apart by the library's [albums]. */
    fun openSongs(selection: List<Song>, albums: List<ResolvedLibraryAlbum>): OnlinePlanOpening =
        open(selection) { discovery.openSongs(selection, albums) }

    private fun open(songs: List<Song>, start: () -> OnlinePlanOpening): OnlinePlanOpening {
        close()
        val opening = start()
        if (opening == OnlinePlanOpening.OPENED) {
            synchronized(lock) {
                opened = songs.associateBy { it.membershipKey() }
                confirmed = null
                written = emptySet()
                batched = emptySet()
            }
        }
        sync()
        return opening
    }

    /** Ends the search with everything found, selected and reviewed in it. A confirmed batch is not part of it. */
    fun close() {
        val pending = synchronized(lock) {
            opened = null
            endLookupLocked()
            (decision as? OnlineMetadataBatchDecision.Confirming)?.review.also { decision = OnlineMetadataBatchDecision.None }
        }
        pending?.let(applier::dismiss)
        single.close()
        discovery.close()
        sync()
    }

    /** See [OnlineMetadataPlanController.onLibraryChanged]. A batch's own writes concern only the files it wrote. */
    fun onLibraryChanged(songs: List<Song>) = discovery.onLibraryChanged(songs)

    // --- One group of songs ------------------------------------------------------------------------

    fun search(group: Long, title: String, artist: String?) = whileEditing {
        if (groupOf(group)?.releases !is OnlineMetadataStep.Running) discovery.search(group, title, artist)
    }

    fun loadMoreReleases(group: Long) = whileEditing { discovery.loadMoreReleases(group) }

    fun cancelSearch(group: Long) = whileEditing { discovery.cancelSearch(group) }

    fun selectRelease(group: Long, release: MusicBrainzId) = whileEditing { discovery.selectRelease(group, release) }

    fun cancelTracks(group: Long) = whileEditing { discovery.cancelTracks(group) }

    /** Also gives up the matches and everything selected in the group. */
    fun clearRelease(group: Long) = whileEditing { discovery.clearRelease(group) }

    fun confirmSuggestions(group: Long) = whileEditing { discovery.confirmSuggestions(group) }

    fun assign(group: Long, file: String, track: MusicBrainzId) = whileEditing { discovery.assign(group, file, track) }

    /**
     * Gives [track] to [file] although [occupant] has it, as the user explicitly decided for these two.
     * The other song is left without a place. Nothing changes unless it is still the one that has it.
     */
    fun assignInPlaceOf(group: Long, occupant: String, file: String, track: MusicBrainzId) = whileEditing {
        val matching = (groupOf(group)?.matching as? OnlineMetadataStep.Done)?.value ?: return@whileEditing
        val holds = matching.files.any { it.target.referenceKey == occupant && it.mapping?.track == track }
        if (!holds || occupant == file || matching.files.none { it.target.referenceKey == file }) return@whileEditing
        if (discovery.unassign(group, occupant)) discovery.assign(group, file, track)
    }

    fun unassign(group: Long, file: String) = whileEditing { discovery.unassign(group, file) }

    fun preparePlan(group: Long) = whileEditing { discovery.preparePlan(group) }

    /** Returns to the matches; everything selected in the group is given up. */
    fun discardPlan(group: Long) = whileEditing { discovery.discardPlan(group) }

    private fun groupOf(id: Long) = discovery.state.value.groups.firstOrNull { it.id == id }

    // --- Selecting -----------------------------------------------------------------------------------

    fun setIncluded(files: Set<String>, included: Boolean) = whileEditing { selector.setIncluded(files, included) }

    fun setSelected(file: String, proposal: OnlineMetadataProposal, selected: Boolean) =
        whileEditing { selector.setSelected(file, proposal, selected) }

    fun selectFields(files: Set<String>, shortcut: OnlineMetadataSelectionShortcut) = whileEditing { selector.selectFields(files, shortcut) }

    // --- One song by itself ----------------------------------------------------------------------------

    /** Opens a search for the song of [file] alone. Sends nothing, and leaves the plans as they are. */
    fun lookUp(file: String) = whileEditing {
        val song = synchronized(lock) { opened?.get(file) }?.takeIf { discovery.state.value.isReady(file) } ?: return@whileEditing
        synchronized(lock) {
            endLookupLocked()
            lookedUp = song
        }
        if (!single.open(song)) synchronized(lock) { endLookupLocked() }
    }

    /** Returns to the songs without using anything found. */
    fun closeLookup() {
        synchronized(lock) { endLookupLocked() }
        single.close()
        sync()
    }

    fun searchSong(title: String, artist: String, album: String?) = whileLookingUp {
        if (single.state.value.recordings !is OnlineMetadataStep.Running) single.search(title, artist, album)
    }

    fun loadMoreRecordings() = whileLookingUp { loadMoreRecordings() }

    fun cancelSongSearch() = whileLookingUp { cancelSearch() }

    fun selectRecording(recording: MusicBrainzId) = whileLookingUp { chooseRecording(recording) }

    fun clearRecording() = whileLookingUp { clearRecording() }

    fun loadMoreReleasesOfRecording() = whileLookingUp { loadMoreReleases() }

    fun cancelReleasesOfRecording() = whileLookingUp { cancelReleases() }

    fun selectReleaseOfRecording(release: MusicBrainzId) = whileLookingUp { chooseRelease(release) }

    fun clearReleaseOfRecording() = whileLookingUp { clearRelease() }

    fun cancelTracksOfRecording() = whileLookingUp { cancelTracks() }

    fun selectTrack(track: MusicBrainzId) = whileLookingUp { selectTrack(track) }

    fun clearTrack() = whileLookingUp { clearTrack() }

    /**
     * Uses the chosen track as the song's place in the plan, where its values are then selected like
     * those of the other songs. Nothing is selected or written for that.
     */
    fun useFinding() {
        val found = single.finding() ?: return
        whileLookingUp { startHandover(found) }
    }

    private fun startHandover(found: OnlineMetadataFinding): Unit = synchronized(lock) {
        val file = found.target.referenceKey
        if (lookedUp?.membershipKey() != file) return
        handover = OnlineMetadataHandover.RUNNING
        adopting = scope.launch { finishHandover(file, discovery.adopt(found)) }
    }

    private fun finishHandover(file: String, assignment: OnlineTrackAssignment) {
        val isAwaited = synchronized(lock) {
            if (handover != OnlineMetadataHandover.RUNNING || lookedUp?.membershipKey() != file) return@synchronized false
            adopting = null
            handover = when (assignment) {
                OnlineTrackAssignment.ASSIGNED -> OnlineMetadataHandover.NONE
                OnlineTrackAssignment.PLACE_TAKEN -> OnlineMetadataHandover.PLACE_TAKEN
                OnlineTrackAssignment.NOT_AVAILABLE -> OnlineMetadataHandover.NOT_AVAILABLE
            }
            if (assignment == OnlineTrackAssignment.ASSIGNED) lookedUp = null
            assignment == OnlineTrackAssignment.ASSIGNED
        }
        if (isAwaited) {
            single.close()
            // Its one place is chosen, so there is nothing left to decide before it is compared.
            discovery.state.value.groups
                .firstOrNull { group -> group.isLookedUpAlone && group.plan is OnlineMetadataPlanStatus.None && group.files.any { it.key == file } }
                ?.let { discovery.preparePlan(it.id) }
        }
        sync()
    }

    private fun endLookupLocked() {
        adopting?.cancel()
        adopting = null
        lookedUp = null
        handover = OnlineMetadataHandover.NONE
    }

    private inline fun whileLookingUp(action: OnlineMetadataSearchController.() -> Unit) = whileEditing {
        val isOpen = synchronized(lock) {
            (lookedUp != null && handover != OnlineMetadataHandover.RUNNING).also { if (it) handover = OnlineMetadataHandover.NONE }
        }
        if (isOpen) single.action()
    }

    // --- Review and confirmation -------------------------------------------------------------------------

    /** Fixes everything that is selected, then asks for the decision. */
    fun review() {
        sync()
        val reviewing = synchronized(lock) {
            val current = _state.value?.takeIf { it.canReview } ?: return
            OnlineMetadataBatchDecision.Reviewing(current.selection).also { decision = it }
        }
        sync()
        scope.launch {
            val outcome = applier.review(selector)
            val isAwaited = synchronized(lock) {
                if (decision !== reviewing) return@synchronized false
                decision = when (outcome) {
                    is OnlineMetadataBatchReviewOutcome.Ready -> OnlineMetadataBatchDecision.Confirming(outcome.review)
                    is OnlineMetadataBatchReviewOutcome.NotReviewed -> OnlineMetadataBatchDecision.NotReviewed(outcome.problem, outcome.files)
                }
                true
            }
            if (isAwaited) sync() else (outcome as? OnlineMetadataBatchReviewOutcome.Ready)?.let { applier.dismiss(it.review) }
        }
    }

    /** Records that the user [accepted], or no longer accepts, [acknowledgement] for [review]. */
    fun acknowledge(review: OnlineMetadataBatchReview, acknowledgement: OnlineMetadataBatchAcknowledgement, accepted: Boolean) {
        synchronized(lock) {
            val confirming = confirmingLocked(review) ?: return
            decision = OnlineMetadataBatchDecision.Confirming(
                review, if (accepted) confirming.accepted + acknowledgement else confirming.accepted - acknowledgement
            )
        }
        sync()
    }

    /** Declines [review]. What is selected stays so. */
    fun dismiss(review: OnlineMetadataBatchReview) {
        synchronized(lock) {
            confirmingLocked(review) ?: return
            decision = OnlineMetadataBatchDecision.None
        }
        applier.dismiss(review)
        sync()
    }

    /** The one decision to write exactly [review]. Ignored unless all it requires is accepted, and the second time. */
    fun confirm(review: OnlineMetadataBatchReview) {
        val confirming = synchronized(lock) { confirmingLocked(review) }?.takeIf { it.canConfirm } ?: return
        val confirmation = applier.confirm(review, confirming.accepted)
        synchronized(lock) {
            confirmingLocked(review) ?: return@synchronized
            decision = when (confirmation) {
                is OnlineMetadataBatchConfirmation.Accepted -> {
                    confirmed = confirmation.id to review.items.map { it.key }
                    batched = review.items.mapTo(HashSet()) { it.key }
                    OnlineMetadataBatchDecision.None
                }
                is OnlineMetadataBatchConfirmation.AcknowledgementRequired -> confirming
                is OnlineMetadataBatchConfirmation.Refused ->
                    // Another batch is in the way, which says nothing against this review.
                    if (confirmation.problem == OnlineMetadataBatchProblem.IN_PROGRESS) {
                        OnlineMetadataBatchDecision.Confirming(review, confirming.accepted, confirmation.problem)
                    } else {
                        OnlineMetadataBatchDecision.NotReviewed(confirmation.problem)
                    }
            }
        }
        // It may have ended by now, before it was known here.
        followBatch(applier.state.value)
        sync()
    }

    /** Notes which files a batch confirmed here has written: they are done, and not files that changed unexpectedly. */
    private fun followBatch(batch: OnlineMetadataBatchState) {
        val report = (batch as? OnlineMetadataBatchState.Ended)?.report ?: return
        val done = synchronized(lock) {
            val (id, files) = confirmed ?: return
            if (id != report.id) return
            confirmed = null
            files.filterIndexedTo(HashSet()) { index, _ -> report.files[index].outcome == OnlineMetadataBatchOutcome.WRITTEN }
                .also { written = written + it }
        }
        // Also where the library could not follow yet, which is what else would take them out of the plan.
        selector.setIncluded(done, false)
        sync()
    }

    private fun confirmingLocked(review: OnlineMetadataBatchReview): OnlineMetadataBatchDecision.Confirming? =
        (decision as? OnlineMetadataBatchDecision.Confirming)?.takeIf { it.review === review }

    // --- State -------------------------------------------------------------------------------------------

    private inline fun whileEditing(action: () -> Unit) {
        synchronized(lock) {
            if (_state.value?.canEdit != true || applier.state.value.isUnderWay) return
            decision = OnlineMetadataBatchDecision.None
        }
        action()
        sync()
    }

    private fun OnlineMetadataPlanState.isReady(file: String): Boolean =
        groups.any { group -> group.files.any { it.key == file && it.status == OnlinePlanFileStatus.READY } }

    /** Brings what is shown in line with the searches and the selection. */
    private fun sync(): Unit = synchronized(lock) {
        val songs = opened
        if (songs == null) {
            _state.value = null
            return@synchronized
        }
        val found = discovery.state.value
        // The file is no longer the one that is looked up.
        if (lookedUp?.let { found.isReady(it.membershipKey()) } == false) {
            endLookupLocked()
            single.close()
        }
        val selection = selector.current()
        decision = when (val current = decision) {
            is OnlineMetadataBatchDecision.Reviewing -> if (current.selection === selection) current else OnlineMetadataBatchDecision.None
            // A choice, a match or a planned file changed, or the results were withdrawn.
            is OnlineMetadataBatchDecision.Confirming ->
                if (current.review.selection === selection) current
                else OnlineMetadataBatchDecision.NotReviewed(OnlineMetadataBatchProblem.STALE_REVIEW)
            else -> current
        }
        val lookup = lookedUp?.let { OnlineMetadataSongLookup(it, single.state.value, handover) }
        _state.value = OnlineMetadataBatchWorkflowState(found, selection, songs, written, batched, lookup, decision)
    }
}
