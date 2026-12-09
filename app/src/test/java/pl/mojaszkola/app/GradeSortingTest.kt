package pl.mojaszkola.app

import org.junit.Assert.assertEquals
import org.junit.Test
import pl.mojaszkola.app.protocol.LibrusGrade
import pl.mojaszkola.app.protocol.LibrusClassMetadata
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonPrimitive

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

    @Test fun formatsGradeTableDateAsShortDayMonthYear() {
        assertEquals("30.06.26", formatGradeShortDate("2026-06-30"))
        assertEquals("09.12.26", formatGradeShortDate("2026-12-09"))
        assertEquals("02.12.26", formatGradeShortDate("02.12.2026"))
        assertEquals(null, formatGradeShortDate("Test sprawdzianu"))
        assertEquals(null, formatGradeShortDate(""))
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


    @Test fun assignsSemestersUsingTheSchoolSpecificInclusiveBoundary() {
        val metadata = LibrusClassMetadata(buildJsonObject {
            put("BeginSchoolYear", JsonPrimitive("2026-09-01"))
            put("EndFirstSemester", JsonPrimitive("2027-01-29"))
            put("EndSchoolYear", JsonPrimitive("2027-06-25"))
        })
        val grades = listOf(
            grade("last-first-day", "2027-01-29").copy(semester = ""),
            grade("first-second-day", "2027-01-30").copy(semester = ""),
            grade("earlier", "2026-09-02").copy(semester = "")
        )

        assertEquals(
            listOf("first", "second", "first"),
            grades.map { gradeSemesterKey(it, metadata) }
        )
        assertEquals(java.time.LocalDate.parse("2027-01-29"), firstSemesterEndDate(metadata))
    }

    @Test fun preservesLibrusSemesterWhenBoundaryOrGradeDateIsUnavailable() {
        val metadataWithoutBoundary = LibrusClassMetadata(buildJsonObject {
            put("BeginSchoolYear", JsonPrimitive("2026-09-01"))
        })
        assertEquals("second", gradeSemesterKey(grade("fallback", "2027-02-01").copy(semester = "2"), metadataWithoutBoundary))
        assertEquals("first", gradeSemesterKey(grade("undated", "").copy(semester = "1"), metadataWithoutBoundary))

        val metadata = LibrusClassMetadata(buildJsonObject {
            put("BeginSchoolYear", JsonPrimitive("2026-09-01"))
            put("EndFirstSemester", JsonPrimitive("2027-01-29"))
            put("EndSchoolYear", JsonPrimitive("2027-06-25"))
        })
        assertEquals("second", gradeSemesterKey(grade("outside-year", "2027-08-01").copy(semester = "2"), metadata))
        assertEquals("first", gradeSemesterKey(grade("undated-with-boundary", "").copy(semester = "1"), metadata))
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
    @Test fun prefersSemesterAssignedByLibrusOverCalendarBoundary() {
        val metadata = LibrusClassMetadata(
            kotlinx.serialization.json.buildJsonObject {
                put("BeginSchoolYear", "2026-09-01")
                put("EndFirstSemester", "2027-01-31")
                put("EndSchoolYear", "2027-06-30")
            }
        )
        val grade = LibrusGrade(
            id = "semester-check", value = "5", subject = "Math", category = "",
            date = "2027-02-02", semester = "I", teacher = "", comment = ""
        )
        assertEquals("first", gradeSemesterKey(grade, metadata))
    }

}
