package io.github.rsgarrido.sazanami.online.lyrics

import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsText.ParsedTitle
import kotlin.math.abs

/**
 * The local track's metadata as matching sees it: the song's own tags and duration only. It has
 * no file name, path, URI or storage identifier, so none can reach matching or a provider query.
 */
class OnlineLyricsTrack(
    val title: String?,
    val artist: String?,
    val album: String?,
    /** The local duration in milliseconds; null, zero or negative when unknown. */
    val durationMillis: Long?
) {
    /** Never includes music metadata. */
    override fun toString(): String = "OnlineLyricsTrack"

    companion object {
        fun from(song: Song) = OnlineLyricsTrack(
            title = song.title,
            artist = song.artist,
            album = song.album,
            durationMillis = song.duration
        )
    }
}

/** How one metadata field of a candidate compares with the local track. Best first. */
enum class OnlineLyricsFieldMatch {
    /** Identical apart from case, Unicode composition, whitespace and typographic variants. */
    SAME,
    /** The same after folding diacritics, punctuation or featuring notation. */
    EQUIVALENT,
    /**
     * Related but not the same: a title differing only in bracketed text, artist credits that
     * overlap without matching, or an album differing only in its edition text.
     */
    PARTIAL,
    /** At least one side is missing; neither agreement nor disagreement. */
    UNKNOWN,
    DIFFERENT
}

/** Duration agreement after rounding both durations to whole seconds. Best first. */
enum class OnlineLyricsDurationAgreement {
    /** Within [OnlineLyricsMatcher.STRONG_DURATION_SECONDS]. */
    STRONG,
    /** Within [OnlineLyricsMatcher.PLAUSIBLE_DURATION_SECONDS]. */
    PLAUSIBLE,
    /** At least one duration is missing or unusable. */
    UNKNOWN,
    DISCREPANT
}

data class OnlineLyricsDurationComparison(
    val agreement: OnlineLyricsDurationAgreement,
    /** The usable local duration, or null. */
    val localMillis: Long?,
    /** The usable provider duration, or null. */
    val candidateMillis: Long?,
    /** Candidate minus local, in milliseconds; null unless both are usable. */
    val differenceMillis: Long?,
    /** Candidate minus local after rounding each to whole seconds; what [agreement] is based on. */
    val differenceSeconds: Long?
)

enum class OnlineLyricsVersionMatch {
    SAME,
    /** The only difference is a remaster. */
    REMASTER_ONLY,
    DIFFERENT
}

data class OnlineLyricsVersionComparison(
    val local: Set<OnlineLyricsRecordingVersion>,
    val candidate: Set<OnlineLyricsRecordingVersion>
) {
    val match: OnlineLyricsVersionMatch = run {
        val difference = (local - candidate) + (candidate - local)
        when {
            difference.isEmpty() -> OnlineLyricsVersionMatch.SAME
            difference == setOf(OnlineLyricsRecordingVersion.REMASTER) -> OnlineLyricsVersionMatch.REMASTER_ONLY
            else -> OnlineLyricsVersionMatch.DIFFERENT
        }
    }
}

/**
 * How well a candidate seems to match. Never a guarantee: even [LIKELY] needs the user's
 * explicit choice. Declared in ranking order.
 */
enum class OnlineLyricsMatchLevel {
    /** Title, artist and duration agree, and the recording version agrees (or is a remaster). */
    LIKELY,
    /** Nothing contradicts the track, but something is approximate, partial or unknown. */
    POSSIBLE,
    /** Too little is known on either side to judge. */
    INSUFFICIENT_INFORMATION,
    /** The title, artist or recording version differs. Still listed for manual review. */
    UNLIKELY
}

