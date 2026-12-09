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
 * Computes ordinary weighted 1–6 averages and point-grade percentage averages
 * independently. The two grading scales are never combined.
 */
internal fun calculateSubjectGradeAverages(grades: List<LibrusGrade>): List<SubjectGradeAverage> =
    grades.groupBy { it.subject.ifBlank { "Inny przedmiot" } }
        .map { (subject, subjectGrades) ->
            var weightedTotal = 0.0
            var totalWeight = 0.0
            var count = 0
            subjectGrades.forEach { grade ->
                if (grade.sourceType != "standard" || !grade.countsToAverage) return@forEach
                val match = Regex("^([0-6])([+-])?$").matchEntire(grade.value.trim()) ?: return@forEach
                val base = match.groupValues[1].toInt()
                if (base == 0 && (!grade.countZero || match.groupValues[2].isNotEmpty())) return@forEach
                val modifier = when (match.groupValues[2]) {
                    "+" -> grade.plusValue
                    "-" -> -grade.minusValue
                    else -> 0.0
                }
                val numeric = base + modifier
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
