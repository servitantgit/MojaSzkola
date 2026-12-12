package pl.mojaszkola.app

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.mojaszkola.app.protocol.LibrusHomework
import pl.mojaszkola.app.protocol.LibrusTimetableLesson

class HomeworkListPresentationTest {
    @Test fun hidesPastItemsFromDefaultListAndKeepsTodayAndFuture() {
        val sections = splitHomeworkItems(
            listOf(
                LibrusHomework("old", "Math", "Old task", "2026-11-30", ""),
                LibrusHomework("today", "Math", "Today task", "2026-12-01", ""),
                LibrusHomework("future", "Math", "Future task", "2026-12-05", "")
            ),
            LocalDate.parse("2026-12-01")
        )
        assertEquals(listOf("today", "future"), sections.currentAndFuture.map { it.id })
        assertEquals(listOf("old"), sections.past.map { it.id })
    }

    @Test fun undatedItemsRemainVisibleAndSortAfterDatedItems() {
        val sections = splitHomeworkItems(
            listOf(
                LibrusHomework("undated", "Math", "No date", "", ""),
                LibrusHomework("later", "Math", "Later", "2026-12-10", ""),
                LibrusHomework("earlier", "Math", "Earlier", "2026-12-03", "")
            ),
            LocalDate.parse("2026-12-01")
        )
        assertEquals(listOf("earlier", "later", "undated"), sections.currentAndFuture.map { it.id })
        assertEquals(emptyList<String>(), sections.past.map { it.id })
    }

    @Test fun examsSortNearestFirstWhileKeepingUndatedItemsLast() {
        val sections = splitHomeworkItems(
            listOf(
                LibrusHomework("far", "Math", "Far exam", "2026-12-20", "", kind = "exam"),
                LibrusHomework("near", "Math", "Near exam", "2026-12-03", "", kind = "exam"),
                LibrusHomework("today", "Math", "Today exam", "2026-12-01", "", kind = "exam"),
                LibrusHomework("undated", "Math", "No date", "", "", kind = "exam")
            ),
            LocalDate.parse("2026-12-01"),
            nearestFirst = true
        )
        assertEquals(listOf("today", "near", "far", "undated"), sections.currentAndFuture.map { it.id })
    }

    @Test fun examsSortByCalendarDateWhenLibrusReturnsPolishDateFormat() {
        val sections = splitHomeworkItems(
            listOf(
                LibrusHomework("january", "Math", "January exam", "12.01.2027", "", kind = "exam"),
                LibrusHomework("december-late", "Math", "Later December exam", "20.12.2026", "", kind = "exam"),
                LibrusHomework("december-early", "Math", "Earlier December exam", "05.12.2026", "", kind = "exam")
            ),
            LocalDate.parse("2026-12-01"),
            nearestFirst = true
        )
        assertEquals(
            listOf("december-early", "december-late", "january"),
            sections.currentAndFuture.map { it.id }
        )
    }

    @Test fun malformedDatesAreNotSilentlyHidden() {
        val sections = splitHomeworkItems(
            listOf(LibrusHomework("invalid", "Math", "Invalid date", "not-a-date", "")),
            LocalDate.parse("2026-12-01")
        )
        assertEquals(listOf("invalid"), sections.currentAndFuture.map { it.id })
        assertEquals(emptyList<String>(), sections.past)
    }
    @Test fun formatsHomeworkAndExamDateAndWeekdayAsSeparateLabels() {
        assertEquals("08.12.2026" to "wtorek",
            formatHomeworkDateParts("2026-12-08", java.util.Locale.forLanguageTag("pl-PL")))
        assertEquals("08.12.2026" to "вівторок",
            formatHomeworkDateParts("08.12.2026", java.util.Locale.forLanguageTag("uk-UA")))
        assertEquals(null, formatHomeworkDateParts("invalid", java.util.Locale.forLanguageTag("uk-UA")))
    }

    @Test fun linksHomeworkAndExamsOnlyToSameDateAndSubject() {
        val lesson = LibrusTimetableLesson(
            date = "2026-12-08", number = 2, subject = "Mathematics", teacher = "Teacher",
            room = "12", start = "09:00", end = "09:45", cancelled = false, substitution = false,
            originalSubject = null, originalTeacher = null, originalRoom = null
        )
        val items = listOf(
            LibrusHomework("hw", "Mathematics", "Solve exercises", "2026-12-08", ""),
            LibrusHomework("exam", " mathematics ", "Chapter test", "08.12.2026", "", kind = "exam"),
            LibrusHomework("other-day", "Mathematics", "Tomorrow", "2026-12-09", ""),
            LibrusHomework("other-subject", "Biology", "Same date", "2026-12-08", "")
        )
        assertEquals(listOf("hw", "exam"), homeworkForLesson(items, lesson.date, lesson.subject).map { it.id })
    }

    @Test fun linksSameSubjectAssignmentsToTheirExactLessonNumber() {
        val items = listOf(
            LibrusHomework("first", "Język polski", "Kartkówka", "2026-12-09", "", kind = "exam", lessonNumber = 1),
            LibrusHomework("second", "Język polski", "Kleksografia", "2026-12-09", "", lessonNumber = 2)
        )

        assertEquals(listOf("first"), homeworkForLesson(items, "2026-12-09", "Język polski", 1).map { it.id })
        assertEquals(listOf("second"), homeworkForLesson(items, "2026-12-09", "Język polski", 2).map { it.id })
        assertEquals(emptyList<String>(), homeworkForLesson(items, "2026-12-09", "Język polski").map { it.id })
    }
    @Test fun doesNotGuessLessonAssociationWhenDateOrSubjectIsMissingOrInvalid() {
        val item = LibrusHomework("hw", "Mathematics", "Solve exercises", "2026-12-08", "")
        assertEquals(emptyList<String>(), homeworkForLesson(listOf(item), "invalid", "Mathematics").map { it.id })
        assertEquals(emptyList<String>(), homeworkForLesson(listOf(item), "2026-12-08", "").map { it.id })
        assertEquals(emptyList<String>(), homeworkForLesson(listOf(item.copy(date = "not-a-date")), "2026-12-08", "Mathematics").map { it.id })
    }


