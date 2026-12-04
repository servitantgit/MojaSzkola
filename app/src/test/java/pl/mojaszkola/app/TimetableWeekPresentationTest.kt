package pl.mojaszkola.app

import org.junit.Assert.assertEquals
import org.junit.Test

class TimetableWeekPresentationTest {
    @Test fun successfulRefreshClearsStatus() {
        assertEquals(TimetableWeekRefreshStatus.UPDATED, resolveTimetableWeekRefreshStatus(true, true))
    }

    @Test fun failedRefreshKeepsCachedWeekVisible() {
        assertEquals(TimetableWeekRefreshStatus.CACHED_FALLBACK, resolveTimetableWeekRefreshStatus(false, true))
    }

    @Test fun failedFirstDownloadReportsUnavailableWeek() {
        assertEquals(TimetableWeekRefreshStatus.NOT_AVAILABLE, resolveTimetableWeekRefreshStatus(false, false))
    }
}
