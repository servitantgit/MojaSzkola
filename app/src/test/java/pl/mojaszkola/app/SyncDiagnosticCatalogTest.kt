package pl.mojaszkola.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SyncDiagnosticCatalogTest {
    @Test
    fun sessionExpiryExplainsThatLocalDataIsPreserved() {
        val diagnostic = SyncDiagnosticCatalog.create("Дитина", "Оцінки", SyncDiagnosticCodes.SESSION_EXPIRED)
        assertEquals("002", diagnostic.code)
        assertEquals("Оцінки", diagnostic.module)
        assert(diagnostic.message.contains("Локальні дані не видалено"))
        assert(diagnostic.technicalDetails.contains("/Me"))
    }

    @Test
    fun detailIsAppendedToTechnicalDetails() {
        val diagnostic = SyncDiagnosticCatalog.create("Дитина", "Авторизація", SyncDiagnosticCodes.SESSION_EXPIRED, "reason=flag_already_set")
        assertEquals("AUTH_SESSION_EXPIRED; перевірка /Me підтвердила завершення сесії; reason=flag_already_set", diagnostic.technicalDetails)
    }

    @Test
    fun omittingDetailPreservesExistingTechnicalDetails() {
        val diagnostic = SyncDiagnosticCatalog.create("Дитина", "Авторизація", SyncDiagnosticCodes.SESSION_EXPIRED)
        assertEquals("AUTH_SESSION_EXPIRED; перевірка /Me підтвердила завершення сесії", diagnostic.technicalDetails)
    }

    @Test
    fun unavailableAndUnknownHaveDifferentStableCodes() {
        val unavailable = SyncDiagnosticCatalog.create("Дитина", "Розклад", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
        val unknown = SyncDiagnosticCatalog.create("Дитина", "Розклад", SyncDiagnosticCodes.INVALID_RESPONSE)
        assertEquals("006", unavailable.code)
        assertEquals("007", unknown.code)
        assert(unavailable.technicalDetails.contains("Unavailable"))
        assert(unknown.technicalDetails.contains("Unknown"))
    }

    @Test
    fun successfulReauthenticationClearsOnlyThatAccountsDiagnostics() {
        val firstAccount = SyncDiagnosticCatalog.create("Дитина 1", "Авторизація", SyncDiagnosticCodes.SESSION_EXPIRED)
        val secondAccount = SyncDiagnosticCatalog.create("Дитина 2", "Розклад", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)

        val remaining = clearSyncDiagnosticsForAccount(listOf(firstAccount, secondAccount), "Дитина 1")

        assertEquals(listOf(secondAccount), remaining)
    }

    @Test
    fun clearingDiagnosticsForAccountWithNoErrorsKeepsEmptyList() {
        assertEquals(emptyList<SyncDiagnostic>(), clearSyncDiagnosticsForAccount(emptyList(), "Дитина"))
    }

    @Test
    fun httpSpecificCodesAreStable() {
        assertEquals("003", SyncDiagnosticCatalog.create("", "", SyncDiagnosticCodes.ACCESS_FORBIDDEN).code)
        assertEquals("004", SyncDiagnosticCatalog.create("", "", SyncDiagnosticCodes.RATE_LIMITED).code)
        assertEquals("005", SyncDiagnosticCatalog.create("", "", SyncDiagnosticCodes.LIBRUS_SERVER_ERROR).code)
    }
    @Test
    fun diagnosticCatalogUsesSelectedDefaultLocaleForPolishMessages() {
        val previous = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale("pl"))
            val diagnostic = SyncDiagnosticCatalog.create("Dziecko", "Оцінки", SyncDiagnosticCodes.SESSION_EXPIRED)
            assertEquals("Wymagane ponowne logowanie", diagnostic.title)
            assertEquals("Oceny", diagnostic.module)
            assert(diagnostic.message.contains("Dane lokalne nie zostały usunięte"))
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }

}
