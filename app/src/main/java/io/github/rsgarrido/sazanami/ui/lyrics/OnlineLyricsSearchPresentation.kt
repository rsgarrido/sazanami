package io.github.rsgarrido.sazanami.ui.lyrics

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.lyrics.LyricsEditError
import io.github.rsgarrido.sazanami.lyrics.LyricsSource
import io.github.rsgarrido.sazanami.online.lyrics.LrclibProvider
import io.github.rsgarrido.sazanami.online.lyrics.LrclibQueryProblem
import io.github.rsgarrido.sazanami.online.lyrics.LrclibSearchQuery
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsAssessment
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsAvailability
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsDurationAgreement
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFailureReason
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFormat
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchLevel
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchNote
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparationProblem
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsRecordingVersion
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsDisplayedSource
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsExistingLyrics
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWriteProblem
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWriteStatus
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsOverrideRemoval
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsOrigin
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsQuery
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSaveOutcome
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSaveProblem
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSearchFailureKind
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSearchParameters
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSearchStatus
import java.util.Locale
import kotlin.math.abs

/**
 * Pure presentation rules for the online lyrics search interface: which layout to use and which
 * message describes each state. Nothing here reads raw provider data such as URLs, bodies or
 * exception messages; every message is a fixed, localized resource.
 */
internal enum class OnlineLyricsSearchLayout {
    /** Full-screen, one pane at a time: results, then the preview. */
    COMPACT,
    /** A bounded surface, one pane at a time. */
    MEDIUM,
    /** A bounded surface with results and preview side by side. */
    EXPANDED
}

internal fun onlineLyricsSearchLayout(widthDp: Float, heightDp: Float, fontScale: Float): OnlineLyricsSearchLayout {
    val scale = fontScale.coerceAtLeast(1f)
    return when {
        widthDp >= 840f * scale && heightDp >= 480f -> OnlineLyricsSearchLayout.EXPANDED
        widthDp >= 600f * scale -> OnlineLyricsSearchLayout.MEDIUM
        else -> OnlineLyricsSearchLayout.COMPACT
    }
}

/** The editable fields of one search; what the user typed, never derived from files. */
internal data class OnlineLyricsSearchFields(val title: String, val artist: String, val album: String) {
    val canSearch: Boolean get() = title.isNotBlank()

    /** The normal search: one structured request with the fields that are filled in. */
    fun query(): OnlineLyricsQuery = OnlineLyricsQuery.Search(
        LrclibSearchQuery.Fields(title.trim(), artist.trim().ifEmpty { null }, album.trim().ifEmpty { null })
    )

    /** One broader free-text request, sent only when the user asks for it. */
    fun broaderQuery(): OnlineLyricsQuery =
        OnlineLyricsQuery.keywords(listOf(title, artist).map(String::trim).filter(String::isNotEmpty).joinToString(" "))

    companion object {
        fun from(parameters: OnlineLyricsSearchParameters) =
            OnlineLyricsSearchFields(parameters.title.orEmpty(), parameters.artist.orEmpty(), parameters.album.orEmpty())
    }
}

/** A localized message: a string, or a plural with its quantity, plus format arguments. */
internal data class OnlineLyricsMessage(
    @StringRes val res: Int = 0,
    val args: List<Any> = emptyList(),
    @PluralsRes val plural: Int = 0,
    val quantity: Int = 0,
    val error: Boolean = false
)

internal fun searchStatusMessage(status: OnlineLyricsSearchStatus, provider: String): OnlineLyricsMessage? = when (status) {
    OnlineLyricsSearchStatus.Idle -> OnlineLyricsMessage(R.string.online_lyrics_idle)
    is OnlineLyricsSearchStatus.Searching -> OnlineLyricsMessage(R.string.online_lyrics_searching, listOf(provider))
    is OnlineLyricsSearchStatus.Cancelled -> OnlineLyricsMessage(R.string.online_lyrics_cancelled)
    is OnlineLyricsSearchStatus.NoResults -> OnlineLyricsMessage(R.string.online_lyrics_no_results)
    is OnlineLyricsSearchStatus.Results -> OnlineLyricsMessage(
        plural = R.plurals.online_lyrics_results, quantity = status.results.size, args = listOf(status.results.size)
    )
    is OnlineLyricsSearchStatus.InvalidRequest -> OnlineLyricsMessage(queryProblemMessage(status.problem), error = true)
    is OnlineLyricsSearchStatus.NotAuthorized -> OnlineLyricsMessage(R.string.online_lyrics_not_authorized, error = true)
    is OnlineLyricsSearchStatus.Failed -> failureMessage(status, provider)
}

