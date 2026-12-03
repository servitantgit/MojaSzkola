package pl.mojaszkola.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppTextTest {
    @Test
    fun mapsInterfaceLabelsToAndroidStringResources() {
        assertEquals(R.string.timetable, textResourceId("Розклад"))
        assertEquals(R.string.grades, textResourceId("Оцінки"))
        assertEquals(R.string.more, textResourceId("Ще"))
    }

    @Test
    fun mapsDynamicLabelsToLocalizedResourceAndPreservesValue() {
        assertEquals(R.string.teacher_label to "Jan Kowalski", dynamicTextResource("Учитель: Jan Kowalski"))
        assertEquals(R.string.date_label to "2026-12-03", dynamicTextResource("Дата: 2026-12-03"))
    }

    @Test
    fun unknownTextDoesNotPretendToHaveTranslation() {
        assertNull(textResourceId("Unmapped Librus message"))
        assertNull(dynamicTextResource("Unmapped Librus message"))
    }
}
