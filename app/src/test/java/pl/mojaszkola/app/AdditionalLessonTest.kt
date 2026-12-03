package pl.mojaszkola.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AdditionalLessonTest {
    @Test fun acceptsCompleteWeeklyActivity() {
        assertNull(validateAdditionalLesson(lesson()))
    }

    @Test fun rejectsInvalidWeekday() {
        assertNotNull(validateAdditionalLesson(lesson(weekday = 0)))
        assertNotNull(validateAdditionalLesson(lesson(weekday = 8)))
    }

    @Test fun requiresTitleTeacherAndPlace() {
        assertNotNull(validateAdditionalLesson(lesson(title = " ")))
        assertNotNull(validateAdditionalLesson(lesson(teacher = "")))
        assertNotNull(validateAdditionalLesson(lesson(place = "")))
    }

    @Test fun filtersByWeekdayAndSortsByTitle() {
        val lessons = listOf(
            lesson(id = "2", weekday = 2, title = "Piano"),
            lesson(id = "3", weekday = 1, title = "Swimming"),
            lesson(id = "1", weekday = 1, title = "Art")
        )
        assertEquals(listOf("Art", "Swimming"), additionalLessonsForWeekday(lessons, 1).map { it.title })
    }

    private fun lesson(
        id: String = "lesson-1",
        weekday: Int = 3,
        title: String = "Mathematics",
        teacher: String = "Teacher",
        place: String = "Room 12"
    ) = AdditionalLesson(id, weekday, title, teacher, place)
}