internal fun queryProblemMessage(problem: LrclibQueryProblem): Int = when (problem) {
    LrclibQueryProblem.MISSING_TRACK_NAME -> R.string.online_lyrics_problem_title
    LrclibQueryProblem.MISSING_ARTIST_NAME -> R.string.online_lyrics_problem_artist
    LrclibQueryProblem.MISSING_SEARCH_TEXT -> R.string.online_lyrics_problem_text
    LrclibQueryProblem.TEXT_TOO_LONG -> R.string.online_lyrics_problem_too_long
    LrclibQueryProblem.INVALID_CHARACTERS -> R.string.online_lyrics_problem_characters
    LrclibQueryProblem.INVALID_DURATION -> R.string.online_lyrics_problem_duration
}

private fun failureMessage(status: OnlineLyricsSearchStatus.Failed, provider: String): OnlineLyricsMessage {
    val reason = status.failure?.reason
    return when (status.kind) {
        OnlineLyricsSearchFailureKind.NETWORK_RESTRICTED -> OnlineLyricsMessage(
            if (reason == OnlineLyricsFailureReason.OFFLINE) R.string.online_lyrics_offline else R.string.online_lyrics_metered,
            error = true
        )
        OnlineLyricsSearchFailureKind.PROVIDER_COOLDOWN -> {
            // Computed once, when the failure is shown: nothing polls until the wait is over.
            val minutes = status.failure?.retryAfter?.delayMillis?.let { ((it + 59_999L) / 60_000L).toInt().coerceAtLeast(1) }
            if (minutes != null) {
                OnlineLyricsMessage(plural = R.plurals.online_lyrics_cooldown_minutes, quantity = minutes,
                    args = listOf(provider, minutes), error = true)
            } else {
                OnlineLyricsMessage(R.string.online_lyrics_cooldown, listOf(provider), error = true)
            }
        }
        OnlineLyricsSearchFailureKind.PROVIDER_FAILURE -> OnlineLyricsMessage(
            if (reason == OnlineLyricsFailureReason.INVALID_REQUEST) R.string.online_lyrics_provider_rejected
            else R.string.online_lyrics_provider_failure,
            listOf(provider), error = true
        )
        OnlineLyricsSearchFailureKind.RESPONSE_FAILURE ->
            OnlineLyricsMessage(R.string.online_lyrics_response_failure, listOf(provider), error = true)
        OnlineLyricsSearchFailureKind.INTERNAL -> OnlineLyricsMessage(R.string.online_lyrics_internal_failure, error = true)
    }
}

/** Shown under the results when the provider's answer was incomplete. */
internal fun resultsCaveat(status: OnlineLyricsSearchStatus): Int? {
    val (skipped, truncated) = when (status) {
        is OnlineLyricsSearchStatus.Results -> status.skippedRecords to status.truncated
        is OnlineLyricsSearchStatus.NoResults -> status.skippedRecords to status.truncated
        else -> return null
    }
    return when {
        truncated -> R.string.online_lyrics_truncated
        skipped > 0 -> R.string.online_lyrics_skipped
        else -> null
    }
}

/**
 * The search form is shown in full until a search returns results; then a summary of the submitted
 * query stands in for it, so results and preview get the space. Searching, no results, an invalid
 * request and failures keep the form open for correcting the query.
 */
internal fun searchFormCollapsible(status: OnlineLyricsSearchStatus): Boolean = status is OnlineLyricsSearchStatus.Results

/** The values a submitted query carried, in field order, for the collapsed form's summary. */
internal fun querySummary(query: OnlineLyricsQuery): List<String> = when (query) {
    is OnlineLyricsQuery.Lookup -> listOfNotNull(query.query.trackName, query.query.artistName, query.query.albumName)
    is OnlineLyricsQuery.Search -> when (val search = query.query) {
        is LrclibSearchQuery.Fields -> listOfNotNull(search.trackName, search.artistName, search.albumName)
        is LrclibSearchQuery.Keywords -> listOf(search.text)
    }
}.map(String::trim).filter(String::isNotEmpty)

