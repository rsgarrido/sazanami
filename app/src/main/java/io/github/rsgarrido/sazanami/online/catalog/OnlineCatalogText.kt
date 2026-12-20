package io.github.rsgarrido.sazanami.online.catalog

import java.net.URLEncoder

/** Validation and encoding of values placed into catalog request URLs. */
internal object OnlineCatalogText {
    /** No control characters and no unpaired surrogates (which UTF-8 encoding would replace). */
    fun isWellFormed(value: String): Boolean {
        var i = 0
        while (i < value.length) {
            val c = value[i]
            when {
                Character.isISOControl(c) -> return false
                Character.isHighSurrogate(c) -> {
                    if (i + 1 >= value.length || !Character.isLowSurrogate(value[i + 1])) return false
                    i++
                }
                Character.isLowSurrogate(c) -> return false
            }
            i++
        }
        return true
    }

    fun codePointCount(value: String): Int = value.codePointCount(0, value.length)

    /**
     * UTF-8 percent-encoding of one query value; spaces become %20. URLEncoder escapes everything
     * but A-Z a-z 0-9 . - * _ and writes spaces as '+'; a literal '+' is already %2B at that
     * point, so replacing '+' affects spaces only.
     */
    fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

    fun query(parameters: List<Pair<String, String>>): String =
        parameters.joinToString("&") { (name, value) -> "$name=${encode(value)}" }
}
