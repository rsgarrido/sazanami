package io.github.rsgarrido.sazanami.online.lyricsearch

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineRetryAfter
import io.github.rsgarrido.sazanami.online.lyrics.LrclibLookupQuery
import io.github.rsgarrido.sazanami.online.lyrics.LrclibSearchQuery
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsCandidate
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsContent
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFailure
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFailureReason
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsLookupResult
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsSearchResult
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsTrack
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * Debug builds only: online lyrics search is exercised with [SyntheticOnlineLyricsSource]. No
 * release or benchmark build contains this file; theirs declares no source at all.
 */
internal object OnlineLyricsDevelopment {
    val source: OnlineLyricsSource? = SyntheticOnlineLyricsSource
}

/**
 * Made-up lyrics records for manually exercising the search interface on a device. Nothing is
 * sent anywhere and no network condition applies, but every call still runs inside the operation
 * manager's lyrics operation, so consent, revocation and cancellation behave as for a real
 * provider. All lyrics text is invented placeholder text.
 *
 * Include one of these tags in the title or search text to choose an outcome:
 * `#empty`, `#offline`, `#metered`, `#cooldown`, `#unavailable`, `#rejected`, `#malformed`,
 * `#crash`, `#slow` (8 s, to try cancelling), `#many` (truncated, long lyrics).
 */
internal object SyntheticOnlineLyricsSource : OnlineLyricsSource {
    override val providerId: String = OnlineLyricsOrigin.SYNTHETIC_PROVIDER_ID
    override val displayName: String = "Synthetic"
    override val isSynthetic: Boolean = true
    override val developmentNoticeRes: Int = R.string.online_lyrics_synthetic_notice

    private const val LATENCY_MILLIS = 900L
    private const val SLOW_LATENCY_MILLIS = 8_000L

    override suspend fun lookup(
        operation: OnlineOperationScope,
        query: LrclibLookupQuery,
        target: OnlineLyricsTrack
    ): OnlineLyricsLookupResult {
        val text = listOfNotNull(query.trackName, query.artistName, query.albumName).joinToString(" ")
        failure(operation, text)?.let { return OnlineLyricsLookupResult.Failed(it) }
        if (tag(text, "empty")) return OnlineLyricsLookupResult.NotFound
        return OnlineLyricsLookupResult.Found(
            candidates(query.trackName, query.artistName, query.albumName, query.durationMillis ?: target.durationMillis, many = false).first()
        )
    }

    override suspend fun search(
        operation: OnlineOperationScope,
        query: LrclibSearchQuery,
        target: OnlineLyricsTrack
    ): OnlineLyricsSearchResult {
        val (title, artist, album) = when (query) {
            is LrclibSearchQuery.Fields -> Triple(query.trackName, query.artistName, query.albumName)
            is LrclibSearchQuery.Keywords -> Triple(target.title ?: query.text, target.artist, target.album)
        }
        val text = when (query) {
            is LrclibSearchQuery.Fields -> listOfNotNull(title, artist, album).joinToString(" ")
            is LrclibSearchQuery.Keywords -> query.text
        }
        failure(operation, text)?.let { return OnlineLyricsSearchResult.Failed(it) }
        if (tag(text, "empty")) return OnlineLyricsSearchResult.Results(emptyList(), skippedRecords = 0, truncated = false)
        val many = tag(text, "many")
        return OnlineLyricsSearchResult.Results(
            candidates(clean(title), artist?.let(::clean), album?.let(::clean), target.durationMillis, many),
            skippedRecords = if (many) 2 else 0,
            truncated = many
        )
    }

    /** Waits like a request would (cancellable), then reports the tagged failure, if any. */
    private suspend fun failure(operation: OnlineOperationScope, text: String): OnlineLyricsFailure? {
        operation.ensureAuthorized()
        delay(if (tag(text, "slow")) SLOW_LATENCY_MILLIS else LATENCY_MILLIS)
        operation.ensureAuthorized()
        if (tag(text, "crash")) error("Synthetic unexpected failure")
        val reason = when {
            tag(text, "offline") -> OnlineLyricsFailureReason.OFFLINE
            tag(text, "metered") -> OnlineLyricsFailureReason.NETWORK_RESTRICTED
            tag(text, "cooldown") -> OnlineLyricsFailureReason.RATE_LIMITED
            tag(text, "unavailable") -> OnlineLyricsFailureReason.PROVIDER_UNAVAILABLE
            tag(text, "rejected") -> OnlineLyricsFailureReason.INVALID_REQUEST
            tag(text, "malformed") -> OnlineLyricsFailureReason.MALFORMED_RESPONSE
            else -> return null
        }
        val retryAfter = if (reason == OnlineLyricsFailureReason.RATE_LIMITED) OnlineRetryAfter(150_000L) else null
        return OnlineLyricsFailure(reason, retryAfter = retryAfter)
    }

    private fun tag(text: String, name: String) = "#$name" in text.lowercase(Locale.ROOT)

    private fun clean(text: String) = text.replace(Regex("#\\w+"), "").trim().ifEmpty { "Untitled" }

    private fun candidates(
        title: String,
        artist: String?,
        album: String?,
        durationMillis: Long?,
        many: Boolean
    ): List<OnlineLyricsCandidate> {
        val name = clean(title)
        val by = artist?.let(::clean)?.takeIf { it.isNotEmpty() } ?: "Synthetic Artist"
        val duration = durationMillis?.takeIf { it > 0L } ?: 215_000L
        val lines = if (many) 160 else 24
        val records = mutableListOf(
            record("1", name, by, album, duration + 400L, OnlineLyricsContent.Available(plain(lines), synced(lines))),
            record("2", name, by, album?.let { "$it (Deluxe Edition)" }, duration + 3_600L,
                OnlineLyricsContent.Available(plain(lines), null)),
            record("3", "$name (Live)", by, "Synthetic Live Sessions", duration + 41_000L,
                OnlineLyricsContent.Available(plain(lines), synced(lines))),
            // Offered as synchronized, but without a single timestamp: no fallback to plain.
            record("4", name, by, null, null, OnlineLyricsContent.Available(plain(lines), plain(lines))),
            record("5", "$name (Instrumental)", by, album, duration, OnlineLyricsContent.Instrumental),
            record("6", name, "Another Synthetic Artist", null, duration - 30_000L, OnlineLyricsContent.Unavailable)
        )
        if (many) {
            (7..20).mapTo(records) { index ->
                record(index.toString(), "$name (Version $index)", by, album, duration + index * 1_000L,
                    OnlineLyricsContent.Available(plain(lines), synced(lines)))
            }
        }
        return records
    }

    private fun record(id: String, title: String, artist: String, album: String?, duration: Long?, content: OnlineLyricsContent) =
        OnlineLyricsCandidate(providerId, "synthetic-$id", title, artist, album, duration, content)

    private fun plain(lines: Int) = (1..lines).joinToString("\n") { "Synthetic placeholder lyric, line $it" }

    private fun synced(lines: Int) = (1..lines).joinToString("\n") { index ->
        val millis = 4_000L + (index - 1) * 3_500L
        "[%02d:%02d.%02d]Synthetic placeholder lyric, line %d".format(
            Locale.ROOT, millis / 60_000L, millis / 1_000L % 60L, millis % 1_000L / 10L, index
        )
    }
}
