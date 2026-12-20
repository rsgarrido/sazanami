package io.github.rsgarrido.sazanami.online.lyricsearch

import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.lyrics.LrclibLookupQuery
import io.github.rsgarrido.sazanami.online.lyrics.LrclibSearchQuery
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsLookupResult
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsSearchResult
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsTrack
import java.util.concurrent.atomic.AtomicInteger

/**
 * A lyrics source that answers locally: a lookup finds nothing and a search returns no results,
 * after checking the operation is still authorized like a real provider call would. Authorized
 * calls are counted so tests can show that nothing was asked.
 */
internal class FakeOnlineLyricsSource(
    override val providerId: String = OnlineLyricsOrigin.SYNTHETIC_PROVIDER_ID,
    synthetic: Boolean = true,
    notice: Int? = null,
    override val displayName: String = "Fake"
) : OnlineLyricsSource {
    override val isSynthetic: Boolean = synthetic
    override val developmentNoticeRes: Int? = notice

    val calls = AtomicInteger()

    override suspend fun lookup(
        operation: OnlineOperationScope,
        query: LrclibLookupQuery,
        target: OnlineLyricsTrack
    ): OnlineLyricsLookupResult {
        operation.ensureAuthorized()
        calls.incrementAndGet()
        return OnlineLyricsLookupResult.NotFound
    }

    override suspend fun search(
        operation: OnlineOperationScope,
        query: LrclibSearchQuery,
        target: OnlineLyricsTrack
    ): OnlineLyricsSearchResult {
        operation.ensureAuthorized()
        calls.incrementAndGet()
        return OnlineLyricsSearchResult.Results(emptyList(), skippedRecords = 0, truncated = false)
    }
}
