package io.github.rsgarrido.sazanami.online

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import java.util.concurrent.atomic.AtomicInteger

/** Deterministic persistence: loads and writes can be held open or made to fail. */
internal class FakeOnlineConsentPersistence(
    initial: OnlineConsentRecord = OnlineConsentRecord()
) : OnlineConsentPersistence {
    // A rendezvous flow: publish() returns only after the collector has taken the value,
    // which means every earlier value has already been processed.
    private val emissions = MutableSharedFlow<OnlineConsentRecord>()

    @Volatile var stored: OnlineConsentRecord = initial
    @Volatile var loadGate: CompletableDeferred<Unit>? = null
    @Volatile var loadFailure: Exception? = null
    @Volatile var writeGate: CompletableDeferred<Unit>? = null
    @Volatile var nextWriteFailure: Exception? = null
    @Volatile var writeCount = 0
    private val started = AtomicInteger()

    /** Writes that have begun, including any held by [writeGate]; observable before they finish. */
    val writesStarted: Int get() = started.get()

    override val records: Flow<OnlineConsentRecord> = flow {
        loadGate?.await()
        loadFailure?.let { throw it }
        emit(stored)
        emitAll(emissions)
    }

    override suspend fun update(
        transform: (OnlineConsentRecord) -> OnlineConsentRecord
    ): OnlineConsentRecord {
        started.incrementAndGet()
        writeGate?.await()
        takeFailure()?.let { throw it }
        val next = transform(stored).copy(revision = stored.revision + 1L)
        stored = next
        writeCount++
        return next
    }

    override suspend fun reset(): OnlineConsentRecord {
        started.incrementAndGet()
        writeGate?.await()
        takeFailure()?.let { throw it }
        val next = OnlineConsentRecord(revision = stored.revision + 1L)
        stored = next
        writeCount++
        return next
    }

    /** Delivers [record] as a storage emission, regardless of what is stored. */
    suspend fun publish(record: OnlineConsentRecord) {
        emissions.subscriptionCount.first { it > 0 }
        emissions.emit(record)
    }

    @Synchronized
    private fun takeFailure(): Exception? = nextWriteFailure.also { nextWriteFailure = null }
}

/** What is stored for [features] that were turned on with the disclosures this version of the app shows. */
internal fun currentDisclosuresOf(features: Iterable<OnlineFeature>): Map<OnlineFeature, Int> =
    features.associateWith { it.disclosureVersion }
