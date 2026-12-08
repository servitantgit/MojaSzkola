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

    @Test fun sortsGradesOldestFirstForSubjectTableAndKeepsUndatedLast() {
        val grades = listOf(
            grade("newest", "2026-12-02"),
            grade("undated", ""),
            grade("oldest", "2026-10-01"),
            grade("middle", "2026-11-15")
        )

        assertEquals(
            listOf("oldest", "middle", "newest", "undated"),
            sortGradesOldestFirst(grades).map { it.id }
        )
    }

    @Test fun acceptsPolishDisplayDates() {
        val grades = listOf(
            grade("older", "01.11.2026"),
            grade("newer", "02.12.2026")
        )

        assertEquals(listOf("newer", "older"), sortGradesNewestFirst(grades).map { it.id })
    }


    @Test fun usesOnlyStoredPointGradePercentageForColorClassification() {
        assertEquals(80, gradePercentage(grade("point", "2026-12-01").copy(percentage = 80.0)))
        assertEquals(95, gradePercentage(grade("point", "2026-12-01").copy(percentage = 95.0)))
        assertEquals(null, gradePercentage(grade("standard", "2026-12-01").copy(value = "5")))
        assertEquals(null, gradePercentage(grade("text", "2026-12-01").copy(value = "80%")))
        assertEquals(null, gradePercentage(grade("point", "2026-12-01").copy(percentage = 101.0)))
    }

    @Test fun removesOnlyInsignificantDecimalZeroesFromGradeLabels() {
        val cases = listOf(
            "0.00" to "0",
            "1.00" to "1",
            "87.00" to "87",
            "100.0" to "100",
            "100." to "100",
            "9.50" to "9.5",
            "9,25" to "9.25",
            "5+" to "5+",
            "bardzo dobry" to "bardzo dobry"
        )
        cases.forEach { (input, expected) ->
            assertEquals(expected, formatGradeValue(input))
        }
    }


    @Test fun groupsChronologyByCalendarMonthNewestFirst() {
        val grades = listOf(
            grade("november", "2026-11-03"),
            grade("december-old", "2026-12-01"),
            grade("december-new", "2026-12-08"),
            grade("october", "2026-10-28")
        )

        val groups = groupGradesByMonthNewestFirst(grades)
        assertEquals(
            listOf("2026-12", "2026-11", "2026-10"),
            groups.map { it.first.toString() }
        )
        assertEquals(
            listOf("december-new", "december-old"),
            groups.first().second.map { it.id }
        )
    }

    @Test fun putsUndatedGradesIntoFinalChronologyGroup() {
        val grades = listOf(grade("undated", ""), grade("dated", "2026-12-01"))

        val groups = groupGradesByMonthNewestFirst(grades)
        assertEquals(listOf("2026-12", null), groups.map { it.first?.toString() })
        assertEquals(listOf("undated"), groups.last().second.map { it.id })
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
