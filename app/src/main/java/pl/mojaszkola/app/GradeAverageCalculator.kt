package pl.mojaszkola.app

import java.util.Locale
import pl.mojaszkola.app.protocol.LibrusGrade

internal data class SubjectGradeAverage(
    val subject: String,
    val average: Double?,
    val gradeCount: Int,
    val pointAverage: Double?,
    val pointGradeCount: Int
)

/**
 * Computes weighted averages for ordinary 0–100 grades and point-grade
 * percentages independently. Semester/year grades (0–6) and forecasts are
 * retained in the grade list but are never mixed into the current average.
 */
internal fun calculateSubjectGradeAverages(grades: List<LibrusGrade>): List<SubjectGradeAverage> =
    grades.groupBy { it.subject.ifBlank { "Inny przedmiot" } }
        .map { (subject, subjectGrades) ->
            var weightedTotal = 0.0
            var totalWeight = 0.0
            var count = 0
            subjectGrades.forEach { grade ->
                if (grade.sourceType != "standard" || !grade.countsToAverage ||
                    grade.isForecast || grade.isFinalGrade) return@forEach
                val match = Regex("^([0-9]{1,3}(?:[.,][0-9]+)?)([+-])?$")
                    .matchEntire(grade.value.trim()) ?: return@forEach
                val base = match.groupValues[1].replace(',', '.').toDoubleOrNull()
                    ?.takeIf { it.isFinite() && it in 0.0..100.0 } ?: return@forEach
                if (base == 0.0 && (!grade.countZero || match.groupValues[2].isNotEmpty())) return@forEach
                val modifier = when (match.groupValues[2]) {
                    "+" -> grade.plusValue
                    "-" -> -grade.minusValue
                    else -> 0.0
                }
                val numeric = (base + modifier).coerceIn(0.0, 100.0)
                val weight = grade.weight
                if (!weight.isFinite() || weight <= 0.0) return@forEach
                weightedTotal += numeric * weight
                totalWeight += weight
                count++
            }
            val pointPercentages = subjectGrades.asSequence()
                .filter { it.sourceType == "point" }
                .mapNotNull { it.percentage?.takeIf { value -> value.isFinite() && value in 0.0..100.0 } }
                .toList()
            SubjectGradeAverage(
                subject = subject,
                average = if (totalWeight > 0.0) weightedTotal / totalWeight else null,
                gradeCount = count,
                pointAverage = pointPercentages.takeIf { it.isNotEmpty() }?.average(),
                pointGradeCount = pointPercentages.size
            )
        }
        .sortedBy { it.subject.lowercase(Locale.ROOT) }
