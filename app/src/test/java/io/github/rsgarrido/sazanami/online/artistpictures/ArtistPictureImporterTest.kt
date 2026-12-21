package io.github.rsgarrido.sazanami.online.artistpictures

import io.github.rsgarrido.sazanami.data.visual.ImportedVisualAsset
import io.github.rsgarrido.sazanami.data.visual.VisualAssetIdentity
import io.github.rsgarrido.sazanami.data.visual.VisualAssetOwnerType
import io.github.rsgarrido.sazanami.online.FakeOnlineHttpExchange
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.completed
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.ARTIST
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.ENTITY
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.file
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.info
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.png
import io.github.rsgarrido.sazanami.online.onlineClientTest
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArtistPictureImporterTest {
    @get:Rule val folder = TemporaryFolder()

    private val bytes = png(1280, 960)

    /** Records imports as copies, like the visual asset store, and can be told to fail. */
    private inner class FakeStore : ArtistPictureAssetStore {
        val imported = CopyOnWriteArrayList<Pair<String, ByteArray>>()
        val deleted = CopyOnWriteArrayList<String>()
        var failure: Throwable? = null
        var onImport: () -> Unit = {}

        override fun importFile(ownerKey: String, source: File): ImportedVisualAsset {
            failure?.let { throw it }
            val copy = source.readBytes()
            imported += ownerKey to copy
            onImport()
            val reference = "artist-$ownerKey-${imported.size}.image"
            return ImportedVisualAsset(
                VisualAssetIdentity(VisualAssetOwnerType.ARTIST_IMAGE, ownerKey, reference),
                reference,
                File(folder.root, "thumbnail.webp"),
                File(folder.root, "display.webp")
            )
        }

        override fun delete(ownerKey: String, reference: String) {
            deleted += reference
        }
    }

    private val store = FakeStore()

    private suspend fun OnlineOperationScope.download(): ArtistPictureDownload {
        val option = (ArtistPictureEligibility.evaluate(
            MusicBrainzWikimediaArtistPictureSource.SOURCE_ID, ARTIST, ENTITY, info(file("Synthetic portrait.jpg"))
        ) as ArtistPictureEligibility.Decision.Eligible).option
        return (ArtistPictureDownloader.download(MusicBrainzWikimediaArtistPictureSource, this, option) as ArtistPictureDownloadResult.Downloaded)
            .download
    }

    private fun OnlineClientTestEnvironment.respondWithImage() =
        respond({ FakeOnlineHttpExchange(headers = mapOf("Content-Type" to "image/png"), body = bytes) })

    @Test fun aVerifiedDownloadIsCopiedIntoTheStoreAndThenReleased() = onlineClientTest(folder.root) { env ->
        env.respondWithImage()
        lateinit var stagedFile: File
        val imported = completed(env.start {
            val download = download()
            stagedFile = download.staged.file
            ArtistPictureImporter.import(this, download, "artist_key", store)
        }.await())

        val (ownerKey, copy) = store.imported.single()
        assertEquals("artist_key", ownerKey)
        assertArrayEquals("The verified bytes are what is imported", bytes, copy)
        assertFalse("The staged download is released", stagedFile.exists())
        assertEquals(0, env.manager.staging().stagedCount)
        assertTrue(store.deleted.isEmpty())

        assertEquals("artist-artist_key-1.image", imported.asset.reference)
        assertEquals(
            listOf(
                ArtistPictureTransformation.SCALED_BY_PROVIDER,
                ArtistPictureTransformation.CONVERTED_BY_PROVIDER,
                ArtistPictureTransformation.SCALED_BY_APP,
                ArtistPictureTransformation.REENCODED_BY_APP
            ),
            imported.provenance.transformations
        )
        assertEquals("CC BY-SA 4.0", imported.provenance.license.shortName)
        assertTrue(imported.provenance.retrieval != null)
    }

    @Test fun appTransformationsDependOnTheStoredVariantSizes() {
        fun facts(width: Int, height: Int) = ArtistPictureImageFacts(ArtistPictureImageFormat.PNG, width, height, 1L, "00")
        assertEquals(
            listOf(ArtistPictureTransformation.SCALED_BY_APP, ArtistPictureTransformation.REENCODED_BY_APP),
            ArtistPictureImporter.appTransformations(facts(1280, 960))
        )
        // Even the smallest variant fits: only re-encoded.
        assertEquals(listOf(ArtistPictureTransformation.REENCODED_BY_APP), ArtistPictureImporter.appTransformations(facts(300, 200)))
    }

    @Test fun aFailedImportLeavesNothingBehind() = onlineClientTest(folder.root) { env ->
        env.respondWithImage()
        store.failure = IOException("Synthetic decoding failure")
        val result = env.start { ArtistPictureImporter.import(this, download(), "artist_key", store) }.await()
        assertTrue(result is OnlineOperationResult.Failed)
        assertTrue(store.imported.isEmpty())
        assertEquals(0, env.manager.staging().stagedCount)
    }

    @Test fun losingAuthorizationDuringTheImportDeletesTheNewAsset() = onlineClientTest(folder.root) { env ->
        env.respondWithImage()
        // Consent is withdrawn while the store is still writing the variants.
        store.onImport = { runBlocking { env.policy.disableOnlineFeatures() } }
        val result = env.start { ArtistPictureImporter.import(this, download(), "artist_key", store) }.await()
        assertTrue("Expected the operation to end unauthorized, got $result", result === OnlineOperationResult.NotAuthorized)
        assertEquals(1, store.imported.size)
        assertEquals(listOf("artist-artist_key-1.image"), store.deleted)
        assertEquals(0, env.manager.staging().stagedCount)
    }

    @Test fun anAlreadyReleasedDownloadIsNotImported() = onlineClientTest(folder.root) { env ->
        env.respondWithImage()
        val result = env.start {
            val download = download()
            download.release()
            ArtistPictureImporter.import(this, download, "artist_key", store)
        }.await()
        assertTrue(result is OnlineOperationResult.Failed)
        assertTrue(store.imported.isEmpty())
    }
}