/** Structured reasons for the UI to explain and localize later. */
enum class OnlineLyricsMatchNote {
    TITLE_UNKNOWN,
    TITLE_DIFFERS,
    /** The titles differ only in bracketed text that is not a recognized version. */
    TITLE_DETAILS_DIFFER,
    ARTIST_UNKNOWN,
    ARTIST_DIFFERS,
    /** Some credited artists are shared, but not all. */
    ARTIST_CREDITS_DIFFER,
    ALBUM_UNKNOWN,
    ALBUM_DIFFERS,
    /** The same album name with different edition text, such as a deluxe edition. */
    ALBUM_EDITION_DIFFERS,
    RECORDING_VERSION_DIFFERS,
    REMASTER_DIFFERS,
    DURATION_UNKNOWN,
    /** More than the strong threshold, within the plausible one. */
    DURATION_APPROXIMATE,
    DURATION_DIFFERS,
    /** The provider marks the track instrumental; there is nothing to save. */
    INSTRUMENTAL,
    /** The record has no lyrics; distinct from instrumental. */
    LYRICS_UNAVAILABLE
}

/** The lyrics formats a record offers, independent of the provider's field names. */
enum class OnlineLyricsFormat { PLAIN, SYNCED }

enum class OnlineLyricsAvailability { LYRICS, INSTRUMENTAL, UNAVAILABLE }

val OnlineLyricsContent.availability: OnlineLyricsAvailability
    get() = when (this) {
        is OnlineLyricsContent.Available -> OnlineLyricsAvailability.LYRICS
        OnlineLyricsContent.Instrumental -> OnlineLyricsAvailability.INSTRUMENTAL
        OnlineLyricsContent.Unavailable -> OnlineLyricsAvailability.UNAVAILABLE
    }

/**
 * Formats the provider claims to offer. A claimed format is not yet validated; see
 * [OnlineLyricsDocumentPreparer].
 */
val OnlineLyricsContent.offeredFormats: Set<OnlineLyricsFormat>
    get() = when (this) {
        is OnlineLyricsContent.Available -> buildSet {
            if (plain != null) add(OnlineLyricsFormat.PLAIN)
            if (synced != null) add(OnlineLyricsFormat.SYNCED)
        }
        else -> emptySet()
    }

class OnlineLyricsAssessment internal constructor(
    val candidate: OnlineLyricsCandidate,
    val level: OnlineLyricsMatchLevel,
    val title: OnlineLyricsFieldMatch,
    val artist: OnlineLyricsFieldMatch,
    val album: OnlineLyricsFieldMatch,
    val version: OnlineLyricsVersionComparison,
    val duration: OnlineLyricsDurationComparison,
    val availability: OnlineLyricsAvailability,
    val offeredFormats: Set<OnlineLyricsFormat>,
    /** In declaration order. */
    val notes: List<OnlineLyricsMatchNote>
) {
    /** Never includes music metadata or lyrics. */
    override fun toString(): String = "OnlineLyricsAssessment(${candidate.providerId}:${candidate.recordId}, $level, $notes)"
}

/**
 * Candidates in ranking order, each listed once. Nothing is selected: choosing a candidate and a
 * format is always the user's explicit action.
 */
class OnlineLyricsRanking internal constructor(
    val assessments: List<OnlineLyricsAssessment>,
    /** Repeated provider records left out; the best-ranked copy of each is kept. */
    val duplicatesRemoved: Int
) {
    override fun toString(): String = "OnlineLyricsRanking(${assessments.size}, duplicates=$duplicatesRemoved)"
}

/**
 * Pure, deterministic matching of provider candidates against a local track. Simple ordered
 * rules rather than a weighted score:
 *
 * - The level is capped by the weakest signal: any contradiction (title, artist or recording
 *   version) makes it [OnlineLyricsMatchLevel.UNLIKELY]; a close duration never compensates.
 * - Unknown values never count as agreement, and never as contradiction.
 * - Album and duration discrepancies lower a candidate's place, never remove it.
 * - Within a level, candidates are ordered by version, title, artist, duration, album and the
 *   formats offered, then by provider and record identity, so the order never depends on input.
 */
