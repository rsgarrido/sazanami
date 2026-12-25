package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzFixtures.quoted

/** Synthetic MusicBrainz release responses in the documented JSON shape. No real records. */
internal object MusicBrainzReleaseFixtures {
    const val RELEASE_ID = "11111111-2222-4333-8444-555555555555"
    const val OTHER_RELEASE_ID = "22222222-3333-4444-8555-666666666666"
    const val GROUP_ID = "33333333-4444-4555-8666-777777777777"

    /** The parts are raw JSON, so tests can leave them out (null) or break them. */
    fun release(
        id: String? = RELEASE_ID,
        title: String? = "Synthetic Tides",
        credit: String? = "[{\"name\":\"Sazanami Test Ensemble\",\"artist\":{\"id\":\"${MusicBrainzFixtures.ARTIST_ID}\",\"name\":\"Ensemble\"}}]",
        group: String? = "{\"id\":\"$GROUP_ID\",\"primary-type\":\"Album\"}",
        date: String? = "\"2004-05-01\"",
        country: String? = "\"JP\"",
        status: String? = "\"Official\"",
        disambiguation: String? = "\"synthetic remaster\"",
        labels: String? = "[{\"catalog-number\":\"SZN-001\",\"label\":{\"id\":\"$OTHER_RELEASE_ID\",\"name\":\"Test Label\"}}]",
        barcode: String? = "\"4900000000000\"",
        media: String? = "[${medium()}]",
        trackCount: String? = null,
        artwork: String? = null,
        score: String? = "100"
    ): String = listOfNotNull(
        "\"id\":${quoted(id)}",
        "\"title\":${quoted(title)}",
        score?.let { "\"score\":$it" },
        credit?.let { "\"artist-credit\":$it" },
        group?.let { "\"release-group\":$it" },
        date?.let { "\"date\":$it" },
        country?.let { "\"country\":$it" },
        status?.let { "\"status\":$it" },
        disambiguation?.let { "\"disambiguation\":$it" },
        labels?.let { "\"label-info\":$it" },
        barcode?.let { "\"barcode\":$it" },
        media?.let { "\"media\":$it" },
        trackCount?.let { "\"track-count\":$it" },
        artwork?.let { "\"cover-art-archive\":$it" }
    ).joinToString(",", "{", "}")

    /** A record with only what MusicBrainz always states. */
    fun bareRelease(id: String = RELEASE_ID): String = release(
        id = id, credit = null, group = null, date = null, country = null, status = null, disambiguation = null,
        labels = null, barcode = null, media = null, score = null
    )

    fun medium(position: Int = 1, format: String? = "CD", tracks: Int? = 12): String =
        "{\"position\":$position,\"format\":${quoted(format)},\"disc-count\":7,\"track-count\":$tracks}"

    fun search(vararg releases: String, count: Int = releases.size, offset: Int = 0): String =
        "{\"created\":\"2026-12-20T00:00:00.000Z\",\"count\":$count,\"offset\":$offset,\"releases\":[${releases.joinToString(",")}]}"
}