/** Offered after a structured search answered, when a broader one might find more. */
internal fun offersBroaderSearch(status: OnlineLyricsSearchStatus): Boolean {
    val request = when (status) {
        is OnlineLyricsSearchStatus.Results -> status.request
        is OnlineLyricsSearchStatus.NoResults -> status.request
        else -> return false
    }
    val query = request.query
    return query is OnlineLyricsQuery.Search && query.query is LrclibSearchQuery.Fields
}

internal fun matchLevelLabel(level: OnlineLyricsMatchLevel): Int = when (level) {
    OnlineLyricsMatchLevel.LIKELY -> R.string.online_lyrics_match_likely
    OnlineLyricsMatchLevel.POSSIBLE -> R.string.online_lyrics_match_possible
    OnlineLyricsMatchLevel.INSUFFICIENT_INFORMATION -> R.string.online_lyrics_match_insufficient
    OnlineLyricsMatchLevel.UNLIKELY -> R.string.online_lyrics_match_unlikely
}

/** Concise labels for what the record offers; instrumental and missing lyrics are explicit. */
internal fun availabilityLabels(assessment: OnlineLyricsAssessment): List<Int> = when (assessment.availability) {
    OnlineLyricsAvailability.INSTRUMENTAL -> listOf(R.string.online_lyrics_format_instrumental)
    OnlineLyricsAvailability.UNAVAILABLE -> listOf(R.string.online_lyrics_format_none)
    OnlineLyricsAvailability.LYRICS -> buildList {
        if (OnlineLyricsFormat.SYNCED in assessment.offeredFormats) add(R.string.online_lyrics_format_synced)
        if (OnlineLyricsFormat.PLAIN in assessment.offeredFormats) add(R.string.online_lyrics_format_plain)
    }
}

internal fun formatLabel(format: OnlineLyricsFormat): Int = when (format) {
    OnlineLyricsFormat.SYNCED -> R.string.online_lyrics_format_synced
    OnlineLyricsFormat.PLAIN -> R.string.online_lyrics_format_plain
}

/** Synchronized first when offered; only a suggestion, never applied or saved by itself. */
internal fun suggestedFormat(assessment: OnlineLyricsAssessment): OnlineLyricsFormat =
    if (OnlineLyricsFormat.SYNCED in assessment.offeredFormats) OnlineLyricsFormat.SYNCED else OnlineLyricsFormat.PLAIN

internal data class OnlineLyricsNoteText(@StringRes val res: Int, val versions: List<Int> = emptyList())

/**
 * The discrepancies worth reading for one candidate, most important first. Unknown values,
 * availability (shown as labels) and the duration (shown as its own text) are left out.
 */
internal fun discrepancyNotes(assessment: OnlineLyricsAssessment, limit: Int = Int.MAX_VALUE): List<OnlineLyricsNoteText> {
    val order = listOf(
        OnlineLyricsMatchNote.RECORDING_VERSION_DIFFERS,
        OnlineLyricsMatchNote.TITLE_DIFFERS,
        OnlineLyricsMatchNote.ARTIST_DIFFERS,
        OnlineLyricsMatchNote.ARTIST_CREDITS_DIFFER,
        OnlineLyricsMatchNote.TITLE_DETAILS_DIFFER,
        OnlineLyricsMatchNote.REMASTER_DIFFERS,
        OnlineLyricsMatchNote.ALBUM_EDITION_DIFFERS,
        OnlineLyricsMatchNote.ALBUM_DIFFERS
    )
    return order.filter { it in assessment.notes }.take(limit).map { note ->
        when (note) {
            OnlineLyricsMatchNote.RECORDING_VERSION_DIFFERS -> {
                val version = assessment.version
                val shown = (version.candidate - version.local).ifEmpty { version.local - version.candidate }
                OnlineLyricsNoteText(R.string.online_lyrics_note_version, shown.sorted().map(::versionLabel))
            }
            OnlineLyricsMatchNote.TITLE_DIFFERS -> OnlineLyricsNoteText(R.string.online_lyrics_note_title)
            OnlineLyricsMatchNote.ARTIST_DIFFERS -> OnlineLyricsNoteText(R.string.online_lyrics_note_artist)
            OnlineLyricsMatchNote.ARTIST_CREDITS_DIFFER -> OnlineLyricsNoteText(R.string.online_lyrics_note_credits)
            OnlineLyricsMatchNote.TITLE_DETAILS_DIFFER -> OnlineLyricsNoteText(R.string.online_lyrics_note_title_details)
            OnlineLyricsMatchNote.REMASTER_DIFFERS -> OnlineLyricsNoteText(R.string.online_lyrics_note_remaster)
            OnlineLyricsMatchNote.ALBUM_EDITION_DIFFERS -> OnlineLyricsNoteText(R.string.online_lyrics_note_edition)
            else -> OnlineLyricsNoteText(R.string.online_lyrics_note_album)
        }
    }
}

