package pl.mojaszkola.app

import org.junit.Assert.assertEquals
import org.junit.Test

class AppTextTest {
    @Test
    fun polishLanguageTranslatesKnownInterfaceLabels() {
        assertEquals("Plan lekcji", localizedText("Розклад", AppLocale.POLISH))
        assertEquals("Oceny", localizedText("Оцінки", AppLocale.POLISH))
        assertEquals("Więcej", localizedText("Ще", AppLocale.POLISH))
    }

    @Test
    fun polishLanguageTranslatesDynamicLabelPrefixes() {
        assertEquals("Nauczyciel: Jan Kowalski", localizedText("Учитель: Jan Kowalski", AppLocale.POLISH))
    }

    @Test
    fun ukrainianLanguageKeepsOriginalText() {
        assertEquals("Розклад", localizedText("Розклад", AppLocale.UKRAINIAN))
    }

    @Test
    fun unknownTextIsNotModified() {
        assertEquals("Librus System", localizedText("Librus System", AppLocale.POLISH))
    }
}
