package io.github.rsgarrido.sazanami.online.lyricsearch

import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.lyrics.LyricsEditError
import io.github.rsgarrido.sazanami.lyrics.LyricsLookupResult
import io.github.rsgarrido.sazanami.lyrics.LyricsSource
import io.github.rsgarrido.sazanami.lyrics.SongLyricsIdentity
import io.github.rsgarrido.sazanami.lyrics.SourcedLyrics
import io.github.rsgarrido.sazanami.online.lyrics.LrclibLookupQuery
import io.github.rsgarrido.sazanami.online.lyrics.LrclibQueryProblem
import io.github.rsgarrido.sazanami.online.lyrics.LrclibRequests
import io.github.rsgarrido.sazanami.online.lyrics.LrclibSearchQuery
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsAssessment
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFailure
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFailureReason
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFormat
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparation
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsProvenance
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsText
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsTrack
import java.util.Locale

/**
 * One explicitly submitted provider request. Each submission sends exactly one request: an exact
 * lookup and a broader search are separate, deliberate choices, never chained automatically.
 */
sealed class OnlineLyricsQuery {
    class Lookup(val query: LrclibLookupQuery) : OnlineLyricsQuery() {
        override fun toString(): String = "OnlineLyricsQuery.Lookup"
    }

    class Search(val query: LrclibSearchQuery) : OnlineLyricsQuery() {
        override fun toString(): String = "OnlineLyricsQuery.Search($query)"
    }

    companion object {
        /** Free text the user typed or confirmed. */
        fun keywords(text: String): OnlineLyricsQuery = Search(LrclibSearchQuery.Keywords(text))
    }
}

/**
 * Editable search parameters prepared from the song's own tags. A value that is missing, a
 * placeholder, or that the media library may have derived from the file or folder name is left
 * empty instead, so file names, paths and other local identifiers are never suggested. Nothing
 * here sends anything: the caller submits a query built from these values explicitly.
 */
data class OnlineLyricsSearchParameters(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val durationMillis: Long? = null
) {
    /** Exact lookup; a missing title or artist is reported as a local validation outcome. */
    fun lookup(): OnlineLyricsQuery =
        OnlineLyricsQuery.Lookup(LrclibLookupQuery(title.orEmpty(), artist.orEmpty(), album, durationMillis))

    /** Structured search by fields; LRCLIB's search takes no duration. */
    fun fieldSearch(): OnlineLyricsQuery =
        OnlineLyricsQuery.Search(LrclibSearchQuery.Fields(title.orEmpty(), artist, album))

    /** Never includes music metadata. */
    override fun toString(): String =
        "OnlineLyricsSearchParameters(title=${title != null}, artist=${artist != null}, " +
            "album=${album != null}, duration=${durationMillis != null})"

    companion object {
        private val unknownTitles = setOf("unknown title", "unknown")

        /**
         * Shared storage collections MediaStore names an untagged file's album after when the file
         * sits directly inside one; never an album folder of a library organized by the user.
         */
        private val collectionFolders = setOf(
            "music", "download", "downloads", "podcasts", "ringtones", "alarms", "notifications",
            "audiobooks", "recordings", "documents", "dcim", "movies", "sdcard", "0"
        )

        /**
         * The song's own tags, minus values that are missing, placeholders, or MediaStore's known
         * fallbacks. [Song] does not record where a value came from, so only those fallbacks are
         * recognized, and never by mere equality with an arbitrary folder name:
         *
         * - Title: MediaStore uses the file name without its extension when the title tag is
         *   missing, so a title equal to the file name or its stem is treated as that fallback.
         * - Artist: MediaStore never derives an artist from a path; only placeholders are removed.
         * - Album: MediaStore uses the containing folder's name when the album tag is missing. In
         *   a Music/Artist/Album layout that name is usually the real album (self-titled albums
         *   included), so it is kept; it is removed only when the containing folder is a top-level
         *   storage collection such as Music/ or Download/.
         *
         * Only individual values are suggested, never a path, file name or URI, and the user
         * reviews and submits every search explicitly.
         */
        fun from(song: Song): OnlineLyricsSearchParameters {
            val fileName = song.displayName.ifBlank { song.filePath.substringAfterLast('/').substringAfterLast('\\') }.trim()
            val fileStem = fileName.substringBeforeLast('.', fileName).trim()
            fun fileNameFallback(value: String) = value.isNotEmpty() &&
                (value.equals(fileName, ignoreCase = true) || value.equals(fileStem, ignoreCase = true))

            val title = OnlineLyricsText.meaningfulTitle(song.title)?.trim()
                ?.takeUnless { it.isEmpty() || it.lowercase(Locale.ROOT) in unknownTitles || fileNameFallback(it) }
            val artist = OnlineLyricsText.meaningfulArtist(song.artist)?.trim()
                ?.takeUnless { it.isEmpty() }
            val collection = collectionFolderName(song)
            val album = OnlineLyricsText.meaningfulAlbum(song.album)?.trim()
                ?.takeUnless { it.isEmpty() || (collection != null && it.equals(collection, ignoreCase = true)) }
            val seconds = (song.duration + 500L) / 1000L
            val duration = song.duration.takeIf {
                it > 0L && seconds in LrclibRequests.MIN_DURATION_SECONDS..LrclibRequests.MAX_DURATION_SECONDS
            }
            return OnlineLyricsSearchParameters(title, artist, album, duration)
        }

        /** The containing folder's name when it is a top-level storage collection; null otherwise. */
        internal fun collectionFolderName(song: Song): String? {
            val relative = song.relativePath.split('/', '\\').filter(String::isNotBlank)
            val folder = relative.lastOrNull()
                ?: song.folderPath.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').trim().takeIf(String::isNotEmpty)
                ?: return null
            val topLevel = relative.size == 1
            return folder.takeIf { topLevel || it.lowercase(Locale.ROOT) in collectionFolders }
        }
    }
}

