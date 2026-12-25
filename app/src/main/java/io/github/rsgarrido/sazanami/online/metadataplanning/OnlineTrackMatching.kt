package io.github.rsgarrido.sazanami.online.metadataplanning

import io.github.rsgarrido.sazanami.online.metadata.OnlineDurationAgreement
import io.github.rsgarrido.sazanami.online.metadata.OnlineDurationEvidence
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackKind
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackOccurrence

/** How a text of the file compares with what the release states for the track. */
enum class OnlineTextAgreement {
    /** The same but for case, white space and typographic variants. */
    SAME,

    /** The same but for accents, punctuation, whether guests are named, or how the same version is put. */
    EQUIVALENT,

    /** Partly the same: a title naming another version, addition or guest, or a credit sharing some of its names. */
    PARTIAL,

    /** One of the two is not known, which speaks neither for the track nor against it. */
    UNKNOWN,
    DIFFERENT
}

/** How the track and disc numbers of the file compare with a place on the release. */
enum class OnlinePlaceAgreement {
    /** The same number on the same medium, or on the only one. */
    SAME,

    /** The same number when the tracks of every medium are counted through. */
    COUNTED_THROUGH,

    /** The same number, but the file does not say on which of the release's media. */
    NUMBER_ONLY,

    /** The file or the release states no number that can be compared. */
    UNKNOWN,
    DIFFERENT
}

/** What a file and a place on a release are compared by. */
enum class OnlineMatchSignal { TITLE, ARTIST, PLACE, DURATION }

/**
 * One file beside one place on the chosen release, signal by signal, so that a suggestion can be
 * explained and a choice against it can be warned of. Evidence only: it maps nothing.
 */
class OnlineTrackEvidence internal constructor(
    val occurrence: MusicBrainzTrackOccurrence,
    val title: OnlineTextAgreement,
    val artist: OnlineTextAgreement,
    val place: OnlinePlaceAgreement,
    val duration: OnlineDurationEvidence
) {
    /** A video or data track, which a music file is not known to come from. It can be chosen, but is never suggested. */
    val mayNotBeAudio: Boolean = occurrence.track.kind == MusicBrainzTrackKind.DATA || occurrence.track.recording.isVideo == true

    val agreeing: Set<OnlineMatchSignal> = signals(Standing.AGREES)

    /** What differs as it often does for the same track: numbers of another edition, or a title or credit in part. */
    val doubtful: Set<OnlineMatchSignal> = signals(Standing.DOUBTFUL)

    /** What says that it is another track. */
    val conflicting: Set<OnlineMatchSignal> = signals(Standing.CONFLICTS)

    /** Nothing says that it is another track, and the title says that it may be this one. */
    internal val isPossible: Boolean
        get() = conflicting.isEmpty() && !mayNotBeAudio && title != OnlineTextAgreement.UNKNOWN

    internal val agreesInEverything: Boolean
        get() = agreeing.size == OnlineMatchSignal.entries.size

    /**
     * Enough agrees to suggest it: the title, and two of the other three signals. A title that is
     * the same only in part may name another version, whatever else agrees, and no signal alone is
     * ever enough.
     */
    internal val isSufficient: Boolean
        get() = isPossible && OnlineMatchSignal.TITLE in agreeing && agreeing.size >= SUFFICIENT_SIGNALS

    /**
     * Whether [other] cannot be preferred to this: nothing is doubtful here that is not doubtful
     * there as well. Only where every signal agrees does saying less not count as being as good.
     */
    internal fun isAsGoodAs(other: OnlineTrackEvidence): Boolean =
        isPossible && other.doubtful.containsAll(doubtful) && (agreesInEverything || !other.agreesInEverything)

    private enum class Standing { AGREES, DOUBTFUL, CONFLICTS, UNKNOWN }

    private fun signals(standing: Standing): Set<OnlineMatchSignal> =
        OnlineMatchSignal.entries.filterTo(linkedSetOf()) { standingOf(it) == standing }

    private fun standingOf(signal: OnlineMatchSignal): Standing = when (signal) {
        OnlineMatchSignal.TITLE -> standingOf(title)
        OnlineMatchSignal.ARTIST -> standingOf(artist)
        OnlineMatchSignal.PLACE -> when (place) {
            OnlinePlaceAgreement.SAME, OnlinePlaceAgreement.COUNTED_THROUGH, OnlinePlaceAgreement.NUMBER_ONLY -> Standing.AGREES
            OnlinePlaceAgreement.UNKNOWN -> Standing.UNKNOWN
            OnlinePlaceAgreement.DIFFERENT -> Standing.DOUBTFUL
        }
        OnlineMatchSignal.DURATION -> when (duration.agreement) {
            OnlineDurationAgreement.CLOSE -> Standing.AGREES
            OnlineDurationAgreement.UNKNOWN -> Standing.UNKNOWN
            OnlineDurationAgreement.DIFFERENT, OnlineDurationAgreement.FAR_APART -> Standing.CONFLICTS
        }
    }

    private fun standingOf(text: OnlineTextAgreement): Standing = when (text) {
        OnlineTextAgreement.SAME, OnlineTextAgreement.EQUIVALENT -> Standing.AGREES
        OnlineTextAgreement.PARTIAL -> Standing.DOUBTFUL
        OnlineTextAgreement.UNKNOWN -> Standing.UNKNOWN
        OnlineTextAgreement.DIFFERENT -> Standing.CONFLICTS
    }

    /** Never includes a title or name. */
    override fun toString(): String = "OnlineTrackEvidence($occurrence, agreeing=$agreeing, doubtful=$doubtful, conflicting=$conflicting)"

    private companion object {
        const val SUFFICIENT_SIGNALS = 3
    }
}

enum class OnlineTrackMatchStatus {
    /** Enough agrees to suggest one place, and no other place or file is as good. Still only a suggestion. */
    STRONG,

    /** It may be on the release, but where is left to the user; see [OnlineTrackAssessment.ambiguity]. */
    AMBIGUOUS,

    /** Everything that resembles it contradicts it as well. */
    CONFLICT,

    /** Nothing on the release resembles it. */
    UNMATCHED
}

/** Why no place is suggested for an [OnlineTrackMatchStatus.AMBIGUOUS] file. */
enum class OnlineTrackAmbiguity {
    /** Several places are as good as each other, such as those of a repeated title. */
    SEVERAL_PLACES,

    /** Another of the files is as good for the same place. */
    SEVERAL_FILES,

    /** Nothing contradicts the place, but too little agrees with it. */
    TOO_LITTLE_EVIDENCE
}

/** What matching found for one file. It holds as long as the release and the files are the same. */
class OnlineTrackAssessment internal constructor(
    val status: OnlineTrackMatchStatus,
    /** The one place that is suggested; null unless [status] is [OnlineTrackMatchStatus.STRONG]. */
    val suggestion: OnlineTrackEvidence?,
    /** What resembles the file, the most agreeing first. At most [MAX_LISTED_CANDIDATES]; any other place can be chosen as well. */
    val candidates: List<OnlineTrackEvidence>,
    /** How many more resemble it. */
    val unlistedCandidates: Int,
    val ambiguity: Set<OnlineTrackAmbiguity>
) {
    init {
        require((suggestion != null) == (status == OnlineTrackMatchStatus.STRONG)) { "Exactly a strong match is suggested" }
    }

    override fun toString(): String = "OnlineTrackAssessment($status, ${candidates.size} candidates, $ambiguity)"

    companion object {
        const val MAX_LISTED_CANDIDATES = 10
    }
}
