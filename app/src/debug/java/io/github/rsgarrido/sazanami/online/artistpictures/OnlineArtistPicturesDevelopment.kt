package io.github.rsgarrido.sazanami.online.artistpictures

import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineRetryAfter
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.catalog.WikidataEntityId
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistCandidate
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistDetails
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistSearchQuery
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsFileName
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsImageInfo
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsImageInfoPage
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsImageMetadata
import io.github.rsgarrido.sazanami.online.wikimedia.WikidataImageFiles
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaThumbnailWidth
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * Debug builds only: online artist picture discovery is exercised with
 * [SyntheticOnlineArtistPictureSource]. No release or benchmark build contains this file; theirs
 * declares no source at all.
 */
internal object OnlineArtistPicturesDevelopment {
    val source: OnlineArtistPictureSource? = SyntheticOnlineArtistPictureSource
}

/**
 * Made-up artists and pictures for manually exercising discovery on a device. Nothing is sent
 * anywhere, but every call still runs inside the operation manager's artist pictures operation,
 * so consent, revocation and cancellation behave as for the real providers. All names, credits
 * and licenses are invented, and no record points to a real web page or file.
 *
 * The search returns four same-named artists, told apart only by their disambiguation:
 * the first has two pictures, the second no Wikidata link, the third a Wikidata item without an
 * image, and the fourth a picture with a personality-rights restriction and no license.
 *
 * Include one of these tags in the search text to choose an outcome: `#empty`, `#offline`,
 * `#metered`, `#cooldown`, `#unavailable`, `#rejected`, `#malformed`, `#crash`,
 * `#slow` (8 s, to try cancelling), `#many` (a truncated page).
 */
internal object SyntheticOnlineArtistPictureSource : OnlineArtistPictureSource {
    override val sourceId: String = OnlineArtistPicturesFeatureAvailability.SYNTHETIC_SOURCE_ID
    override val isSynthetic: Boolean = true

    private const val LATENCY_MILLIS = 700L
    private const val SLOW_LATENCY_MILLIS = 8_000L

    // Identifiers in ranges real records do not use, so they can never be mistaken for them.
    private fun artistId(index: Int) = MusicBrainzId.parse("00000000-0000-4000-8000-%012d".format(Locale.ROOT, index))!!
    private fun entityId(index: Int) = WikidataEntityId.parse("Q99999999990$index")!!
    private fun file(name: String) = CommonsFileName.parse(name)!!

    private val portraitFiles = listOf(file("Synthetic artist portrait.jpg"), file("Synthetic artist on stage.png"))
    private val restrictedFile = file("Synthetic artist restricted.jpg")

    override suspend fun searchArtists(
        operation: OnlineOperationScope,
        query: MusicBrainzArtistSearchQuery
    ): OnlineCatalogResult<MusicBrainzArtistSearchPage> {
        val text = query.text
        failure(operation, text)?.let { return OnlineCatalogResult.Failed(it) }
        if (tag(text, "empty")) {
            return OnlineCatalogResult.Found(MusicBrainzArtistSearchPage(emptyList(), totalCount = 0, skippedRecords = 0, truncated = false))
        }
        val name = text.replace(Regex("#\\w+"), "").trim().ifEmpty { "Synthetic Artist" }
        val many = tag(text, "many")
        val candidates = buildList {
            add(candidate(1, name, "Synthetic band with two pictures", "Group", "JP", "Japan", "2001", null, 100))
            add(candidate(2, name, "Synthetic pianist without a Wikidata link", "Person", "US", "United States", "1950", "2010", 97))
            add(candidate(3, name, "Synthetic project without a picture", "Group", null, null, null, null, 88))
            add(candidate(4, name, "Synthetic singer with a restricted picture", "Person", "BR", "Brazil", "1989", null, 75))
            if (many) (5..query.limit.coerceAtMost(25)).forEach { index ->
                add(candidate(index, "$name $index", "Synthetic namesake $index", null, null, null, null, null, 70 - index))
            }
        }.take(query.limit)
        return OnlineCatalogResult.Found(
            MusicBrainzArtistSearchPage(candidates, totalCount = if (many) 250 else candidates.size, skippedRecords = if (many) 1 else 0, truncated = many)
        )
    }

