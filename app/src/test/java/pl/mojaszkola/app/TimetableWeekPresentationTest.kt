package pl.mojaszkola.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime

class TimetableWeekPresentationTest {
    @Test fun successfulRefreshWithCachedResultClearsStatus() {
        assertEquals(TimetableWeekRefreshStatus.UPDATED, resolveTimetableWeekRefreshStatus(true, true))
    }

    @Test fun failedRefreshKeepsCachedWeekVisible() {
        assertEquals(TimetableWeekRefreshStatus.CACHED_FALLBACK, resolveTimetableWeekRefreshStatus(false, true))
    }

    @Test fun failedFirstDownloadReportsUnavailableWeek() {
        assertEquals(TimetableWeekRefreshStatus.NOT_AVAILABLE, resolveTimetableWeekRefreshStatus(false, false))
    }

    @Test fun successfulResponseWithoutPersistedWeekDoesNotReportSuccess() {
        assertEquals(TimetableWeekRefreshStatus.NOT_AVAILABLE, resolveTimetableWeekRefreshStatus(true, false))
    }
    @Test fun currentLessonIncludesItsStartAndExcludesItsEnd() {
        assertEquals(true, isLessonInProgress("08:00", "08:45", LocalTime.parse("08:00")))
        assertEquals(true, isLessonInProgress("08:00:00", "08:45:00", LocalTime.parse("08:44:59")))
        assertEquals(false, isLessonInProgress("08:00", "08:45", LocalTime.parse("08:45")))
    }

    @Test fun currentLessonRejectsTimesOutsideTheIntervalAndInvalidValues() {
        assertEquals(false, isLessonInProgress("08:00", "08:45", LocalTime.parse("07:59")))
        assertEquals(false, isLessonInProgress("", "08:45", LocalTime.parse("08:10")))
        assertEquals(false, isLessonInProgress("not-a-time", "08:45", LocalTime.parse("08:10")))
    }

}
