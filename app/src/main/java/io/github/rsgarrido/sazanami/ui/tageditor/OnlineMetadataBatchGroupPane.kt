package io.github.rsgarrido.sazanami.ui.tageditor

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.BatchMetadataTargetId
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.knownDiscNumber
import io.github.rsgarrido.sazanami.data.trackNumberWithinDisc
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchSong
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineFileMatch
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMatchSignal
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanGroup
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineTrackEvidence
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackOccurrence
import io.github.rsgarrido.sazanami.ui.library.ArtworkCheckboxRow
import io.github.rsgarrido.sazanami.ui.library.ArtworkNote
import io.github.rsgarrido.sazanami.ui.library.ArtworkStatusMessage
import io.github.rsgarrido.sazanami.ui.library.BackButton
import io.github.rsgarrido.sazanami.ui.library.DevelopmentNotice
import io.github.rsgarrido.sazanami.ui.library.ReleaseSummary
import io.github.rsgarrido.sazanami.ui.lyrics.formatLyricsDuration

internal const val OnlineMetadataBatchPageTag = "online_metadata_batch_page"
internal const val OnlineMetadataBatchAlbumFieldTag = "online_metadata_batch_album_field"
internal const val OnlineMetadataBatchArtistFieldTag = "online_metadata_batch_artist_field"
internal const val OnlineMetadataBatchSearchTag = "online_metadata_batch_search"
internal const val OnlineMetadataBatchAcceptAllTag = "online_metadata_batch_accept_all"
internal const val OnlineMetadataBatchTakeTag = "online_metadata_batch_take"
internal fun onlineMetadataBatchReleaseTag(index: Int) = "online_metadata_batch_release_$index"
internal fun onlineMetadataBatchMatchTag(index: Int) = "online_metadata_batch_match_$index"
internal fun onlineMetadataBatchAcceptTag(index: Int) = "online_metadata_batch_match_${index}_accept"
internal fun onlineMetadataBatchChooseTag(index: Int) = "online_metadata_batch_match_${index}_choose"
internal fun onlineMetadataBatchClearTag(index: Int) = "online_metadata_batch_match_${index}_clear"
internal fun onlineMetadataBatchLookUpTag(index: Int) = "online_metadata_batch_match_${index}_look_up"
internal fun onlineMetadataBatchPlaceTag(track: MusicBrainzId) = "online_metadata_batch_place_${track.value}"
internal fun onlineMetadataBatchSongTag(index: Int) = "online_metadata_batch_song_$index"
internal fun onlineMetadataBatchDetailsTag(index: Int) = "online_metadata_batch_song_${index}_details"

/** The step one album is at. Each follows from what is chosen, and leaving it gives that up again. */
internal enum class BatchPage { RELEASES, MATCHES, TRACKS, COMPARISON }

internal fun batchPage(panes: BatchPanes, group: OnlinePlanGroup): BatchPage = when {
    panes.choosing != null -> BatchPage.TRACKS
    group.plan !is OnlineMetadataPlanStatus.None -> BatchPage.COMPARISON
    group.selectedRelease != null -> BatchPage.MATCHES
    else -> BatchPage.RELEASES
}

/** A track that [occupant] has, and that the user would like [file] to have. */
private class TakenPlace(val occupant: String, val file: String, val track: MusicBrainzId)

