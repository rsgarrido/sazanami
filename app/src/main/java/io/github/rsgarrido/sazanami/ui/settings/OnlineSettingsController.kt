package io.github.rsgarrido.sazanami.ui.settings

import android.content.Context
import androidx.annotation.StringRes
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.online.OnlineAccessPolicy
import io.github.rsgarrido.sazanami.online.OnlineAccessState
import io.github.rsgarrido.sazanami.online.OnlineConsentLoadStatus
import io.github.rsgarrido.sazanami.online.OnlineConsentUpdateResult
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineTemporaryData
import io.github.rsgarrido.sazanami.online.OperationManagerTemporaryData
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFeatureAvailability
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkSource
import io.github.rsgarrido.sazanami.online.artistpictures.OnlineArtistPictureSource
import io.github.rsgarrido.sazanami.online.artistpictures.OnlineArtistPicturesFeatureAvailability
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFeatureAvailability
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSource
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFeatureAvailability
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * One user-facing online feature category with a working provider. Categories appear in settings
 * only once listed in [OnlineFeatureSettingsCatalog.available].
 */
internal data class OnlineFeatureSetting(
    val feature: OnlineFeature,
    @StringRes val titleRes: Int,
    @StringRes val summaryRes: Int,
    /** Shown, and accepted, before the category can be turned on; null if none is needed. */
    val disclosure: OnlineFeatureDisclosure? = null,
    /** Identifies a debug build's synthetic provider; null otherwise. */
    @StringRes val developmentNoticeRes: Int? = null
)

/**
 * What turning on one category means with its provider: what Sazanami sends, and what is the
 * provider's own business. Shown in addition to the general online disclosure, never instead.
 */
internal data class OnlineFeatureDisclosure(
    @StringRes val titleRes: Int,
    val points: List<Int>,
    /** The provider's own privacy policy, offered as an explicit external-browser link. */
    val privacyPolicy: OnlineProviderPolicyLink? = null,
    /** Further providers' policies, for a category that uses more than one provider. */
    val additionalPrivacyPolicies: List<OnlineProviderPolicyLink> = emptyList()
) {
    val privacyPolicies: List<OnlineProviderPolicyLink> get() = listOfNotNull(privacyPolicy) + additionalPrivacyPolicies
}

internal data class OnlineProviderPolicyLink(@StringRes val labelRes: Int, val url: String)

internal object OnlineFeatureSettingsCatalog {
    /**
     * Add a category only together with its provider implementation and provider disclosure.
     * Until then nothing is listed, so settings never offer a switch that does nothing. Each
     * category is listed only where its availability ([OnlineLyricsFeatureAvailability],
     * [OnlineArtistPicturesFeatureAvailability], [OnlineAlbumArtworkFeatureAvailability],
     * [OnlineMetadataFeatureAvailability]) makes it exist in this build.
     */
    fun available(
        lyrics: OnlineLyricsFeatureAvailability = OnlineLyricsFeatureAvailability.current,
        artistPictures: OnlineArtistPicturesFeatureAvailability = OnlineArtistPicturesFeatureAvailability.current,
        albumArtwork: OnlineAlbumArtworkFeatureAvailability = OnlineAlbumArtworkFeatureAvailability.current,
        metadata: OnlineMetadataFeatureAvailability = OnlineMetadataFeatureAvailability.current
    ): List<OnlineFeatureSetting> = listOfNotNull(
        lyrics.sourceOrNull?.let(::lyricsSetting),
        artistPictures.sourceOrNull?.let(::artistPicturesSetting),
        albumArtwork.sourceOrNull?.let(::albumArtworkSetting),
        metadata.sourceOrNull?.let(::metadataSetting)
    )

    private fun lyricsSetting(source: OnlineLyricsSource) = OnlineFeatureSetting(
        feature = OnlineFeature.LYRICS,
        titleRes = R.string.online_settings_lyrics,
        summaryRes = R.string.online_settings_lyrics_summary,
        disclosure = OnlineLyricsDisclosure.content,
        developmentNoticeRes = source.developmentNoticeRes
    )

    private fun artistPicturesSetting(source: OnlineArtistPictureSource) = OnlineFeatureSetting(
        feature = OnlineFeature.ARTIST_PICTURES,
        titleRes = R.string.online_settings_artist_pictures,
        summaryRes = R.string.online_settings_artist_pictures_summary,
        disclosure = OnlineArtistPicturesDisclosure.content,
        developmentNoticeRes = source.developmentNoticeRes
    )

