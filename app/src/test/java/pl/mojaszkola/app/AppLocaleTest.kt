package pl.mojaszkola.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLocaleTest {
    @Test
    fun defaultsToPolishWhenNoLanguageWasSaved() {
        assertEquals(AppLocale.POLISH, AppLocale.resolveLanguage(null))
    }

    @Test
    fun preservesUkrainianWhenSelected() {
        assertEquals(AppLocale.UKRAINIAN, AppLocale.resolveLanguage(AppLocale.UKRAINIAN))
    }

    @Test
    fun unsupportedSavedLanguageFallsBackToPolish() {
        assertEquals(AppLocale.POLISH, AppLocale.resolveLanguage("en"))
    }

    @Test
    fun onlyPolishAndUkrainianAreSupported() {
        assertTrue(AppLocale.isSupportedLanguage(AppLocale.POLISH))
        assertTrue(AppLocale.isSupportedLanguage(AppLocale.UKRAINIAN))
        assertFalse(AppLocale.isSupportedLanguage("en"))
    }
}
