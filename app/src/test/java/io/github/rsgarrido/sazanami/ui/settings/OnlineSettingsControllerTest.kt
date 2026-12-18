package io.github.rsgarrido.sazanami.ui.settings

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.online.FakeOnlineConsentPersistence
import io.github.rsgarrido.sazanami.online.FakeOnlineRevocationJournal
import io.github.rsgarrido.sazanami.online.OnlineAccessPolicy
import io.github.rsgarrido.sazanami.online.OnlineConsentLoadStatus
import io.github.rsgarrido.sazanami.online.OnlineConsentRecord
import io.github.rsgarrido.sazanami.online.OnlineDisclosure
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineRevocationJournal
import io.github.rsgarrido.sazanami.online.OnlineTemporaryData
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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

class OnlineSettingsControllerTest {
    private val current = OnlineDisclosure.CURRENT_VERSION

    private fun consented(unmeteredOnly: Boolean = false) = OnlineConsentRecord(
        masterEnabled = true,
        acknowledgedDisclosureVersion = current,
        unmeteredOnly = unmeteredOnly,
        revision = 1L
    )

    private class FakeTemporaryData(held: Boolean = false) : OnlineTemporaryData {
        @Volatile var held = held
        @Volatile var clears = 0
        @Volatile var failNextClear = false
        @Volatile var throwNextClear = false

        override fun hasData(): Boolean = held

        override suspend fun clear(): Boolean {
            clears++
            if (throwNextClear) {
                throwNextClear = false
                throw IOException("disk")
            }
            if (failNextClear) {
                failNextClear = false
                return false
            }
            held = false
            return true
        }
    }

    private class Env(
        val persistence: FakeOnlineConsentPersistence,
        val policy: OnlineAccessPolicy,
        val controller: OnlineSettingsController,
        val temporaryData: FakeTemporaryData
    ) {
        val state: OnlineSettingsUiState get() = controller.state.value
    }

    private val lyrics = OnlineFeatureSetting(
        OnlineFeature.LYRICS,
        R.string.online_settings_features_section,
        R.string.online_settings_no_features
    )

    private fun controllerTest(
        persistence: FakeOnlineConsentPersistence = FakeOnlineConsentPersistence(),
        disclosureVersion: Int = current,
        temporaryData: FakeTemporaryData = FakeTemporaryData(),
        features: List<OnlineFeatureSetting> = OnlineFeatureSettingsCatalog.available,
        awaitLoad: Boolean = true,
        journal: OnlineRevocationJournal = OnlineRevocationJournal.Unavailable,
        block: suspend CoroutineScope.(Env) -> Unit
    ) = runBlocking {
        val job = SupervisorJob()
        try {
            val scope = CoroutineScope(job + Dispatchers.Default)
            val policy = OnlineAccessPolicy(persistence, scope, disclosureVersion, journal)
            val controller = OnlineSettingsController(policy, temporaryData, features, scope)
            val env = Env(persistence, policy, controller, temporaryData)
            if (awaitLoad) eventually { env.state.loadStatus != OnlineConsentLoadStatus.LOADING }
            withTimeout(10_000) { block(env) }
        } finally {
            job.cancelAndJoin()
        }
    }

    private suspend fun eventually(condition: () -> Boolean) {
        withTimeout(5_000) { while (!condition()) delay(5) }
    }

    @Test fun onlineFeaturesAreOffByDefault() = controllerTest { env ->
        val state = env.state
        assertEquals(OnlineConsentLoadStatus.LOADED, state.loadStatus)
        assertFalse(state.onlineEnabled)
        assertFalse(state.unmeteredOnly)
        assertFalse(state.disclosureRenewalRequired)
        assertFalse(state.revocationNotSaved)
        assertTrue(state.canChangeMaster)
        assertEquals(current, state.disclosureVersion)
        assertTrue(state.features.isEmpty())
        assertEquals(0, env.persistence.writeCount)
    }

    @Test fun noFeatureCategoryIsOfferedWithoutAProvider() = controllerTest(FakeOnlineConsentPersistence(consented())) { env ->
        assertTrue(OnlineFeatureSettingsCatalog.available.isEmpty())
        assertTrue(env.state.features.isEmpty())
        env.controller.setFeatureEnabled(OnlineFeature.LYRICS, true)
        delay(50)
        assertEquals(0, env.persistence.writeCount)
        assertFalse(env.policy.isAuthorized(OnlineFeature.LYRICS))
    }

