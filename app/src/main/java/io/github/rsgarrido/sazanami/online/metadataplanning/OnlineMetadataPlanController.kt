package io.github.rsgarrido.sazanami.online.metadataplanning

import io.github.rsgarrido.sazanami.data.BatchMetadataTargetId
import io.github.rsgarrido.sazanami.data.BatchTargetResolution
import io.github.rsgarrido.sazanami.data.BatchTargetResolver
import io.github.rsgarrido.sazanami.data.EmbeddedMetadataReview
import io.github.rsgarrido.sazanami.data.EmbeddedMetadataReviewer
import io.github.rsgarrido.sazanami.data.LibraryBatchTargetResolver
import io.github.rsgarrido.sazanami.data.ResolvedLibraryAlbum
import io.github.rsgarrido.sazanami.data.ReviewedEmbeddedMetadata
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.agreesWith
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.data.normalizedAlbumTitle
import io.github.rsgarrido.sazanami.data.sortSongsInAlbumOrder
import io.github.rsgarrido.sazanami.data.toBatchMetadataTargetId
import io.github.rsgarrido.sazanami.online.OnlineAuthorizationTicket
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperation
import io.github.rsgarrido.sazanami.online.OnlineOperationManager
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineTemporaryDataHolder
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogRequest
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadata.OnlineReleaseMatch
import io.github.rsgarrido.sazanami.online.metadata.origin
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataFinding
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataMismatch
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataResults
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import io.github.rsgarrido.sazanami.online.metadatasearch.continuedWith
import io.github.rsgarrido.sazanami.online.metadatasearch.map
import io.github.rsgarrido.sazanami.online.metadatasearch.toStep
import io.github.rsgarrido.sazanami.online.metadatasearch.withoutValue
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchQuery
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseTracks
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseTracksLookup
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRequests
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One planning session at a time, for the files of an album or for selected songs. Every request
 * follows an explicit user action on one group of files that may be of one release, and runs in its
 * own operation the manager starts for [OnlineFeature.METADATA]:
 *
 * 1. [openAlbum] or [openSongs] reads what the files themselves hold, and suggests it as the text
 *    to search. Nothing is sent.
 * 2. [search] sends the text the user reviewed and shows the matching releases.
 * 3. [selectRelease] looks up all tracks of the chosen release in one request, whatever the number
 *    of files, and suggests where on it each file clearly is.
 * 4. [assign] and [unassign] are the user's own decisions on that. No place is ever given to two files
 *    of a group. A song that is on another release can be looked up by itself elsewhere, and [adopt]
 *    takes that over. Groups know nothing of each other: that files of two of them have the same place
 *    is for whoever acts on their plans to tell.
 * 5. [preparePlan] reads the mapped files again and compares each with its place.
 *
 * No release is ever selected for the user, however few there are, no group is searched for because
 * another one was, and more of a list is requested only with [loadMoreReleases]. Each step
 * supersedes everything that followed it: a result arriving for a superseded, cancelled or ended
 * step, or after its authorization ended, is discarded, and re-enabling access never revives any.
 *
 * Every file stays the one it was opened with. When it changes or goes, what was planned for it is
 * dropped and it stays out of the session ([onLibraryChanged]); nothing takes its place.
 *
 * This only reads the files. A plan has nothing selected and nothing confirmed in it, and there is
 * no way to write one from here.
 */
