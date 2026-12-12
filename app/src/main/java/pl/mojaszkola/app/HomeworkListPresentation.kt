package pl.mojaszkola.app

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import pl.mojaszkola.app.protocol.LibrusHomework
import pl.mojaszkola.app.protocol.LibrusTimetableLesson

internal data class HomeworkSections(
    val currentAndFuture: List<LibrusHomework>,
    val past: List<LibrusHomework>
)

internal fun matchesHomeworkKind(item: LibrusHomework, selectedKind: String): Boolean =
    when (selectedKind) {
        "sprawdzian" -> item.kind == "sprawdzian" || item.kind == "exam"
        "kartkowka" -> item.kind == "kartkowka"
        else -> item.kind == "homework"
    }

/**
 * Detailed diagnostic for investigating missing task-category assignments.
 * Includes cached task fields so the user can correlate category references
 * with the corresponding Librus agenda and assignment records.
 */
internal fun buildHomeworkCategoryDiagnostic(items: List<LibrusHomework>): String = buildString {
    appendLine("MojaSzkola tasks category diagnostic")
    appendLine("cachedItems=${items.size}")
    appendLine("kindCounts:")
    items.groupingBy { it.kind.ifBlank { "(blank)" } }.eachCount().toSortedMap()
        .forEach { (kind, count) -> appendLine("  $kind=$count") }
    appendLine("categoryCounts:")
    items.groupingBy { it.category.trim().ifBlank { "(empty/unresolved)" } }.eachCount()
        .toSortedMap().forEach { (category, count) -> appendLine("  $category=$count") }
    appendLine("kartkowkaItems=${items.count { it.kind == "kartkowka" }}")
    appendLine("sprawdzianItems=${items.count { it.kind == "sprawdzian" || it.kind == "exam" }}")
    appendLine("itemsWithoutCategory=${items.count { it.category.isBlank() }}")
    appendLine("categoryReferenceCounts:")
    items.groupingBy { item ->
        listOf(
            item.categoryReferenceShape.ifBlank { "unknown-shape" },
            item.categoryReferenceId.ifBlank { "(none)" },
            item.categoryResolution.ifBlank { "unknown-resolution" },
            item.categoryDirectoryName.trim().ifBlank { "(no-directory-match)" }
        ).joinToString(" | ")
    }.eachCount().toSortedMap().forEach { (reference, count) ->
        appendLine("  $reference=$count")
    }
    appendLine("categoryReferenceItems=${items.count { it.categoryReferenceId.isNotBlank() }}")
    appendLine("unresolvedCategoryReferenceItems=${items.count { it.categoryResolution == "unresolved-id" }}")
    appendLine("missingCategoryReferenceItems=${items.count { it.categoryResolution == "missing-reference" }}")
    appendLine("assignmentFeedItemsWithoutCategoryField=${items.count { it.categoryResolution == "not-provided-by-assignment-feed" }}")
    appendLine("legacyCachedItemsWithoutReferenceMetadata=${items.count { it.categoryResolution == "legacy-cache-metadata-unavailable" }}")
    appendLine("taskDetails:")
    items.forEachIndexed { index, item ->
        appendLine("[$index]")
        appendLine("  id=${diagnosticField(item.id)}")
        appendLine("  subject=${diagnosticField(item.subject)}")
        appendLine("  teacher=${diagnosticField(item.teacher)}")
        appendLine("  date=${diagnosticField(item.date)}")
        appendLine("  time=${diagnosticField(item.time)}")
        appendLine("  lessonNumber=${item.lessonNumber ?: "(none)"}")
        appendLine("  kind=${diagnosticField(item.kind)}")
        appendLine("  category=${diagnosticField(item.category)}")
        appendLine("  text=${diagnosticField(item.text)}")
        appendLine("  categoryReferenceShape=${diagnosticField(item.categoryReferenceShape)}")
        appendLine("  categoryReferenceId=${diagnosticField(item.categoryReferenceId)}")
        appendLine("  categoryResolution=${diagnosticField(item.categoryResolution)}")
        appendLine("  categoryDirectoryName=${diagnosticField(item.categoryDirectoryName)}")
    }
}

private fun diagnosticField(value: String): String = value
    .replace("\\", "\\\\")
    .replace("\\r", "\\r")
    .replace("\\n", "\\n")

internal fun taskTabForItem(item: LibrusHomework): String = when (item.kind) {
    "kartkowka" -> "kartkowka"
    "sprawdzian", "exam" -> "sprawdzian"
    else -> "homework"
}

internal fun isAssessmentKind(kind: String): Boolean =
    kind == "sprawdzian" || kind == "kartkowka" || kind == "exam"

/** Keeps undated records visible, matching FSC's conservative date handling. */
internal fun splitHomeworkItems(
    items: List<LibrusHomework>,
    today: LocalDate = LocalDate.now(),
    nearestFirst: Boolean = true
): HomeworkSections {
    val past = mutableListOf<LibrusHomework>()
    val currentAndFuture = mutableListOf<LibrusHomework>()
    items.forEach { item ->
        val dueDate = parseHomeworkDate(item.date)
        if (dueDate != null && dueDate.isBefore(today)) past += item else currentAndFuture += item
    }

    val dateComparator = Comparator<LibrusHomework> { left, right ->
        val leftDate = parseHomeworkDate(left.date)
        val rightDate = parseHomeworkDate(right.date)
        when {
            leftDate == null && rightDate == null -> 0
            leftDate == null -> 1
            rightDate == null -> -1
            nearestFirst -> leftDate.compareTo(rightDate)
            else -> rightDate.compareTo(leftDate)
        }
    }

    return HomeworkSections(
        currentAndFuture.sortedWith(dateComparator),
        past.sortedWith(dateComparator)
    )
}

/** Librus responses normally use ISO dates; tolerate the Polish display form too. */
internal fun formatHomeworkDateParts(
    raw: String,
    locale: Locale = Locale.getDefault()
): Pair<String, String>? {
    val date = parseHomeworkDate(raw) ?: return null
    val dateLabel = date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy", locale))
    val weekdayLabel = date.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
    return dateLabel to weekdayLabel
}

internal fun parseHomeworkDate(raw: String): LocalDate? {
    val value = raw.trim()
    if (value.isBlank()) return null
    runCatching { LocalDate.parse(value.take(10)) }.getOrNull()?.let { return it }
    return runCatching {
        LocalDate.parse(value, DateTimeFormatter.ofPattern("dd.MM.uuuu", Locale.ROOT))
    }.getOrNull()
}


/** Links lesson-specific assignments by date, subject, and lesson number; legacy unnumbered records retain date/subject matching. */
internal fun homeworkForLesson(
    items: List<LibrusHomework>,
    lessonDate: String,
    lessonSubject: String,
    lessonNumber: Int? = null
): List<LibrusHomework> {
    val date = parseHomeworkDate(lessonDate) ?: return emptyList()
    val subject = lessonSubject.trim()
    if (subject.isBlank()) return emptyList()
    return items.filter { item ->
        parseHomeworkDate(item.date) == date &&
            item.subject.trim().equals(subject, ignoreCase = true) &&
            (item.lessonNumber == null || item.lessonNumber == lessonNumber)
    }
}
