package io.github.rsgarrido.sazanami.online

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OnlineAccessPolicyTest {
    private val current = OnlineDisclosure.CURRENT_VERSION

    private fun consented(vararg features: OnlineFeature) = OnlineConsentRecord(
        masterEnabled = true,
        enabledFeatures = features.toSet(),
        acknowledgedDisclosureVersion = current,
        revision = 1L,
        acknowledgedFeatureDisclosures = currentDisclosuresOf(features.asIterable())
    )

    private fun policyTest(
        persistence: FakeOnlineConsentPersistence,
        disclosureVersion: Int = current,
        block: suspend CoroutineScope.(OnlineAccessPolicy) -> Unit
    ) = runBlocking {
        val job = SupervisorJob()
        try {
            val policy = OnlineAccessPolicy(persistence, CoroutineScope(job + Dispatchers.Default), disclosureVersion)
            block(policy)
        } finally {
            job.cancelAndJoin()
        }
    }

    private suspend fun OnlineAccessPolicy.loaded(): OnlineAccessState =
        withTimeout(5_000) { awaitLoadAttempt() }

    private fun assertApplied(result: OnlineConsentUpdateResult) {
        assertTrue("Expected the write to be applied: $result", result is OnlineConsentUpdateResult.Applied)
    }

    @Test
    fun accessIsDeniedBeforePreferencesLoad() {
        val persistence = FakeOnlineConsentPersistence(consented(*OnlineFeature.entries.toTypedArray()))
        val gate = CompletableDeferred<Unit>()
        persistence.loadGate = gate
        policyTest(persistence) { policy ->
            assertEquals(OnlineConsentLoadStatus.LOADING, policy.access.value.consent.loadStatus)
            OnlineFeature.entries.forEach { feature ->
                assertFalse(policy.isAuthorized(feature))
                assertNull(policy.authorize(feature))
            }
            gate.complete(Unit)
            assertTrue(policy.loaded().consent.isLoaded)
            assertNotNull(policy.authorize(OnlineFeature.LYRICS))
        }
    }

    @Test
    fun freshInstallationDeniesEveryFeatureAfterLoading() = policyTest(FakeOnlineConsentPersistence()) { policy ->
        val state = policy.loaded()
        assertTrue(state.consent.isLoaded)
        assertEquals(OnlineConsentRecord(), state.consent.record)
        assertTrue(state.authorizedFeatures.isEmpty())
        OnlineFeature.entries.forEach { assertNull(policy.authorize(it)) }
    }

    @Test
    fun existingConsentAuthorizesOnlyItsEnabledFeatures() =
        policyTest(FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS))) { policy ->
            assertEquals(setOf(OnlineFeature.LYRICS), policy.loaded().authorizedFeatures)
            val ticket = policy.authorize(OnlineFeature.LYRICS)
            assertNotNull(ticket)
            assertTrue(policy.isValid(ticket!!))
            assertNull(policy.authorize(OnlineFeature.ARTIST_PICTURES))
        }

    @Test
    fun onlyFullyAuthorizedCombinationsGrantAccess() {
        val feature = OnlineFeature.ALBUM_ARTWORK
        for (loadStatus in OnlineConsentLoadStatus.entries)
            for (master in listOf(false, true))
                for (featureEnabled in listOf(false, true))
                    for (acknowledged in listOf(0, current, current + 1))
                        for (masterRevoked in listOf(false, true))
                            for (featureRevoked in listOf(false, true)) {
                                val state = OnlineAccessState(
                                    consent = OnlineConsentState(
                                        OnlineConsentRecord(
                                            masterEnabled = master,
                                            enabledFeatures = if (featureEnabled) setOf(feature) else emptySet(),
                                            acknowledgedDisclosureVersion = acknowledged
                                        ),
                                        loadStatus
                                    ),
                                    masterRevocationPending = masterRevoked,
                                    featureRevocationsPending = if (featureRevoked) setOf(feature) else emptySet(),
                                    currentDisclosureVersion = current
                                )
                                val expected = loadStatus == OnlineConsentLoadStatus.LOADED && master &&
                                    featureEnabled && acknowledged == current && !masterRevoked && !featureRevoked
                                assertEquals(state.toString(), expected, state.isAuthorized(feature))
                                assertFalse(state.isAuthorized(OnlineFeature.LYRICS))
                            }
    }

    @Test
    fun outdatedDisclosureAcknowledgmentDeniesUntilTheCurrentVersionIsAcknowledged() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.METADATA))
        policyTest(persistence, disclosureVersion = current + 1) { policy ->
            val state = policy.loaded()
            assertFalse(state.isDisclosureAcknowledged)
            assertNull(policy.authorize(OnlineFeature.METADATA))
            try {
                policy.enableOnlineFeatures(current)
                fail("An outdated disclosure must not be accepted")
            } catch (_: IllegalArgumentException) {
            }
            assertApplied(policy.enableOnlineFeatures(current + 1))
            assertEquals(current + 1, persistence.stored.acknowledgedDisclosureVersion)
            assertNotNull(policy.authorize(OnlineFeature.METADATA))
        }
    }

    @Test
    fun metadataTurnedOnForSingleSongsHasToBeTurnedOnAnewAndNothingElseHasTo() {
        // As an earlier version stored it: nothing is said of any category's own disclosure.
        val before = consented(*OnlineFeature.entries.toTypedArray()).copy(acknowledgedFeatureDisclosures = emptyMap())
        val persistence = FakeOnlineConsentPersistence(before)
        policyTest(persistence) { policy ->
            val state = policy.loaded()
            assertEquals(OnlineFeature.entries.toSet() - OnlineFeature.METADATA, state.authorizedFeatures)
            assertTrue(state.needsRenewedConsent(OnlineFeature.METADATA))
            assertNull(policy.authorize(OnlineFeature.METADATA))
            (OnlineFeature.entries - OnlineFeature.METADATA).forEach { feature ->
                assertFalse("$feature does nothing more than before", state.needsRenewedConsent(feature))
            }
            assertEquals("Nothing is renewed by being read", 0, persistence.writeCount)
            val lyrics = policy.authorize(OnlineFeature.LYRICS)!!

            // Accepting the general disclosure again says nothing of what this category does now.
            assertApplied(policy.enableOnlineFeatures(current))
            assertNull(policy.authorize(OnlineFeature.METADATA))

            assertApplied(policy.setFeatureEnabled(OnlineFeature.METADATA, true))
            assertNotNull(policy.authorize(OnlineFeature.METADATA))
            assertFalse(policy.access.value.needsRenewedConsent(OnlineFeature.METADATA))
            assertEquals(OnlineFeature.METADATA.disclosureVersion, persistence.stored.acknowledgedDisclosureOf(OnlineFeature.METADATA))
            assertTrue("The other categories go on as they were", policy.isValid(lyrics))
        }
    }

    @Test
    fun onlyExactlyTheCurrentDisclosureOfACategoryAuthorizesIt() {
        val version = OnlineFeature.METADATA.disclosureVersion
        for (accepted in listOf(0, version - 1, version, version + 1)) {
            val record = consented(OnlineFeature.METADATA)
                .copy(acknowledgedFeatureDisclosures = mapOf(OnlineFeature.METADATA to accepted))
            val state = OnlineAccessState(OnlineConsentState(record, OnlineConsentLoadStatus.LOADED))
            assertEquals("Accepted $accepted", accepted == version, state.isAuthorized(OnlineFeature.METADATA))
            assertEquals("Accepted $accepted", accepted != version, state.needsRenewedConsent(OnlineFeature.METADATA))
        }
    }

    @Test
    fun renewalIsNotAskedForWhileSomethingElseKeepsACategoryOff() {
        val outdated = consented(OnlineFeature.METADATA).copy(acknowledgedFeatureDisclosures = emptyMap())
        fun state(record: OnlineConsentRecord, status: OnlineConsentLoadStatus = OnlineConsentLoadStatus.LOADED) =
            OnlineAccessState(OnlineConsentState(record, status))
        assertTrue(state(outdated).needsRenewedConsent(OnlineFeature.METADATA))
        listOf(
            state(outdated, OnlineConsentLoadStatus.LOADING),
            state(outdated.copy(masterEnabled = false)),
            state(outdated.copy(enabledFeatures = emptySet())),
            state(outdated).copy(masterRevocationPending = true),
            state(outdated).copy(featureRevocationsPending = setOf(OnlineFeature.METADATA))
        ).forEach { assertFalse(it.needsRenewedConsent(OnlineFeature.METADATA)) }
    }

    @Test
    fun turningACategoryOffForgetsWhatWasAcceptedForIt() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS, OnlineFeature.METADATA))
        policyTest(persistence) { policy ->
            policy.loaded()
            assertApplied(policy.setFeatureEnabled(OnlineFeature.METADATA, false))
            assertEquals(currentDisclosuresOf(setOf(OnlineFeature.LYRICS)), persistence.stored.acknowledgedFeatureDisclosures)
        }
    }

    @Test
    fun masterAndFeatureMustBothBeEnabled() = policyTest(FakeOnlineConsentPersistence()) { policy ->
        policy.loaded()
        assertApplied(policy.setFeatureEnabled(OnlineFeature.LYRICS, true))
        assertNull("A feature alone grants nothing", policy.authorize(OnlineFeature.LYRICS))
        assertApplied(policy.enableOnlineFeatures(current))
        assertNotNull(policy.authorize(OnlineFeature.LYRICS))
        assertNull(policy.authorize(OnlineFeature.ARTIST_PICTURES))
    }

    @Test
    fun masterRevocationIsEffectiveBeforePersistenceCompletes() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS, OnlineFeature.METADATA))
        policyTest(persistence) { policy ->
            policy.loaded()
            val lyrics = policy.authorize(OnlineFeature.LYRICS)!!
            val metadata = policy.authorize(OnlineFeature.METADATA)!!
            val gate = CompletableDeferred<Unit>()
            persistence.writeGate = gate
            val disabling = async(start = CoroutineStart.UNDISPATCHED) { policy.disableOnlineFeatures() }

            assertTrue("Persistence must still be pending", persistence.stored.masterEnabled)
            assertTrue(policy.access.value.masterRevocationPending)
            assertFalse(policy.isValid(lyrics))
            assertFalse(policy.isValid(metadata))
            assertNull(policy.authorize(OnlineFeature.LYRICS))
            try {
                policy.requireValid(lyrics)
                fail("A revoked ticket must be rejected")
            } catch (_: OnlineAuthorizationRevokedException) {
            }

            gate.complete(Unit)
            assertApplied(disabling.await())
            assertFalse(persistence.stored.masterEnabled)
            assertEquals("Per-feature choices are kept", setOf(OnlineFeature.LYRICS, OnlineFeature.METADATA),
                persistence.stored.enabledFeatures)
            assertFalse(policy.isValid(lyrics))
        }
    }

    @Test
    fun featureRevocationInvalidatesOnlyThatFeature() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS, OnlineFeature.METADATA))
        policyTest(persistence) { policy ->
            policy.loaded()
            val lyrics = policy.authorize(OnlineFeature.LYRICS)!!
            val metadata = policy.authorize(OnlineFeature.METADATA)!!
            val gate = CompletableDeferred<Unit>()
            persistence.writeGate = gate
            val disabling = async(start = CoroutineStart.UNDISPATCHED) {
                policy.setFeatureEnabled(OnlineFeature.LYRICS, false)
            }
            assertFalse(policy.isValid(lyrics))
            assertNull(policy.authorize(OnlineFeature.LYRICS))
            assertTrue(policy.isValid(metadata))
            gate.complete(Unit)
            assertApplied(disabling.await())
            assertEquals(setOf(OnlineFeature.METADATA), persistence.stored.enabledFeatures)
            assertTrue(policy.isValid(metadata))
        }
    }

    @Test
    fun revokedTicketsStayInvalidAfterReenablingAndNewAuthorizationIsRequired() =
        policyTest(FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS))) { policy ->
            policy.loaded()
            val beforeMaster = policy.authorize(OnlineFeature.LYRICS)!!
            assertApplied(policy.disableOnlineFeatures())
            assertApplied(policy.enableOnlineFeatures(current))
            assertFalse(policy.isValid(beforeMaster))
            val afterMaster = policy.authorize(OnlineFeature.LYRICS)!!
            assertTrue(policy.isValid(afterMaster))

            assertApplied(policy.setFeatureEnabled(OnlineFeature.LYRICS, false))
            assertApplied(policy.setFeatureEnabled(OnlineFeature.LYRICS, true))
            assertFalse(policy.isValid(afterMaster))
            assertTrue(policy.isValid(policy.authorize(OnlineFeature.LYRICS)!!))
        }

    @Test
    fun ticketsFromAnotherPolicyAreNeverValid() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS))
        policyTest(persistence) { first ->
            first.loaded()
            val ticket = first.authorize(OnlineFeature.LYRICS)!!
            val job = SupervisorJob()
            try {
                val second = OnlineAccessPolicy(persistence, CoroutineScope(job + Dispatchers.Default))
                second.loaded()
                assertTrue(second.isAuthorized(OnlineFeature.LYRICS))
                assertFalse(second.isValid(ticket))
            } finally {
                job.cancelAndJoin()
            }
        }
    }

    @Test
    fun staleStorageEmissionsCannotRestoreSupersededConsent() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS))
        policyTest(persistence) { policy ->
            policy.loaded()
            val enabledRecord = persistence.stored
            assertApplied(policy.disableOnlineFeatures())
            assertApplied(policy.enableOnlineFeatures(current))
            assertApplied(policy.setFeatureEnabled(OnlineFeature.LYRICS, false))
            val latest = persistence.stored

            // The second publish returns only after the stale value has been processed.
            persistence.publish(enabledRecord)
            persistence.publish(latest)

            assertEquals(latest, policy.access.value.consent.record)
            assertNull(policy.authorize(OnlineFeature.LYRICS))
        }
    }

    @Test
    fun newerStorageEmissionsAreApplied() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS))
        policyTest(persistence) { policy ->
            policy.loaded()
            val ticket = policy.authorize(OnlineFeature.LYRICS)!!
            val newer = persistence.stored.copy(masterEnabled = false, revision = persistence.stored.revision + 1L)
            persistence.publish(newer)
            withTimeout(5_000) { policy.access.first { it.consent.record == newer } }
            assertFalse(policy.isValid(ticket))
            assertNull(policy.authorize(OnlineFeature.LYRICS))
        }
    }

    @Test
    fun disableRequestedDuringAPendingEnableWins() {
        val persistence = FakeOnlineConsentPersistence(
            OnlineConsentRecord(enabledFeatures = setOf(OnlineFeature.LYRICS))
        )
        policyTest(persistence) { policy ->
            policy.loaded()
            val gate = CompletableDeferred<Unit>()
            persistence.writeGate = gate
            val enabling = async(start = CoroutineStart.UNDISPATCHED) { policy.enableOnlineFeatures(current) }
            val disabling = async(start = CoroutineStart.UNDISPATCHED) { policy.disableOnlineFeatures() }
            assertNull(policy.authorize(OnlineFeature.LYRICS))
            gate.complete(Unit)
            listOf(enabling, disabling).awaitAll().forEach(::assertApplied)

            assertFalse(persistence.stored.masterEnabled)
            assertTrue(policy.access.value.masterRevocationPending)
            assertNull(policy.authorize(OnlineFeature.LYRICS))
        }
    }

    @Test
    fun enableRequestedDuringAPendingDisableWins() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS))
        policyTest(persistence) { policy ->
            policy.loaded()
            val old = policy.authorize(OnlineFeature.LYRICS)!!
            val gate = CompletableDeferred<Unit>()
            persistence.writeGate = gate
            val disabling = async(start = CoroutineStart.UNDISPATCHED) { policy.disableOnlineFeatures() }
            val enabling = async(start = CoroutineStart.UNDISPATCHED) { policy.enableOnlineFeatures(current) }
            assertNull("Re-enabling is not effective until it is persisted", policy.authorize(OnlineFeature.LYRICS))
            gate.complete(Unit)
            listOf(disabling, enabling).awaitAll().forEach(::assertApplied)

            assertTrue(persistence.stored.masterEnabled)
            assertFalse(policy.isValid(old))
            assertNotNull(policy.authorize(OnlineFeature.LYRICS))
        }
    }

    @Test
    fun failedEnableLeavesAccessDenied() {
        val persistence = FakeOnlineConsentPersistence(OnlineConsentRecord(enabledFeatures = setOf(OnlineFeature.LYRICS)))
        policyTest(persistence) { policy ->
            policy.loaded()
            persistence.nextWriteFailure = IOException("disk full")
            assertTrue(policy.enableOnlineFeatures(current) is OnlineConsentUpdateResult.Failed)
            assertFalse(persistence.stored.masterEnabled)
            assertNull(policy.authorize(OnlineFeature.LYRICS))
        }
    }

    @Test
    fun failedRevocationStaysRevokedUntilExplicitlyReenabled() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS))
        policyTest(persistence) { policy ->
            policy.loaded()
            val ticket = policy.authorize(OnlineFeature.LYRICS)!!
            persistence.nextWriteFailure = IOException("disk full")
            assertTrue(policy.disableOnlineFeatures() is OnlineConsentUpdateResult.Failed)

            assertTrue("Documented limitation: stored consent is unchanged", persistence.stored.masterEnabled)
            assertNull(policy.authorize(OnlineFeature.LYRICS))
            assertApplied(policy.setUnmeteredOnly(true))
            assertNull("Unrelated writes must not restore access", policy.authorize(OnlineFeature.LYRICS))

            assertApplied(policy.enableOnlineFeatures(current))
            assertFalse(policy.isValid(ticket))
            assertNotNull(policy.authorize(OnlineFeature.LYRICS))
        }
    }

    @Test
    fun loadFailureDeniesAndRequiresExplicitReenabling() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS))
        persistence.loadFailure = IOException("unreadable")
        policyTest(persistence) { policy ->
            val state = policy.loaded()
            assertEquals(OnlineConsentLoadStatus.FAILED, state.consent.loadStatus)
            assertNull(policy.authorize(OnlineFeature.LYRICS))

            assertApplied(policy.setUnmeteredOnly(true))
            assertTrue(policy.access.value.consent.isLoaded)
            assertNull("A later write must not silently restore access", policy.authorize(OnlineFeature.LYRICS))

            assertApplied(policy.enableOnlineFeatures(current))
            assertNotNull(policy.authorize(OnlineFeature.LYRICS))
        }
    }

    @Test
    fun resetRevokesImmediatelyAndRequiresFreshConsentForEveryFeature() {
        val all = OnlineFeature.entries.toTypedArray()
        val persistence = FakeOnlineConsentPersistence(consented(*all).copy(unmeteredOnly = true, revision = 7L))
        policyTest(persistence) { policy ->
            policy.loaded()
            val tickets = OnlineFeature.entries.map { policy.authorize(it)!! }
            val gate = CompletableDeferred<Unit>()
            persistence.writeGate = gate
            val resetting = async(start = CoroutineStart.UNDISPATCHED) { policy.resetConsent() }
            tickets.forEach { assertFalse(policy.isValid(it)) }
            assertTrue(policy.access.value.authorizedFeatures.isEmpty())
            gate.complete(Unit)
            assertApplied(resetting.await())

            assertEquals(OnlineConsentRecord(revision = 8L), persistence.stored)
            assertApplied(policy.enableOnlineFeatures(current))
            assertNull(policy.authorize(OnlineFeature.LYRICS))
            assertApplied(policy.setFeatureEnabled(OnlineFeature.LYRICS, true))
            assertNotNull(policy.authorize(OnlineFeature.LYRICS))
            tickets.forEach { assertFalse(policy.isValid(it)) }
        }
    }

    @Test
    fun unmeteredPreferencePersistsWithoutAffectingAuthorization() {
        val persistence = FakeOnlineConsentPersistence(consented(OnlineFeature.LYRICS))
        policyTest(persistence) { policy ->
            policy.loaded()
            assertFalse(policy.access.value.consent.record.unmeteredOnly)
            val ticket = policy.authorize(OnlineFeature.LYRICS)!!
            assertApplied(policy.setUnmeteredOnly(true))
            assertTrue(persistence.stored.unmeteredOnly)
            assertTrue(policy.access.value.consent.record.unmeteredOnly)
            assertTrue(policy.isValid(ticket))
        }
    }

    @Test
    fun revocationAfterConcurrentAuthorizationInvalidatesEveryIssuedTicket() {
        val persistence = FakeOnlineConsentPersistence(consented(*OnlineFeature.entries.toTypedArray()))
        policyTest(persistence) { policy ->
            policy.loaded()
            val issued = java.util.concurrent.ConcurrentLinkedQueue<OnlineAuthorizationTicket>()
            val workers = (0 until 8).map { worker ->
                launch(Dispatchers.Default) {
                    repeat(500) { iteration ->
                        val feature = OnlineFeature.entries[(worker + iteration) % OnlineFeature.entries.size]
                        policy.authorize(feature)?.let(issued::add)
                        if (iteration % 50 == 0) {
                            policy.setFeatureEnabled(feature, false)
                            policy.setFeatureEnabled(feature, true)
                        }
                    }
                }
            }
            workers.forEach { it.join() }
            assertApplied(policy.disableOnlineFeatures())
            assertTrue(issued.isNotEmpty())
            assertTrue(issued.none(policy::isValid))
            assertTrue(policy.access.value.authorizedFeatures.isEmpty())
        }
    }

    @Test
    fun loadingPerformsNoWritesAndEachChangeAdvancesTheRevision() {
        val persistence = FakeOnlineConsentPersistence()
        policyTest(persistence) { policy ->
            policy.loaded()
            assertEquals(0, persistence.writeCount)
            assertApplied(policy.enableOnlineFeatures(current))
            assertApplied(policy.setFeatureEnabled(OnlineFeature.ALBUM_ARTWORK, true))
            assertEquals(2, persistence.writeCount)
            assertEquals(2L, persistence.stored.revision)
        }
    }
}