/** One album, or the selected songs of one: finding its release, matching its songs, and selecting their values. */
@Composable
internal fun BatchGroupPane(panes: BatchPanes, group: OnlinePlanGroup, modifier: Modifier) {
    val page = batchPage(panes, group)
    var taken by remember(group.id, page) { mutableStateOf<TakenPlace?>(null) }
    LazyColumn(
        modifier = modifier.testTag(OnlineMetadataBatchPageTag),
        contentPadding = PanePadding,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Side by side, the list of albums already shows it.
        if (panes.developmentNoticeRes != null && !panes.isBesideGroups) {
            item(key = "notice") { DevelopmentNotice(panes.developmentNoticeRes, OnlineMetadataSyntheticNoticeTag) }
        }
        if (panes.isFromGroups && page != BatchPage.TRACKS) {
            item(key = "albums") {
                BackButton(R.string.online_metadata_batch_back_to_albums, true) { panes.move { it.copy(group = null, choosing = null) } }
            }
        }
        if (panes.groups.size > 1 || panes.isShort) item(key = "album") { SectionTitle(groupName(group)) }
        when (page) {
            BatchPage.RELEASES -> releases(panes, group)
            BatchPage.MATCHES -> matches(panes, group)
            BatchPage.TRACKS -> panes.choosing?.let { places(panes, group, it, onTaken = { place -> taken = place }) }
            BatchPage.COMPARISON -> comparison(panes, group)
        }
    }
    taken?.let { place ->
        TakenPlaceDialog(
            occupant = localTitle(panes, place.occupant, group),
            onKeep = { taken = null },
            onTake = {
                taken = null
                panes.act { assignInPlaceOf(group.id, place.occupant, place.file, place.track) }
                panes.move { it.copy(choosing = null) }
            }
        )
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}

@Composable
internal fun BatchCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            content = content
        )
    }
}

// --- Local songs --------------------------------------------------------------------------------------------

/** As the library shows it, which is how the user knows it. */
@Composable
private fun localTitle(target: BatchMetadataTargetId): String =
    target.title.ifBlank { target.displayName }.ifBlank { stringResource(R.string.metadata_unknown_title) }

@Composable
private fun localTitle(panes: BatchPanes, file: String, group: OnlinePlanGroup): String =
    group.files.firstOrNull { it.key == file }?.let { localTitle(it.target) }
        ?: panes.state.songs[file]?.title?.takeIf(String::isNotBlank)
        ?: stringResource(R.string.metadata_unknown_title)

/** What the library knows of a song that can be compared with a track: its artist, place and length. */
@Composable
private fun LocalSong(target: BatchMetadataTargetId, song: Song?) {
    val locale = LocalConfiguration.current.locales[0]
    Text(localTitle(target), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    val details = listOfNotNull(
        target.artist.ifBlank { stringResource(R.string.metadata_unknown_artist) },
        song?.let { localPlace(it) },
        target.durationMs.takeIf { it > 0 }?.let { formatLyricsDuration(it, locale) }
    )
    ArtworkNote(details.joinToString(" · "))
}

@Composable
private fun localPlace(song: Song): String? {
    val track = song.trackNumberWithinDisc() ?: return null
    val disc = song.knownDiscNumber()
    return if (disc == null) stringResource(R.string.online_metadata_batch_track_number, track)
    else stringResource(R.string.online_metadata_track_place, disc, track)
}

/** The songs nothing is matched or planned for, each with the reason. None is left out without being named. */
private fun LazyListScope.leftOut(panes: BatchPanes, group: OnlinePlanGroup, withoutTrack: Set<String> = emptySet()) {
    val files = group.files.mapNotNull { file ->
        val reason = fileProblemRes(file.status, isWritten = file.key in panes.state.written)
            ?: R.string.online_metadata_batch_file_without_track.takeIf { file.key in withoutTrack }
        reason?.let { file to it }
    }
    if (files.isEmpty()) return
    item(key = "left_out") { SectionTitle(stringResource(R.string.online_metadata_batch_left_out)) }
    items(files, key = { (file, _) -> "left_out/${file.key}" }, contentType = { "left_out" }) { (file, reason) ->
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Text(localTitle(file.target), style = MaterialTheme.typography.bodyMedium)
            ArtworkNote(stringResource(reason))
        }
    }
}

// --- Finding the release ---------------------------------------------------------------------------------------

