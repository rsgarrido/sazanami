package io.github.rsgarrido.sazanami.online.artistpictures

import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.catalog.WikidataEntityId
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaThumbnailWidth

/** Why the chosen artist has no pictures to offer. */
enum class ArtistPictureUnavailability {
    /** MusicBrainz has no artist with this identifier (any more). */
    ARTIST_NOT_FOUND,

    /** The artist has no current Wikidata link on MusicBrainz. */
    NO_WIKIDATA_LINK,

    /** The artist links to several Wikidata items, so which one shows them is unclear. */
    AMBIGUOUS_WIKIDATA_LINK,

    /** Wikidata has no such item (any more). */
    WIKIDATA_ITEM_NOT_FOUND,

    /** The Wikidata item names other MusicBrainz artists and not this one. */
    CONFLICTING_MUSICBRAINZ_LINK,

    /** The item states no image (P18). */
    NO_IMAGE_STATEMENT,

    /** Images are stated, but none can be offered; see [ArtistPictureDiscovery.rejected]. */
    NO_ELIGIBLE_IMAGE
}

/** The outcome of looking up pictures for one explicitly chosen artist. */
class ArtistPictureDiscovery internal constructor(
    val artist: MusicBrainzId,
    /** The Wikidata item the pictures come from, once the link was confirmed. */
    val entity: WikidataEntityId?,
    /** At most [ArtistPictureDiscoverer.MAX_OPTIONS] pictures, preferred statements first. */
    val options: List<ArtistPictureOption>,
    /** Stated pictures that are not offered, with the reason. */
    val rejected: List<RejectedArtistPicture>,
    /** Null when there are options. */
    val unavailability: ArtistPictureUnavailability?,
    /** True when the item stated more images than are considered. */
    val truncated: Boolean
) {
    override fun toString(): String =
        "ArtistPictureDiscovery(options=${options.size}, rejected=${rejected.map { it.reason }}, $unavailability)"
}

/**
 * Finds picture options for the one MusicBrainz artist the user chose, never for search results:
 *
 * 1. MusicBrainz: the artist's current Wikidata relationship. None, or more than one, ends here.
 * 2. Wikidata: the item's MusicBrainz artist IDs (P434). If it states any and none is this
 *    artist, the link is contradicted and nothing is offered.
 * 3. Wikidata: the item's image statements (P18) only, preferred first, at most
 *    [MAX_OPTIONS] files.
 * 4. Commons: one batched description request for those files, with [THUMBNAIL_WIDTH] thumbnails.
 *    Each file is offered only if [ArtistPictureEligibility] accepts its license and provenance.
 *
 * Nothing is downloaded here, and nothing is selected for the user. Every step runs in the
 * caller's artist pictures operation, sequentially, through the shared provider throttles.
 */
internal object ArtistPictureDiscoverer {
    const val MAX_OPTIONS = 5
    val THUMBNAIL_WIDTH = WikimediaThumbnailWidth.W1280

    suspend fun discover(
        source: OnlineArtistPictureSource,
        operation: OnlineOperationScope,
        artist: MusicBrainzId
    ): OnlineCatalogResult<ArtistPictureDiscovery> {
        require(operation.feature == OnlineFeature.ARTIST_PICTURES) { "Not an artist pictures operation" }
        val details = when (val result = source.artistDetails(operation, artist)) {
            is OnlineCatalogResult.Found -> result.value
            OnlineCatalogResult.NotFound -> return unavailable(artist, null, ArtistPictureUnavailability.ARTIST_NOT_FOUND)
            is OnlineCatalogResult.Failed -> return result
        }
        val entity = when (details.wikidataEntities.distinct().size) {
            0 -> return unavailable(artist, null, ArtistPictureUnavailability.NO_WIKIDATA_LINK)
            1 -> details.wikidataEntities.first()
            else -> return unavailable(artist, null, ArtistPictureUnavailability.AMBIGUOUS_WIKIDATA_LINK)
        }

        when (val backLinks = source.musicBrainzArtists(operation, entity)) {
            is OnlineCatalogResult.Found -> if (backLinks.value.isNotEmpty() && artist !in backLinks.value) {
                return unavailable(artist, null, ArtistPictureUnavailability.CONFLICTING_MUSICBRAINZ_LINK)
            }
            OnlineCatalogResult.NotFound -> return unavailable(artist, null, ArtistPictureUnavailability.WIKIDATA_ITEM_NOT_FOUND)
            is OnlineCatalogResult.Failed -> return backLinks
        }

        val statements = when (val result = source.imageFiles(operation, entity)) {
            is OnlineCatalogResult.Found -> result.value
            OnlineCatalogResult.NotFound -> return unavailable(artist, entity, ArtistPictureUnavailability.WIKIDATA_ITEM_NOT_FOUND)
            is OnlineCatalogResult.Failed -> return result
        }
        val files = statements.files.distinct().take(MAX_OPTIONS)
        val truncated = statements.truncated || statements.files.distinct().size > files.size
        if (files.isEmpty()) return unavailable(artist, entity, ArtistPictureUnavailability.NO_IMAGE_STATEMENT, truncated)

        val page = when (val result = source.imageInfo(operation, files, THUMBNAIL_WIDTH)) {
            is OnlineCatalogResult.Found -> result.value
            OnlineCatalogResult.NotFound -> null
            is OnlineCatalogResult.Failed -> return result
        }
        val described = page?.images.orEmpty().associateBy { it.file }
        val options = mutableListOf<ArtistPictureOption>()
        val rejected = mutableListOf<RejectedArtistPicture>()
        files.forEach { file ->
            val info = described[file]
            if (info == null) {
                rejected += RejectedArtistPicture(file, ArtistPictureRejection.FILE_MISSING)
                return@forEach
            }
            when (val decision = ArtistPictureEligibility.evaluate(source.sourceId, artist, entity, info)) {
                is ArtistPictureEligibility.Decision.Eligible -> options += decision.option
                is ArtistPictureEligibility.Decision.Ineligible -> rejected += RejectedArtistPicture(file, decision.reason)
            }
        }
        return OnlineCatalogResult.Found(
            ArtistPictureDiscovery(
                artist = artist,
                entity = entity,
                options = options.take(MAX_OPTIONS),
                rejected = rejected,
                unavailability = if (options.isEmpty()) ArtistPictureUnavailability.NO_ELIGIBLE_IMAGE else null,
                truncated = truncated
            )
        )
    }

    private fun unavailable(
        artist: MusicBrainzId,
        entity: WikidataEntityId?,
        reason: ArtistPictureUnavailability,
        truncated: Boolean = false
    ) = OnlineCatalogResult.Found(ArtistPictureDiscovery(artist, entity, emptyList(), emptyList(), reason, truncated))
}
