package io.github.rsgarrido.sazanami.data.backup

import io.github.rsgarrido.sazanami.data.AlbumArtworkAssignment
import io.github.rsgarrido.sazanami.data.AlbumArtworkCompatibility
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identities
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkProvenanceRecord
import io.github.rsgarrido.sazanami.data.AlbumArtworkRebinding.Evidence
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.BACK
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.FRONT
import io.github.rsgarrido.sazanami.data.backup.AlbumArtworkBackup.Decision
import io.github.rsgarrido.sazanami.data.backup.AlbumArtworkBackup.Rejection
import io.github.rsgarrido.sazanami.data.visual.VisualAssetOwnerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Schema 21 album artwork entries, and how a restore decides what to do with each one. */
class AlbumArtworkBackupTest {
    private fun albumSongs(
        folder: String = "Music/Artist/Album",
        volume: String = "external_primary",
        idBase: Long = 1L,
        album: String = "Album",
        artist: String = "Artist",
        titlePrefix: String = "Track"
    ) = listOf(0L, 1L).map { offset ->
        song(
            id = idBase + offset,
            folder = folder,
            album = album,
            artist = artist,
            volume = volume,
            title = "$titlePrefix ${offset + 1}",
            // The same tracks wherever they are: the duration does not depend on the id.
            duration = 180_000L + offset,
            track = (offset + 1).toInt()
        )
    }

    private val original = identityOf(albumSongs())

    private fun entry(identity: AlbumArtworkIdentity, side: AlbumArtworkSide, reference: String = "${side.name.lowercase()}-1.image") =
        checkNotNull(AlbumArtworkBackup.metadataFor(AlbumArtworkAssignment(identity.ownerKey, side, reference, 1L, identity.descriptor)))

    private fun plan(vararg entries: BackupVisualAsset, library: List<AlbumArtworkIdentity>, withImages: Boolean = true) =
        AlbumArtworkBackup.plan(entries.toList(), hasImages = { withImages }, library = library)

    private fun backupWith(vararg assets: BackupVisualAsset, schemaVersion: Int = AppBackupJson.CURRENT_SCHEMA_VERSION): AppBackup {
        val base = AppBackup(
            schemaVersion = schemaVersion,
            createdAt = 1L,
            canonicalListeningHistory = BackupListeningHistoryV2(),
            visualAssets = assets.toList()
        )
        return base.copy(preferences = base.preferences.withPresetCatalogForExport(allowLegacy = true))
    }

    // ---- Format ----

    @Test
    fun aSchema21EntryRecordsTheSideTheOwnerKeyAndTheFullDescriptor() {
        val front = entry(original, FRONT)
        assertEquals(VisualAssetOwnerType.ALBUM_FRONT_ARTWORK.name, front.ownerType)
        assertEquals(VisualAssetOwnerType.ALBUM_BACK_ARTWORK.name, entry(original, BACK).ownerType)
        assertEquals(original.ownerKey, front.ownerKey)
        assertEquals(original.descriptor.folderLocations, front.albumArtwork!!.folderLocations)
        assertEquals(original.descriptor.contentFingerprint, front.albumArtwork!!.contentFingerprint)
        assertTrue(front.thumbnailEntry.startsWith("visual_assets/albums/front/${original.ownerKey}/front-1.image/"))
    }

    @Test
    fun aSchema21BackupRoundTripsItsAlbumArtwork() {
        val encoded = AppBackupJson.encodeBackup(backupWith(entry(original, FRONT), entry(original, BACK, "back-7.image")))
        assertTrue(encoded.contains("\"schemaVersion\":${AppBackupJson.CURRENT_SCHEMA_VERSION}"))
        val decoded = AppBackupJson.decodeBackup(encoded)
        assertEquals(21, decoded.schemaVersion)
        assertTrue(decoded.includesAlbumArtwork)
        assertEquals(listOf(entry(original, FRONT), entry(original, BACK, "back-7.image")), decoded.visualAssets)
        val restored = decoded.visualAssets.map { checkNotNull(AlbumArtworkBackup.entryOrNull(it)) }
        assertEquals(listOf(FRONT, BACK), restored.map { it.side })
        assertEquals(original.descriptor, restored.first().descriptor)
    }

