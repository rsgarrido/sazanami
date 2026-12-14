package io.github.rsgarrido.sazanami

import android.database.sqlite.SQLiteException
import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rsgarrido.sazanami.data.PlaylistAdditionResult
import io.github.rsgarrido.sazanami.data.PlaylistOrderChange
import io.github.rsgarrido.sazanami.data.PlaylistOrderResult
import io.github.rsgarrido.sazanami.data.PlaylistsRepository
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.SongReferenceIndex
import io.github.rsgarrido.sazanami.data.SongReferenceReconciliationPlanner
import io.github.rsgarrido.sazanami.data.local.AppDatabase
import io.github.rsgarrido.sazanami.data.local.PlaylistEntity
import io.github.rsgarrido.sazanami.data.membershipKey
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaylistAdditionRepositoryTest {
    private lateinit var database: AppDatabase
    private val dao get() = database.playlistDao()
    private val repository get() = PlaylistsRepository(dao)

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun appendsInInputOrderWithoutReplacingExistingOccurrencesAndOnlyTouchesChangedPlaylists() = runBlocking {
        val a = song(1)
        val b = song(2)
        val c = song(3)
        val first = playlist("First")
        val second = playlist("Second")
        val unchanged = playlist("Already complete")
        repository.addSongsToPlaylist(first, listOf(a))
        val original = dao.getPlaylistSongs(first).single()
        dao.insertPlaylistSong(original.copy(playlistSongId = 0L, position = 7))
        val existing = dao.getPlaylistSongs(first)
        repository.addSongsToPlaylist(second, listOf(b, c))
        repository.addSongsToPlaylist(unchanged, listOf(a, b, c))
        listOf(first, second, unchanged).forEach { dao.updatePlaylistTimestamp(it, 1L) }

        val input = listOf(c, b, a, b.copy(title = "Same media identity"))
        val result = committed(repository.addSongsToPlaylists(listOf(first, second, first, unchanged), input, listOf(a, b, c)))
        assertEquals(listOf(first, second, unchanged), result.destinations.map { it.playlistId })
        assertEquals(listOf(2, 1, 0), result.destinations.map { it.insertedCount })
        assertEquals(listOf(1, 2, 3), result.destinations.map { it.alreadyPresentCount })
        assertEquals(setOf(first, second), result.changedPlaylistIds)
        val rows = dao.getPlaylistSongs(first)
        assertEquals(existing, rows.take(2))
        assertEquals(listOf(0, 7, 8, 9), rows.map { it.position })
        assertEquals(listOf(a.title, a.title, c.title, b.title), rows.map { it.title })
        assertTrue(requireNotNull(dao.getPlaylistById(first)).updatedAt > 1L)
        assertTrue(requireNotNull(dao.getPlaylistById(second)).updatedAt > 1L)
        assertEquals(1L, dao.getPlaylistById(unchanged)?.updatedAt)

        val timestamp = dao.getPlaylistById(first)?.updatedAt
        val noOp = committed(repository.addSongsToPlaylists(listOf(first), input, listOf(a, b, c)))
        assertEquals(0, noOp.destinations.single().insertedCount)
        assertEquals(3, noOp.destinations.single().alreadyPresentCount)
        assertTrue(noOp.changedPlaylistIds.isEmpty())
        assertEquals(timestamp, dao.getPlaylistById(first)?.updatedAt)
        assertEquals(rows, dao.getPlaylistSongs(first))
    }

    @Test
    fun legacyAndMovedReferencesMatchUniquelyAndAmbiguousReferencesRemainUnresolved() = runBlocking {
        val original = song(1, title = "Shared title")
        val moved = song(2, original.title)
        val alternate = song(3, original.title)
        assertTrue(moved.membershipKey() != alternate.membershipKey())
        val portable = playlist("Portable")
        val legacy = playlist("Legacy")
        val ambiguous = playlist("Ambiguous")
        for (id in listOf(portable, legacy, ambiguous)) {
            repository.addSongsToPlaylist(id, listOf(original))
            if (id != portable) {
                val row = dao.getPlaylistSongs(id).single()
                dao.updatePlaylistSong(row.copy(
                    mediaStoreId = null, volumeName = "", contentUri = "", displayName = "",
                    relativePath = "", portableKey = "", portableKeyVersion = 0
                ))
            }
        }
        val match = committed(repository.addSongsToPlaylists(listOf(portable, legacy), listOf(moved), listOf(moved)))
        assertEquals(listOf(0, 0), match.destinations.map { it.insertedCount })

        val existing = dao.getPlaylistSongs(ambiguous).single()
        val fullLibrary = listOf(moved, alternate)
        val before = repository.getPlaylists(fullLibrary).single { it.playlistId == ambiguous }
        assertTrue(before.songMembershipKeys.isEmpty())
        val result = committed(repository.addSongsToPlaylists(listOf(ambiguous), listOf(moved), fullLibrary))
        assertEquals(1, result.destinations.single().insertedCount)
        val rows = dao.getPlaylistSongs(ambiguous)
        assertEquals(existing, rows.first())
        assertEquals(moved.id, rows.last().mediaStoreId)
    }

    @Test
    fun missingAndSmartDestinationsRejectTheFullBatchBeforeAnyInsert() = runBlocking {
        val manual = playlist("Manual")
        val deleted = playlist("Deleted")
        val smart = playlist("Smart", type = "SMART")
        dao.deletePlaylist(deleted)
        val result = repository.addSongsToPlaylists(listOf(manual, deleted, smart, smart), listOf(song(1)))
        assertEquals(PlaylistAdditionResult.Unavailable(setOf(deleted, smart)), result)
        assertTrue(dao.getPlaylistSongs(manual).isEmpty())
        assertTrue(dao.getPlaylistSongs(smart).isEmpty())
        assertEquals(1L, dao.getPlaylistById(manual)?.updatedAt)
    }

    @Test
    fun databaseFailureDuringTheSecondDestinationRollsBackBothDestinations() = runBlocking {
        val first = playlist("First")
        val second = playlist("Second")
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER reject_test_insert BEFORE INSERT ON playlist_songs
            WHEN NEW.playlistId = $second
            BEGIN SELECT RAISE(ABORT, 'test insert rejected'); END
            """.trimIndent()
        )
        val failure = runCatching {
            repository.addSongsToPlaylists(listOf(first, second), listOf(song(1), song(2)))
        }.exceptionOrNull()
        assertTrue("Expected SQLite insert failure, got $failure", failure is SQLiteException)
        assertTrue(dao.getPlaylistSongs(first).isEmpty())
        assertTrue(dao.getPlaylistSongs(second).isEmpty())
        assertEquals(1L, dao.getPlaylistById(first)?.updatedAt)
        assertEquals(1L, dao.getPlaylistById(second)?.updatedAt)
    }

    @Test
    fun separateRepositoryInstancesSerializeDuplicateAddsAndRejectAStaleReorder() = runBlocking {
        val id = playlist("Concurrent")
        val inputs = listOf(song(1), song(2))
        val firstWriter = repository
        val secondWriter = repository
        val first = async { committed(firstWriter.addSongsToPlaylists(listOf(id), inputs)) }
        val second = async { committed(secondWriter.addSongsToPlaylists(listOf(id), inputs)) }
        assertEquals(listOf(0, 2), listOf(first.await(), second.await()).map { it.destinations.single().insertedCount }.sorted())
        val originalIds = dao.getPlaylistSongs(id).map { it.playlistSongId }
        val reorderedIds = originalIds.reversed()
        assertEquals(PlaylistOrderResult.Changed, firstWriter.reorderPlaylistSongs(id, PlaylistOrderChange(originalIds, reorderedIds)))
        val append = committed(secondWriter.addSongsToPlaylists(listOf(id), listOf(song(3))))
        assertEquals(1, append.destinations.single().insertedCount)
        assertEquals(PlaylistOrderResult.Conflict, firstWriter.reorderPlaylistSongs(id, PlaylistOrderChange(reorderedIds, originalIds)))
        val rows = dao.getPlaylistSongs(id)
        assertEquals(reorderedIds, rows.take(2).map { it.playlistSongId })
        assertEquals(listOf(0, 1, 2), rows.map { it.position })

        val deletion = async { dao.deletePlaylist(id) }
        val addDuringDeletion = async { secondWriter.addSongsToPlaylists(listOf(id), listOf(song(4))) }
        deletion.await()
        val outcome = addDuringDeletion.await()
        assertTrue(outcome is PlaylistAdditionResult.Committed || outcome == PlaylistAdditionResult.Unavailable(setOf(id)))
        assertTrue(dao.getPlaylistSongs(id).isEmpty())
    }

    @Test
    fun reorderingPreservesRepeatedOccurrencesAndOlderBackfillCannotRestoreTheirPositions() = runBlocking {
        val playlistId = playlist("Repeated songs")
        val originalSong = song(1)
        val otherSong = song(2)
        repository.addSongsToPlaylist(playlistId, listOf(originalSong, otherSong))
        val first = dao.getPlaylistSongs(playlistId).first()
        val repeatedId = dao.insertPlaylistSong(
            first.copy(playlistSongId = 0L, position = 2, contentUri = "", mediaStoreId = null)
        )
        val before = dao.getPlaylistSongs(playlistId)
        val beforeIds = before.map { it.playlistSongId }
        val plan = SongReferenceReconciliationPlanner.planPlaylists(
            SongReferenceIndex.build(listOf(originalSong, otherSong)), before
        )
        assertEquals(listOf(repeatedId), plan.rows.map { it.playlistSongId })

        val reversed = beforeIds.reversed()
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER reject_unchanged_position BEFORE UPDATE OF position ON playlist_songs
            WHEN OLD.playlistSongId = ${beforeIds[1]}
            BEGIN SELECT RAISE(ABORT, 'unchanged position was rewritten'); END
            """.trimIndent()
        )
        assertEquals(PlaylistOrderResult.Changed, repository.reorderPlaylistSongs(playlistId, PlaylistOrderChange(beforeIds, reversed)))
        repository.applyReferenceBackfill(plan)
        val reordered = dao.getPlaylistSongs(playlistId)
        assertEquals(reversed, reordered.map { it.playlistSongId })
        assertEquals(listOf(0, 1, 2), reordered.map { it.position })
        assertEquals(before.map { it.songKey }.reversed(), reordered.map { it.songKey })
        assertEquals(originalSong.id, reordered.first().mediaStoreId)

        dao.updatePlaylistTimestamp(playlistId, 1L)
        val noChange = repository.reorderPlaylistSongs(playlistId, PlaylistOrderChange(reversed, reversed))
        assertEquals(PlaylistOrderResult.Unchanged, noChange)
        assertEquals(1L, dao.getPlaylistById(playlistId)?.updatedAt)
        assertEquals(PlaylistOrderResult.Conflict, repository.reorderPlaylistSongs(playlistId, PlaylistOrderChange(beforeIds, beforeIds)))
        assertEquals(reordered, dao.getPlaylistSongs(playlistId))
    }

    @Test
    fun failureWhileUpdatingALaterPositionRollsBackTheFirstPositionAndTimestamp() = runBlocking {
        val playlistId = playlist("Failed reorder")
        repository.addSongsToPlaylist(playlistId, listOf(song(1), song(2), song(3)))
        dao.updatePlaylistTimestamp(playlistId, 1L)
        val before = dao.getPlaylistSongs(playlistId)
        val ids = before.map { it.playlistSongId }
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER reject_later_position BEFORE UPDATE OF position ON playlist_songs
            WHEN OLD.playlistSongId = ${ids.first()}
            BEGIN SELECT RAISE(ABORT, 'test position rejected'); END
            """.trimIndent()
        )

        val failure = runCatching {
            repository.reorderPlaylistSongs(playlistId, PlaylistOrderChange(ids, ids.reversed()))
        }.exceptionOrNull()
        assertTrue("Expected SQLite update failure, got $failure", failure is SQLiteException)
        assertEquals(before, dao.getPlaylistSongs(playlistId))
        assertEquals(1L, dao.getPlaylistById(playlistId)?.updatedAt)
    }

    @Test
    fun representativeBatchesAndPagedMembershipReadsKeepCountsAndOrder() = runBlocking {
        val writers = repository
        for ((songCount, destinationCount) in listOf(1 to 1, 1 to 12, 25 to 10, 100 to 20, 270 to 1)) {
            val songs = (1..songCount).map { song(it.toLong()) }
            val ids = (1..destinationCount).map { playlist("Batch $songCount x $destinationCount / $it") }
            val first = committed(writers.addSongsToPlaylists(ids, songs, songs))
            assertEquals(destinationCount, first.changedPlaylistIds.size)
            assertTrue(first.destinations.all { it.insertedCount == songCount })
            assertEquals(songs.map { it.title }, dao.getPlaylistSongs(ids.last()).map { it.title })
            val retry = committed(writers.addSongsToPlaylists(ids, songs, songs))
            assertTrue(retry.changedPlaylistIds.isEmpty())
            assertTrue(retry.destinations.all { it.alreadyPresentCount == songCount })
        }
    }

    private suspend fun playlist(name: String, type: String = "MANUAL") =
        dao.insertPlaylist(PlaylistEntity(name = name, type = type, createdAt = 1L, updatedAt = 1L))

    private fun committed(result: PlaylistAdditionResult): PlaylistAdditionResult.Committed {
        assertNotNull(result as? PlaylistAdditionResult.Committed)
        return result as PlaylistAdditionResult.Committed
    }

    private fun song(id: Long, title: String = "Track $id") = Song(
        id, title, "Artist", "Album", 1, 120_000L, Uri.parse("content://media/external/audio/media/$id"),
        "/music/$id.flac", "/music", null, volumeName = "external",
        displayName = "$id.flac", relativePath = "Music/"
    )
}
