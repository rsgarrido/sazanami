package io.github.rsgarrido.sazanami.data.backup

import io.github.rsgarrido.sazanami.data.SongReference
import io.github.rsgarrido.sazanami.data.local.LyricsOverrideEntity
import io.github.rsgarrido.sazanami.lyrics.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class LyricsBackupTest {
    @Test fun sourceBytesPortableReferenceAndCommittedRevisionRoundTripThroughArchive() {
        val text = "[xx:Keep]\r\n[offset:-100]\r\n[00:01.234]<00:01.234>Paper <00:01.800>stars"
        val bytes = byteArrayOf(0xff.toByte(), 0xfe.toByte()) + text.toByteArray(Charsets.UTF_16LE)
        val row = row(bytes)
        val backup = AppBackup(createdAt = 1, lyricsOverrides = LyricsBackup.export(listOf(row)))
        val output = ByteArrayOutputStream()
        BackupArchive.write(backup, output)
        val decoded = BackupArchive.read(ByteArrayInputStream(output.toByteArray()))
        val restored = LyricsBackup.validate(decoded.lyricsOverrides).single()
        assertArrayEquals(bytes, restored.sourceBytes)
        assertEquals(row.id, restored.id)
        assertEquals(row.revision, restored.revision)
        assertNull(restored.boundTrackKey)
        assertEquals("PENDING", restored.reconciliation)
        val reference = LyricsOverrideStore.decodeReference(restored.referenceJson)
        assertNull(reference.mediaStoreId)
        assertEquals("", reference.contentUri)
        assertEquals("", reference.volumeName)
        assertEquals("Music/", reference.relativePath)
        assertEquals(LyricsTiming.WORD.name, restored.timing)
        val json = AppBackupJson.encodeBackup(backup)
        assertFalse(json.contains("lyrics_drafts"))
        assertFalse(json.contains("device-uri"))
    }

    @Test fun schema17AndOlderBackupsMigrateWithNoOverrides() {
        val previous = AppBackup(schemaVersion = 17, createdAt = 1)
        val decoded = AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(previous))
        assertEquals(AppBackupJson.CURRENT_SCHEMA_VERSION, decoded.schemaVersion)
        assertTrue(decoded.lyricsOverrides.isEmpty())
    }

    @Test fun checksumEncodingEmptyAndDuplicateIdentitiesAreRejected() {
        val valid = LyricsBackup.export(listOf(row("Plain original".toByteArray()))).single()
        listOf(valid.copy(checksum = "wrong"), valid.copy(sourceBase64 = "not base64!"),
            valid.copy(sourceBase64 = ""), valid.copy(timing = "WORD"), valid.copy(updatedAt = 0)).forEach { invalid ->
            reject { LyricsBackup.validate(listOf(invalid)) }
        }
        reject { LyricsBackup.validate(listOf(valid, valid)) }
    }

    @Test fun aggregateAndPerDocumentPayloadLimitsRejectRatherThanOmitRecords() {
        val text = ("x".repeat(1000) + "\n").repeat(250)
        val valid = LyricsBackup.export(listOf(row(text.toByteArray()))).single()
        reject { LyricsBackup.validate((0..34).map { valid.copy(id = "id-$it") }) }
        reject { LyricsBackup.validate(listOf(valid.copy(sourceBase64 = "A".repeat(400_000)))) }
        reject { LyricsBackup.validate((0..LyricsEditingLimits.OVERRIDES).map { valid.copy(id = "id-$it") }) }
    }

    @Test fun schemaNewerThanSupportedIsRejectedRatherThanReadAsOldBackup() {
        val current = AppBackupJson.encodeBackup(AppBackup(createdAt = 1))
        val json = current.replace("\"schemaVersion\":${AppBackupJson.CURRENT_SCHEMA_VERSION}", "\"schemaVersion\":${AppBackupJson.CURRENT_SCHEMA_VERSION + 1}")
        // Guards against the substitution silently becoming a no-op when the schema advances.
        assertNotEquals(current, json)
        reject { AppBackupJson.decodeBackup(json) }
    }

    @Test fun onlySyntheticLyricsAreLeftOutAndOnlyByBuildsThatDoNotRestoreThem() {
        val base = row("Words".toByteArray())
        val rows = listOf(
            base.copy(id = "synthetic", originId = "synthetic:7"),
            base.copy(id = "manual", originId = "", originRevision = ""),
            base.copy(id = "lrclib", originId = "lrclib:3141"),
            base.copy(id = "embedded", originId = "embedded:device-uri")
        )
        // The origin kind is what a backup keeps, so the archive format is unchanged.
        val archived = AppBackupJson.decodeBackup(
            AppBackupJson.encodeBackup(
                AppBackup(createdAt = 1, canonicalListeningHistory = BackupListeningHistoryV2(), lyricsOverrides = LyricsBackup.export(rows))
            )
        )
        val validated = LyricsBackup.validate(archived.lyricsOverrides)
        assertEquals(4, validated.size)

        val release = LyricsBackup.restorable(validated, restoresSynthetic = false)
        assertEquals(listOf("manual", "lrclib", "embedded"), release.map { it.id })
        assertEquals(listOf("", "lrclib", "embedded"), release.map { it.originId })
        assertEquals(validated, LyricsBackup.restorable(validated, restoresSynthetic = true))

        val summary = archived.toBackupRestoreSummary(restoresSyntheticArtwork = false)
        assertEquals(4 to 1, summary.lyricsOverrideCount to summary.lyricsSyntheticCount)
        val debug = archived.toBackupRestoreSummary(restoresSyntheticArtwork = true)
        assertEquals(4 to 0, debug.lyricsOverrideCount to debug.lyricsSyntheticCount)
    }

    @Test fun invalidSyntheticLyricsStillRejectTheWholeBackup() {
        val valid = LyricsBackup.export(listOf(row("Words".toByteArray()))).single()
        // Never skipped before being validated.
        reject { LyricsBackup.validate(listOf(valid, valid.copy(id = "made", originKind = "synthetic", checksum = "wrong"))) }
    }

    private fun row(bytes: ByteArray): LyricsOverrideEntity {
        val source = LrcParser().parseSource(bytes)
        val reference = SongReference(mediaStoreId = 7, volumeName = "primary", contentUri = "content://device-uri/7",
            displayName = "synthetic.flac", relativePath = "Music/", duration = 10_000, fileSizeBytes = 1024)
        return LyricsOverrideEntity("id", LyricsOverrideStore.encodeReference(reference), "qualified", bytes, "commit-revision",
            source.revision, SourcedLyrics(LrcParser().project(source), LyricsSource.LocalOverride("id")).timing.name,
            "embedded:device-uri", "original-revision", 1, 2, "BOUND")
    }
    private fun reject(block: () -> Unit) {
        try { block(); fail("Expected invalid backup rejection") } catch (_: IllegalArgumentException) { }
    }
}
