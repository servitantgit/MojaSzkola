package pl.mojaszkola.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pl.mojaszkola.app.protocol.LibrusGrade

class GradeAverageCalculatorTest {
    private fun grade(
        id: String,
        value: String,
        weight: Double = 1.0,
        counts: Boolean = true,
        source: String = "standard",
        plus: Double = 0.5,
        minus: Double = 0.25,
        countZero: Boolean = false,
        percentage: Double? = null
    ) = LibrusGrade(
        id = id, value = value, subject = "Matematyka", category = "", date = "",
        semester = "I", teacher = "", comment = "", sourceType = source,
        percentage = percentage, weight = weight, countsToAverage = counts,
        plusValue = plus, minusValue = minus, countZero = countZero
    )

    @Test fun calculatesWeightedAverageWithSchoolPlusAndMinusRules() {
        val result = calculateSubjectGradeAverages(listOf(
            grade("1", "5", weight = 2.0),
            grade("2", "4+", weight = 1.0, plus = 0.75),
            grade("3", "3-", weight = 3.0, minus = 0.5)
        )).single()
        assertEquals(22.25 / 6.0, result.average!!, 0.0001)
        assertEquals(3, result.gradeCount)
        assertNull(result.pointAverage)
        assertEquals(0, result.pointGradeCount)
    }

    @Test fun calculatesPointPercentagesSeparatelyFromOrdinaryGrades() {
        val result = calculateSubjectGradeAverages(listOf(
            grade("1", "5", source = "standard"),
            grade("2", "95", source = "point", percentage = 95.0),
            grade("3", "87", source = "point", percentage = 87.0),
            grade("4", "100", source = "point", percentage = 100.0)
        )).single()
        assertEquals(5.0, result.average!!, 0.0001)
        assertEquals(1, result.gradeCount)
        assertEquals(94.0, result.pointAverage!!, 0.0001)
        assertEquals(3, result.pointGradeCount)
    }

    @Test fun ignoresPointGradesWithoutLibrusPercentageMetadata() {
        val result = calculateSubjectGradeAverages(listOf(
            grade("1", "95", source = "point")
        )).single()
        assertNull(result.average)
        assertNull(result.pointAverage)
        assertEquals(0, result.pointGradeCount)
    }

    @Test fun ignoresNonCountingSymbolsAndNonStandardGradeSources() {
        val result = calculateSubjectGradeAverages(listOf(
            grade("1", "5"),
            grade("2", "bz"),
            grade("3", "+"),
            grade("4", "6", counts = false),
            grade("5", "95", source = "point", percentage = 95.0)
        )).single()
        assertEquals(5.0, result.average!!, 0.0001)
        assertEquals(1, result.gradeCount)
        assertEquals(95.0, result.pointAverage!!, 0.0001)
        assertEquals(1, result.pointGradeCount)
    }

    @Test fun doesNotCountZeroUnlessSchoolAllowsIt() {
        val excluded = calculateSubjectGradeAverages(listOf(grade("1", "0"))).single()
        assertNull(excluded.average)
        assertEquals(0, excluded.gradeCount)
        val included = calculateSubjectGradeAverages(listOf(grade("2", "0", countZero = true))).single()
        assertEquals(0.0, included.average!!, 0.0001)
        assertEquals(1, included.gradeCount)
    }

    @Test fun zeroWeightDoesNotAffectAverageOrCount() {
        val result = calculateSubjectGradeAverages(listOf(
            grade("1", "6", weight = 0.0),
            grade("2", "4", weight = 1.0)
        )).single()
        assertEquals(4.0, result.average!!, 0.0001)
        assertEquals(1, result.gradeCount)
    }
}
