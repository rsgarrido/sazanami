package io.github.rsgarrido.sazanami.online.artistpictures

import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineStagedFile
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.catalog.WikidataEntityId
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.CRC32

/** Synthetic artist picture records and image bytes for JVM tests. No real records or files. */
internal object ArtistPictureFixtures {
    val ARTIST: MusicBrainzId = MusicBrainzId.parse("0b30a7c9-3d47-4f5a-a6c6-5b5c0c0e7b88")!!
    val OTHER_ARTIST: MusicBrainzId = MusicBrainzId.parse("6a2b6d3e-1f0c-4e9a-9d1b-2c3d4e5f6a7b")!!
    val ENTITY: WikidataEntityId = WikidataEntityId.parse("Q42")!!
    val OTHER_ENTITY: WikidataEntityId = WikidataEntityId.parse("Q43")!!

    fun file(name: String): CommonsFileName = CommonsFileName.parse(name)!!

    fun thumbnailFor(file: CommonsFileName, width: Int = 1280, height: Int = 960): CommonsThumbnail {
        val name = file.value.replace(' ', '_')
        return CommonsThumbnail(WikimediaUrls.mediaAddress("/wikipedia/commons/thumb/a/ab/$name/${width}px-$name")!!, width, height)
    }

    fun metadata(
        licenseShortName: String? = "CC BY-SA 4.0",
        licenseUrl: String? = "https://creativecommons.org/licenses/by-sa/4.0",
        licenseCode: String? = "cc-by-sa-4.0",
        artist: String? = "Synthetic Photographer",
        credit: String? = "Own work",
        usageTerms: String? = "Creative Commons Attribution-Share Alike 4.0",
        attributionRequired: Boolean? = true,
        copyrighted: Boolean? = true,
        restrictions: Set<String> = emptySet()
    ) = CommonsImageMetadata(
        licenseShortName, licenseUrl, licenseCode, artist, credit, usageTerms, attributionRequired, copyrighted, restrictions
    )

    fun info(
        file: CommonsFileName,
        metadata: CommonsImageMetadata = metadata(),
        mediaType: String? = "image/jpeg",
        width: Int? = 4000,
        height: Int? = 3000,
        thumbnail: CommonsThumbnail? = thumbnailFor(file),
        descriptionPageUrl: String? = WikimediaUrls.filePage(file)
    ) = CommonsImageInfo(file, descriptionPageUrl, mediaType, width, height, 2_456_789L, thumbnail, metadata)

    fun details(artist: MusicBrainzId = ARTIST, entities: List<WikidataEntityId> = listOf(ENTITY)) =
        MusicBrainzArtistDetails(artist, "Synthetic Artist", "Synthetic test artist", "Group", entities, relationsTruncated = false)

    // --- Image bytes -------------------------------------------------------------------------

    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    fun png(width: Int, height: Int, animated: Boolean = false, bitDepth: Int = 8): ByteArray {
        val output = ByteArrayOutputStream()
        output.write(PNG_SIGNATURE)
        output.chunk("IHDR", ByteArrayOutputStream().apply {
            int32(width)
            int32(height)
            write(bitDepth)
            write(2)
            write(0)
            write(0)
            write(0)
        }.toByteArray())
        if (animated) output.chunk("acTL", ByteArray(8))
        output.chunk("IDAT", ByteArray(32) { it.toByte() })
        output.chunk("IEND", ByteArray(0))
        return output.toByteArray()
    }

    fun jpeg(
        width: Int,
        height: Int,
        frameMarker: Int = 0xC0,
        largeMetadata: Boolean = false,
        scanBeforeFrame: Boolean = false,
        endOfImage: Boolean = true
    ): ByteArray {
        val output = ByteArrayOutputStream()
        output.write(0xFF)
        output.write(0xD8)
        output.segment(0xE0, "JFIF\u0000\u0001\u0001\u0000\u0000\u0001\u0000\u0001\u0000\u0000".toByteArray(Charsets.ISO_8859_1))
        if (largeMetadata) output.segment(0xE1, ByteArray(60_000) { 0x20 })
        if (scanBeforeFrame) output.segment(0xDA, ByteArray(10))
        // Restart marker without a length, as may appear between segments.
        output.write(0xFF)
        output.write(0xD0)
        output.segment(frameMarker, ByteArrayOutputStream().apply {
            write(8)
            int16(height)
            int16(width)
            write(3)
            repeat(3) { component ->
                write(component + 1)
                write(0x11)
                write(0)
            }
        }.toByteArray())
        output.segment(0xC4, ByteArray(20))
        output.segment(0xDA, ByteArray(10))
        output.write(ByteArray(200) { 0x55 })
        if (endOfImage) {
            output.write(0xFF)
            output.write(0xD9)
        }
        return output.toByteArray()
    }

    fun webpLossy(width: Int, height: Int): ByteArray =
        riff("VP8 ", byteArrayOf(0x10, 0x02, 0x00, 0x9D.toByte(), 0x01, 0x2A) + le16(width) + le16(height) + ByteArray(20))

    fun webpLossless(width: Int, height: Int): ByteArray {
        val bits = (width - 1) or ((height - 1) shl 14)
        return riff("VP8L", byteArrayOf(0x2F) + le32(bits) + ByteArray(20))
    }