    override suspend fun artistDetails(
        operation: OnlineOperationScope,
        artist: MusicBrainzId
    ): OnlineCatalogResult<MusicBrainzArtistDetails> {
        failure(operation, "")
        val index = (1..25).firstOrNull { artistId(it) == artist } ?: return OnlineCatalogResult.NotFound
        val links = when (index) {
            1, 3, 4 -> listOf(entityId(index))
            else -> emptyList()
        }
        return OnlineCatalogResult.Found(
            MusicBrainzArtistDetails(artist, "Synthetic Artist", "Synthetic artist $index", null, links, relationsTruncated = false)
        )
    }

    override suspend fun imageFiles(
        operation: OnlineOperationScope,
        entity: WikidataEntityId
    ): OnlineCatalogResult<WikidataImageFiles> {
        failure(operation, "")
        val files = when (entity) {
            entityId(1) -> portraitFiles
            entityId(3) -> emptyList()
            entityId(4) -> listOf(restrictedFile)
            else -> return OnlineCatalogResult.NotFound
        }
        return OnlineCatalogResult.Found(WikidataImageFiles(entity, files, skippedStatements = 0, truncated = false))
    }

    override suspend fun imageInfo(
        operation: OnlineOperationScope,
        files: List<CommonsFileName>,
        width: WikimediaThumbnailWidth
    ): OnlineCatalogResult<CommonsImageInfoPage> {
        failure(operation, "")
        val known = files.distinct().filter { it in portraitFiles || it == restrictedFile }
        val images = known.map { file ->
            val restricted = file == restrictedFile
            CommonsImageInfo(
                file = file,
                descriptionPageUrl = null,
                mediaType = if (file.value.endsWith(".png")) "image/png" else "image/jpeg",
                width = 1600,
                height = 1200,
                sizeBytes = 420_000L,
                // Previews of synthetic pictures are produced locally in a later session.
                thumbnail = null,
                metadata = CommonsImageMetadata(
                    licenseShortName = if (restricted) null else "CC BY-SA 4.0",
                    licenseUrl = null,
                    licenseCode = if (restricted) null else "cc-by-sa-4.0",
                    artist = "Synthetic Photographer",
                    credit = "Synthetic work",
                    usageTerms = if (restricted) null else "Creative Commons Attribution-Share Alike 4.0",
                    attributionRequired = !restricted,
                    copyrighted = true,
                    restrictions = if (restricted) setOf("personality") else emptySet()
                )
            )
        }
        return OnlineCatalogResult.Found(CommonsImageInfoPage(images, files.distinct() - known.toSet(), skippedPages = 0))
    }

    private fun candidate(
        index: Int,
        name: String,
        disambiguation: String,
        type: String?,
        country: String?,
        area: String?,
        begin: String?,
        end: String?,
        score: Int
    ) = MusicBrainzArtistCandidate(
        id = artistId(index),
        name = name,
        sortName = name,
        disambiguation = disambiguation,
        type = type,
        country = country,
        area = area,
        beginDate = begin,
        endDate = end,
        ended = end != null,
        score = score
    )

    /** Waits like a request would (cancellable), then reports the tagged failure, if any. */
    private suspend fun failure(operation: OnlineOperationScope, text: String): OnlineCatalogFailure? {
        operation.ensureAuthorized()
        delay(if (tag(text, "slow")) SLOW_LATENCY_MILLIS else LATENCY_MILLIS)
        operation.ensureAuthorized()
        if (tag(text, "crash")) error("Synthetic unexpected failure")
        val reason = when {
            tag(text, "offline") -> OnlineCatalogFailureReason.OFFLINE
            tag(text, "metered") -> OnlineCatalogFailureReason.NETWORK_RESTRICTED
            tag(text, "cooldown") -> OnlineCatalogFailureReason.RATE_LIMITED
            tag(text, "unavailable") -> OnlineCatalogFailureReason.PROVIDER_UNAVAILABLE
            tag(text, "rejected") -> OnlineCatalogFailureReason.INVALID_REQUEST
            tag(text, "malformed") -> OnlineCatalogFailureReason.MALFORMED_RESPONSE
            else -> return null
        }
        val retryAfter = if (reason == OnlineCatalogFailureReason.RATE_LIMITED) OnlineRetryAfter(30_000L) else null
        return OnlineCatalogFailure(reason, retryAfter = retryAfter)
    }

    private fun tag(text: String, name: String) = "#$name" in text.lowercase(Locale.ROOT)
}
