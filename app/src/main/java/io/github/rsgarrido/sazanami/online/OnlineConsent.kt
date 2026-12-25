package io.github.rsgarrido.sazanami.online

/**
 * Persisted online consent. Defaults deny everything.
 *
 * [revision] increases with every committed change so older emissions can be recognized as stale.
 */
data class OnlineConsentRecord(
    val masterEnabled: Boolean = false,
    val enabledFeatures: Set<OnlineFeature> = emptySet(),
    val acknowledgedDisclosureVersion: Int = 0,
    val unmeteredOnly: Boolean = false,
    val revision: Long = 0L,
    /** Which text of its own disclosure each category was turned on with; see [acknowledgedDisclosureOf]. */
    val acknowledgedFeatureDisclosures: Map<OnlineFeature, Int> = emptyMap()
) {
    /** A category turned on before this was stored was turned on with the first text of its disclosure. */
    fun acknowledgedDisclosureOf(feature: OnlineFeature): Int =
        acknowledgedFeatureDisclosures[feature] ?: OnlineDisclosure.FIRST_FEATURE_VERSION
}

enum class OnlineConsentLoadStatus {
    LOADING,
    LOADED,
    FAILED
}

data class OnlineConsentState(
    val record: OnlineConsentRecord = OnlineConsentRecord(),
    val loadStatus: OnlineConsentLoadStatus = OnlineConsentLoadStatus.LOADING
) {
    val isLoaded: Boolean get() = loadStatus == OnlineConsentLoadStatus.LOADED
}

/**
 * Effective access: the persisted consent plus in-memory revocations that take effect before
 * their persistence completes. Revocations are cleared only by an explicit, successfully persisted
 * re-enable, never by a later state emission.
 */
data class OnlineAccessState(
    val consent: OnlineConsentState = OnlineConsentState(),
    val masterRevocationPending: Boolean = false,
    /**
     * The pending master revocation is also recorded in [OnlineRevocationJournal], so it stays
     * effective after a restart even if stored consent still says enabled.
     */
    val masterRevocationRecorded: Boolean = false,
    val featureRevocationsPending: Set<OnlineFeature> = emptySet(),
    val currentDisclosureVersion: Int = OnlineDisclosure.CURRENT_VERSION
) {
    val isDisclosureAcknowledged: Boolean
        get() = consent.record.acknowledgedDisclosureVersion == currentDisclosureVersion

    val isMasterAuthorized: Boolean
        get() = consent.isLoaded &&
            consent.record.masterEnabled &&
            isDisclosureAcknowledged &&
            !masterRevocationPending

    fun isAuthorized(feature: OnlineFeature): Boolean =
        isMasterAuthorized &&
            feature in consent.record.enabledFeatures &&
            isDisclosureAcknowledged(feature) &&
            feature !in featureRevocationsPending

    /** Whether [feature] was turned on with the disclosure this version of the app shows for it. */
    private fun isDisclosureAcknowledged(feature: OnlineFeature): Boolean =
        consent.record.acknowledgedDisclosureOf(feature) == feature.disclosureVersion

    /**
     * [feature] was turned on, but for less than it does now, so that it stays off until its current
     * disclosure is accepted. False while something else keeps it off, which has to be settled first.
     */
    fun needsRenewedConsent(feature: OnlineFeature): Boolean =
        isMasterAuthorized &&
            feature in consent.record.enabledFeatures &&
            !isDisclosureAcknowledged(feature) &&
            feature !in featureRevocationsPending

    val authorizedFeatures: Set<OnlineFeature>
        get() = OnlineFeature.entries.filterTo(linkedSetOf(), ::isAuthorized)
}

sealed interface OnlineConsentUpdateResult {
    data class Applied(val record: OnlineConsentRecord) : OnlineConsentUpdateResult

    /**
     * Stored consent was not changed. Any revocation requested by the call remains effective in
     * memory and, if [OnlineAccessState.masterRevocationRecorded] or a feature mark could be
     * written, after a restart too. Never a successful save.
     */
    data class Failed(val cause: Throwable) : OnlineConsentUpdateResult
}
