package pl.mojaszkola.app

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test
import pl.mojaszkola.app.protocol.LibrusHomework

class HomeworkListPresentationTest {
    @Test fun hidesPastItemsFromDefaultListAndKeepsTodayAndFutureNearestFirst() {
        val sections = splitHomeworkItems(
            listOf(
                LibrusHomework("old", "Math", "Old task", "2026-11-30", ""),
                LibrusHomework("far", "Math", "Far task", "2026-12-10", ""),
                LibrusHomework("today", "Math", "Today task", "2026-12-01", ""),
                LibrusHomework("near", "Math", "Near task", "2026-12-03", "")
            ),
            LocalDate.parse("2026-12-01")
        )
        assertEquals(listOf("today", "near", "far"), sections.currentAndFuture.map { it.id })
        assertEquals(listOf("old"), sections.past.map { it.id })
    }

    @Test fun supportsLocalizedDatesWhenFilteringPastItems() {
        val sections = splitHomeworkItems(
            listOf(
                LibrusHomework("old-dot", "Math", "Old dotted date", "30.11.2026", ""),
                LibrusHomework("old-slash", "Math", "Old slash date", "30/11/2026", ""),
                LibrusHomework("future-dot", "Math", "Future dotted date", "05.12.2026", "")
            ),
            LocalDate.parse("2026-12-01")
        )
        assertEquals(listOf("future-dot"), sections.currentAndFuture.map { it.id })
        assertEquals(listOf("old-dot", "old-slash"), sections.past.map { it.id })
    }

    @Test fun undatedAndMalformedItemsRemainVisibleAfterDatedItems() {
        val sections = splitHomeworkItems(
            listOf(
                LibrusHomework("undated", "Math", "No date", "", ""),
                LibrusHomework("later", "Math", "Later", "2026-12-10", ""),
                LibrusHomework("earlier", "Math", "Earlier", "2026-12-03", ""),
                LibrusHomework("invalid", "Math", "Invalid date", "not-a-date", "")
            ),
            LocalDate.parse("2026-12-01")
        )
        assertEquals(listOf("earlier", "later", "invalid", "undated"), sections.currentAndFuture.map { it.id })
        assertEquals(emptyList<String>(), sections.past.map { it.id })
    }
}
