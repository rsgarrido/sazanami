package io.github.rsgarrido.sazanami.online

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** What happened to online consent after an in-app backup restore. */
enum class OnlineRestoreResetOutcome {
    /** Consent was reset to denied defaults and saved. */
    RESET,

    /**
     * Stored consent could not be reset, but durable revocation marks were saved: online features
     * stay off after a restart and need fresh consent.
     */
    RESET_MARKED,

    /**
     * Online features are off for now, but neither the reset nor a revocation mark was saved, so
     * earlier consent may apply again after a restart. The user must be told.
     */
    NOT_SAVED
}

/**
 * Withdraws online consent after an in-app backup restore changed the library. Backups never
 * carry online consent, and a restore must not leave earlier consent in effect for the restored
 * library either: every feature needs fresh consent afterwards.
 *
 * Revocation is immediate and cancels queued and active online operations through the policy;
 * disposable search results and staged downloads are then cleared. Library content, saved
 * lyrics and visual assets are never touched. Creating the policy here reads local storage only.
 */
internal class OnlineRestoreReset(
    private val policy: () -> OnlineAccessPolicy,
    private val temporaryData: OnlineTemporaryData = OperationManagerTemporaryData()
) {
    suspend fun reset(): OnlineRestoreResetOutcome = withContext(NonCancellable) {
        val outcome = try {
            val target = policy()
            when (target.resetConsent()) {
                is OnlineConsentUpdateResult.Applied -> OnlineRestoreResetOutcome.RESET
                is OnlineConsentUpdateResult.Failed ->
                    if (target.access.value.masterRevocationRecorded) {
                        OnlineRestoreResetOutcome.RESET_MARKED
                    } else {
                        OnlineRestoreResetOutcome.NOT_SAVED
                    }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            OnlineRestoreResetOutcome.NOT_SAVED
        }
        // Already unreachable once authorization ended; this removes it. A failure leaves only
        // disposable files that staging deletes the next time it is created.
        try {
            temporaryData.clear()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
        outcome
    }

    companion object {
        fun forApplication(context: Context): OnlineRestoreReset {
            val appContext = context.applicationContext
            return OnlineRestoreReset(policy = { OnlineAccessPolicy.getInstance(appContext) })
        }
    }
}
