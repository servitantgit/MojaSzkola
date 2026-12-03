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
    "Перевірити оновлення" to R.string.check_updates
)

private val dynamicPrefixes = listOf(
    "Учитель: " to R.string.teacher_label,
    "Кабінет: " to R.string.room_label,
    "Примітка: " to R.string.note_label,
    "Дата: " to R.string.date_label,
    "Тип: " to R.string.type_label,
    "Семестр: " to R.string.semester_label,
    "Автор / учитель: " to R.string.author_teacher_label,
    "Коментар: " to R.string.comment_label
)

internal fun textResourceId(text: String): Int? = textResources[text]

internal fun dynamicTextResource(text: String): Pair<Int, String>? {
    val prefix = dynamicPrefixes.firstOrNull { (source, _) -> text.startsWith(source) } ?: return null
    return prefix.second to text.removePrefix(prefix.first)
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
    val localized = when {
        exactResource != null -> stringResource(exactResource)
        dynamicResource != null -> stringResource(dynamicResource.first) + dynamicResource.second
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
