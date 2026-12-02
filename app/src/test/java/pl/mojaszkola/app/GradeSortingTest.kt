package pl.mojaszkola.app

import org.junit.Assert.assertEquals
import org.junit.Test
import pl.mojaszkola.app.protocol.LibrusGrade

class GradeSortingTest {
    @Test fun sortsNewestGradeDatesFirstRegardlessOfInputOrder() {
        val grades = listOf(
            grade("old", "2026-10-01"),
            grade("newest", "2026-12-02"),
            grade("middle", "2026-11-15")
        )

        assertEquals(
            listOf("newest", "middle", "old"),
            sortGradesNewestFirst(grades).map { it.id }
        )
    }

    @Test fun usesAddedDateWhenGradeDateIsMissingOrInvalid() {
        val grades = listOf(
            grade("older-added", "", "2026-11-01"),
            grade("newer-added", "not-a-date", "2026-12-01"),
            grade("dated", "2026-11-20", "2026-11-21")
        )

        assertEquals(
            listOf("newer-added", "dated", "older-added"),
            sortGradesNewestFirst(grades).map { it.id }
        )
    }

    @Test fun putsRecordsWithoutAnyUsableDateLast() {
        val grades = listOf(
            grade("undated-b", ""),
            grade("dated", "2026-12-01"),
            grade("undated-a", "", "invalid")
        )

        assertEquals(
            listOf("dated", "undated-a", "undated-b"),
            sortGradesNewestFirst(grades).map { it.id }
        )
    }

    @Test fun acceptsPolishDisplayDates() {
        val grades = listOf(
            grade("older", "01.11.2026"),
            grade("newer", "02.12.2026")
        )

        assertEquals(listOf("newer", "older"), sortGradesNewestFirst(grades).map { it.id })
    }

    private fun grade(id: String, date: String, addedDate: String = "") = LibrusGrade(
        id = id,
        value = "5",
        subject = "Mathematics",
        category = "Test",
        date = date,
        semester = "",
        teacher = "",
        comment = "",
        addedDate = addedDate
    )
}
