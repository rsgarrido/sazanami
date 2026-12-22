package io.github.rsgarrido.sazanami.online.albumartworkassignment

import io.github.rsgarrido.sazanami.data.AlbumArtworkAssignment
import io.github.rsgarrido.sazanami.data.AlbumArtworkFileAssetStore
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkTransactions
import io.github.rsgarrido.sazanami.data.FakeAlbumArtworkStorage
import io.github.rsgarrido.sazanami.data.visual.ImportedVisualAsset
import io.github.rsgarrido.sazanami.data.visual.VisualAssetIdentity
import io.github.rsgarrido.sazanami.data.visualAssetOwnerType
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Keeps the source's bytes by "SIDE:reference" like the visual asset store, without decoding them. */
internal class FakeAlbumArtworkFileAssets : AlbumArtworkFileAssetStore {
    val files = ConcurrentHashMap<String, ByteArray>()
    val imported = CopyOnWriteArrayList<String>()
    val deleted = CopyOnWriteArrayList<String>()

    /** Runs once the asset is stored and before the import returns; throwing makes the import fail. */
    @Volatile var duringImport: (reference: String) -> Unit = {}
    @Volatile var onDelete: (name: String) -> Unit = {}

    /** Told that the next transaction is the commit of what was just imported. */
    @Volatile var onImported: () -> Unit = {}
    private val references = AtomicInteger()

    fun name(side: AlbumArtworkSide, reference: String) = "${side.name}:$reference"

    fun name(row: AlbumArtworkAssignment) = name(row.side, row.assetReference)

    override fun newReference(albumKey: String, side: AlbumArtworkSide): String =
        "${side.name.lowercase()}-new-${references.incrementAndGet()}.image"

    override fun importFile(albumKey: String, side: AlbumArtworkSide, source: File, reference: String): ImportedVisualAsset {
        files[name(side, reference)] = source.readBytes()
        imported += name(side, reference)
        duringImport(reference)
        onImported()
        return ImportedVisualAsset(
            VisualAssetIdentity(side.visualAssetOwnerType, albumKey, reference), reference, File("thumbnail.webp"), File("display.webp")
        )
    }

    override fun delete(albumKey: String, side: AlbumArtworkSide, reference: String) {
        onDelete(name(side, reference))
        files -= name(side, reference)
        deleted += name(side, reference)
    }
}

/** The fake storage's transactions, with hooks around the one that commits an import. */
internal class HookedAlbumArtworkTransactions(
    private val storage: FakeAlbumArtworkStorage,
    assets: FakeAlbumArtworkFileAssets
) : AlbumArtworkTransactions by storage {
    @Volatile var beforeCommit: suspend () -> Unit = {}
    @Volatile var afterCommit: suspend () -> Unit = {}
    @Volatile var unavailable = false
    @Volatile private var commitIsNext = false

    init {
        assets.onImported = { commitIsNext = true }
    }

    override suspend fun <T> inTransaction(block: suspend () -> T): T {
        if (unavailable) throw IOException("database unavailable")
        if (!commitIsNext) return storage.inTransaction(block)
        commitIsNext = false
        beforeCommit()
        return storage.inTransaction(block).also { afterCommit() }
    }
}
