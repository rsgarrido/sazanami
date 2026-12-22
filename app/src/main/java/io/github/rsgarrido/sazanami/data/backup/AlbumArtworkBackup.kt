package io.github.rsgarrido.sazanami.data.backup

import io.github.rsgarrido.sazanami.BuildConfig
import io.github.rsgarrido.sazanami.data.AlbumArtworkAssignment
import io.github.rsgarrido.sazanami.data.AlbumArtworkCompatibility
import io.github.rsgarrido.sazanami.data.AlbumArtworkDescriptor
import io.github.rsgarrido.sazanami.data.AlbumArtworkDescriptorMatcher
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentities
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkRebinding
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenance
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenanceFormat
import io.github.rsgarrido.sazanami.data.visual.VisualAssetVariant
import io.github.rsgarrido.sazanami.data.visualAssetOwnerType

/**
 * App-managed front and back album artwork in backups (schema 21), with the provenance of
 * artwork saved from an online source (schema 22).
 *
 * Each side of each album is one [BackupVisualAsset] whose owner type names the side, whose owner
 * key is the album's opaque owner key, and whose [BackupVisualAsset.albumArtwork] records the
 * album identity descriptor. A restore never trusts the owner key alone: see [plan].
 *
 * Artwork that claims an online source is restored with its complete provenance or not at all,
 * never as manual artwork. All of this is local: no provider is asked about anything.
 */
internal object AlbumArtworkBackup {
    private val SAFE_REFERENCE = Regex("[A-Za-z0-9_.-]+")

    /**
     * Whether this build restores synthetic online artwork, which only debug builds can create.
     * Release and benchmark builds are not debuggable and leave it out of every restore.
     */
    val RESTORES_SYNTHETIC: Boolean = BuildConfig.DEBUG

    fun isAlbumArtworkEntry(asset: BackupVisualAsset): Boolean =
        sideOf(asset.ownerType) != null || asset.albumArtwork != null || asset.albumArtworkProvenance != null

    /** The side an owner type stands for, or null for an owner type that is not album artwork. */
    fun sideOf(ownerType: String): AlbumArtworkSide? =
        AlbumArtworkSide.entries.firstOrNull { it.visualAssetOwnerType.name == ownerType }

    /**
     * Structure only: a descriptor and album artwork provenance belong to album artwork entries
     * alone. A malformed album entry, or one whose provenance cannot be read, does not reject the
     * backup: it is reported and left out by the restore ([plan]).
     */
    fun validateStructure(assets: List<BackupVisualAsset>) {
        assets.forEach { asset ->
            if (asset.albumArtwork != null) {
                require(sideOf(asset.ownerType) != null) { "Backup album identity is only valid for album artwork." }
            }
            if (asset.albumArtworkProvenance != null) {
                require(sideOf(asset.ownerType) != null) { "Backup album artwork provenance is only valid for album artwork." }
            }
            if (sideOf(asset.ownerType) != null) {
                require(asset.artistPictureProvenance == null) { "Backup album artwork cannot carry artist provenance." }
            }
        }
    }

    // ---- Export ----

    /**
     * The backup entry of [assignment], with its provenance if it was saved from an online
     * source, or null when it cannot be represented faithfully: its descriptor or its provenance
     * cannot be read (it is never exported as manual artwork instead). Callers count a null as
     * artwork not exported.
     */
    fun metadataFor(assignment: AlbumArtworkAssignment): BackupVisualAsset? {
        if (assignment.hasUnreadableProvenance) return null
        val descriptor = assignment.descriptor ?: return null
        if (!AlbumArtworkIdentities.isOwnerKey(assignment.albumKey)) return null
        if (!SAFE_REFERENCE.matches(assignment.assetReference)) return null
        val root = "visual_assets/albums/${assignment.side.name.lowercase()}/${assignment.albumKey}/${assignment.assetReference}"
        return BackupVisualAsset(
            ownerType = assignment.side.visualAssetOwnerType.name,
            ownerKey = assignment.albumKey,
            assetReference = assignment.assetReference,
            thumbnailEntry = "$root/${VisualAssetVariant.THUMBNAIL.fileName}",
            displayEntry = "$root/${VisualAssetVariant.DISPLAY.fileName}",
            albumArtwork = descriptor.toBackup(),
            albumArtworkProvenance = assignment.provenance?.toBackup()
        )
    }

    fun SavedAlbumArtworkProvenance.toBackup(): BackupAlbumArtworkProvenance =
        SavedAlbumArtworkProvenanceFormat.encode(this).let { record ->
            BackupAlbumArtworkProvenance(record.sourceId, record.formatVersion, record.payload)
        }

    fun AlbumArtworkDescriptor.toBackup() = BackupAlbumArtworkDescriptor(
        identityVersion = identityVersion,
        displayTitle = displayTitle,
        displayArtist = displayArtist,
        normalizedTitle = normalizedTitle,
        normalizedAlbumArtist = normalizedAlbumArtist,
        folderLocations = folderLocations,
        contentFingerprint = contentFingerprint
    )

