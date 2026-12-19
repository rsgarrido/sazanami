package io.github.rsgarrido.sazanami.online.lyrics

import io.github.rsgarrido.sazanami.lyrics.LrcParser
import io.github.rsgarrido.sazanami.lyrics.LyricCueContent
import io.github.rsgarrido.sazanami.lyrics.LyricsDocument
import io.github.rsgarrido.sazanami.lyrics.LyricsDocumentEditor
import io.github.rsgarrido.sazanami.lyrics.LyricsEditError
import io.github.rsgarrido.sazanami.lyrics.LyricsEditException
import io.github.rsgarrido.sazanami.lyrics.LyricsEditingLimits
import io.github.rsgarrido.sazanami.lyrics.LyricsInputLimitException
import io.github.rsgarrido.sazanami.lyrics.LyricsSourceDocument
import io.github.rsgarrido.sazanami.lyrics.LyricsTiming

/** Where prepared lyrics came from; what a later saved copy would cite. */
data class OnlineLyricsProvenance(
    val providerId: String,
    /** The provider's own record identifier. */
    val recordId: String,
    /** The format the user selected. */
    val format: OnlineLyricsFormat
)

/**
 * One selected format of one record, validated as the lyrics editor validates an imported
 * document. Not saved or applied anywhere: persistence is a later, explicit step.
 */
class PreparedOnlineLyrics internal constructor(
    val provenance: OnlineLyricsProvenance,
    /** The provider's text, byte for byte as UTF-8: lines, line breaks, tags and Unicode intact. */
    val source: LyricsSourceDocument,
    /** The playback projection of [source], as the existing parser produces it. */
    val document: LyricsDocument
) {
    val timing: LyricsTiming
        get() = when (document) {
            is LyricsDocument.Unsynced -> LyricsTiming.PLAIN
            is LyricsDocument.Synced ->
                if (document.cues.any { it.segments.isNotEmpty() }) LyricsTiming.WORD else LyricsTiming.LINE
        }

    /** Never includes lyrics. */
    override fun toString(): String = "PreparedOnlineLyrics($provenance, $timing)"
}

enum class OnlineLyricsPreparationProblem {
    /** The record is marked instrumental; there is no document to save. */
    INSTRUMENTAL,
    /** The record has no lyrics in any format. */
    LYRICS_UNAVAILABLE,
    /** The record does not offer the selected format. No other format is substituted. */
    FORMAT_UNAVAILABLE,
    /** The text parses, but contains no visible lyrics. */
    EMPTY,
    /** Offered as synchronized, but no line carries a valid timestamp. */
    NOT_SYNCHRONIZED,
    /** Offered as plain, but the text carries timestamps; it is not presented as plain. */
    UNEXPECTED_TIMING,
    /** Beyond the lyrics editor's document limits. */
    TOO_LARGE,
    /** Control characters or invalid UTF-16 that the editor would not accept. */
    INVALID_CHARACTERS,
    /** An offset tag the editor would not commit. */
    INVALID_OFFSET
}

sealed class OnlineLyricsPreparation {
    class Ready internal constructor(val lyrics: PreparedOnlineLyrics) : OnlineLyricsPreparation() {
        override fun toString(): String = "Ready($lyrics)"
    }

    class Rejected internal constructor(val problem: OnlineLyricsPreparationProblem) : OnlineLyricsPreparation() {
        override fun toString(): String = "Rejected($problem)"
    }
}

/**
 * Converts an explicitly selected candidate and format into a [LyricsSourceDocument], using the
 * existing parser and the editor's own import validation and limits. The provider's text is
 * never reconstructed, re-timed or converted: synchronized text is kept as the original LRC
 * (offset and metadata tags, and any inline word timing the parser already supports, included),
 * and plain text is never given timestamps. Each format is prepared on its own, so a malformed
 * synchronized version leaves a valid plain version usable.
 */
class OnlineLyricsDocumentPreparer(private val parser: LrcParser = LrcParser()) {
    private val editor = LyricsDocumentEditor(parser)

