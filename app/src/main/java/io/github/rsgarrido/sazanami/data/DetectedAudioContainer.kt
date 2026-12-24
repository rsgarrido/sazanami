package io.github.rsgarrido.sazanami.data

import java.io.File
import java.io.RandomAccessFile

/**
 * What a file's first bytes say it is, whatever it is named. Only containers that are certain from
 * their signature are told apart; the codec inside is not looked at, and a file that is none of these
 * is not judged. [label] is the name shown to the user, which is the same in every language.
 *
 * This only ever refuses a file: whether one can be written is established by [AudioContainerLayout].
 */
internal enum class DetectedAudioContainer(val label: String, private val kind: AudioContainerKind?) {
    MP4("MP4", AudioContainerKind.MP4),
    WAV("WAV", AudioContainerKind.WAV),
    AIFF("AIFF", AudioContainerKind.AIFF),
    FLAC("FLAC", AudioContainerKind.FLAC),
    OGG("Ogg", AudioContainerKind.OGG_VORBIS),
    MP3("MP3", AudioContainerKind.MP3),

    /** Raw AAC, whose frames start almost like those of MP3. */
    ADTS("AAC", null),
    MATROSKA("Matroska/WebM", null);

    companion object {
        private const val ID3_HEADER_BYTES = 10
        private const val SIGNATURE_BYTES = 12

        /**
         * What [file] certainly is although its extension names [kind], or null if it may be that. A
         * file that cannot be read is not judged; reading it reports why.
         */
        fun conflictWith(file: File, kind: AudioContainerKind): DetectedAudioContainer? = try {
            RandomAccessFile(file, "r").use(::detect)?.takeIf { it.kind != kind }
        } catch (_: java.io.IOException) {
            null
        } catch (_: SecurityException) {
            null
        }

        /** The container of [input], after an ID3v2 tag if it starts with one: MP3, FLAC and AAC files may. */
        fun detect(input: RandomAccessFile): DetectedAudioContainer? {
            val start = signature(input, 0) ?: return null
            if (!start.holds(0, "ID3")) return of(start)
            if ((6 until ID3_HEADER_BYTES).any { start[it] < 0 }) return null
            val size = (6 until ID3_HEADER_BYTES).fold(0L) { value, index -> (value shl 7) or start[index].toLong() }
            val footer = if (start[3].toInt() == 4 && start[5].toInt() and 0x10 != 0) ID3_HEADER_BYTES else 0
            return signature(input, ID3_HEADER_BYTES + size + footer)?.let(::of)
        }

        private fun signature(input: RandomAccessFile, position: Long): ByteArray? {
            if (position + SIGNATURE_BYTES > input.length()) return null
            input.seek(position)
            return ByteArray(SIGNATURE_BYTES).also { input.readFully(it) }
        }

        private fun of(bytes: ByteArray): DetectedAudioContainer? = when {
            bytes.holds(4, "ftyp") -> MP4
            WAV_FORMS.any { bytes.holds(0, it) } && bytes.holds(8, "WAVE") -> WAV
            bytes.holds(0, "FORM") && (bytes.holds(8, "AIFF") || bytes.holds(8, "AIFC")) -> AIFF
            bytes.holds(0, "fLaC") -> FLAC
            bytes.holds(0, "OggS") -> OGG
            bytes.holds(0, "\u001a\u0045\u00df\u00a3") -> MATROSKA
            isMpegAudioFrame(bytes[0], bytes[1]) && bytes[2].toInt() and 0xf0 != 0xf0 && bytes[2].toInt() and 0x0c != 0x0c -> MP3
            bytes[0] == 0xff.toByte() && bytes[1].toInt() and 0xf6 == 0xf0 -> ADTS
            else -> null
        }

        private val WAV_FORMS = listOf("RIFF", "RF64", "BW64")

        /** Whether an MPEG audio frame of a defined version and layer starts with these bytes; AAC frames have no layer. */
        fun isMpegAudioFrame(first: Byte, second: Byte): Boolean {
            val bits = second.toInt() and 0xff
            return first == 0xff.toByte() && bits and 0xe0 == 0xe0 && bits and 0x18 != 0x08 && bits and 0x06 != 0
        }

        private fun ByteArray.holds(at: Int, text: String): Boolean = text.indices.all { this[at + it] == text[it].code.toByte() }
    }
}
