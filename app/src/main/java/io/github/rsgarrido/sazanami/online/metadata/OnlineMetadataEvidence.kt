package io.github.rsgarrido.sazanami.online.metadata

import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingCandidate
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRelease
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseGroup
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackOccurrence
import java.util.Locale
import kotlin.math.abs

/*
 * What helps the user tell candidates apart. All of it is evidence to show: nothing here ranks,
 * hides or chooses a candidate.
 */

enum class OnlineDurationAgreement {
    /** One of the two lengths is not known. */
    UNKNOWN,
    /** Within what different masterings and encoders account for. */
    CLOSE,
    DIFFERENT,
    /** So far apart that it is probably another version. Still only a hint. */
    FAR_APART
}

/** The local track's length beside the one the provider states. They are compared on the device only. */
class OnlineDurationEvidence internal constructor(localMillis: Long?, statedMillis: Long?) {
    val localMillis: Long? = localMillis?.takeIf { it > 0L }
    val statedMillis: Long? = statedMillis?.takeIf { it > 0L }

    /** Positive when the provider's is longer; null when either is unknown. */
    val differenceMillis: Long? = this.localMillis?.let { local -> this.statedMillis?.minus(local) }

    val agreement: OnlineDurationAgreement = when (val difference = differenceMillis?.let(::abs)) {
        null -> OnlineDurationAgreement.UNKNOWN
        in 0L..CLOSE_MILLIS -> OnlineDurationAgreement.CLOSE
        else -> if (difference <= DIFFERENT_MILLIS) OnlineDurationAgreement.DIFFERENT else OnlineDurationAgreement.FAR_APART
    }

    override fun toString(): String = "OnlineDurationEvidence($agreement)"

    companion object {
        const val CLOSE_MILLIS = 3_000L
        const val DIFFERENT_MILLIS = 15_000L
    }
}

/** What kind of release a recording appears on, from the types MusicBrainz gives the release group. */
enum class OnlineMetadataVariant {
    /**
     * An album, single or EP without any further type, which is how MusicBrainz enters ordinary
     * studio releases. It has no explicit "studio" type, so this is not a statement of its own.
     */
    STANDARD,
    LIVE,
    REMIX,
    COMPILATION,
    SOUNDTRACK,
    DJ_MIX,
    MIXTAPE,
    DEMO,
    /** Another type, to be shown as MusicBrainz names it. */
    OTHER;

    companion object {
        private val STANDARD_TYPES = setOf("album", "single", "ep")

        /** Empty when the provider did not say. A disambiguation comment is shown, never interpreted. */
        internal fun of(group: MusicBrainzReleaseGroup?): Set<OnlineMetadataVariant> {
            if (group == null) return emptySet()
            if (group.secondaryTypes.isEmpty()) {
                val primary = group.primaryType?.lowercase(Locale.ROOT) ?: return emptySet()
                return setOf(if (primary in STANDARD_TYPES) STANDARD else OTHER)
            }
            return group.secondaryTypes.mapTo(linkedSetOf()) { type ->
                when (type.lowercase(Locale.ROOT)) {
                    "live" -> LIVE
                    "remix" -> REMIX
                    "compilation" -> COMPILATION
                    "soundtrack" -> SOUNDTRACK
                    "dj-mix" -> DJ_MIX
                    "mixtape/street" -> MIXTAPE
                    "demo" -> DEMO
                    else -> OTHER
                }
            }
        }
    }
}

/** A recording found, with how it compares to the local track. */
class OnlineRecordingMatch internal constructor(
    val candidate: MusicBrainzRecordingCandidate,
    val duration: OnlineDurationEvidence
) {
    /** Every kind of release the search lists it on; one recording is often on several. */
    val variants: Set<OnlineMetadataVariant> = candidate.releases.flatMapTo(linkedSetOf()) { OnlineMetadataVariant.of(it.group) }

    override fun toString(): String = "OnlineRecordingMatch($duration, $variants)"
}

/** A release the chosen recording is on: one edition, with what tells it apart. */
class OnlineReleaseMatch internal constructor(val release: MusicBrainzRelease) {
    val variants: Set<OnlineMetadataVariant> = OnlineMetadataVariant.of(release.group)

    override fun toString(): String = "OnlineReleaseMatch($variants)"
}

/** One place of the chosen recording on the chosen release. */
class OnlineTrackMatch internal constructor(
    val occurrence: MusicBrainzTrackOccurrence,
    /** Of this track, whose length may differ from the recording's; the recording's where it states none. */
    val duration: OnlineDurationEvidence
) {
    override fun toString(): String = "OnlineTrackMatch($occurrence, $duration)"
}
