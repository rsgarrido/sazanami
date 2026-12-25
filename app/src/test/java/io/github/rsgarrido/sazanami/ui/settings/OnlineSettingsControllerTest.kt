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
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFeatureAvailability
import io.github.rsgarrido.sazanami.online.artistpictures.OnlineArtistPicturesFeatureAvailability
import io.github.rsgarrido.sazanami.online.currentDisclosuresOf
import io.github.rsgarrido.sazanami.online.lyricsearch.FakeOnlineLyricsSource
import io.github.rsgarrido.sazanami.online.lyricsearch.LrclibLyricsSource
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFeatureAvailability
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFeatureAvailability
import java.io.IOException
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineSettingsControllerTest {
    private val current = OnlineDisclosure.CURRENT_VERSION

    /** The catalog for [lyrics] alone, whatever else this build has. */
    private fun lyricsOnly(lyrics: OnlineLyricsFeatureAvailability) =
        OnlineFeatureSettingsCatalog.available(
            lyrics, OnlineArtistPicturesFeatureAvailability.Unavailable, OnlineAlbumArtworkFeatureAvailability.Unavailable,
            OnlineMetadataFeatureAvailability.Unavailable
        )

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
        @Volatile var clearGate: CompletableDeferred<Unit>? = null

        override fun hasData(): Boolean = held

        override suspend fun clear(): Boolean {
            clearGate?.await()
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
        val temporaryData: FakeTemporaryData,
        private val controllerJob: Job
    ) {
        // The state-sharing coroutine started with the controller; every other child is a request.
        private val baselineChildren = controllerJob.children.count()

        val state: OnlineSettingsUiState get() = controller.state.value

        /**
         * Controller requests whose coroutines have not finished. A request's coroutine finishes
         * only after it has recorded its outcome, so a drop here means that has happened.
         */
        val requestsInFlight: Int get() = controllerJob.children.count() - baselineChildren
    }

    private val lyrics = OnlineFeatureSetting(
        OnlineFeature.LYRICS,
        R.string.online_settings_features_section,
        R.string.online_settings_no_features
    )

    private val artistPictures = OnlineFeatureSetting(
        OnlineFeature.ARTIST_PICTURES,
        R.string.online_settings_features_section,
        R.string.online_settings_no_features
    )

    private fun controllerTest(
        persistence: FakeOnlineConsentPersistence = FakeOnlineConsentPersistence(),
        disclosureVersion: Int = current,
        temporaryData: FakeTemporaryData = FakeTemporaryData(),
        // Independent of the build type the tests run under: debug builds list synthetic lyrics.
        features: List<OnlineFeatureSetting> = lyricsOnly(OnlineLyricsFeatureAvailability.Unavailable),
        awaitLoad: Boolean = true,
        journal: OnlineRevocationJournal = OnlineRevocationJournal.Unavailable,
        block: suspend CoroutineScope.(Env) -> Unit
    ) = runBlocking {
        val job = SupervisorJob()
        // Like the main thread in the app, one thread runs the controller, so its state follows
        // policy and request changes in the order they were made. On a thread pool, a request's
        // completion could be combined with access state from before the policy applied its write.
        val controllerDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try {
            val scope = CoroutineScope(job + Dispatchers.Default)
            val policy = OnlineAccessPolicy(persistence, scope, disclosureVersion, journal)
            val controllerJob = Job(job)
            val controller = OnlineSettingsController(
                policy,
                temporaryData,
                features,
                CoroutineScope(controllerJob + controllerDispatcher)
            )
            val env = Env(persistence, policy, controller, temporaryData, controllerJob)
            if (awaitLoad) eventually { env.state.loadStatus != OnlineConsentLoadStatus.LOADING }
            withTimeout(10_000) { block(env) }
        } finally {
            try {
                job.cancelAndJoin()
            } finally {
                controllerDispatcher.close()
            }
        }
    }

    private suspend fun eventually(condition: () -> Boolean) {
        withTimeout(5_000) { while (!condition()) delay(5) }
    }

    /**
     * Waits for a controller state matching [predicate] and returns that snapshot, so assertions
     * read the state the wait accepted. The state is derived asynchronously: a predicate must only
     * match once the awaited operation has finished, which is why requests are first seen in
     * progress (their writes held by a gate) before their completion is awaited.
     */
    private suspend fun Env.awaitState(
        description: String,
        predicate: (OnlineSettingsUiState) -> Boolean
    ): OnlineSettingsUiState = withTimeoutOrNull(5_000) {
        var current = state
        while (!predicate(current)) {
            delay(5)
            current = state
        }
        current
    } ?: throw AssertionError("Timed out waiting for $description; last state: $state")

    /**
     * Returns a state derived from request bookkeeping recorded after everything recorded so far.
     * A held temporary-data cleanup is the marker: it changes neither saving flags nor failures,
     * and only a state computed after it started can show it running. The marker is finished
     * before returning so it can be used again.
     */
    private suspend fun Env.stateAfterRecordedRequests(description: String): OnlineSettingsUiState {
        val gate = CompletableDeferred<Unit>()
        temporaryData.clearGate = gate
        controller.clearTemporaryData()
        val marked = awaitState(description) { it.clearingTemporaryData }
        gate.complete(Unit)
        awaitState("the marker to finish") { !it.clearingTemporaryData }
        temporaryData.clearGate = null
        return marked
    }

    private fun OnlineSettingsUiState.feature(feature: OnlineFeature) =
        features.single { it.setting.feature == feature }

    private fun consentedWith(vararg features: OnlineFeature) = consented().copy(
        enabledFeatures = features.toSet(),
        acknowledgedFeatureDisclosures = currentDisclosuresOf(features.asIterable())
    )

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
        assertTrue(lyricsOnly(OnlineLyricsFeatureAvailability.Unavailable).isEmpty())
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

    @Test fun lyricsAreListedOnlyWhereTheyAreAvailableAndAlwaysWithTheirDisclosure() {
        // Release builds: the provider is not approved and no development source exists.
        assertTrue(lyricsOnly(OnlineLyricsFeatureAvailability.decide(false, null)).isEmpty())
        // A development hook can never route to a real provider: only a synthetic source is accepted.
        assertTrue(lyricsOnly(
            OnlineLyricsFeatureAvailability.decide(false, FakeOnlineLyricsSource(synthetic = false))).isEmpty())
        assertTrue(lyricsOnly(
            OnlineLyricsFeatureAvailability.decide(false, FakeOnlineLyricsSource(providerId = "lrclib"))).isEmpty())
        assertFalse(OnlineLyricsFeatureAvailability.PROVIDER_APPROVED_FOR_RELEASE)

        val synthetic = lyricsOnly(
            OnlineLyricsFeatureAvailability.decide(false, FakeOnlineLyricsSource(notice = R.string.online_settings_no_features))
        ).single()
        assertEquals(OnlineFeature.LYRICS, synthetic.feature)
        assertEquals(R.string.online_settings_lyrics, synthetic.titleRes)
        assertEquals(OnlineLyricsDisclosure.content, synthetic.disclosure)
        assertEquals(R.string.online_settings_no_features, synthetic.developmentNoticeRes)

        // Once approved, the real provider is listed with the same disclosure and no development notice.
        val approved = OnlineLyricsFeatureAvailability.decide(true, FakeOnlineLyricsSource())
        assertSame(LrclibLyricsSource, approved.sourceOrNull)
        val real = lyricsOnly(approved).single()
        assertEquals(OnlineLyricsDisclosure.content, real.disclosure)
        assertNull(real.developmentNoticeRes)
        assertTrue(OnlineLyricsDisclosure.content.points.isNotEmpty())
        // The provider's policy is linked for the user's browser, never fetched by the app.
        assertEquals(SettingsLinks.LRCLIB_PRIVACY, OnlineLyricsDisclosure.content.privacyPolicy?.url)
        assertEquals(R.string.online_lyrics_privacy_policy_link, OnlineLyricsDisclosure.content.privacyPolicy?.labelRes)
        assertEquals(listOf(OnlineLyricsDisclosure.content.privacyPolicy), OnlineLyricsDisclosure.content.privacyPolicies)
    }

    @Test fun artistPicturesAreListedOnlyWhereTheyAreAvailableAndAlwaysWithTheirDisclosure() {
        val none = OnlineLyricsFeatureAvailability.Unavailable
        fun listed(artistPictures: OnlineArtistPicturesFeatureAvailability) =
            OnlineFeatureSettingsCatalog.available(
                none, artistPictures, OnlineAlbumArtworkFeatureAvailability.Unavailable, OnlineMetadataFeatureAvailability.Unavailable
            )
        // Release and benchmark builds: not approved, and no development source.
        assertTrue(listed(OnlineArtistPicturesFeatureAvailability.decide(false, null)).isEmpty())
        assertFalse(OnlineArtistPicturesFeatureAvailability.PROVIDER_APPROVED_FOR_RELEASE)

        // Debug builds: the synthetic source, listed with its development notice.
        val synthetic = listed(OnlineArtistPicturesFeatureAvailability.current).singleOrNull()
        if (OnlineArtistPicturesFeatureAvailability.current.sourceOrNull != null) {
            assertNotNull(synthetic)
            assertEquals(OnlineFeature.ARTIST_PICTURES, synthetic!!.feature)
            assertEquals(R.string.online_settings_artist_pictures, synthetic.titleRes)
            assertEquals(OnlineArtistPicturesDisclosure.content, synthetic.disclosure)
            assertNotNull("Synthetic results are always marked as such", synthetic.developmentNoticeRes)
        } else {
            assertNull(synthetic)
        }

        // Both providers' privacy policies are linked for the user's browser, never fetched.
        val disclosure = OnlineArtistPicturesDisclosure.content
        assertEquals(listOf(SettingsLinks.METABRAINZ_PRIVACY, SettingsLinks.WIKIMEDIA_PRIVACY), disclosure.privacyPolicies.map { it.url })
        assertTrue(disclosure.points.isNotEmpty())
        assertTrue(disclosure.privacyPolicies.all { it.url.startsWith("https://") })
    }

    @Test fun albumArtworkIsListedOnlyWhereItIsAvailableAndAlwaysWithItsDisclosure() {
        fun listed(albumArtwork: OnlineAlbumArtworkFeatureAvailability) = OnlineFeatureSettingsCatalog.available(
            OnlineLyricsFeatureAvailability.Unavailable, OnlineArtistPicturesFeatureAvailability.Unavailable, albumArtwork,
            OnlineMetadataFeatureAvailability.Unavailable
        )
        // Release and benchmark builds: not approved, and no development source.
        assertTrue(listed(OnlineAlbumArtworkFeatureAvailability.decide(false, null)).isEmpty())
        assertFalse(OnlineAlbumArtworkFeatureAvailability.PROVIDER_APPROVED_FOR_RELEASE)

        // Debug builds: the synthetic source, listed with its development notice.
        val synthetic = listed(OnlineAlbumArtworkFeatureAvailability.current).singleOrNull()
        assertEquals(OnlineAlbumArtworkFeatureAvailability.current.sourceOrNull != null, synthetic != null)
        synthetic?.let {
            assertEquals(OnlineFeature.ALBUM_ARTWORK, it.feature)
            assertEquals(OnlineAlbumArtworkDisclosure.content, it.disclosure)
            assertNotNull("Synthetic results are always marked as such", it.developmentNoticeRes)
        }

        // What is sent, and to whom, is part of what is agreed to; the policies open in the browser.
        val disclosure = OnlineAlbumArtworkDisclosure.content
        assertTrue(R.string.online_album_artwork_disclosure_providers in disclosure.points)
        assertTrue(R.string.online_album_artwork_disclosure_sent in disclosure.points)
        assertTrue(R.string.online_album_artwork_disclosure_rights in disclosure.points)
        assertEquals(
            listOf(SettingsLinks.METABRAINZ_PRIVACY, SettingsLinks.INTERNET_ARCHIVE_PRIVACY),
            disclosure.privacyPolicies.map { it.url }
        )
    }

    @Test fun metadataIsListedOnlyWhereItIsAvailableAndAlwaysWithItsDisclosure() {
        fun listed(metadata: OnlineMetadataFeatureAvailability) = OnlineFeatureSettingsCatalog.available(
            OnlineLyricsFeatureAvailability.Unavailable, OnlineArtistPicturesFeatureAvailability.Unavailable,
            OnlineAlbumArtworkFeatureAvailability.Unavailable, metadata
        )
        // Release and benchmark builds: not approved, and no development source.
        assertTrue(listed(OnlineMetadataFeatureAvailability.decide(false, null)).isEmpty())
        assertFalse(OnlineMetadataFeatureAvailability.PROVIDER_APPROVED_FOR_RELEASE)

        // Debug builds: the synthetic source, listed with its development notice.
        val synthetic = listed(OnlineMetadataFeatureAvailability.current).singleOrNull()
        assertEquals(OnlineMetadataFeatureAvailability.current.sourceOrNull != null, synthetic != null)
        synthetic?.let {
            assertEquals(OnlineFeature.METADATA, it.feature)
            assertEquals(OnlineMetadataDisclosure.content, it.disclosure)
            assertNotNull("Synthetic results are always marked as such", it.developmentNoticeRes)
        }

        // What is sent, to whom and when is part of what is agreed to, and that files change only when confirmed.
        val disclosure = OnlineMetadataDisclosure.content
        listOf(
            R.string.online_metadata_disclosure_provider, R.string.online_metadata_disclosure_user_initiated,
            R.string.online_metadata_disclosure_sent, R.string.online_metadata_disclosure_not_uploaded,
            R.string.online_metadata_disclosure_albums, R.string.online_metadata_disclosure_files
        ).forEach { assertTrue(it in disclosure.points) }
        assertEquals(listOf(SettingsLinks.METABRAINZ_PRIVACY), disclosure.privacyPolicies.map { it.url })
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
        val saving = env.awaitState("the revocation to be saving") {
            !it.onlineEnabled && it.masterChange == OnlineMasterChange.DISABLING
        }
        assertFalse(saving.canChangeMaster)
        assertFalse("No new enable while the revocation is saving", env.controller.enable(current))

        gate.complete(Unit)
        // Only this request can finish after it was seen saving. Until the access state from
        // after the write is combined with it, the state would still show an unsaved revocation.
        env.awaitState("the saved revocation without a warning") {
            it.masterChange == null && !it.onlineEnabled && !it.revocationNotSaved
        }
        assertFalse(env.persistence.stored.masterEnabled)
        assertFalse(env.policy.access.value.consent.record.masterEnabled)
        assertFalse(env.policy.access.value.isMasterAuthorized)
    }

    @Test fun unsavedRevocationIsReportedAndCanBeRetried() = controllerTest(FakeOnlineConsentPersistence(consented())) { env ->
        val gate = CompletableDeferred<Unit>()
        env.persistence.writeGate = gate
        env.persistence.nextWriteFailure = IOException("disk full")
        env.controller.disable()
        assertFalse("Revocation is synchronous", env.policy.access.value.isMasterAuthorized)
        val saving = env.awaitState("the revocation to be saving") {
            !it.onlineEnabled && it.masterChange == OnlineMasterChange.DISABLING
        }
        assertFalse("No warning while the revocation is saving", saving.revocationNotSaved)
        gate.complete(Unit)
        val unsaved = env.awaitState("the unsaved revocation warning") {
            it.masterChange == null && it.revocationNotSaved
        }
        assertFalse("Access stays revoked in memory", unsaved.onlineEnabled)
        assertNull("The write was attempted", env.persistence.nextWriteFailure)
        assertFalse(env.policy.access.value.isMasterAuthorized)
        assertTrue("The stored consent is unchanged", env.persistence.stored.masterEnabled)

        // Temporary data makes the return to the screen observable.
        env.temporaryData.held = true
        env.controller.onScreenShown()
        val shownAgain = env.awaitState("the screen to be shown again") { it.hasTemporaryData }
        assertTrue("The warning survives leaving the screen", shownAgain.revocationNotSaved)

        val retryGate = CompletableDeferred<Unit>()
        env.persistence.writeGate = retryGate
        env.controller.disable()
        env.awaitState("the retry to be saving") {
            it.masterChange == OnlineMasterChange.DISABLING && !it.revocationNotSaved
        }
        retryGate.complete(Unit)
        val saved = env.awaitState("the saved retry without a warning") {
            it.masterChange == null && !it.revocationNotSaved
        }
        assertFalse(saved.onlineEnabled)
        assertFalse(env.persistence.stored.masterEnabled)
        assertFalse(env.policy.access.value.consent.record.masterEnabled)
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
            assertFalse("Revocation is synchronous", env.policy.access.value.isMasterAuthorized)
            env.awaitState("the revocation to be saving") {
                !it.onlineEnabled && it.masterChange == OnlineMasterChange.DISABLING
            }
            firstWrite.complete(Unit)
            // A finished request with access state from before the mark was recorded would show
            // the warning; access cannot return after a restart, so the settled state shows none.
            val failed = env.awaitState("the recorded revocation without a warning") {
                it.masterChange == null && !it.revocationNotSaved
            }
            assertFalse(failed.onlineEnabled)
            assertNull("The write was attempted", env.persistence.nextWriteFailure)
            assertTrue("The revocation mark survives a restart", journal.master)
            assertTrue(env.policy.access.value.masterRevocationRecorded)
            assertTrue("Stored consent was not changed", env.persistence.stored.masterEnabled)

            val retryWrite = CompletableDeferred<Unit>()
            env.persistence.writeGate = retryWrite
            env.controller.disable()
            env.awaitState("the retry to be saving") { it.masterChange == OnlineMasterChange.DISABLING }
            retryWrite.complete(Unit)
            val saved = env.awaitState("the saved retry") { it.masterChange == null }
            // The request finished only after the policy saved consent and removed the mark.
            assertFalse(saved.revocationNotSaved)
            assertFalse(env.persistence.stored.masterEnabled)
            assertFalse("A saved revocation needs no mark", journal.master)
            assertFalse(env.policy.access.value.masterRevocationRecorded)
        }
    }

    @Test fun aPendingEnableCannotRestoreAccessAfterDisabling() = controllerTest { env ->
        val gate = CompletableDeferred<Unit>()
        env.persistence.writeGate = gate
        assertTrue(env.controller.enable(current))
        env.awaitState("the enable to be saving") { it.masterChange == OnlineMasterChange.ENABLING }

        env.controller.disable()
        assertFalse("Revocation is synchronous", env.policy.access.value.isMasterAuthorized)
        gate.complete(Unit)
        // The superseded enable cannot finish the master change; only the revocation can.
        val settled = env.awaitState("the revocation to finish") { it.masterChange == null }
        assertEquals(2, env.persistence.writeCount)
        assertFalse(settled.onlineEnabled)
        assertNull(settled.failure)
        assertFalse(env.policy.access.value.isMasterAuthorized)
        assertFalse(env.persistence.stored.masterEnabled)
    }

    @Test fun unmeteredOnlyIsSavedOnlyWhileOnlineFeaturesAreOn() = controllerTest { env ->
        env.controller.setUnmeteredOnly(true)
        delay(50)
        assertEquals(0, env.persistence.writeCount)
        assertFalse(env.state.unmeteredOnly)

        env.controller.enable(current)
        eventually { env.state.onlineEnabled }

        // A second change is ignored while one is saving, so each must be seen to finish: held
        // writes make the saving state observable first.
        val restrict = CompletableDeferred<Unit>()
        env.persistence.writeGate = restrict
        env.controller.setUnmeteredOnly(true)
        env.awaitState("the network preference to be saving") { it.savingUnmetered }
        restrict.complete(Unit)
        // Settled only once the finished request is combined with the access state after the write.
        val restricted = env.awaitState("the saved network preference") { !it.savingUnmetered && it.unmeteredOnly }
        assertTrue(env.persistence.stored.unmeteredOnly)
        assertTrue("Network preference does not change authorization", restricted.onlineEnabled)

        val allow = CompletableDeferred<Unit>()
        env.persistence.writeGate = allow
        env.controller.setUnmeteredOnly(false)
        env.awaitState("the network preference to be saving again") { it.savingUnmetered }
        allow.complete(Unit)
        env.awaitState("the saved network preference") { !it.savingUnmetered && !it.unmeteredOnly }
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

        // Each write is held until its request is seen saving, so "not saving" afterwards means
        // that request finished rather than describing the state from before it.
        val grant = CompletableDeferred<Unit>()
        env.persistence.writeGate = grant
        env.controller.setFeatureEnabled(OnlineFeature.ARTIST_PICTURES, true)
        env.controller.setFeatureEnabled(OnlineFeature.LYRICS, true)
        env.awaitState("the category to be saving") { state -> state.features.single().let { !it.enabled && it.saving } }
        grant.complete(Unit)
        env.awaitState("the saved category") { state -> state.features.single().let { it.enabled && !it.saving } }
        assertTrue(OnlineFeature.LYRICS in env.persistence.stored.enabledFeatures)
        assertFalse("Unlisted categories are never enabled", env.policy.isAuthorized(OnlineFeature.ARTIST_PICTURES))
        assertFalse(OnlineFeature.ARTIST_PICTURES in env.persistence.stored.enabledFeatures)

        val revoke = CompletableDeferred<Unit>()
        env.persistence.writeGate = revoke
        env.controller.setFeatureEnabled(OnlineFeature.LYRICS, false)
        assertFalse("Revocation is synchronous", env.policy.isAuthorized(OnlineFeature.LYRICS))
        env.awaitState("the revocation to be saving") { state -> state.features.single().let { !it.enabled && it.saving } }
        revoke.complete(Unit)
        val revoked = env.awaitState("the saved revocation") { !it.features.single().saving }
        assertFalse(revoked.features.single().enabled)
        assertFalse(OnlineFeature.LYRICS in env.persistence.stored.enabledFeatures)
        assertFalse(env.policy.isAuthorized(OnlineFeature.LYRICS))
    }

    @Test fun aCategoryThatDoesMoreThanWasAgreedToIsOffAndSaysSoUntilItIsTurnedOnAgain() {
        val metadata = OnlineFeatureSetting(
            OnlineFeature.METADATA, R.string.online_settings_metadata, R.string.online_settings_metadata_summary,
            OnlineMetadataDisclosure.content
        )
        // Turned on before albums and selected songs were part of it.
        val before = consentedWith(OnlineFeature.LYRICS, OnlineFeature.METADATA).copy(acknowledgedFeatureDisclosures = emptyMap())
        controllerTest(FakeOnlineConsentPersistence(before), features = listOf(lyrics, metadata)) { env ->
            assertTrue("The other categories are left alone", env.state.feature(OnlineFeature.LYRICS).enabled)
            assertFalse(env.state.feature(OnlineFeature.LYRICS).renewalRequired)
            assertFalse(env.state.feature(OnlineFeature.METADATA).enabled)
            assertTrue(env.state.feature(OnlineFeature.METADATA).renewalRequired)
            assertFalse("The general disclosure is not affected", env.state.disclosureRenewalRequired)
            assertFalse(env.policy.isAuthorized(OnlineFeature.METADATA))
            assertEquals(0, env.persistence.writeCount)

            env.controller.setFeatureEnabled(OnlineFeature.METADATA, true)
            val renewed = env.awaitState("the renewed category") { it.feature(OnlineFeature.METADATA).enabled }
            assertFalse(renewed.feature(OnlineFeature.METADATA).renewalRequired)
            assertTrue(env.policy.isAuthorized(OnlineFeature.METADATA))
        }
    }

    // --- Overlapping per-feature requests -----------------------------------------------------
    //
    // The policy serializes consent writes. Each test holds the first write at a gate, issues the
    // next request (queued behind it), swaps in a second gate for that queued write, and only then
    // releases the first. The older request's completion is confirmed by its coroutine finishing
    // while the newer write is still held, so nothing depends on timing or dispatch order.

    @Test fun anOlderEnableCannotFinishANewerRevocation() = controllerTest(
        FakeOnlineConsentPersistence(consented()),
        features = listOf(lyrics)
    ) { env ->
        val enableWrite = CompletableDeferred<Unit>()
        env.persistence.writeGate = enableWrite
        env.controller.setFeatureEnabled(OnlineFeature.LYRICS, true)
        eventually { env.persistence.writesStarted == 1 }

        env.controller.setFeatureEnabled(OnlineFeature.LYRICS, false)
        assertFalse("Revocation is synchronous", env.policy.isAuthorized(OnlineFeature.LYRICS))
        val revocationWrite = CompletableDeferred<Unit>()
        env.persistence.writeGate = revocationWrite
        enableWrite.complete(Unit)
        eventually { env.persistence.writesStarted == 2 && env.requestsInFlight == 1 }

        val afterEnable = env.stateAfterRecordedRequests("the state after the older enable finished")
        assertTrue("The newer revocation still owns the saving state", afterEnable.feature(OnlineFeature.LYRICS).saving)
        assertFalse(afterEnable.feature(OnlineFeature.LYRICS).enabled)
        assertNull(afterEnable.failure)
        assertFalse("The older enable cannot restore access", env.policy.isAuthorized(OnlineFeature.LYRICS))
        assertEquals(1, env.persistence.writeCount)

        revocationWrite.complete(Unit)
        eventually { env.requestsInFlight == 0 }
        val settled = env.awaitState("the revocation to finish") { !it.feature(OnlineFeature.LYRICS).saving }
        assertFalse(settled.feature(OnlineFeature.LYRICS).enabled)
        assertNull(settled.failure)
        assertFalse(env.policy.isAuthorized(OnlineFeature.LYRICS))
        assertFalse(OnlineFeature.LYRICS in env.persistence.stored.enabledFeatures)
    }

    @Test fun aSupersededEnableFailureIsNotReported() = controllerTest(
        FakeOnlineConsentPersistence(consented()),
        features = listOf(lyrics)
    ) { env ->
        val enableWrite = CompletableDeferred<Unit>()
        env.persistence.writeGate = enableWrite
        env.persistence.nextWriteFailure = IOException("disk full")
        env.controller.setFeatureEnabled(OnlineFeature.LYRICS, true)
        eventually { env.persistence.writesStarted == 1 }

        env.controller.setFeatureEnabled(OnlineFeature.LYRICS, false)
        assertFalse("Revocation is synchronous", env.policy.isAuthorized(OnlineFeature.LYRICS))
        val revocationWrite = CompletableDeferred<Unit>()
        env.persistence.writeGate = revocationWrite
        enableWrite.complete(Unit)
        eventually { env.persistence.writesStarted == 2 && env.requestsInFlight == 1 }
        assertNull("The enable's write failed", env.persistence.nextWriteFailure)

        val afterEnable = env.stateAfterRecordedRequests("the state after the failed enable finished")
        assertNull("A superseded request reports nothing", afterEnable.failure)
        assertTrue(afterEnable.feature(OnlineFeature.LYRICS).saving)

        revocationWrite.complete(Unit)
        eventually { env.requestsInFlight == 0 }
        val settled = env.awaitState("the revocation to finish") { !it.feature(OnlineFeature.LYRICS).saving }
        assertNull(settled.failure)
        assertFalse(env.policy.isAuthorized(OnlineFeature.LYRICS))
        assertFalse(OnlineFeature.LYRICS in env.persistence.stored.enabledFeatures)
    }

    @Test fun theLatestRequestReportsItsFailureAfterAnOlderSuccess() = controllerTest(
        FakeOnlineConsentPersistence(consented()),
        features = listOf(lyrics)
    ) { env ->
        val enableWrite = CompletableDeferred<Unit>()
        env.persistence.writeGate = enableWrite
        env.controller.setFeatureEnabled(OnlineFeature.LYRICS, true)
        eventually { env.persistence.writesStarted == 1 }

        env.controller.setFeatureEnabled(OnlineFeature.LYRICS, false)
        val revocationWrite = CompletableDeferred<Unit>()
        env.persistence.writeGate = revocationWrite
        enableWrite.complete(Unit)
        eventually { env.persistence.writesStarted == 2 && env.requestsInFlight == 1 }
        // Taken by the held revocation write once it is released.
        env.persistence.nextWriteFailure = IOException("disk full")
        revocationWrite.complete(Unit)
        eventually { env.requestsInFlight == 0 }

        val settled = env.awaitState("the failed revocation to finish") { !it.feature(OnlineFeature.LYRICS).saving }
        assertEquals(OnlineSettingsFailure.FEATURE_NOT_SAVED, settled.failure)
        assertFalse(settled.feature(OnlineFeature.LYRICS).enabled)
        assertFalse("Access stays revoked in memory", env.policy.isAuthorized(OnlineFeature.LYRICS))
        assertTrue("Only the enable was saved", OnlineFeature.LYRICS in env.persistence.stored.enabledFeatures)
    }

    @Test fun aSupersededRevocationFailureIsNotReportedOverItsRetry() = controllerTest(
        FakeOnlineConsentPersistence(consentedWith(OnlineFeature.LYRICS)),
        features = listOf(lyrics)
    ) { env ->
        assertTrue(env.policy.isAuthorized(OnlineFeature.LYRICS))
        val firstWrite = CompletableDeferred<Unit>()
        env.persistence.writeGate = firstWrite
        env.persistence.nextWriteFailure = IOException("disk full")
        env.controller.setFeatureEnabled(OnlineFeature.LYRICS, false)
        assertFalse("Revocation is synchronous", env.policy.isAuthorized(OnlineFeature.LYRICS))
        eventually { env.persistence.writesStarted == 1 }

        env.controller.setFeatureEnabled(OnlineFeature.LYRICS, false)
        val retryWrite = CompletableDeferred<Unit>()
        env.persistence.writeGate = retryWrite
        firstWrite.complete(Unit)
        eventually { env.persistence.writesStarted == 2 && env.requestsInFlight == 1 }

        val afterFirst = env.stateAfterRecordedRequests("the state after the first revocation failed")
        assertNull(afterFirst.failure)
        assertTrue(afterFirst.feature(OnlineFeature.LYRICS).saving)
        assertFalse(env.policy.isAuthorized(OnlineFeature.LYRICS))

        retryWrite.complete(Unit)
        eventually { env.requestsInFlight == 0 }
        val settled = env.awaitState("the retry to finish") { !it.feature(OnlineFeature.LYRICS).saving }
        assertNull(settled.failure)
        assertFalse(settled.feature(OnlineFeature.LYRICS).enabled)
        assertFalse(OnlineFeature.LYRICS in env.persistence.stored.enabledFeatures)
    }

    @Test fun requestsForDifferentFeaturesAreIndependent() = controllerTest(
        FakeOnlineConsentPersistence(consented()),
        features = listOf(lyrics, artistPictures)
    ) { env ->
        val lyricsWrite = CompletableDeferred<Unit>()
        env.persistence.writeGate = lyricsWrite
        env.controller.setFeatureEnabled(OnlineFeature.LYRICS, true)
        eventually { env.persistence.writesStarted == 1 }

        env.controller.setFeatureEnabled(OnlineFeature.ARTIST_PICTURES, true)
        val picturesWrite = CompletableDeferred<Unit>()
        env.persistence.writeGate = picturesWrite
        val bothSaving = env.awaitState("both categories to be saving") { state ->
            state.feature(OnlineFeature.LYRICS).saving && state.feature(OnlineFeature.ARTIST_PICTURES).saving
        }
        assertNull(bothSaving.failure)

        lyricsWrite.complete(Unit)
        eventually { env.persistence.writesStarted == 2 && env.requestsInFlight == 1 }
        val afterLyrics = env.stateAfterRecordedRequests("the state after the lyrics request finished")
        assertFalse(afterLyrics.feature(OnlineFeature.LYRICS).saving)
        assertTrue(
            "Another category's completion does not end this one",
            afterLyrics.feature(OnlineFeature.ARTIST_PICTURES).saving
        )
        assertTrue(env.policy.isAuthorized(OnlineFeature.LYRICS))
        assertFalse(env.policy.isAuthorized(OnlineFeature.ARTIST_PICTURES))

        // Revoking one category leaves the other's pending request alone.
        env.controller.setFeatureEnabled(OnlineFeature.LYRICS, false)
        assertFalse("Revocation is synchronous", env.policy.isAuthorized(OnlineFeature.LYRICS))
        picturesWrite.complete(Unit)
        eventually { env.requestsInFlight == 0 }
        val settled = env.awaitState("both categories to settle") { state ->
            !state.feature(OnlineFeature.LYRICS).saving && !state.feature(OnlineFeature.ARTIST_PICTURES).saving &&
                state.feature(OnlineFeature.ARTIST_PICTURES).enabled
        }
        assertFalse(settled.feature(OnlineFeature.LYRICS).enabled)
        assertNull(settled.failure)
        assertEquals(setOf(OnlineFeature.ARTIST_PICTURES), env.persistence.stored.enabledFeatures)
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
        // Held until the new request is visible: the earlier FAILED result must not satisfy the
        // checks below before this attempt has finished.
        val gate = CompletableDeferred<Unit>()
        env.temporaryData.clearGate = gate
        env.controller.clearTemporaryData()
        env.awaitState("the cleanup to be running") { it.clearingTemporaryData && it.temporaryDataResult == null }
        gate.complete(Unit)
        val failed = env.awaitState("the cleanup to finish") { !it.clearingTemporaryData }
        assertEquals(2, env.temporaryData.clears)
        assertEquals(OnlineTemporaryDataResult.FAILED, failed.temporaryDataResult)

        env.controller.clearTemporaryData()
        eventually { env.state.temporaryDataResult == OnlineTemporaryDataResult.CLEARED }
    }
}
