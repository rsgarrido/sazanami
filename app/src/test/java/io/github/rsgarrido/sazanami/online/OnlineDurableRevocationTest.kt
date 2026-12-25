package io.github.rsgarrido.sazanami.online

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Consent changes across process recreation, including revocations whose consent write failed
 * or was interrupted. Each [process] call is a new policy over the same persistence and journal.
 */
class OnlineDurableRevocationTest {
    private val current = OnlineDisclosure.CURRENT_VERSION

    private fun consented(vararg features: OnlineFeature) = OnlineConsentRecord(
        masterEnabled = true,
        enabledFeatures = features.toSet(),
        acknowledgedDisclosureVersion = current,
        revision = 1L,
        acknowledgedFeatureDisclosures = currentDisclosuresOf(features.asIterable())
    )

    private fun <T> process(
        persistence: FakeOnlineConsentPersistence,
        journal: OnlineRevocationJournal,
        block: suspend CoroutineScope.(OnlineAccessPolicy) -> T
    ): T = runBlocking {
        val job = SupervisorJob()
        try {
            val policy = OnlineAccessPolicy(persistence, CoroutineScope(job + Dispatchers.Default), current, journal)
            withTimeout(5_000) { policy.awaitLoadAttempt() }
            withTimeout(10_000) { block(policy) }
        } finally {
            job.cancelAndJoin()
        }
    }

    private fun assertApplied(result: OnlineConsentUpdateResult) =
        assertTrue("Expected the write to be applied: $result", result is OnlineConsentUpdateResult.Applied)

    private fun assertFailed(result: OnlineConsentUpdateResult) =
        assertTrue("Expected the write to fail: $result", result is OnlineConsentUpdateResult.Failed)

    @Test fun grantedConsentPersistsAcrossRestartsWithoutMarks() {
        val persistence = FakeOnlineConsentPersistence()
        val journal = FakeOnlineRevocationJournal()
        process(persistence, journal) { policy ->
            assertApplied(policy.enableOnlineFeatures(current))
            assertApplied(policy.setFeatureEnabled(OnlineFeature.LYRICS, true))
        }
        assertEquals(OnlineRevocationMarks(), journal.marks)
        process(persistence, journal) { policy ->
            assertNotNull(policy.authorize(OnlineFeature.LYRICS))
            assertFalse(policy.access.value.masterRevocationPending)
        }
    }

