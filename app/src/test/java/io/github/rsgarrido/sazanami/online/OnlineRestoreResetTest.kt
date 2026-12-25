package io.github.rsgarrido.sazanami.online

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineRestoreResetTest {
    private val current = OnlineDisclosure.CURRENT_VERSION

    private val consentedRecord = OnlineConsentRecord(
        masterEnabled = true,
        enabledFeatures = OnlineFeature.entries.toSet(),
        acknowledgedDisclosureVersion = current,
        unmeteredOnly = true,
        revision = 3L,
        acknowledgedFeatureDisclosures = currentDisclosuresOf(OnlineFeature.entries)
    )

    private class FakeTemporaryData(@Volatile var held: Boolean = true) : OnlineTemporaryData {
        @Volatile var clears = 0
        @Volatile var failure: Exception? = null

        override fun hasData() = held

        override suspend fun clear(): Boolean {
            clears++
            failure?.let { throw it }
            held = false
            return true
        }
    }

    private fun resetTest(
        persistence: FakeOnlineConsentPersistence = FakeOnlineConsentPersistence(consentedRecord),
        journal: OnlineRevocationJournal = FakeOnlineRevocationJournal(),
        block: suspend CoroutineScope.(OnlineAccessPolicy, FakeOnlineConsentPersistence) -> Unit
    ) = runBlocking {
        val job = SupervisorJob()
        try {
            val policy = OnlineAccessPolicy(persistence, CoroutineScope(job + Dispatchers.Default), current, journal)
            withTimeout(5_000) { policy.awaitLoadAttempt() }
            withTimeout(10_000) { block(policy, persistence) }
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun successfulResetRevokesEverythingAndClearsTemporaryData() = resetTest { policy, persistence ->
        val tickets = OnlineFeature.entries.map { policy.authorize(it)!! }
        val temporary = FakeTemporaryData()
        assertEquals(OnlineRestoreResetOutcome.RESET, OnlineRestoreReset({ policy }, temporary).reset())

        tickets.forEach { assertFalse(policy.isValid(it)) }
        assertTrue(policy.access.value.authorizedFeatures.isEmpty())
        assertEquals(OnlineConsentRecord(revision = consentedRecord.revision + 1L), persistence.stored)
        assertEquals(1, temporary.clears)
        assertFalse(temporary.held)
        // Renewed consent is required: the master alone grants no feature.
        policy.enableOnlineFeatures(current)
        assertNull(policy.authorize(OnlineFeature.LYRICS))
    }

    @Test fun failedResetWithDurableMarksIsNotReportedAsAtRisk() = resetTest { policy, persistence ->
        persistence.nextWriteFailure = IOException("disk full")
        val temporary = FakeTemporaryData()
        assertEquals(OnlineRestoreResetOutcome.RESET_MARKED, OnlineRestoreReset({ policy }, temporary).reset())
        assertTrue(policy.access.value.authorizedFeatures.isEmpty())
        assertEquals(1, temporary.clears)
    }

    @Test fun failedResetWithoutDurableMarksIsReported() {
        val journal = FakeOnlineRevocationJournal().apply { failRecords = true }
        resetTest(journal = journal) { policy, persistence ->
            persistence.nextWriteFailure = IOException("disk full")
            val temporary = FakeTemporaryData()
            assertEquals(OnlineRestoreResetOutcome.NOT_SAVED, OnlineRestoreReset({ policy }, temporary).reset())
            assertTrue("Still revoked for this process", policy.access.value.authorizedFeatures.isEmpty())
            assertEquals("Temporary data is cleared regardless", 1, temporary.clears)
        }
    }

    @Test fun unavailablePolicyIsReportedAndTemporaryDataIsStillCleared() = runBlocking {
        val temporary = FakeTemporaryData()
        val outcome = OnlineRestoreReset({ throw IOException("storage unavailable") }, temporary).reset()
        assertEquals(OnlineRestoreResetOutcome.NOT_SAVED, outcome)
        assertEquals(1, temporary.clears)
    }

    @Test fun temporaryDataFailuresDoNotChangeTheConsentOutcome() = resetTest { policy, _ ->
        val temporary = FakeTemporaryData().apply { failure = IOException("busy") }
        assertEquals(OnlineRestoreResetOutcome.RESET, OnlineRestoreReset({ policy }, temporary).reset())
    }

    @Test fun resetCompletesEvenWhenItsCallerIsCancelled() = resetTest { policy, persistence ->
        val gate = CompletableDeferred<Unit>()
        persistence.writeGate = gate
        val temporary = FakeTemporaryData()
        val caller = async { OnlineRestoreReset({ policy }, temporary).reset() }
        withTimeout(5_000) { while (policy.access.value.authorizedFeatures.isNotEmpty()) delay(5) }
        caller.cancel()
        gate.complete(Unit)
        withTimeout(5_000) { while (temporary.clears == 0) delay(5) }
        assertEquals(OnlineConsentRecord(revision = consentedRecord.revision + 1L), persistence.stored)
    }
}
