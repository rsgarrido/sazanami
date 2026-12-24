package io.github.rsgarrido.sazanami.data

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/**
 * Only a file left untouched by a transient problem, or restored and verified, is retried: a file
 * an attempt could not restore is never taken as a retry's new starting point, and permanent
 * refusals are not retried. Restored files are rescanned; a file left for recovery is not.
 */
class BatchArtworkRetryTest {
    private fun song(key: String): Song {
        val uri = mock(Uri::class.java)
        `when`(uri.toString()).thenReturn("content://media/external/audio/$key")
        return Song(
            id = key.hashCode().toLong(),
            title = key,
            artist = "Artist",
            album = "Album",
            trackNumber = 1,
            duration = 1_000,
            uri = uri,
            filePath = "/music/$key.mp3",
            folderPath = "/music",
            albumArtUri = null,
            volumeName = "external",
            displayName = key,
            relativePath = "Music/"
        )
    }

    private fun target(song: Song) = BatchMetadataTargetId(
        referenceKey = song.membershipKey(),
        mediaStoreId = song.id,
        filePath = song.filePath,
        volumeName = song.volumeName,
        displayName = song.displayName
    )

    private fun resultFor(kind: ExplicitPatchFailureKind?): BatchTargetResult {
        val song = song(kind?.name ?: "none")
        return BatchTargetResult(target(song), kind.toTargetStatus(), resolvedSong = song)
    }

    @Test fun eachFailureKindMapsToAStatusThatSaysWhetherRetryingCanHelp() {
        val retryable = ExplicitPatchFailureKind.entries.filter { resultFor(it).isRetryableFailure() }.toSet()

        assertEquals(
            setOf(
                // A missing file, or a check outside the journaled write.
                ExplicitPatchFailureKind.WRITE,
                ExplicitPatchFailureKind.VERIFICATION,
                // Nothing was written, for a reason that may pass.
                ExplicitPatchFailureKind.NOT_WRITTEN,
                ExplicitPatchFailureKind.PERMISSION_DENIED,
                ExplicitPatchFailureKind.PLAYBACK_CONFLICT,
                // The original was restored and verified byte for byte.
                ExplicitPatchFailureKind.RESTORED
            ),
            retryable
        )
    }

    @Test fun aFileThisAttemptCouldNotRestoreIsNeverRetried() {
        val unresolved = resultFor(ExplicitPatchFailureKind.RECOVERY_REQUIRED)
        assertEquals(BatchTargetStatus.RECOVERY_PENDING, unresolved.status)
        assertFalse(unresolved.isRetryableFailure())
    }

    @Test fun permanentRefusalsAreNotRetried() {
        listOf(
            ExplicitPatchFailureKind.ARTWORK_UNSAFE,
            ExplicitPatchFailureKind.ARTWORK_UNSUPPORTED,
            ExplicitPatchFailureKind.TEXT_UNSUPPORTED,
            ExplicitPatchFailureKind.VALUE_UNSUPPORTED
        ).forEach { kind ->
            val refused = resultFor(kind)
            assertEquals(BatchTargetStatus.UNSUPPORTED, refused.status)
            assertFalse(kind.name, refused.isRetryableFailure())
        }
    }

    @Test fun aTrackHeldByPlaybackIsReportedAsInUseAndMayBeRetried() {
        val inUse = resultFor(ExplicitPatchFailureKind.PLAYBACK_CONFLICT)
        assertEquals(BatchTargetStatus.IN_USE, inUse.status)
        assertTrue(inUse.isRetryableFailure())
    }

    @Test fun restoredFilesAreRescannedButAFileLeftForRecoveryIsNot() {
        val written = song("written")
        val restored = song("restored")
        val unresolved = song("unresolved")
        val untouched = song("untouched")
        val plan = BatchMetadataPlan(
            selectedTargets = listOf(written, restored, unresolved, untouched).map(::target),
            fieldChanges = emptyMap(),
            artworkChange = null
        )
        val result = BatchMetadataExecutionResult(
            plan,
            listOf(
                BatchTargetResult(target(written), BatchTargetStatus.SUCCESS, resolvedSong = written),
                BatchTargetResult(target(restored), BatchTargetStatus.RESTORED, resolvedSong = restored),
                BatchTargetResult(target(unresolved), BatchTargetStatus.RECOVERY_PENDING, resolvedSong = unresolved),
                BatchTargetResult(target(untouched), BatchTargetStatus.IN_USE, resolvedSong = untouched)
            ),
            wasCancelled = false
        )

        assertEquals(listOf(written, restored).map { it.membershipKey() }, result.changedSongs().map { it.membershipKey() })
        assertEquals("A restored file is not reported as updated", 1, result.successCount)
    }
}
