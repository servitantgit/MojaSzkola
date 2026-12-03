package pl.mojaszkola.app

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import java.util.Locale

private val polish = mapOf(
"Завантаження локальних даних…" to "Ładowanie danych lokalnych…","Видалити" to "Usuń","Додати дитину" to "Dodaj dziecko","Вийти" to "Wyloguj","Скасувати додавання" to "Anuluj dodawanie","Логін Librus" to "Login Librus","Пароль" to "Hasło","Увійти" to "Zaloguj się","Доступне оновлення" to "Dostępna aktualizacja","Оновити" to "Aktualizuj","Пізніше" to "Później","Оновлення не потрібне" to "Aktualizacja nie jest potrzebna","Не вдалося перевірити оновлення" to "Nie udało się sprawdzić aktualizacji","Закрити" to "Zamknij","Видалити обліковий запис?" to "Usunąć konto?","Скасувати" to "Anuluj","Діагностика MojaSzkola" to "Diagnostyka MojaSzkola",
"Останнє оновлення Librus" to "Ostatnia aktualizacja Librus","Ще не оновлювалося" to "Jeszcze nie aktualizowano","Подробиці ▼" to "Szczegóły ▼","Згорнути ▲" to "Zwiń ▲","Профіль" to "Profil","Клас" to "Klasa","Розклад" to "Plan lekcji","Оцінки" to "Oceny","Завдання" to "Zadania","Не оновлювалося" to "Nie aktualizowano","Оновлення…" to "Aktualizowanie…","Підтягнути з Librus" to "Pobierz z Librus","Оформлення" to "Wygląd","Темну тему увімкнено" to "Włączono ciemny motyw","Зараз використовується світла тема" to "Obecnie używany jest jasny motyw","☀️ Увімкнути світлу тему" to "☀️ Włącz jasny motyw","🌙 Увімкнути темну тему" to "🌙 Włącz ciemny motyw","Про застосунок" to "O aplikacji","Сторінка проєкту" to "Strona projektu","Головна" to "Główna","Ще" to "Więcej","ПЛАН НА СЬОГОДНІ" to "PLAN NA DZIŚ","Відкрити розклад  ↗" to "Otwórz plan lekcji ↗","Потрібен вхід для синхронізації" to "Zaloguj się, aby synchronizować","Твої дані збережені на пристрої" to "Twoje dane są zapisane na urządzeniu","Є зміни у розкладі" to "Zmiany w planie lekcji","Без назви предмета" to "Bez nazwy przedmiotu","Інший предмет" to "Inny przedmiot","Поточний тиждень" to "Bieżący tydzień","Завантаження розкладу…" to "Ładowanie planu lekcji…","Заміна уроку" to "Zastępstwo","БУЛО" to "BYŁO","СТАЛО" to "JEST","Предмет" to "Przedmiot","Учитель: " to "Nauczyciel: ","Кабінет: " to "Sala: ","Не вказано" to "Nie podano","Примітка: " to "Uwaga: ","Додані цього тижня" to "Dodane w tym tygodniu","Завантаження оцінок…" to "Ładowanie ocen…","Оцінка" to "Ocena","Дата: " to "Data: ","Тип: " to "Typ: ","Семестр: " to "Semestr: ","Автор / учитель: " to "Autor / nauczyciel: ","Коментар: " to "Komentarz: ","Сортування: найближчі першими" to "Sortowanie: najbliższe najpierw","Сортування: найдальші першими" to "Sortowanie: najdalsze najpierw","Контрольна робота" to "Sprawdzian","Домашнє завдання" to "Praca domowa","Проблеми синхронізації" to "Problemy synchronizacji","Оновлення MojaSzkola" to "Aktualizacja MojaSzkola","Перевірка…" to "Sprawdzanie…","Перевірити оновлення" to "Sprawdź aktualizacje"
)

internal fun localizedText(text: String, language: String): String {
    if (language != AppLocale.POLISH) return text
    return polish[text] ?: polish.entries.firstOrNull { (uk, _) -> uk.endsWith(" ") && text.startsWith(uk) }
        ?.let { (uk, pl) -> pl + text.removePrefix(uk) } ?: text
}

@Composable
internal fun Text(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontSize: TextUnit = TextUnit.Unspecified, fontStyle: FontStyle? = null, fontWeight: FontWeight? = null, fontFamily: FontFamily? = null, letterSpacing: TextUnit = TextUnit.Unspecified, textDecoration: TextDecoration? = null, textAlign: TextAlign? = null, lineHeight: TextUnit = TextUnit.Unspecified, overflow: TextOverflow = TextOverflow.Clip, softWrap: Boolean = true, maxLines: Int = Int.MAX_VALUE, minLines: Int = 1, onTextLayout: (TextLayoutResult) -> Unit = {}, style: TextStyle = LocalTextStyle.current) {
    val localized = localizedText(text, Locale.getDefault().language)
    MaterialText(text = localized, modifier = modifier, color = color, fontSize = fontSize, fontStyle = fontStyle, fontWeight = fontWeight, fontFamily = fontFamily, letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign, lineHeight = lineHeight, overflow = overflow, softWrap = softWrap, maxLines = maxLines, minLines = minLines, onTextLayout = onTextLayout, style = style)
}
