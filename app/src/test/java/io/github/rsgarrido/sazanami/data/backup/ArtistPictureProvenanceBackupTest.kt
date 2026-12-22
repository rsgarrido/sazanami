package io.github.rsgarrido.sazanami.data.backup

import io.github.rsgarrido.sazanami.data.SavedArtistPictureLicenseFamily
import io.github.rsgarrido.sazanami.data.SavedArtistPictureProvenanceFixtures.provenance
import io.github.rsgarrido.sazanami.data.artistIdentity
import io.github.rsgarrido.sazanami.data.visual.VisualAssetOwnerType
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistPictureProvenanceBackupTest {
    private val identity = artistIdentity("Synthetic Artist")

    private fun asset(
        provenance: BackupArtistPictureProvenance? = ArtistPictureProvenanceBackup.fromSaved(provenance()),
        ownerType: String = VisualAssetOwnerType.ARTIST_IMAGE.name,
        ownerKey: String = identity.key,
        reference: String = "artist-${identity.key}-1.image"
    ) = BackupVisualAsset(
        ownerType = ownerType,
        ownerKey = ownerKey,
        assetReference = reference,
        normalizedArtistName = identity.normalizedName,
        thumbnailEntry = "visual_assets/artists/$ownerKey/$reference/thumbnail.webp",
        displayEntry = "visual_assets/artists/$ownerKey/$reference/display.webp",
        artistPictureProvenance = provenance
    )

    private fun backup(schemaVersion: Int = AppBackupJson.CURRENT_SCHEMA_VERSION, vararg assets: BackupVisualAsset): AppBackup {
        val base = AppBackup(
            schemaVersion = schemaVersion,
            createdAt = 123L,
            canonicalListeningHistory = BackupListeningHistoryV2(),
            visualAssets = assets.toList()
        )
        return base.copy(preferences = base.preferences.withPresetCatalogForExport(allowLegacy = true))
    }

    @Test fun schemaTwentyCarriesProvenanceThroughJsonAndArchives() {
        val asset = asset()
        val decoded = AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(backup(20, asset)))
        assertEquals(AppBackupJson.CURRENT_SCHEMA_VERSION, decoded.schemaVersion)
        val restored = decoded.visualAssets.single().artistPictureProvenance
        assertEquals(provenance(), ArtistPictureProvenanceBackup.toSaved(assertNotNullAndGet(restored)))

        val thumbnail = byteArrayOf(1, 2, 3)
        val display = byteArrayOf(4, 5, 6)
        val output = ByteArrayOutputStream()
        BackupArchive.write(
            backup(20, asset).copy(visualAssetPayloads = listOf(BackupVisualAssetPayload(asset, thumbnail, display))),
            output
        )
        val read = BackupArchive.read(ByteArrayInputStream(output.toByteArray()))
        val payload = read.visualAssetPayloads.single()
        assertEquals(asset, payload.metadata)
        assertArrayEquals(thumbnail, payload.thumbnailBytes)
        assertArrayEquals(display, payload.displayBytes)
    }

    @Test fun laterSchemasCarryTheSameProvenance() {
        for (schema in listOf(21, 22)) {
            val decoded = AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(backup(schema, asset())))
            assertEquals("Schema $schema", asset(), decoded.visualAssets.single())
            assertEquals(provenance(), ArtistPictureProvenanceBackup.toSaved(assertNotNullAndGet(decoded.visualAssets.single().artistPictureProvenance)))
        }
    }

    @Test fun manualPicturesHaveNoProvenance() {
        val decoded = AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(backup(20, asset(provenance = null))))
        assertNull(decoded.visualAssets.single().artistPictureProvenance)
    }

    @Test fun schemaNineteenBackupsStillRestoreAsManualPictures() {
        val json = AppBackupJson.encodeBackup(backup(19, asset(provenance = null)))
        assertTrue(json.contains("\"schemaVersion\":19"))
        val decoded = AppBackupJson.decodeBackup(json)
        assertEquals(AppBackupJson.CURRENT_SCHEMA_VERSION, decoded.schemaVersion)
        assertEquals(asset(provenance = null), decoded.visualAssets.single())
        // A schema 19 backup cannot carry online provenance: one that claims it is rejected,
        // never restored as a manual picture without its attribution.
        assertThrows(IllegalArgumentException::class.java) {
            AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(backup(19, asset())))
        }
    }

    @Test fun incompleteProvenanceIsRejectedPerPictureNeverDropped() {
        val complete = ArtistPictureProvenanceBackup.fromSaved(provenance())
        assertNotNull(ArtistPictureProvenanceBackup.toSaved(complete))
        assertNull(ArtistPictureProvenanceBackup.toSaved(complete.copy(author = null)))
        assertNull(ArtistPictureProvenanceBackup.toSaved(complete.copy(attributionRequired = false)))
        assertNull(ArtistPictureProvenanceBackup.toSaved(complete.copy(licenseFamily = "GFDL")))
        assertNull(ArtistPictureProvenanceBackup.toSaved(complete.copy(transformations = listOf("REENCODED_BY_APP", "CROPPED"))))
        assertNull(ArtistPictureProvenanceBackup.toSaved(complete.copy(transformations = null)))
        assertNull(ArtistPictureProvenanceBackup.toSaved(BackupArtistPictureProvenance()))
        // A damaged record still decodes, so the restore can leave that one picture out and say so.
        val damaged = asset(provenance = complete.copy(author = null, sourcePageUrl = null))
        val decoded = AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(backup(20, damaged)))
        assertNull(ArtistPictureProvenanceBackup.toSaved(decoded.visualAssets.single().artistPictureProvenance!!))
        // Licenses without required attribution stay valid without an author.
        val publicDomain = provenance(
            licenseFamily = SavedArtistPictureLicenseFamily.PUBLIC_DOMAIN, licenseVersion = null, author = null, attributionRequired = false
        )
        assertEquals(publicDomain, ArtistPictureProvenanceBackup.toSaved(ArtistPictureProvenanceBackup.fromSaved(publicDomain)))
    }

    @Test fun provenanceOnTheWrongAssetRejectsTheBackup() {
        listOf(
            asset(ownerType = VisualAssetOwnerType.PLAYLIST_IMAGE.name),
            asset(ownerKey = artistIdentity("Somebody Else").key),
            asset(reference = "../escape"),
            asset().copy(normalizedArtistName = null)
        ).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(backup(20, invalid)))
            }
        }
    }

    @Test fun theRestoreSummaryCountsPicturesWhoseProvenanceWillNotBeRestored() {
        val complete = ArtistPictureProvenanceBackup.fromSaved(provenance())
        val assets = listOf(
            asset(reference = "artist-${identity.key}-1.image"),
            asset(provenance = complete.copy(author = null), reference = "artist-${identity.key}-2.image"),
            asset(provenance = complete.copy(licenseFamily = "GFDL"), reference = "artist-${identity.key}-3.image"),
            // A manual picture has no provenance and is restored as manual.
            asset(provenance = null, reference = "artist-${identity.key}-4.image")
        )
        val withPayloads = backup(20, *assets.toTypedArray()).copy(
            visualAssetPayloads = assets.map { BackupVisualAssetPayload(it, ByteArray(1), ByteArray(1)) }
        )
        assertEquals(2, withPayloads.toBackupRestoreSummary().artistPicturesWithoutProvenanceCount)
        assertEquals(0, backup(20, asset()).copy(
            visualAssetPayloads = listOf(BackupVisualAssetPayload(asset(), ByteArray(1), ByteArray(1)))
        ).toBackupRestoreSummary().artistPicturesWithoutProvenanceCount)
    }

    @Test fun theExportResultReportsPicturesLeftOutWithoutChangingTheArchive() {
        val backup = backup(20, asset()).copy(artistPicturesWithoutProvenance = 3)
        assertEquals(3, backup.toBackupExportResult().artistPicturesWithoutProvenanceCount)
        // The count is not part of the archive: schema 20 is unchanged.
        val decoded = AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(backup))
        assertEquals(0, decoded.artistPicturesWithoutProvenance)
        assertTrue(!AppBackupJson.encodeBackup(backup).contains("artistPicturesWithoutProvenance"))
    }

    private fun assertNotNullAndGet(value: BackupArtistPictureProvenance?): BackupArtistPictureProvenance {
        assertNotNull(value)
        return value!!
    }
}