/**
 * The fixed track a session searches for. Its identity is the one the lyrics editor and
 * app-managed overrides use; it never changes while the session lasts.
 */
class OnlineLyricsSessionTarget internal constructor(
    val sessionId: Long,
    val song: Song,
    val identity: SongLyricsIdentity,
    val track: OnlineLyricsTrack,
    val suggestedParameters: OnlineLyricsSearchParameters
) {
    val trackKey: String get() = identity.trackKey

    override fun toString(): String = "OnlineLyricsSessionTarget($sessionId)"
}

class OnlineLyricsSearchRequest internal constructor(
    /** Unique within the controller; results, references and confirmations are bound to it. */
    val id: Long,
    val sessionId: Long,
    val query: OnlineLyricsQuery
) {
    override fun toString(): String = "OnlineLyricsSearchRequest($id, $query)"
}

/**
 * Refers to one candidate of one search. It carries identifiers only: selecting it resolves the
 * candidate that search actually returned, and fails once that search has been superseded.
 */
class OnlineLyricsCandidateRef internal constructor(
    val searchId: Long,
    val providerId: String,
    val recordId: String
) {
    override fun equals(other: Any?): Boolean =
        other is OnlineLyricsCandidateRef && other.searchId == searchId &&
            other.providerId == providerId && other.recordId == recordId

    override fun hashCode(): Int = (searchId.hashCode() * 31 + providerId.hashCode()) * 31 + recordId.hashCode()

    override fun toString(): String = "OnlineLyricsCandidateRef($searchId, $providerId:$recordId)"
}

class OnlineLyricsResult internal constructor(
    val ref: OnlineLyricsCandidateRef,
    /** The matcher's structured assessment, including the candidate as returned. */
    val assessment: OnlineLyricsAssessment
) {
    override fun toString(): String = "OnlineLyricsResult($assessment)"
}

/** How a failed search can be explained, from the provider's actual failure reason. */
enum class OnlineLyricsSearchFailureKind {
    /** Offline, or the unmetered-only preference cannot be met. */
    NETWORK_RESTRICTED,
    /** The provider's rate limit or cooldown; nothing is retried automatically. */
    PROVIDER_COOLDOWN,
    /** The provider was unreachable, failed temporarily, or rejected the request. */
    PROVIDER_FAILURE,
    /** The response was malformed or not the documented format. */
    RESPONSE_FAILURE,
    /** The operation failed unexpectedly without a provider answer. */
    INTERNAL
}

