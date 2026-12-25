package io.github.rsgarrido.sazanami.ui.tageditor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.MetadataWritePhase
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchAccess
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchAcknowledgement
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchAlbum
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchFile
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchItem
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchProgress
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchReport
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchState
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatchDecision
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatchView
import io.github.rsgarrido.sazanami.ui.library.ArtistPictureMessage
import io.github.rsgarrido.sazanami.ui.library.ArtworkCheckboxRow
import io.github.rsgarrido.sazanami.ui.library.ArtworkNote
import io.github.rsgarrido.sazanami.ui.library.ArtworkStatusMessage
import io.github.rsgarrido.sazanami.ui.library.DevelopmentNotice
import io.github.rsgarrido.sazanami.ui.library.ReleaseSummary

internal const val OnlineMetadataBatchReviewTag = "online_metadata_batch_review"
internal const val OnlineMetadataBatchConfirmTag = "online_metadata_batch_confirm"
internal const val OnlineMetadataBatchDeclineTag = "online_metadata_batch_decline"
internal const val OnlineMetadataBatchRunTag = "online_metadata_batch_run"
internal const val OnlineMetadataBatchProgressTag = "online_metadata_batch_progress"
internal const val OnlineMetadataBatchRunStatusTag = "online_metadata_batch_run_status"
internal const val OnlineMetadataBatchLibraryTag = "online_metadata_batch_library"
internal const val OnlineMetadataBatchStopTag = "online_metadata_batch_stop"
internal const val OnlineMetadataBatchRetryRefreshTag = "online_metadata_batch_retry_refresh"
internal const val OnlineMetadataBatchDoneTag = "online_metadata_batch_done"
internal const val OnlineMetadataBatchBackTag = "online_metadata_batch_back_to_songs"
internal fun onlineMetadataBatchAcknowledgeTag(acknowledgement: OnlineMetadataBatchAcknowledgement) =
    "online_metadata_batch_accept_${acknowledgement.name.lowercase()}"
internal fun onlineMetadataBatchResultTag(outcome: OnlineMetadataBatchOutcome) =
    "online_metadata_batch_result_${outcome.name.lowercase()}"

// --- Review -----------------------------------------------------------------------------------------------------

/**
 * The explicit decision to write exactly the reviewed values into exactly these files. What has to be
 * accepted on its own comes first, so that no list is too long to find it, and nothing is accepted
 * beforehand. No access to any file is asked for before the confirmation.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BatchReviewPane(panes: BatchPanes, confirming: OnlineMetadataBatchDecision.Confirming, modifier: Modifier) {
    val review = confirming.review
    val files = review.items.size
    Column(modifier) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().testTag(OnlineMetadataBatchReviewTag),
            contentPadding = PanePadding,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (panes.developmentNoticeRes != null) {
                item(key = "notice") { DevelopmentNotice(panes.developmentNoticeRes, OnlineMetadataSyntheticNoticeTag) }
            }
            item(key = "summary") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        pluralStringResource(R.plurals.online_metadata_batch_review_title, files, files),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() }
                    )
                    val changes = remember(review) { review.items.sumOf { it.changes.size } }
                    Text(
                        pluralStringResource(R.plurals.song_count, files, files) + " · " +
                            pluralStringResource(R.plurals.online_metadata_batch_changes, changes, changes) + " · " +
                            pluralStringResource(R.plurals.online_metadata_batch_albums, review.albums.size, review.albums.size),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(stringResource(R.string.online_metadata_batch_review_body))
                    Text(stringResource(R.string.online_metadata_batch_review_no_undo))
                    if (review.items.any { it.needsAccess }) ArtworkNote(stringResource(R.string.online_metadata_batch_review_access))
                }
            }
            if (review.required.isNotEmpty()) {
                item(key = "required") {
                    Column {
                        SectionTitle(stringResource(R.string.online_metadata_review_confirm_each))
                        OnlineMetadataBatchAcknowledgement.entries.filter { it in review.required }.forEach { acknowledgement ->
                            ArtworkCheckboxRow(
                                checked = acknowledgement in confirming.accepted,
                                onCheckedChange = { panes.act { acknowledge(review, acknowledgement, it) } },
                                modifier = Modifier.testTag(onlineMetadataBatchAcknowledgeTag(acknowledgement))
                            ) { Text(stringResource(acknowledgementRes(acknowledgement))) }
                        }
                    }
                }
            }
            review.albums.forEach { album ->
                item(key = "album/${album.plan.groupId}", contentType = "album") {
                    ReviewedAlbum(panes.groups.firstOrNull { it.id == album.plan.groupId }?.let { groupName(it) }, album)
                }
                items(album.items, key = { "file/${it.key}" }, contentType = { "file" }) {
                    ReviewedFile(it, sharesTrack = it.key in review.sharingTrack)
                }
            }
        }
        HorizontalDivider()
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ArtworkStatusMessage(decisionMessage(panes.state), OnlineMetadataBatchDecisionTag)
            if (!confirming.canConfirm) ArtworkNote(stringResource(R.string.online_metadata_batch_confirm_missing))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { panes.act { confirm(review) } },
                    enabled = confirming.canConfirm,
                    modifier = Modifier.testTag(OnlineMetadataBatchConfirmTag)
                ) { Text(pluralStringResource(R.plurals.online_metadata_batch_confirm, files, files)) }
                OutlinedButton(onClick = { panes.act { dismiss(review) } }, modifier = Modifier.testTag(OnlineMetadataBatchDeclineTag)) {
                    Text(stringResource(R.string.online_metadata_batch_back_to_selection))
                }
            }
        }
    }
}

/** The release that was chosen for an album, and what of the album it does not reach. */
@Composable
private fun ReviewedAlbum(name: String?, album: OnlineMetadataBatchAlbum) {
    val plan = album.plan
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle(name ?: plan.release.title)
        Text(stringResource(R.string.online_metadata_review_release), style = MaterialTheme.typography.labelLarge)
        ReleaseSummary(plan.release)
        if (album.mayBeDivided) {
            Text(
                stringResource(R.string.online_metadata_batch_review_divided),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
        }
        if (album.leftOut > 0) ArtworkNote(pluralStringResource(R.plurals.online_metadata_batch_review_left_out, album.leftOut, album.leftOut))
        if (!plan.coversAlbum) ArtworkNote(stringResource(R.string.online_metadata_batch_review_part))
        if (plan.unfilledPlaces > 0) {
            ArtworkNote(pluralStringResource(R.plurals.online_metadata_batch_free_places, plan.unfilledPlaces, plan.unfilledPlaces))
        }
        if (plan.mayBeIncomplete) ArtworkNote(stringResource(R.string.online_metadata_batch_tracks_incomplete))
    }
}

