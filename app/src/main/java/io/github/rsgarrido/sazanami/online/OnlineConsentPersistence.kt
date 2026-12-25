package io.github.rsgarrido.sazanami.online

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Durable storage for online consent. Kept apart from general app preferences and backups. */
interface OnlineConsentPersistence {
    /** Committed records in commit order. Fails if the stored consent cannot be read or decoded. */
    val records: Flow<OnlineConsentRecord>

    /** Atomically applies [transform], advancing the revision. Returns the committed record. */
    suspend fun update(transform: (OnlineConsentRecord) -> OnlineConsentRecord): OnlineConsentRecord

    /** Replaces all stored consent with denied defaults, even if the stored values are invalid. */
    suspend fun reset(): OnlineConsentRecord
}

internal class DataStoreOnlineConsentPersistence(
    private val dataStore: DataStore<Preferences>
) : OnlineConsentPersistence {
    override val records: Flow<OnlineConsentRecord> = dataStore.data.map(OnlineConsentCodec::decode)

    override suspend fun update(
        transform: (OnlineConsentRecord) -> OnlineConsentRecord
    ): OnlineConsentRecord {
        val committed = dataStore.edit { preferences ->
            val current = OnlineConsentCodec.decode(preferences)
            val next = transform(current).copy(revision = current.revision + 1L)
            OnlineConsentCodec.encode(next, preferences)
        }
        return OnlineConsentCodec.decode(committed)
    }

    override suspend fun reset(): OnlineConsentRecord {
        val committed = dataStore.edit { preferences ->
            val revision = OnlineConsentCodec.readRevisionOrZero(preferences)
            preferences.clear()
            OnlineConsentCodec.encode(OnlineConsentRecord(revision = revision + 1L), preferences)
        }
        return OnlineConsentCodec.decode(committed)
    }

    companion object {
        const val DATASTORE_FILE = "online_features.preferences_pb"

        fun create(
            context: Context,
            scope: CoroutineScope,
            dataStoreFileName: String = DATASTORE_FILE
        ): DataStoreOnlineConsentPersistence = DataStoreOnlineConsentPersistence(
            PreferenceDataStoreFactory.create(
                // An unreadable file is replaced by denied defaults rather than left blocking.
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                // No legacy migrations: consent never existed before, so upgrades start denied.
                migrations = emptyList(),
                scope = scope,
                produceFile = { context.applicationContext.preferencesDataStoreFile(dataStoreFileName) }
            )
        )
    }
}

internal object OnlineConsentCodec {
    val masterEnabled = booleanPreferencesKey("online_master_enabled")
    val enabledFeatures = stringSetPreferencesKey("online_enabled_features")
    val acknowledgedDisclosureVersion = intPreferencesKey("online_acknowledged_disclosure_version")
    val unmeteredOnly = booleanPreferencesKey("online_unmetered_only")
    val revision = longPreferencesKey("online_consent_revision")

    /** One entry for each category: its storage id and the version of its disclosure. */
    val acknowledgedFeatureDisclosures = stringSetPreferencesKey("online_acknowledged_feature_disclosures")

    /** Throws if a stored value has an unexpected type. Callers must treat that as denied. */
    fun decode(preferences: Preferences): OnlineConsentRecord {
        val values = preferences.asMap()
        return OnlineConsentRecord(
            masterEnabled = values.typed<Boolean>(masterEnabled) ?: false,
            enabledFeatures = values.stringSet(enabledFeatures)
                .mapNotNullTo(linkedSetOf(), OnlineFeature::fromStorageId),
            acknowledgedDisclosureVersion =
                (values.typed<Int>(acknowledgedDisclosureVersion) ?: 0).coerceAtLeast(0),
            unmeteredOnly = values.typed<Boolean>(unmeteredOnly) ?: false,
            revision = (values.typed<Long>(revision) ?: 0L).coerceAtLeast(0L),
            acknowledgedFeatureDisclosures = decodeFeatureDisclosures(values.stringSet(acknowledgedFeatureDisclosures))
        )
    }

    fun encode(record: OnlineConsentRecord, preferences: MutablePreferences) {
        preferences[masterEnabled] = record.masterEnabled
        preferences[enabledFeatures] = record.enabledFeatures.mapTo(linkedSetOf(), OnlineFeature::storageId)
        preferences[acknowledgedDisclosureVersion] = record.acknowledgedDisclosureVersion.coerceAtLeast(0)
        preferences[unmeteredOnly] = record.unmeteredOnly
        preferences[revision] = record.revision.coerceAtLeast(0L)
        preferences[acknowledgedFeatureDisclosures] = record.acknowledgedFeatureDisclosures
            .mapTo(linkedSetOf()) { (feature, version) -> "${feature.storageId}$VERSION_SEPARATOR${version.coerceAtLeast(0)}" }
    }

    /** What cannot be read counts as nothing accepted, and of several entries for a category the earliest counts. */
    private fun decodeFeatureDisclosures(entries: Set<String>): Map<OnlineFeature, Int> = buildMap {
        entries.forEach { entry ->
            val feature = OnlineFeature.fromStorageId(entry.substringBefore(VERSION_SEPARATOR)) ?: return@forEach
            val version = entry.substringAfter(VERSION_SEPARATOR, "").toIntOrNull()?.coerceAtLeast(0) ?: 0
            put(feature, minOf(version, get(feature) ?: version))
        }
    }

    private const val VERSION_SEPARATOR = ':'

    fun readRevisionOrZero(preferences: Preferences): Long =
        (preferences.asMap()[revision] as? Long)?.coerceAtLeast(0L) ?: 0L

    private inline fun <reified T : Any> Map<Preferences.Key<*>, Any>.typed(key: Preferences.Key<*>): T? {
        val value = this[key] ?: return null
        return value as? T ?: throw IllegalStateException("Invalid online consent value: ${key.name}")
    }

    private fun Map<Preferences.Key<*>, Any>.stringSet(key: Preferences.Key<*>): Set<String> {
        val value = this[key] ?: return emptySet()
        val set = value as? Set<*> ?: throw IllegalStateException("Invalid online consent value: ${key.name}")
        return set.mapTo(linkedSetOf()) { element ->
            element as? String ?: throw IllegalStateException("Invalid online consent value: ${key.name}")
        }
    }
}