    @Test fun nothingCanBeEnabledWhileConsentIsLoading() {
        val persistence = FakeOnlineConsentPersistence()
        val gate = CompletableDeferred<Unit>()
        persistence.loadGate = gate
        controllerTest(persistence, awaitLoad = false) { env ->
            assertEquals(OnlineConsentLoadStatus.LOADING, env.state.loadStatus)
            assertFalse(env.state.canChangeMaster)
            assertFalse(env.controller.enable(current))
            gate.complete(Unit)
            eventually { env.state.loadStatus == OnlineConsentLoadStatus.LOADED }
            assertFalse(env.state.onlineEnabled)
            assertEquals(0, persistence.writeCount)
        }
    }

    @Test fun enablingRequiresTheCurrentDisclosureVersion() = controllerTest { env ->
        assertFalse(env.controller.enable(current - 1))
        assertFalse(env.controller.enable(current + 1))
        assertEquals(0, env.persistence.writeCount)
        assertFalse(env.state.onlineEnabled)

        assertTrue(env.controller.enable(current))
        eventually { env.state.onlineEnabled && env.state.masterChange == null }
        assertEquals(current, env.persistence.stored.acknowledgedDisclosureVersion)
        assertTrue(env.persistence.stored.masterEnabled)
        assertTrue("No feature category is authorized automatically", env.persistence.stored.enabledFeatures.isEmpty())
        OnlineFeature.entries.forEach { assertFalse(env.policy.isAuthorized(it)) }
    }

    @Test fun everyShownDisclosureVersionHasText() {
        assertNotNull(OnlineDisclosureContent.pointsFor(current))
        assertNull(OnlineDisclosureContent.pointsFor(0))
    }

    @Test fun validConsentIsRestoredAfterARestart() {
        val persistence = FakeOnlineConsentPersistence()
        controllerTest(persistence) { env ->
            env.controller.enable(current)
            eventually { env.state.onlineEnabled }
        }
        controllerTest(persistence) { env ->
            assertTrue(env.state.onlineEnabled)
            assertFalse(env.state.disclosureRenewalRequired)
        }
    }

    @Test fun aChangedDisclosureRequiresRenewedConsent() = controllerTest(
        FakeOnlineConsentPersistence(consented()),
        disclosureVersion = current + 1
    ) { env ->
        assertFalse(env.state.onlineEnabled)
        assertTrue(env.state.disclosureRenewalRequired)
        assertFalse("The earlier disclosure cannot be acknowledged again", env.controller.enable(current))
        assertFalse("A disclosure this build cannot show cannot be acknowledged", env.controller.enable(current + 1))
        assertEquals(0, env.persistence.writeCount)
    }

    @Test fun enableFailureLeavesOnlineFeaturesOff() = controllerTest { env ->
        env.persistence.nextWriteFailure = IOException("disk full")
        assertTrue(env.controller.enable(current))
        eventually { env.state.failure == OnlineSettingsFailure.ENABLE_FAILED && env.state.masterChange == null }
        assertFalse(env.state.onlineEnabled)
        assertFalse(env.persistence.stored.masterEnabled)

        env.controller.onScreenShown()
        eventually { env.state.failure == null }
    }

    @Test fun loadFailureKeepsOnlineFeaturesOffButAllowsExplicitConsent() {
        val persistence = FakeOnlineConsentPersistence(consented())
        persistence.loadFailure = IOException("unreadable")
        controllerTest(persistence) { env ->
            assertEquals(OnlineConsentLoadStatus.FAILED, env.state.loadStatus)
            assertFalse(env.state.onlineEnabled)
            assertTrue(env.state.canChangeMaster)
        }
    }

