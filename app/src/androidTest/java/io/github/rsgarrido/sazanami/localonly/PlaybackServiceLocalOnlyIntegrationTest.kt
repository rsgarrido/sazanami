package io.github.rsgarrido.sazanami.localonly

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.player.IntegratedDirectPlaybackBridge
import io.github.rsgarrido.sazanami.player.PlaybackService
import io.github.rsgarrido.sazanami.player.toPlayableMediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.random.Random

/**
 * Real [MediaController]s against the production [PlaybackService] and its media session callbacks.
 *
 * - The *requester* issues commands. Media3 serialises one controller's commands, so a trailing
 *   legitimate local add acts as a barrier: once it is visible, every earlier request has been
 *   fully handled by the service.
 * - The *observer* never issues commands, so it shows only real session state, never the
 *   requester's optimistic (masked) timeline.
 *
 * A rejected request must leave the queue exactly as it was. Without the guards these remote items
 * would be accepted into the queue (network failure would only surface later, at load time), so an
 * unchanged queue shows the guards rejected them, not missing connectivity. Remote hosts use the
 * reserved .invalid TLD.
 *
 * This runs against the device's live session: the only accepted change is one temporary local
 * item, appended after the current item and removed again before the test ends.
 */
@RunWith(AndroidJUnit4::class)
class PlaybackServiceLocalOnlyIntegrationTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var requester: MediaController
    private lateinit var observer: MediaController
    private lateinit var localAudio: File

    @Before fun connect(): Unit = runBlocking {
        localAudio = writeSilentWav(File(context.cacheDir, "local_only_${System.nanoTime()}.wav"))
        withContext(Dispatchers.Main) {
            val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
            requester = connectController(token)
            observer = connectController(token)
        }
        // USB Direct rejects external queue replacement on its own; keep rejection attributable.
        assumeFalse("USB Direct playback is selected", IntegratedDirectPlaybackBridge.directSelected)
    }

    @After fun release(): Unit = runBlocking {
        withContext(Dispatchers.Main) {
            if (::requester.isInitialized) requester.release()
            if (::observer.isInitialized) observer.release()
        }
        // File.delete() returns Boolean; the cleanup result is intentionally not the method's.
        if (::localAudio.isInitialized) localAudio.delete()
    }

    @Test fun remoteAddRequestsAreRejectedAndTheQueueIsUnchanged() = sessionTest { baseline ->
        requester.addMediaItems(
            listOf(remoteItem("https"), remoteItem("http"), remoteItem("HTTPS"), remoteItem("rtsp"))
        )
        requester.addMediaItem(remoteItem("https"))
        assertOnlyBarrierWasAccepted(baseline)
    }

    @Test fun remoteSetRequestsAreRejectedAndTheQueueIsUnchanged() = sessionTest { baseline ->
        requester.setMediaItems(listOf(remoteItem("https")), 0, 0L)
        requester.setMediaItem(remoteItem("http"))
        assertOnlyBarrierWasAccepted(baseline)
    }

    @Test fun mixedRequestsDoNotPartiallyModifyTheQueue() = sessionTest { baseline ->
        val partialLocal = localItem()
        requester.addMediaItems(listOf(partialLocal, remoteItem("https"), localItem()))
        requester.setMediaItems(listOf(localItem(), remoteItem("https")), 0, 0L)
        requester.replaceMediaItems(0, 0, listOf(partialLocal, remoteItem("https")))
        assertOnlyBarrierWasAccepted(baseline)
        assertFalse(observer.mediaIds().contains(partialLocal.mediaId))
    }

    @Test fun legitimateLocalRequestsAreAccepted() = sessionTest { baseline ->
        // The barrier itself is the legitimate request: the same shape as Sazanami's own queue items.
        assertOnlyBarrierWasAccepted(baseline)
    }

    private data class Baseline(
        val mediaIds: List<String>,
        val currentMediaId: String?,
        val isPlaying: Boolean,
        val positionMs: Long
    )

    private lateinit var barrier: MediaItem

    private fun sessionTest(block: suspend (Baseline) -> Unit): Unit = runBlocking {
        withContext(Dispatchers.Main) {
            barrier = localItem()
            awaitSettledQueue()
            val baseline = Baseline(
                mediaIds = observer.mediaIds(),
                currentMediaId = observer.currentMediaItem?.mediaId,
                isPlaying = observer.isPlaying,
                positionMs = observer.currentPosition
            )
            try {
                block(baseline)
            } finally {
                removeBarrier()
            }
        }
    }

    private suspend fun assertOnlyBarrierWasAccepted(baseline: Baseline) {
        requester.addMediaItem(barrier)
        awaitCondition("the barrier reaches the session") { observer.mediaIds().contains(barrier.mediaId) }

        val ids = observer.mediaIds()
        assertEquals("Only the barrier may be added", baseline.mediaIds, ids - barrier.mediaId)
        assertEquals(1, ids.count { it == barrier.mediaId })
        assertTrue("No remote item may reach the queue", ids.none { it.startsWith(REMOTE_ID_PREFIX) })
        if (baseline.currentMediaId != null) {
            assertEquals(baseline.currentMediaId, observer.currentMediaItem?.mediaId)
        }
        if (!baseline.isPlaying && !observer.isPlaying) {
            assertTrue(
                "Playback position changed: ${baseline.positionMs} -> ${observer.currentPosition}",
                abs(observer.currentPosition - baseline.positionMs) <= POSITION_TOLERANCE_MS
            )
        }
        // The requester's own masked timeline must settle back onto the session's real state.
        awaitCondition("the requester's masking settles") { requester.mediaIds() == observer.mediaIds() }
    }

    private suspend fun removeBarrier() {
        if (!::barrier.isInitialized) return
        awaitCondition("the requester's masking settles") { requester.mediaIds() == observer.mediaIds() }
        val index = requester.mediaIds().indexOf(barrier.mediaId)
        if (index < 0) return
        requester.removeMediaItem(index)
        awaitCondition("the barrier is removed") { !observer.mediaIds().contains(barrier.mediaId) }
    }

    /**
     * A freshly started service restores its saved queue asynchronously after controllers can
     * connect, so wait until the session's queue has stopped changing before taking the baseline.
     */
    private suspend fun awaitSettledQueue() {
        var previous = observer.mediaIds() to observer.currentMediaItem?.mediaId
        withTimeout(20_000) {
            while (true) {
                delay(SETTLE_INTERVAL_MS)
                val next = observer.mediaIds() to observer.currentMediaItem?.mediaId
                if (next == previous) return@withTimeout
                previous = next
            }
        }
    }

    private suspend fun connectController(token: SessionToken): MediaController {
        val future = MediaController.Builder(context, token).buildAsync()
        return try {
            withContext(Dispatchers.IO) { future.get(10, TimeUnit.SECONDS) }
        } catch (error: Throwable) {
            MediaController.releaseFuture(future)
            throw error
        }
    }

    private suspend fun awaitCondition(description: String, condition: () -> Boolean) {
        try {
            withTimeout(10_000) { while (!condition()) delay(20) }
        } catch (timeout: Exception) {
            throw AssertionError("Timed out waiting for $description", timeout)
        }
    }

    private fun MediaController.mediaIds(): List<String> =
        (0 until mediaItemCount).map { getMediaItemAt(it).mediaId }

    private fun localItem(): MediaItem {
        val id = LOCAL_ID_BASE + Random.nextLong(1_000_000_000L)
        return Song(
            id = id,
            title = "Local-only integration $id",
            artist = "Sazanami test",
            album = "Sazanami test",
            trackNumber = 1,
            duration = 1_000L,
            uri = Uri.fromFile(localAudio),
            filePath = localAudio.absolutePath,
            folderPath = localAudio.parent.orEmpty(),
            albumArtUri = null
        ).toPlayableMediaItem()
    }

    private fun remoteItem(scheme: String): MediaItem {
        val id = "$REMOTE_ID_PREFIX${Random.nextLong(1_000_000_000L)}"
        return MediaItem.Builder()
            .setMediaId(id)
            .setUri("$scheme://example.invalid/$id.mp3")
            .build()
    }

    /** One second of 8 kHz mono 16-bit silence: a real, locally playable file. */
    private fun writeSilentWav(file: File): File {
        val sampleRate = 8_000
        val dataSize = sampleRate * 2
        DataOutputStream(file.outputStream().buffered()).use { out ->
            fun intLe(value: Int) = out.writeInt(Integer.reverseBytes(value))
            fun shortLe(value: Int) = out.writeShort(java.lang.Short.reverseBytes(value.toShort()).toInt())
            out.writeBytes("RIFF"); intLe(36 + dataSize); out.writeBytes("WAVE")
            out.writeBytes("fmt "); intLe(16); shortLe(1); shortLe(1)
            intLe(sampleRate); intLe(sampleRate * 2); shortLe(2); shortLe(16)
            out.writeBytes("data"); intLe(dataSize)
            out.write(ByteArray(dataSize))
        }
        return file
    }

    private companion object {
        const val REMOTE_ID_PREFIX = "local-only-remote-"
        const val LOCAL_ID_BASE = 8_100_000_000_000L
        const val POSITION_TOLERANCE_MS = 1_000L
        const val SETTLE_INTERVAL_MS = 1_000L
    }
}
