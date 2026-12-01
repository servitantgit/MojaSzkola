package pl.mojaszkola.app

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import pl.mojaszkola.app.protocol.LibrusHomework

internal data class HomeworkSections(
    val currentAndFuture: List<LibrusHomework>,
    val past: List<LibrusHomework>
)

private val homeworkDateFormats = listOf(
    DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT),
    DateTimeFormatter.ofPattern("dd-MM-uuuu").withResolverStyle(ResolverStyle.STRICT),
    DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT)
)

internal fun parseHomeworkDate(raw: String): LocalDate? {
    val value = raw.trim()
    if (value.isEmpty()) return null

    // Librus usually returns ISO dates; accept common localized date forms too.
    val isoDate = value.take(10)
    runCatching { LocalDate.parse(isoDate) }.getOrNull()?.let { return it }

    return homeworkDateFormats.firstNotNullOfOrNull { formatter ->
        runCatching { LocalDate.parse(value, formatter) }.getOrNull()
    }
}

/** Keeps undated records visible and separates past items from today/future. */
internal fun splitHomeworkItems(
    items: List<LibrusHomework>,
    today: LocalDate = LocalDate.now()
): HomeworkSections {
    val dated = items.map { it to parseHomeworkDate(it.date) }
    val past = dated.filter { (_, date) -> date != null && date.isBefore(today) }
    val currentAndFuture = dated.filter { (_, date) -> date == null || !date.isBefore(today) }

    return HomeworkSections(
        currentAndFuture.sortedWith(
            compareBy<Pair<LibrusHomework, LocalDate?>> { it.second ?: LocalDate.MAX }
                .thenBy { it.first.id }
        ).map { it.first },
        past.sortedWith(
            compareByDescending<Pair<LibrusHomework, LocalDate?>> { it.second }
                .thenBy { it.first.id }
        ).map { it.first }
    )
}
