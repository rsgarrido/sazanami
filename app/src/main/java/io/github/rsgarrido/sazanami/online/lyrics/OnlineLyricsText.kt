package io.github.rsgarrido.sazanami.online.lyrics

import java.text.Normalizer
import java.util.Locale

/**
 * A recording distinction named in a title's bracketed or dash-separated descriptor, such as
 * "(Live)" or "- 2011 Remaster". Words in the title itself ("Live Forever") never count.
 */
enum class OnlineLyricsRecordingVersion {
    LIVE,
    ACOUSTIC,
    INSTRUMENTAL,
    REMIX,
    /** Radio, single or other shortened edits. */
    EDIT,
    EXTENDED,
    DEMO,
    /** The same recording, remastered. A weaker distinction than the others. */
    REMASTER,
    /** Alternate takes, re-recordings and other named versions. */
    ALTERNATE
}

/**
 * Comparison-only text forms for online lyrics matching. Nothing here is displayed, persisted or
 * sent to a provider, and nothing is transliterated: text in different scripts stays different.
 *
 * Kept separate from listening-history reconciliation on purpose; the two may evolve apart.
 */
internal object OnlineLyricsText {
    private val singleQuotes = Regex("[\\u2018\\u2019\\u201a\\u201b\\u2032\\u2035\\uff07\\u02bc`\\u00b4]")
    private val doubleQuotes = Regex("[\\u201c\\u201d\\u201e\\u201f\\u2033\\u2036\\uff02]")
    private val dashes = Regex("[\\u2010-\\u2015\\u2212\\ufe58\\ufe63\\uff0d]")
    // Invisible formatting only; joiners (U+200C, U+200D) can be meaningful in some scripts.
    private val invisible = Regex("[\\u200b\\u2060\\ufeff\\u00ad]")
    private val spaces = Regex("[\\p{Z}\\s]+")
    private val quotes = Regex("['\"\\p{Pi}\\p{Pf}]")
    private val initialisms = Regex("(?<=\\p{L})\\.(?=\\p{L})")
    private val separators = Regex("[\\p{Pd}\\p{Pc}\\p{Ps}\\p{Pe}.,!?\\u00a1\\u00bf:;/\\\\~\\u3001\\u3002]")

    private val unknownPeople = setOf("unknown", "unknown artist", "<unknown>", "<unknown artist>", "[unknown]")
    private val unknownAlbums = setOf("unknown", "unknown album", "<unknown>", "<unknown album>", "[unknown]")
    private val unknownTitles = setOf("<unknown>", "[unknown]")

    /**
     * Case, Unicode composition, whitespace and typographic variants only (curly quotes, dash
     * variants, ellipsis). Everything a reader would see as different stays different.
     */
    fun canonical(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFC)
        .replace(invisible, "")
        .replace(singleQuotes, "'")
        .replace(doubleQuotes, "\"")
        .replace(dashes, "-")
        .replace("\u2026", "...")
        .lowercase(Locale.ROOT)
        .replace(spaces, " ")
        .trim()

    /**
     * A weaker form that also folds compatibility characters (full-width Latin), diacritics on
     * Latin letters, quotes, and separating punctuation. Null when nothing remains, so titles
     * made only of punctuation are never treated as equal to each other.
     */
    fun loose(value: String): String? = foldLatinDiacritics(
        Normalizer.normalize(canonical(value), Normalizer.Form.NFKC).lowercase(Locale.ROOT)
    )
        .replace(quotes, "")
        .replace(initialisms, "")
        .replace(separators, " ")
        .replace(spaces, " ")
        .trim()
        .ifEmpty { null }

    fun collapse(value: String): String = value.replace(spaces, " ").trim()

    /**
     * Drops combining diacritical marks (U+0300..U+036F) only where they follow a Latin letter.
     * Marks in other scripts, such as kana voicing marks or Indic vowel signs, change the word.
     */
    private fun foldLatinDiacritics(value: String): String {
        val decomposed = Normalizer.normalize(value, Normalizer.Form.NFD)
        val folded = StringBuilder(decomposed.length)
        var latinBase = false
        var i = 0
        while (i < decomposed.length) {
            val codePoint = decomposed.codePointAt(i)
            val mark = Character.getType(codePoint) == Character.NON_SPACING_MARK.toInt()
            if (!(mark && latinBase && codePoint in 0x0300..0x036F)) folded.appendCodePoint(codePoint)
            if (!mark) latinBase = Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.LATIN
            i += Character.charCount(codePoint)
        }
        return Normalizer.normalize(folded, Normalizer.Form.NFC)
    }

