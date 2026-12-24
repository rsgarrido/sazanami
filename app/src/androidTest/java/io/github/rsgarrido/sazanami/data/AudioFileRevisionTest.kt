package io.github.rsgarrido.sazanami.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The change time comes from the platform, so only a device tells whether it does what it is used for. */
@RunWith(AndroidJUnit4::class)
class AudioFileRevisionTest {
    @Test fun aChangeThatKeepsSizeAndModificationTimeIsNoticed() {
        val directory = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File(directory, "audio_file_revision_test.bin").apply { writeBytes(ByteArray(64)) }
        try {
            val reviewed = requireNotNull(AudioFileRevision.of(file))
            assertNotNull(reviewed.changedNanos)
            assertTrue(reviewed.matches(file))

            // Longer than the coarsest resolution, a second on the oldest supported version.
            Thread.sleep(1_100L)
            file.writeBytes(ByteArray(64) { 1 })
            assertTrue(file.setLastModified(reviewed.modifiedMillis))
            assertEquals(reviewed.sizeBytes, file.length())
            assertEquals(reviewed.modifiedMillis, file.lastModified())
            assertFalse(reviewed.matches(file))
        } finally {
            file.delete()
        }
    }
}
