package io.github.rsgarrido.sazanami.online.metadatasearch

import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult

/*
 * How the answers to requests become steps, for every session that looks metadata up: of one song
 * or of several.
 */

/** What came of a request. A completed one counts only while its authorization is still valid ([isAuthorized]). */
internal fun <T> OnlineOperationResult<OnlineCatalogResult<T>>.toStep(isAuthorized: Boolean): OnlineMetadataStep<T> = when (this) {
    is OnlineOperationResult.Completed -> if (!isAuthorized) {
        OnlineMetadataStep.NotAuthorized
    } else {
        when (val answer = value) {
            is OnlineCatalogResult.Found -> OnlineMetadataStep.Done(answer.value)
            OnlineCatalogResult.NotFound -> OnlineMetadataStep.NotFound
            is OnlineCatalogResult.Failed -> when (answer.failure.reason) {
                OnlineCatalogFailureReason.NOT_AUTHORIZED,
                OnlineCatalogFailureReason.AUTHORIZATION_REVOKED -> OnlineMetadataStep.NotAuthorized
                else -> OnlineMetadataStep.Failed(answer.failure)
            }
        }
    }
    OnlineOperationResult.NotAuthorized -> OnlineMetadataStep.NotAuthorized
    OnlineOperationResult.Cancelled -> OnlineMetadataStep.Cancelled
    is OnlineOperationResult.Failed -> OnlineMetadataStep.Failed(null)
}

internal inline fun <T, R> OnlineMetadataStep<T>.map(transform: (T) -> R): OnlineMetadataStep<R> = when (this) {
    is OnlineMetadataStep.Done -> OnlineMetadataStep.Done(transform(value))
    else -> withoutValue()
}

/** A step that is not done says nothing about what it would have brought. */
internal fun OnlineMetadataStep<*>.withoutValue(): OnlineMetadataStep<Nothing> = when (this) {
    is OnlineMetadataStep.Done -> OnlineMetadataStep.Idle
    OnlineMetadataStep.Idle -> OnlineMetadataStep.Idle
    OnlineMetadataStep.Running -> OnlineMetadataStep.Running
    OnlineMetadataStep.NotFound -> OnlineMetadataStep.NotFound
    is OnlineMetadataStep.Rejected -> this
    OnlineMetadataStep.Cancelled -> OnlineMetadataStep.Cancelled
    is OnlineMetadataStep.InvalidQuery -> this
    OnlineMetadataStep.NotAuthorized -> OnlineMetadataStep.NotAuthorized
    is OnlineMetadataStep.Failed -> this
}

/** These results with the page [step] brought, or, while there is none, with how its request goes. */
internal fun <T> OnlineMetadataResults<T>.continuedWith(
    step: OnlineMetadataStep<OnlineMetadataResults<T>>,
    id: (T) -> MusicBrainzId
): OnlineMetadataResults<T> {
    if (step !is OnlineMetadataStep.Done) {
        return OnlineMetadataResults(matches, totalCount, nextOffset, skippedRecords, more = step.withoutValue())
    }
    val page = step.value
    // The provider's list may have changed between the two requests, so it may repeat some.
    val all = (matches + page.matches).distinctBy(id)
    val repeated = matches.size + page.matches.size - all.size
    return OnlineMetadataResults(all, page.totalCount ?: totalCount, page.nextOffset, skippedRecords + page.skippedRecords + repeated)
}
