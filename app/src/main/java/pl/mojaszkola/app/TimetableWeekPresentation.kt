package pl.mojaszkola.app

internal enum class TimetableWeekRefreshStatus { UPDATED, CACHED_FALLBACK, NOT_AVAILABLE }

internal fun resolveTimetableWeekRefreshStatus(
    refreshSucceeded: Boolean,
    cachedWeekAvailable: Boolean
): TimetableWeekRefreshStatus = when {
    refreshSucceeded && cachedWeekAvailable -> TimetableWeekRefreshStatus.UPDATED
    cachedWeekAvailable -> TimetableWeekRefreshStatus.CACHED_FALLBACK
    else -> TimetableWeekRefreshStatus.NOT_AVAILABLE
}

/** Returns true only while a valid lesson time interval is in progress. */
internal fun isLessonInProgress(start: String, end: String, now: java.time.LocalTime): Boolean {
    fun parse(value: String): java.time.LocalTime? =
        runCatching { java.time.LocalTime.parse(value.trim().take(5)) }.getOrNull()

    val startTime = parse(start) ?: return false
    val endTime = parse(end) ?: return false
    return !now.isBefore(startTime) && now.isBefore(endTime)
}
