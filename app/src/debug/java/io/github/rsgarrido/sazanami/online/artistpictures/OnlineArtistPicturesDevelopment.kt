package io.github.rsgarrido.sazanami.online.artistpictures

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineRetryAfter
import io.github.rsgarrido.sazanami.online.OnlineStagedFile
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
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsThumbnail
import io.github.rsgarrido.sazanami.online.wikimedia.WikidataImageFiles
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaThumbnailWidth
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaUrls
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.roundToInt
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
 * Made-up artists and pictures for manually exercising discovery, download and import on a
 * device. Nothing is sent anywhere: "downloads" are original abstract images generated on the
 * device and staged like real ones, so verification, staging limits and cleanup behave as for the
 * real providers. Every call still runs inside the operation manager's artist pictures operation,
 * so consent, revocation and cancellation apply alike. All names, credits and licenses are
 * invented; the Commons addresses are derived from invented file names and describe no real file.
 *
 * The search returns same-named artists, told apart only by their disambiguation:
 * 1. three acceptable pictures (CC BY-SA 4.0; CC0, converted and scaled by the provider; public
 *    domain, unscaled);
 * 2. no Wikidata link;
 * 3. a Wikidata item without an image;
 * 4. pictures with restrictions: no license (rejected), CC BY 4.0 with a personality-rights
 *    restriction (offered), and a CC BY-SA 3.0 DE picture whose download is mislabeled;
 * 5. a Wikidata item that links back to another MusicBrainz artist;
 * 6. problem pictures: NonCommercial, conflicting license details, no author, a damaged
 *    download and a download with unsafe dimensions;
 * 7. two Wikidata links.
 *
 * Include one of these tags in the search text to choose an outcome: `#empty`, `#offline`,
 * `#metered`, `#cooldown`, `#unavailable`, `#rejected`, `#malformed`, `#crash`,
 * `#slow` (8 s, to try cancelling), `#many` (a truncated page).
 */
internal object SyntheticOnlineArtistPictureSource : OnlineArtistPictureSource {
    override val sourceId: String = OnlineArtistPicturesFeatureAvailability.SYNTHETIC_SOURCE_ID
    override val isSynthetic: Boolean = true
    override val developmentNoticeRes: Int = R.string.online_artist_pictures_synthetic_notice

    private const val LATENCY_MILLIS = 700L
    private const val SLOW_LATENCY_MILLIS = 8_000L
    private const val FIXED_ARTISTS = 7

    // Identifiers in ranges real records do not use, so they can never be mistaken for them.
    internal fun artistId(index: Int) = MusicBrainzId.parse("00000000-0000-4000-8000-%012d".format(Locale.ROOT, index))!!
    internal fun entityId(index: Int) = WikidataEntityId.parse("Q99999999990$index")!!
    private fun file(name: String) = CommonsFileName.parse(name)!!

    /** How a picture's synthetic download turns out. */
    internal enum class Delivery { INTACT, MISLABELED, DAMAGED, UNSAFE_DIMENSIONS }

    internal class Picture(
        val file: CommonsFileName,
        val originalType: String,
        val originalWidth: Int,
        val originalHeight: Int,
        val thumbnailWidth: Int,
        val thumbnailHeight: Int,
        val licenseShortName: String?,
        val licenseCode: String?,
        val author: String?,
        val usageTerms: String?,
        val attributionRequired: Boolean?,
        val copyrighted: Boolean?,
        val restrictions: Set<String> = emptySet(),
        val delivery: Delivery = Delivery.INTACT,
        val seed: Int
    ) {
        val thumbnail: CommonsThumbnail = CommonsThumbnail(
            requireNotNull(
                WikimediaUrls.mediaAddress(
                    "/wikipedia/commons/thumb/0/00/${file.value.replace(' ', '_')}/${thumbnailWidth}px-${file.value.replace(' ', '_')}.png"
                )
            ),
            thumbnailWidth,
            thumbnailHeight
        )
    }

    private const val PHOTOGRAPHER = "Synthetic Photographer"

