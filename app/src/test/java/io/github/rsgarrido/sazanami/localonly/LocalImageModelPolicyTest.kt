package io.github.rsgarrido.sazanami.localonly

import coil.request.NullRequestData
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer

/**
 * JVM coverage of the non-Android image model representations. String and android.net.Uri
 * models, and real ImageLoader execution, are covered by LocalOnlyImageLoaderTest.
 */
class LocalImageModelPolicyTest {

    @Test
    fun okHttpUrlsAreAlwaysRejected() {
        listOf("https://example.invalid/cover.jpg", "http://example.invalid/cover.jpg").forEach {
            val rejection = LocalImageModelPolicy.rejectionFor(it.toHttpUrl())
            assertNotNull(it, rejection)
        }
    }

    @Test
    fun javaNetUrlsAndUrisAreClassifiedByScheme() {
        assertEquals("https", LocalImageModelPolicy.rejectionFor(URL("https://example.invalid/a.png"))?.scheme)
        assertEquals("http", LocalImageModelPolicy.rejectionFor(URL("http://example.invalid/a.png"))?.scheme)
        assertEquals("ftp", LocalImageModelPolicy.rejectionFor(URL("ftp://example.invalid/a.png"))?.scheme)
        assertEquals("HTTPS", LocalImageModelPolicy.rejectionFor(URI("HTTPS://example.invalid/a.png"))?.scheme)
        assertNull(LocalImageModelPolicy.rejectionFor(URI("content://media/external/audio/albumart/1")))
        assertNull(LocalImageModelPolicy.rejectionFor(URL("file:/data/local/tmp/a.png")))
    }

    @Test
    fun localAndInMemoryModelsAreAccepted() {
        listOf<Any?>(
            null,
            NullRequestData,
            File("/data/user/0/app/files/artist_pictures/a.webp"),
            1234,
            byteArrayOf(1, 2, 3),
            ByteBuffer.allocate(4)
        ).forEach { model -> assertNull(model.toString(), LocalImageModelPolicy.rejectionFor(model)) }
    }

    @Test
    fun unknownModelTypesFailClosed() {
        assertNotNull(LocalImageModelPolicy.rejectionFor(object {}))
        assertNotNull(LocalImageModelPolicy.rejectionFor(StringBuilder("https://example.invalid")))
    }

    @Test
    fun coilHttpBackstopNeverCreatesACall() {
        val request = Request.Builder().url("https://example.invalid/cover.jpg").build()
        try {
            RejectingCallFactory.newCall(request)
            fail("The backstop call factory must not create calls")
        } catch (expected: RemoteResourceRejectedException) {
            assertEquals("https", expected.scheme)
        }
    }
}