/** One file with its track, the exact values before and after, and what stays. */
@Composable
private fun ReviewedFile(item: OnlineMetadataBatchItem, sharesTrack: Boolean) {
    BatchCard {
        SectionTitle(songName(item.song))
        ArtworkNote(stringResource(R.string.online_metadata_review_file, item.song.filePath))
        Text(stringResource(R.string.online_metadata_batch_review_track), style = MaterialTheme.typography.labelLarge)
        PlaceSummary(item.mapping.occurrence)
        if (sharesTrack) {
            Text(
                stringResource(R.string.online_metadata_batch_review_repeated),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
        }
        EvidenceNotes(item.mapping.evidence)
        if (!item.mapping.isChosen) ArtworkNote(stringResource(R.string.online_metadata_batch_warn_suggested))
        Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item.changes.forEach { ReviewedChange(it) }
        }
        leadingTagRes(item.comparison.leadingTag)?.let { ArtworkNote(stringResource(it)) }
        if (item.comparison.regroupingChanges.isNotEmpty()) ArtworkNote(stringResource(R.string.online_metadata_batch_warn_album))
        if (item.comparison.artistChanges.isNotEmpty()) ArtworkNote(stringResource(R.string.online_metadata_batch_warn_artist))
        if (item.retained.isNotEmpty()) {
            ArtworkNote(
                stringResource(
                    R.string.online_metadata_batch_review_retained,
                    item.retained.map { stringResource(fieldRes(it.field)) }.joinToString(", ")
                )
            )
        }
    }
}

// --- The batch -----------------------------------------------------------------------------------------------------