internal class OnlineMetadataPlanController(
    private val manager: OnlineOperationManager,
    private val source: OnlineMetadataSource,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val searchLimit: Int = MusicBrainzRequests.DEFAULT_SEARCH_LIMIT,
    /** Blocking; run on [ioDispatcher], like [resolver]. */
    private val reviewTrack: (Song) -> EmbeddedMetadataReview = EmbeddedMetadataReviewer::review,
    private val resolver: BatchTargetResolver = LibraryBatchTargetResolver()
) {
    private val lock = Any()
    private val owner: Job? = scope.coroutineContext[Job]
    private val _state = MutableStateFlow(OnlineMetadataPlanState(source.origin))

    val state: StateFlow<OnlineMetadataPlanState> = _state.asStateFlow()

    /** What a file held when it was read, which is all that is ever compared or planned for it. */
    private class Contents(val target: BatchMetadataTargetId, val metadata: ReviewedEmbeddedMetadata) {
        /** First needed where files are matched, off the caller's thread. */
        val clues: OnlineTrackClues by lazy { OnlineTrackClues.of(target, metadata) }
    }

    private class PlannedFile(val song: Song) {
        val key: String = song.membershipKey()
        var status = OnlinePlanFileStatus.READING
        var contents: Contents? = null
        var assessment: OnlineTrackAssessment? = null
        var mapping: OnlineTrackMapping? = null

        /** What it held, as long as it is still the file that held it. */
        val current: Contents? get() = contents?.takeIf { status == OnlinePlanFileStatus.READY }
        val target: BatchMetadataTargetId get() = contents?.target ?: song.toBatchMetadataTargetId(baseline = null)
    }

    /** Songs that may be of one release; [coversAlbum] if they are all of the album the library has. */
    private class Songs(val libraryTitle: String, val songs: List<Song>, val coversAlbum: Boolean)

    /** What the releases were found for, valid only while the authorization they came under is, like all that follows them. */
    private class HeldSearch(
        val ticket: OnlineAuthorizationTicket,
        /** Null for a release that was not found by searching for the group. */
        val query: MusicBrainzReleaseSearchQuery?
    )

    /** The tracks of the chosen release, prepared for comparing. */
    private class Matched(val tracks: MusicBrainzReleaseTracks, val matcher: OnlineTrackMatcher)

    private enum class Step { RELEASES, TRACKS }

    /** [publish] shows how the request goes: running, cancelled, or what came of it. */
    private class ActiveStep<T>(
        val operation: OnlineOperation<OnlineCatalogResult<T>>,
        val publish: (OnlineMetadataStep<T>, OnlineAuthorizationTicket?) -> Unit
    ) {
        fun cancel() {
            operation.cancel()
            publish(OnlineMetadataStep.Cancelled, null)
        }
    }

    /** Guarded by [lock], but for what never changes. */
    private class Group(
        val id: Long,
        val sessionId: Long,
        val libraryTitle: String,
        /** All it was opened with, but for those [adopt] took out of it. */
        var files: List<PlannedFile>,
        var coversAlbum: Boolean,
        val isLookedUpAlone: Boolean = false
    ) {
        var suggested: MusicBrainzReleaseSearchQuery? = null
        val active = mutableMapOf<Step, ActiveStep<*>>()
        var held: HeldSearch? = null
        var releases: OnlineMetadataStep<OnlineMetadataResults<OnlineReleaseMatch>> = OnlineMetadataStep.Idle
        var selectedRelease: OnlineReleaseMatch? = null

        /** How the lookup of the tracks goes, until [matched] is there. */
        var lookup: OnlineMetadataStep<Nothing> = OnlineMetadataStep.Idle
        var matched: Matched? = null
        var plan: OnlineMetadataPlanStatus = OnlineMetadataPlanStatus.None

        /** Identifies the matching or the plan that is being made; anything that supersedes it takes this away. */
        var working: Any? = null
    }

    private class Session(val id: Long, var groups: List<Group>) {
        /** The library as it last changed since the session was opened. */
        var library: List<Song>? = null
    }

    // Guarded by [lock].
    private var lastId = 0L
    private var session: Session? = null

    private val holder = object : OnlineTemporaryDataHolder {
        // Everything else follows from held releases.
        private fun Group.hasTemporaryData() = active.isNotEmpty() || held != null

        override fun hasTemporaryData(): Boolean = synchronized(lock) { groupsLocked().any { it.hasTemporaryData() } }

        override fun clearTemporaryData(): Unit = synchronized(lock) {
            groupsLocked().filter { it.hasTemporaryData() }.forEach { group ->
                discardSearchLocked(group)
                publishLocked(group)
            }
        }

        override fun pruneTemporaryData(): Unit = synchronized(lock) { groupsLocked().forEach { discardIfRevokedLocked(it) } }
    }

    private val registration = manager.registerTemporaryDataHolder(holder)

    init {
        // The owner's end cancels every operation started with it; this releases the rest.
        owner?.invokeOnCompletion {
            registration.dispose()
            close()
        }
    }

    // --- Session ---------------------------------------------------------------------------------

    /** Starts a new session for all of [album] as one group, ending any earlier one with everything it found. Sends nothing. */
    fun openAlbum(album: ResolvedLibraryAlbum): OnlinePlanOpening =
        open(listOf(Songs(album.title, album.songs.distinctBy { it.membershipKey() }, coversAlbum = true)))

    /**
     * Likewise for exactly the songs of [selection], in a group for each of the library's [albums]
     * they are on. Those in one folder whose albums have different titles are kept apart as well:
     * nothing says that they are of one release.
     */
    fun openSongs(selection: List<Song>, albums: List<ResolvedLibraryAlbum>): OnlinePlanOpening {
        val songs = selection.associateBy { it.membershipKey() }
        if (songs.size > MAX_FILES) return OnlinePlanOpening.TOO_MANY_FILES
        val albumOf = HashMap<String, ResolvedLibraryAlbum>()
        albums.forEach { album ->
            album.songs.map { it.membershipKey() }.filter { it in songs }.forEach { albumOf[it] = album }
        }
        val groups = songs.entries.groupBy({ (key, song) -> (albumOf[key]?.key ?: song.folderPath) to normalizedAlbumTitle(song.album) }) { it }
        return open(
            groups.values.map { entries ->
                val album = albumOf[entries.first().key]
                val inOrder = sortSongsInAlbumOrder(entries.map { it.value })
                Songs(
                    libraryTitle = inOrder.first().album.ifBlank { album?.title.orEmpty() },
                    songs = inOrder,
                    coversAlbum = album != null && inOrder.size == album.songs.size
                )
            }
        )
    }

    private fun open(chosen: List<Songs>): OnlinePlanOpening {
        val count = chosen.sumOf { it.songs.size }
        if (count == 0) return OnlinePlanOpening.NOTHING_SELECTED
        if (count > MAX_FILES) return OnlinePlanOpening.TOO_MANY_FILES
        val opened = synchronized(lock) {
            if (owner?.isActive == false) return OnlinePlanOpening.ENDED
            discardSessionLocked()
            val id = ++lastId
            val groups = chosen.map { Group(++lastId, id, it.libraryTitle, it.songs.map(::PlannedFile), it.coversAlbum) }
            _state.value = OnlineMetadataPlanState(source.origin, id, groups.map(::viewOf))
            Session(id, groups).also { session = it }
        }
        scope.launch { readFiles(opened) }
        return OnlinePlanOpening.OPENED
    }

    /** Ends the session and cancels its steps. */
    fun close(): Unit = synchronized(lock) {
        discardSessionLocked()
        _state.value = OnlineMetadataPlanState(source.origin)
    }

    /** One file after the other, and a group is shown once all of it was read. */
    private suspend fun readFiles(opened: Session) {
        opened.groups.forEach { group ->
            val reviews = group.files.map { file ->
                if (synchronized(lock) { session !== opened }) return
                readTrack(file.song)
            }
            synchronized(lock) {
                if (session !== opened) return
                group.files.zip(reviews).forEach { (file, review) ->
                    file.status = when (review) {
                        is EmbeddedMetadataReview.Read -> OnlinePlanFileStatus.READY
                        EmbeddedMetadataReview.Missing -> OnlinePlanFileStatus.MISSING
                        EmbeddedMetadataReview.Unreadable -> OnlinePlanFileStatus.UNREADABLE
                    }
                    if (review is EmbeddedMetadataReview.Read) {
                        file.contents = Contents(file.song.toBatchMetadataTargetId(review.metadata.baseline), review.metadata)
                    }
                }
                group.suggested = OnlineMetadataPlanner.suggestedQuery(group.files.mapNotNull { it.contents?.metadata }, searchLimit)
                publishLocked(group)
            }
        }
        // It may have changed while they were read, when they could not be compared with it yet.
        synchronized(lock) { opened.library }?.let { checkFiles(opened, it) }
    }

    private suspend fun readTrack(song: Song): EmbeddedMetadataReview = try {
        withContext(ioDispatcher) { reviewTrack(song) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        EmbeddedMetadataReview.Unreadable
    }

    // --- Library changes -------------------------------------------------------------------------

    /**
     * Has to be told of every change of the library while a session is open, with all [songs] it now
     * has. A file that is no longer exactly the one that was read loses its mapping and everything
     * planned for it, for the rest of the session; what is planned for the others stays as it is.
     */
    fun onLibraryChanged(songs: List<Song>) {
        val opened = synchronized(lock) { session?.also { it.library = songs } } ?: return
        scope.launch { checkFiles(opened, songs) }
    }

    private suspend fun checkFiles(opened: Session, library: List<Song>) {
        val read = synchronized(lock) {
            if (session !== opened) return
            opened.groups.flatMap { it.files }.mapNotNull { file -> file.current?.let { file to it.target } }
        }
        val lost = withContext(ioDispatcher) {
            val keys = read.mapTo(HashSet()) { (file, _) -> file.key }
            // The resolver looks through all it is given for every file.
            val candidates = library.filter { it.membershipKey() in keys }
            read.mapNotNull { (file, target) -> lossOf(target, candidates)?.let { file to it } }.toMap()
        }
        synchronized(lock) { if (session === opened) opened.groups.forEach { dropFilesLocked(it, lost) } }
    }

    private fun lossOf(target: BatchMetadataTargetId, songs: List<Song>): OnlinePlanFileStatus? = try {
        when (resolver.resolve(target, songs)) {
            is BatchTargetResolution.Resolved -> null
            is BatchTargetResolution.Missing -> OnlinePlanFileStatus.MISSING
            is BatchTargetResolution.Mismatch -> OnlinePlanFileStatus.CHANGED
        }
    } catch (_: Exception) {
        OnlinePlanFileStatus.CHANGED
    }

    /**
     * Takes those of [group]'s files that are [lost] out of the session. The others are not matched
     * again: a suggestion that only appears because another file went would be one nobody asked for.
     */
    private fun dropFilesLocked(group: Group, lost: Map<PlannedFile, OnlinePlanFileStatus>) {
        val dropped = group.files.filter { it in lost && it.status == OnlinePlanFileStatus.READY }
        if (dropped.isEmpty()) return
        dropped.forEach { file ->
            file.status = lost.getValue(file)
            file.assessment = null
            file.mapping = null
        }
        val plan = (group.plan as? OnlineMetadataPlanStatus.Ready)?.plan
        val matched = group.matched
        if (plan != null && matched != null) {
            group.plan = OnlineMetadataPlanStatus.Ready(planLocked(group, matched, plan.comparisons.associateBy { it.target.referenceKey }))
        }
        publishLocked(group)
    }

    // --- Releases ----------------------------------------------------------------------------------

    /**
     * Explicitly searches releases for exactly [title] and, unless blank, [artist] for one group,
     * superseding any earlier search of it with all that followed. Invalid text sends nothing, and
     * nothing is searched for files none of which could be read. Returns whether a request was started.
     */
    fun search(group: Long, title: String, artist: String?): Boolean = synchronized(lock) {
        val searched = groupLocked(group) ?: return false
        if (searched.files.none { it.current != null } || owner?.isActive == false) return false
        discardSearchLocked(searched)
        val query = MusicBrainzReleaseSearchQuery(title.trim(), artist?.trim()?.takeUnless(String::isEmpty), searchLimit)
        val built = MusicBrainzRequests.searchReleases(OnlineFeature.METADATA, query, offset = 0)
        if (built is OnlineCatalogRequest.Invalid) {
            searched.releases = OnlineMetadataStep.InvalidQuery(built.problem)
            publishLocked(searched)
            return false
        }
        requestReleasesLocked(searched, query, offset = 0) { step, ticket ->
            if (step is OnlineMetadataStep.Done) searched.held = ticket?.let { HeldSearch(it, query) }
            searched.releases = step
        }
        true
    }

    /** Requests the next page of the same search, if there is one and none is on its way. */
    fun loadMoreReleases(group: Long): Boolean = synchronized(lock) {
        val searched = authorizedGroupLocked(group) ?: return false
        val query = searched.held?.query ?: return false
        val shown = (searched.releases as? OnlineMetadataStep.Done)?.value ?: return false
        val offset = shown.nextOffset ?: return false
        if (Step.RELEASES in searched.active) return false
        requestReleasesLocked(searched, query, offset) { step, _ ->
            searched.releases = OnlineMetadataStep.Done(shown.continuedWith(step) { match -> match.release.id })
        }
        true
    }

    /** Cancels the search, or the request for more of it; what was found before stays. */
    fun cancelSearch(group: Long): Unit = synchronized(lock) {
        groupLocked(group)?.active?.remove(Step.RELEASES)?.cancel() ?: Unit
    }

    private fun requestReleasesLocked(
        group: Group,
        query: MusicBrainzReleaseSearchQuery,
        offset: Int,
        show: (OnlineMetadataStep<OnlineMetadataResults<OnlineReleaseMatch>>, OnlineAuthorizationTicket?) -> Unit
    ) = startLocked(group, Step.RELEASES, { source.findReleases(this, query, offset) }) {
            step: OnlineMetadataStep<MusicBrainzReleaseSearchPage>, ticket ->
        show(
            step.map { page ->
                OnlineMetadataResults(page.candidates.map { OnlineReleaseMatch(it.release) }, page.totalCount, page.nextOffset, page.skippedRecords)
            },
            ticket
        )
    }

    // --- Tracks ------------------------------------------------------------------------------------

    /**
     * Looks up the tracks of [release], one of the group's current results, and compares the files
     * with them. Another release in its place is reported, not used. Returns whether it started.
     */
    fun selectRelease(group: Long, release: MusicBrainzId): Boolean = synchronized(lock) {
        val searched = authorizedGroupLocked(group) ?: return false
        val shown = (searched.releases as? OnlineMetadataStep.Done)?.value ?: return false
        val match = shown.matches.firstOrNull { it.release.id == release } ?: return false
        discardReleaseLocked(searched)
        searched.selectedRelease = match
        startLocked(searched, Step.TRACKS, { source.tracksOf(this, release) }) { step: OnlineMetadataStep<MusicBrainzReleaseTracksLookup>, _ ->
            if (step is OnlineMetadataStep.Done) {
                val tracks = (step.value as? MusicBrainzReleaseTracksLookup.Matched)?.tracks?.takeIf { it.release.id == release }
                if (tracks != null) {
                    matchLocked(searched, tracks)
                } else {
                    searched.lookup = OnlineMetadataStep.Rejected(OnlineMetadataMismatch.DIFFERENT_RELEASE)
                }
            } else {
                searched.lookup = step.withoutValue()
            }
        }
        true
    }

    /** Cancels looking up the tracks, or comparing the files with them. */
    fun cancelTracks(group: Long): Unit = synchronized(lock) {
        val searched = groupLocked(group) ?: return
        if (searched.lookup != OnlineMetadataStep.Running) return
        searched.active.remove(Step.TRACKS)?.operation?.cancel()
        searched.working = null
        searched.lookup = OnlineMetadataStep.Cancelled
        publishLocked(searched)
    }

    /** Returns to the releases; the selected one's tracks, all mappings and the plan are discarded. */
    fun clearRelease(group: Long): Unit = synchronized(lock) {
        val searched = groupLocked(group) ?: return
        discardReleaseLocked(searched)
        publishLocked(searched)
    }

    /** A release may have thousands of tracks, so the files are not compared with them here. */
    private fun matchLocked(group: Group, tracks: MusicBrainzReleaseTracks) {
        val request = Any()
        group.working = request
        val files = group.files.filter { it.current != null }
        val contents = files.mapNotNull { it.current }
        scope.launch {
            val (matcher, assessments) = withContext(ioDispatcher) {
                val matcher = OnlineTrackMatcher(tracks)
                matcher to matcher.match(contents.map { it.clues })
            }
            synchronized(lock) {
                if (group.working !== request) return@synchronized
                // Takes the request away as well if the authorization of what it is about has ended.
                authorizedGroupLocked(group.id) ?: return@synchronized
                group.working = null
                group.lookup = OnlineMetadataStep.Idle
                group.matched = Matched(tracks, matcher)
                files.zip(assessments).forEach { (file, assessment) ->
                    // One that changed in the meantime, or was looked up by itself, is not mapped here any more.
                    if (file.current == null || file !in group.files) return@forEach
                    file.assessment = assessment
                    file.mapping = assessment.suggestion?.let { OnlineTrackMapping(it, isChosen = false) }
                }
                publishLocked(group)
            }
        }
    }

    // --- The user's own mappings ---------------------------------------------------------------------

    /**
     * Maps [file] to exactly [track], a place on the chosen release, whatever speaks against it. A
     * suggestion is confirmed the same way. A place another file has is not taken from it.
     */
    fun assign(group: Long, file: String, track: MusicBrainzId): OnlineTrackAssignment = synchronized(lock) {
        val searched = authorizedGroupLocked(group) ?: return OnlineTrackAssignment.NOT_AVAILABLE
        val chosen = searched.files.firstOrNull { it.key == file } ?: return OnlineTrackAssignment.NOT_AVAILABLE
        val clues = chosen.current?.clues ?: return OnlineTrackAssignment.NOT_AVAILABLE
        val evidence = searched.matched?.matcher?.evidence(clues, track) ?: return OnlineTrackAssignment.NOT_AVAILABLE
        if (searched.files.any { it !== chosen && it.mapping?.track == track }) return OnlineTrackAssignment.PLACE_TAKEN
        val held = chosen.mapping
        if (held == null || held.track != track || !held.isChosen) {
            chosen.mapping = OnlineTrackMapping(evidence, isChosen = true)
            discardPlanLocked(searched)
            publishLocked(searched)
        }
        OnlineTrackAssignment.ASSIGNED
    }

    /** Leaves [file] without a place, be it one the user chose or a suggestion. Returns whether it had one. */
    fun unassign(group: Long, file: String): Boolean = synchronized(lock) {
        val searched = authorizedGroupLocked(group) ?: return false
        val mapped = searched.files.firstOrNull { it.key == file && it.mapping != null } ?: return false
        mapped.mapping = null
        discardPlanLocked(searched)
        publishLocked(searched)
        true
    }

    /**
     * Confirms every place that is only suggested in the group, as [assign] does for one. A file without
     * a suggestion stays as it is, whatever resembles it. Returns how many were confirmed.
     */
    fun confirmSuggestions(group: Long): Int = synchronized(lock) {
        val searched = authorizedGroupLocked(group) ?: return 0
        val suggested = searched.files.mapNotNull { file -> file.mapping?.takeIf { !it.isChosen }?.let { file to it } }
        if (suggested.isEmpty()) return 0
        suggested.forEach { (file, mapping) -> file.mapping = OnlineTrackMapping(mapping.evidence, isChosen = true) }
        discardPlanLocked(searched)
        publishLocked(searched)
        suggested.size
    }

    /**
     * Takes over what the user [found] for one file of the session in a search for that song alone, as
     * their own choice of its place. On the release chosen for its group this is [assign], by the same
     * rules. On another one the file leaves its group for one of its own, as every plan is of a single
     * release; what is planned for the others stays, as for part of an album. Sends nothing.
     */
    suspend fun adopt(found: OnlineMetadataFinding): OnlineTrackAssignment {
        val contents = synchronized(lock) { adoptableLocked(found)?.second?.current } ?: return OnlineTrackAssignment.NOT_AVAILABLE
        // Like any other release's tracks, not compared under the lock.
        val (matcher, assessment) = withContext(ioDispatcher) {
            val matcher = OnlineTrackMatcher(found.tracks)
            matcher to matcher.match(listOf(contents.clues)).single()
        }
        return synchronized(lock) {
            val opened = session
            val (group, file) = adoptableLocked(found) ?: return OnlineTrackAssignment.NOT_AVAILABLE
            if (opened == null || file.current !== contents) return OnlineTrackAssignment.NOT_AVAILABLE
            if (group.matched?.tracks?.release?.id == found.release.release.id) return assign(group.id, file.key, found.track)
            val evidence = matcher.evidence(contents.clues, found.track) ?: return OnlineTrackAssignment.NOT_AVAILABLE
            val alone = Group(
                ++lastId, opened.id, group.libraryTitle, listOf(file),
                coversAlbum = group.coversAlbum && group.files.size == 1,
                isLookedUpAlone = true
            )
            alone.suggested = OnlineMetadataPlanner.suggestedQuery(listOf(contents.metadata), searchLimit)
            alone.held = HeldSearch(found.ticket, query = null)
            alone.releases = OnlineMetadataStep.Done(OnlineMetadataResults(listOf(found.release), totalCount = null, nextOffset = null, skippedRecords = 0))
            alone.selectedRelease = found.release
            alone.matched = Matched(found.tracks, matcher)
            leaveLocked(group, file)
            file.assessment = assessment
            file.mapping = OnlineTrackMapping(evidence, isChosen = true)
            opened.groups = opened.groups.flatMap { if (it !== group) listOf(it) else listOf(it, alone).filter { left -> left.files.isNotEmpty() } }
            _state.value = _state.value.copy(groups = opened.groups.map(::viewOf))
            OnlineTrackAssignment.ASSIGNED
        }
    }

    /** The file [found] is about, with its group, while it is still exactly the one that was looked up. */
    private fun adoptableLocked(found: OnlineMetadataFinding): Pair<Group, PlannedFile>? {
        if (owner?.isActive == false || !manager.ticketIsValid(found.ticket)) return null
        val group = groupsLocked().firstOrNull { group -> group.files.any { it.key == found.target.referenceKey } } ?: return null
        val file = group.files.first { it.key == found.target.referenceKey }
        val lookedUp = found.target.baseline ?: return null
        val held = file.current?.metadata?.baseline ?: return null
        return (group to file).takeIf { held.agreesWith(lookedUp) }
    }

    /** Takes [file] out of [group], whose other files keep their places and what is planned for them. */
    private fun leaveLocked(group: Group, file: PlannedFile) {
        val plan = (group.plan as? OnlineMetadataPlanStatus.Ready)?.plan
        val matched = group.matched
        group.files = group.files - file
        group.coversAlbum = false
        if (group.files.isEmpty()) {
            discardSearchLocked(group)
        } else if (plan != null && matched != null) {
            group.plan = OnlineMetadataPlanStatus.Ready(planLocked(group, matched, plan.comparisons.associateBy { it.target.referenceKey }))
        }
    }

    // --- Plan ------------------------------------------------------------------------------------------

    /**
     * Compares every mapped file of the group with its place. Each is read again: one that is no
     * longer the file the user judged its place by is not compared, and is out of the session.
     * Nothing is sent. Returns whether it started.
     */
    fun preparePlan(group: Long): Boolean {
        val request = Any()
        val (planned, matched, mapped) = synchronized(lock) {
            val searched = authorizedGroupLocked(group) ?: return false
            if (owner?.isActive == false) return false
            val against = searched.matched ?: return false
            val files = searched.files.mapNotNull { file -> file.mapping?.let { file to it } }
            if (files.isEmpty()) return false
            discardPlanLocked(searched)
            searched.working = request
            searched.plan = OnlineMetadataPlanStatus.Preparing
            publishLocked(searched)
            Triple(searched, against, files)
        }
        scope.launch {
            val comparisons = HashMap<String, OnlineMetadataComparison>()
            val lost = HashMap<PlannedFile, OnlinePlanFileStatus>()
            mapped.forEach { (file, mapping) ->
                val contents = synchronized(lock) { if (planned.working !== request) return@launch else file.current } ?: return@forEach
                when (val review = readTrack(file.song)) {
                    is EmbeddedMetadataReview.Read -> if (review.metadata.baseline.agreesWith(contents.metadata.baseline)) {
                        val target = file.song.toBatchMetadataTargetId(review.metadata.baseline)
                        comparisons[file.key] = OnlineMetadataPlanner.compare(source.origin, target, review.metadata, matched.tracks, mapping)
                    } else {
                        lost[file] = OnlinePlanFileStatus.CHANGED
                    }
                    EmbeddedMetadataReview.Missing -> lost[file] = OnlinePlanFileStatus.MISSING
                    EmbeddedMetadataReview.Unreadable -> lost[file] = OnlinePlanFileStatus.UNREADABLE
                }
            }
            synchronized(lock) {
                if (planned.working !== request) return@synchronized
                authorizedGroupLocked(planned.id) ?: return@synchronized
                planned.working = null
                dropFilesLocked(planned, lost)
                planned.plan = OnlineMetadataPlanStatus.Ready(planLocked(planned, matched, comparisons))
                publishLocked(planned)
            }
        }
        return true
    }

    /** Discards the plan, or stops preparing it; the mappings stay. */
    fun discardPlan(group: Long): Unit = synchronized(lock) {
        val planned = groupLocked(group) ?: return
        if (planned.plan == OnlineMetadataPlanStatus.None) return
        discardPlanLocked(planned)
        publishLocked(planned)
    }

    /**
     * The authorization [plan] was made under, while it is exactly the one shown; null once anything
     * it follows from ended: its session, a choice, a mapping, a file of it, or that authorization.
     * Whoever acts on a plan has to ask this again before every step.
     */
    fun authorizationOf(plan: OnlineMetadataPlan): OnlineAuthorizationTicket? = synchronized(lock) {
        val planned = authorizedGroupLocked(plan.groupId) ?: return null
        val shown = (planned.plan as? OnlineMetadataPlanStatus.Ready)?.plan
        planned.held?.ticket?.takeIf { shown === plan && owner?.isActive != false }
    }

    /** With the [comparisons] of those files that still are what was compared. */
    private fun planLocked(group: Group, matched: Matched, comparisons: Map<String, OnlineMetadataComparison>) = OnlineMetadataPlan(
        origin = source.origin,
        sessionId = group.sessionId,
        groupId = group.id,
        release = matched.tracks.release,
        entries = group.files.map { file ->
            val comparison = comparisons[file.key]?.takeIf { file.current != null && file.mapping != null }
            OnlineMetadataPlanEntry(comparison?.target ?: file.target, file.status, file.assessment, file.mapping, comparison)
        },
        mayBeIncomplete = matched.mayBeIncomplete,
        coversAlbum = group.coversAlbum,
        unfilledPlaces = matched.matcher.occurrences.size - group.files.count { it.mapping != null }
    )

    // --- Requests ----------------------------------------------------------------------------------------

    /** The only place a request is started: one operation, for the one [step] of the one [group] it belongs to. */
    private fun <T> startLocked(
        group: Group,
        step: Step,
        request: suspend OnlineOperationScope.() -> OnlineCatalogResult<T>,
        show: (OnlineMetadataStep<T>, OnlineAuthorizationTicket?) -> Unit
    ) {
        group.active.remove(step)?.operation?.cancel()
        val operation = manager.start(OnlineFeature.METADATA, owner = owner, block = request)
        val started = ActiveStep(operation) { outcome: OnlineMetadataStep<T>, ticket ->
            show(outcome, ticket)
            publishLocked(group)
        }
        group.active[step] = started
        started.publish(OnlineMetadataStep.Running, null)
        scope.launch { finish(group, step, started, operation.await()) }
    }

    private fun <T> finish(
        group: Group,
        step: Step,
        started: ActiveStep<T>,
        result: OnlineOperationResult<OnlineCatalogResult<T>>
    ): Unit = synchronized(lock) {
        // Superseded, cancelled, or its session ended: the answer is dropped.
        if (group.active[step] !== started) return@synchronized
        val ticket = started.operation.ticket
        val outcome = result.toStep(isAuthorized = ticket != null && manager.ticketIsValid(ticket))
        // What the request belongs to may have lost its authorization with it.
        if (outcome == OnlineMetadataStep.NotAuthorized && discardIfRevokedLocked(group)) return@synchronized
        group.active.remove(step)
        started.publish(outcome, ticket)
    }

    // --- Superseding and revocation ------------------------------------------------------------------------

    private fun groupsLocked(): List<Group> = session?.groups.orEmpty()

    private fun groupLocked(id: Long): Group? = groupsLocked().firstOrNull { it.id == id }

    private fun discardSessionLocked() {
        groupsLocked().forEach(::discardSearchLocked)
        session = null
    }

    /** Drops the search and everything after it. What the files hold stays, as that is local. */
    private fun discardSearchLocked(group: Group) {
        group.active.remove(Step.RELEASES)?.operation?.cancel()
        group.held = null
        group.releases = OnlineMetadataStep.Idle
        discardReleaseLocked(group)
    }

    private fun discardReleaseLocked(group: Group) {
        group.active.remove(Step.TRACKS)?.operation?.cancel()
        group.selectedRelease = null
        group.lookup = OnlineMetadataStep.Idle
        group.matched = null
        group.files.forEach { file ->
            file.assessment = null
            file.mapping = null
        }
        discardPlanLocked(group)
    }

    private fun discardPlanLocked(group: Group) {
        group.working = null
        group.plan = OnlineMetadataPlanStatus.None
    }

    /** The group with its current search, unless there is none or its authorization has ended; then everything is discarded. */
    private fun authorizedGroupLocked(id: Long): Group? {
        val group = groupLocked(id) ?: return null
        discardIfRevokedLocked(group)
        return group.takeIf { it.held != null }
    }

    /**
     * Results whose authorization ended are discarded for good; re-enabling never revives them. A
     * revocation ends every ticket issued before it, so when the releases' ticket is still valid,
     * so are those of all that followed. Returns whether they were discarded.
     */
    private fun discardIfRevokedLocked(group: Group): Boolean {
        val search = group.held ?: return false
        if (manager.ticketIsValid(search.ticket)) return false
        discardSearchLocked(group)
        group.releases = OnlineMetadataStep.NotAuthorized
        publishLocked(group)
        return true
    }

    // --- State ---------------------------------------------------------------------------------------------

    /** Shows [group] as it is now, if its session is still open. */
    private fun publishLocked(group: Group) {
        val shown = _state.value
        _state.value = shown.copy(groups = shown.groups.map { if (it.id == group.id) viewOf(group) else it })
    }

    private fun viewOf(group: Group) = OnlinePlanGroup(
        id = group.id,
        libraryTitle = group.libraryTitle,
        files = group.files.map { OnlinePlanFile(it.target, it.status) },
        suggested = group.suggested,
        releases = group.releases,
        selectedRelease = group.selectedRelease,
        matching = group.matched?.let { OnlineMetadataStep.Done(matchingOf(group, it)) } ?: group.lookup,
        plan = group.plan,
        isLookedUpAlone = group.isLookedUpAlone
    )

    private fun matchingOf(group: Group, matched: Matched) = OnlineAlbumMatching(
        release = matched.tracks.release,
        places = matched.matcher.occurrences,
        files = group.files.mapNotNull { file ->
            file.assessment?.let { OnlineFileMatch(file.target, it, file.mapping) }
        },
        mayBeIncomplete = matched.mayBeIncomplete
    )

    private val Matched.mayBeIncomplete: Boolean
        get() = tracks.media.any { !it.listsEveryTrack }

    companion object {
        /** In one session. Every one of them is read, twice if a plan is made. */
        const val MAX_FILES = 500
    }
}