    @Test
    fun theTransientExportCountsAreNeverWrittenToTheArchive() {
        val encoded = AppBackupJson.encodeBackup(backupWith().copy(albumArtworkNotExported = 4, includesAlbumArtwork = false))
        assertFalse(encoded.contains("albumArtworkNotExported"))
        assertFalse(encoded.contains("includesAlbumArtwork"))
        assertTrue(AppBackupJson.decodeBackup(encoded).includesAlbumArtwork)
    }

    @Test
    fun anOlderBackupCannotRepresentAlbumArtworkSoTheCurrentArtworkIsKept() {
        for (schema in listOf(19, 20)) {
            val decoded = AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(backupWith(schemaVersion = schema)))
            assertEquals(AppBackupJson.CURRENT_SCHEMA_VERSION, decoded.schemaVersion)
            assertFalse("Schema $schema", decoded.includesAlbumArtwork)
            assertTrue(decoded.toBackupRestoreSummary().keepsCurrentAlbumArtwork)
            assertEquals(0, decoded.toBackupRestoreSummary().albumArtworkCount)
        }
        assertFalse(AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(backupWith())).toBackupRestoreSummary().keepsCurrentAlbumArtwork)
    }

    @Test
    fun anOlderBackupClaimingAlbumArtworkIsRejected() {
        val claimed = AppBackupJson.encodeBackup(backupWith(entry(original, FRONT), schemaVersion = 20))
        assertThrows(IllegalArgumentException::class.java) { AppBackupJson.decodeBackup(claimed) }
    }

    @Test
    fun anAlbumDescriptorOnAnotherAssetIsRejected() {
        val artist = BackupVisualAsset(
            ownerType = VisualAssetOwnerType.ARTIST_IMAGE.name,
            ownerKey = "artist_key",
            assetReference = "artist-1.image",
            normalizedArtistName = "artist",
            thumbnailEntry = "a",
            displayEntry = "b",
            albumArtwork = entry(original, FRONT).albumArtwork
        )
        assertThrows(IllegalArgumentException::class.java) { AlbumArtworkBackup.validateStructure(listOf(artist)) }
    }

    @Test
    fun onlyRepresentableAssignmentsAreExported() {
        val online = AlbumArtworkAssignment(original.ownerKey, FRONT, "f.image", 1L, original.descriptor, AlbumArtworkProvenanceRecord("source", 1, "{}"))
        val unreadableProvenance = AlbumArtworkAssignment(original.ownerKey, FRONT, "f.image", 1L, original.descriptor, hasUnreadableProvenance = true)
        val unreadableDescriptor = AlbumArtworkAssignment(original.ownerKey, FRONT, "f.image", 1L, null)
        assertNull("Online artwork is never exported as manual", AlbumArtworkBackup.metadataFor(online))
        assertNull(AlbumArtworkBackup.metadataFor(unreadableProvenance))
        assertNull(AlbumArtworkBackup.metadataFor(unreadableDescriptor))
        assertNotNull(AlbumArtworkBackup.metadataFor(AlbumArtworkAssignment(original.ownerKey, BACK, "b.image", 1L, original.descriptor)))
    }

    @Test
    fun countsKeepAlbumArtworkApartFromOtherPictures() {
        val artist = BackupVisualAsset(VisualAssetOwnerType.ARTIST_IMAGE.name, "artist_key", "artist-1.image", "artist", "a", "b")
        val front = entry(original, FRONT)
        val back = entry(original, BACK)
        val backup = backupWith(artist, front, back).copy(
            visualAssetPayloads = listOf(artist, front).map { BackupVisualAssetPayload(it, ByteArray(1), ByteArray(1)) },
            albumArtworkNotExported = 2
        )
        val export = backup.toBackupExportResult()
        assertEquals(1, export.visualAssetCount)
        assertEquals(1, export.albumArtworkCount)
        assertEquals(2, export.albumArtworkNotExportedCount)
        val summary = backup.toBackupRestoreSummary()
        assertEquals(1, summary.visualAssetCount)
        assertEquals(2, summary.albumArtworkCount)
        assertEquals("The back cover's images are missing from the archive", 1, summary.albumArtworkUnrestorableCount)
    }

    // ---- Matching ----

    @Test
    fun theSameAlbumInTheSameFolderIsRestoredByItsOwnerKey() {
        val decisions = plan(entry(original, FRONT), library = listOf(original)).decisions
        val applied = decisions.single() as Decision.Apply
        assertEquals(original.ownerKey, applied.target.ownerKey)
        assertEquals(Evidence.OWNER_KEY, applied.evidence)
    }

    @Test
    fun aMovedAlbumIsRestoredToItsNewFolderByItsSongs() {
        val moved = identityOf(albumSongs(folder = "Music/Elsewhere/Album", idBase = 10))
        val applied = plan(entry(original, FRONT), library = listOf(moved)).decisions.single() as Decision.Apply
        assertEquals(moved.ownerKey, applied.target.ownerKey)
        assertEquals(Evidence.CONTENT, applied.evidence)
    }

    @Test
    fun anAlbumOnAnotherStorageVolumeIsRestoredByItsRelativeFolder() {
        val otherVolume = identityOf(albumSongs(volume = "1234-abcd", idBase = 20))
        val applied = plan(entry(original, BACK), library = listOf(otherVolume)).decisions.single() as Decision.Apply
        assertEquals(otherVolume.ownerKey, applied.target.ownerKey)
        assertEquals(Evidence.RELATIVE_FOLDER_LOCATIONS, applied.evidence)
    }

    @Test
    fun aDifferentAlbumInTheFormerFolderNeverReceivesTheArtworkWhichIsKeptDormant() {
        val impostor = identityOf(
            albumSongs(album = "Another Album", artist = "Someone Else", titlePrefix = "Other", idBase = 30)
        )
        assertEquals("Same folders, same owner key", original.ownerKey, impostor.ownerKey)
        val decision = plan(entry(original, FRONT), library = listOf(impostor)).decisions.single()
        val dormant = decision as Decision.KeepDormant
        assertEquals("Kept under its recorded album, not applied to the album now there", original.ownerKey, dormant.entry.ownerKey)
        assertEquals(original.descriptor, dormant.entry.descriptor)
        assertFalse(AlbumArtworkCompatibility.isCompatible(original.descriptor, impostor))
    }

    @Test
    fun aDifferentAlbumByTheSameArtistInTheFormerFolderIsKeptDormant() {
        val sameArtist = identityOf(albumSongs(album = "Second Album", titlePrefix = "New", idBase = 35))
        assertEquals(original.ownerKey, sameArtist.ownerKey)
        assertEquals(original.descriptor.normalizedAlbumArtist, sameArtist.descriptor.normalizedAlbumArtist)
        val decisions = plan(entry(original, FRONT), entry(original, BACK), library = listOf(sameArtist)).decisions
        assertEquals(2, decisions.size)
        decisions.forEach { decision -> assertEquals(original.ownerKey, (decision as Decision.KeepDormant).entry.ownerKey) }
    }

    @Test
    fun aRetitledAlbumInItsFolderReceivesItsArtwork() {
        val retitled = identityOf(albumSongs(album = "Album (Remastered)"))
        val applied = plan(entry(original, FRONT), library = listOf(retitled)).decisions.single() as Decision.Apply
        assertEquals(retitled.ownerKey, applied.target.ownerKey)
    }

    @Test
    fun aTitleAndArtistAloneNeverBind() {
        val namesake = identityOf(albumSongs(folder = "Music/Other/Album", titlePrefix = "Different", idBase = 40))
        val decision = plan(entry(original, FRONT), library = listOf(namesake)).decisions.single()
        assertTrue("Kept dormant, never applied to the namesake", decision is Decision.KeepDormant)
    }

    @Test
    fun anAmbiguousMatchIsKeptDormantAndNeverApplied() {
        val library = identities(albumSongs(volume = "aaaa-1111", idBase = 50) + albumSongs(volume = "bbbb-2222", idBase = 60))
        assertEquals(2, library.size)
        val decision = plan(entry(original, FRONT), library = library).decisions.single()
        assertEquals(Decision.KeepDormant::class, decision::class)
    }

    @Test
    fun withoutAKnownLibraryEverythingValidIsKeptDormant() {
        val result = plan(entry(original, FRONT), entry(original, BACK), library = emptyList())
        assertEquals(2, result.dormant)
        assertEquals(0, result.applied)
    }

    @Test
    fun malformedEntriesAreRejectedAsInvalid() {
        val front = entry(original, FRONT)
        val wrongKey = front.copy(ownerKey = "album_" + "0".repeat(64))
        val futureVersion = front.copy(albumArtwork = front.albumArtwork!!.copy(identityVersion = 99))
        val unsortedFolders = front.copy(albumArtwork = front.albumArtwork!!.copy(folderLocations = listOf("rel:b|x", "rel:a|x")))
        val badReference = front.copy(assetReference = "../escape")
        val noDescriptor = front.copy(albumArtwork = null)
        val result = plan(wrongKey, futureVersion, unsortedFolders, badReference, noDescriptor, library = listOf(original))
        assertEquals(5, result.rejected(Rejection.INVALID))
    }

    @Test
    fun entriesWithoutImagesAreRejectedAsMissing() {
        val result = plan(entry(original, FRONT), library = listOf(original), withImages = false)
        assertEquals(1, result.rejected(Rejection.MISSING_IMAGE))
    }

    @Test
    fun duplicateEntriesForOneAlbumSideAreAllRejected() {
        val result = plan(entry(original, FRONT, "front-1.image"), entry(original, FRONT, "front-2.image"), library = listOf(original))
        assertEquals(2, result.rejected(Rejection.CONFLICT))
    }

    @Test
    fun theStrongestEvidenceWinsWhenSeveralEntriesBindOneAlbum() {
        val formerLocation = identityOf(albumSongs(folder = "Music/Old/Album", idBase = 70))
        val result = plan(entry(original, FRONT, "own.image"), entry(formerLocation, FRONT, "moved.image"), library = listOf(original))
        val applied = result.decisions.filterIsInstance<Decision.Apply>().single()
        assertEquals("own.image", applied.metadata.assetReference)
        assertEquals(1, result.rejected(Rejection.CONFLICT))
    }

    @Test
    fun equallyStrongCompetingEntriesAreAllRejected() {
        val first = identityOf(albumSongs(folder = "Music/One/Album", idBase = 80))
        val second = identityOf(albumSongs(folder = "Music/Two/Album", idBase = 90))
        val current = identityOf(albumSongs(folder = "Music/Now/Album", idBase = 100))
        val result = plan(entry(first, BACK, "a.image"), entry(second, BACK, "b.image"), library = listOf(current))
        assertEquals(2, result.rejected(Rejection.CONFLICT))
    }

    @Test
    fun frontAndBackArePlannedIndependently() {
        // Two front entries conflict; the back entry of the same album is still restored.
        val formerLocation = identityOf(albumSongs(folder = "Music/Old/Album", idBase = 110))
        val other = identityOf(albumSongs(folder = "Music/Older/Album", idBase = 120))
        val result = plan(
            entry(formerLocation, FRONT, "f1.image"),
            entry(other, FRONT, "f2.image"),
            entry(original, BACK, "b.image"),
            library = listOf(original)
        )
        assertEquals(2, result.rejected(Rejection.CONFLICT))
        val back = result.decisions.filterIsInstance<Decision.Apply>().single()
        assertEquals(BACK, back.entry.side)
    }
}
