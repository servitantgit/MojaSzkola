package pl.mojaszkola.app

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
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

private fun parseGradeDate(raw: String): LocalDate? {
    val value = raw.trim()
    if (value.isBlank()) return null
    runCatching { LocalDate.parse(value.take(10)) }.getOrNull()?.let { return it }
    return runCatching {
        LocalDate.parse(value, DateTimeFormatter.ofPattern("dd.MM.uuuu", Locale.ROOT))
    }.getOrNull()
}
