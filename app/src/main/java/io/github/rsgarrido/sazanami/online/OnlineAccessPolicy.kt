package io.github.rsgarrido.sazanami.online

import android.content.Context
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Proof that one feature was authorized at a point in time. It never becomes valid again once
 * invalidated: after a revocation, callers must explicitly call [OnlineAccessPolicy.authorize]
 * again, which succeeds only if access has been re-enabled.
 */
class OnlineAuthorizationTicket internal constructor(
    val feature: OnlineFeature,
    internal val issuer: Any,
    internal val masterGeneration: Long,
    internal val featureGeneration: Long
)

class OnlineAuthorizationRevokedException(val feature: OnlineFeature) :
    IllegalStateException("Online access for ${feature.storageId} is no longer authorized.")

/**
 * The single fail-closed authority for online access. It performs no network operations, and
 * changing consent never starts one.
 *
 * Revocation is synchronous: it takes effect, and invalidates outstanding tickets, before its
 * persistence begins. Each revocation and each loss of authorization advances a generation that
 * outstanding tickets cannot match again.
 *
 * Durable revocation: before stored consent is changed to revoke anything, the revocation is
 * marked in [OnlineRevocationJournal]. Marks are read before stored consent is first applied, so a
 * revocation whose consent write failed or was interrupted (crash, process death) still denies
 * access after a restart. A mark is removed only once stored consent no longer needs it, or by an
 * explicit, successfully saved re-enable; it can never grant anything.
 *
 * Residual limitation: if the mark and the consent write both fail (for example, storage is
 * unavailable or full), or the device loses power before either reaches the disk, the previously
 * stored consent applies after a restart. Access stays denied for this process, the caller
 * receives [OnlineConsentUpdateResult.Failed], and [OnlineAccessState.masterRevocationRecorded]
 * stays false so the failure can be reported and retried.
 */
