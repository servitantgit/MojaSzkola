package pl.mojaszkola.app

import java.util.Locale
import pl.mojaszkola.app.protocol.LibrusGrade

internal data class SubjectGradeAverage(
    val subject: String,
    val average: Double?,
    val gradeCount: Int
)

/**
 * Computes a weighted average only from ordinary numeric grades that Librus
 * marks as counting towards the average. Symbols and other grade sources are
 * deliberately excluded.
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
            SubjectGradeAverage(
                subject = subject,
                average = if (totalWeight > 0.0) weightedTotal / totalWeight else null,
                gradeCount = count
            )
        }
        .sortedBy { it.subject.lowercase(Locale.ROOT) }