sealed class OnlineLyricsSearchStatus {
    data object Idle : OnlineLyricsSearchStatus()

    class Searching internal constructor(val request: OnlineLyricsSearchRequest) : OnlineLyricsSearchStatus() {
        override fun toString(): String = "Searching($request)"
    }

    /** Ranked by the matcher. Nothing is selected: choosing is always explicit. */
    class Results internal constructor(
        val request: OnlineLyricsSearchRequest,
        val results: List<OnlineLyricsResult>,
        val duplicatesRemoved: Int,
        /** Records the provider returned but that were malformed and left out. */
        val skippedRecords: Int,
        /** The provider returned more records than are accepted. */
        val truncated: Boolean
    ) : OnlineLyricsSearchStatus() {
        override fun toString(): String = "Results($request, ${results.size}, skipped=$skippedRecords, truncated=$truncated)"
    }

    /** A valid answer with nothing usable: lookup not found, or an empty search. */
    class NoResults internal constructor(
        val request: OnlineLyricsSearchRequest,
        val skippedRecords: Int,
        val truncated: Boolean
    ) : OnlineLyricsSearchStatus() {
        override fun toString(): String = "NoResults($request, skipped=$skippedRecords, truncated=$truncated)"
    }

    class Cancelled internal constructor(val request: OnlineLyricsSearchRequest) : OnlineLyricsSearchStatus() {
        override fun toString(): String = "Cancelled($request)"
    }

    /** Local validation failed; nothing was sent. */
    class InvalidRequest internal constructor(
        val request: OnlineLyricsSearchRequest,
        val problem: LrclibQueryProblem
    ) : OnlineLyricsSearchStatus() {
        override fun toString(): String = "InvalidRequest($request, $problem)"
    }

    /** The lyrics feature is not authorized, or its authorization ended; results were discarded. */
    class NotAuthorized internal constructor(val request: OnlineLyricsSearchRequest?) : OnlineLyricsSearchStatus() {
        override fun toString(): String = "NotAuthorized($request)"
    }

    class Failed internal constructor(
        val request: OnlineLyricsSearchRequest,
        /** The provider failure as classified by the client; null for an unexpected failure. */
        val failure: OnlineLyricsFailure?
    ) : OnlineLyricsSearchStatus() {
        val kind: OnlineLyricsSearchFailureKind
            get() = when (failure?.reason) {
                null -> OnlineLyricsSearchFailureKind.INTERNAL
                OnlineLyricsFailureReason.OFFLINE,
                OnlineLyricsFailureReason.NETWORK_RESTRICTED -> OnlineLyricsSearchFailureKind.NETWORK_RESTRICTED
                OnlineLyricsFailureReason.RATE_LIMITED,
                OnlineLyricsFailureReason.PROVIDER_COOLDOWN -> OnlineLyricsSearchFailureKind.PROVIDER_COOLDOWN
                OnlineLyricsFailureReason.MALFORMED_RESPONSE,
                OnlineLyricsFailureReason.UNSUPPORTED_RESPONSE -> OnlineLyricsSearchFailureKind.RESPONSE_FAILURE
                // Authorization failures are reported as NotAuthorized, never as Failed.
                OnlineLyricsFailureReason.NOT_AUTHORIZED,
                OnlineLyricsFailureReason.AUTHORIZATION_REVOKED,
                OnlineLyricsFailureReason.INVALID_REQUEST,
                OnlineLyricsFailureReason.CONNECTION_FAILED,
                OnlineLyricsFailureReason.PROVIDER_UNAVAILABLE -> OnlineLyricsSearchFailureKind.PROVIDER_FAILURE
            }

        override fun toString(): String = "Failed($request, $failure)"
    }
}

/**
 * One explicitly selected candidate and format. [preparation] is null while the document is
 * being prepared; only [OnlineLyricsPreparation.Ready] can be saved. A preview is in memory only:
 * it never changes playback lyrics, the editor's draft or any stored lyrics.
 */
