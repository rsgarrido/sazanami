package io.github.rsgarrido.sazanami.online.metadataplanning

import io.github.rsgarrido.sazanami.data.BatchMetadataTargetId
import io.github.rsgarrido.sazanami.data.ReviewedEmbeddedMetadata
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsRecordingVersion
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsText
import io.github.rsgarrido.sazanami.online.metadata.OnlineDurationEvidence
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingText
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseText
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseTracks
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackKind
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackOccurrence
import kotlin.math.abs

/**
 * What a file says of its own track, prepared for comparing. Only what is embedded in it, and its
 * length: a title the library made of a file name is no evidence of anything.
 */
internal class OnlineTrackClues(
    title: String?,
    artists: List<String>,
    trackNumbers: List<String>,
    discNumbers: List<String>,
    val durationMillis: Long?
) {
    val title: ComparableTitle? = ComparableTitle.ofKnown(title)

    /** "Various Artists" says who made the album, not who plays the track. */
    val credit: ComparableCredit? = artists.filterNot { it.isBlank() || MusicBrainzReleaseText.isLibraryArtistFallback(it) }
        .takeUnless { it.isEmpty() }?.let { ComparableCredit(it.singleOrNull(), it) }
    val trackNumber: Int? = numberIn(trackNumbers)

    /** A number that is none, such as the "A1" of a record side. */
    val printedNumber: String? = trackNumbers.singleOrNull()?.trim()?.takeIf { text -> trackNumber == null && text.any(Char::isLetter) }
    val discNumber: Int? = numberIn(discNumbers)

    /** Null also where a file states different ones. A total may be written behind it. */
    private fun numberIn(texts: List<String>): Int? =
        texts.map { it.substringBefore('/').trim().toIntOrNull()?.takeIf { number -> number > 0 } }.distinct().singleOrNull()

    companion object {
        fun of(target: BatchMetadataTargetId, metadata: ReviewedEmbeddedMetadata): OnlineTrackClues {
            // What the first representation says: a second one may spell the same in another way.
            fun values(field: ReviewedMetadataField) = metadata.storedIn(field).primary
            return OnlineTrackClues(
                title = values(ReviewedMetadataField.TITLE).firstOrNull(),
                artists = values(ReviewedMetadataField.ARTIST),
                trackNumbers = values(ReviewedMetadataField.TRACK_NUMBER),
                discNumbers = values(ReviewedMetadataField.DISC_NUMBER),
                durationMillis = target.durationMs
            )
        }
    }
}

/**
 * The forms of a title that are compared. It is read by the rules lyrics are matched by, but the kind
 * of a version is not enough here, where a file may be given the track's values: two remixes, two
 * concerts, or two takes are the same only if the titles say the same of them.
 */
internal class ComparableTitle private constructor(raw: String) {
    private val parsed = OnlineLyricsText.parseTitle(raw)
    private val canonical = OnlineLyricsText.canonical(raw)
    private val base = OnlineLyricsText.identity(parsed.base)
    private val core = OnlineLyricsText.identity(parsed.core)

    /** Guests named in the title, who may be credited as artists elsewhere. */
    val guests: List<String> = parsed.featured.map(OnlineLyricsText::identity)

    /** Every word that tells the version from others of its kind, with the kind it is said of. */
    private val details: Set<Pair<Set<OnlineLyricsRecordingVersion>, String>> =
        parsed.descriptors.flatMapTo(HashSet()) { descriptor -> detailsOf(descriptor).map { descriptor.versions to it } }

    /** Titles that are the same at least in part share one of these. */
    val keys: Set<String> = setOf(base, core)

    fun comparedWith(other: ComparableTitle): OnlineTextAgreement = when {
        canonical == other.canonical -> OnlineTextAgreement.SAME
        base == other.base && isVersionOf(other) && hasGuestsOf(other) -> OnlineTextAgreement.EQUIVALENT
        base == other.base || core == other.core -> OnlineTextAgreement.PARTIAL
        else -> OnlineTextAgreement.DIFFERENT
    }

    private fun isVersionOf(other: ComparableTitle): Boolean = parsed.versions == other.parsed.versions && details == other.details

