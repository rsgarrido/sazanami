package io.github.rsgarrido.sazanami.ui.statistics

import io.github.rsgarrido.sazanami.data.AnalyticsBucketGranularity
import io.github.rsgarrido.sazanami.data.ListeningTrendBucket
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

internal enum class CompactDurationUnit {
    MINUTES,
    HOURS,
    DAYS
}

internal data class CompactDurationValue(
    val amount: Long,
    val unit: CompactDurationUnit
)

internal fun compactDurationValue(milliseconds: Long): CompactDurationValue {
    val safe = milliseconds.coerceAtLeast(0L)
    return when {
        safe >= 86_400_000L -> CompactDurationValue(safe / 86_400_000L, CompactDurationUnit.DAYS)
        safe >= 3_600_000L -> CompactDurationValue(safe / 3_600_000L, CompactDurationUnit.HOURS)
        safe == 0L -> CompactDurationValue(0L, CompactDurationUnit.MINUTES)
        else -> CompactDurationValue(1L + (safe - 1L) / 60_000L, CompactDurationUnit.MINUTES)
    }
}

internal fun formatTrendCount(value: Long, locale: Locale = Locale.getDefault()): String =
    NumberFormat.getIntegerInstance(locale).format(value.coerceAtLeast(0L))

internal data class TrendDatePatterns(
    val hour: String = "h a",
    val monthDay: String = "MMM d",
    val monthYear: String = "MMM yyyy"
)

internal fun formatTrendBucketLabel(
    bucket: ListeningTrendBucket,
    allBuckets: List<ListeningTrendBucket>,
    zoneId: ZoneId,
    locale: Locale = Locale.getDefault(),
    patterns: TrendDatePatterns = TrendDatePatterns()
): String {
    val start = Instant.ofEpochMilli(bucket.startInclusive).atZone(zoneId)
    return when (bucket.granularity) {
        AnalyticsBucketGranularity.HOUR -> {
            val localHour = start.toLocalDateTime().truncatedTo(ChronoUnit.HOURS)
            val repeated = allBuckets.count {
                Instant.ofEpochMilli(it.startInclusive).atZone(zoneId)
                    .toLocalDateTime().truncatedTo(ChronoUnit.HOURS) == localHour
            } > 1
            DateTimeFormatter.ofPattern(if (repeated) "${patterns.hour} O" else patterns.hour, locale).format(start)
        }
        AnalyticsBucketGranularity.DAY -> DateTimeFormatter.ofPattern(
            if (allBuckets.size <= 7) "EEE" else patterns.monthDay,
            locale
        ).format(start)
        AnalyticsBucketGranularity.MONTH -> {
            val crossesYear = allBuckets.asSequence()
                .map { Instant.ofEpochMilli(it.startInclusive).atZone(zoneId).year }
                .distinct().take(2).count() > 1
            DateTimeFormatter.ofPattern(if (crossesYear) patterns.monthYear else "MMM", locale).format(start)
        }
        AnalyticsBucketGranularity.YEAR -> DateTimeFormatter.ofPattern("yyyy", locale).format(start)
    }
}

internal fun formatTrendPeakPeriod(
    bucket: ListeningTrendBucket,
    zoneId: ZoneId,
    locale: Locale = Locale.getDefault(),
    patterns: TrendDatePatterns = TrendDatePatterns()
): String {
    val start = Instant.ofEpochMilli(bucket.startInclusive).atZone(zoneId)
    val pattern = when (bucket.granularity) {
        AnalyticsBucketGranularity.HOUR -> "${patterns.monthDay}, ${patterns.hour} O"
        AnalyticsBucketGranularity.DAY -> patterns.monthDay
        AnalyticsBucketGranularity.MONTH -> patterns.monthYear
        AnalyticsBucketGranularity.YEAR -> "yyyy"
    }
    return DateTimeFormatter.ofPattern(pattern, locale).format(start)
}