    fun meaningfulTitle(value: String?): String? = meaningful(value, unknownTitles)
    fun meaningfulArtist(value: String?): String? = meaningful(value, unknownPeople)
    fun meaningfulAlbum(value: String?): String? = meaningful(value, unknownAlbums)

    private fun meaningful(value: String?, placeholders: Set<String>): String? =
        value?.takeIf { canonical(it).let { text -> text.isNotEmpty() && text !in placeholders } }

    // --- Bracketed and dash-separated descriptors ---

    class Segment(val start: Int, val endExclusive: Int, val inner: String)

    private val brackets = mapOf('(' to ')', '[' to ']', '\uff08' to '\uff09', '\uff3b' to '\uff3d', '\u3010' to '\u3011')

    /** Top-level bracketed segments. An unbalanced bracket leaves the rest as ordinary text. */
    fun segments(text: String): List<Segment> {
        val result = mutableListOf<Segment>()
        var i = 0
        while (i < text.length) {
            val open = text[i]
            val close = brackets[open]
            if (close == null) {
                i++
                continue
            }
            var depth = 0
            var end = -1
            var j = i
            while (j < text.length) {
                if (text[j] == open) depth++ else if (text[j] == close && --depth == 0) {
                    end = j
                    break
                }
                j++
            }
            if (end < 0) break
            result += Segment(i, end + 1, text.substring(i + 1, end).trim())
            i = end + 1
        }
        return result
    }

    fun withoutSegments(text: String): String {
        val kept = StringBuilder()
        var cursor = 0
        segments(text).forEach { segment ->
            kept.append(text, cursor, segment.start).append(' ')
            cursor = segment.endExclusive
        }
        kept.append(text, cursor, text.length)
        return collapse(kept.toString())
    }

    sealed class Descriptor {
        class Featuring(val names: List<String>) : Descriptor()

        /** An empty set is a neutral descriptor such as "Album Version". [text] is the whole descriptor. */
        class Version(val versions: Set<OnlineLyricsRecordingVersion>, val text: String) : Descriptor()

        /** Ordinary title text, such as "(Part 1)" or "(I Can't Get No)". */
        data object Other : Descriptor()
    }

    private fun words(vararg alternatives: String) =
        Regex("(?<![\\p{L}\\p{N}])(?:${alternatives.joinToString("|")})(?![\\p{L}\\p{N}])")

    private val featuring = Regex("^(?:feat\\.?|ft\\.?|featuring)\\s+(.+)$")
    private val neutral = Regex(
        "^(?:original|original version|original mix|album version|lp version|explicit|explicit version|" +
            "clean|clean version|bonus track)$"
    )
    private val live = words("live", "en vivo", "ao vivo", "en directo", "in concert")
    private val acoustic = words("acoustic", "unplugged", "stripped", "ac[u\u00fa]stic[oa]")
    private val instrumental = words("instrumental", "karaoke", "off[ -]?vocal", "backing track", "inst")
    private val demo = words("demo")
    private val remaster = words("remaster", "remastered", "remastering", "re-master", "re-mastered", "remasterizad[oa]")
    private val extended = words("extended", "12\"", "12 ?inch", "12-inch")
    private val edit = words("edit", "edited", "radio version", "radio mix", "single version")
    private val remix = words("remix", "remixed", "rmx", "rework", "reworked")
    private val mix = words("mix")
    private val alternate = words(
        "alternate", "alternative", "alt\\.?", "take \\d+", "outtake", "rehearsal",
        "re-recorded", "re-recording", "rerecorded", "version", "versi\u00f3n", "vers[a\u00e3]o"
    )

    /**
     * Classifies canonical descriptor text. "(with X)" is left as ordinary text: it is as often
     * part of a title ("(With You)") as a collaboration credit.
     */
    fun classify(inner: String): Descriptor {
        if (inner.isEmpty()) return Descriptor.Other
        featuring.matchEntire(inner)?.let { match ->
            return Descriptor.Featuring(splitCredits(match.groupValues[1]))
        }
        if (neutral.matches(inner)) return Descriptor.Version(emptySet(), inner)
        val versions = buildSet {
            if (live.containsMatchIn(inner)) add(OnlineLyricsRecordingVersion.LIVE)
            if (acoustic.containsMatchIn(inner)) add(OnlineLyricsRecordingVersion.ACOUSTIC)
            if (instrumental.containsMatchIn(inner)) add(OnlineLyricsRecordingVersion.INSTRUMENTAL)
            if (demo.containsMatchIn(inner)) add(OnlineLyricsRecordingVersion.DEMO)
            if (remaster.containsMatchIn(inner)) add(OnlineLyricsRecordingVersion.REMASTER)
            val isExtended = extended.containsMatchIn(inner)
            val isEdit = edit.containsMatchIn(inner)
            if (isExtended) add(OnlineLyricsRecordingVersion.EXTENDED)
            if (isEdit) add(OnlineLyricsRecordingVersion.EDIT)
            if (remix.containsMatchIn(inner) || (!isExtended && !isEdit && mix.containsMatchIn(inner))) {
                add(OnlineLyricsRecordingVersion.REMIX)
            }
            if (isEmpty() && alternate.containsMatchIn(inner)) add(OnlineLyricsRecordingVersion.ALTERNATE)
        }
        return if (versions.isEmpty()) Descriptor.Other else Descriptor.Version(versions, inner)
    }