    private fun albumArtworkSetting(source: OnlineAlbumArtworkSource) = OnlineFeatureSetting(
        feature = OnlineFeature.ALBUM_ARTWORK,
        titleRes = R.string.online_settings_album_artwork,
        summaryRes = R.string.online_settings_album_artwork_summary,
        disclosure = OnlineAlbumArtworkDisclosure.content,
        developmentNoticeRes = source.developmentNoticeRes
    )

    private fun metadataSetting(source: OnlineMetadataSource) = OnlineFeatureSetting(
        feature = OnlineFeature.METADATA,
        titleRes = R.string.online_settings_metadata,
        summaryRes = R.string.online_settings_metadata_summary,
        disclosure = OnlineMetadataDisclosure.content,
        developmentNoticeRes = source.developmentNoticeRes
    )
}

/**
 * The MusicBrainz song metadata disclosure, in the version [OnlineFeature.METADATA] names. Its first
 * version was about the song in the tag editor alone; whoever accepted that one is asked again before
 * albums and selected songs are looked up. The general disclosure version, and with it every other
 * category, is unaffected because what it describes has not changed.
 */
internal object OnlineMetadataDisclosure {
    val content = OnlineFeatureDisclosure(
        titleRes = R.string.online_metadata_disclosure_title,
        points = listOf(
            R.string.online_metadata_disclosure_provider,
            R.string.online_metadata_disclosure_user_initiated,
            R.string.online_metadata_disclosure_sent,
            R.string.online_metadata_disclosure_albums,
            R.string.online_metadata_disclosure_connection,
            R.string.online_metadata_disclosure_not_uploaded,
            R.string.online_metadata_disclosure_provider_policies,
            R.string.online_metadata_disclosure_files,
            R.string.online_metadata_disclosure_offline
        ),
        privacyPolicy = OnlineProviderPolicyLink(R.string.online_artist_pictures_musicbrainz_privacy_link, SettingsLinks.METABRAINZ_PRIVACY)
    )
}

/**
 * The MusicBrainz, Cover Art Archive and Internet Archive album artwork disclosure. The category
 * has never been grantable before this disclosure existed, so it applies to every grant; the
 * general disclosure version is unaffected because what it describes has not changed.
 */
internal object OnlineAlbumArtworkDisclosure {
    val content = OnlineFeatureDisclosure(
        titleRes = R.string.online_album_artwork_disclosure_title,
        points = listOf(
            R.string.online_album_artwork_disclosure_providers,
            R.string.online_album_artwork_disclosure_user_initiated,
            R.string.online_album_artwork_disclosure_sent,
            R.string.online_album_artwork_disclosure_connection,
            R.string.online_album_artwork_disclosure_not_uploaded,
            R.string.online_album_artwork_disclosure_provider_policies,
            R.string.online_album_artwork_disclosure_rights,
            R.string.online_album_artwork_disclosure_offline
        ),
        privacyPolicy = OnlineProviderPolicyLink(R.string.online_artist_pictures_musicbrainz_privacy_link, SettingsLinks.METABRAINZ_PRIVACY),
        additionalPrivacyPolicies = listOf(
            OnlineProviderPolicyLink(R.string.online_album_artwork_internet_archive_privacy_link, SettingsLinks.INTERNET_ARCHIVE_PRIVACY)
        )
    )
}

/**
 * The MusicBrainz and Wikimedia artist pictures disclosure. The category has never been
 * grantable before this disclosure existed, so it applies to every grant; the general disclosure
 * version is unaffected because what it describes has not changed.
 */
internal object OnlineArtistPicturesDisclosure {
    val content = OnlineFeatureDisclosure(
        titleRes = R.string.online_artist_pictures_disclosure_title,
        points = listOf(
            R.string.online_artist_pictures_disclosure_providers,
            R.string.online_artist_pictures_disclosure_user_initiated,
            R.string.online_artist_pictures_disclosure_sent,
            R.string.online_artist_pictures_disclosure_connection,
            R.string.online_artist_pictures_disclosure_not_uploaded,
            R.string.online_artist_pictures_disclosure_provider_policies,
            R.string.online_artist_pictures_disclosure_licenses,
            R.string.online_artist_pictures_disclosure_offline
        ),
        privacyPolicy = OnlineProviderPolicyLink(R.string.online_artist_pictures_musicbrainz_privacy_link, SettingsLinks.METABRAINZ_PRIVACY),
        additionalPrivacyPolicies = listOf(
            OnlineProviderPolicyLink(R.string.online_artist_pictures_wikimedia_privacy_link, SettingsLinks.WIKIMEDIA_PRIVACY)
        )
    )
}