    /** A title need not name its guests, but one that names others is of another recording. */
    private fun hasGuestsOf(other: ComparableTitle): Boolean =
        guests.isEmpty() || other.guests.isEmpty() || guests.toSet() == other.guests.toSet()

    companion object {
        /** Words that only name a kind of version, in every form and language it is told by, or nothing at all. */
        private val KIND = Regex(
            "(?<![\\p{L}\\p{N}])(?:live|en vivo|ao vivo|en directo|acoustic|acustic[oa]|instrumental|inst|demo|remix(?:ed)?|rmx|" +
                "extended|re ?master(?:ed|ing|izad[oa])?|version|versao|inch)(?![\\p{L}\\p{N}])"
        )

        private fun detailsOf(descriptor: OnlineLyricsText.Descriptor.Version): List<String> {
            val words = OnlineLyricsText.identity(descriptor.text).replace(KIND, " ").split(' ').filter(String::isNotEmpty)
            // "Album Version" and the like say nothing. A clean recording is another one than the explicit one.
            return if (descriptor.versions.isEmpty()) words.filter { it == "clean" } else words
        }

        fun ofKnown(text: String?): ComparableTitle? =
            text?.takeUnless { it.isBlank() || MusicBrainzRecordingText.isUnknownTitle(it) }?.let(::ComparableTitle)
    }
}

/** An artist credit: its [text], where it is known as a whole, and the [credited] names in it. */
internal class ComparableCredit(text: String?, credited: List<String>) {
    private val canonical = text?.let(OnlineLyricsText::canonical)
    private val loose = text?.let(OnlineLyricsText::identity)
    private val names = credited.flatMap(OnlineLyricsText::artistCredits).map(OnlineLyricsText::identity).toSet()

    /** [guests] and [otherGuests] are those the titles beside the credits name. */
    fun comparedWith(other: ComparableCredit, guests: List<String>, otherGuests: List<String>): OnlineTextAgreement {
        if (canonical != null && canonical == other.canonical) return OnlineTextAgreement.SAME
        if (loose != null && loose == other.loose) return OnlineTextAgreement.EQUIVALENT
        val all = names + guests
        val allOthers = other.names + otherGuests
        return when {
            all == allOthers -> OnlineTextAgreement.EQUIVALENT
            all.any(allOthers::contains) -> OnlineTextAgreement.PARTIAL
            else -> OnlineTextAgreement.DIFFERENT
        }
    }
}

/**
 * Compares files with the tracks of the one release the user chose. Pure and deterministic: the
 * same files and release always give the same result, whatever the order of the files.
 *
 * It is conservative. A place is suggested only where the title and two of artist, number and
 * length agree, nothing says that it is another track, and no other place or file is as good. Everything
 * else is left to the user with the evidence for it, and nothing is concluded from what the other
 * files were matched with: a place is never given to a file because it is the last one left.
 */
internal class OnlineTrackMatcher(private val tracks: MusicBrainzReleaseTracks) {
    /** A track of the release where it is on it, prepared for comparing. */
    private class Place(val occurrence: MusicBrainzTrackOccurrence, val countedThrough: Int?) {
        private val track = occurrence.track
        val title: ComparableTitle? = ComparableTitle.ofKnown(track.title ?: track.recording.title)
        val credit: ComparableCredit? = (track.credit ?: track.recording.credit)?.let { ComparableCredit(it.text, it.names) }
        val lengthMillis: Long? = track.lengthMillis ?: track.recording.lengthMillis

        /** Pre-gap and data tracks are not among those a medium numbers. */
        val position: Int? = track.position?.takeIf { it > 0 && track.kind == MusicBrainzTrackKind.REGULAR }
        val printedNumber: String? = track.number?.trim()
        val disc: Int = occurrence.medium.position
    }

    private class Claim(val file: Int, val evidence: OnlineTrackEvidence)

    private val hasSeveralMedia = tracks.media.size > 1
    private val places: List<Place> = placesInOrder()
    private val byId: Map<MusicBrainzId, Place> = places.associateBy { it.occurrence.track.id }
    private val byTitle: Map<String, List<Place>> = HashMap<String, MutableList<Place>>().also { found ->
        places.forEach { place -> place.title?.keys?.forEach { key -> found.getOrPut(key, ::mutableListOf).add(place) } }
    }