    @Test fun failedDisableIsMarkedDurablyAndStaysRevokedAfterRestart() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS))
        val journal = FakeOnlineRevocationJournal()
        process(persistence, journal) { policy ->
            persistence.nextWriteFailure = IOException("disk full")
            assertFailed(policy.disableOnlineFeatures())
            assertNull(policy.authorize(OnlineFeature.LYRICS))
            assertTrue(journal.master)
            assertTrue(policy.access.value.masterRevocationRecorded)
            assertTrue("Stored consent is unchanged", persistence.stored.masterEnabled)
        }
        process(persistence, journal) { policy ->
            assertTrue(policy.access.value.consent.record.masterEnabled)
            assertNull("The mark keeps access revoked", policy.authorize(OnlineFeature.LYRICS))
            assertTrue(policy.access.value.masterRevocationRecorded)

            // Neither a stale nor a newer emission of the old consent can clear the mark.
            persistence.publish(persistence.stored)
            persistence.publish(persistence.stored.copy(revision = persistence.stored.revision + 1L))
            assertNull(policy.authorize(OnlineFeature.LYRICS))
            assertApplied(policy.setUnmeteredOnly(true))
            assertNull("Unrelated writes cannot clear the mark", policy.authorize(OnlineFeature.LYRICS))

            assertApplied(policy.enableOnlineFeatures(current))
            assertFalse(journal.master)
            assertNotNull(policy.authorize(OnlineFeature.LYRICS))
        }
        process(persistence, journal) { policy ->
            assertNotNull("An explicit re-enable persists normally", policy.authorize(OnlineFeature.LYRICS))
        }
    }

    @Test fun revocationWithNoDurableStorageIsReportedAndItsResidualLimitationIsKnown() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS))
        val journal = FakeOnlineRevocationJournal().apply { failRecords = true }
        process(persistence, journal) { policy ->
            persistence.nextWriteFailure = IOException("disk full")
            assertFailed(policy.disableOnlineFeatures())
            assertNull("Still revoked for this process", policy.authorize(OnlineFeature.LYRICS))
            assertFalse("Callers must be able to report the risk", policy.access.value.masterRevocationRecorded)
        }
        process(persistence, journal) { policy ->
            // Documented residual limitation: with every durable write failed, the stored consent applies.
            assertNotNull(policy.authorize(OnlineFeature.LYRICS))
        }
    }

    @Test fun revocationInterruptedAfterItsMarkStaysRevokedAndCanBeCompleted() {
        // A process died after marking the revocation but before changing stored consent.
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS))
        val journal = FakeOnlineRevocationJournal(master = true)
        process(persistence, journal) { policy ->
            assertNull(policy.authorize(OnlineFeature.LYRICS))
            assertEquals(0, persistence.writeCount)
            assertApplied(policy.disableOnlineFeatures())
            assertFalse(persistence.stored.masterEnabled)
            assertFalse("A saved revocation needs no mark", journal.master)
            assertFalse(policy.access.value.masterRevocationRecorded)
        }
        process(persistence, journal) { policy ->
            assertNull(policy.authorize(OnlineFeature.LYRICS))
            assertFalse(policy.access.value.masterRevocationPending)
        }
    }

    @Test fun enableThatCannotRemoveTheMarkFailsAndStaysDenied() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS))
        val journal = FakeOnlineRevocationJournal(master = true)
        process(persistence, journal) { policy ->
            journal.failClears = true
            assertFailed(policy.enableOnlineFeatures(current))
            assertNull("A failed enable never grants access", policy.authorize(OnlineFeature.LYRICS))
        }
        process(persistence, journal) { policy ->
            assertNull(policy.authorize(OnlineFeature.LYRICS))
            journal.failClears = false
            assertApplied(policy.enableOnlineFeatures(current))
            assertNotNull(policy.authorize(OnlineFeature.LYRICS))
        }
    }

    @Test fun failedFeatureRevocationSurvivesRestartForThatFeatureOnly() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS, OnlineFeature.METADATA))
        val journal = FakeOnlineRevocationJournal()
        process(persistence, journal) { policy ->
            persistence.nextWriteFailure = IOException("disk full")
            assertFailed(policy.setFeatureEnabled(OnlineFeature.LYRICS, false))
            assertEquals(setOf(OnlineFeature.LYRICS), journal.features)
        }
        process(persistence, journal) { policy ->
            assertNull(policy.authorize(OnlineFeature.LYRICS))
            assertNotNull(policy.authorize(OnlineFeature.METADATA))
            assertApplied(policy.setFeatureEnabled(OnlineFeature.LYRICS, true))
            assertTrue(journal.features.isEmpty())
            assertNotNull(policy.authorize(OnlineFeature.LYRICS))
        }
    }

    @Test fun failedResetStillRequiresFreshConsentForEveryFeatureAfterRestart() {
        val all = OnlineFeature.entries.toTypedArray()
        val persistence = FakeOnlineConsentPersistence(consented(*all))
        val journal = FakeOnlineRevocationJournal()
        process(persistence, journal) { policy ->
            persistence.nextWriteFailure = IOException("disk full")
            assertFailed(policy.resetConsent())
            assertEquals(OnlineRevocationMarks(master = true, features = all.toSet()), journal.marks)
        }
        process(persistence, journal) { policy ->
            assertTrue(policy.access.value.authorizedFeatures.isEmpty())
            assertApplied(policy.enableOnlineFeatures(current))
            assertTrue("Each feature needs its own fresh consent", policy.access.value.authorizedFeatures.isEmpty())
            assertApplied(policy.setFeatureEnabled(OnlineFeature.LYRICS, true))
            assertEquals(setOf(OnlineFeature.LYRICS), policy.access.value.authorizedFeatures)
        }
    }

    @Test fun successfulResetLeavesDeniedDefaultsAndNoMarks() {
        val persistence = FakeOnlineConsentPersistence(consented(*OnlineFeature.entries.toTypedArray()))
        val journal = FakeOnlineRevocationJournal()
        process(persistence, journal) { policy -> assertApplied(policy.resetConsent()) }
        assertEquals(OnlineRevocationMarks(), journal.marks)
        process(persistence, journal) { policy ->
            assertEquals(OnlineConsentRecord(revision = 2L), policy.access.value.consent.record)
            assertTrue(policy.access.value.authorizedFeatures.isEmpty())
        }
    }

    @Test fun unreadableJournalDeniesUntilExplicitlyEnabled() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS))
        val journal = FakeOnlineRevocationJournal().apply { failReads = true }
        process(persistence, journal) { policy ->
            assertNull(policy.authorize(OnlineFeature.LYRICS))
            assertTrue(policy.access.value.masterRevocationPending)
            assertFalse(policy.access.value.masterRevocationRecorded)
            assertApplied(policy.enableOnlineFeatures(current))
            assertNotNull(policy.authorize(OnlineFeature.LYRICS))
        }
    }

    @Test fun enableRequestedWhileLoadingClearsEarlierMarks() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS))
        val journal = FakeOnlineRevocationJournal(master = true)
        val loadGate = CompletableDeferred<Unit>()
        persistence.loadGate = loadGate
        runBlocking {
            val job = SupervisorJob()
            try {
                val policy = OnlineAccessPolicy(persistence, CoroutineScope(job + Dispatchers.Default), current, journal)
                val enabling = async { policy.enableOnlineFeatures(current) }
                loadGate.complete(Unit)
                assertApplied(withTimeout(5_000) { enabling.await() })
                withTimeout(5_000) { policy.awaitLoadAttempt() }
                assertFalse(journal.master)
                assertNotNull(policy.authorize(OnlineFeature.LYRICS))
            } finally {
                job.cancelAndJoin()
            }
        }
    }

    @Test fun revocationDuringAPendingEnableKeepsItsMarkWhenItsOwnWriteFails() {
        val persistence = FakeOnlineConsentPersistence(OnlineConsentRecord(enabledFeatures = setOf(OnlineFeature.LYRICS)))
        val journal = FakeOnlineRevocationJournal()
        process(persistence, journal) { policy ->
            val enableGate = CompletableDeferred<Unit>()
            persistence.writeGate = enableGate
            val enabling = async(start = CoroutineStart.UNDISPATCHED) { policy.enableOnlineFeatures(current) }
            // The enable is now waiting on its gate; the disable's write will wait on the next one.
            val disableGate = CompletableDeferred<Unit>()
            persistence.writeGate = disableGate
            val disabling = async(start = CoroutineStart.UNDISPATCHED) { policy.disableOnlineFeatures() }
            assertNull(policy.authorize(OnlineFeature.LYRICS))

            enableGate.complete(Unit)
            assertApplied(enabling.await())
            assertNull("The later revocation wins", policy.authorize(OnlineFeature.LYRICS))
            withTimeout(5_000) { while (!journal.master) delay(5) }
            persistence.nextWriteFailure = IOException("disk full")
            disableGate.complete(Unit)
            assertFailed(disabling.await())
            assertTrue("Stored consent says enabled", persistence.stored.masterEnabled)
            assertTrue(journal.master)
        }
        process(persistence, journal) { policy ->
            assertNull("The mark of the later revocation still applies", policy.authorize(OnlineFeature.LYRICS))
        }
    }

    @Test fun outstandingTicketsNeverRevalidateAfterARecoveredRevocation() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS))
        val journal = FakeOnlineRevocationJournal()
        process(persistence, journal) { policy ->
            val ticket = policy.authorize(OnlineFeature.LYRICS)!!
            persistence.nextWriteFailure = IOException("disk full")
            assertFailed(policy.disableOnlineFeatures())
            assertApplied(policy.disableOnlineFeatures())
            assertApplied(policy.enableOnlineFeatures(current))
            assertFalse(policy.isValid(ticket))
            assertTrue(policy.isValid(policy.authorize(OnlineFeature.LYRICS)!!))
        }
    }
}
