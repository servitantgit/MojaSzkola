package pl.mojaszkola.app

import java.util.Locale

object IndependentSyncModules {
    const val PROFILE = "profile"
    const val CLASS = "class"
    const val TIMETABLE = "timetable"
    const val GRADES = "grades"
    const val HOMEWORK = "homework"

    val keys = listOf(PROFILE, CLASS, TIMETABLE, GRADES, HOMEWORK)
}

data class SyncDiagnostic(
    val accountLabel: String,
    val module: String,
    val code: String,
    val title: String,
    val message: String,
    val technicalDetails: String
)

object SyncDiagnosticCodes {
    const val EMPTY_RESPONSE = "001"
    const val SESSION_EXPIRED = "002"
    const val ACCESS_FORBIDDEN = "003"
    const val RATE_LIMITED = "004"
    const val LIBRUS_SERVER_ERROR = "005"
    const val TEMPORARILY_UNAVAILABLE = "006"
    const val INVALID_RESPONSE = "007"
    const val PARTIAL_SYNC = "008"
    const val LOCAL_STORAGE_ERROR = "009"
    const val INTERNAL_ERROR = "010"
}

object SyncDiagnosticCatalog {
    fun create(accountLabel: String, module: String, code: String, detail: String? = null): SyncDiagnostic {
        val polish = Locale.getDefault().language == "pl"
        val moduleLabel = when (module) {
            "Авторизація" -> if (polish) "Autoryzacja" else module
            "Оцінки" -> if (polish) "Oceny" else module
            "Розклад" -> if (polish) "Plan lekcji" else module
            "Профіль" -> if (polish) "Profil" else module
            "Клас" -> if (polish) "Klasa" else module
            "Завдання" -> if (polish) "Zadania" else module
            "Оголошення" -> if (polish) "Ogłoszenia" else module
            "Відвідуваність" -> if (polish) "Frekwencja" else module
            else -> module
        }
        val entry = when (code) {
            SyncDiagnosticCodes.EMPTY_RESPONSE -> if (polish) Triple("Pusta odpowiedź Librus", "Librus nie przekazał oczekiwanych danych.", "EMPTY_RESPONSE") else Triple("Порожня відповідь Librus", "Librus не передав очікуваних даних.", "EMPTY_RESPONSE")
            SyncDiagnosticCodes.SESSION_EXPIRED -> if (polish) Triple("Wymagane ponowne logowanie", "Potwierdzono wygaśnięcie sesji. Dane lokalne nie zostały usunięte.", "AUTH_SESSION_EXPIRED; endpoint /Me potwierdził wygaśnięcie sesji") else Triple("Потрібна повторна авторизація", "Сесію підтверджено як завершену. Локальні дані не видалено.", "AUTH_SESSION_EXPIRED; перевірка /Me підтвердила завершення сесії")
            SyncDiagnosticCodes.ACCESS_FORBIDDEN -> if (polish) Triple("Librus odmówił dostępu", "Serwer odmówił dostępu do tej sekcji.", "HTTP 403") else Triple("Librus відмовив у доступі", "Сервер повернув заборону доступу до цього розділу.", "HTTP 403")
            SyncDiagnosticCodes.RATE_LIMITED -> if (polish) Triple("Zbyt wiele żądań do Librus", "Spróbuj zsynchronizować później.", "HTTP 429") else Triple("Забагато запитів до Librus", "Спробуйте синхронізацію пізніше.", "HTTP 429")
            SyncDiagnosticCodes.LIBRUS_SERVER_ERROR -> if (polish) Triple("Błąd serwera Librus", "Serwer Librus nie może teraz obsłużyć żądania.", "HTTP 5xx") else Triple("Помилка сервера Librus", "Сервер Librus тимчасово не може обробити запит.", "HTTP 5xx")
            SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE -> if (polish) Triple("Nie udało się pobrać danych", "Sieć lub usługa jest chwilowo niedostępna. Zapisane dane pozostają dostępne.", "Repozytorium zwróciło Unavailable; bieżąca warstwa danych nie przekazuje dokładnego statusu HTTP.") else Triple("Не вдалося отримати дані", "Мережа або сервіс тимчасово недоступні. Збережені дані залишаються доступними.", "Репозиторій повернув Unavailable; точний HTTP-статус поточний шар даних не передає.")
            SyncDiagnosticCodes.INVALID_RESPONSE -> if (polish) Triple("Nie udało się przetworzyć odpowiedzi", "Odpowiedź Librus ma nieznany lub nieobsługiwany format.", "Repozytorium zwróciło Unknown; treść odpowiedzi i dane osobowe nie są zapisywane.") else Triple("Не вдалося обробити відповідь", "Відповідь Librus має невідомий або непідтримуваний формат.", "Репозиторій повернув Unknown; тіло відповіді та персональні дані не записуються.")
            SyncDiagnosticCodes.PARTIAL_SYNC -> if (polish) Triple("Nie wszystkie dane zostały zaktualizowane", "Część sekcji została zaktualizowana, pozostałe dane pochodzą z pamięci podręcznej.", "PARTIAL_SYNC") else Triple("Оновлено не всі дані", "Частина розділів оновилася, частина залишилася з локального кешу.", "PARTIAL_SYNC")
            SyncDiagnosticCodes.LOCAL_STORAGE_ERROR -> if (polish) Triple("Błąd pamięci lokalnej", "Nie udało się zapisać pobranych danych na tym urządzeniu.", "LOCAL_STORAGE_ERROR") else Triple("Помилка локального сховища", "Не вдалося зберегти отримані дані на цьому пристрої.", "LOCAL_STORAGE_ERROR")
            else -> if (polish) Triple("Wewnętrzny błąd MojaSzkola", "Aplikacja nie mogła zakończyć synchronizacji.", "INTERNAL_ERROR") else Triple("Внутрішня помилка MojaSzkola", "Застосунок не зміг завершити операцію синхронізації.", "INTERNAL_ERROR")
        }
        return SyncDiagnostic(accountLabel, moduleLabel, code, entry.first, entry.second, detail?.let { "${entry.third}; $it" } ?: entry.third)
    }
}


internal fun clearSyncDiagnosticsForAccount(
    diagnostics: List<SyncDiagnostic>,
    accountLabel: String
): List<SyncDiagnostic> = diagnostics.filterNot { it.accountLabel == accountLabel }