/**
 * The LRCLIB lyrics disclosure. Lyrics consent has never been grantable before this disclosure
 * existed, so it applies to every grant; the general disclosure version is unaffected because
 * what it describes has not changed.
 */
internal object OnlineLyricsDisclosure {
    val content = OnlineFeatureDisclosure(
        titleRes = R.string.online_lyrics_disclosure_title,
        points = listOf(
            R.string.online_lyrics_disclosure_provider,
            R.string.online_lyrics_disclosure_user_initiated,
            R.string.online_lyrics_disclosure_sent,
            R.string.online_lyrics_disclosure_connection,
            R.string.online_lyrics_disclosure_not_uploaded,
            R.string.online_lyrics_disclosure_provider_policies,
            R.string.online_lyrics_disclosure_offline
        ),
        privacyPolicy = OnlineProviderPolicyLink(R.string.online_lyrics_privacy_policy_link, SettingsLinks.LRCLIB_PRIVACY)
    )
}

/** The text of each privacy disclosure version, shown before online features can be enabled. */
internal object OnlineDisclosureContent {
    /** Null for a version this build cannot show, which therefore can never be acknowledged. */
    fun pointsFor(version: Int): List<Int>? = when (version) {
        1 -> listOf(
            R.string.online_disclosure_user_initiated,
            R.string.online_disclosure_shared,
            R.string.online_disclosure_not_uploaded,
            R.string.online_disclosure_offline,
            R.string.online_disclosure_disable
        )
        else -> null
    }
}

internal enum class OnlineMasterChange { ENABLING, DISABLING }

internal enum class OnlineSettingsFailure { ENABLE_FAILED, NETWORK_NOT_SAVED, FEATURE_NOT_SAVED }

internal enum class OnlineTemporaryDataResult { CLEARED, FAILED }

internal data class OnlineFeatureSettingState(
    val setting: OnlineFeatureSetting,
    val enabled: Boolean,
    val saving: Boolean,
    /** Off because it does more now than was agreed to; its current disclosure has to be accepted. */
    val renewalRequired: Boolean = false
)

/**
 * What the online settings show. Every consent value comes from [OnlineAccessPolicy.access];
 * only in-flight requests and their outcomes are tracked here.
 */
internal data class OnlineSettingsUiState(
    val loadStatus: OnlineConsentLoadStatus = OnlineConsentLoadStatus.LOADING,
    /** The effective authorization, including in-memory revocations not yet persisted. */
    val onlineEnabled: Boolean = false,
    val disclosureVersion: Int = 0,
    /** Consent was given for an earlier disclosure and must be renewed. */
    val disclosureRenewalRequired: Boolean = false,
    /**
     * Off for now, but stored consent still says on and, with no durable revocation mark either,
     * would apply again after a restart.
     */
    val revocationNotSaved: Boolean = false,
    val masterChange: OnlineMasterChange? = null,
    val unmeteredOnly: Boolean = false,
    val savingUnmetered: Boolean = false,
    val features: List<OnlineFeatureSettingState> = emptyList(),
    val failure: OnlineSettingsFailure? = null,
    val hasTemporaryData: Boolean = false,
    val clearingTemporaryData: Boolean = false,
    val temporaryDataResult: OnlineTemporaryDataResult? = null
) {
    val canChangeMaster: Boolean
        get() = loadStatus != OnlineConsentLoadStatus.LOADING && masterChange == null

    val showTemporaryData: Boolean
        get() = hasTemporaryData || clearingTemporaryData || temporaryDataResult != null
}

/**
 * Connects the online settings to [OnlineAccessPolicy]. Application-scoped, so writes started from
 * the screen finish, and their outcome stays visible, after the screen is left.
 *
 * Disabling never waits: the policy revokes synchronously before persisting. A stale request can
 * never re-enable access: enabling needs an explicit call with the disclosure version the user
 * saw, and the policy ignores an enable that completes after a later revocation.
 */