    // ---- Restore ----

    /** One valid album artwork entry of a backup, with its side, album identity and provenance. */
    data class Entry(
        val metadata: BackupVisualAsset,
        val side: AlbumArtworkSide,
        val ownerKey: String,
        val descriptor: AlbumArtworkDescriptor,
        /** Null only for an entry that claims none: manual artwork. */
        val provenance: SavedAlbumArtworkProvenance?
    )

    /** Why an entry of the backup was not restored. */
    enum class Rejection {
        /** The entry's album identity, side or reference is malformed. */
        INVALID,

        /** It claims an online source, but what it records is incomplete, malformed or unknown to this version. */
        UNREADABLE_PROVENANCE,

        /** It is a debug build's synthetic artwork, and this build does not restore any. */
        SYNTHETIC,

        /** Its image is missing from the archive or cannot be decoded. */
        MISSING_IMAGE,

        /** Several entries of the backup claim the same album side; none is guessed. */
        CONFLICT
    }

    sealed interface Decision {
        val metadata: BackupVisualAsset

        /** Restored for the library album [target], under its owner key and current descriptor. */
        data class Apply(
            val entry: Entry,
            val target: AlbumArtworkIdentity,
            val evidence: AlbumArtworkRebinding.Evidence
        ) : Decision {
            override val metadata: BackupVisualAsset get() = entry.metadata
        }

        /**
         * Restored as it was recorded, for an album that is not in the library now or cannot be
         * told apart from another one: it stays dormant, and applies only once the library's own
         * conservative binding finds exactly one album for it.
         */
        data class KeepDormant(val entry: Entry) : Decision {
            override val metadata: BackupVisualAsset get() = entry.metadata
        }

        data class Reject(override val metadata: BackupVisualAsset, val reason: Rejection) : Decision
    }

    /** The decision for every album artwork entry of a backup, in the backup's order. */
    data class Plan(val decisions: List<Decision>) {
        val applied: Int get() = decisions.count { it is Decision.Apply }
        val dormant: Int get() = decisions.count { it is Decision.KeepDormant }
        fun rejected(reason: Rejection): Int = decisions.count { it is Decision.Reject && it.reason == reason }
    }

    /** What can be told about one entry on its own, before any matching. */
    private sealed interface Screening {
        data class Accepted(val entry: Entry) : Screening
        data class Rejected(val reason: Rejection) : Screening
    }

    /** The one check of a single entry, for restoring it and for announcing what will be restored. */
    private fun screen(
        metadata: BackupVisualAsset,
        hasImages: (BackupVisualAsset) -> Boolean,
        restoresSynthetic: Boolean
    ): Screening {
        val recorded = metadata.albumArtworkProvenance
        val provenance = recorded?.let {
            SavedAlbumArtworkProvenanceFormat.decode(it.sourceId, it.formatVersion, it.payload)
                ?: return Screening.Rejected(Rejection.UNREADABLE_PROVENANCE)
        }
        if (provenance?.isSynthetic == true && !restoresSynthetic) return Screening.Rejected(Rejection.SYNTHETIC)
        val entry = identifiedEntry(metadata, provenance) ?: return Screening.Rejected(Rejection.INVALID)
        if (!hasImages(metadata)) return Screening.Rejected(Rejection.MISSING_IMAGE)
        return Screening.Accepted(entry)
    }

    /** The entry with its album identity, or null when that identity is malformed in any way. */
    private fun identifiedEntry(metadata: BackupVisualAsset, provenance: SavedAlbumArtworkProvenance?): Entry? {
        val side = sideOf(metadata.ownerType) ?: return null
        val recorded = metadata.albumArtwork ?: return null
        if (!AlbumArtworkIdentities.isOwnerKey(metadata.ownerKey)) return null
        if (!SAFE_REFERENCE.matches(metadata.assetReference)) return null
        // Only identity versions this app knows how to derive an owner key for.
        if (recorded.identityVersion != AlbumArtworkIdentities.CURRENT_VERSION) return null
        val descriptor = runCatching {
            AlbumArtworkDescriptor(
                identityVersion = recorded.identityVersion,
                displayTitle = recorded.displayTitle,
                displayArtist = recorded.displayArtist,
                normalizedTitle = recorded.normalizedTitle,
                normalizedAlbumArtist = recorded.normalizedAlbumArtist,
                folderLocations = recorded.folderLocations,
                contentFingerprint = recorded.contentFingerprint
            )
        }.getOrNull() ?: return null
        // The owner key must be exactly the one of the recorded folders: never trusted on its own.
        if (AlbumArtworkIdentities.ownerKeyFor(descriptor.folderLocations) != metadata.ownerKey) return null
        return Entry(metadata, side, metadata.ownerKey, descriptor, provenance)
    }