private fun LazyListScope.releases(panes: BatchPanes, group: OnlinePlanGroup) {
    val results = (group.releases as? OnlineMetadataStep.Done)?.value
    val matches = results?.matches.orEmpty()
    item(key = "form") { ReleaseSearchForm(panes, group) }
    item(key = "status") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ArtworkStatusMessage(groupMessage(group, panes.state.written), OnlineMetadataStatusTag, busy = groupIsBusy(group))
            if (matches.isNotEmpty()) ArtworkNote(stringResource(R.string.online_metadata_batch_choose_release_hint))
            results?.let { ResultNotes(it) }
        }
    }
    itemsIndexed(matches, key = { _, match -> match.release.id.value }, contentType = { _, _ -> "release" }) { index, match ->
        ChoiceCard(
            selected = false,
            enabled = panes.state.canEdit,
            onClick = { panes.act { selectRelease(group.id, match.release.id) } },
            modifier = Modifier.testTag(onlineMetadataBatchReleaseTag(index))
        ) {
            ReleaseSummary(match.release)
            VariantNote(match.variants)
        }
    }
    results?.let {
        more(it, panes.state.canEdit, { panes.act { loadMoreReleases(group.id) } }, { panes.act { cancelSearch(group.id) } })
    }
    if (matches.isNotEmpty() && !panes.state.discovery.origin.isSynthetic) {
        item(key = "attribution") { ArtworkNote(stringResource(R.string.online_metadata_attribution)) }
    }
    leftOut(panes, group)
}

/** Starts with what the album's files agree on. It is sent only as it stands when the user searches, and only for this album. */
@Composable
private fun ReleaseSearchForm(panes: BatchPanes, group: OnlinePlanGroup) {
    val keyboard = LocalSoftwareKeyboardController.current
    val suggested = group.suggested
    val query = panes.position.queries[group.id] ?: BatchQuery(suggested?.title.orEmpty(), suggested?.artist.orEmpty())
    val change = { changed: BatchQuery -> panes.move { it.copy(queries = it.queries + (group.id to changed)) } }
    val searching = group.releases is OnlineMetadataStep.Running
    val canEdit = suggested != null && panes.state.canEdit && !searching
    val canSearch = canEdit && query.title.isNotBlank()
    val submit = {
        if (canSearch) {
            keyboard?.hide()
            panes.act { search(group.id, query.title, query.artist.takeIf(String::isNotBlank)) }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        QueryField(R.string.online_metadata_batch_query_album, query.title, canEdit, OnlineMetadataBatchAlbumFieldTag) {
            change(query.copy(title = it))
        }
        QueryField(R.string.online_metadata_batch_query_artist, query.artist, canEdit, OnlineMetadataBatchArtistFieldTag, onSubmit = submit) {
            change(query.copy(artist = it))
        }
        if (searching) {
            OutlinedButton(onClick = { panes.act { cancelSearch(group.id) } }) {
                Text(stringResource(R.string.online_artist_picture_cancel_search))
            }
        } else {
            Button(onClick = submit, enabled = canSearch, modifier = Modifier.testTag(OnlineMetadataBatchSearchTag)) {
                Text(stringResource(R.string.online_artist_picture_search_action))
            }
        }
    }
}

// --- Matching songs with tracks -----------------------------------------------------------------------------------

private fun LazyListScope.matches(panes: BatchPanes, group: OnlinePlanGroup) {
    val release = group.selectedRelease?.release ?: return
    val step = group.matching
    val matching = group.foundMatching
    val canEdit = panes.state.canEdit
    back(R.string.online_album_artwork_back_to_releases, canEdit) { panes.backToReleases(group) }
    item(key = "release") { ReleaseSummary(release, isHeading = true) }
    item(key = "status") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ArtworkStatusMessage(groupMessage(group, panes.state.written), OnlineMetadataStatusTag, busy = groupIsBusy(group))
            if (matching != null) {
                ArtworkNote(stringResource(R.string.online_metadata_batch_match_hint))
                if (matching.mayBeIncomplete) ArtworkNote(stringResource(R.string.online_metadata_batch_tracks_incomplete))
                val free = matching.freePlaces.size
                if (free > 0) ArtworkNote(pluralStringResource(R.plurals.online_metadata_batch_free_places, free, free))
            }
        }
    }
    stepButton(step, { panes.act { cancelTracks(group.id) } }) { panes.act { selectRelease(group.id, release.id) } }
    if (matching != null) {
        val matches = matching.files.filter { it.target.referenceKey !in panes.state.written }
        val suggested = matches.count { trackState(it) == OnlineMetadataTrackState.SUGGESTED }
        if (suggested > 0) {
            item(key = "accept") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(
                        onClick = { panes.act { confirmSuggestions(group.id) } },
                        enabled = canEdit,
                        modifier = Modifier.heightIn(min = 48.dp).testTag(OnlineMetadataBatchAcceptAllTag)
                    ) { Text(pluralStringResource(R.plurals.online_metadata_batch_accept_strong, suggested, suggested)) }
                    ArtworkNote(stringResource(R.string.online_metadata_batch_accept_strong_note))
                }
            }
        }
        itemsIndexed(matches, key = { _, match -> "match/${match.target.referenceKey}" }, contentType = { _, _ -> "match" }) { index, match ->
            MatchCard(panes, group, match, index)
        }
    }
    leftOut(panes, group)
}

