package io.github.rsgarrido.sazanami.online

import java.util.Locale

/**
 * Identity of one search: provider, feature and the provider-specific parameters. Parameters can
 * contain music metadata, so [toString] never includes them.
 */
class OnlineSearchKey(
    val providerId: String,
    val feature: OnlineFeature,
    parameters: Map<String, String>
) {
    /** Sorted and normalized so equivalent searches share one entry. */
    val parameters: Map<String, String> = parameters.entries
        .associate { (name, value) -> name.lowercase(Locale.ROOT) to value.trim() }
        .toSortedMap()

    override fun equals(other: Any?): Boolean =
        other is OnlineSearchKey && other.providerId == providerId &&
            other.feature == feature && other.parameters == parameters

    override fun hashCode(): Int = (providerId.hashCode() * 31 + feature.hashCode()) * 31 + parameters.hashCode()

    override fun toString(): String = "OnlineSearchKey($providerId, $feature, ${parameters.size} parameters)"
}

/**
 * Disposable, in-memory cache of search results (candidate lists), never of content the user has
 * accepted. Bounded by entry count (least recently used evicted first) and by age.
 *
 * Authorization-aware: an entry remembers the ticket of the operation that produced it and is
 * served only to a caller holding a currently valid ticket for the same feature, and only while
 * the producing ticket is itself still valid. Revoking access (master or the feature) therefore
 * makes earlier entries unreachable even before they are cleared, and re-enabling never revives
 * them.
 */
class OnlineSearchCache internal constructor(
    private val isValid: (OnlineAuthorizationTicket) -> Boolean,
    private val clock: OnlineClock = MonotonicOnlineClock,
    val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    val maxAgeMillis: Long = DEFAULT_MAX_AGE_MILLIS
) {
    private class Entry(val value: Any, val ticket: OnlineAuthorizationTicket, val storedAt: Long)

    // Access-ordered: iteration starts at the least recently used entry.
    private val entries = LinkedHashMap<OnlineSearchKey, Entry>(16, 0.75f, true)

    init {
        require(maxEntries > 0 && maxAgeMillis > 0L)
    }

    val size: Int get() = synchronized(entries) { entries.size }

    /** Null on a miss, an expired or no-longer-authorized entry, or a value of another type. */
    fun <V : Any> get(key: OnlineSearchKey, ticket: OnlineAuthorizationTicket, type: Class<V>): V? {
        if (ticket.feature != key.feature || !isValid(ticket)) return null
        synchronized(entries) {
            val entry = entries[key] ?: return null
            if (isExpired(entry) || !isValid(entry.ticket)) {
                entries.remove(key)
                return null
            }
            return if (type.isInstance(entry.value)) type.cast(entry.value) else null
        }
    }

    /** Stores [value] only if [ticket] is valid for the key's feature at this moment. */
    fun put(key: OnlineSearchKey, ticket: OnlineAuthorizationTicket, value: Any): Boolean {
        if (ticket.feature != key.feature || !isValid(ticket)) return false
        synchronized(entries) {
            entries[key] = Entry(value, ticket, clock.nowMillis())
            while (entries.size > maxEntries) {
                val eldest = entries.keys.iterator()
                eldest.next()
                eldest.remove()
            }
        }
        return true
    }

    fun clear() = synchronized(entries) { entries.clear() }

    fun clear(feature: OnlineFeature) = removeWhere { key, _ -> key.feature == feature }

    fun clear(providerId: String) = removeWhere { key, _ -> key.providerId == providerId }

    /** Drops expired entries and entries whose producing authorization has ended. */
    fun prune() = removeWhere { _, entry -> isExpired(entry) || !isValid(entry.ticket) }

    private fun isExpired(entry: Entry): Boolean = clock.nowMillis() - entry.storedAt >= maxAgeMillis

    private fun removeWhere(predicate: (OnlineSearchKey, Entry) -> Boolean) = synchronized(entries) {
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val (key, entry) = iterator.next()
            if (predicate(key, entry)) iterator.remove()
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 64
        const val DEFAULT_MAX_AGE_MILLIS = 15L * 60L * 1000L
    }
}