    /**
     * Decides, for each album artwork entry of a backup, how it is restored against [library]
     * (the current library albums' identities; empty when the library is not known):
     *
     * 1. Entries that claim an online source without provenance this version can read are
     *    rejected ([Rejection.UNREADABLE_PROVENANCE]), and synthetic ones too unless
     *    [restoresSynthetic] ([Rejection.SYNTHETIC]). Malformed entries are rejected
     *    ([Rejection.INVALID]); entries without both images in the archive ([hasImages]) are
     *    rejected ([Rejection.MISSING_IMAGE]); several entries for the same album side are all
     *    rejected ([Rejection.CONFLICT]).
     * 2. Each entry is matched with [AlbumArtworkDescriptorMatcher] (the Session 3 rules: a title
     *    or artist never binds on its own; ambiguity never falls through to weaker evidence).
     * 3. A bound entry is applied only if the album it bound to is compatible with the recorded
     *    one ([AlbumArtworkCompatibility], the rule normal resolution and management use too);
     *    otherwise (for example a different album now in its former folder) it is kept dormant
     *    as recorded, which [AlbumArtworkCompatibility] keeps from applying to that album.
     * 4. When several entries bind to the same album side, the one with the strongest evidence is
     *    applied if it is the only one with that evidence; the others are rejected as conflicts.
     * 5. Unmatched and ambiguous entries are kept dormant as recorded, as are entries restored
     *    while the library is not known: resolution applies them only once a compatible album is
     *    identified.
     *
     * Front and back are planned independently: a decision on one side never depends on the other.
     * Provenance never affects matching, nor do the types it reports affect the side.
     */
    fun plan(
        entries: List<BackupVisualAsset>,
        hasImages: (BackupVisualAsset) -> Boolean,
        library: Collection<AlbumArtworkIdentity>,
        restoresSynthetic: Boolean = RESTORES_SYNTHETIC
    ): Plan {
        val albumEntries = entries.filter(::isAlbumArtworkEntry)
        val decisions = arrayOfNulls<Decision>(albumEntries.size)
        val valid = mutableListOf<Pair<Int, Entry>>()
        albumEntries.forEachIndexed { index, metadata ->
            when (val screening = screen(metadata, hasImages, restoresSynthetic)) {
                is Screening.Accepted -> valid += index to screening.entry
                is Screening.Rejected -> decisions[index] = Decision.Reject(metadata, screening.reason)
            }
        }
        val duplicated = valid.groupingBy { (_, entry) -> entry.ownerKey to entry.side }.eachCount().filterValues { it > 1 }.keys
        val candidates = linkedMapOf<Pair<String, AlbumArtworkSide>, MutableList<Pair<Int, Decision.Apply>>>()
        val libraryIdentities = library.distinctBy(AlbumArtworkIdentity::ownerKey)
        valid.forEach { (index, entry) ->
            if ((entry.ownerKey to entry.side) in duplicated) {
                decisions[index] = Decision.Reject(entry.metadata, Rejection.CONFLICT)
                return@forEach
            }
            when (val match = AlbumArtworkDescriptorMatcher.match(entry.ownerKey, entry.descriptor, libraryIdentities)) {
                is AlbumArtworkRebinding.Bound ->
                    if (AlbumArtworkCompatibility.isCompatible(entry.descriptor, match.identity)) {
                        candidates.getOrPut(match.identity.ownerKey to entry.side) { mutableListOf() } +=
                            index to Decision.Apply(entry, match.identity, match.evidence)
                    } else {
                        // An incompatible album (for example a different album now in its former
                        // folder): kept dormant as recorded. Resolution applies the same rule, so
                        // it is never shown on that album, and it applies again if the album it
                        // was saved for returns to its folders.
                        decisions[index] = Decision.KeepDormant(entry)
                    }
                // Its own owner key is never a library album's here (that would have bound).
                is AlbumArtworkRebinding.Ambiguous, AlbumArtworkRebinding.Unmatched ->
                    decisions[index] = Decision.KeepDormant(entry)
            }
        }
        candidates.values.forEach { competing ->
            val strongest = competing.minOf { (_, apply) -> apply.evidence.ordinal }
            val winners = competing.filter { (_, apply) -> apply.evidence.ordinal == strongest }
            competing.forEach { (index, apply) ->
                decisions[index] = if (winners.size == 1 && winners.single().second === apply) {
                    apply
                } else {
                    Decision.Reject(apply.entry.metadata, Rejection.CONFLICT)
                }
            }
        }
        return Plan(decisions.map { checkNotNull(it) })
    }

    /** The album artwork entries of a backup that cannot be restored whatever the library is, by reason. */
    fun unrestorableCounts(
        backup: AppBackup,
        restoresSynthetic: Boolean = RESTORES_SYNTHETIC
    ): Map<Rejection, Int> {
        if (!backup.includesAlbumArtwork) return emptyMap()
        val withImages = backup.visualAssetPayloads.mapTo(hashSetOf()) { it.metadata }
        return backup.visualAssets.filter(::isAlbumArtworkEntry)
            .mapNotNull { (screen(it, { asset -> asset in withImages }, restoresSynthetic) as? Screening.Rejected)?.reason }
            .groupingBy { it }
            .eachCount()
    }

    fun entryCount(backup: AppBackup): Int = backup.visualAssets.count(::isAlbumArtworkEntry)
}