internal class OnlineSettingsController(
    private val policy: OnlineAccessPolicy,
    private val temporaryData: OnlineTemporaryData,
    private val availableFeatures: List<OnlineFeatureSetting> = OnlineFeatureSettingsCatalog.available(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
) {
    private data class Requests(
        val masterChange: OnlineMasterChange? = null,
        val masterRequest: Long = 0L,
        val savingUnmetered: Boolean = false,
        /**
         * The latest request for each feature that is still saving, by request id. Like
         * [masterRequest], only that request may clear its saving state or report its outcome.
         */
        val featureRequests: Map<OnlineFeature, Long> = emptyMap(),
        val lastFeatureRequest: Long = 0L,
        val failure: OnlineSettingsFailure? = null,
        val hasTemporaryData: Boolean = false,
        val clearingTemporaryData: Boolean = false,
        val temporaryDataResult: OnlineTemporaryDataResult? = null
    )

    private val lock = Any()
    private val requests = MutableStateFlow(Requests())

    val state: StateFlow<OnlineSettingsUiState> =
        combine(policy.access, requests) { access, pending -> present(access, pending) }
            .stateIn(scope, SharingStarted.Eagerly, present(policy.access.value, requests.value))

    /** Clears outcomes of earlier visits and checks for temporary data without creating any. */
    fun onScreenShown() {
        val available = temporaryData.hasData()
        mutate {
            it.copy(
                failure = null,
                hasTemporaryData = available,
                temporaryDataResult = if (it.clearingTemporaryData) it.temporaryDataResult else null
            )
        }
    }

    /**
     * Grants consent for [acknowledgedDisclosureVersion], the version the user just accepted.
     * Ignored if that is no longer the current disclosure, while loading, or while another
     * change is in progress. Returns whether a request was started.
     */
    fun enable(acknowledgedDisclosureVersion: Int): Boolean {
        val access = policy.access.value
        if (acknowledgedDisclosureVersion != access.currentDisclosureVersion ||
            OnlineDisclosureContent.pointsFor(acknowledgedDisclosureVersion) == null ||
            access.consent.loadStatus == OnlineConsentLoadStatus.LOADING ||
            access.isMasterAuthorized
        ) return false
        val request = synchronized(lock) {
            val current = requests.value
            if (current.masterChange != null) return false
            (current.masterRequest + 1L).also { id ->
                requests.value = current.copy(
                    masterChange = OnlineMasterChange.ENABLING,
                    masterRequest = id,
                    failure = null
                )
            }
        }
        scope.launch {
            val result = runUpdate { policy.enableOnlineFeatures(acknowledgedDisclosureVersion) }
            finishMaster(request, if (result is OnlineConsentUpdateResult.Failed) OnlineSettingsFailure.ENABLE_FAILED else null)
        }
        return true
    }

    /**
     * Revokes access immediately, before returning, even while another change is in progress.
     * Also the retry when an earlier revocation could not be saved.
     */
    fun disable() {
        val request = synchronized(lock) {
            val current = requests.value
            if (current.masterChange == OnlineMasterChange.DISABLING) return
            (current.masterRequest + 1L).also { id ->
                requests.value = current.copy(
                    masterChange = OnlineMasterChange.DISABLING,
                    masterRequest = id,
                    failure = null
                )
            }
        }
        // Undispatched: the policy's synchronous revocation runs before this call returns.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            runUpdate { policy.disableOnlineFeatures() }
            // A failure needs no local flag: the policy state shows the unsaved revocation.
            finishMaster(request, failure = null)
        }
    }

    fun setUnmeteredOnly(enabled: Boolean) {
        if (!policy.access.value.isMasterAuthorized) return
        synchronized(lock) {
            val current = requests.value
            if (current.savingUnmetered) return
            requests.value = current.copy(savingUnmetered = true, failure = null)
        }
        scope.launch {
            val result = runUpdate { policy.setUnmeteredOnly(enabled) }
            mutate {
                it.copy(
                    savingUnmetered = false,
                    failure = if (result is OnlineConsentUpdateResult.Failed) OnlineSettingsFailure.NETWORK_NOT_SAVED else it.failure
                )
            }
        }
    }

    /**
     * Disabling revokes the feature before returning, even while another request for it is
     * saving, and supersedes that request. Enabling is ignored while any request for the feature
     * is saving. Requests for different features are independent.
     */
    fun setFeatureEnabled(feature: OnlineFeature, enabled: Boolean) {
        if (availableFeatures.none { it.feature == feature }) return
        if (enabled && !policy.access.value.isMasterAuthorized) return
        val request = synchronized(lock) {
            val current = requests.value
            if (enabled && feature in current.featureRequests) return
            (current.lastFeatureRequest + 1L).also { id ->
                requests.value = current.copy(
                    featureRequests = current.featureRequests + (feature to id),
                    lastFeatureRequest = id,
                    failure = null
                )
            }
        }
        // Undispatched for a revocation: the policy revokes synchronously before this call returns.
        val start = if (enabled) CoroutineStart.DEFAULT else CoroutineStart.UNDISPATCHED
        scope.launch(start = start) {
            val result = runUpdate { policy.setFeatureEnabled(feature, enabled) }
            finishFeature(
                feature,
                request,
                if (result is OnlineConsentUpdateResult.Failed) OnlineSettingsFailure.FEATURE_NOT_SAVED else null
            )
        }
    }

    /** Clears cached search results and unsaved downloads only; never saved assets. */
    fun clearTemporaryData() {
        synchronized(lock) {
            val current = requests.value
            if (current.clearingTemporaryData) return
            requests.value = current.copy(clearingTemporaryData = true, temporaryDataResult = null)
        }
        scope.launch {
            val cleared = try {
                temporaryData.clear()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            val remaining = runCatching { temporaryData.hasData() }.getOrDefault(true)
            mutate {
                it.copy(
                    clearingTemporaryData = false,
                    hasTemporaryData = remaining,
                    temporaryDataResult = if (cleared && !remaining) {
                        OnlineTemporaryDataResult.CLEARED
                    } else {
                        OnlineTemporaryDataResult.FAILED
                    }
                )
            }
        }
    }

    private fun finishMaster(request: Long, failure: OnlineSettingsFailure?) = mutate {
        // A newer request owns the in-progress state and the outcome.
        if (it.masterRequest != request) it else it.copy(masterChange = null, failure = failure ?: it.failure)
    }

    private fun finishFeature(feature: OnlineFeature, request: Long, failure: OnlineSettingsFailure?) = mutate {
        // A newer request for this feature owns its saving state and its outcome.
        if (it.featureRequests[feature] != request) {
            it
        } else {
            it.copy(featureRequests = it.featureRequests - feature, failure = failure ?: it.failure)
        }
    }

    private inline fun mutate(transform: (Requests) -> Requests) = synchronized(lock) {
        requests.value = transform(requests.value)
    }

    /** The policy reports write failures as results; anything else is treated the same way. */
    private suspend fun runUpdate(update: suspend () -> OnlineConsentUpdateResult): OnlineConsentUpdateResult =
        try {
            update()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            OnlineConsentUpdateResult.Failed(failure)
        }

    private fun present(access: OnlineAccessState, requests: Requests): OnlineSettingsUiState {
        val record = access.consent.record
        val enabled = access.isMasterAuthorized
        return OnlineSettingsUiState(
            loadStatus = access.consent.loadStatus,
            onlineEnabled = enabled,
            disclosureVersion = access.currentDisclosureVersion,
            disclosureRenewalRequired = access.consent.isLoaded && record.masterEnabled &&
                record.acknowledgedDisclosureVersion > 0 && !access.isDisclosureAcknowledged &&
                !access.masterRevocationPending,
            revocationNotSaved = requests.masterChange == null && access.masterRevocationPending &&
                !access.masterRevocationRecorded && record.masterEnabled && access.isDisclosureAcknowledged,
            masterChange = requests.masterChange,
            unmeteredOnly = record.unmeteredOnly,
            savingUnmetered = requests.savingUnmetered,
            features = availableFeatures.map { setting ->
                OnlineFeatureSettingState(
                    setting = setting,
                    enabled = access.isAuthorized(setting.feature),
                    saving = setting.feature in requests.featureRequests,
                    renewalRequired = access.needsRenewedConsent(setting.feature)
                )
            },
            failure = requests.failure,
            hasTemporaryData = requests.hasTemporaryData,
            clearingTemporaryData = requests.clearingTemporaryData,
            temporaryDataResult = requests.temporaryDataResult
        )
    }

    companion object {
        @Volatile
        private var instance: OnlineSettingsController? = null

        fun shared(context: Context): OnlineSettingsController =
            instance ?: synchronized(this) {
                instance ?: OnlineSettingsController(
                    policy = OnlineAccessPolicy.getInstance(context.applicationContext),
                    temporaryData = OperationManagerTemporaryData()
                ).also { instance = it }
            }
    }
}
