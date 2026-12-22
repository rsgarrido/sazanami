package io.github.rsgarrido.sazanami.online.albumartwork

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineRetryAfter
import io.github.rsgarrido.sazanami.online.OnlineStagedFile
import io.github.rsgarrido.sazanami.online.artistpictures.SyntheticArtistPictureImages
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.coverart.CoverArtImage
import io.github.rsgarrido.sazanami.online.coverart.CoverArtImageId
import io.github.rsgarrido.sazanami.online.coverart.CoverArtListing
import io.github.rsgarrido.sazanami.online.coverart.CoverArtSize
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtworkIndicators
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzMedium
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRelease
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseCandidate
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseLabel
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseLookup
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchQuery
import java.util.Locale
import kotlin.math.hypot
import kotlinx.coroutines.delay

/**
 * Debug builds only: online album artwork discovery is exercised with
 * [SyntheticOnlineAlbumArtworkSource]. No release or benchmark build contains this file; theirs
 * declares no source at all.
 */
internal object OnlineAlbumArtworkDevelopment {
    val source: OnlineAlbumArtworkSource? = SyntheticOnlineAlbumArtworkSource
}

/**
 * Made-up releases and artwork for exercising discovery and previews. Nothing is sent anywhere:
 * "downloads" are original abstract images generated on the device and staged like real ones, so
 * verification, staging limits and cleanup behave as for the real providers. Every call still
 * runs inside the operation manager's album artwork operation, so consent, revocation and
 * cancellation apply alike. The same request always has the same answer.
 *
 * The search returns editions of one album, told apart only by their details:
 * 1. a complete record: front, back, a front with its spine, a booklet, and a pending image;
 * 2. a two-disc edition whose artwork is one sleeve scan showing both sides, and a small front;
 * 3. a record stating only its title, without artwork;
 * 4. artwork that is still pending or of unknown approval only;
 * 5. problem images: mislabeled, damaged, unsafe dimensions, missing;
 * 6. artwork that was withdrawn;
 * 7. a lookup answered with another release;
 * 8. a release that no longer exists.
 *
 * Include one of these tags in the title to choose a search outcome: `#empty`, `#single`,
 * `#offline`, `#metered`, `#cooldown`, `#unavailable`, `#rejected`, `#malformed`, `#crash`,
 * `#slow` (8 s, to try cancelling), `#many` (a truncated page).
 */
internal object SyntheticOnlineAlbumArtworkSource : OnlineAlbumArtworkSource {
    override val sourceId: String = OnlineAlbumArtworkFeatureAvailability.SYNTHETIC_SOURCE_ID
    override val isSynthetic: Boolean = true
    override val developmentNoticeRes: Int = R.string.online_album_artwork_synthetic_notice

    private const val LATENCY_MILLIS = 700L
    private const val SLOW_LATENCY_MILLIS = 8_000L
    private const val FIXED_RELEASES = 8
    private const val MAX_RELEASES = 25
    private const val TITLE = "Synthetic Album"
    private const val ARTIST = "Synthetic Artist"

    // Identifiers in ranges real records do not use, so they can never be mistaken for them.
    internal fun releaseId(index: Int) = MusicBrainzId.parse("00000000-0000-4000-9000-%012d".format(Locale.ROOT, index))!!
    private val groupId = MusicBrainzId.parse("00000000-0000-4000-a000-000000000001")!!
    internal fun imageId(release: Int, image: Int) =
        CoverArtImageId.parse("9%015d%03d".format(Locale.ROOT, release, image))!!

    /** How an image's synthetic download turns out. */
    private enum class Delivery { INTACT, MISLABELED, DAMAGED, UNSAFE_DIMENSIONS, MISSING }

    /** [widthRatio] is the width relative to the height, e.g. 2 for an unfolded sleeve. */
    private class Picture(val image: CoverArtImage, val widthRatio: Int, val delivery: Delivery)

    private fun picture(
        release: Int,
        index: Int,
        vararg types: String,
        front: Boolean = false,
        back: Boolean = false,
        approved: Boolean? = true,
        comment: String? = null,
        sizes: Set<CoverArtSize> = CoverArtSize.entries.toSet(),
        widthRatio: Int = 1,
        delivery: Delivery = Delivery.INTACT
    ) = Picture(
        CoverArtImage(
            release = releaseId(release),
            id = imageId(release, index),
            types = types.toList(),
            isFront = front,
            isBack = back,
            isCommunityApproved = approved,
            comment = comment,
            availableSizes = sizes
        ),
        widthRatio,
        delivery
    )

