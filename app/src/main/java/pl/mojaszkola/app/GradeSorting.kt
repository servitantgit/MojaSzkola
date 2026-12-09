package pl.mojaszkola.app

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import pl.mojaszkola.app.protocol.LibrusGrade
import pl.mojaszkola.app.protocol.LibrusClassMetadata
import kotlinx.serialization.json.JsonPrimitive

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

internal fun formatGradeShortDate(raw: String): String? =
    parseGradeDate(raw)?.format(DateTimeFormatter.ofPattern("dd.MM.yy", Locale.ROOT))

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


/**
 * Returns the class-specific semester boundary supplied by Librus /Classes.
 * Unknown or malformed values stay null; no calendar date is guessed.
 */
internal fun firstSemesterEndDate(metadata: LibrusClassMetadata?): LocalDate? {
    val raw = metadata?.fields?.get("EndFirstSemester") as? JsonPrimitive ?: return null
    return parseGradeDate(raw.content)
}

/**
 * Uses the school's actual semester boundary for grades inside the current
 * school year. Outside that year, or when metadata/date is unavailable,
 * preserves the semester label attached to the grade by Librus.
 */
internal fun gradeSemesterKey(grade: LibrusGrade, metadata: LibrusClassMetadata?): String {
    val explicitSemester = grade.semester.trim().lowercase(Locale.ROOT)
    when (explicitSemester) {
        "1", "i", "i semestr", "first", "firstsemester" -> return "first"
        "2", "ii", "ii semestr", "second", "secondsemester" -> return "second"
    }
    val gradeDate = parseGradeDate(grade.date)
    val fields = metadata?.fields
    val firstSemesterEnd = firstSemesterEndDate(metadata)
    if (gradeDate != null && firstSemesterEnd != null) {
        val schoolYearStart = (fields?.get("BeginSchoolYear") as? JsonPrimitive)
            ?.content?.let(::parseGradeDate)
        val schoolYearEnd = (fields?.get("EndSchoolYear") as? JsonPrimitive)
            ?.content?.let(::parseGradeDate)
        val belongsToCurrentSchoolYear =
            (schoolYearStart == null || !gradeDate.isBefore(schoolYearStart)) &&
            (schoolYearEnd == null || !gradeDate.isAfter(schoolYearEnd))
        if (belongsToCurrentSchoolYear) {
            return if (!gradeDate.isAfter(firstSemesterEnd)) "first" else "second"
        }
    }
    return when (explicitSemester) {
        "1", "i", "i semestr", "first", "firstsemester" -> "first"
        "2", "ii", "ii semestr", "second", "secondsemester" -> "second"
        else -> grade.semester.trim()
    }
}
