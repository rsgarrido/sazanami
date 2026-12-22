package io.github.rsgarrido.sazanami.data.backup

import io.github.rsgarrido.sazanami.data.AlbumArtworkAssignment
import io.github.rsgarrido.sazanami.data.AlbumArtworkCompatibility
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identities
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkRebinding.Evidence
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.BACK
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.FRONT
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenance
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenanceFixtures.provenance
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenanceFixtures.synthetic
import io.github.rsgarrido.sazanami.data.backup.AlbumArtworkBackup.Decision
import io.github.rsgarrido.sazanami.data.backup.AlbumArtworkBackup.Rejection
import io.github.rsgarrido.sazanami.data.visual.VisualAssetOwnerType
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Album artwork entries (schema 21, provenance from 22), and how a restore decides what to do with each one. */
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

    private fun entry(
        identity: AlbumArtworkIdentity,
        side: AlbumArtworkSide,
        reference: String = "${side.name.lowercase()}-1.image",
        provenance: SavedAlbumArtworkProvenance? = null
    ) = checkNotNull(
        AlbumArtworkBackup.metadataFor(AlbumArtworkAssignment(identity.ownerKey, side, reference, 1L, identity.descriptor, provenance))
    )

    private fun plan(
        vararg entries: BackupVisualAsset,
        library: List<AlbumArtworkIdentity>,
        withImages: Boolean = true,
        restoresSynthetic: Boolean = false
    ) = AlbumArtworkBackup.plan(entries.toList(), hasImages = { withImages }, library = library, restoresSynthetic = restoresSynthetic)

    private val Decision.provenance: SavedAlbumArtworkProvenance?
        get() = when (this) {
            is Decision.Apply -> entry.provenance
            is Decision.KeepDormant -> entry.provenance
            is Decision.Reject -> error("Rejected: $reason")
        }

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
    fun manualAlbumArtworkRoundTripsWithoutProvenance() {
        val encoded = AppBackupJson.encodeBackup(backupWith(entry(original, FRONT), entry(original, BACK, "back-7.image")))
        assertTrue(encoded.contains("\"schemaVersion\":${AppBackupJson.CURRENT_SCHEMA_VERSION}"))
        val decoded = AppBackupJson.decodeBackup(encoded)
        assertEquals(22, decoded.schemaVersion)
        assertTrue(decoded.includesAlbumArtwork)
        assertEquals(listOf(entry(original, FRONT), entry(original, BACK, "back-7.image")), decoded.visualAssets)
        val restored = plan(*decoded.visualAssets.toTypedArray(), library = listOf(original)).decisions.map { (it as Decision.Apply).entry }
        assertEquals(listOf(FRONT, BACK), restored.map { it.side })
        assertEquals(original.descriptor, restored.first().descriptor)
        assertTrue(restored.all { it.provenance == null })
    }

    @Test
    fun aSchema22ArchiveRoundTripsEachSidesProvenance() {
        val front = entry(original, FRONT, provenance = provenance(types = listOf("Back")))
        val back = entry(original, BACK)
        val absent = entry(identityOf(albumSongs(folder = "Music/Gone/Album", album = "Gone", titlePrefix = "Gone", idBase = 200)), BACK, provenance = provenance(comment = null))
        val output = ByteArrayOutputStream()
        val written = backupWith(front, back, absent)
        BackupArchive.write(written.copy(visualAssetPayloads = written.visualAssets.map { BackupVisualAssetPayload(it, byteArrayOf(1), byteArrayOf(2)) }), output)
        val read = BackupArchive.read(ByteArrayInputStream(output.toByteArray()))
        assertEquals(written.visualAssets, read.visualAssetPayloads.map { it.metadata })

        val decisions = plan(*read.visualAssets.toTypedArray(), library = listOf(original)).decisions
        assertTrue(decisions[0] is Decision.Apply && decisions[1] is Decision.Apply)
        assertEquals(provenance(types = listOf("Back")), decisions[0].provenance)
        assertNull("Manual artwork stays manual", decisions[1].provenance)
        assertTrue("Its album is not in the library", decisions[2] is Decision.KeepDormant)
        assertEquals(provenance(comment = null), decisions[2].provenance)
    }

    @Test
    fun aSchema21BackupIsStillRestoredAsManualArtwork() {
        val json = AppBackupJson.encodeBackup(backupWith(entry(original, FRONT), entry(original, BACK), schemaVersion = 21))
        // As schema 21 wrote it: the field did not exist.
        val written = json.replace(",\"albumArtworkProvenance\":null", "")
        assertFalse(written.contains("albumArtworkProvenance"))
        val decoded = AppBackupJson.decodeBackup(written)
        assertEquals(AppBackupJson.CURRENT_SCHEMA_VERSION, decoded.schemaVersion)
        assertTrue(decoded.includesAlbumArtwork)
        val decisions = plan(*decoded.visualAssets.toTypedArray(), library = listOf(original)).decisions
        assertEquals(2, decisions.size)
        decisions.forEach { assertNull(it.provenance) }
    }

    @Test
    fun anOlderBackupClaimingAlbumArtworkProvenanceIsRejected() {
        val claims = listOf(
            entry(original, FRONT, provenance = provenance()),
            // Even one that records nothing readable is a claim, never manual artwork.
            entry(original, FRONT).copy(albumArtworkProvenance = BackupAlbumArtworkProvenance()),
            // Schema 14 and earlier drop their visual assets when migrated: the claim is seen first.
            BackupVisualAsset(
                VisualAssetOwnerType.ARTIST_IMAGE.name, "artist_key", "artist-1.image", "artist", "a", "b",
                albumArtworkProvenance = BackupAlbumArtworkProvenance()
            )
        )
        for (schema in listOf(14, 19, 20, 21)) claims.forEach { claim ->
            val encoded = AppBackupJson.encodeBackup(backupWith(claim, schemaVersion = schema))
            val failure = assertThrows("Schema $schema", IllegalArgumentException::class.java) { AppBackupJson.decodeBackup(encoded) }
            assertEquals("Sazanami backup schema $schema cannot contain online album artwork provenance.", failure.message)
        }
    }

    @Test
    fun albumArtworkProvenanceOnAnotherAssetIsRejected() {
        val recorded = entry(original, FRONT, provenance = provenance()).albumArtworkProvenance
        listOf(VisualAssetOwnerType.ARTIST_IMAGE, VisualAssetOwnerType.PLAYLIST_IMAGE).forEach { type ->
            val other = BackupVisualAsset(type.name, "7", "other-1.image", "artist", "a", "b", albumArtworkProvenance = recorded)
            assertThrows(IllegalArgumentException::class.java) {
                AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(backupWith(other)))
            }
        }
    }

    // ---- Provenance ----

    @Test
    fun unreadableProvenanceLeavesOutThatSideOnly() {
        val online = entry(original, FRONT, provenance = provenance())
        val recorded = checkNotNull(online.albumArtworkProvenance)
        val back = entry(original, BACK)
        listOf(
            BackupAlbumArtworkProvenance(),
            recorded.copy(sourceId = null),
            recorded.copy(sourceId = "future_source"),
            recorded.copy(formatVersion = 2),
            recorded.copy(payload = null),
            recorded.copy(payload = "{}"),
            recorded.copy(payload = recorded.payload!!.replace("\"width\":1200", "\"width\":0"))
        ).forEach { damaged ->
            assertFalse(damaged == recorded)
            // It still decodes, so the rest of the backup is restored and the user is told.
            val decoded = AppBackupJson.decodeBackup(
                AppBackupJson.encodeBackup(backupWith(online.copy(albumArtworkProvenance = damaged), back))
            )
            val result = plan(*decoded.visualAssets.toTypedArray(), library = listOf(original))
            assertEquals("$damaged", 1, result.rejected(Rejection.UNREADABLE_PROVENANCE))
            assertEquals(BACK, result.decisions.filterIsInstance<Decision.Apply>().single().entry.side)
        }
    }

    @Test
    fun syntheticArtworkIsRestoredOnlyWhereItIsAllowed() {
        val made = entry(original, FRONT, provenance = synthetic())
        val real = entry(original, BACK, provenance = provenance())
        val absent = entry(identityOf(albumSongs(folder = "Music/Gone/Album", album = "Gone", titlePrefix = "Gone", idBase = 210)), FRONT, provenance = synthetic())

        val debug = plan(made, real, absent, library = listOf(original), restoresSynthetic = true)
        assertEquals(2 to 1, debug.applied to debug.dormant)
        assertEquals(synthetic(), debug.decisions[0].provenance)
        assertEquals(synthetic(), debug.decisions[2].provenance)

        // Release and benchmark builds: neither applied nor kept dormant.
        val release = plan(made, real, absent, library = listOf(original), restoresSynthetic = false)
        assertEquals(2, release.rejected(Rejection.SYNTHETIC))
        assertEquals(1 to 0, release.applied to release.dormant)
    }

    @Test
    fun leftOutArtworkNeverCompetesWithWhatIsRestored() {
        val made = entry(original, FRONT, "synthetic.image", synthetic())
        val damaged = entry(original, FRONT, "damaged.image", provenance())
            .copy(albumArtworkProvenance = BackupAlbumArtworkProvenance())
        val result = plan(made, damaged, entry(original, FRONT, "manual.image"), library = listOf(original))
        assertEquals("manual.image", result.decisions.filterIsInstance<Decision.Apply>().single().metadata.assetReference)
        assertEquals(0, result.rejected(Rejection.CONFLICT))
    }

    @Test
    fun theSummaryAnnouncesWhatEachBuildWillLeaveOut() {
        val made = entry(original, FRONT, provenance = synthetic())
        val damaged = entry(original, BACK, provenance = provenance())
            .copy(albumArtworkProvenance = BackupAlbumArtworkProvenance("future_source", 1, "{}"))
        val backup = backupWith(made, damaged, entry(original, BACK, "no-image.image")).copy(
            visualAssetPayloads = listOf(made, damaged).map { BackupVisualAssetPayload(it, ByteArray(1), ByteArray(1)) }
        )
        val release = backup.toBackupRestoreSummary(restoresSyntheticAlbumArtwork = false)
        assertEquals(3, release.albumArtworkCount)
        assertEquals(1, release.albumArtworkUnrestorableCount)
        assertEquals(1, release.albumArtworkUnreadableProvenanceCount)
        assertEquals(1, release.albumArtworkSyntheticCount)
        assertEquals(0, backup.toBackupRestoreSummary(restoresSyntheticAlbumArtwork = true).albumArtworkSyntheticCount)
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
        val unreadableProvenance = AlbumArtworkAssignment(original.ownerKey, FRONT, "f.image", 1L, original.descriptor, hasUnreadableProvenance = true)
        val unreadableDescriptor = AlbumArtworkAssignment(original.ownerKey, FRONT, "f.image", 1L, null)
        assertNull("Never exported as manual artwork instead", AlbumArtworkBackup.metadataFor(unreadableProvenance))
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