    @Test fun disablingRevokesBeforeItIsSaved() = controllerTest(FakeOnlineConsentPersistence(consented())) { env ->
        assertTrue(env.state.onlineEnabled)
        val gate = CompletableDeferred<Unit>()
        env.persistence.writeGate = gate

        env.controller.disable()
        assertFalse("Revocation is synchronous", env.policy.access.value.isMasterAuthorized)
        eventually { !env.state.onlineEnabled && env.state.masterChange == OnlineMasterChange.DISABLING }
        assertFalse(env.state.canChangeMaster)
        assertFalse("No new enable while the revocation is saving", env.controller.enable(current))

        gate.complete(Unit)
        eventually { env.state.masterChange == null }
        assertFalse(env.state.onlineEnabled)
        assertFalse(env.state.revocationNotSaved)
        assertFalse(env.persistence.stored.masterEnabled)
    }

    @Test fun unsavedRevocationIsReportedAndCanBeRetried() = controllerTest(FakeOnlineConsentPersistence(consented())) { env ->
        env.persistence.nextWriteFailure = IOException("disk full")
        env.controller.disable()
        eventually { env.state.revocationNotSaved }
        assertFalse("Access stays revoked in memory", env.state.onlineEnabled)
        assertFalse(env.policy.access.value.isMasterAuthorized)
        assertTrue("The stored consent is unchanged", env.persistence.stored.masterEnabled)

        env.controller.onScreenShown()
        assertTrue("The warning survives leaving the screen", env.state.revocationNotSaved)

        env.controller.disable()
        eventually { !env.state.revocationNotSaved && env.state.masterChange == null }
        assertFalse(env.persistence.stored.masterEnabled)
        assertFalse(env.state.onlineEnabled)
    }

    @Test fun durablyRecordedRevocationIsNotReportedAsAtRiskButIsNotTreatedAsSaved() {
        val journal = FakeOnlineRevocationJournal()
        controllerTest(FakeOnlineConsentPersistence(consented()), journal = journal) { env ->
            // Each write is held until the request is visible, so the waits below cannot be
            // satisfied by the state from before the request.
            val firstWrite = CompletableDeferred<Unit>()
            env.persistence.writeGate = firstWrite
            env.persistence.nextWriteFailure = IOException("disk full")
            env.controller.disable()
            eventually { env.state.masterChange == OnlineMasterChange.DISABLING }
            firstWrite.complete(Unit)
            eventually { env.state.masterChange == null }
            assertFalse(env.state.onlineEnabled)
            assertTrue("The revocation mark survives a restart", journal.master)
            assertTrue(env.policy.access.value.masterRevocationRecorded)
            assertFalse("Access cannot return after a restart, so no warning", env.state.revocationNotSaved)
            assertTrue("Stored consent was not changed", env.persistence.stored.masterEnabled)

            val retryWrite = CompletableDeferred<Unit>()
            env.persistence.writeGate = retryWrite
            env.controller.disable()
            eventually { env.state.masterChange == OnlineMasterChange.DISABLING }
            retryWrite.complete(Unit)
            eventually { env.state.masterChange == null && !env.persistence.stored.masterEnabled }
            assertFalse("A saved revocation needs no mark", journal.master)
            assertFalse(env.state.revocationNotSaved)
        }
    }

    @Test fun aPendingEnableCannotRestoreAccessAfterDisabling() = controllerTest { env ->
        val gate = CompletableDeferred<Unit>()
        env.persistence.writeGate = gate
        assertTrue(env.controller.enable(current))
        eventually { env.state.masterChange == OnlineMasterChange.ENABLING }

        env.controller.disable()
        gate.complete(Unit)
        eventually { env.state.masterChange == null && env.persistence.writeCount == 2 }
        assertFalse(env.state.onlineEnabled)
        assertFalse(env.policy.access.value.isMasterAuthorized)
        assertFalse(env.persistence.stored.masterEnabled)
        assertNull(env.state.failure)
    }

    @Test fun unmeteredOnlyIsSavedOnlyWhileOnlineFeaturesAreOn() = controllerTest { env ->
        env.controller.setUnmeteredOnly(true)
        delay(50)
        assertEquals(0, env.persistence.writeCount)
        assertFalse(env.state.unmeteredOnly)

        env.controller.enable(current)
        eventually { env.state.onlineEnabled }
        env.controller.setUnmeteredOnly(true)
        eventually { env.state.unmeteredOnly && !env.state.savingUnmetered }
        assertTrue(env.persistence.stored.unmeteredOnly)
        assertTrue("Network preference does not change authorization", env.state.onlineEnabled)

        env.controller.setUnmeteredOnly(false)
        eventually { !env.state.unmeteredOnly && !env.state.savingUnmetered }
        assertFalse(env.persistence.stored.unmeteredOnly)
    }

