package io.github.rsgarrido.sazanami.online.lyricsearch

import android.net.Uri
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.backup.LyricsBackup
import io.github.rsgarrido.sazanami.data.local.AppDatabase
import io.github.rsgarrido.sazanami.lyrics.LyricsCommitResult
import io.github.rsgarrido.sazanami.lyrics.LyricsDraftState
import io.github.rsgarrido.sazanami.lyrics.LyricsEditError
import io.github.rsgarrido.sazanami.lyrics.LyricsLookupResult
import io.github.rsgarrido.sazanami.lyrics.LyricsOverrideStore
import io.github.rsgarrido.sazanami.lyrics.LyricsSource
import io.github.rsgarrido.sazanami.lyrics.toLyricsIdentity
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsCandidate
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsContent
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsDocumentPreparer
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFormat
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparation
import io.github.rsgarrido.sazanami.online.lyrics.PreparedOnlineLyrics
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Online lyrics saved through the real Room-backed override store: the guarded commit, exact
 * bytes and provenance, editor drafts, backup export and restore, rescans and removal. Content
 * is synthetic; nothing here touches the network.
 */
@RunWith(AndroidJUnit4::class)
class OnlineLyricsPersistenceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "online-lyrics-persistence-${UUID.randomUUID()}.db"
    private lateinit var database: AppDatabase
    private lateinit var store: LyricsOverrideStore
    private lateinit var persistence: OnlineLyricsPersistence
    private val song = song(1, "primary")

    @Before fun setUp() = runBlocking {
        database = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
        store = LyricsOverrideStore(database)
        persistence = OverrideStoreOnlineLyricsPersistence(store)
        store.updateLibrary(listOf(song))
    }

    @After fun tearDown() {
        database.close()
        context.deleteDatabase(name)
    }

    private fun prepared(format: OnlineLyricsFormat, recordId: String = "3141"): PreparedOnlineLyrics {
        val candidate = OnlineLyricsCandidate(
            providerId = "lrclib",
            recordId = recordId,
            trackName = "Synthetic",
            artistName = "Original author",
            albumName = "Album",
            durationMillis = 10_000L,
            content = OnlineLyricsContent.Available(plain = PLAIN, synced = SYNCED)
        )
        return (OnlineLyricsDocumentPreparer().prepare(candidate, format) as OnlineLyricsPreparation.Ready).lyrics
    }

    private suspend fun baseline(lyrics: PreparedOnlineLyrics, target: Song = song): LyricsDraftState {
        val rows = store.associated(target.toLyricsIdentity())
        return LyricsDraftState(
            epoch = store.epoch(),
            originId = OnlineLyricsOrigin.originId(lyrics.provenance),
            originRevision = lyrics.source.revision,
            overrideId = rows.singleOrNull()?.id,
            overrideRevision = rows.singleOrNull()?.revision,
            baselineChecksum = lyrics.source.revision
        )
    }

    private suspend fun editorBaseline(target: Song = song): LyricsDraftState {
        val rows = store.associated(target.toLyricsIdentity())
        return LyricsDraftState(store.epoch(), "", "", rows.singleOrNull()?.id, rows.singleOrNull()?.revision, "baseline")
    }

    @Test fun aGuardedCommitStoresTheExactDocumentWithProvenanceAndKeepsEditorDrafts() = runBlocking {
        val target = song.toLyricsIdentity()
        val draftState = editorBaseline()
        store.checkpoint(target, "Unsaved editor work".toByteArray(), draftState)
        val lyrics = prepared(OnlineLyricsFormat.SYNCED)

        val saved = persistence.commit(target, lyrics.source, baseline(lyrics)) { true } as LyricsCommitResult.Saved
        val row = database.lyricsDao().overrides().single()
        assertEquals(saved.row.id, row.id)
        assertArrayEquals(SYNCED.toByteArray(Charsets.UTF_8), row.sourceBytes)
        assertEquals("lrclib:3141", row.originId)
        assertEquals(row.checksum, row.originRevision)
        assertEquals(OnlineLyricsSavedOrigin("lrclib", "3141", OnlineLyricsFormat.SYNCED, unchanged = true), OnlineLyricsOrigin.of(row))
        val found = store.find(target) as LyricsLookupResult.Found
        assertEquals(LyricsSource.LocalOverride(row.id), found.lyrics.source)
        assertEquals(SYNCED, found.lyrics.sourceDocument!!.originalText)

        // The editor's work survives, and its outdated baseline cannot overwrite the new lyrics.
        assertEquals("Unsaved editor work", store.loadDraft(target)!!.sourceBytes.toString(Charsets.UTF_8))
        val stale = store.commit(target, lyrics.source, draftState) as LyricsCommitResult.Failed
        assertEquals(LyricsEditError.REVISION_CONFLICT, stale.reason)
    }

    @Test fun plainAndSynchronizedVersionsNeverShareARevision() = runBlocking {
        val plain = prepared(OnlineLyricsFormat.PLAIN)
        val synced = prepared(OnlineLyricsFormat.SYNCED)
        assertNotEquals(plain.source.revision, synced.source.revision)
        val target = song.toLyricsIdentity()
        persistence.commit(target, plain.source, baseline(plain)) { true } as LyricsCommitResult.Saved
        val row = database.lyricsDao().overrides().single()
        assertEquals(OnlineLyricsFormat.PLAIN, OnlineLyricsOrigin.of(row)!!.format)
        assertArrayEquals(PLAIN.toByteArray(Charsets.UTF_8), row.sourceBytes)
    }

    @Test fun aRefusingGuardRollsBackAndLeavesEverythingAsItWas() = runBlocking {
        val target = song.toLyricsIdentity()
        store.commit(target, prepared(OnlineLyricsFormat.PLAIN).source, editorBaseline())
        val before = database.lyricsDao().overrides().single()
        store.checkpoint(target, "Draft".toByteArray(), editorBaseline())
        val lyrics = prepared(OnlineLyricsFormat.SYNCED)

        val calls = AtomicInteger()
        assertNull(persistence.commit(target, lyrics.source, baseline(lyrics)) { calls.incrementAndGet(); false })
        assertEquals(1, calls.get())
        val after = database.lyricsDao().overrides().single()
        assertEquals(before.revision, after.revision)
        assertArrayEquals(before.sourceBytes, after.sourceBytes)
        assertNotNull(store.loadDraft(target))
    }

    @Test fun missingAndAmbiguousTargetsAreRejectedBeforeTheGuard() = runBlocking {
        val target = song.toLyricsIdentity()
        val lyrics = prepared(OnlineLyricsFormat.SYNCED)
        val state = baseline(lyrics)
        val calls = AtomicInteger()
        store.updateLibrary(emptyList())
        val missing = persistence.commit(target, lyrics.source, state) { calls.incrementAndGet(); true } as LyricsCommitResult.Failed
        assertEquals(LyricsEditError.TARGET_MISSING, missing.reason)
        store.updateLibrary(listOf(song, song.copy(title = "Conflicting library row")))
        val ambiguous = persistence.commit(target, lyrics.source, state) { calls.incrementAndGet(); true } as LyricsCommitResult.Failed
        assertEquals(LyricsEditError.TARGET_AMBIGUOUS, ambiguous.reason)
        assertEquals(0, calls.get())
        assertTrue(database.lyricsDao().overrides().isEmpty())
    }

    @Test fun duplicateTracksOnOtherVolumesAreNotAssociated() = runBlocking {
        val card = song(1, "card")
        store.updateLibrary(listOf(song, card))
        val lyrics = prepared(OnlineLyricsFormat.SYNCED)
        persistence.commit(song.toLyricsIdentity(), lyrics.source, baseline(lyrics)) { true } as LyricsCommitResult.Saved
        assertTrue(store.associated(card.toLyricsIdentity()).isEmpty())
        assertNull(store.find(card.toLyricsIdentity()))
        assertNotNull(store.find(song.toLyricsIdentity()))
    }

    @Test fun backupKeepsTheDocumentAndProviderButNotTheRecord() = runBlocking {
        val target = song.toLyricsIdentity()
        val lyrics = prepared(OnlineLyricsFormat.SYNCED)
        val stale = baseline(lyrics)
        persistence.commit(target, lyrics.source, stale) { true } as LyricsCommitResult.Saved

        val exported = LyricsBackup.export(database.lyricsDao().overrides())
        assertEquals("lrclib", exported.single().originKind)
        assertEquals(lyrics.source.revision, exported.single().originRevision)

        database.withTransaction { LyricsBackup.restoreWithinTransaction(database, LyricsBackup.validate(exported)) }
        store.updateLibrary(listOf(song))
        val restored = database.lyricsDao().overrides().single()
        assertArrayEquals(SYNCED.toByteArray(Charsets.UTF_8), restored.sourceBytes)
        assertEquals(OnlineLyricsSavedOrigin("lrclib", recordId = null, OnlineLyricsFormat.SYNCED, unchanged = true), OnlineLyricsOrigin.of(restored))
        assertEquals(SYNCED, (store.find(target) as LyricsLookupResult.Found).lyrics.sourceDocument!!.originalText)
        // Work based on the library before the restore cannot commit.
        val conflict = persistence.commit(target, lyrics.source, stale) { true } as LyricsCommitResult.Failed
        assertEquals(LyricsEditError.RESTORE_CONFLICT, conflict.reason)
    }

    @Test fun rescansKeepTheBindingAndExistingRemovalDeletesIt() = runBlocking {
        val lyrics = prepared(OnlineLyricsFormat.PLAIN)
        persistence.commit(song.toLyricsIdentity(), lyrics.source, baseline(lyrics)) { true } as LyricsCommitResult.Saved
        val rescanned = song(99, "primary").copy(title = "Retagged")
        store.updateLibrary(listOf(rescanned))
        val target = rescanned.toLyricsIdentity()
        assertEquals(PLAIN, (store.find(target) as LyricsLookupResult.Found).lyrics.sourceDocument!!.originalText)
        // Removed like any app-managed lyrics; nothing else refers to it.
        assertNull(store.remove(target, editorBaseline(rescanned)))
        assertNull(store.find(target))
        assertTrue(database.lyricsDao().overrides().isEmpty())
    }

    @Test fun removingARedundantOverrideChecksItsIdentityAndKeepsEditorDrafts() = runBlocking {
        val target = song.toLyricsIdentity()
        val lyrics = prepared(OnlineLyricsFormat.SYNCED)
        val saved = (persistence.commit(target, lyrics.source, baseline(lyrics)) { true } as LyricsCommitResult.Saved).row
        store.checkpoint(target, "Unsaved editor work".toByteArray(), editorBaseline())
        val epoch = store.epoch()

        // A different revision (the override changed since the offer) is never removed.
        assertEquals(LyricsEditError.REVISION_CONFLICT, persistence.removeOverride(target, saved.id, "stale-revision", epoch))
        assertEquals(LyricsEditError.REVISION_CONFLICT, persistence.removeOverride(target, "other-row", saved.revision, epoch))
        assertEquals(LyricsEditError.RESTORE_CONFLICT, persistence.removeOverride(target, saved.id, saved.revision, "before-restore"))
        assertNotNull(store.find(target))

        assertNull(persistence.removeOverride(target, saved.id, saved.revision, epoch))
        assertNull(store.find(target))
        // Unlike the editor's own removal, unsaved editor work survives.
        assertEquals("Unsaved editor work", store.loadDraft(target)!!.sourceBytes.toString(Charsets.UTF_8))
    }

    @Test fun theCurrentFileIsResolvedOnlyForTheSameTrack() = runBlocking {
        val target = song.toLyricsIdentity()
        assertEquals(song.uri, store.resolveCurrent(target)?.uri)
        store.updateLibrary(emptyList())
        assertNull(store.resolveCurrent(target))
        store.updateLibrary(listOf(song, song.copy(title = "Conflicting library row")))
        assertNull(store.resolveCurrent(target))
    }

    private fun song(id: Long, volume: String) = Song(id, "Synthetic", "Original author", "Album", 1, 10_000,
        Uri.parse("content://media/$volume/audio/media/$id"), "", "", null,
        volumeName = volume, relativePath = "Music/", displayName = "synthetic.mp3", fileSizeBytes = 100)

    private companion object {
        const val SYNCED = "[00:01.00]波の音 wave\n[00:03.50]Second line — «quoted»"
        const val PLAIN = "波の音 wave\nSecond line — «quoted»"
    }
}