internal fun versionLabel(version: OnlineLyricsRecordingVersion): Int = when (version) {
    OnlineLyricsRecordingVersion.LIVE -> R.string.online_lyrics_version_live
    OnlineLyricsRecordingVersion.ACOUSTIC -> R.string.online_lyrics_version_acoustic
    OnlineLyricsRecordingVersion.INSTRUMENTAL -> R.string.online_lyrics_version_instrumental
    OnlineLyricsRecordingVersion.REMIX -> R.string.online_lyrics_version_remix
    OnlineLyricsRecordingVersion.EDIT -> R.string.online_lyrics_version_edit
    OnlineLyricsRecordingVersion.EXTENDED -> R.string.online_lyrics_version_extended
    OnlineLyricsRecordingVersion.DEMO -> R.string.online_lyrics_version_demo
    OnlineLyricsRecordingVersion.REMASTER -> R.string.online_lyrics_version_remaster
    OnlineLyricsRecordingVersion.ALTERNATE -> R.string.online_lyrics_version_alternate
}

/** Duration as m:ss (or h:mm:ss) with the locale's digits. */
internal fun formatLyricsDuration(millis: Long, locale: Locale): String {
    val total = (millis + 500L) / 1000L
    val hours = total / 3600L
    val minutes = total % 3600L / 60L
    val seconds = total % 60L
    return if (hours > 0) {
        String.format(locale, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(locale, "%d:%02d", minutes, seconds)
    }
}

/**
 * A meaningful duration difference, as a plural resource and its whole seconds; null when the
 * durations agree closely or either is unknown.
 */
internal fun durationDifference(assessment: OnlineLyricsAssessment): Pair<Int, Int>? {
    val comparison = assessment.duration
    val seconds = comparison.differenceSeconds ?: return null
    if (comparison.agreement == OnlineLyricsDurationAgreement.STRONG || comparison.agreement == OnlineLyricsDurationAgreement.UNKNOWN) {
        return null
    }
    val amount = abs(seconds).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    return (if (seconds > 0) R.plurals.online_lyrics_seconds_longer else R.plurals.online_lyrics_seconds_shorter) to amount
}

internal fun preparationProblemMessage(problem: OnlineLyricsPreparationProblem): Int = when (problem) {
    OnlineLyricsPreparationProblem.INSTRUMENTAL -> R.string.online_lyrics_preview_instrumental
    OnlineLyricsPreparationProblem.LYRICS_UNAVAILABLE -> R.string.online_lyrics_preview_unavailable
    OnlineLyricsPreparationProblem.FORMAT_UNAVAILABLE -> R.string.online_lyrics_preview_format_unavailable
    OnlineLyricsPreparationProblem.EMPTY -> R.string.online_lyrics_preview_empty
    OnlineLyricsPreparationProblem.NOT_SYNCHRONIZED -> R.string.online_lyrics_preview_not_synced
    OnlineLyricsPreparationProblem.UNEXPECTED_TIMING -> R.string.online_lyrics_preview_unexpected_timing
    OnlineLyricsPreparationProblem.TOO_LARGE -> R.string.online_lyrics_preview_too_large
    OnlineLyricsPreparationProblem.INVALID_CHARACTERS,
    OnlineLyricsPreparationProblem.INVALID_OFFSET -> R.string.online_lyrics_preview_invalid
}

/** Where the lyrics the app currently shows come from, with the provider of saved online lyrics. */
internal fun currentSourceLabel(existing: OnlineLyricsExistingLyrics.Present): OnlineLyricsMessage {
    val origin = existing.savedOrigin
    return when (val source = existing.lyrics.source) {
        is LyricsSource.Embedded -> OnlineLyricsMessage(R.string.online_lyrics_current_embedded)
        is LyricsSource.LocalSidecar -> OnlineLyricsMessage(R.string.online_lyrics_current_file, listOf(source.displayName))
        is LyricsSource.LocalOverride -> when (origin?.providerId) {
            null -> OnlineLyricsMessage(R.string.online_lyrics_current_saved)
            OnlineLyricsOrigin.SYNTHETIC_PROVIDER_ID -> OnlineLyricsMessage(R.string.online_lyrics_current_saved_synthetic)
            // Restored copies keep the provider but not the record; neither is needed here.
            else -> OnlineLyricsMessage(R.string.online_lyrics_current_saved_from, listOf(providerName(origin.providerId)))
        }
    }
}

private fun providerName(providerId: String): String = when (providerId) {
    LrclibProvider.ID -> LrclibProvider.DISPLAY_NAME
    else -> providerId
}

internal fun saveOutcomeMessage(outcome: OnlineLyricsSaveOutcome): OnlineLyricsMessage? = when (outcome) {
    is OnlineLyricsSaveOutcome.ConfirmationRequired -> null
    is OnlineLyricsSaveOutcome.Saved -> OnlineLyricsMessage(R.string.online_lyrics_saved)
    is OnlineLyricsSaveOutcome.NotSaved -> OnlineLyricsMessage(
        when (outcome.problem) {
            OnlineLyricsSaveProblem.CANCELLED -> R.string.online_lyrics_save_cancelled
            OnlineLyricsSaveProblem.LOCAL_LYRICS_CHANGED -> R.string.online_lyrics_save_changed
            OnlineLyricsSaveProblem.LOCAL_LYRICS_UNREADABLE -> R.string.online_lyrics_save_unreadable
            OnlineLyricsSaveProblem.TARGET_MISSING -> R.string.online_lyrics_save_missing
            OnlineLyricsSaveProblem.TARGET_AMBIGUOUS -> R.string.online_lyrics_save_ambiguous
            OnlineLyricsSaveProblem.NOT_AUTHORIZED -> R.string.online_lyrics_save_not_authorized
            OnlineLyricsSaveProblem.STALE_CONFIRMATION -> R.string.online_lyrics_save_stale
            OnlineLyricsSaveProblem.STORAGE_REJECTED ->
                if (outcome.storageError == LyricsEditError.TOO_LARGE) R.string.online_lyrics_save_too_large
                else R.string.online_lyrics_save_failed
            OnlineLyricsSaveProblem.NO_SESSION,
            OnlineLyricsSaveProblem.NO_SELECTION,
            OnlineLyricsSaveProblem.NOT_SAVEABLE,
            OnlineLyricsSaveProblem.SAVE_IN_PROGRESS -> R.string.online_lyrics_save_not_saveable
        },
        error = outcome.problem != OnlineLyricsSaveProblem.CANCELLED
    )
}

/** The save failed because local lyrics changed: the user reviews them instead of overwriting. */
internal fun saveNeedsReview(outcome: OnlineLyricsSaveOutcome?): Boolean =
    outcome is OnlineLyricsSaveOutcome.NotSaved && outcome.problem == OnlineLyricsSaveProblem.LOCAL_LYRICS_CHANGED

/** A file write is being checked, authorized or written: no second request, no format change. */
internal fun fileWriteBusy(status: OnlineLyricsFileWriteStatus): Boolean =
    status == OnlineLyricsFileWriteStatus.Checking || status == OnlineLyricsFileWriteStatus.Writing ||
        status is OnlineLyricsFileWriteStatus.AwaitingPermission ||
        status is OnlineLyricsFileWriteStatus.ConfirmationRequired

/** The progress text while [fileWriteBusy] (but not while the confirmation is shown). */
internal fun fileWriteProgressMessage(status: OnlineLyricsFileWriteStatus): Int? = when (status) {
    OnlineLyricsFileWriteStatus.Checking -> R.string.online_lyrics_write_checking
    is OnlineLyricsFileWriteStatus.AwaitingPermission -> R.string.online_lyrics_write_waiting_permission
    OnlineLyricsFileWriteStatus.Writing -> R.string.online_lyrics_write_writing
    else -> null
}

/**
 * The outcome of a file write. After a verified write, the message also says which lyrics the
 * app shows, so a write is never presented as making the embedded lyrics active when a saved
 * override or external lyrics file still takes precedence.
 */
internal fun fileWriteOutcomeMessages(status: OnlineLyricsFileWriteStatus): List<OnlineLyricsMessage> = when (status) {
    is OnlineLyricsFileWriteStatus.Written -> {
        val written = status.written
        listOfNotNull(
            OnlineLyricsMessage(if (written.changed) R.string.online_lyrics_write_done else R.string.online_lyrics_write_already),
            displayedAfterWrite(written.displayed)?.let(::OnlineLyricsMessage),
            overrideRemovalMessage(written.removal)
        )
    }
    is OnlineLyricsFileWriteStatus.NotWritten -> listOf(
        OnlineLyricsMessage(fileWriteProblemMessage(status.problem), error = status.problem != OnlineLyricsFileWriteProblem.CANCELLED)
    )
    is OnlineLyricsFileWriteStatus.Restored -> listOf(
        OnlineLyricsMessage(
            if (status.verificationFailed) R.string.online_lyrics_write_restored_unverified else R.string.online_lyrics_write_restored,
            error = true
        )
    )
    OnlineLyricsFileWriteStatus.RecoveryFailed -> listOf(OnlineLyricsMessage(R.string.online_lyrics_write_recovery_failed, error = true))
    else -> emptyList()
}

internal fun displayedAfterWrite(displayed: OnlineLyricsDisplayedSource): Int? = when (displayed) {
    OnlineLyricsDisplayedSource.APP_MANAGED -> R.string.online_lyrics_write_shown_app_managed
    OnlineLyricsDisplayedSource.EXTERNAL_FILE -> R.string.online_lyrics_write_shown_external
    OnlineLyricsDisplayedSource.EMBEDDED -> R.string.online_lyrics_write_shown_embedded
    OnlineLyricsDisplayedSource.UNKNOWN -> null
}

private fun overrideRemovalMessage(removal: OnlineLyricsOverrideRemoval): OnlineLyricsMessage? = when (removal) {
    OnlineLyricsOverrideRemoval.Removing -> OnlineLyricsMessage(R.string.online_lyrics_remove_override_removing)
    is OnlineLyricsOverrideRemoval.Removed -> OnlineLyricsMessage(R.string.online_lyrics_remove_override_done)
    is OnlineLyricsOverrideRemoval.NotRemoved -> OnlineLyricsMessage(
        if (removal.changed) R.string.online_lyrics_remove_override_changed else R.string.online_lyrics_remove_override_failed,
        error = true
    )
    else -> null
}

internal fun fileWriteProblemMessage(problem: OnlineLyricsFileWriteProblem): Int = when (problem) {
    OnlineLyricsFileWriteProblem.NOT_WRITABLE -> R.string.online_lyrics_write_not_writable
    OnlineLyricsFileWriteProblem.STALE_CONFIRMATION -> R.string.online_lyrics_write_stale
    OnlineLyricsFileWriteProblem.NOT_AUTHORIZED -> R.string.online_lyrics_write_not_authorized
    OnlineLyricsFileWriteProblem.PERMISSION_DENIED -> R.string.online_lyrics_write_permission_denied
    OnlineLyricsFileWriteProblem.UNSUPPORTED_FORMAT -> R.string.online_lyrics_write_unsupported
    OnlineLyricsFileWriteProblem.EXTENSION_MISMATCH -> R.string.online_lyrics_write_extension_mismatch
    OnlineLyricsFileWriteProblem.UNREADABLE_METADATA -> R.string.online_lyrics_write_unreadable
    OnlineLyricsFileWriteProblem.UNREADABLE_PICTURE -> R.string.online_lyrics_write_unreadable_picture
    OnlineLyricsFileWriteProblem.UNSUPPORTED_EXISTING_LYRICS -> R.string.online_lyrics_write_unsupported_existing
    OnlineLyricsFileWriteProblem.AMBIGUOUS_EXISTING_LYRICS -> R.string.online_lyrics_write_ambiguous
    OnlineLyricsFileWriteProblem.FILE_UNAVAILABLE -> R.string.online_lyrics_write_unavailable
    OnlineLyricsFileWriteProblem.FILE_CHANGED -> R.string.online_lyrics_write_changed
    OnlineLyricsFileWriteProblem.PLAYBACK_CONFLICT -> R.string.online_lyrics_write_playback
    OnlineLyricsFileWriteProblem.RECOVERY_PENDING -> R.string.online_lyrics_write_recovery_pending
    OnlineLyricsFileWriteProblem.WRITE_IN_PROGRESS -> R.string.online_lyrics_write_in_progress
    OnlineLyricsFileWriteProblem.CANCELLED -> R.string.online_lyrics_write_cancelled
    OnlineLyricsFileWriteProblem.WRITE_FAILED -> R.string.online_lyrics_write_failed
    OnlineLyricsFileWriteProblem.VERIFICATION_FAILED -> R.string.online_lyrics_write_verification_failed
}