    internal val pictures: Map<WikidataEntityId, List<Picture>> = mapOf(
        entityId(1) to listOf(
            Picture(
                file("Synthetic band portrait.png"), "image/png", 2400, 1800, 1280, 960,
                "CC BY-SA 4.0", "cc-by-sa-4.0", PHOTOGRAPHER, "Creative Commons Attribution-Share Alike 4.0",
                attributionRequired = true, copyrighted = true, seed = 1
            ),
            Picture(
                file("Synthetic band scan.tif"), "image/tiff", 3200, 2400, 1280, 960,
                "CC0", "cc0", "Synthetic Archive", "Creative Commons Zero",
                attributionRequired = false, copyrighted = false, seed = 2
            ),
            Picture(
                file("Synthetic band 1975.png"), "image/png", 960, 1280, 960, 1280,
                "Public domain", "pd", null, "Public domain",
                attributionRequired = false, copyrighted = false, seed = 3
            )
        ),
        entityId(3) to emptyList(),
        entityId(4) to listOf(
            Picture(
                file("Synthetic singer restricted.jpg"), "image/jpeg", 2000, 1500, 1280, 960,
                null, null, PHOTOGRAPHER, null,
                attributionRequired = null, copyrighted = true, restrictions = setOf("personality"), seed = 4
            ),
            Picture(
                file("Synthetic singer portrait.png"), "image/png", 1600, 1200, 1280, 960,
                "CC BY 4.0", "cc-by-4.0", PHOTOGRAPHER, "Creative Commons Attribution 4.0",
                attributionRequired = true, copyrighted = true, restrictions = setOf("personality"), seed = 5
            ),
            Picture(
                file("Synthetic singer mislabeled.png"), "image/png", 1600, 1200, 1280, 960,
                "CC BY-SA 3.0 de", "cc-by-sa-3.0-de", PHOTOGRAPHER, "Creative Commons Attribution-Share Alike 3.0 Germany",
                attributionRequired = true, copyrighted = true, delivery = Delivery.MISLABELED, seed = 6
            )
        ),
        entityId(5) to listOf(
            Picture(
                file("Synthetic duo.png"), "image/png", 1600, 1200, 1280, 960,
                "CC BY 4.0", "cc-by-4.0", PHOTOGRAPHER, null,
                attributionRequired = true, copyrighted = true, seed = 7
            )
        ),
        entityId(6) to listOf(
            Picture(
                file("Synthetic choir noncommercial.png"), "image/png", 1600, 1200, 1280, 960,
                "CC BY-NC-SA 4.0", "cc-by-nc-sa-4.0", PHOTOGRAPHER, null,
                attributionRequired = true, copyrighted = true, seed = 8
            ),
            Picture(
                file("Synthetic choir conflicting.png"), "image/png", 1600, 1200, 1280, 960,
                "CC BY-SA 4.0", "cc-by-4.0", PHOTOGRAPHER, null,
                attributionRequired = true, copyrighted = true, seed = 9
            ),
            Picture(
                file("Synthetic choir anonymous.png"), "image/png", 1600, 1200, 1280, 960,
                "CC BY 4.0", "cc-by-4.0", null, null,
                attributionRequired = true, copyrighted = true, seed = 10
            ),
            Picture(
                file("Synthetic choir damaged.png"), "image/png", 1600, 1200, 1280, 960,
                "CC BY 4.0", "cc-by-4.0", PHOTOGRAPHER, null,
                attributionRequired = true, copyrighted = true, delivery = Delivery.DAMAGED, seed = 11
            ),
            Picture(
                file("Synthetic choir panorama.png"), "image/png", 1600, 1200, 1280, 960,
                "CC0", "cc0", null, null,
                attributionRequired = false, copyrighted = false, delivery = Delivery.UNSAFE_DIMENSIONS, seed = 12
            )
        )
    )

    private val wikidataLinks: Map<Int, List<WikidataEntityId>> = mapOf(
        1 to listOf(entityId(1)),
        3 to listOf(entityId(3)),
        4 to listOf(entityId(4)),
        5 to listOf(entityId(5)),
        6 to listOf(entityId(6)),
        7 to listOf(entityId(7), entityId(8))
    )