class OnlineLyricsSelection internal constructor(
    val id: Long,
    val ref: OnlineLyricsCandidateRef,
    val format: OnlineLyricsFormat,
    val assessment: OnlineLyricsAssessment,
    val preparation: OnlineLyricsPreparation?
) {
    val isSaveable: Boolean get() = preparation is OnlineLyricsPreparation.Ready

    override fun toString(): String = "OnlineLyricsSelection($id, $ref, $format, $preparation)"
}

enum class OnlineLyricsSelectionResult {
    SELECTED,
    /** The reference belongs to a superseded search, or names no candidate of the current one. */
    STALE_REFERENCE,
    /** The search that produced the candidate is no longer authorized. */
    NOT_AUTHORIZED
}

/**
 * What the app currently shows for the target locally, through the existing repository and
 * precedence. [Absent] is reported only when local lookup positively found nothing; anything
 * unreadable or ambiguous is [Indeterminate], never treated as proof that nothing is replaced.
 */
sealed class OnlineLyricsExistingLyrics {
    data object NotLoaded : OnlineLyricsExistingLyrics()

    data object Loading : OnlineLyricsExistingLyrics()

    class Absent internal constructor(
        val result: LyricsLookupResult,
        internal val baseline: OnlineLyricsLocalBaseline
    ) : OnlineLyricsExistingLyrics() {
        override fun toString(): String = "Absent"
    }

    class Present internal constructor(
        /** With its source identity and revision as the repository reported them. */
        val lyrics: SourcedLyrics,
        internal val baseline: OnlineLyricsLocalBaseline,
        /**
         * The provider an app-managed override was saved from, from its stored provenance; null
         * for any other source, and once the override was edited in the lyrics editor.
         */
        val savedOrigin: OnlineLyricsSavedOrigin? = null
    ) : OnlineLyricsExistingLyrics() {
        /** An app-managed override, which a save replaces in place. */
        val isAppManaged: Boolean get() = lyrics.source is LyricsSource.LocalOverride

        override fun toString(): String = "Present(${lyrics.source::class.java.simpleName})"
    }

    class Indeterminate internal constructor(
        val result: LyricsLookupResult,
        /** App-managed overrides associated with the target; more than one is ambiguous. */
        val overrideCount: Int,
        internal val baseline: OnlineLyricsLocalBaseline
    ) : OnlineLyricsExistingLyrics() {
        override fun toString(): String = "Indeterminate(${result::class.java.simpleName}, overrides=$overrideCount)"
    }

    /** Local storage could not be read; nothing can be saved until it can. */
    data object Unreadable : OnlineLyricsExistingLyrics()

    internal val localBaseline: OnlineLyricsLocalBaseline?
        get() = when (this) {
            is Absent -> baseline
            is Present -> baseline
            is Indeterminate -> baseline
            else -> null
        }
}

/**
 * The state of the target's local lyrics a save is based on. Any difference means the lyrics
 * changed (or a backup was restored) after the user saw them.
 */
internal data class OnlineLyricsLocalBaseline(
    val epoch: String,
    val overrideId: String?,
    val overrideRevision: String?,
    val overrideCount: Int,
    val sourceId: String,
    val sourceRevision: String,
    /** The lookup outcome when nothing was found; found lyrics are identified by source and revision. */
    val unresolved: LyricsLookupResult?
)

/**
 * Issued when saving would replace existing lyrics, or when local lyrics cannot be shown to be
 * absent. It authorizes exactly one save: of this selection (candidate, format and document) for
 * this session's target, and only while the target's local lyrics still match [existing].
 */
class OnlineLyricsSaveConfirmation internal constructor(
    internal val id: Long,
    internal val sessionId: Long,
    internal val selectionId: Long,
    val provenance: OnlineLyricsProvenance,
    /** Digest of the exact document that would be saved. */
    val documentRevision: String,
    /** What would be replaced, as read when the confirmation was issued. */
    val existing: OnlineLyricsExistingLyrics,
    internal val baseline: OnlineLyricsLocalBaseline
) {
    override fun toString(): String = "OnlineLyricsSaveConfirmation($id, $provenance, $existing)"
}

