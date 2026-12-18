package io.github.rsgarrido.sazanami.online

import java.io.IOException

/**
 * In-memory revocation journal that outlives policy instances, so a new policy over the same
 * journal and persistence models a process restart. Operations can be made to fail.
 */
internal class FakeOnlineRevocationJournal(
    master: Boolean = false,
    features: Set<OnlineFeature> = emptySet()
) : OnlineRevocationJournal {
    @Volatile var master: Boolean = master
    @Volatile var features: Set<OnlineFeature> = features
    @Volatile var failReads = false
    @Volatile var failRecords = false
    @Volatile var failClears = false

    val marks: OnlineRevocationMarks get() = OnlineRevocationMarks(master, features)

    override fun read(): OnlineRevocationMarks {
        if (failReads) throw IOException("unreadable journal")
        return marks
    }

    @Synchronized override fun recordMaster() {
        if (failRecords) throw IOException("journal full")
        master = true
    }

    @Synchronized override fun recordFeatures(features: Set<OnlineFeature>) {
        if (failRecords) throw IOException("journal full")
        this.features = this.features + features
    }

    @Synchronized override fun clearMaster() {
        if (failClears) throw IOException("journal read-only")
        master = false
    }

    @Synchronized override fun clearFeature(feature: OnlineFeature) {
        if (failClears) throw IOException("journal read-only")
        features = features - feature
    }

    @Synchronized override fun clearAll() {
        if (failClears) throw IOException("journal read-only")
        master = false
        features = emptySet()
    }
}
