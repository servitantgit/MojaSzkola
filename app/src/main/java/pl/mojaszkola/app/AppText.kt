package pl.mojaszkola.app

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit

private val textResources = mapOf(
    "Деталі ▼" to R.string.details_label,
    "Повторний вхід виконано. Дані акаунта синхронізовано, локальний кеш оновлено." to R.string.reauth_completed,
    "Увійти й синхронізувати" to R.string.login_and_sync_button,
    "Профіль: локальні дані відсутні." to R.string.profile_cache_missing,
    "Клас: локальні дані відсутні." to R.string.class_cache_missing,
    "Дані класу з кешу." to R.string.class_data_cached,
    "Розклад цього тижня ще не кешовано." to R.string.timetable_not_cached,
    "Оцінки ще не кешовано." to R.string.grades_not_cached,
    "Завдання ще не кешовано." to R.string.tasks_not_cached,
    "Librus потребує повторного входу для синхронізації. Локальні дані доступні." to R.string.librus_reauth_needed_local,
    "Дані завантажено з локального сховища. Звернення до Librus не виконувалося." to R.string.loaded_from_local_storage,
    "Сесія відсутня або завершилася. Локальні дані доступні; для синхронізації потрібен повторний вхід." to R.string.session_missing_local_available,
    "Локальні дані доступні. Стан сесії буде визначено під час наступної синхронізації." to R.string.session_state_pending,
    "Сесію відновлено локально. Дані завантажуються лише з кешу." to R.string.session_restored_cache_only,
    "Не вдалося завантажити локальні дані MojaSzkola." to R.string.local_data_load_failed,
    "Акаунт перемкнено. Кеш доступний; для синхронізації потрібен повторний вхід." to R.string.account_switched_reauth,
    "Акаунт перемкнено без звернення до Librus. Показано локальний кеш." to R.string.account_switched_offline,
    "Цей тиждень ще не завантажено. Натисніть «Завантажити тиждень», щоб отримати дані." to R.string.week_not_loaded,
    "Завантажити тиждень" to R.string.download_week,
    "Оновити тиждень" to R.string.refresh_week,
    "Не вдалося оновити розклад. Попередні дані збережено." to R.string.timetable_refresh_failed,
    "Не вдалося завантажити розклад. Перевірте з’єднання або сесію Librus." to R.string.timetable_download_failed,
    "Не вдалося повернутися до попереднього облікового запису." to R.string.previous_account_restore_failed,
    "Введіть логін і пароль." to R.string.enter_login_password,
    "Librus потребує повторного входу для синхронізації. Локальні дані залишаються доступними." to R.string.librus_reauth_local_kept,
    "Початкову синхронізацію виконано. Дані збережено локально." to R.string.initial_sync_complete,
    "Librus не прийняв логін або пароль. Перевірте облікові дані." to R.string.librus_login_rejected,
    "Не вдалося підтвердити сесію Librus: після входу не отримано повний набір сесійних cookie." to R.string.session_not_established,
    "Помилка мережі під час входу до Librus. Перевірте інтернет або спробуйте пізніше." to R.string.login_network_error,
    "Не вдалося виконати вхід. Перевірте діагностичне повідомлення." to R.string.login_failed_diagnostic,
    "Не вдалося підтвердити сесію Librus після входу." to R.string.reauth_session_failed,
    "Цей логін не відповідає вибраному акаунту дитини." to R.string.account_login_mismatch,
    "Не вдалося виконати повторний вхід. Перевірте введені дані." to R.string.reauth_failed_credentials,
    "Не вдалося виконати повторний вхід. Перевірте з'єднання та спробуйте ще раз." to R.string.reauth_failed_network,
    "Буде видалено сесію та локальний кеш цього облікового запису. Інші облікові записи не зміняться." to R.string.delete_account_confirmation,
    "Попередній обліковий запис видалено. Відкрито локальні дані наступного." to R.string.previous_account_deleted,
    "Сесія цього акаунту Librus завершилася. Увійдіть знову, щоб оновити його дані. Локальний кеш збережено." to R.string.reauth_dialog_message,
    "Вхід і синхронізація…" to R.string.login_and_sync,
    " Вхід і синхронізація…" to R.string.login_and_sync,
    "Пропустити" to R.string.skip,
    "Обліковий запис" to R.string.account_label,
    "Авторизація" to R.string.authorization_label,
    "Синхронізація" to R.string.synchronization_label,
    "Порожня відповідь Librus" to R.string.empty_librus_response,
    "Librus не передав очікуваних даних." to R.string.librus_expected_data_missing,
    "Потрібна повторна авторизація" to R.string.reauthorization_required,
    "Сесію підтверджено як завершену. Локальні дані не видалено." to R.string.session_expired_local_data_kept,
    "AUTH_SESSION_EXPIRED; перевірка /Me підтвердила завершення сесії" to R.string.session_expired_technical,
    "Librus відмовив у доступі" to R.string.librus_access_denied,
    "Сервер повернув заборону доступу до цього розділу." to R.string.section_access_denied,
    "Забагато запитів до Librus" to R.string.librus_rate_limited,
    "Спробуйте синхронізацію пізніше." to R.string.sync_later,
    "Помилка сервера Librus" to R.string.librus_server_error,
    "Сервер Librus тимчасово не може обробити запит." to R.string.librus_server_unavailable,
    "Не вдалося отримати дані" to R.string.data_fetch_failed,
    "Мережа або сервіс тимчасово недоступні. Збережені дані залишаються доступними." to R.string.network_or_service_unavailable,
    "Репозиторій повернув Unavailable; точний HTTP-статус поточний шар даних не передає." to R.string.unavailable_repository_detail,
    "Не вдалося обробити відповідь" to R.string.response_processing_failed,
    "Відповідь Librus має невідомий або непідтримуваний формат." to R.string.unknown_librus_response,
    "Репозиторій повернув Unknown; тіло відповіді та персональні дані не записуються." to R.string.unknown_repository_detail,
    "Оновлено не всі дані" to R.string.partial_update,
    "Частина розділів оновилася, частина залишилася з локального кешу." to R.string.partial_update_detail,
    "Помилка локального сховища" to R.string.local_storage_error,
    "Не вдалося зберегти отримані дані на цьому пристрої." to R.string.local_storage_save_failed,
    "Внутрішня помилка MojaSzkola" to R.string.internal_app_error,
    "Застосунок не зміг завершити операцію синхронізації." to R.string.sync_operation_failed,

    "Мова інтерфейсу" to R.string.settings_language,
    "Українська" to R.string.ukrainian_language,
    "Сесію відновлено локально. Дані можуть бути з кешу." to R.string.restored_local_data,
    "Відображаються збережені на пристрої дані." to R.string.saved_data_display,
    "учню" to R.string.student_fallback,
    "Перевір розклад і завдання на цей тиждень." to R.string.check_schedule_week,
    "Після цього уроку можна відпочити." to R.string.after_lesson_rest,
    "Усі заплановані уроки вже минули. Час відпочити!" to R.string.all_lessons_finished,
    "Сьогодні немає активних занять." to R.string.no_active_classes,
    "Показуємо доступні локальні дані" to R.string.showing_local_data,
    "Останні оцінки" to R.string.latest_grades,
    "Усі оцінки" to R.string.all_grades,
    "Оцінок поки немає або вони ще не завантажені." to R.string.no_grades_yet,
    "Найближчі завдання" to R.string.nearest_tasks,
    "Усі завдання" to R.string.all_tasks,
    "Домашніх завдань не знайдено." to R.string.no_homework,
    "На цей тиждень занять не знайдено." to R.string.no_week_classes,
    "Немає уроків або запланованих занять" to R.string.no_lessons,
    "Скасовано" to R.string.cancelled,
    "Заміна · натисніть для деталей" to R.string.substitution_details_hint,
    "Оцінки за предметами" to R.string.grades_by_subject,
    "Цього навчального тижня оцінок не додано." to R.string.current_week_grades_none,
    "Оцінок не знайдено." to R.string.grades_not_found,
    "Оцінки · від старих до нових" to R.string.grades_oldest_first,
    "Домашні завдання" to R.string.homework_title,
    "Контрольні" to R.string.exams_title,
    "Домашні та контрольні" to R.string.homework_and_exams,
    "Завантаження…" to R.string.loading,
    "Контрольних не знайдено." to R.string.exams_not_found,
    "сьогодні" to R.string.today_label,
    "вчора" to R.string.yesterday_label,
    "Привіт, " to R.string.greeting_prefix,
    "Автор: " to R.string.author_prefix,
    "Останнє оновлення: " to R.string.last_update_prefix,
    "Заміни цього тижня: " to R.string.week_substitutions_prefix,
    "Наступний урок: " to R.string.next_lesson_prefix,
    "Зараз: " to R.string.current_lesson_prefix,
    "Далі ще " to R.string.more_lessons_prefix,
    "Період: " to R.string.period_prefix,
    "Каб. " to R.string.short_room_prefix,
    "Урок №" to R.string.lesson_number_prefix,
    "Згорнути минулі (" to R.string.collapse_past_prefix,
    "Показати минулі (" to R.string.show_past_prefix,
    "Помилка " to R.string.error_prefix,
    "Завантаження локальних даних…" to R.string.loading_local_data,
    "Видалити" to R.string.delete,
    "Додати дитину" to R.string.add_child,
    "Вийти" to R.string.logout,
    "Скасувати додавання" to R.string.cancel_adding,
    "Логін Librus" to R.string.librus_login,
    "Пароль" to R.string.password,
    "Увійти" to R.string.login,
    "Доступне оновлення" to R.string.update_available,
    "Оновити" to R.string.update,
    "Пізніше" to R.string.later,
    "Оновлення не потрібне" to R.string.no_update_needed,
    "Не вдалося перевірити оновлення" to R.string.update_check_failed,
    "Закрити" to R.string.close,
    "Видалити обліковий запис?" to R.string.delete_account_title,
    "Скасувати" to R.string.cancel,
    "Діагностика MojaSzkola" to R.string.diagnostics_title,
    "Останнє оновлення Librus" to R.string.last_librus_update,
    "Ще не оновлювалося" to R.string.never_updated,
    "Подробиці ▼" to R.string.details_expand,
    "Згорнути ▲" to R.string.collapse,
    "Профіль" to R.string.profile,
    "Клас" to R.string.school_class,
    "Розклад" to R.string.timetable,
    "Оцінки" to R.string.grades,
    "Завдання" to R.string.tasks,
    "Не оновлювалося" to R.string.not_updated,
    "Оновлення…" to R.string.updating,
    "Підтягнути з Librus" to R.string.sync_from_librus,
    "Оформлення" to R.string.appearance,
    "Темну тему увімкнено" to R.string.dark_theme_enabled,
    "Зараз використовується світла тема" to R.string.light_theme_enabled,
    "☀️ Увімкнути світлу тему" to R.string.enable_light_theme,
    "🌙 Увімкнути темну тему" to R.string.enable_dark_theme,
    "Про застосунок" to R.string.about_app,
    "Сторінка проєкту" to R.string.project_page,
    "Головна" to R.string.home,
    "Ще" to R.string.more,
    "ПЛАН НА СЬОГОДНІ" to R.string.plan_today,
    "Відкрити розклад  ↗" to R.string.open_timetable,
    "Потрібен вхід для синхронізації" to R.string.login_required_sync,
    "Твої дані збережені на пристрої" to R.string.data_saved_device,
    "Є зміни у розкладі" to R.string.timetable_changes,
    "Без назви предмета" to R.string.unnamed_subject,
    "Інший предмет" to R.string.other_subject,
    "Поточний тиждень" to R.string.current_week,
    "Завантаження розкладу…" to R.string.loading_timetable,
    "Заміна уроку" to R.string.lesson_substitution,
    "БУЛО" to R.string.was,
    "СТАЛО" to R.string.now,
    "Предмет" to R.string.subject,
    "Учитель: " to R.string.teacher_label,
    "Місце: " to R.string.place_label,
    "Кабінет: " to R.string.room_label,
    "Не вказано" to R.string.not_specified,
    "Примітка: " to R.string.note_label,
    "Додані цього тижня" to R.string.added_this_week,
    "Завантаження оцінок…" to R.string.loading_grades,
    "Оцінка" to R.string.grade,
    "Дата: " to R.string.date_label,
    "Тип: " to R.string.type_label,
    "Семестр: " to R.string.semester_label,
    "Автор / учитель: " to R.string.author_teacher_label,
    "Коментар: " to R.string.comment_label,
    "Сортування: найближчі першими" to R.string.sort_nearest_first,
    "Сортування: найдальші першими" to R.string.sort_farthest_first,
    "Контрольна робота" to R.string.test,
    "Домашнє завдання" to R.string.homework,
    "Проблеми синхронізації" to R.string.sync_problems,
    "Оновлення MojaSzkola" to R.string.update_app,
    "Перевірка…" to R.string.checking,
    "Перевірити оновлення" to R.string.check_updates,
    "Деталі уроку" to R.string.lesson_details,
    "Завдання до цього уроку" to R.string.lesson_assignments,
    "Додаткові заняття" to R.string.additional_lessons,
    "Додати заняття" to R.string.add_additional_lesson,
    "Редагувати заняття" to R.string.edit_additional_lesson,
    "День тижня" to R.string.weekday,
    "Назва заняття" to R.string.additional_lesson_title,
    "Учитель" to R.string.teacher,
    "Місце проведення" to R.string.place,
    "На цей день додаткових занять немає." to R.string.no_additional_lessons,
    "Не вдалося завантажити додаткові заняття." to R.string.additional_lessons_load_failed,
    "Не вдалося зберегти додаткове заняття." to R.string.additional_lesson_save_failed,
    "Змінити" to R.string.edit,
    "Зберегти" to R.string.save,
    "Шкільних уроків немає." to R.string.no_school_lessons
)