    @Test fun linksAssignmentsBySubjectAndLessonNumberAcrossDifferentSubjects() {
        val items = listOf(
            LibrusHomework("math-first", "Mathematics", "Algebra test", "2026-12-09", "", kind = "exam", lessonNumber = 1),
            LibrusHomework("math-second", "Mathematics", "Geometry homework", "2026-12-09", "", lessonNumber = 2),
            LibrusHomework("english-first", "English", "Vocabulary quiz", "2026-12-09", "", kind = "exam", lessonNumber = 1),
            LibrusHomework("history-first", "History", "Read chapter", "2026-12-09", "", lessonNumber = 1)
        )

        assertEquals(listOf("math-first"),
            homeworkForLesson(items, "2026-12-09", "Mathematics", 1).map { it.id })
        assertEquals(listOf("math-second"),
            homeworkForLesson(items, "2026-12-09", "Mathematics", 2).map { it.id })
        assertEquals(listOf("english-first"),
            homeworkForLesson(items, "2026-12-09", "English", 1).map { it.id })
        assertEquals(listOf("history-first"),
            homeworkForLesson(items, "2026-12-09", "History", 1).map { it.id })
    }


    @Test fun separatesSprawdzianyAndKartkowkiAndKeepsLegacyExamInSprawdziany() {
        val sprawdzian = LibrusHomework("1", "", "", "", "", kind = "sprawdzian")
        val kartkowka = LibrusHomework("2", "", "", "", "", kind = "kartkowka")
        val legacyExam = LibrusHomework("3", "", "", "", "", kind = "exam")
        val homework = LibrusHomework("4", "", "", "", "", kind = "homework")

        assertTrue(matchesHomeworkKind(sprawdzian, "sprawdzian"))
        assertTrue(matchesHomeworkKind(legacyExam, "sprawdzian"))
        assertFalse(matchesHomeworkKind(kartkowka, "sprawdzian"))
        assertTrue(matchesHomeworkKind(kartkowka, "kartkowka"))
        assertFalse(matchesHomeworkKind(sprawdzian, "kartkowka"))
        assertTrue(matchesHomeworkKind(homework, "homework"))
        assertEquals("kartkowka", taskTabForItem(kartkowka))
        assertEquals("sprawdzian", taskTabForItem(legacyExam))
    }
    @Test fun categoryDiagnosticReportsKindsAndUnresolvedCategoriesWithoutTaskContent() {
        val items = listOf(
            LibrusHomework("private-id-1", "Private subject", "Private task\\ntext", "2026-12-10", "Private teacher",
                kind = "kartkowka", category = "Kartkówka", categoryReferenceId = "17",
                categoryReferenceShape = "object", categoryResolution = "directory-match",
                categoryDirectoryName = "Kartkówka"),
            LibrusHomework("private-id-2", "Another subject", "Another private text", "2026-12-11", "",
                kind = "homework", category = "", categoryReferenceId = "999",
                categoryReferenceShape = "numeric-primitive", categoryResolution = "unresolved-id"),
            LibrusHomework("private-id-3", "", "", "", "", kind = "sprawdzian", category = "Sprawdzian",
                categoryReferenceShape = "string-primitive", categoryResolution = "literal-label"),
            LibrusHomework("private-id-4", "Hidden subject", "Hidden assignment", "", "",
                categoryReferenceShape = "assignment-feed", categoryResolution = "not-provided-by-assignment-feed"),
            LibrusHomework("private-id-5", "Old cached subject", "Old cached text", "", "")
        )

        val report = buildHomeworkCategoryDiagnostic(items)

        assertTrue(report.contains("cachedItems=5"))
        assertTrue(report.contains("kartkowka=1"))
        assertTrue(report.contains("homework=3"))
        assertTrue(report.contains("sprawdzian=1"))
        assertTrue(report.contains("Kartkówka=1"))
        assertTrue(report.contains("(empty/unresolved)=3"))
        assertTrue(report.contains("itemsWithoutCategory=3"))
        assertTrue(report.contains("categoryReferenceItems=2"))
        assertTrue(report.contains("object | 17 | directory-match | Kartkówka=1"))
        assertTrue(report.contains("numeric-primitive | 999 | unresolved-id | (no-directory-match)=1"))
        assertTrue(report.contains("unresolvedCategoryReferenceItems=1"))
        assertTrue(report.contains("missingCategoryReferenceItems=0"))
        assertTrue(report.contains("assignmentFeedItemsWithoutCategoryField=1"))
        assertTrue(report.contains("legacyCachedItemsWithoutReferenceMetadata=1"))
        assertTrue(report.contains("subject=Private subject"))
        assertTrue(report.contains("text=Private task\\\\ntext"))
        assertTrue(report.contains("teacher=Private teacher"))
        assertTrue(report.contains("subject=Hidden subject"))
        assertTrue(report.contains("text=Hidden assignment"))
        assertTrue(report.contains("subject=Old cached subject"))
        assertTrue(report.contains("text=Old cached text"))
        assertTrue(report.contains("id=private-id-1"))
    }

}