    fun webpExtended(width: Int, height: Int, animated: Boolean = false): ByteArray {
        val flags = if (animated) 0x12 else 0x10
        val header = byteArrayOf(flags.toByte(), 0, 0, 0) + le24(width - 1) + le24(height - 1)
        return riff("VP8X", header)
    }

    private fun riff(chunk: String, data: ByteArray): ByteArray {
        val body = "WEBP".toByteArray(Charsets.ISO_8859_1) + chunk.toByteArray(Charsets.ISO_8859_1) + le32(data.size) + data
        return "RIFF".toByteArray(Charsets.ISO_8859_1) + le32(body.size) + body
    }

    private fun le16(value: Int) = byteArrayOf(value.toByte(), (value ushr 8).toByte())
    private fun le24(value: Int) = byteArrayOf(value.toByte(), (value ushr 8).toByte(), (value ushr 16).toByte())
    private fun le32(value: Int) =
        byteArrayOf(value.toByte(), (value ushr 8).toByte(), (value ushr 16).toByte(), (value ushr 24).toByte())

    private fun ByteArrayOutputStream.chunk(type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.ISO_8859_1)
        int32(data.size)
        write(typeBytes)
        write(data)
        int32(CRC32().apply { update(typeBytes); update(data) }.value.toInt())
    }

    private fun ByteArrayOutputStream.segment(marker: Int, data: ByteArray) {
        write(0xFF)
        write(marker)
        int16(data.size + 2)
        write(data)
    }

    private fun ByteArrayOutputStream.int16(value: Int) {
        write(value ushr 8 and 0xFF)
        write(value and 0xFF)
    }

    private fun ByteArrayOutputStream.int32(value: Int) {
        write(value ushr 24 and 0xFF)
        write(value ushr 16 and 0xFF)
        write(value ushr 8 and 0xFF)
        write(value and 0xFF)
    }
}

/** A scripted source that records every call; each answer can be replaced per test. */
internal class FakeArtistPictureSource(
    override val sourceId: String = MusicBrainzWikimediaArtistPictureSource.SOURCE_ID
) : OnlineArtistPictureSource {
    override val isSynthetic: Boolean = false

    val calls = CopyOnWriteArrayList<String>()
    var imageInfoRequests = CopyOnWriteArrayList<Pair<List<CommonsFileName>, WikimediaThumbnailWidth>>()

    var details: OnlineCatalogResult<MusicBrainzArtistDetails> = OnlineCatalogResult.Found(ArtistPictureFixtures.details())
    var backLinks: OnlineCatalogResult<List<MusicBrainzId>> = OnlineCatalogResult.Found(listOf(ArtistPictureFixtures.ARTIST))
    var files: OnlineCatalogResult<WikidataImageFiles> = OnlineCatalogResult.NotFound
    var infos: List<CommonsImageInfo> = emptyList()
    var download: suspend (OnlineOperationScope, CommonsThumbnail) -> OnlineCatalogResult<OnlineStagedFile> = { _, _ -> OnlineCatalogResult.NotFound }
    /** Runs inside the operation before the artist details are answered, e.g. to hold the lookup. */
    var beforeDetails: suspend () -> Unit = {}
    val searchQueries = CopyOnWriteArrayList<String>()
    var search: suspend (OnlineOperationScope, MusicBrainzArtistSearchQuery) -> OnlineCatalogResult<MusicBrainzArtistSearchPage> =
        { _, _ -> OnlineCatalogResult.NotFound }

    fun statesFiles(vararg names: String, truncated: Boolean = false): List<CommonsFileName> {
        val parsed = names.map(ArtistPictureFixtures::file)
        files = OnlineCatalogResult.Found(WikidataImageFiles(ArtistPictureFixtures.ENTITY, parsed, skippedStatements = 0, truncated = truncated))
        return parsed
    }

    override suspend fun searchArtists(operation: OnlineOperationScope, query: MusicBrainzArtistSearchQuery):
        OnlineCatalogResult<MusicBrainzArtistSearchPage> {
        calls += "search"
        searchQueries += query.text
        return search(operation, query)
    }

    override suspend fun artistDetails(operation: OnlineOperationScope, artist: MusicBrainzId):
        OnlineCatalogResult<MusicBrainzArtistDetails> {
        calls += "details"
        beforeDetails()
        return details
    }

    override suspend fun imageFiles(operation: OnlineOperationScope, entity: WikidataEntityId): OnlineCatalogResult<WikidataImageFiles> {
        calls += "files"
        return files
    }

    override suspend fun imageInfo(
        operation: OnlineOperationScope,
        files: List<CommonsFileName>,
        width: WikimediaThumbnailWidth
    ): OnlineCatalogResult<CommonsImageInfoPage> {
        calls += "info"
        imageInfoRequests += files to width
        val described = infos.filter { it.file in files }
        return OnlineCatalogResult.Found(CommonsImageInfoPage(described, files - described.map { it.file }.toSet(), skippedPages = 0))
    }

    override suspend fun musicBrainzArtists(operation: OnlineOperationScope, entity: WikidataEntityId):
        OnlineCatalogResult<List<MusicBrainzId>> {
        calls += "backlinks"
        return backLinks
    }

    override suspend fun downloadThumbnail(operation: OnlineOperationScope, thumbnail: CommonsThumbnail):
        OnlineCatalogResult<OnlineStagedFile> {
        calls += "download"
        return download(operation, thumbnail)
    }
}