enum class OnlineLyricsSaveProblem {
    NO_SESSION,
    NO_SELECTION,
    /** The selection is still being prepared, or was rejected (instrumental, unavailable, invalid). */
    NOT_SAVEABLE,
    /** Another save of this session has not finished. */
    SAVE_IN_PROGRESS,
    /** The confirmation is not the current one, or its selection or session has changed. */
    STALE_CONFIRMATION,
    /** The search that produced the selection is no longer authorized. */
    NOT_AUTHORIZED,
    /** The target's local lyrics changed, or a backup was restored, since they were read. */
    LOCAL_LYRICS_CHANGED,
    LOCAL_LYRICS_UNREADABLE,
    TARGET_MISSING,
    TARGET_AMBIGUOUS,
    /** Cancelled before the commit boundary: nothing was written. */
    CANCELLED,
    /** The store rejected the document or failed; see the storage error. */
    STORAGE_REJECTED
}

/** Where saved lyrics are: an app-managed override, removable through local lyrics management. */
class OnlineLyricsSavedLyrics internal constructor(
    val trackKey: String,
    val overrideId: String,
    val overrideRevision: String,
    val provenance: OnlineLyricsProvenance,
    val documentRevision: String
) {
    override fun toString(): String = "OnlineLyricsSavedLyrics($overrideId, $provenance)"
}

sealed class OnlineLyricsSaveStatus {
    data object Idle : OnlineLyricsSaveStatus()

    /** Reading the target's current local lyrics before deciding. */
    data object Checking : OnlineLyricsSaveStatus()

    /** Committing; cancellation still prevents the write until the commit boundary. */
    data object Saving : OnlineLyricsSaveStatus()
}

sealed class OnlineLyricsSaveOutcome : OnlineLyricsSaveStatus() {
    class ConfirmationRequired internal constructor(val confirmation: OnlineLyricsSaveConfirmation) : OnlineLyricsSaveOutcome() {
        override fun toString(): String = "ConfirmationRequired($confirmation)"
    }

    /** Committed. Reported even if the session ended after the commit boundary. */
    class Saved internal constructor(val saved: OnlineLyricsSavedLyrics) : OnlineLyricsSaveOutcome() {
        override fun toString(): String = "Saved($saved)"
    }

    /** Nothing was written. */
    class NotSaved internal constructor(
        val problem: OnlineLyricsSaveProblem,
        /** The store's reason, when the store refused the commit. */
        val storageError: LyricsEditError? = null
    ) : OnlineLyricsSaveOutcome() {
        override fun toString(): String = "NotSaved($problem, $storageError)"
    }
}

/**
 * A selected, validated online document handed to the existing lyrics editor, which then owns it:
 * importing it there creates the editor's ordinary recoverable draft, and only the editor's own
 * Save writes lyrics. Issued only for the current selection of an authorized, current session.
 */
class OnlineLyricsEditorHandoff internal constructor(
    /** The session's fixed target, never the song playing when the editor opens. */
    val song: Song,
    /** What the app currently shows for [song], if it was read; the editor rereads it anyway. */
    val current: SourcedLyrics?,
    val provenance: OnlineLyricsProvenance,
    /** The provider's text exactly as validated, encoded as the preview's document. */
    val bytes: ByteArray
) {
    override fun toString(): String = "OnlineLyricsEditorHandoff($provenance)"
}

/** Everything the search interface needs; holds no localized text. */
data class OnlineLyricsSessionState(
    val target: OnlineLyricsSessionTarget? = null,
    val search: OnlineLyricsSearchStatus = OnlineLyricsSearchStatus.Idle,
    val selection: OnlineLyricsSelection? = null,
    val existing: OnlineLyricsExistingLyrics = OnlineLyricsExistingLyrics.NotLoaded,
    val save: OnlineLyricsSaveStatus = OnlineLyricsSaveStatus.Idle,
    /** Whether the target's file type can receive lyrics; the file itself is inspected on request. */
    val fileWriteSupport: OnlineLyricsFileWriteSupport = OnlineLyricsFileWriteSupport.UNAVAILABLE,
    val fileWrite: OnlineLyricsFileWriteStatus = OnlineLyricsFileWriteStatus.Idle
)
