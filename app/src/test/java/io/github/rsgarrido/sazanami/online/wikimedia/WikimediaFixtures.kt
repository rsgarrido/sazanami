package io.github.rsgarrido.sazanami.online.wikimedia

/** Synthetic Wikidata and Commons API responses (formatversion=2). No real records or people. */
internal object WikimediaFixtures {
    const val FILE = "Synthetic test ensemble 2024.jpg"
    const val OTHER_FILE = "Synthetic test ensemble live.png"
    const val THUMBNAIL =
        "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/Synthetic_test_ensemble_2024.jpg/1280px-Synthetic_test_ensemble_2024.jpg"
    const val DESCRIPTION = "https://commons.wikimedia.org/wiki/File:Synthetic_test_ensemble_2024.jpg"

    fun statement(
        value: String,
        rank: String = "normal",
        property: String = "P18",
        datatype: String = "commonsMedia",
        snaktype: String = "value",
        valueJson: String = quoted(value)
    ): String {
        val datavalue = if (snaktype == "value") ",\"datavalue\":{\"value\":$valueJson,\"type\":\"string\"}" else ""
        return "{\"mainsnak\":{\"snaktype\":\"$snaktype\",\"property\":\"$property\",\"hash\":\"0f0e\"$datavalue," +
            "\"datatype\":\"$datatype\"},\"type\":\"statement\",\"id\":\"Q42\$5E2A\",\"rank\":\"$rank\"}"
    }

    fun claims(vararg statements: String, property: String = "P18"): String =
        "{\"claims\":{\"$property\":[${statements.joinToString(",")}]}}"

    fun error(code: String): String =
        "{\"error\":{\"code\":\"$code\",\"info\":\"Synthetic error text\",\"*\":\"See the API help\"},\"servedby\":\"mw-api-ext\"}"

    fun metadata(
        licenseShortName: String? = "CC BY-SA 4.0",
        licenseUrl: String? = "https://creativecommons.org/licenses/by-sa/4.0",
        license: String? = "cc-by-sa-4.0",
        artist: String? = "<a href=\"//commons.wikimedia.org/wiki/User:Synthetic\" title=\"User:Synthetic\">Synthetic Photographer</a>",
        credit: String? = "<span class=\"int-own-work\" lang=\"en\">Own work</span>",
        usageTerms: String? = "Creative Commons Attribution-Share Alike 4.0",
        attributionRequired: String? = "true",
        copyrighted: String? = "True",
        restrictions: String? = ""
    ): String = listOf(
        "LicenseShortName" to licenseShortName,
        "LicenseUrl" to licenseUrl,
        "License" to license,
        "Artist" to artist,
        "Credit" to credit,
        "UsageTerms" to usageTerms,
        "AttributionRequired" to attributionRequired,
        "Copyrighted" to copyrighted,
        "Restrictions" to restrictions
    ).filter { it.second != null }.joinToString(",", "{", "}") { (name, value) ->
        "\"$name\":{\"value\":${quoted(value)},\"source\":\"commons-desc-page\",\"hidden\":\"\"}"
    }

    fun page(
        title: String = "File:$FILE",
        thumbUrl: String? = THUMBNAIL,
        thumbWidth: Int = 1280,
        descriptionUrl: String? = DESCRIPTION,
        extmetadata: String = metadata(),
        mime: String = "image/jpeg"
    ): String {
        val thumb = thumbUrl?.let { ",\"thumburl\":${quoted(it)},\"thumbwidth\":$thumbWidth,\"thumbheight\":960" }.orEmpty()
        val description = descriptionUrl?.let { ",\"descriptionurl\":${quoted(it)}" }.orEmpty()
        return "{\"pageid\":101,\"ns\":6,\"title\":${quoted(title)},\"imagerepository\":\"local\"," +
            "\"imageinfo\":[{\"size\":2456789,\"width\":4000,\"height\":3000$thumb," +
            "\"url\":\"https://upload.wikimedia.org/wikipedia/commons/a/ab/Synthetic_test_ensemble_2024.jpg\"" +
            "$description,\"mime\":\"$mime\",\"extmetadata\":$extmetadata}]}"
    }

    fun missingPage(title: String): String = "{\"ns\":6,\"title\":${quoted(title)},\"missing\":true,\"known\":false}"

    fun imageInfo(vararg pages: String, normalized: String = ""): String {
        val normalization = if (normalized.isEmpty()) "" else "\"normalized\":[$normalized],"
        return "{\"batchcomplete\":true,\"query\":{$normalization\"pages\":[${pages.joinToString(",")}]}}"
    }

    fun quoted(value: String?): String = value?.let { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" } ?: "null"
}