object OnlineLyricsMatcher {
    const val STRONG_DURATION_SECONDS = 2L
    const val PLAUSIBLE_DURATION_SECONDS = 5L
    /** Longer durations are treated as unusable, as the provider parser also does. */
    const val MAX_COMPARABLE_DURATION_MILLIS = 24L * 60L * 60L * 1000L

    fun assess(track: OnlineLyricsTrack, candidate: OnlineLyricsCandidate): OnlineLyricsAssessment {
        val localTitle = OnlineLyricsText.meaningfulTitle(track.title)?.let(OnlineLyricsText::parseTitle)
        val candidateTitle = OnlineLyricsText.meaningfulTitle(candidate.trackName)?.let(OnlineLyricsText::parseTitle)
        val title = compareTitles(localTitle, candidateTitle)
        val artist = compareArtists(
            OnlineLyricsText.meaningfulArtist(track.artist), localTitle,
            OnlineLyricsText.meaningfulArtist(candidate.artistName), candidateTitle
        )
        val album = compareAlbums(
            OnlineLyricsText.meaningfulAlbum(track.album),
            OnlineLyricsText.meaningfulAlbum(candidate.albumName)
        )
        // Versions are named in titles, so without both titles there is nothing to compare.
        val version = if (localTitle == null || candidateTitle == null) {
            OnlineLyricsVersionComparison(emptySet(), emptySet())
        } else {
            OnlineLyricsVersionComparison(localTitle.versions, candidateTitle.versions)
        }
        val duration = compareDurations(track.durationMillis, candidate.durationMillis)
        val content = candidate.content
        return OnlineLyricsAssessment(
            candidate = candidate,
            level = level(title, artist, version, duration),
            title = title,
            artist = artist,
            album = album,
            version = version,
            duration = duration,
            availability = content.availability,
            offeredFormats = content.offeredFormats,
            notes = notes(title, artist, album, version, duration, content.availability)
        )
    }

    /** Assesses, orders and de-duplicates candidates. Never selects one. */
    fun rank(track: OnlineLyricsTrack, candidates: List<OnlineLyricsCandidate>): OnlineLyricsRanking {
        val sorted = candidates.map { assess(track, it) }.sortedWith(rankingOrder)
        val distinct = sorted.distinctBy { it.candidate.providerId to it.candidate.recordId }
        return OnlineLyricsRanking(distinct, sorted.size - distinct.size)
    }

    fun compareDurations(localMillis: Long?, candidateMillis: Long?): OnlineLyricsDurationComparison {
        val local = localMillis?.takeIf(::usableDuration)
        val remote = candidateMillis?.takeIf(::usableDuration)
        if (local == null || remote == null) {
            return OnlineLyricsDurationComparison(OnlineLyricsDurationAgreement.UNKNOWN, local, remote, null, null)
        }
        // Providers often report whole (or truncated) seconds while local durations are exact
        // milliseconds; comparing rounded seconds keeps that precision gap out of the result.
        val seconds = wholeSeconds(remote) - wholeSeconds(local)
        val agreement = when {
            abs(seconds) <= STRONG_DURATION_SECONDS -> OnlineLyricsDurationAgreement.STRONG
            abs(seconds) <= PLAUSIBLE_DURATION_SECONDS -> OnlineLyricsDurationAgreement.PLAUSIBLE
            else -> OnlineLyricsDurationAgreement.DISCREPANT
        }
        return OnlineLyricsDurationComparison(agreement, local, remote, remote - local, seconds)
    }

    private fun usableDuration(millis: Long) = millis in 1L..MAX_COMPARABLE_DURATION_MILLIS

    private fun wholeSeconds(millis: Long) = (millis + 500L) / 1000L

