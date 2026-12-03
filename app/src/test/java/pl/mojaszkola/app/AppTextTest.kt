package pl.mojaszkola.app

import java.time.DayOfWeek
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppTextTest {
    @Test
    fun mapsInterfaceLabelsToAndroidStringResources() {
        assertEquals(R.string.timetable, textResourceId("Розклад"))
        assertEquals(R.string.grades, textResourceId("Оцінки"))
        assertEquals(R.string.more, textResourceId("Ще"))
        assertEquals(R.string.latest_grades, textResourceId("Останні оцінки"))
        assertEquals(R.string.settings_language, textResourceId("Мова інтерфейсу"))
        assertEquals(R.string.empty_librus_response, textResourceId("Порожня відповідь Librus"))
        assertEquals(R.string.partial_update, textResourceId("Оновлено не всі дані"))
        assertEquals(R.string.authorization_label, textResourceId("Авторизація"))
    }

    @Test
    fun mapsDynamicLabelsToLocalizedResourceAndPreservesValue() {
        assertEquals(R.string.teacher_label to "Jan Kowalski", dynamicTextResource("Учитель: Jan Kowalski"))
        assertEquals(R.string.date_label to "2026-12-03", dynamicTextResource("Дата: 2026-12-03"))
        assertEquals(R.string.greeting_prefix to "Serhii! 👋", dynamicTextResource("Привіт, Serhii! 👋"))
        assertEquals(R.string.week_substitutions_prefix to "2. Перевір, що змінилося.", dynamicTextResource("Заміни цього тижня: 2. Перевір, що змінилося."))
        assertEquals(R.string.last_update_prefix to "03.12.2026, 08:15", dynamicTextResource("Останнє оновлення: 03.12.2026, 08:15"))
        assertEquals(R.string.unavailable_repository_detail to "; reason=timeout", dynamicTextResource("Репозиторій повернув Unavailable; точний HTTP-статус поточний шар даних не передає.; reason=timeout"))
    }

    @Test
    fun weekdayAbbreviationsFollowSelectedLocale() {
        assertEquals("PON", localizedWeekdayLabel(DayOfWeek.MONDAY, Locale.forLanguageTag("pl")))
        assertEquals("ПН", localizedWeekdayLabel(DayOfWeek.MONDAY, Locale.forLanguageTag("uk")))
    }

    @Test
    fun unknownTextDoesNotPretendToHaveTranslation() {
        assertNull(textResourceId("Unmapped Librus message"))
        assertNull(dynamicTextResource("Unmapped Librus message"))
    }
}
