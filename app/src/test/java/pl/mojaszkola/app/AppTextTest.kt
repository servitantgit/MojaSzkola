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
        assertEquals(R.string.local_data_load_failed, textResourceId("Не вдалося завантажити локальні дані MojaSzkola."))
        assertEquals(R.string.details_label, textResourceId("Деталі ▼"))
        assertEquals(R.string.reauth_completed, textResourceId("Повторний вхід виконано. Дані акаунта синхронізовано, локальний кеш оновлено."))
        assertEquals(R.string.lesson_details, textResourceId("Деталі уроку"))
        assertEquals(R.string.lesson_assignments, textResourceId("Завдання до цього уроку"))
        assertEquals(R.string.additional_lessons, textResourceId("Додаткові заняття"))
        assertEquals(R.string.add_additional_lesson, textResourceId("Додати заняття"))
        assertEquals(R.string.edit_additional_lesson, textResourceId("Редагувати заняття"))
        assertEquals(R.string.weekday, textResourceId("День тижня"))
        assertEquals(R.string.additional_lesson_title, textResourceId("Назва заняття"))
        assertEquals(R.string.teacher, textResourceId("Учитель"))
        assertEquals(R.string.place, textResourceId("Місце проведення"))
        assertEquals(R.string.save, textResourceId("Зберегти"))
        assertEquals(R.string.no_school_lessons, textResourceId("Шкільних уроків немає."))
    }

    @Test
    fun mapsDynamicLabelsToLocalizedResourceAndPreservesValue() {
        assertEquals(R.string.teacher_label to "Jan Kowalski", dynamicTextResource("Учитель: Jan Kowalski"))
        assertEquals(R.string.place_label to "School hall", dynamicTextResource("Місце: School hall"))
        assertEquals(R.string.subject_prefix to "Matematyka", dynamicTextResource("Предмет: Matematyka"))
        assertEquals(R.string.date_label to "2026-12-03", dynamicTextResource("Дата: 2026-12-03"))
        assertEquals(R.string.greeting_prefix to "Serhii! 👋", dynamicTextResource("Привіт, Serhii! 👋"))
        assertEquals(R.string.week_substitutions_prefix to "2. Перевір, що змінилося.", dynamicTextResource("Заміни цього тижня: 2. Перевір, що змінилося."))
        assertEquals(R.string.last_update_prefix to "03.12.2026, 08:15", dynamicTextResource("Останнє оновлення: 03.12.2026, 08:15"))
        assertEquals(R.string.unavailable_repository_detail to "; reason=timeout", dynamicTextResource("Репозиторій повернув Unavailable; точний HTTP-статус поточний шар даних не передає.; reason=timeout"))
    }

    @Test
    fun formatsDynamicAccountAndUpdateMessages() {
        assertEquals(R.string.account_number to listOf(3), dynamicTextArguments("Обліковий запис 3"))
        assertEquals(R.string.reauth_remaining to listOf(2), dynamicTextArguments("Вхід виконано. Ще 2 акаунтів потребують повторної авторизації."))
        assertEquals(R.string.current_version to listOf("0.1.33"), dynamicTextArguments("Поточна версія: 0.1.33"))
        assertEquals(R.string.sync_all_accounts_summary to listOf(4, 1, 2, 0), dynamicTextArguments("Синхронізація всіх акаунтів: оновлено 4, потрібен повторний вхід 1, тимчасово недоступні 2, уже синхронізуються 0."))
    }

    @Test
    fun translatesAllParameterizedAccountAndUpdateMessages() {
        assertEquals(R.string.reauth_skipped to listOf(2), dynamicTextArguments("Повторний вхід пропущено. Акаунтів, які ще потребують входу: 2. Локальні дані збережено."))
        assertEquals(R.string.reauth_next_account to listOf("Anna"), dynamicTextArguments("Вхід для Anna виконано. Переходимо до наступного акаунта."))
        assertEquals(R.string.new_version to listOf("0.1.34"), dynamicTextArguments("Нова версія: 0.1.34"))
        assertEquals(R.string.apk_size to listOf("14.2"), dynamicTextArguments("Розмір APK: 14.2 МБ"))
        assertEquals(R.string.installed_latest_version to listOf("0.1.33"), dynamicTextArguments("Встановлено останню версію MojaSzkola: 0.1.33."))
        assertEquals(R.string.unexpected_login_error to listOf("IOException"), dynamicTextArguments("Неочікувана помилка під час входу. Тип: IOException. Текст помилки не містить даних відповіді сервера."))
        assertEquals(R.string.reauth_dialog_title to listOf("Anna"), dynamicTextArguments("Повторний вхід: Anna"))
        assertNull(dynamicTextArguments("Unmapped dynamic message"))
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