    private fun compareTitles(local: ParsedTitle?, candidate: ParsedTitle?): OnlineLyricsFieldMatch = when {
        local == null || candidate == null -> OnlineLyricsFieldMatch.UNKNOWN
        local.base == candidate.base -> OnlineLyricsFieldMatch.SAME
        OnlineLyricsText.identity(local.base) == OnlineLyricsText.identity(candidate.base) -> OnlineLyricsFieldMatch.EQUIVALENT
        OnlineLyricsText.identity(local.core) == OnlineLyricsText.identity(candidate.core) -> OnlineLyricsFieldMatch.PARTIAL
        else -> OnlineLyricsFieldMatch.DIFFERENT
    }

    private fun compareArtists(
        local: String?, localTitle: ParsedTitle?,
        candidate: String?, candidateTitle: ParsedTitle?
    ): OnlineLyricsFieldMatch {
        if (local == null || candidate == null) return OnlineLyricsFieldMatch.UNKNOWN
        if (OnlineLyricsText.canonical(local) == OnlineLyricsText.canonical(candidate)) return OnlineLyricsFieldMatch.SAME
        if (OnlineLyricsText.identity(local) == OnlineLyricsText.identity(candidate)) return OnlineLyricsFieldMatch.EQUIVALENT
        // Featured artists may be credited in either field: "A feat. B" / "Song (feat. B)".
        fun credits(artist: String, title: ParsedTitle?) =
            (OnlineLyricsText.artistCredits(artist) + title?.featured.orEmpty()).map(OnlineLyricsText::identity).toSet()
        val localCredits = credits(local, localTitle)
        val candidateCredits = credits(candidate, candidateTitle)
        return when {
            localCredits == candidateCredits -> OnlineLyricsFieldMatch.EQUIVALENT
            localCredits.any(candidateCredits::contains) -> OnlineLyricsFieldMatch.PARTIAL
            else -> OnlineLyricsFieldMatch.DIFFERENT
        }
    }

    private fun compareAlbums(local: String?, candidate: String?): OnlineLyricsFieldMatch = when {
        local == null || candidate == null -> OnlineLyricsFieldMatch.UNKNOWN
        OnlineLyricsText.canonical(local) == OnlineLyricsText.canonical(candidate) -> OnlineLyricsFieldMatch.SAME
        OnlineLyricsText.identity(local) == OnlineLyricsText.identity(candidate) -> OnlineLyricsFieldMatch.EQUIVALENT
        OnlineLyricsText.identity(OnlineLyricsText.albumCore(local)) ==
            OnlineLyricsText.identity(OnlineLyricsText.albumCore(candidate)) -> OnlineLyricsFieldMatch.PARTIAL
        else -> OnlineLyricsFieldMatch.DIFFERENT
    }

    private fun level(
        title: OnlineLyricsFieldMatch,
        artist: OnlineLyricsFieldMatch,
        version: OnlineLyricsVersionComparison,
        duration: OnlineLyricsDurationComparison
    ): OnlineLyricsMatchLevel {
        val strong = setOf(OnlineLyricsFieldMatch.SAME, OnlineLyricsFieldMatch.EQUIVALENT)
        return when {
            title == OnlineLyricsFieldMatch.DIFFERENT ||
                artist == OnlineLyricsFieldMatch.DIFFERENT ||
                version.match == OnlineLyricsVersionMatch.DIFFERENT -> OnlineLyricsMatchLevel.UNLIKELY
            title == OnlineLyricsFieldMatch.UNKNOWN -> OnlineLyricsMatchLevel.INSUFFICIENT_INFORMATION
            artist == OnlineLyricsFieldMatch.UNKNOWN &&
                duration.agreement == OnlineLyricsDurationAgreement.UNKNOWN -> OnlineLyricsMatchLevel.INSUFFICIENT_INFORMATION
            title in strong && artist in strong &&
                duration.agreement == OnlineLyricsDurationAgreement.STRONG -> OnlineLyricsMatchLevel.LIKELY
            else -> OnlineLyricsMatchLevel.POSSIBLE
        }
    }