    /** Every place on the release, in its order. */
    val occurrences: List<MusicBrainzTrackOccurrence> = places.map { it.occurrence }

    /** What speaks for and against [file] being the track [place], suggested or not; null if the release has no such track. */
    fun evidence(file: OnlineTrackClues, place: MusicBrainzId): OnlineTrackEvidence? = byId[place]?.let { evidence(file, it) }

    /** One assessment for each of [files], in their order. No place is suggested for more than one. */
    fun match(files: List<OnlineTrackClues>): List<OnlineTrackAssessment> {
        val found = files.map(::candidatesFor)
        val claims = found.flatMapIndexed { file, candidates -> candidates.filter { it.isPossible }.map { Claim(file, it) } }
            .groupBy { it.evidence.placeId }

        fun isContested(file: Int, evidence: OnlineTrackEvidence) =
            claims[evidence.placeId].orEmpty().any { it.file != file && it.evidence.isAsGoodAs(evidence) }

        val favourites = found.mapIndexed { file, candidates ->
            candidates.filter { one ->
                one.isSufficient && candidates.none { it !== one && it.isAsGoodAs(one) } && !isContested(file, one)
            }.singleOrNull()
        }
        // Two files may each be the best for one place, with a doubt of another kind each.
        val claimed = favourites.filterNotNull().groupingBy { it.placeId }.eachCount()
        return found.mapIndexed { file, candidates ->
            assessment(candidates, favourites[file]?.takeIf { claimed[it.placeId] == 1 }) { evidence ->
                isContested(file, evidence) || (claimed[evidence.placeId] ?: 0) > 1
            }
        }
    }

    private fun assessment(
        candidates: List<OnlineTrackEvidence>,
        suggestion: OnlineTrackEvidence?,
        isContested: (OnlineTrackEvidence) -> Boolean
    ): OnlineTrackAssessment {
        val open = candidates.filter { it.conflicting.isEmpty() }
        val status = when {
            suggestion != null -> OnlineTrackMatchStatus.STRONG
            candidates.isEmpty() -> OnlineTrackMatchStatus.UNMATCHED
            open.isEmpty() -> OnlineTrackMatchStatus.CONFLICT
            else -> OnlineTrackMatchStatus.AMBIGUOUS
        }
        val listed = (listOfNotNull(suggestion) + candidates.filter { it !== suggestion }).take(OnlineTrackAssessment.MAX_LISTED_CANDIDATES)
        return OnlineTrackAssessment(
            status = status,
            suggestion = suggestion,
            candidates = listed,
            unlistedCandidates = candidates.size - listed.size,
            ambiguity = if (status == OnlineTrackMatchStatus.AMBIGUOUS) ambiguityOf(open, isContested) else emptySet()
        )
    }

    private fun ambiguityOf(open: List<OnlineTrackEvidence>, isContested: (OnlineTrackEvidence) -> Boolean): Set<OnlineTrackAmbiguity> {
        // Those that no other is clearly better than.
        val best = open.filter { one ->
            open.none {
                (it.doubtful.size < one.doubtful.size && one.doubtful.containsAll(it.doubtful)) ||
                    (it.agreesInEverything && !one.agreesInEverything)
            }
        }
        return buildSet {
            if (best.size > 1) add(OnlineTrackAmbiguity.SEVERAL_PLACES)
            if (best.any(isContested)) add(OnlineTrackAmbiguity.SEVERAL_FILES)
            if (best.none { it.isSufficient }) add(OnlineTrackAmbiguity.TOO_LITTLE_EVIDENCE)
        }
    }

    private fun candidatesFor(file: OnlineTrackClues): List<OnlineTrackEvidence> {
        val sameTitle = file.title?.keys.orEmpty().flatMapTo(HashSet()) { byTitle[it].orEmpty() }
        return places
            .filter { place -> place in sameTitle || agreementOfPlace(file, place) in SAME_NUMBER }
            .map { evidence(file, it) }
            .filter(::resembles)
            .sortedWith(MOST_AGREEING_FIRST)
    }

