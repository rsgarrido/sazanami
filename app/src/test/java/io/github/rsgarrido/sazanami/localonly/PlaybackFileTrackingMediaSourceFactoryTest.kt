package io.github.rsgarrido.sazanami.localonly

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.Allocator
import io.github.rsgarrido.sazanami.data.PlaybackFileUsage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.any
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

/**
 * The holds an ExoPlayer's media periods register in [PlaybackFileUsage]: from creation to
 * release, for every period of an item (a playing one and a preloaded or crossfade-standby one),
 * and never left behind when the wrapped source fails to create or release a period.
 */
@OptIn(UnstableApi::class)
class PlaybackFileTrackingMediaSourceFactoryTest {
    private val usage = PlaybackFileUsage()
    private val allocator = mock(Allocator::class.java)
    private val periodId = MediaSource.MediaPeriodId(Any())

    private val item: MediaItem = run {
        val uri = mock(Uri::class.java)
        `when`(uri.toString()).thenReturn(URI)
        MediaItem.Builder().setMediaId("42").setUri(uri).build()
    }

    /** The names a writer of this file fences: here the same item under another volume name. */
    private val writerKeys = PlaybackFileUsage.keys("content://media/external_primary/audio/media/42")

    private fun delegate(): MediaSource = mock(MediaSource::class.java).also { `when`(it.mediaItem).thenReturn(item) }

    private fun tracked(delegate: MediaSource): MediaSource {
        val factory = mock(MediaSource.Factory::class.java)
        `when`(factory.createMediaSource(any())).thenReturn(delegate)
        return PlaybackFileTrackingMediaSourceFactory(factory, usage).createMediaSource(item)
    }

    @Test fun eachPeriodHoldsTheFileUntilItIsReleased() {
        val delegate = delegate()
        val playing = mock(MediaPeriod::class.java)
        val preloaded = mock(MediaPeriod::class.java)
        `when`(delegate.createPeriod(any(), any(), anyLong())).thenReturn(playing, preloaded)
        val source = tracked(delegate)
        assertFalse("Creating the source alone holds nothing", usage.isHeld(writerKeys))

        assertSame(playing, source.createPeriod(periodId, allocator, 0))
        assertSame(preloaded, source.createPeriod(periodId, allocator, 0))
        assertTrue(usage.isHeld(writerKeys))
        assertNull("No write may fence a held file", usage.tryFence(writerKeys))

        source.releasePeriod(playing)
        assertTrue("The preloaded period still holds it", usage.isHeld(writerKeys))
        source.releasePeriod(preloaded)

        assertFalse(usage.isHeld(writerKeys))
        verify(delegate).releasePeriod(playing)
        verify(delegate).releasePeriod(preloaded)
        assertNotNull(usage.tryFence(writerKeys))
    }

    @Test fun aPeriodTheSourceCannotCreateHoldsNothing() {
        val delegate = delegate()
        `when`(delegate.createPeriod(any(), any(), anyLong())).thenThrow(IllegalStateException("Synthetic failure"))
        val source = tracked(delegate)

        assertThrows(IllegalStateException::class.java) { source.createPeriod(periodId, allocator, 0) }

        assertFalse(usage.isHeld(writerKeys))
        assertNotNull(usage.tryFence(writerKeys))
    }

    @Test fun aReleaseThatFailsStillReleasesTheHold() {
        val delegate = delegate()
        val period = mock(MediaPeriod::class.java)
        `when`(delegate.createPeriod(any(), any(), anyLong())).thenReturn(period)
        doThrow(IllegalStateException("Synthetic failure")).`when`(delegate).releasePeriod(period)
        val source = tracked(delegate)
        source.createPeriod(periodId, allocator, 0)

        assertThrows(IllegalStateException::class.java) { source.releasePeriod(period) }

        assertFalse(usage.isHeld(writerKeys))
    }

    @Test fun releasingAPeriodTwiceReleasesItsHoldOnce() {
        val delegate = delegate()
        val first = mock(MediaPeriod::class.java)
        val second = mock(MediaPeriod::class.java)
        `when`(delegate.createPeriod(any(), any(), anyLong())).thenReturn(first, second)
        val source = tracked(delegate)
        source.createPeriod(periodId, allocator, 0)
        source.createPeriod(periodId, allocator, 0)

        source.releasePeriod(first)
        source.releasePeriod(first)

        assertTrue("The other period's hold is not taken by a repeated release", usage.isHeld(writerKeys))
    }

    private companion object {
        const val URI = "content://media/external/audio/media/42"
    }
}
