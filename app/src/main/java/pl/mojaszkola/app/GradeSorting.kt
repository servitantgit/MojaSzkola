package pl.mojaszkola.app

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import pl.mojaszkola.app.protocol.LibrusGrade

/**
 * Sorts grades newest-first independently of the order returned by Librus.
 * The grade date is preferred; the addition date is only a fallback.
 * Records without either usable date are kept at the end.
 */
internal fun sortGradesNewestFirst(grades: List<LibrusGrade>): List<LibrusGrade> =
    grades.sortedWith(
        compareByDescending<LibrusGrade> { grade ->
            parseGradeDate(grade.date) ?: parseGradeDate(grade.addedDate) ?: LocalDate.MIN
        }.thenByDescending { parseGradeDate(it.addedDate) ?: LocalDate.MIN }
            .thenBy { it.id }
    )

internal fun parseGradeDate(raw: String): LocalDate? {
    val value = raw.trim()
    if (value.isBlank()) return null
    runCatching { LocalDate.parse(value.take(10)) }.getOrNull()?.let { return it }
    return runCatching {
        LocalDate.parse(value, DateTimeFormatter.ofPattern("dd.MM.uuuu", Locale.ROOT))
    }.getOrNull()
}

/**
 * Sorts grades oldest-first for the subject-row table.
 * Records without a usable grade or addition date remain at the end.
 */
internal fun sortGradesOldestFirst(grades: List<LibrusGrade>): List<LibrusGrade> =
    grades.sortedWith(
        compareBy<LibrusGrade> { grade ->
            parseGradeDate(grade.date) ?: parseGradeDate(grade.addedDate) ?: LocalDate.MAX
        }.thenBy { parseGradeDate(it.addedDate) ?: LocalDate.MAX }
            .thenBy { it.id }
    )

/**
 * Returns the rounded percentage supplied by Librus point-grade metadata.
 * Ordinary, descriptive and symbolic grades have no percentage and stay neutral.
 */
internal fun gradePercentage(grade: LibrusGrade): Int? =
    grade.percentage?.roundToInt()?.takeIf { it in 0..100 }


/** Groups newest-first grades by calendar month; grades without a usable date stay in a final group. */
internal fun groupGradesByMonthNewestFirst(
    grades: List<LibrusGrade>
): List<Pair<YearMonth?, List<LibrusGrade>>> =
    sortGradesNewestFirst(grades).groupBy { grade ->
        (parseGradeDate(grade.date) ?: parseGradeDate(grade.addedDate))?.let(YearMonth::from)
    }.entries.map { it.key to it.value }