class OnlineAccessPolicy internal constructor(
    private val persistence: OnlineConsentPersistence,
    scope: CoroutineScope,
    private val currentDisclosureVersion: Int = OnlineDisclosure.CURRENT_VERSION,
    private val revocations: OnlineRevocationJournal = OnlineRevocationJournal.Unavailable,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val lock = Any()
    private val writeMutex = Mutex()
    private val issuer = Any()
    private val marksLoaded = CompletableDeferred<Unit>()

    // All fields below are guarded by [lock].
    private val _access = MutableStateFlow(OnlineAccessState(currentDisclosureVersion = currentDisclosureVersion))
    private var masterGeneration = 0L
    private val featureGenerations = LongArray(OnlineFeature.entries.size)
    private var masterRevocationSequence = 0L
    private val featureRevocationSequences = LongArray(OnlineFeature.entries.size)

    val access: StateFlow<OnlineAccessState> = _access.asStateFlow()

    init {
        scope.launch {
            try {
                loadRevocationMarks()
            } finally {
                // Unreadable (or never read, if cancelled): treat the master as revoked.
                if (!marksLoaded.isCompleted) {
                    synchronized(lock) { applyLoadedRevocationLocked(recorded = false) }
                    marksLoaded.complete(Unit)
                }
            }
            try {
                persistence.records.collect { record -> applyRecord(record, fromEmission = true) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                markLoadFailed()
            }
        }
    }

    /** Waits for the first load attempt; the result may be [OnlineConsentLoadStatus.FAILED]. */
    suspend fun awaitLoadAttempt(): OnlineAccessState =
        access.filter { it.consent.loadStatus != OnlineConsentLoadStatus.LOADING }.first()

    fun isAuthorized(feature: OnlineFeature): Boolean = synchronized(lock) {
        _access.value.isAuthorized(feature)
    }

    /** Returns a ticket only if [feature] is currently authorized; otherwise null. */
    fun authorize(feature: OnlineFeature): OnlineAuthorizationTicket? = synchronized(lock) {
        if (!_access.value.isAuthorized(feature)) return null
        OnlineAuthorizationTicket(
            feature = feature,
            issuer = issuer,
            masterGeneration = masterGeneration,
            featureGeneration = featureGenerations[feature.ordinal]
        )
    }

    fun isValid(ticket: OnlineAuthorizationTicket): Boolean = synchronized(lock) {
        ticket.issuer === issuer &&
            ticket.masterGeneration == masterGeneration &&
            ticket.featureGeneration == featureGenerations[ticket.feature.ordinal] &&
            _access.value.isAuthorized(ticket.feature)
    }

    fun requireValid(ticket: OnlineAuthorizationTicket) {
        if (!isValid(ticket)) throw OnlineAuthorizationRevokedException(ticket.feature)
    }

    /**
     * Call only from the explicit disclosure confirmation, with the disclosure version that was
     * shown. Per-feature choices are kept; each feature still needs its own authorization.
     *
     * Succeeds only if both the consent and the removal of a durable revocation mark are saved;
     * otherwise access stays denied, now and after a restart.
     */
    suspend fun enableOnlineFeatures(acknowledgedDisclosureVersion: Int): OnlineConsentUpdateResult {
        require(acknowledgedDisclosureVersion == currentDisclosureVersion) {
            "Only the current disclosure version can be acknowledged."
        }
        val sequence = synchronized(lock) { masterRevocationSequence }
        return writeMutex.withLock {
            marksLoaded.await()
            val result = commit {
                persistence.update { record ->
                    record.copy(masterEnabled = true, acknowledgedDisclosureVersion = acknowledgedDisclosureVersion)
                }
            }
            // A revocation requested since this call keeps its mark and stays pending.
            if (result !is OnlineConsentUpdateResult.Applied || isMasterRevokedSince(sequence)) {
                return@withLock result
            }
            val cleared = journal { clearMaster() }
            synchronized(lock) {
                if (cleared && masterRevocationSequence == sequence) {
                    _access.value = _access.value.copy(masterRevocationPending = false, masterRevocationRecorded = false)
                }
            }
            if (cleared) result else markNotCleared()
        }
    }

    suspend fun disableOnlineFeatures(): OnlineConsentUpdateResult {
        synchronized(lock) { revokeMasterLocked() }
        return withContext(NonCancellable) {
            writeMutex.withLock {
                marksLoaded.await()
                if (journal { recordMaster() }) setMasterRecorded(true)
                val result = commit { persistence.update { record -> record.copy(masterEnabled = false) } }
                // Stored consent now denies by itself; a mark that cannot be removed only denies too.
                if (result is OnlineConsentUpdateResult.Applied && journal { clearMaster() }) setMasterRecorded(false)
                result
            }
        }
    }

    /**
     * Turns [feature] on or off. Turn it on only when the user accepted its current disclosure, which is
     * recorded with it: a later version of that disclosure has to be accepted again, for this feature alone.
     */
    suspend fun setFeatureEnabled(feature: OnlineFeature, enabled: Boolean): OnlineConsentUpdateResult {
        if (!enabled) {
            synchronized(lock) { revokeFeatureLocked(feature) }
            return withContext(NonCancellable) {
                writeMutex.withLock {
                    marksLoaded.await()
                    journal { recordFeatures(setOf(feature)) }
                    val result = commit {
                        persistence.update { record ->
                            record.copy(
                                enabledFeatures = record.enabledFeatures - feature,
                                acknowledgedFeatureDisclosures = record.acknowledgedFeatureDisclosures - feature
                            )
                        }
                    }
                    if (result is OnlineConsentUpdateResult.Applied) journal { clearFeature(feature) }
                    result
                }
            }
        }
        val sequence = synchronized(lock) { featureRevocationSequences[feature.ordinal] }
        return writeMutex.withLock {
            marksLoaded.await()
            val result = commit {
                persistence.update { record ->
                    record.copy(
                        enabledFeatures = record.enabledFeatures + feature,
                        acknowledgedFeatureDisclosures =
                            record.acknowledgedFeatureDisclosures + (feature to feature.disclosureVersion)
                    )
                }
            }
            if (result !is OnlineConsentUpdateResult.Applied ||
                synchronized(lock) { featureRevocationSequences[feature.ordinal] != sequence }
            ) {
                return@withLock result
            }
            val cleared = journal { clearFeature(feature) }
            synchronized(lock) {
                if (cleared && featureRevocationSequences[feature.ordinal] == sequence) {
                    _access.value = _access.value.copy(
                        featureRevocationsPending = _access.value.featureRevocationsPending - feature
                    )
                }
            }
            if (cleared) result else markNotCleared()
        }
    }

    /** Applies at the next network check; it does not grant or revoke authorization. */
    suspend fun setUnmeteredOnly(enabled: Boolean): OnlineConsentUpdateResult = writeMutex.withLock {
        commit { persistence.update { record -> record.copy(unmeteredOnly = enabled) } }
    }

    /**
     * Revokes everything immediately and replaces stored consent with denied defaults, recovering
     * from invalid stored values. Intended for successful in-app backup restoration. Every feature
     * then needs fresh consent, even if this write fails but its revocation marks were saved.
     */
    suspend fun resetConsent(): OnlineConsentUpdateResult {
        synchronized(lock) {
            revokeMasterLocked()
            OnlineFeature.entries.forEach(::revokeFeatureLocked)
        }
        return withContext(NonCancellable) {
            writeMutex.withLock {
                marksLoaded.await()
                val masterRecorded = journal { recordMaster() }
                if (masterRecorded) setMasterRecorded(true)
                journal { recordFeatures(OnlineFeature.entries.toSet()) }
                val result = commit { persistence.reset() }
                if (result is OnlineConsentUpdateResult.Applied && journal { clearAll() }) setMasterRecorded(false)
                result
            }
        }
    }

    private suspend fun commit(write: suspend () -> OnlineConsentRecord): OnlineConsentUpdateResult {
        val record = try {
            write()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return OnlineConsentUpdateResult.Failed(failure)
        }
        applyRecord(record, fromEmission = false)
        return OnlineConsentUpdateResult.Applied(record)
    }

    /** Runs a journal operation on the I/O dispatcher; false if it failed. */
    private suspend fun journal(action: OnlineRevocationJournal.() -> Unit): Boolean = try {
        withContext(ioDispatcher) { revocations.action() }
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    private fun markNotCleared() =
        OnlineConsentUpdateResult.Failed(IOException("A revocation mark could not be removed"))

    private fun isMasterRevokedSince(sequence: Long) = synchronized(lock) { masterRevocationSequence != sequence }

    private fun setMasterRecorded(recorded: Boolean) = synchronized(lock) {
        _access.value = _access.value.copy(masterRevocationRecorded = recorded)
    }

    private suspend fun loadRevocationMarks() {
        val marks = try {
            withContext(ioDispatcher) { revocations.read() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        synchronized(lock) {
            if (marks == null) {
                applyLoadedRevocationLocked(recorded = false)
            } else {
                if (marks.master) applyLoadedRevocationLocked(recorded = true)
                marks.features.forEach { feature ->
                    featureGenerations[feature.ordinal]++
                    _access.value = _access.value.copy(
                        featureRevocationsPending = _access.value.featureRevocationsPending + feature
                    )
                }
            }
        }
        marksLoaded.complete(Unit)
    }

    /**
     * A revocation from an earlier process, or an unreadable journal. Unlike a new revocation it
     * does not advance the revocation sequence, so an explicit enable requested before the marks
     * were read can still clear it once saved.
     */
    private fun applyLoadedRevocationLocked(recorded: Boolean) {
        masterGeneration++
        _access.value = _access.value.copy(masterRevocationPending = true, masterRevocationRecorded = recorded)
    }

    private fun applyRecord(record: OnlineConsentRecord, fromEmission: Boolean) = synchronized(lock) {
        applyRecordLocked(record, fromEmission)
    }

    /**
     * Committed write results are authoritative. Emissions are ignored when older than the
     * record already applied, so a delayed emission can never restore superseded consent.
     */
    private fun applyRecordLocked(record: OnlineConsentRecord, fromEmission: Boolean) {
        val current = _access.value
        if (fromEmission && current.consent.isLoaded && record.revision < current.consent.record.revision) return
        publishLocked(current.copy(consent = OnlineConsentState(record, OnlineConsentLoadStatus.LOADED)))
    }

    /**
     * Stored consent could not be read. Access is denied, and the pending revocation means a later
     * successful write cannot silently restore access: only [enableOnlineFeatures] can.
     */
    private fun markLoadFailed() = synchronized(lock) {
        val current = _access.value
        publishLocked(current.copy(consent = current.consent.copy(loadStatus = OnlineConsentLoadStatus.FAILED)))
        revokeMasterLocked()
    }

    /** Any feature that loses authorization invalidates its outstanding tickets permanently. */
    private fun publishLocked(next: OnlineAccessState) {
        val previous = _access.value
        if (previous.isMasterAuthorized && !next.isMasterAuthorized) masterGeneration++
        OnlineFeature.entries.forEach { feature ->
            if (previous.isAuthorized(feature) && !next.isAuthorized(feature)) {
                featureGenerations[feature.ordinal]++
            }
        }
        _access.value = next
    }

    private fun revokeMasterLocked() {
        masterRevocationSequence++
        masterGeneration++
        _access.value = _access.value.copy(masterRevocationPending = true)
    }

    private fun revokeFeatureLocked(feature: OnlineFeature) {
        featureRevocationSequences[feature.ordinal]++
        featureGenerations[feature.ordinal]++
        _access.value = _access.value.copy(
            featureRevocationsPending = _access.value.featureRevocationsPending + feature
        )
    }

    companion object {
        @Volatile private var instance: OnlineAccessPolicy? = null

        /** Reads local storage only; creating the policy never starts network activity. */
        fun getInstance(context: Context): OnlineAccessPolicy {
            return instance ?: synchronized(this) {
                instance ?: create(context.applicationContext).also { instance = it }
            }
        }

        internal fun create(
            context: Context,
            scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            dataStoreFileName: String = DataStoreOnlineConsentPersistence.DATASTORE_FILE,
            revocationDirectoryName: String = FileOnlineRevocationJournal.DIRECTORY_NAME
        ): OnlineAccessPolicy = OnlineAccessPolicy(
            persistence = DataStoreOnlineConsentPersistence.create(context, scope, dataStoreFileName),
            scope = scope,
            revocations = FileOnlineRevocationJournal(
                FileOnlineRevocationJournal.directory(context, revocationDirectoryName)
            )
        )
    }
}
