package io.github.rsgarrido.sazanami.online

import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.rsgarrido.sazanami.data.PlayerTheme
import io.github.rsgarrido.sazanami.data.preferences.AppPreferencesRepository
import io.github.rsgarrido.sazanami.data.preferences.AppPreferencesState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OnlineConsentPersistenceTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val createdFiles = mutableListOf<String>()
    private val current = OnlineDisclosure.CURRENT_VERSION

    @After fun deleteTestStores() {
        createdFiles.forEach {
            context.preferencesDataStoreFile(it).delete()
            revocationDirectory(it).deleteRecursively()
        }
    }

    /** Each test store gets its own journal, never the application's. */
    private fun revocationName(fileName: String) = fileName.removeSuffix(".preferences_pb") + "_revocations"

    private fun revocationDirectory(fileName: String): File =
        FileOnlineRevocationJournal.directory(context, revocationName(fileName))

    private fun uniqueFile(prefix: String) =
        "${prefix}_${System.nanoTime()}.preferences_pb".also(createdFiles::add)

    private suspend fun <T> withPolicy(fileName: String, block: suspend (OnlineAccessPolicy) -> T): T {
        val job: Job = SupervisorJob()
        try {
            val policy = OnlineAccessPolicy.create(
                context, CoroutineScope(job + Dispatchers.IO), fileName, revocationName(fileName)
            )
            assertEquals(OnlineConsentLoadStatus.LOADED,
                withTimeout(5_000) { policy.awaitLoadAttempt() }.consent.loadStatus)
            return block(policy)
        } finally {
            job.cancelAndJoin()
        }
    }

    private fun assertApplied(result: OnlineConsentUpdateResult) =
        assertTrue("Expected the write to be applied: $result", result is OnlineConsentUpdateResult.Applied)

    @Test fun freshAndUpgradedInstallationsStartDenied() = runBlocking {
        val appFile = uniqueFile("online_upgrade_app")
        val appJob = SupervisorJob()
        try {
            // An existing installation with general preferences but no online consent file.
            val app = AppPreferencesRepository.create(context, CoroutineScope(appJob + Dispatchers.IO),
                appFile, legacyStores = emptyList())
            withTimeout(5_000) { app.awaitLoadedState() }
            app.setSelectedPlayerTheme(PlayerTheme.RETRO_RACK)
        } finally { appJob.cancelAndJoin() }

        withPolicy(uniqueFile("online_fresh")) { policy ->
            val state = policy.access.value
            assertEquals(OnlineConsentRecord(), state.consent.record)
            assertTrue(state.authorizedFeatures.isEmpty())
            OnlineFeature.entries.forEach { assertNull(policy.authorize(it)) }
        }
    }

    @Test fun consentPersistsAcrossRestartsAndRevocationIsImmediate() = runBlocking {
        val fileName = uniqueFile("online_restart")
        withPolicy(fileName) { policy ->
            assertApplied(policy.enableOnlineFeatures(current))
            assertApplied(policy.setFeatureEnabled(OnlineFeature.LYRICS, true))
            assertApplied(policy.setUnmeteredOnly(true))
            assertNotNull(policy.authorize(OnlineFeature.LYRICS))
        }

        withPolicy(fileName) { policy ->
            val record = policy.access.value.consent.record
            assertTrue(record.masterEnabled)
            assertEquals(setOf(OnlineFeature.LYRICS), record.enabledFeatures)
            assertEquals(current, record.acknowledgedDisclosureVersion)
            assertTrue(record.unmeteredOnly)
            val ticket = policy.authorize(OnlineFeature.LYRICS)!!
            assertNull(policy.authorize(OnlineFeature.METADATA))

            val disabling = async(start = CoroutineStart.UNDISPATCHED) { policy.disableOnlineFeatures() }
            assertFalse("Revocation must precede asynchronous persistence", policy.isValid(ticket))
            assertNull(policy.authorize(OnlineFeature.LYRICS))
            assertApplied(disabling.await())

            assertApplied(policy.enableOnlineFeatures(current))
            assertFalse(policy.isValid(ticket))
            assertNotNull(policy.authorize(OnlineFeature.LYRICS))
            assertApplied(policy.setFeatureEnabled(OnlineFeature.LYRICS, false))
        }

        withPolicy(fileName) { policy ->
            val record = policy.access.value.consent.record
            assertTrue(record.masterEnabled)
            assertTrue(record.enabledFeatures.isEmpty())
            assertNull(policy.authorize(OnlineFeature.LYRICS))
        }
    }

    @Test fun whichDisclosureOfACategoryWasAcceptedPersistsAcrossRestarts() = runBlocking {
        val fileName = uniqueFile("online_category_disclosure")
        withPolicy(fileName) { policy ->
            assertApplied(policy.enableOnlineFeatures(current))
            assertApplied(policy.setFeatureEnabled(OnlineFeature.METADATA, true))
        }
        withPolicy(fileName) { policy ->
            val state = policy.access.value
            assertEquals(OnlineFeature.METADATA.disclosureVersion, state.consent.record.acknowledgedDisclosureOf(OnlineFeature.METADATA))
            assertFalse(state.needsRenewedConsent(OnlineFeature.METADATA))
            assertNotNull(policy.authorize(OnlineFeature.METADATA))
        }
    }

    @Test fun resetPersistsDeniedDefaults() = runBlocking {
        val fileName = uniqueFile("online_reset")
        val revisionBeforeReset = withPolicy(fileName) { policy ->
            assertApplied(policy.enableOnlineFeatures(current))
            OnlineFeature.entries.forEach { assertApplied(policy.setFeatureEnabled(it, true)) }
            assertApplied(policy.resetConsent())
            assertTrue(policy.access.value.authorizedFeatures.isEmpty())
            policy.access.value.consent.record.revision
        }
        withPolicy(fileName) { policy ->
            assertEquals(OnlineConsentRecord(revision = revisionBeforeReset), policy.access.value.consent.record)
            OnlineFeature.entries.forEach { assertNull(policy.authorize(it)) }
        }
    }

    @Test fun unreadableConsentIsReplacedWithDeniedDefaults() = runBlocking {
        val fileName = uniqueFile("online_corrupt")
        context.preferencesDataStoreFile(fileName).apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(64) { 0xFF.toByte() })
        }
        withPolicy(fileName) { policy ->
            assertEquals(OnlineConsentRecord(), policy.access.value.consent.record)
            OnlineFeature.entries.forEach { assertNull(policy.authorize(it)) }
        }
    }

    @Test fun consentIsIsolatedFromGeneralPreferencesAndTheirRestore() = runBlocking {
        assertNotEquals("app_preferences.preferences_pb", DataStoreOnlineConsentPersistence.DATASTORE_FILE)
        val onlineFile = uniqueFile("online_isolation")
        val appFile = uniqueFile("online_isolation_app")
        withPolicy(onlineFile) { policy ->
            assertApplied(policy.enableOnlineFeatures(current))
            assertApplied(policy.setFeatureEnabled(OnlineFeature.ALBUM_ARTWORK, true))

            val appJob = SupervisorJob()
            try {
                val app = AppPreferencesRepository.create(context, CoroutineScope(appJob + Dispatchers.IO),
                    appFile, legacyStores = emptyList())
                withTimeout(5_000) { app.awaitLoadedState() }
                // The in-app restore path clears and rewrites general preferences only.
                app.replaceAll(AppPreferencesState(isLoaded = true))
            } finally { appJob.cancelAndJoin() }

            assertNotNull(policy.authorize(OnlineFeature.ALBUM_ARTWORK))
        }
        withPolicy(onlineFile) { policy ->
            assertNotNull(policy.authorize(OnlineFeature.ALBUM_ARTWORK))
        }
    }

    @Test fun revocationMarksAreKeptOutOfBackupsAndDeviceTransfer() {
        val production = FileOnlineRevocationJournal.directory(context)
        assertEquals(context.noBackupFilesDir.canonicalFile, production.canonicalFile.parentFile)
        assertEquals(FileOnlineRevocationJournal.DIRECTORY_NAME, production.name)
    }

    @Test fun revocationInterruptedBeforeItsConsentWriteStaysRevokedAfterRestart() = runBlocking {
        val fileName = uniqueFile("online_interrupted")
        withPolicy(fileName) { policy ->
            assertApplied(policy.enableOnlineFeatures(current))
            assertApplied(policy.setFeatureEnabled(OnlineFeature.LYRICS, true))
        }
        // As if a process died after marking a revocation but before saving it.
        FileOnlineRevocationJournal(revocationDirectory(fileName)).recordMaster()

        withPolicy(fileName) { policy ->
            assertTrue(policy.access.value.consent.record.masterEnabled)
            assertTrue(policy.access.value.masterRevocationRecorded)
            assertNull(policy.authorize(OnlineFeature.LYRICS))
            assertApplied(policy.enableOnlineFeatures(current))
            assertNotNull(policy.authorize(OnlineFeature.LYRICS))
        }
        assertEquals(OnlineRevocationMarks(), FileOnlineRevocationJournal(revocationDirectory(fileName)).read())
        withPolicy(fileName) { policy ->
            assertNotNull("Explicitly renewed consent persists", policy.authorize(OnlineFeature.LYRICS))
            assertApplied(policy.disableOnlineFeatures())
            assertEquals(OnlineRevocationMarks(), FileOnlineRevocationJournal(revocationDirectory(fileName)).read())
        }
        withPolicy(fileName) { policy ->
            assertNull(policy.authorize(OnlineFeature.LYRICS))
        }
    }
}
