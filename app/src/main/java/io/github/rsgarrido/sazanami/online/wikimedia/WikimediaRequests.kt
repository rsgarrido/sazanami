package io.github.rsgarrido.sazanami.online.wikimedia

import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineHttpRequest
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogRequest
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogText
import io.github.rsgarrido.sazanami.online.catalog.WikidataEntityId

/**
 * Builds Wikimedia requests from validated identifiers only: a Wikidata item id, Commons file
 * names and thumbnail URLs that passed the provider's endpoint policy. Every value is
 * percent-encoded, so none can add a parameter; requests are read-only GETs of the Action API
 * with JSON output, or a thumbnail download. No search text is ever sent to Wikimedia.
 */
object WikimediaRequests {
    /** Files per image information request, batched as the API etiquette recommends. */
    const val MAX_FILES_PER_REQUEST = 10

    /**
     * The file description fields requested, which keep the response small. Copyright and
     * credit only: descriptions and categories are never needed.
     */
    internal val METADATA_FIELDS = listOf(
        "LicenseShortName",
        "LicenseUrl",
        "License",
        "Artist",
        "Credit",
        "UsageTerms",
        "AttributionRequired",
        "Copyrighted",
        "Restrictions"
    )

    /** One property's statements of one item (wbgetclaims), without references. */
    fun entityClaims(
        feature: OnlineFeature,
        entity: WikidataEntityId,
        property: WikidataEntityProperty
    ): OnlineCatalogRequest = OnlineCatalogRequest.Valid(
        apiRequest(
            feature = feature,
            baseUrl = WikimediaProvider.WIKIDATA_BASE_URL,
            parameters = listOf(
                "action" to "wbgetclaims",
                "entity" to entity.value,
                "property" to property.id,
                "props" to "",
                "format" to "json",
                "formatversion" to "2"
            ),
            maxResponseBytes = WikimediaProvider.MAX_CLAIMS_RESPONSE_BYTES
        )
    )

    /**
     * Description, size, license metadata and a thumbnail URL rendered at a standard [width] for
     * up to [MAX_FILES_PER_REQUEST] files of one artist (never one request per search result).
     */
    fun imageInfo(
        feature: OnlineFeature,
        files: List<CommonsFileName>,
        width: WikimediaThumbnailWidth
    ): OnlineCatalogRequest {
        val unique = files.distinct()
        if (unique.isEmpty()) return OnlineCatalogRequest.Invalid(OnlineCatalogQueryProblem.NO_ITEMS)
        if (unique.size > MAX_FILES_PER_REQUEST) return OnlineCatalogRequest.Invalid(OnlineCatalogQueryProblem.TOO_MANY_ITEMS)
        return OnlineCatalogRequest.Valid(
            apiRequest(
                feature = feature,
                baseUrl = WikimediaProvider.COMMONS_BASE_URL,
                parameters = listOf(
                    "action" to "query",
                    "prop" to "imageinfo",
                    "titles" to unique.joinToString("|") { it.pageTitle },
                    "iiprop" to "url|size|mime|extmetadata",
                    "iiurlwidth" to width.pixels.toString(),
                    "iiextmetadatafilter" to METADATA_FIELDS.joinToString("|"),
                    "iiextmetadatalanguage" to "en",
                    "format" to "json",
                    "formatversion" to "2"
                ),
                maxResponseBytes = WikimediaProvider.MAX_IMAGE_INFO_RESPONSE_BYTES
            )
        )
    }

    /**
     * Downloads one rendered thumbnail, e.g. into staging. Only raster image types are accepted,
     * and the body may not exceed [WikimediaProvider.MAX_THUMBNAIL_BYTES].
     */
    fun thumbnail(feature: OnlineFeature, thumbnail: CommonsThumbnail): OnlineCatalogRequest =
        OnlineCatalogRequest.Valid(
            OnlineHttpRequest(
                feature = feature,
                url = thumbnail.url,
                endpointPolicy = WikimediaProvider.descriptor.endpointPolicy,
                acceptedContentTypes = WikimediaProvider.THUMBNAIL_TYPES,
                maxResponseBytes = WikimediaProvider.MAX_THUMBNAIL_BYTES
            )
        )

    private fun apiRequest(
        feature: OnlineFeature,
        baseUrl: String,
        parameters: List<Pair<String, String>>,
        maxResponseBytes: Long
    ) = OnlineHttpRequest(
        feature = feature,
        url = "$baseUrl${WikimediaProvider.API_PATH}?${OnlineCatalogText.query(parameters)}",
        endpointPolicy = WikimediaProvider.descriptor.endpointPolicy,
        acceptedContentTypes = setOf(WikimediaProvider.JSON),
        maxResponseBytes = maxResponseBytes
    )
}
