package io.github.rsgarrido.sazanami.online.wikimedia

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WikimediaMarkupTest {
    private fun plain(markup: String?, maxLength: Int = 100) = WikimediaMarkup.plainText(markup, maxLength)

    @Test fun markupIsRemovedNotInterpreted() {
        assertEquals("Jane Doe", plain("<a href=\"https://example.org/\" onclick=\"x()\">Jane <b>Doe</b></a>"))
        assertEquals("Visible", plain("<script type=\"text/javascript\">steal()</script>Visible<STYLE>a{}</STYLE>"))
        assertEquals("a b", plain("a<br/>b"))
        assertEquals("Unclosed <tag", plain("Unclosed <tag"))
    }

    @Test fun entitiesBecomeTextThatIsNeverParsedAgain() {
        assertEquals("Fish & Chips", plain("Fish &amp; Chips"))
        assertEquals("<b>not bold</b>", plain("&lt;b&gt;not bold&lt;/b&gt;"))
        assertEquals("&lt;", plain("&amp;lt;"))
        assertEquals("© 2024 — “A”", plain("&copy; 2024 &mdash; &#x201C;A&#8221;"))
        assertEquals("Unknown &entity; stays", plain("Unknown &entity; stays"))
        assertEquals("&#xD800; is not a character", plain("&#xD800; is not a character"))
        assertEquals("&#99999999; too", plain("&#99999999; too"))
    }

    @Test fun hiddenAndControlCharactersAreRemoved() {
        assertEquals("abc", plain("a\u202Eb\u2066c\u2069"))
        assertEquals("a b", plain("a\u0000b"))
        assertEquals("a b", plain("a&#7;b"))
        assertEquals("line one line two", plain("line one\n\tline two"))
        assertEquals("ab", plain("a\uFEFFb"))
        assertEquals("ab", plain("a\uD800b"))
    }

    @Test fun lengthIsBoundedByCodePoints() {
        assertEquals("abcd…", plain("abcdefgh", maxLength = 5))
        assertEquals("abcde", plain("abcde", maxLength = 5))
        assertEquals("🎵🎵🎵🎵…", plain("🎵".repeat(10), maxLength = 5))
    }

    @Test fun nothingReadableIsNull() {
        assertNull(plain(null))
        assertNull(plain(""))
        assertNull(plain("   "))
        assertNull(plain("<span> </span><script>x</script>"))
        assertNull(plain("\u202E\u202C"))
    }
}