/** One song beside the track it is taken for, or beside the closest one where none is, with what speaks for and against it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MatchCard(panes: BatchPanes, group: OnlinePlanGroup, match: OnlineFileMatch, index: Int) {
    val file = match.target.referenceKey
    val state = trackState(match)
    val mapping = match.mapping
    val title = localTitle(match.target)
    val canEdit = panes.state.canEdit
    BatchCard(Modifier.testTag(onlineMetadataBatchMatchTag(index))) {
        LocalSong(match.target, panes.state.songs[file])
        Text(
            stringResource(state.labelRes),
            style = MaterialTheme.typography.labelLarge,
            color = if (state.needsAttention) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        )
        if (mapping != null) {
            PlaceSummary(mapping.occurrence)
            EvidenceNotes(mapping.evidence)
        } else {
            match.assessment.ambiguity.forEach { ArtworkNote(stringResource(ambiguityRes(it))) }
            match.assessment.candidates.firstOrNull()?.let { closest ->
                Text(stringResource(R.string.online_metadata_batch_closest), style = MaterialTheme.typography.labelLarge)
                PlaceSummary(closest.occurrence)
                EvidenceNotes(closest)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (mapping != null && !mapping.isChosen) {
                SongButton(R.string.online_metadata_batch_accept, title, canEdit, onlineMetadataBatchAcceptTag(index)) {
                    panes.act { assign(group.id, file, mapping.track) }
                }
            }
            val choose = if (mapping == null) R.string.online_metadata_batch_choose_track else R.string.online_metadata_batch_change_track
            SongButton(choose, title, canEdit, onlineMetadataBatchChooseTag(index)) { panes.move { it.copy(choosing = file) } }
            if (mapping != null) {
                SongButton(R.string.online_metadata_batch_clear_track, title, canEdit, onlineMetadataBatchClearTag(index)) {
                    panes.act { unassign(group.id, file) }
                }
            } else {
                SongButton(R.string.online_metadata_batch_look_up, title, canEdit, onlineMetadataBatchLookUpTag(index)) {
                    panes.act { lookUp(file) }
                }
            }
        }
    }
}

/** The same button is there for every song, so it says which one it is for where that is only heard. */
@Composable
private fun SongButton(@StringRes labelRes: Int, song: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val label = stringResource(labelRes)
    val description = stringResource(R.string.online_metadata_batch_action_for, label, song)
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = 48.dp).testTag(tag).semantics { contentDescription = description }
    ) { Text(label) }
}

/** A track only as this release has it. */
@Composable
internal fun PlaceSummary(occurrence: MusicBrainzTrackOccurrence) {
    val track = occurrence.track
    val locale = LocalConfiguration.current.locales[0]
    track.title?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
    ArtworkNote(trackPlaceText(occurrence))
    ArtworkNote(
        listOfNotNull(
            track.credit?.text ?: stringResource(R.string.online_metadata_no_artist),
            track.lengthMillis?.let { formatLyricsDuration(it, locale) }
        ).joinToString(" · ")
    )
    if (track.recording.isVideo == true) ArtworkNote(stringResource(R.string.online_metadata_video))
}

