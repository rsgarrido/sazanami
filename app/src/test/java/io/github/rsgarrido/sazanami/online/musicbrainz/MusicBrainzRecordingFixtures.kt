package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzFixtures.quoted

/** Synthetic recording, release page and track responses in the documented JSON shape. No real records. */
internal object MusicBrainzRecordingFixtures {
    const val RECORDING_ID = "44444444-5555-4666-8777-888888888888"
    const val OTHER_RECORDING_ID = "55555555-6666-4777-8888-999999999999"
    const val CREDIT = "[{\"name\":\"Sazanami\",\"joinphrase\":\" feat. \",\"artist\":{\"name\":\"Sazanami Test Ensemble\"}}," +
        "{\"name\":\"Guest\",\"joinphrase\":\"\",\"artist\":{\"name\":\"A Guest\"}}]"

    fun trackId(number: Int) = "66666666-7777-4888-8999-%012d".format(number)

    fun recording(
        id: String? = RECORDING_ID,
        title: String? = "Synthetic Wave",
        length: String? = "213000",
        credit: String? = CREDIT,
        disambiguation: String? = "\"live, synthetic hall\"",
        video: String? = "null",
        first: String? = "\"1998-10\"",
        releases: String? = null,
        score: String? = "\"97\""
    ): String = listOfNotNull(
        "\"id\":${quoted(id)}",
        "\"title\":${quoted(title)}",
        score?.let { "\"score\":$it" },
        length?.let { "\"length\":$it" },
        credit?.let { "\"artist-credit\":$it" },
        disambiguation?.let { "\"disambiguation\":$it" },
        video?.let { "\"video\":$it" },
        first?.let { "\"first-release-date\":$it" },
        releases?.let { "\"releases\":$it" },
        "\"tags\":[{\"count\":1,\"name\":\"synthetic\"}]"
    ).joinToString(",", "{", "}")

    fun recordings(vararg records: String, count: Int? = records.size, offset: Int = 0): String =
        "{\"created\":\"2026-12-20T00:00:00.000Z\",\"count\":$count,\"offset\":$offset,\"recordings\":[${records.joinToString(",")}]}"

    fun releasePage(vararg releases: String, count: Int? = releases.size, offset: Int? = 0): String =
        "{\"release-count\":$count,\"release-offset\":$offset,\"releases\":[${releases.joinToString(",")}]}"

    fun track(
        number: Int,
        recording: String = RECORDING_ID,
        id: String = trackId(number),
        position: Int? = number,
        printed: String = "A$number",
        title: String? = "Synthetic Wave (album version)",
        credit: String? = CREDIT,
        length: String? = "214000"
    ): String = "{\"id\":\"$id\",\"position\":$position,\"number\":\"$printed\",\"title\":${quoted(title)},\"length\":$length," +
        "\"artist-credit\":$credit,\"recording\":${MusicBrainzRecordingFixtures.recording(recording, score = null)}}"

    fun disc(
        position: Int? = 1,
        tracks: List<String> = listOf(track(1)),
        count: Int? = tracks.size,
        extra: String = ""
    ): String = "{\"position\":$position,\"title\":\"\",\"format\":\"CD\",\"track-count\":$count,\"track-offset\":0," +
        "\"tracks\":[${tracks.joinToString(",")}]$extra}"

    fun releaseWithTracks(vararg media: String, id: String = MusicBrainzReleaseFixtures.RELEASE_ID): String =
        MusicBrainzReleaseFixtures.release(id = id, media = media.joinToString(",", "[", "]"), score = null)
}
