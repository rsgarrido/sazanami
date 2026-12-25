package io.github.rsgarrido.sazanami.online.metadatabatch

import io.github.rsgarrido.sazanami.BuildConfig
import io.github.rsgarrido.sazanami.controller.MetadataEdits
import io.github.rsgarrido.sazanami.data.BatchInterruptionStore
import io.github.rsgarrido.sazanami.data.BatchMetadataOperationController
import io.github.rsgarrido.sazanami.data.BatchMetadataSlot
import io.github.rsgarrido.sazanami.data.BatchPostWriteStageResult
import io.github.rsgarrido.sazanami.data.BatchPostWriteStageStatus
import io.github.rsgarrido.sazanami.data.BatchTargetResolution
import io.github.rsgarrido.sazanami.data.MetadataWriteClock
import io.github.rsgarrido.sazanami.data.MetadataWritePhase
import io.github.rsgarrido.sazanami.data.MetadataWriteTimings
import io.github.rsgarrido.sazanami.data.ReviewedTextFiles
import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.data.SettledWritePublisher
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.batchPermissionGroups
import io.github.rsgarrido.sazanami.data.logMetadataWriteTimings
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperation
import io.github.rsgarrido.sazanami.online.OnlineOperationManager
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineTemporaryDataHolder
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFeatureAvailability
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataFileWrite
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataFileWrites
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Writes what the user selected in the plans of a session into its music files: one batch at a time,
 * one file after the other, and only what was confirmed. The metadata editor's batches count as well:
 * whichever has the process' [slot] first goes on, and the other is not begun.
 *
 * 1. [review] fixes everything that is selected, for the user to read and confirm as a whole.
 * 2. [confirm] takes that review, once, with everything it requires accepted. Where the system has to
 *    be asked for access, that is for exactly the confirmed files that need it, in as many requests as
 *    its limit takes. Answers on their own start nothing. A file the user declines is left out, and
 *    nothing starts if anything that was confirmed changed by then.
 * 3. Each file is written by [OnlineMetadataFileWrites], as for a single song, under one metadata
 *    operation, so that a revocation ends the batch. What was confirmed for a file is asked about
 *    before it is begun, while it is prepared and at its commit boundary.
 * 4. Once the last file is settled, however the batch ended, the library follows all written and
 *    restored files at once: one scan, one refresh.
 *
 * A file that is refused is left as it is, and the others go on. The batch itself ends when it is
 * stopped, when the authorization ends, and when a file could be neither written nor restored.
 *
 * It belongs to the process: a batch that began goes on, and is published, without the interface it
 * was confirmed in, and its results stay until they are dismissed. One that was not begun is given up
 * with that interface. If the process ends, nothing is begun again: a write in progress is for its
 * journal, and [interruptions] keeps the mark that makes the next start tell of the batch.
 */