    private fun notes(
        title: OnlineLyricsFieldMatch,
        artist: OnlineLyricsFieldMatch,
        album: OnlineLyricsFieldMatch,
        version: OnlineLyricsVersionComparison,
        duration: OnlineLyricsDurationComparison,
        availability: OnlineLyricsAvailability
    ): List<OnlineLyricsMatchNote> = buildList {
        when (title) {
            OnlineLyricsFieldMatch.UNKNOWN -> add(OnlineLyricsMatchNote.TITLE_UNKNOWN)
            OnlineLyricsFieldMatch.DIFFERENT -> add(OnlineLyricsMatchNote.TITLE_DIFFERS)
            OnlineLyricsFieldMatch.PARTIAL -> add(OnlineLyricsMatchNote.TITLE_DETAILS_DIFFER)
            else -> Unit
        }
        when (artist) {
            OnlineLyricsFieldMatch.UNKNOWN -> add(OnlineLyricsMatchNote.ARTIST_UNKNOWN)
            OnlineLyricsFieldMatch.DIFFERENT -> add(OnlineLyricsMatchNote.ARTIST_DIFFERS)
            OnlineLyricsFieldMatch.PARTIAL -> add(OnlineLyricsMatchNote.ARTIST_CREDITS_DIFFER)
            else -> Unit
        }
        when (album) {
            OnlineLyricsFieldMatch.UNKNOWN -> add(OnlineLyricsMatchNote.ALBUM_UNKNOWN)
            OnlineLyricsFieldMatch.DIFFERENT -> add(OnlineLyricsMatchNote.ALBUM_DIFFERS)
            OnlineLyricsFieldMatch.PARTIAL -> add(OnlineLyricsMatchNote.ALBUM_EDITION_DIFFERS)
            else -> Unit
        }
        when (version.match) {
            OnlineLyricsVersionMatch.DIFFERENT -> add(OnlineLyricsMatchNote.RECORDING_VERSION_DIFFERS)
            OnlineLyricsVersionMatch.REMASTER_ONLY -> add(OnlineLyricsMatchNote.REMASTER_DIFFERS)
            OnlineLyricsVersionMatch.SAME -> Unit
        }
        when (duration.agreement) {
            OnlineLyricsDurationAgreement.UNKNOWN -> add(OnlineLyricsMatchNote.DURATION_UNKNOWN)
            OnlineLyricsDurationAgreement.PLAUSIBLE -> add(OnlineLyricsMatchNote.DURATION_APPROXIMATE)
            OnlineLyricsDurationAgreement.DISCREPANT -> add(OnlineLyricsMatchNote.DURATION_DIFFERS)
            OnlineLyricsDurationAgreement.STRONG -> Unit
        }
        when (availability) {
            OnlineLyricsAvailability.INSTRUMENTAL -> add(OnlineLyricsMatchNote.INSTRUMENTAL)
            OnlineLyricsAvailability.UNAVAILABLE -> add(OnlineLyricsMatchNote.LYRICS_UNAVAILABLE)
            OnlineLyricsAvailability.LYRICS -> Unit
        }
    }

    private fun contentRank(assessment: OnlineLyricsAssessment): Int = when {
        OnlineLyricsFormat.SYNCED in assessment.offeredFormats -> 0
        OnlineLyricsFormat.PLAIN in assessment.offeredFormats -> 1
        assessment.availability == OnlineLyricsAvailability.INSTRUMENTAL -> 2
        else -> 3
    }

    private val rankingOrder: Comparator<OnlineLyricsAssessment> = compareBy<OnlineLyricsAssessment>(
        { it.level },
        { it.version.match },
        { it.title },
        { it.artist },
        { it.duration.agreement },
        { it.duration.differenceMillis?.let { difference -> abs(difference) } ?: Long.MAX_VALUE },
        { it.album },
        ::contentRank,
        { it.candidate.providerId },
        { it.candidate.recordId.length },
        { it.candidate.recordId }
    )
}