    /** P434 statements: entity 5 names another artist; entities 3 and 4 state none. */
    private val backLinks: Map<WikidataEntityId, List<MusicBrainzId>> = mapOf(
        entityId(1) to listOf(artistId(1)),
        entityId(3) to emptyList(),
        entityId(4) to emptyList(),
        entityId(5) to listOf(artistId(99)),
        entityId(6) to listOf(artistId(6)),
        entityId(7) to emptyList(),
        entityId(8) to emptyList()
    )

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
            add(candidate(1, name, "Synthetic band with three pictures", "Group", "JP", "Japan", "2001", null, 100))
            add(candidate(2, name, "Synthetic pianist without a Wikidata link", "Person", "US", "United States", "1950", "2010", 97))
            add(candidate(3, name, "Synthetic project without a picture", "Group", null, null, null, null, 88))
            add(candidate(4, name, "Synthetic singer with restricted pictures", "Person", "BR", "Brazil", "1989", null, 75))
            add(candidate(5, name, "Synthetic duo linked to another artist", "Group", "FR", "France", "2015", null, 70))
            add(candidate(6, name, "Synthetic choir with problem pictures", "Choir", "DE", "Germany", "1998", null, 66))
            add(candidate(7, name, "Synthetic ensemble with two Wikidata items", "Orchestra", null, null, null, null, 60))
            if (many) ((FIXED_ARTISTS + 1)..query.limit.coerceAtMost(25)).forEach { index ->
                add(candidate(index, "$name $index", "Synthetic namesake $index", null, null, null, null, null, 60 - index))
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
        return OnlineCatalogResult.Found(
            MusicBrainzArtistDetails(
                artist, "Synthetic Artist", "Synthetic artist $index", null, wikidataLinks[index].orEmpty(), relationsTruncated = false
            )
        )
    }

    override suspend fun musicBrainzArtists(
        operation: OnlineOperationScope,
        entity: WikidataEntityId
    ): OnlineCatalogResult<List<MusicBrainzId>> {
        failure(operation, "")
        return backLinks[entity]?.let { OnlineCatalogResult.Found(it) } ?: OnlineCatalogResult.NotFound
    }

    override suspend fun imageFiles(
        operation: OnlineOperationScope,
        entity: WikidataEntityId
    ): OnlineCatalogResult<WikidataImageFiles> {
        failure(operation, "")
        if (entity !in backLinks) return OnlineCatalogResult.NotFound
        val files = pictures[entity].orEmpty().map { it.file }
        return OnlineCatalogResult.Found(WikidataImageFiles(entity, files, skippedStatements = 0, truncated = false))
    }

    override suspend fun imageInfo(
        operation: OnlineOperationScope,
        files: List<CommonsFileName>,
        width: WikimediaThumbnailWidth
    ): OnlineCatalogResult<CommonsImageInfoPage> {
        failure(operation, "")
        val requested = files.distinct()
        val known = requested.mapNotNull(::picture)
        val images = known.map { picture ->
            CommonsImageInfo(
                file = picture.file,
                descriptionPageUrl = WikimediaUrls.filePage(picture.file),
                mediaType = picture.originalType,
                width = picture.originalWidth,
                height = picture.originalHeight,
                sizeBytes = picture.originalWidth.toLong() * picture.originalHeight / 4,
                thumbnail = picture.thumbnail.takeIf { it.width <= width.pixels },
                metadata = CommonsImageMetadata(
                    licenseShortName = picture.licenseShortName,
                    licenseUrl = null,
                    licenseCode = picture.licenseCode,
                    artist = picture.author,
                    credit = "Synthetic work",
                    usageTerms = picture.usageTerms,
                    attributionRequired = picture.attributionRequired,
                    copyrighted = picture.copyrighted,
                    restrictions = picture.restrictions
                )
            )
        }
        return OnlineCatalogResult.Found(CommonsImageInfoPage(images, requested - known.map { it.file }.toSet(), skippedPages = 0))
    }

    override suspend fun downloadThumbnail(
        operation: OnlineOperationScope,
        thumbnail: CommonsThumbnail
    ): OnlineCatalogResult<OnlineStagedFile> {
        failure(operation, "")
        val picture = pictures.values.flatten().firstOrNull { it.thumbnail.url == thumbnail.url } ?: return OnlineCatalogResult.NotFound
        val png = SyntheticArtistPictureImages
        val (bytes, mediaType) = when (picture.delivery) {
            Delivery.INTACT -> png.portrait(picture.thumbnailWidth, picture.thumbnailHeight, picture.seed) to "image/png"
            Delivery.MISLABELED -> png.portrait(picture.thumbnailWidth, picture.thumbnailHeight, picture.seed) to "image/jpeg"
            Delivery.DAMAGED -> png.damaged(picture.thumbnailWidth, picture.thumbnailHeight, picture.seed) to "image/png"
            Delivery.UNSAFE_DIMENSIONS -> png.unsafeDimensions() to "image/png"
        }
        operation.ensureAuthorized()
        val staged = operation.stageLocal(bytes, mediaType)
            ?: return OnlineCatalogResult.Failed(OnlineCatalogFailure(OnlineCatalogFailureReason.STORAGE_LIMIT))
        return OnlineCatalogResult.Found(staged)
    }