/** From the confirmation to what became of every file. It needs neither the search nor online access. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BatchRunPane(
    view: OnlineMetadataBatchView,
    developmentNoticeRes: Int?,
    actions: OnlineMetadataBatchActions,
    onClose: () -> Unit,
    modifier: Modifier
) {
    val batch = view.batch
    Column(modifier) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().testTag(OnlineMetadataBatchRunTag),
            contentPadding = PanePadding,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (developmentNoticeRes != null) {
                item(key = "notice") { DevelopmentNotice(developmentNoticeRes, OnlineMetadataSyntheticNoticeTag) }
            }
            when (batch) {
                OnlineMetadataBatchState.Idle -> Unit
                is OnlineMetadataBatchState.AwaitingAccess -> item(key = "access") { AwaitingAccess(batch.access) }
                is OnlineMetadataBatchState.Running -> item(key = "progress") { BatchProgress(batch.progress) }
                is OnlineMetadataBatchState.Ended -> results(batch.report, batch.isRefreshing, actions.onRetryRefresh)
            }
        }
        HorizontalDivider()
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (batch is OnlineMetadataBatchState.Ended) {
                if (view.session != null) {
                    Button(onClick = actions.onBackToSongs, modifier = Modifier.testTag(OnlineMetadataBatchBackTag)) {
                        Text(stringResource(R.string.online_metadata_batch_back_to_songs))
                    }
                }
                OutlinedButton(onClick = onClose, modifier = Modifier.testTag(OnlineMetadataBatchDoneTag)) {
                    Text(stringResource(R.string.online_artist_picture_done))
                }
            } else {
                OutlinedButton(
                    onClick = actions.onStop,
                    enabled = (batch as? OnlineMetadataBatchState.Running)?.progress?.isStopping != true,
                    modifier = Modifier.testTag(OnlineMetadataBatchStopTag)
                ) { Text(stringResource(R.string.online_metadata_stop)) }
                if (batch is OnlineMetadataBatchState.Running) {
                    OutlinedButton(onClick = onClose) { Text(stringResource(R.string.online_metadata_batch_hide)) }
                }
            }
        }
    }
}

@Composable
private fun AwaitingAccess(access: OnlineMetadataBatchAccess) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ArtworkStatusMessage(ArtistPictureMessage.text(R.string.online_metadata_batch_awaiting), OnlineMetadataBatchRunStatusTag, busy = true)
        if (access.groups > 1) {
            ArtworkNote(stringResource(R.string.online_metadata_batch_awaiting_group, access.group + 1, access.groups))
        }
    }
}

@Composable
private fun BatchProgress(progress: OnlineMetadataBatchProgress) {
    val count = pluralStringResource(R.plurals.online_metadata_batch_progress, progress.total, progress.completed, progress.total)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(count, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        LinearProgressIndicator(
            progress = { progress.completed.toFloat() / progress.total.coerceAtLeast(1) },
            modifier = Modifier.fillMaxWidth().testTag(OnlineMetadataBatchProgressTag).semantics { contentDescription = count }
        )
        val message = progressMessage(progress)
        if (progress.isStopping || progress.phase == MetadataWritePhase.PUBLISHING) {
            ArtworkStatusMessage(message, OnlineMetadataBatchRunStatusTag, busy = true)
        } else {
            // It changes with every file, so it is not announced each time.
            Text(
                stringResource(message.res),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag(OnlineMetadataBatchRunStatusTag)
            )
        }
        progress.current?.let { ArtworkNote(stringResource(R.string.online_metadata_review_song, songName(it))) }
        OutcomeCounts(progress.outcomes)
        ArtworkNote(stringResource(R.string.online_metadata_batch_goes_on))
    }
}

@Composable
private fun OutcomeCounts(outcomes: Map<OnlineMetadataBatchOutcome, Int>) {
    OnlineMetadataBatchOutcome.entries.forEach { outcome ->
        val count = outcomes[outcome] ?: return@forEach
        Text(
            stringResource(R.string.online_metadata_batch_outcome_count, stringResource(batchOutcomeRes(outcome)), count),
            style = MaterialTheme.typography.bodyMedium,
            color = if (outcome.isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag(onlineMetadataBatchResultTag(outcome))
        )
    }
}

/** What became of the files, then how the library followed, which says nothing against any of them, then every file by itself. */
private fun LazyListScope.results(report: OnlineMetadataBatchReport, isRefreshing: Boolean, onRetryRefresh: () -> Unit) {
    item(key = "result") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(resultTitleRes(report)),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.testTag(OnlineMetadataBatchRunStatusTag).semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                }
            )
            stopRes(report.stop)?.let { Text(stringResource(it)) }
            OutcomeCounts(report.outcomes)
            if (OnlineMetadataBatchOutcome.RECOVERY_REQUIRED in report.outcomes) {
                ArtworkNote(stringResource(R.string.online_metadata_batch_recovery_note))
            }
        }
    }
    val library = publicationRes(report)
    if (library != null || isRefreshing) {
        item(key = "library") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle(stringResource(R.string.online_metadata_batch_library))
                val message = if (isRefreshing) R.string.online_metadata_batch_publishing else library
                ArtworkStatusMessage(
                    message?.let { ArtistPictureMessage.text(it, error = !isRefreshing && report.publication.isIncomplete) },
                    OnlineMetadataBatchLibraryTag,
                    busy = isRefreshing
                )
                if (report.publication.isIncomplete && !isRefreshing) {
                    OutlinedButton(onClick = onRetryRefresh, modifier = Modifier.testTag(OnlineMetadataBatchRetryRefreshTag)) {
                        Text(stringResource(R.string.metadata_retry_refresh))
                    }
                }
            }
        }
    }
    item(key = "files") { SectionTitle(stringResource(R.string.online_metadata_batch_every_file)) }
    // What needs the user's attention first, and otherwise in the order of the review.
    items(report.files.sortedByDescending { it.outcome.isProblem }, key = { "file/${it.song.membershipKey()}" }, contentType = { "file" }) {
        FileResult(it)
    }
}

@Composable
private fun FileResult(file: OnlineMetadataBatchFile) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(songName(file.song), style = MaterialTheme.typography.bodyLarge)
        Text(
            stringResource(batchOutcomeRes(file.outcome)),
            style = MaterialTheme.typography.bodySmall,
            color = if (file.outcome.isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