private val dynamicPrefixes = listOf(
    "Учитель: " to R.string.teacher_label,
    "Місце: " to R.string.place_label,
    "Кабінет: " to R.string.room_label,
    "Предмет: " to R.string.subject_prefix,
    "Примітка: " to R.string.note_label,
    "Дата: " to R.string.date_label,
    "Тип: " to R.string.type_label,
    "Семестр: " to R.string.semester_label,
    "Автор / учитель: " to R.string.author_teacher_label,
    "Коментар: " to R.string.comment_label,
    "Привіт, " to R.string.greeting_prefix,
    "Автор: " to R.string.author_prefix,
    "Останнє оновлення: " to R.string.last_update_prefix,
    "Заміни цього тижня: " to R.string.week_substitutions_prefix,
    "Наступний урок: " to R.string.next_lesson_prefix,
    "Зараз: " to R.string.current_lesson_prefix,
    "Далі ще " to R.string.more_lessons_prefix,
    "Період: " to R.string.period_prefix,
    "Каб. " to R.string.short_room_prefix,
    "Урок №" to R.string.lesson_number_prefix,
    "Згорнути минулі (" to R.string.collapse_past_prefix,
    "Показати минулі (" to R.string.show_past_prefix,
    "Помилка " to R.string.error_prefix,
    "AUTH_SESSION_EXPIRED; перевірка /Me підтвердила завершення сесії" to R.string.session_expired_technical,
    "Репозиторій повернув Unavailable; точний HTTP-статус поточний шар даних не передає." to R.string.unavailable_repository_detail,
    "Репозиторій повернув Unknown; тіло відповіді та персональні дані не записуються." to R.string.unknown_repository_detail
)