@Composable
internal fun EvidenceNotes(evidence: OnlineTrackEvidence) {
    if (evidence.agreeing.isNotEmpty()) ArtworkNote(stringResource(R.string.online_metadata_batch_agrees, signalsText(evidence.agreeing)))
    if (evidence.doubtful.isNotEmpty()) ArtworkNote(stringResource(R.string.online_metadata_batch_unclear, signalsText(evidence.doubtful)))
    if (evidence.conflicting.isNotEmpty()) {
        Text(
            stringResource(R.string.online_metadata_batch_differs, signalsText(evidence.conflicting)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }
    if (evidence.mayNotBeAudio) ArtworkNote(stringResource(R.string.online_metadata_batch_warn_not_audio))
}

@Composable
private fun signalsText(signals: Set<OnlineMatchSignal>): String = signals.map { stringResource(signalRes(it)) }.joinToString(", ")

// --- Choosing a track ---------------------------------------------------------------------------------------------

/** Every track of the release for one song: what resembles it first, and then all others in their order. */
private fun LazyListScope.places(panes: BatchPanes, group: OnlinePlanGroup, match: OnlineFileMatch, onTaken: (TakenPlace) -> Unit) {
    val matching = group.foundMatching ?: return
    val file = match.target.referenceKey
    val holders = matching.files.mapNotNull { other -> other.mapping?.let { it.track to other.target } }.toMap()
    val closest = match.assessment.candidates
    val listed = closest.mapTo(HashSet()) { it.occurrence.track.id }
    val others = matching.places.filter { it.track.id !in listed }
    val card: @Composable (MusicBrainzTrackOccurrence, OnlineTrackEvidence?) -> Unit = { occurrence, evidence ->
        val track = occurrence.track.id
        val holder = holders[track]?.takeIf { it.referenceKey != file }
        ChoiceCard(
            selected = match.mapping?.track == track,
            enabled = panes.state.canEdit,
            onClick = {
                if (holder != null) {
                    // Never taken from the other song unasked.
                    onTaken(TakenPlace(holder.referenceKey, file, track))
                } else {
                    panes.act { assign(group.id, file, track) }
                    panes.move { it.copy(choosing = null) }
                }
            },
            modifier = Modifier.testTag(onlineMetadataBatchPlaceTag(track))
        ) {
            PlaceSummary(occurrence)
            evidence?.let { EvidenceNotes(it) }
            if (holder != null) {
                Text(
                    stringResource(R.string.online_metadata_batch_taken_by, localTitle(holder)),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
        }
    }
    back(R.string.online_metadata_batch_back_to_matches, true) { panes.move { it.copy(choosing = null) } }
    item(key = "song") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.online_metadata_batch_choose_track_for), style = MaterialTheme.typography.labelLarge)
            LocalSong(match.target, panes.state.songs[file])
        }
    }
    if (closest.isNotEmpty()) {
        item(key = "closest") { SectionTitle(stringResource(R.string.online_metadata_batch_closest_tracks)) }
        items(closest, key = { "place/${it.occurrence.track.id.value}" }, contentType = { "place" }) { card(it.occurrence, it) }
    }
    if (others.isNotEmpty()) {
        item(key = "others") { SectionTitle(stringResource(R.string.online_metadata_batch_other_tracks)) }
        items(others, key = { "place/${it.track.id.value}" }, contentType = { "place" }) { card(it, null) }
    }
}

/** Gives a track to another song only as the explicit decision for these two. */
@Composable
private fun TakenPlaceDialog(occupant: String, onKeep: () -> Unit, onTake: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.online_metadata_batch_taken_title)) },
        text = { Text(stringResource(R.string.online_metadata_batch_taken_body, occupant), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            TextButton(onClick = onTake, modifier = Modifier.testTag(OnlineMetadataBatchTakeTag)) {
                Text(stringResource(R.string.online_metadata_batch_take))
            }
        },
        dismissButton = { TextButton(onClick = onKeep) { Text(stringResource(R.string.album_artwork_cancel)) } }
    )
}

// --- Selecting values -----------------------------------------------------------------------------------------------

