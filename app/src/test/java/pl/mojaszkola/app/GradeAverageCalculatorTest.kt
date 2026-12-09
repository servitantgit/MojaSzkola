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
        percentage: Double? = null,
        forecast: Boolean = false,
        finalGrade: Boolean = false
    ) = LibrusGrade(
        id = id, value = value, subject = "Matematyka", category = "", date = "",
        semester = "I", teacher = "", comment = "", sourceType = source,
        percentage = percentage, weight = weight, countsToAverage = counts,
        plusValue = plus, minusValue = minus, countZero = countZero,
        isForecast = forecast, isFinalGrade = finalGrade
    )

    @Test fun calculatesWeightedAverageForOrdinaryPercentageGrades() {
        val result = calculateSubjectGradeAverages(listOf(
            grade("1", "95", weight = 2.0),
            grade("2", "87", weight = 1.0),
            grade("3", "100", weight = 1.0)
        )).single()
        assertEquals(94.25, result.average!!, 0.0001)
        assertEquals(3, result.gradeCount)
        assertNull(result.pointAverage)
    }

    @Test fun appliesSchoolPlusAndMinusRulesToPercentageGrades() {
        val result = calculateSubjectGradeAverages(listOf(
            grade("1", "85", weight = 2.0),
            grade("2", "74+", plus = 0.75),
            grade("3", "63-", minus = 0.5)
        )).single()
        assertEquals((85.0 * 2.0 + 74.75 + 62.5) / 4.0, result.average!!, 0.0001)
        assertEquals(3, result.gradeCount)
    }

    @Test fun calculatesPointPercentagesSeparatelyFromOrdinaryGrades() {
        val result = calculateSubjectGradeAverages(listOf(
            grade("1", "95", source = "standard"),
            grade("2", "95", source = "point", percentage = 95.0),
            grade("3", "87", source = "point", percentage = 87.0),
            grade("4", "100", source = "point", percentage = 100.0)
        )).single()
        assertEquals(95.0, result.average!!, 0.0001)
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

    @Test fun excludesForecastsFinalGradesAndNonCountingGrades() {
        val result = calculateSubjectGradeAverages(listOf(
            grade("1", "95"),
            grade("2", "5", forecast = true),
            grade("3", "6", finalGrade = true),
            grade("4", "87", counts = false)
        )).single()
        assertEquals(95.0, result.average!!, 0.0001)
        assertEquals(1, result.gradeCount)
    }

    @Test fun doesNotCountZeroUnlessSchoolAllowsIt() {
        val excluded = calculateSubjectGradeAverages(listOf(grade("1", "0"))).single()
        assertNull(excluded.average)
        assertEquals(0, excluded.gradeCount)
        val included = calculateSubjectGradeAverages(listOf(grade("2", "0", countZero = true))).single()
        assertEquals(0.0, included.average!!, 0.0001)
        assertEquals(1, included.gradeCount)
    }

    @Test fun rejectsValuesOutsideThePercentageScaleAndZeroWeight() {
        val result = calculateSubjectGradeAverages(listOf(
            grade("1", "101"),
            grade("2", "6", finalGrade = true),
            grade("3", "4", weight = 0.0),
            grade("4", "72", weight = 1.0)
        )).single()
        assertEquals(72.0, result.average!!, 0.0001)
        assertEquals(1, result.gradeCount)
    }
}