internal fun textResourceId(text: String): Int? = textResources[text]

internal fun dynamicTextResource(text: String): Pair<Int, String>? {
    val prefix = dynamicPrefixes.firstOrNull { (source, _) -> text.startsWith(source) } ?: return null
    return prefix.second to text.removePrefix(prefix.first)
}


private data class DynamicTextTemplate(
    val pattern: Regex,
    val resourceId: Int,
    val integerGroups: Set<Int> = emptySet()
)

private val dynamicTemplates = listOf(
    DynamicTextTemplate(Regex("^Обліковий запис (\\d+)$"), R.string.account_number, setOf(0)),
    DynamicTextTemplate(Regex("^Синхронізація всіх акаунтів: оновлено (\\d+), потрібен повторний вхід (\\d+), тимчасово недоступні (\\d+), уже синхронізуються (\\d+)\\.$"), R.string.sync_all_accounts_summary, setOf(0, 1, 2, 3)),
    DynamicTextTemplate(Regex("^Повторний вхід пропущено\\. Акаунтів, які ще потребують входу: (\\d+)\\. Локальні дані збережено\\.$"), R.string.reauth_skipped, setOf(0)),
    DynamicTextTemplate(Regex("^Вхід виконано\\. Ще (\\d+) акаунтів потребують повторної авторизації\\.$"), R.string.reauth_remaining, setOf(0)),
    DynamicTextTemplate(Regex("^Вхід для (.+) виконано\\. Переходимо до наступного акаунта\\.$"), R.string.reauth_next_account),
    DynamicTextTemplate(Regex("^Нова версія: (.+)$"), R.string.new_version),
    DynamicTextTemplate(Regex("^Розмір APK: (.+) МБ$"), R.string.apk_size),
    DynamicTextTemplate(Regex("^Встановлено останню версію MojaSzkola: (.+)\\.$"), R.string.installed_latest_version),
    DynamicTextTemplate(Regex("^Неочікувана помилка під час входу\\. Тип: (.+)\\. Текст помилки не містить даних відповіді сервера\\.$"), R.string.unexpected_login_error),
    DynamicTextTemplate(Regex("^Повторний вхід: (.+)$"), R.string.reauth_dialog_title),
    DynamicTextTemplate(Regex("^Поточна версія: (.+)$"), R.string.current_version)
)

internal fun dynamicTextArguments(text: String): Pair<Int, List<Any>>? {
    for (template in dynamicTemplates) {
        val match = template.pattern.matchEntire(text) ?: continue
        val args = match.groupValues.drop(1).mapIndexed { index, value ->
            if (index in template.integerGroups) value.toInt() else value
        }
        return template.resourceId to args
    }
    return null
}

@Composable
internal fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: (TextLayoutResult) -> Unit = {},
    style: TextStyle = LocalTextStyle.current
) {
    val exactResource = textResourceId(text)
    val dynamicResource = if (exactResource == null) dynamicTextResource(text) else null
    val templateResource = if (exactResource == null && dynamicResource == null) dynamicTextArguments(text) else null
    val localized = when {
        exactResource != null -> stringResource(exactResource)
        dynamicResource != null -> stringResource(dynamicResource.first) + dynamicResource.second
        templateResource != null -> stringResource(templateResource.first, *templateResource.second.toTypedArray())
        else -> text
    }
    MaterialText(
        text = localized,
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        textDecoration = textDecoration,
        textAlign = textAlign,
        lineHeight = lineHeight,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout,
        style = style
    )
}