    private val pictures: Map<Int, List<Picture>> = mapOf(
        1 to listOf(
            picture(1, 1, "Front", front = true),
            picture(1, 2, "Back", back = true),
            picture(1, 3, "Front", "Spine", comment = "Synthetic scan with the spine"),
            picture(1, 4, "Booklet", comment = "Synthetic pages 2 and 3", widthRatio = 2),
            picture(1, 5, "Medium", approved = false)
        ),
        2 to listOf(
            picture(2, 1, "Front", "Back", "Spine", front = true, back = true, comment = "Synthetic unfolded sleeve", widthRatio = 2),
            picture(2, 2, "Front", sizes = setOf(CoverArtSize.SMALL)),
            picture(2, 3),
            picture(2, 4, "Poster", sizes = emptySet())
        ),
        4 to listOf(
            picture(4, 1, "Front", front = true, approved = false),
            picture(4, 2, "Back", back = true, approved = null)
        ),
        5 to listOf(
            picture(5, 1, "Front", front = true, comment = "Synthetic mislabeled download", delivery = Delivery.MISLABELED),
            picture(5, 2, "Back", back = true, comment = "Synthetic damaged download", delivery = Delivery.DAMAGED),
            picture(5, 3, "Tray", comment = "Synthetic unsafe dimensions", delivery = Delivery.UNSAFE_DIMENSIONS),
            picture(5, 4, "Obi", comment = "Synthetic missing file", delivery = Delivery.MISSING)
        )
    )

    override suspend fun searchReleases(
        operation: OnlineOperationScope,
        query: MusicBrainzReleaseSearchQuery
    ): OnlineCatalogResult<MusicBrainzReleaseSearchPage> {
        val text = query.title
        request(operation, text)?.let { return OnlineCatalogResult.Failed(it) }
        val title = text.replace(Regex("#\\w+"), "").trim().ifEmpty { TITLE }
        val artist = query.artist ?: ARTIST
        val many = tag(text, "many")
        val available = when {
            tag(text, "empty") -> 0
            tag(text, "single") -> 1
            many -> MAX_RELEASES
            else -> FIXED_RELEASES
        }
        val candidates = (1..minOf(available, query.limit)).map { index ->
            MusicBrainzReleaseCandidate(release(index, title, artist, withArtwork = false), score = 101 - index)
        }
        return OnlineCatalogResult.Found(
            MusicBrainzReleaseSearchPage(
                candidates,
                totalCount = if (many) 250 else available,
                skippedRecords = if (many) 1 else 0,
                truncated = many
            )
        )
    }

    override suspend fun lookupRelease(
        operation: OnlineOperationScope,
        release: MusicBrainzId
    ): OnlineCatalogResult<MusicBrainzReleaseLookup> {
        request(operation)
        val index = (1..MAX_RELEASES).firstOrNull { releaseId(it) == release } ?: return OnlineCatalogResult.NotFound
        return when (index) {
            8 -> OnlineCatalogResult.NotFound
            7 -> OnlineCatalogResult.Found(MusicBrainzReleaseLookup.DifferentRelease(releaseId(1)))
            else -> OnlineCatalogResult.Found(MusicBrainzReleaseLookup.Matched(release(index, TITLE, ARTIST, withArtwork = true)))
        }
    }

    override suspend fun listArtwork(
        operation: OnlineOperationScope,
        release: MusicBrainzId
    ): OnlineCatalogResult<CoverArtListing> {
        request(operation)
        val listed = pictures.entries.firstOrNull { (index, _) -> releaseId(index) == release }?.value
            ?: return OnlineCatalogResult.NotFound
        return OnlineCatalogResult.Found(CoverArtListing(release, listed.map { it.image }, skippedRecords = 0, truncated = false))
    }