    private fun picture(file: CommonsFileName): Picture? = pictures.values.flatten().firstOrNull { it.file == file }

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

/**
 * Original abstract "portraits" (a gradient backdrop with a head-and-shoulders silhouette in
 * colors chosen by a seed), encoded as plain RGB PNG on the device. Not derived from any image.
 */
internal object SyntheticArtistPictureImages {
    private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    fun portrait(width: Int, height: Int, seed: Int): ByteArray {
        require(width in 1..4_096 && height in 1..4_096)
        val top = color(seed, 0)
        val bottom = color(seed, 1)
        val figure = color(seed, 2)
        val rowBytes = 1 + width * 3
        val raw = ByteArray(rowBytes * height)
        val headX = width / 2.0
        val headY = height * 0.40
        val headRadius = minOf(width, height) * 0.17
        val shoulderRadiusX = width * 0.30
        val shoulderRadiusY = height * 0.36
        for (y in 0 until height) {
            val row = y * rowBytes
            raw[row] = 0 // filter: none
            val t = y.toDouble() / maxOf(1, height - 1)
            for (x in 0 until width) {
                val dx = x - headX
                val inHead = dx * dx + (y - headY) * (y - headY) <= headRadius * headRadius
                val sy = (y - height.toDouble()) / shoulderRadiusY
                val inShoulders = (dx / shoulderRadiusX) * (dx / shoulderRadiusX) + sy * sy <= 1.0
                val stripe = if (((x + y + seed * 7) / 24) % 2 == 0) 0 else 10
                val rgb = IntArray(3) { channel ->
                    when {
                        inHead -> figure[channel]
                        inShoulders -> (figure[channel] * 0.8).roundToInt()
                        else -> (top[channel] + (bottom[channel] - top[channel]) * t).roundToInt() + stripe
                    }.coerceIn(0, 255)
                }
                val at = row + 1 + x * 3
                raw[at] = rgb[0].toByte()
                raw[at + 1] = rgb[1].toByte()
                raw[at + 2] = rgb[2].toByte()
            }
        }
        return encode(width, height, raw)
    }

    /** A portrait whose end is missing, as after an interrupted transfer. */
    fun damaged(width: Int, height: Int, seed: Int): ByteArray {
        val complete = portrait(width, height, seed)
        return complete.copyOf(complete.size - 64)
    }

    /** A structurally complete PNG whose header claims 20 000 × 20 000 pixels. */
    fun unsafeDimensions(): ByteArray = encode(20_000, 20_000, ByteArray(16))

    private fun color(seed: Int, index: Int): IntArray {
        val hue = ((seed * 67 + index * 113) % 360) / 360.0
        val lightness = when (index) {
            0 -> 0.78
            1 -> 0.42
            else -> 0.22
        }
        return IntArray(3) { channel ->
            val shifted = (hue + channel / 3.0) % 1.0
            val wave = 0.5 + 0.5 * kotlin.math.cos(shifted * 2 * Math.PI)
            (255 * (lightness * 0.7 + wave * 0.3)).roundToInt().coerceIn(0, 255)
        }
    }

    /** [raw] is one filter byte (0) followed by RGB bytes, for each row. */
    internal fun encode(width: Int, height: Int, raw: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        output.write(SIGNATURE)
        val header = ByteArrayOutputStream().apply {
            writeInt(width)
            writeInt(height)
            write(8) // bit depth
            write(2) // color type: RGB
            write(0) // compression
            write(0) // filter
            write(0) // interlace: none
        }.toByteArray()
        output.chunk("IHDR", header)
        output.chunk("IDAT", deflate(raw))
        output.chunk("IEND", ByteArray(0))
        return output.toByteArray()
    }

    private fun deflate(raw: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION)
        try {
            deflater.setInput(raw)
            deflater.finish()
            val output = ByteArrayOutputStream(raw.size / 4 + 64)
            val buffer = ByteArray(64 * 1024)
            while (!deflater.finished()) output.write(buffer, 0, deflater.deflate(buffer))
            return output.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun ByteArrayOutputStream.chunk(type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.ISO_8859_1)
        writeInt(data.size)
        write(typeBytes)
        write(data)
        val crc = CRC32().apply {
            update(typeBytes)
            update(data)
        }
        writeInt(crc.value.toInt())
    }

    private fun ByteArrayOutputStream.writeInt(value: Int) {
        write(value ushr 24 and 0xFF)
        write(value ushr 16 and 0xFF)
        write(value ushr 8 and 0xFF)
        write(value and 0xFF)
    }
}