private fun LazyListScope.comparison(panes: BatchPanes, group: OnlinePlanGroup) {
    val state = panes.state
    back(R.string.online_metadata_batch_back_to_matches, state.canEdit) { panes.backToMatches(group) }
    group.selectedRelease?.let { release -> item(key = "release") { ReleaseSummary(release.release, isHeading = true) } }
    item(key = "status") { ArtworkStatusMessage(groupMessage(group, panes.state.written), OnlineMetadataStatusTag, busy = groupIsBusy(group)) }
    val plan = group.readyPlan ?: return
    val songs = panes.songs.filter { it.plan.groupId == group.id }
    if (plan.mayDivideAlbum) item(key = "divided") { ArtworkNote(stringResource(R.string.online_metadata_batch_may_divide)) }
    if (songs.isNotEmpty()) {
        item(key = "shortcuts") {
            BatchShortcuts(
                pluralStringResource(R.plurals.online_metadata_batch_scope_album, songs.size, songs.size),
                "album", songs, state.canEdit, panes.act
            )
        }
    }
    songs.forEachIndexed { index, song ->
        val isExpanded = song.key in panes.position.expanded
        item(key = "song/${song.key}", contentType = "song") { SongCard(panes, song, index, isExpanded) }
        if (isExpanded) {
            item(key = "fields/${song.key}", contentType = "fields") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.online_metadata_batch_scope_song, localTitle(song.entry.target)),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.semantics { heading() }
                    )
                    FieldShortcuts("song", setOf(song.key), remember(song) { usefulShortcuts(listOf(song)) }, state.canEdit, panes.act)
                    if (remember(song) { song.leavesChoicesToTheUser }) ArtworkNote(stringResource(R.string.online_metadata_select_left_to_user))
                    leadingTagRes(song.comparison.leadingTag)?.let { ArtworkNote(stringResource(it)) }
                }
            }
            items(song.comparison.fields, key = { "field/${it.field.name}/${song.key}" }, contentType = { "field" }) { field ->
                FieldCard(field, song.comparison, state.canEdit, panes.isWide) { proposal, selected ->
                    panes.act { setSelected(song.key, proposal, selected) }
                }
            }
        }
    }
    leftOut(panes, group, withoutTrack = plan.entries.filter { it.comparison == null }.mapTo(HashSet()) { it.target.referenceKey })
}

/** Whether a song is included, and what would be written to it, in a few lines. Everything else only when asked for. */
@Composable
private fun SongCard(panes: BatchPanes, song: OnlineMetadataBatchSong, index: Int, isExpanded: Boolean) {
    val title = localTitle(song.entry.target)
    BatchCard {
        ArtworkCheckboxRow(
            checked = song.isIncluded,
            onCheckedChange = { included -> panes.act { setIncluded(setOf(song.key), included) } },
            enabled = panes.state.canEdit,
            modifier = Modifier.testTag(onlineMetadataBatchSongTag(index))
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                song.entry.mapping?.let { ArtworkNote(trackPlaceText(it.occurrence)) }
                Text(decisionText(song), style = MaterialTheme.typography.bodyMedium)
            }
        }
        song.entry.warnings.mapNotNull { matchWarningRes(it) }.forEach { ArtworkNote(stringResource(it)) }
        val label = if (isExpanded) R.string.metadata_hide_details else R.string.metadata_show_details
        SongButton(label, title, enabled = true, onlineMetadataBatchDetailsTag(index)) {
            panes.move { it.copy(expanded = if (isExpanded) it.expanded - song.key else it.expanded + song.key) }
        }
    }
}

@Composable
private fun decisionText(song: OnlineMetadataBatchSong): String {
    val fields = song.comparison.selected.map { stringResource(fieldRes(it.field)) }.joinToString(", ")
    return when (songDecision(song)) {
        OnlineMetadataSongDecision.NOTHING_AVAILABLE -> stringResource(R.string.online_metadata_batch_song_nothing)
        OnlineMetadataSongDecision.NOTHING_SELECTED ->
            pluralStringResource(R.plurals.online_metadata_batch_song_available, song.availableFields, song.availableFields)
        OnlineMetadataSongDecision.ONLY_INCLUDED -> stringResource(R.string.online_metadata_batch_song_only_included)
        OnlineMetadataSongDecision.ONLY_SELECTED -> stringResource(R.string.online_metadata_batch_song_only_selected, fields)
        OnlineMetadataSongDecision.WRITTEN -> stringResource(R.string.online_metadata_batch_song_written, fields)
    }
}
