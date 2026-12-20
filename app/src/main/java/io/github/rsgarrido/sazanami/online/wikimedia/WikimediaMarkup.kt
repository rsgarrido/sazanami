package io.github.rsgarrido.sazanami.online.wikimedia

/**
 * Reduces the HTML Commons uses in description fields (Artist, Credit, license names) to plain
 * text for display. Markup is removed, never interpreted: links lose their targets, scripts and
 * styles lose their content, and entities are decoded into text that is never parsed again.
 * Control characters and bidirectional overrides, which could disguise text, are removed.
 */
internal object WikimediaMarkup {
    private const val ELLIPSIS = "…"
    private val HIDDEN_BLOCKS = Regex("(?is)<(script|style)\\b[^>]*>.*?</\\1\\s*>")
    private val TAGS = Regex("<[^>]*>")
    private val ENTITY = Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});")
    private val WHITESPACE = Regex("\\s+")
    private val NAMED_ENTITIES = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "ndash" to "–", "mdash" to "—", "copy" to "©"
    )

    /** Plain text of at most [maxLength] code points, or null when nothing readable remains. */
    fun plainText(markup: String?, maxLength: Int): String? {
        if (markup.isNullOrBlank()) return null
        require(maxLength > 1)
        val withoutBlocks = HIDDEN_BLOCKS.replace(markup, " ")
        val withoutTags = TAGS.replace(withoutBlocks, " ")
        val decoded = ENTITY.replace(withoutTags) { match -> decode(match.groupValues[1]) ?: match.value }
        val visible = buildString(decoded.length) {
            var i = 0
            while (i < decoded.length) {
                val codePoint = decoded.codePointAt(i)
                when {
                    Character.isISOControl(codePoint) -> append(' ')
                    isHiddenFormatting(codePoint) -> Unit
                    // Unpaired surrogates cannot be shown.
                    Character.isSurrogate(decoded[i]) && Character.charCount(codePoint) == 1 -> Unit
                    else -> appendCodePoint(codePoint)
                }
                i += Character.charCount(codePoint)
            }
        }
        val collapsed = visible.replace(WHITESPACE, " ").trim()
        if (collapsed.isEmpty()) return null
        if (collapsed.codePointCount(0, collapsed.length) <= maxLength) return collapsed
        val end = collapsed.offsetByCodePoints(0, maxLength - 1)
        return collapsed.substring(0, end).trimEnd() + ELLIPSIS
    }

    private fun decode(entity: String): String? {
        if (!entity.startsWith("#")) return NAMED_ENTITIES[entity]
        val codePoint = if (entity.startsWith("#x") || entity.startsWith("#X")) {
            entity.substring(2).toIntOrNull(16)
        } else {
            entity.substring(1).toIntOrNull()
        } ?: return null
        if (!Character.isValidCodePoint(codePoint) || codePoint in Character.MIN_SURROGATE.code..Character.MAX_SURROGATE.code) {
            return null
        }
        return String(Character.toChars(codePoint))
    }

    /** Bidirectional embeddings, overrides and isolates, and the zero-width no-break space. */
    private fun isHiddenFormatting(codePoint: Int): Boolean =
        codePoint in 0x202A..0x202E || codePoint in 0x2066..0x2069 || codePoint == 0xFEFF
}