    /** What is worth showing to the user, who may know better. Neither a number nor a length alone is. */
    private fun resembles(evidence: OnlineTrackEvidence): Boolean = with(evidence) {
        when (title) {
            // Many songs share a title; one that differs in everything else is another.
            OnlineTextAgreement.SAME, OnlineTextAgreement.EQUIVALENT ->
                (OnlineMatchSignal.entries - OnlineMatchSignal.TITLE).any { it !in doubtful && it !in conflicting }
            OnlineTextAgreement.PARTIAL -> OnlineMatchSignal.PLACE in agreeing || OnlineMatchSignal.DURATION in agreeing
            // A file without a title has little else to be found by.
            OnlineTextAgreement.UNKNOWN -> OnlineMatchSignal.PLACE in agreeing
            OnlineTextAgreement.DIFFERENT -> OnlineMatchSignal.PLACE in agreeing && OnlineMatchSignal.DURATION in agreeing
        }
    }

    private fun evidence(file: OnlineTrackClues, place: Place): OnlineTrackEvidence {
        val title = if (file.title == null || place.title == null) OnlineTextAgreement.UNKNOWN else file.title.comparedWith(place.title)
        val artist = if (file.credit == null || place.credit == null) {
            OnlineTextAgreement.UNKNOWN
        } else {
            file.credit.comparedWith(place.credit, file.title?.guests.orEmpty(), place.title?.guests.orEmpty())
        }
        return OnlineTrackEvidence(
            occurrence = place.occurrence,
            title = title,
            artist = artist,
            place = agreementOfPlace(file, place),
            duration = OnlineDurationEvidence(file.durationMillis, place.lengthMillis)
        )
    }

    private fun agreementOfPlace(file: OnlineTrackClues, place: Place): OnlinePlaceAgreement {
        val isSameNumber = when {
            file.trackNumber != null -> file.trackNumber == (place.position ?: return OnlinePlaceAgreement.UNKNOWN)
            file.printedNumber != null -> file.printedNumber.equals(place.printedNumber ?: return OnlinePlaceAgreement.UNKNOWN, ignoreCase = true)
            else -> return OnlinePlaceAgreement.UNKNOWN
        }
        val isSameDisc = file.discNumber == place.disc
        return when {
            isSameNumber && (isSameDisc || (file.discNumber == null && !hasSeveralMedia)) -> OnlinePlaceAgreement.SAME
            isSameNumber && file.discNumber == null -> OnlinePlaceAgreement.NUMBER_ONLY
            hasSeveralMedia && file.trackNumber != null && file.trackNumber == place.countedThrough &&
                (isSameDisc || file.discNumber == null) -> OnlinePlaceAgreement.COUNTED_THROUGH
            else -> OnlinePlaceAgreement.DIFFERENT
        }
    }

    private fun placesInOrder(): List<Place> {
        // Known only as long as every medium before lists all of its tracks.
        var before: Int? = 0
        return tracks.media.flatMap { medium ->
            val start = before
            before = start?.takeIf { medium.listsEveryTrack }?.plus(medium.tracks.count { it.kind == MusicBrainzTrackKind.REGULAR })
            medium.tracks.map { track ->
                val position = track.position?.takeIf { it > 0 && track.kind == MusicBrainzTrackKind.REGULAR }
                Place(MusicBrainzTrackOccurrence(medium, track), if (start != null && position != null) start + position else null)
            }
        }
    }

    private val OnlineTrackEvidence.placeId: MusicBrainzId
        get() = occurrence.track.id

    private companion object {
        val SAME_NUMBER = setOf(OnlinePlaceAgreement.SAME, OnlinePlaceAgreement.COUNTED_THROUGH, OnlinePlaceAgreement.NUMBER_ONLY)

        /** Those that are alike in this stay in the order of the release. */
        val MOST_AGREEING_FIRST: Comparator<OnlineTrackEvidence> = compareBy(
            { it.conflicting.size },
            { it.doubtful.size },
            { -it.agreeing.size },
            { it.title },
            { it.place },
            { it.duration.differenceMillis?.let(::abs) ?: Long.MAX_VALUE }
        )
    }
}