    override suspend fun stageImage(
        operation: OnlineOperationScope,
        image: CoverArtImage,
        size: CoverArtSize
    ): OnlineCatalogResult<OnlineStagedFile> {
        request(operation)
        val picture = pictures.values.flatten().firstOrNull { it.image.id == image.id && it.image.release == image.release }
            ?: return OnlineCatalogResult.NotFound
        val width = size.pixels
        val height = size.pixels / picture.widthRatio
        // Any stable number will do: it only picks the colors.
        val seed = (image.id.value.toLong() % 1_000_003L).toInt()
        val showsBack = OnlineAlbumArtworkKind.of(picture.image) == OnlineAlbumArtworkKind.BACK
        val (bytes, mediaType) = when (picture.delivery) {
            Delivery.INTACT -> SyntheticAlbumArtworkImages.cover(width, height, seed, showsBack) to "image/png"
            Delivery.MISLABELED -> SyntheticAlbumArtworkImages.cover(width, height, seed, showsBack) to "image/jpeg"
            Delivery.DAMAGED -> SyntheticAlbumArtworkImages.cover(width, height, seed, showsBack).let { it.copyOf(it.size - 64) } to "image/png"
            Delivery.UNSAFE_DIMENSIONS -> SyntheticArtistPictureImages.unsafeDimensions() to "image/png"
            Delivery.MISSING -> return OnlineCatalogResult.NotFound
        }
        operation.ensureAuthorized()
        val staged = operation.stageLocal(bytes, mediaType)
            ?: return OnlineCatalogResult.Failed(OnlineCatalogFailure(OnlineCatalogFailureReason.STORAGE_LIMIT))
        return OnlineCatalogResult.Found(staged)
    }

    /** Release 3 and those past the fixed ones state only what MusicBrainz always states. */
    private fun release(index: Int, title: String, artist: String, withArtwork: Boolean): MusicBrainzRelease {
        val bare = index == 3 || index > FIXED_RELEASES
        val twoDiscs = index == 2
        val media = when {
            bare -> emptyList()
            twoDiscs -> listOf(MusicBrainzMedium(1, "CD", 12), MusicBrainzMedium(2, "CD", 9))
            else -> listOf(MusicBrainzMedium(1, if (index % 2 == 0) "12\" Vinyl" else "CD", 12))
        }
        return MusicBrainzRelease(
            id = releaseId(index),
            releaseGroupId = groupId.takeUnless { bare },
            title = title,
            artistCredit = artist.takeUnless { bare },
            date = "${2000 + index}-05-01".takeUnless { bare },
            country = listOf("JP", "XW", "GB", "US")[index % 4].takeUnless { bare },
            status = "Official".takeUnless { bare },
            disambiguation = descriptions[index],
            labels = if (bare) emptyList() else listOf(MusicBrainzReleaseLabel("Synthetic Label", "SYN-%03d".format(Locale.ROOT, index))),
            barcode = null,
            media = media,
            mediaCount = media.size.takeUnless { bare },
            trackCount = media.sumOf { it.trackCount ?: 0 }.takeUnless { bare },
            // Search results do not describe artwork; lookups do.
            artwork = when {
                !withArtwork || bare -> null
                index == 6 -> MusicBrainzArtworkIndicators(
                    hasArtwork = false, hasFront = false, hasBack = false, imageCount = 0, isDarkened = true
                )
                else -> MusicBrainzArtworkIndicators(
                    hasArtwork = true, hasFront = true, hasBack = true, imageCount = pictures[index]?.size, isDarkened = false
                )
            }
        )
    }

    private val descriptions = mapOf(
        1 to "synthetic edition with complete artwork",
        2 to "synthetic two-disc edition",
        4 to "synthetic edition with pending artwork",
        5 to "synthetic edition with problem images",
        6 to "synthetic edition with withdrawn artwork",
        7 to "synthetic edition that was replaced",
        8 to "synthetic edition that was deleted"
    )

    /** Waits like a request would (cancellable), then reports the tagged failure, if any. */
    private suspend fun request(operation: OnlineOperationScope, text: String = ""): OnlineCatalogFailure? {
        requireAlbumArtwork(operation)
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

/**
 * Original abstract covers in colors chosen by a seed: concentric rings for a front (and anything
 * else), bars like a track list for a back. Not derived from any image.
 */
internal object SyntheticAlbumArtworkImages {
    fun cover(width: Int, height: Int, seed: Int, back: Boolean): ByteArray {
        require(width in 1..1_200 && height in 1..1_200)
        val rowBytes = 1 + width * 3
        val raw = ByteArray(rowBytes * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val marked = if (back) {
                    x in width / 6..width * 2 / 3 && y > height / 6 && y * 24 / height % 2 == 0
                } else {
                    (hypot(x - width / 2.0, y - height / 2.0) * 20 / height).toInt() % 2 == 0
                }
                val shade = if (marked) 60 else 170 + y * 60 / height
                val at = y * rowBytes + 1 + x * 3
                for (channel in 0 until 3) raw[at + channel] = (shade * (40 + (seed * 37 + channel * 53) % 60) / 100).toByte()
            }
        }
        return SyntheticArtistPictureImages.encode(width, height, raw)
    }
}