    @Test fun unmeteredOnlyFailureKeepsTheStoredValue() = controllerTest(FakeOnlineConsentPersistence(consented())) { env ->
        env.persistence.nextWriteFailure = IOException("disk full")
        env.controller.setUnmeteredOnly(true)
        eventually { env.state.failure == OnlineSettingsFailure.NETWORK_NOT_SAVED && !env.state.savingUnmetered }
        assertFalse(env.state.unmeteredOnly)
        assertFalse(env.persistence.stored.unmeteredOnly)
    }

    @Test fun storedUnmeteredOnlyIsReflected() = controllerTest(FakeOnlineConsentPersistence(consented(unmeteredOnly = true))) { env ->
        assertTrue(env.state.unmeteredOnly)
    }

    @Test fun listedFeatureCategoriesFollowTheirAuthorization() = controllerTest(
        FakeOnlineConsentPersistence(consented()),
        features = listOf(lyrics)
    ) { env ->
        assertEquals(listOf(lyrics), env.state.features.map { it.setting })
        assertFalse(env.state.features.single().enabled)

        env.controller.setFeatureEnabled(OnlineFeature.ARTIST_PICTURES, true)
        env.controller.setFeatureEnabled(OnlineFeature.LYRICS, true)
        eventually { env.state.features.single().let { it.enabled && !it.saving } }
        assertFalse("Unlisted categories are never enabled", env.policy.isAuthorized(OnlineFeature.ARTIST_PICTURES))

        // The controller state is derived asynchronously, so hold the write until the request is
        // visible; otherwise the earlier "not saving" state could satisfy the wait below.
        val gate = CompletableDeferred<Unit>()
        env.persistence.writeGate = gate
        env.controller.setFeatureEnabled(OnlineFeature.LYRICS, false)
        assertFalse("Revocation is synchronous", env.policy.isAuthorized(OnlineFeature.LYRICS))
        eventually { env.state.features.single().let { !it.enabled && it.saving } }
        gate.complete(Unit)
        eventually { !env.state.features.single().saving }
        assertFalse(OnlineFeature.LYRICS in env.persistence.stored.enabledFeatures)
    }

    @Test fun temporaryDataIsHiddenWhenThereIsNone() = controllerTest { env ->
        env.controller.onScreenShown()
        delay(50)
        assertFalse(env.state.showTemporaryData)
        assertEquals(0, env.temporaryData.clears)
    }

    @Test fun temporaryDataCanBeCleared() = controllerTest(temporaryData = FakeTemporaryData(held = true)) { env ->
        env.controller.onScreenShown()
        eventually { env.state.hasTemporaryData }

        env.controller.clearTemporaryData()
        eventually { env.state.temporaryDataResult == OnlineTemporaryDataResult.CLEARED }
        assertFalse(env.state.hasTemporaryData)
        assertFalse(env.state.clearingTemporaryData)
        assertEquals(1, env.temporaryData.clears)
        assertEquals("Clearing never changes consent", 0, env.persistence.writeCount)

        env.controller.onScreenShown()
        eventually { !env.state.showTemporaryData }
    }

    @Test fun temporaryDataCleanupFailuresAreReported() = controllerTest(temporaryData = FakeTemporaryData(held = true)) { env ->
        env.controller.onScreenShown()
        env.temporaryData.failNextClear = true
        env.controller.clearTemporaryData()
        eventually { env.state.temporaryDataResult == OnlineTemporaryDataResult.FAILED }
        assertTrue(env.state.showTemporaryData)

        env.temporaryData.held = true
        env.temporaryData.throwNextClear = true
        env.controller.clearTemporaryData()
        eventually { env.temporaryData.clears == 2 && !env.state.clearingTemporaryData }
        assertEquals(OnlineTemporaryDataResult.FAILED, env.state.temporaryDataResult)

        env.controller.clearTemporaryData()
        eventually { env.state.temporaryDataResult == OnlineTemporaryDataResult.CLEARED }
    }
}