    fun prepare(candidate: OnlineLyricsCandidate, format: OnlineLyricsFormat): OnlineLyricsPreparation {
        val content = when (val offered = candidate.content) {
            OnlineLyricsContent.Instrumental -> return rejected(OnlineLyricsPreparationProblem.INSTRUMENTAL)
            OnlineLyricsContent.Unavailable -> return rejected(OnlineLyricsPreparationProblem.LYRICS_UNAVAILABLE)
            is OnlineLyricsContent.Available -> offered
        }
        val text = when (format) {
            OnlineLyricsFormat.PLAIN -> content.plain
            OnlineLyricsFormat.SYNCED -> content.synced
        } ?: return rejected(OnlineLyricsPreparationProblem.FORMAT_UNAVAILABLE)
        if (text.isBlank()) return rejected(OnlineLyricsPreparationProblem.EMPTY)
        // Each UTF-16 unit takes at least one UTF-8 byte, so this bounds the encoding below.
        if (text.length > LyricsEditingLimits.DOCUMENT_BYTES) return rejected(OnlineLyricsPreparationProblem.TOO_LARGE)
        // Encoding would silently replace an unpaired surrogate; reject it instead.
        if (!isWellFormedUtf16(text)) return rejected(OnlineLyricsPreparationProblem.INVALID_CHARACTERS)

        val source = try {
            editor.parse(text.toByteArray(Charsets.UTF_8)).also { parsed ->
                val timed = parsed.lines.any { it.timestamps.isNotEmpty() }
                if (format == OnlineLyricsFormat.SYNCED && !timed) {
                    return rejected(OnlineLyricsPreparationProblem.NOT_SYNCHRONIZED)
                }
                if (format == OnlineLyricsFormat.PLAIN && timed) {
                    return rejected(OnlineLyricsPreparationProblem.UNEXPECTED_TIMING)
                }
                editor.validate(parsed)
            }
        } catch (failure: LyricsEditException) {
            return rejected(problem(failure.reason))
        } catch (_: LyricsInputLimitException) {
            return rejected(OnlineLyricsPreparationProblem.TOO_LARGE)
        }

        val document = parser.project(source)
        // Timestamps over blank lines alone are instrumental breaks, not lyrics.
        if (document is LyricsDocument.Synced && document.cues.none { it.content is LyricCueContent.Text }) {
            return rejected(OnlineLyricsPreparationProblem.EMPTY)
        }
        return OnlineLyricsPreparation.Ready(
            PreparedOnlineLyrics(OnlineLyricsProvenance(candidate.providerId, candidate.recordId, format), source, document)
        )
    }

    /** Every offered format, each prepared independently; empty when none is offered. */
    fun prepareOffered(candidate: OnlineLyricsCandidate): Map<OnlineLyricsFormat, OnlineLyricsPreparation> =
        OnlineLyricsFormat.entries
            .filter { it in candidate.content.offeredFormats }
            .associateWith { prepare(candidate, it) }

    private fun rejected(problem: OnlineLyricsPreparationProblem) = OnlineLyricsPreparation.Rejected(problem)

    private fun problem(reason: LyricsEditError): OnlineLyricsPreparationProblem = when (reason) {
        LyricsEditError.TOO_LARGE -> OnlineLyricsPreparationProblem.TOO_LARGE
        LyricsEditError.EMPTY -> OnlineLyricsPreparationProblem.EMPTY
        LyricsEditError.INVALID_OFFSET -> OnlineLyricsPreparationProblem.INVALID_OFFSET
        // ENCODING and IMPORT_FORMAT; the editor raises nothing else when parsing and validating.
        else -> OnlineLyricsPreparationProblem.INVALID_CHARACTERS
    }

    private fun isWellFormedUtf16(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= text.length || !Character.isLowSurrogate(text[i + 1])) return false
                i++
            } else if (Character.isLowSurrogate(c)) {
                return false
            }
            i++
        }
        return true
    }
}
