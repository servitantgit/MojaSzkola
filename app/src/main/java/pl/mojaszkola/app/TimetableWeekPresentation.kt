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