    // --- Titles ---

    class ParsedTitle(
        /** Canonical title without recognized version and featuring descriptors. */
        val base: String,
        /** [base] without any remaining bracketed text; used only for partial agreement. */
        val core: String,
        val versions: Set<OnlineLyricsRecordingVersion>,
        /** Canonical names credited as featured in the title. */
        val featured: List<String>,
        /**
         * The descriptors [versions] were read from, neutral ones included. They say more than that:
         * whose remix it is, or where it was played.
         */
        val descriptors: List<Descriptor.Version> = emptyList()
    )

    private val inlineFeaturing = Regex("\\s(?:feat\\.?|ft\\.?|featuring)\\s+(.+)$")

    fun parseTitle(raw: String): ParsedTitle {
        val text = canonical(raw)
        val versions = mutableSetOf<OnlineLyricsRecordingVersion>()
        val featured = mutableListOf<String>()
        val descriptors = mutableListOf<Descriptor.Version>()
        fun record(descriptor: Descriptor) {
            when (descriptor) {
                is Descriptor.Featuring -> featured += descriptor.names
                is Descriptor.Version -> {
                    versions += descriptor.versions
                    descriptors += descriptor
                }
                Descriptor.Other -> Unit
            }
        }

        val kept = StringBuilder()
        var cursor = 0
        segments(text).forEach { segment ->
            val descriptor = classify(segment.inner)
            if (descriptor != Descriptor.Other) {
                kept.append(text, cursor, segment.start).append(' ')
                cursor = segment.endExclusive
                record(descriptor)
            }
        }
        kept.append(text, cursor, text.length)
        var base = collapse(kept.toString())

        val dash = base.lastIndexOf(" - ")
        if (dash > 0) {
            val descriptor = classify(base.substring(dash + 3).trim())
            if (descriptor != Descriptor.Other) {
                record(descriptor)
                base = base.substring(0, dash).trim()
            }
        }
        inlineFeaturing.find(base)?.takeIf { it.range.first > 0 }?.let { match ->
            featured += splitCredits(match.groupValues[1])
            base = base.substring(0, match.range.first).trim()
        }
        // Descriptors alone do not make a title: "(Live)" as a whole title is the title.
        if (base.isEmpty()) return ParsedTitle(text, text, emptySet(), emptyList())
        return ParsedTitle(base, withoutSegments(base).ifEmpty { base }, versions, featured, descriptors)
    }

    // --- Artists ---

    private val featuringSeparator = Regex("\\s+(?:feat\\.?|ft\\.?|featuring)\\s+")
    private val creditSeparator = Regex("\\s*[,&;\\u3001\\uff06]\\s*")

    fun splitCredits(names: String): List<String> = names.split(featuringSeparator)
        .flatMap { it.split(creditSeparator) }
        .map(::collapse)
        .filter(String::isNotEmpty)

    /** Canonical credited names, primary first, including bracketed featured credits. */
    fun artistCredits(raw: String): List<String> {
        val text = canonical(raw)
        val featured = mutableListOf<String>()
        val kept = StringBuilder()
        var cursor = 0
        segments(text).forEach { segment ->
            val descriptor = classify(segment.inner)
            if (descriptor is Descriptor.Featuring) {
                kept.append(text, cursor, segment.start).append(' ')
                cursor = segment.endExclusive
                featured += descriptor.names
            }
        }
        kept.append(text, cursor, text.length)
        return splitCredits(kept.toString()) + featured
    }

    // --- Albums ---

    /** The album name without bracketed or dash-separated edition text. */
    fun albumCore(raw: String): String {
        val text = withoutSegments(canonical(raw))
        val dash = text.lastIndexOf(" - ")
        return (if (dash > 0) text.substring(0, dash).trim() else text).ifEmpty { canonical(raw) }
    }

    /** Loose form, falling back to canonical so punctuation-only text still compares exactly. */
    fun identity(value: String): String = loose(value) ?: canonical(value)
}