internal class OnlineMetadataBatchApplier(
    private val manager: OnlineOperationManager,
    availability: OnlineMetadataFeatureAvailability,
    files: ReviewedTextFiles,
    private val publisher: SettledWritePublisher,
    private val interruptions: BatchInterruptionStore,
    /** Whether the system has to be asked for access to a song's file; called off the main thread. */
    private val needsAccess: (Song) -> Boolean,
    /** Shared with the metadata editor. Held from the confirmation until the library followed, and to retry that. */
    private val slot: BatchMetadataSlot,
    /** Of the process, and the one [publisher] is confined to. */
    private val scope: CoroutineScope,
    /** Made-up values may become part of music files in debug builds only. */
    allowsSynthetic: Boolean = BuildConfig.DEBUG,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** How many files the system is asked about at once. */
    private val accessGroupSize: Int = BatchMetadataOperationController.DEFAULT_PERMISSION_BATCH_SIZE,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** Receives how long a batch took, once it was published. */
    private val onTimed: (MetadataWriteTimings) -> Unit = {}
) {
    private val writes = OnlineMetadataFileWrites(availability, files, allowsSynthetic)
    private val lock = Any()
    private val _state = MutableStateFlow<OnlineMetadataBatchState>(OnlineMetadataBatchState.Idle)

    val state: StateFlow<OnlineMetadataBatchState> = _state.asStateFlow()

    // Guarded by [lock].
    private var requests = 0L
    private var pending: OnlineMetadataBatchReview? = null

    /** Has the [slot], for as long as it is set. */
    private var active: Batch? = null

    /** The interface whose end is waited for. */
    private var watched: OnlineMetadataBatchSelector? = null
    private var watch: DisposableHandle? = null

    /** One confirmed review, until what became of all its files is known. Guarded by [lock], but for what never changes. */
    private class Batch(val id: String, val review: OnlineMetadataBatchReview, val accessGroups: List<List<Song>>) {
        val clock = MetadataWriteClock()

        /** By the review's order, the library's track and what became of it, once that is known. */
        val songs: Array<Song> = Array(review.items.size) { review.items[it].song }
        val outcomes = arrayOfNulls<OnlineMetadataBatchOutcome>(review.items.size)

        /** The group of [accessGroups] that is asked for, and whether the request for it was handed out. */
        var accessGroup = 0
        var wasRequested = false

        var isWriting = false
        var operation: OnlineOperation<Unit>? = null
        var current: Song? = null
        var phase = MetadataWritePhase.PREPARING
        var attempted = 0
        var needsRecovery = false
        var publication = OnlineMetadataBatchPublication.NOT_REQUIRED

        @Volatile var stopRequested = false

        /** Why no other file is begun. */
        @Volatile var stop: OnlineMetadataBatchStop? = null

        val settled: List<Song>
            get() = songs.filterIndexed { index, _ ->
                outcomes[index] == OnlineMetadataBatchOutcome.WRITTEN || outcomes[index] == OnlineMetadataBatchOutcome.RESTORED
            }

        fun progress() = OnlineMetadataBatchProgress(
            total = outcomes.size,
            outcomes = outcomes.filterNotNull().groupingBy { it }.eachCount(),
            current = current,
            phase = phase,
            isStopping = stopRequested
        )

        fun report() = OnlineMetadataBatchReport(
            id = id,
            files = songs.mapIndexed { index, song ->
                OnlineMetadataBatchFile(song, outcomes[index] ?: OnlineMetadataBatchOutcome.NOT_PROCESSED)
            },
            stop = if (outcomes.none { it == null || it == OnlineMetadataBatchOutcome.NOT_PROCESSED }) null
            else stop ?: OnlineMetadataBatchStop.FAILED,
            publication = publication,
            timings = clock.timings(files = attempted, settled = settled.size)
        )
    }

    init {
        // For as long as the process: there is one of these, and it has no owner to end with.
        manager.registerTemporaryDataHolder(object : OnlineTemporaryDataHolder {
            override fun hasTemporaryData(): Boolean = synchronized(lock) { pending != null || active != null }

            override fun clearTemporaryData(): Unit = synchronized(lock) {
                requests++
                pending = null
                stop()
            }

            // The manager itself ends a running operation whose authorization ended.
            override fun pruneTemporaryData(): Unit = synchronized(lock) {
                if (pending?.let { isAuthorized(it) } == false) pending = null
                active?.let { if (!it.isWriting && !isAuthorized(it.review)) endUnbegunLocked(it, OnlineMetadataBatchStop.NOT_AUTHORIZED) }
            }
        })
    }

    // --- Review -----------------------------------------------------------------------------------------

    /**
     * Prepares writing everything that is selected in [selector] at this moment. Supersedes any earlier
     * review, and a confirmed one that still waits for access. Writes nothing. A song whose file or
     * track changed is told of, never left out.
     */
    suspend fun review(selector: OnlineMetadataBatchSelector): OnlineMetadataBatchReviewOutcome {
        val request = synchronized(lock) {
            active?.let { batch ->
                if (batch.isWriting) return notReviewed(OnlineMetadataBatchProblem.IN_PROGRESS)
                endUnbegunLocked(batch, OnlineMetadataBatchStop.STALE_REVIEW)
            }
            pending = null
            ++requests
        }
        val selection = selector.current()
        if (!writes.isAllowed(selection.origin)) return notReviewed(OnlineMetadataBatchProblem.SOURCE_NOT_AVAILABLE)
        if (manager.authorize(OnlineFeature.METADATA) == null) return notReviewed(OnlineMetadataBatchProblem.NOT_AUTHORIZED)
        if (selection.written.isEmpty()) return notReviewed(OnlineMetadataBatchProblem.NOTHING_SELECTED)
        val tickets = selector.authorizationOf(selection) ?: return notReviewed(OnlineMetadataBatchProblem.STALE_REVIEW)
        val items = withContext(ioDispatcher) {
            val library = tracksOf(selection.written, selector.library)
            selection.written.map { song ->
                (writes.currentTrack(song.comparison.target, library()) as? BatchTargetResolution.Resolved)
                    ?.let { OnlineMetadataBatchItem(song, it.song, needsAccess(it.song)) }
            }
        }
        val lost = selection.written.filterIndexed { index, _ -> items[index] == null }.mapTo(LinkedHashSet()) { it.key }
        if (lost.isNotEmpty()) return OnlineMetadataBatchReviewOutcome.NotReviewed(OnlineMetadataBatchProblem.TRACKS_CHANGED, lost)
        val prepared = OnlineMetadataBatchReview(selection, items.filterNotNull(), tickets, selector)
        return synchronized(lock) {
            // A later review came first, or what was held was cleared.
            if (request != requests) return@synchronized notReviewed(OnlineMetadataBatchProblem.STALE_REVIEW)
            problemOf(prepared)?.let { return@synchronized notReviewed(it) }
            pending = prepared
            watchLocked(selector)
            OnlineMetadataBatchReviewOutcome.Ready(prepared)
        }
    }

    /** Whether [review] could still be confirmed, as far as is known without looking at the files. */
    fun isCurrent(review: OnlineMetadataBatchReview): Boolean =
        synchronized(lock) { pending === review && problemOf(review) == null }

    /** Declines [review]. What is selected stays so. */
    fun dismiss(review: OnlineMetadataBatchReview): Unit = synchronized(lock) {
        if (pending === review) pending = null
    }

    // --- Confirmation -------------------------------------------------------------------------------------

    /**
     * Writes exactly the changes of [review], as the user explicitly decided, having accepted
     * [acknowledged]. If that lacks anything required, or another batch is under way, nothing starts and
     * the review remains open. Otherwise it is used up, whatever becomes of it.
     */
    fun confirm(
        review: OnlineMetadataBatchReview,
        acknowledged: Set<OnlineMetadataBatchAcknowledgement> = emptySet()
    ): OnlineMetadataBatchConfirmation = synchronized(lock) {
        // A second tap on the same decision ends here: the first one goes on undisturbed.
        if (slot.isTaken) return refused(OnlineMetadataBatchProblem.IN_PROGRESS)
        problemOf(review)?.let { problem ->
            if (pending === review) pending = null
            return refused(problem)
        }
        if (pending !== review) return refused(OnlineMetadataBatchProblem.STALE_REVIEW)
        val missing = review.required - acknowledged
        if (missing.isNotEmpty()) return OnlineMetadataBatchConfirmation.AcknowledgementRequired(missing)
        val asked = review.items.filter { it.needsAccess }.map { it.song }
        val batch = Batch(newId(), review, batchPermissionGroups(asked, accessGroupSize))
        // The editor may have begun one since. The review stays open, as if that had been seen at first.
        if (!slot.take(batch.id)) return refused(OnlineMetadataBatchProblem.IN_PROGRESS)
        pending = null
        active = batch
        if (batch.accessGroups.isEmpty()) startLocked(batch) else awaitAccessLocked(batch)
        OnlineMetadataBatchConfirmation.Accepted(batch.id)
    }

    // --- Access -------------------------------------------------------------------------------------------

    /** The songs the system is to be asked about for [group] of the batch [id]. Handed out once, whichever screen asks. */
    fun takeAccessRequest(id: String, group: Int): List<Song>? = synchronized(lock) {
        val batch = awaitingLocked(id, group)?.takeIf { !it.wasRequested } ?: return null
        batch.wasRequested = true
        awaitAccessLocked(batch)
        batch.accessGroups[group]
    }

    /**
     * The system's answer for [group] of the batch [id]; a second one, or one to another request, is
     * ignored. Files the user declines, or that the system could not be asked about, are left out.
     * After the last answer the batch begins with the others, if everything confirmed still holds.
     */
    fun onAccessResult(id: String, group: Int, granted: Boolean): Unit = synchronized(lock) {
        val batch = awaitingLocked(id, group)?.takeIf { it.wasRequested } ?: return
        if (!granted) {
            val declined = batch.accessGroups[group].mapTo(HashSet()) { it.uri }
            batch.review.items.forEachIndexed { index, item ->
                if (item.needsAccess && item.song.uri in declined) batch.outcomes[index] = OnlineMetadataBatchOutcome.PERMISSION_DENIED
            }
        }
        batch.accessGroup++
        batch.wasRequested = false
        val problem = problemOf(batch.review)
        when {
            batch.outcomes.all { it != null } -> endLocked(batch)
            problem == OnlineMetadataBatchProblem.NOT_AUTHORIZED -> endUnbegunLocked(batch, OnlineMetadataBatchStop.NOT_AUTHORIZED)
            problem != null -> endUnbegunLocked(batch, OnlineMetadataBatchStop.STALE_REVIEW)
            batch.accessGroup < batch.accessGroups.size -> awaitAccessLocked(batch)
            else -> startLocked(batch)
        }
    }

    private fun awaitingLocked(id: String, group: Int): Batch? =
        active?.takeIf { it.id == id && !it.isWriting && it.accessGroup == group }

    private fun awaitAccessLocked(batch: Batch) {
        _state.value = OnlineMetadataBatchState.AwaitingAccess(
            OnlineMetadataBatchAccess(batch.id, batch.accessGroup, batch.accessGroups.size, batch.accessGroups[batch.accessGroup]),
            batch.wasRequested
        )
    }

    // --- Stopping -----------------------------------------------------------------------------------------

    /**
     * Begins no other file. One that is being prepared is left as it is; one that is being written is
     * settled first, and reported as what became of it. What was written stays written.
     */
    fun stop(): Unit = synchronized(lock) {
        val batch = active ?: return
        when {
            !batch.isWriting -> endUnbegunLocked(batch, OnlineMetadataBatchStop.CANCELLED)
            // Nothing is left to stop: the library still has to follow.
            batch.phase == MetadataWritePhase.PUBLISHING -> Unit
            else -> {
                batch.stopRequested = true
                batch.operation?.cancel()
                showLocked(batch)
            }
        }
    }

    /** The user has seen what became of the last batch. */
    fun dismissOutcome(): Unit = synchronized(lock) {
        if ((_state.value as? OnlineMetadataBatchState.Ended)?.isRefreshing == false) _state.value = OnlineMetadataBatchState.Idle
    }

    /** Whoever could answer for a batch that has not begun is gone, and so is what it was confirmed in. */
    private fun watchLocked(selector: OnlineMetadataBatchSelector) {
        if (watched === selector) return
        watch?.dispose()
        watched = selector
        watch = selector.onEnded {
            synchronized(lock) {
                if (pending?.selector === selector) pending = null
                active?.let { if (it.review.selector === selector && !it.isWriting) endUnbegunLocked(it, OnlineMetadataBatchStop.CANCELLED) }
                if (watched === selector) {
                    watched = null
                    watch = null
                }
            }
        }
    }

    // --- Writing ------------------------------------------------------------------------------------------

    private fun startLocked(batch: Batch) {
        batch.isWriting = true
        showLocked(batch)
        scope.launch { execute(batch) }.invokeOnCompletion { synchronized(lock) { endLocked(batch) } }
    }

    private suspend fun execute(batch: Batch) {
        val operation = manager.start(OnlineFeature.METADATA) {
            val running = this
            // Blocking work in one step, so that whatever was done is recorded even when it is cancelled meanwhile.
            withContext(ioDispatcher) { writeAll(batch) { running.isAuthorized } }
        }
        synchronized(lock) {
            batch.operation = operation
            if (batch.stopRequested) operation.cancel()
        }
        val ended = operation.await()
        batch.clock.enter(null)
        if (batch.stop == null) {
            batch.stop = when (ended) {
                OnlineOperationResult.NotAuthorized -> OnlineMetadataBatchStop.NOT_AUTHORIZED
                OnlineOperationResult.Cancelled -> OnlineMetadataBatchStop.CANCELLED
                is OnlineOperationResult.Failed -> OnlineMetadataBatchStop.FAILED
                is OnlineOperationResult.Completed -> null
            }
        }
        publish(batch)
        interruptions.clear(batch.id)
        onTimed(synchronized(lock) { batch.report().timings })
    }

    /** Blocking. */
    private fun writeAll(batch: Batch, isAuthorized: () -> Boolean) {
        // Before anything can be written, so that the end of the process cannot hide it.
        interruptions.markActive(batch.id)
        val items = batch.review.items
        val library = tracksOf(items.map { it.selected }, batch.review.selector.library)
        for (index in items.indices) {
            // The user declined it.
            if (synchronized(lock) { batch.outcomes[index] } != null) continue
            if (hasToStop(batch, items[index], isAuthorized)) return
            writeOne(batch, index, library, isAuthorized)
            if (batch.stop != null) return
        }
    }

    /** Whether the batch has ended, for whichever reason came first. */
    private fun hasToStop(batch: Batch, item: OnlineMetadataBatchItem, isAuthorized: () -> Boolean): Boolean {
        if (batch.stop == null) {
            batch.stop = when {
                !isAuthorized() || !manager.ticketIsValid(batch.review.tickets.getValue(item.selected.plan.groupId)) ->
                    OnlineMetadataBatchStop.NOT_AUTHORIZED
                batch.stopRequested -> OnlineMetadataBatchStop.CANCELLED
                else -> null
            }
        }
        return batch.stop != null
    }

    private fun writeOne(batch: Batch, index: Int, library: () -> List<Song>, isAuthorized: () -> Boolean) {
        val item = batch.review.items[index]
        var isStale = false
        var isCommitting = false

        /** What concerns only this file ends only this file. */
        fun mayGoOn(): Boolean {
            if (hasToStop(batch, item, isAuthorized)) return false
            isStale = batch.review.selector.hasChanged(item.selected)
            return !isStale
        }

        batch.clock.enter(MetadataWritePhase.PREPARING)
        synchronized(lock) {
            batch.attempted++
            batch.current = item.song
            batch.phase = MetadataWritePhase.PREPARING
            showLocked(batch)
        }
        var song = item.song
        val outcome = try {
            val ended = writes.write(item.comparison, library, ::mayGoOn) {
                isCommitting = true
                batch.clock.enter(MetadataWritePhase.COMMITTING)
                synchronized(lock) {
                    batch.phase = MetadataWritePhase.COMMITTING
                    showLocked(batch)
                }
            }
            when (ended) {
                OnlineMetadataFileWrite.Ended -> if (isStale) OnlineMetadataBatchOutcome.STALE else OnlineMetadataBatchOutcome.NOT_PROCESSED
                is OnlineMetadataFileWrite.TrackChanged ->
                    if (ended.isMissing) OnlineMetadataBatchOutcome.MISSING else OnlineMetadataBatchOutcome.STALE
                is OnlineMetadataFileWrite.Finished -> {
                    song = ended.song
                    if (ended.result == ReviewedTextWriteResult.RECOVERY_REQUIRED) batch.stop = OnlineMetadataBatchStop.RECOVERY_REQUIRED
                    outcomeOf(ended.result)
                }
            }
        } catch (_: Throwable) {
            // Not a way a write ends, such as running out of memory: nothing after it can be relied on.
            batch.stop = OnlineMetadataBatchStop.FAILED
            // Begun, and not known to be settled: its journal has the original.
            if (isCommitting) OnlineMetadataBatchOutcome.RECOVERY_REQUIRED else OnlineMetadataBatchOutcome.FAILED
        }
        batch.clock.enter(MetadataWritePhase.PREPARING)
        synchronized(lock) {
            batch.songs[index] = song
            batch.outcomes[index] = outcome
            if (outcome == OnlineMetadataBatchOutcome.RECOVERY_REQUIRED) batch.needsRecovery = true
            batch.current = null
            batch.phase = MetadataWritePhase.PREPARING
            showLocked(batch)
        }
    }

    private fun outcomeOf(result: ReviewedTextWriteResult): OnlineMetadataBatchOutcome = when (result) {
        ReviewedTextWriteResult.WRITTEN -> OnlineMetadataBatchOutcome.WRITTEN
        ReviewedTextWriteResult.UNCHANGED -> OnlineMetadataBatchOutcome.UNCHANGED
        ReviewedTextWriteResult.MISSING -> OnlineMetadataBatchOutcome.MISSING
        ReviewedTextWriteResult.FILE_CHANGED -> OnlineMetadataBatchOutcome.STALE
        ReviewedTextWriteResult.UNSUPPORTED_FORMAT,
        ReviewedTextWriteResult.VALUE_NOT_STORABLE,
        ReviewedTextWriteResult.UNREADABLE_PICTURE,
        ReviewedTextWriteResult.NOT_VERIFIED -> OnlineMetadataBatchOutcome.UNSUPPORTED
        ReviewedTextWriteResult.PLAYBACK_CONFLICT -> OnlineMetadataBatchOutcome.IN_USE
        ReviewedTextWriteResult.PERMISSION_DENIED -> OnlineMetadataBatchOutcome.PERMISSION_DENIED
        ReviewedTextWriteResult.WRITE_FAILED -> OnlineMetadataBatchOutcome.FAILED
        ReviewedTextWriteResult.RESTORED -> OnlineMetadataBatchOutcome.RESTORED
        ReviewedTextWriteResult.RECOVERY_PENDING,
        ReviewedTextWriteResult.RECOVERY_REQUIRED -> OnlineMetadataBatchOutcome.RECOVERY_REQUIRED
        ReviewedTextWriteResult.CANCELLED -> OnlineMetadataBatchOutcome.NOT_PROCESSED
    }

    // --- Publication --------------------------------------------------------------------------------------

    /** Once for the whole batch, after its last file, and whatever ended it. */
    private suspend fun publish(batch: Batch) {
        val (settled, needsRecovery) = synchronized(lock) {
            batch.current = null
            batch.phase = MetadataWritePhase.PUBLISHING
            showLocked(batch)
            batch.settled to batch.needsRecovery
        }
        batch.clock.enter(MetadataWritePhase.PUBLISHING)
        if (needsRecovery) publisher.offerRecovery()
        val publication = follow(settled)
        batch.clock.enter(null)
        synchronized(lock) { batch.publication = publication }
    }

    /** Has the system and the library read the [settled] files. Writes none. */
    private suspend fun follow(settled: List<Song>): OnlineMetadataBatchPublication {
        if (settled.isEmpty()) return OnlineMetadataBatchPublication.NOT_REQUIRED
        val scan = statusOf { publisher.scan(settled) }
        return OnlineMetadataBatchPublication(scan, statusOf { publisher.refresh(settled) })
    }

    private suspend fun statusOf(stage: suspend () -> BatchPostWriteStageResult): BatchPostWriteStageStatus = try {
        stage().status
    } catch (_: CancellationException) {
        currentCoroutineContext().ensureActive()
        BatchPostWriteStageStatus.CANCELLED
    } catch (_: Exception) {
        BatchPostWriteStageStatus.FAILED
    }

    /**
     * Has the library follow the last batch once more, if it could not. This reads the files that were
     * written or restored, and writes none. Returns whether it started: not while a batch is under way.
     */
    fun retryLibraryRefresh(): Boolean = synchronized(lock) {
        val ended = _state.value as? OnlineMetadataBatchState.Ended ?: return false
        val settled = ended.report.settled
        if (settled.isEmpty() || !ended.report.publication.isIncomplete || !slot.take(ended.report.id)) return false
        _state.value = ended.copy(isRefreshing = true)
        var publication = ended.report.publication
        scope.launch { publication = follow(settled) }.invokeOnCompletion {
            synchronized(lock) {
                slot.release(ended.report.id)
                _state.value = OnlineMetadataBatchState.Ended(ended.report.published(publication))
            }
        }
        true
    }

    // --- What has to hold ---------------------------------------------------------------------------------

    /** Why [review] may not be started, or not any more; its files and tracks are asked about separately. */
    private fun problemOf(review: OnlineMetadataBatchReview): OnlineMetadataBatchProblem? = when {
        !writes.isAllowed(review.origin) -> OnlineMetadataBatchProblem.SOURCE_NOT_AVAILABLE
        !isAuthorized(review) -> OnlineMetadataBatchProblem.NOT_AUTHORIZED
        review.selector.authorizationOf(review.selection) != review.tickets -> OnlineMetadataBatchProblem.STALE_REVIEW
        else -> null
    }

    private fun isAuthorized(review: OnlineMetadataBatchReview): Boolean = review.tickets.values.all(manager::ticketIsValid)

    /**
     * Of the current library, the tracks of [songs]. Each is looked for twice, and the library may have
     * tens of thousands of others, so these are picked out only once for as long as it is the same.
     */
    private fun tracksOf(songs: List<OnlineMetadataBatchSong>, library: () -> List<Song>): () -> List<Song> {
        val keys = songs.mapTo(HashSet()) { it.key }
        var seen: List<Song>? = null
        var tracks = emptyList<Song>()
        return {
            val current = library()
            if (current !== seen) {
                tracks = current.filter { it.membershipKey() in keys }
                seen = current
            }
            tracks
        }
    }

    // --- State --------------------------------------------------------------------------------------------

    private fun showLocked(batch: Batch) {
        if (active === batch) _state.value = OnlineMetadataBatchState.Running(batch.id, batch.progress())
    }

    /** Ends [batch] before any file of it was begun. */
    private fun endUnbegunLocked(batch: Batch, stop: OnlineMetadataBatchStop) {
        batch.stop = stop
        endLocked(batch)
    }

    /** Reports what became of [batch], once; every file without an outcome was not processed. */
    private fun endLocked(batch: Batch) {
        if (active !== batch) return
        active = null
        slot.release(batch.id)
        _state.value = OnlineMetadataBatchState.Ended(batch.report())
    }

    private fun notReviewed(problem: OnlineMetadataBatchProblem) = OnlineMetadataBatchReviewOutcome.NotReviewed(problem)

    private fun refused(problem: OnlineMetadataBatchProblem) = OnlineMetadataBatchConfirmation.Refused(problem)

    companion object {
        /**
         * Writes with the metadata editors' own repository, publishes as they do, and shares their slot for
         * batches. There may be only one in a process, as it holds what became of a batch for any interface.
         */
        fun forEdits(
            edits: MetadataEdits,
            manager: OnlineOperationManager,
            availability: OnlineMetadataFeatureAvailability
        ) = OnlineMetadataBatchApplier(
            manager = manager,
            availability = availability,
            files = edits.repository.reviewedTextFiles(),
            publisher = edits.publisher,
            interruptions = edits.batchInterruptions,
            needsAccess = edits::needsWriteAccess,
            slot = edits.batchSlot,
            scope = edits.songSaves.scope,
            onTimed = ::logMetadataWriteTimings
        )
    }
}
