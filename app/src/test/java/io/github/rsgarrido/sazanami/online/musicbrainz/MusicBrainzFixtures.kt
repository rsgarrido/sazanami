package io.github.rsgarrido.sazanami.online.musicbrainz

/** Synthetic MusicBrainz responses in the documented JSON shape. No real records. */
internal object MusicBrainzFixtures {
    const val ARTIST_ID = "0b30a7c9-3d47-4f5a-a6c6-5b5c0c0e7b88"
    const val OTHER_ARTIST_ID = "6a2b6d3e-1f0c-4e9a-9d1b-2c3d4e5f6a7b"

    fun artist(
        id: String? = ARTIST_ID,
        name: String? = "Sazanami Test Ensemble",
        disambiguation: String? = "Synthetic test ensemble",
        score: String = "100",
        extra: String = ""
    ): String = buildString {
        append("{")
        append("\"id\":").append(quoted(id)).append(',')
        append("\"type\":\"Group\",\"type-id\":\"e431f5f6-b5d2-343d-8b36-72607fffb74b\",")
        append("\"score\":").append(score).append(',')
        append("\"name\":").append(quoted(name)).append(',')
        append("\"sort-name\":\"Test Ensemble, Sazanami\",")
        append("\"country\":\"JP\",")
        append("\"area\":{\"id\":\"2db42837-c832-3c27-b4a3-08198f75693c\",\"type\":\"Country\",\"name\":\"Japan\"},")
        append("\"disambiguation\":").append(quoted(disambiguation)).append(',')
        append("\"life-span\":{\"begin\":\"2001-04\",\"end\":null,\"ended\":null},")
        append("\"aliases\":[{\"name\":\"SzTE\",\"locale\":null}],\"tags\":[{\"count\":1,\"name\":\"synthetic\"}]")
        append(extra)
        append("}")
    }

    fun search(vararg artists: String, count: Int = artists.size): String =
        "{\"created\":\"2026-12-20T00:00:00.000Z\",\"count\":$count,\"offset\":0,\"artists\":[${artists.joinToString(",")}]}"

    fun relation(
        resource: String,
        type: String = "wikidata",
        ended: Boolean = false,
        targetType: String = "url"
    ): String =
        "{\"type\":\"$type\",\"type-id\":\"689870a4-a1e4-4912-b17f-7b2664215698\",\"target-type\":\"$targetType\"," +
            "\"direction\":\"forward\",\"ended\":$ended,\"begin\":null,\"end\":null,\"attributes\":[]," +
            "\"url\":{\"id\":\"1f0e2d3c-4b5a-4968-8776-655443322110\",\"resource\":${quoted(resource)}}}"

    fun lookup(id: String = ARTIST_ID, vararg relations: String): String =
        "{\"id\":\"$id\",\"name\":\"Sazanami Test Ensemble\",\"sort-name\":\"Test Ensemble, Sazanami\"," +
            "\"disambiguation\":\"Synthetic test ensemble\",\"type\":\"Group\",\"country\":\"JP\"," +
            "\"relations\":[${relations.joinToString(",")}]}"

    fun quoted(value: String?): String = value?.let { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" } ?: "null"
}
