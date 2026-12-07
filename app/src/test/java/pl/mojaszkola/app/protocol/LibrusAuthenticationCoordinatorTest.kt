package pl.mojaszkola.app.protocol

import java.util.Base64
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.mojaszkola.app.session.EncryptedSessionStore
import pl.mojaszkola.app.session.EncryptedValueStorage
import pl.mojaszkola.app.session.LibrusCookieSnapshotCodec
import pl.mojaszkola.app.session.LibrusSessionPersistence
import pl.mojaszkola.app.session.SessionCipher

class LibrusAuthenticationCoordinatorTest {
    private val gateway = "https://synergia.librus.pl/gateway/".toHttpUrl()
    private val catalog = ProtocolCatalogValidator().validate(
        """
        {
          "catalogFormatVersion":"1.0",
          "protocolId":"librus-synergia",
          "protocolVersion":"1.0.0",
          "minimumEngineVersion":"1.0.0",
          "baseUrls":{"api":"https://api.librus.pl","gateway":"https://synergia.librus.pl/gateway/api/2.0"},
          "security":{"httpsOnly":true},
          "endpoints":[],
          "compatibility":{"engineApiLevel":1,"catalogExecutable":false,"arbitraryRemoteCode":false}
        }
        """.trimIndent()
    )

    @Test
    fun forcedRefreshUsesDedicatedRefreshAction() {
        var normalCalled = false
        var forcedCalled = false
        val coordinator = LibrusAuthenticationCoordinator(
            loadCatalog = { CatalogLoadResult.Cached(catalog, "cached") },
            loginAction = { _, _, _ -> error("login must not run") },
            sessionPersistence = persistence(LibrusCookieJar()),
            loadCachedCatalog = { CatalogLoadResult.Cached(catalog, "cached") },
            refreshSessionAction = {
                normalCalled = true
                LibrusSessionRefreshResult.NotRefreshed
            },
            forceRefreshSessionAction = {
                forcedCalled = true
                LibrusSessionRefreshResult.Refreshed
            }
        )

        assertEquals(LibrusSessionRefreshResult.NotRefreshed, coordinator.refreshSession())
        assertTrue(normalCalled)
        assertEquals(LibrusSessionRefreshResult.Refreshed, coordinator.refreshSession(force = true))
        assertTrue(forcedCalled)
    }

    @Test
    fun persistsSessionOnlyAfterLoginActionEstablishesIt() {
        val jar = LibrusCookieJar()
        val persistence = persistence(jar)
        var receivedCredentials: Pair<String, String>? = null
        val coordinator = LibrusAuthenticationCoordinator(
            loadCatalog = { CatalogLoadResult.Updated(catalog, cached = true) },
            loginAction = { loaded, login, password ->
                assertEquals(catalog, loaded)
                receivedCredentials = login to password
                jar.restoreCookies(requiredCookies())
                LibrusLoginSession(gateway)
            },
            sessionPersistence = persistence
        )

        val session = coordinator.login("synthetic-user", "synthetic-password")

        assertEquals(gateway, session.gatewayUrl)
        assertEquals("synthetic-user" to "synthetic-password", receivedCredentials)
        assertTrue(persistence.restoreSession(gateway))
        assertTrue(jar.hasRequiredSessionCookies(gateway))
    }

    @Test
    fun doesNotPersistWhenLoginActionFails() {
        val jar = LibrusCookieJar()
        val sessionPersistence = persistence(jar)
        val coordinator = LibrusAuthenticationCoordinator(
            loadCatalog = { CatalogLoadResult.Updated(catalog, cached = false) },
            loginAction = { _, _, _ -> throw LibrusSessionNotEstablishedException(401) },
            sessionPersistence = sessionPersistence
        )

        assertThrows(LibrusSessionNotEstablishedException::class.java) {
            coordinator.login("synthetic-user", "synthetic-password")
        }
        assertFalse(sessionPersistence.restoreSession(gateway))
        assertEquals(0, jar.storedCookieCount())
    }

    @Test
    fun restoresSavedSessionUsingGatewayFromValidatedCatalog() {
        val jar = LibrusCookieJar()
        val sessionPersistence = persistence(jar)
        jar.restoreCookies(requiredCookies())
        sessionPersistence.persistEstablishedSession(gateway)
        jar.clear()
        var serverValidationCalled = false
        var networkCatalogLoadCalled = false
        val coordinator = LibrusAuthenticationCoordinator(
            loadCatalog = {
                networkCatalogLoadCalled = true
                error("account switching must not refresh the protocol catalog")
            },
            loginAction = { _, _, _ -> error("login must not run during restore") },
            sessionPersistence = sessionPersistence,
            validateSession = {
                serverValidationCalled = true
                error("account switching must not contact the Librus validation endpoint")
            },
            loadCachedCatalog = { CatalogLoadResult.Cached(catalog, "offline cache") }
        )

        assertEquals(SessionRestoreResult.RestoredLocally, coordinator.restoreSession())
        assertFalse(serverValidationCalled)
        assertFalse(networkCatalogLoadCalled)
        assertTrue(jar.hasRequiredSessionCookies(gateway))
    }

    @Test
    fun preservesEncryptedSnapshotWhenCatalogIsUnavailable() {
        val jar = LibrusCookieJar()
        val sessionPersistence = persistence(jar)
        jar.restoreCookies(requiredCookies())
        sessionPersistence.persistEstablishedSession(gateway)
        jar.clear()
        val coordinator = LibrusAuthenticationCoordinator(
            loadCatalog = { CatalogLoadResult.Failed("offline") },
            loginAction = { _, _, _ -> error("login must not run during restore") },
            sessionPersistence = sessionPersistence
        )

        assertEquals(SessionRestoreResult.CatalogUnavailable, coordinator.restoreSession())
        assertEquals(0, jar.storedCookieCount())
        assertTrue(sessionPersistence.restoreSession(gateway))
    }

    @Test
    fun reportsCatalogFailureWithoutAttemptingLogin() {
        var loginCalled = false
        val coordinator = LibrusAuthenticationCoordinator(
            loadCatalog = { CatalogLoadResult.Failed("catalog unavailable") },
            loginAction = { _, _, _ ->
                loginCalled = true
                LibrusLoginSession(gateway)
            },
            sessionPersistence = persistence(LibrusCookieJar())
        )

        val error = assertThrows(java.io.IOException::class.java) {
            coordinator.login("synthetic-user", "synthetic-password")
        }

        assertEquals("catalog unavailable", error.message)
        assertFalse(loginCalled)
    }


    @Test
    fun clearsSavedSessionOnlyWhenGatewayConfirmsUnauthorized() {
        val jar = LibrusCookieJar()
        val saved = persistence(jar)
        jar.restoreCookies(requiredCookies())
        saved.persistEstablishedSession(gateway)
        jar.clear()
        val coordinator = LibrusAuthenticationCoordinator(
            loadCatalog = { CatalogLoadResult.Cached(catalog, "cached") },
            loginAction = { _, _, _ -> error("login must not run") },
            sessionPersistence = saved,
            validateSession = { LibrusSessionValidationResult.Unauthorized }
        )

        assertEquals(SessionRestoreResult.SessionExpired, coordinator.restoreAndValidateSession())
        assertFalse(saved.restoreSession(gateway))
        assertEquals(0, jar.storedCookieCount())
    }

    @Test
    fun preservesSavedSessionWhenGatewayIsUnavailable() {
        val jar = LibrusCookieJar()
        val saved = persistence(jar)
        jar.restoreCookies(requiredCookies())
        saved.persistEstablishedSession(gateway)
        jar.clear()
        val coordinator = LibrusAuthenticationCoordinator(
            loadCatalog = { CatalogLoadResult.Cached(catalog, "cached") },
            loginAction = { _, _, _ -> error("login must not run") },
            sessionPersistence = saved,
            validateSession = { LibrusSessionValidationResult.Unavailable }
        )

        assertEquals(SessionRestoreResult.SessionValidationUnavailable, coordinator.restoreAndValidateSession())
        assertTrue(jar.hasRequiredSessionCookies(gateway))
        jar.clear()
        assertTrue(saved.restoreSession(gateway))
    }


    @Test
    fun onlyRestorableSessionOutcomesAllowAccountSwitch() {
        assertTrue(SessionRestoreResult.RestoredLocally.isUsableForAccountSwitch())
        assertTrue(SessionRestoreResult.RestoredAndValidated.isUsableForAccountSwitch())
        assertTrue(SessionRestoreResult.SessionValidationUnavailable.isUsableForAccountSwitch())
        assertTrue(SessionRestoreResult.SessionValidationUnknown.isUsableForAccountSwitch())
        assertFalse(SessionRestoreResult.NoSavedSession.isUsableForAccountSwitch())
        assertFalse(SessionRestoreResult.SessionExpired.isUsableForAccountSwitch())
        assertFalse(SessionRestoreResult.CatalogUnavailable.isUsableForAccountSwitch())
    }

    @Test
    fun preservesSavedSessionWhenGatewayConfirmsValidAfterModuleUnauthorized() {
        val jar = LibrusCookieJar()
        val saved = persistence(jar)
        jar.restoreCookies(requiredCookies())
        saved.persistEstablishedSession(gateway)
        jar.clear()
        val coordinator = LibrusAuthenticationCoordinator(
            loadCatalog = { CatalogLoadResult.Cached(catalog, "cached") },
            loginAction = { _, _, _ -> error("login must not run") },
            sessionPersistence = saved,
            validateSession = { LibrusSessionValidationResult.Valid }
        )

        assertEquals(SessionRestoreResult.RestoredAndValidated, coordinator.restoreAndValidateSession())
        assertTrue(saved.restoreSession(gateway))
        assertTrue(jar.hasRequiredSessionCookies(gateway))
    }

    private fun persistence(jar: LibrusCookieJar): LibrusSessionPersistence {
        val storage = object : EncryptedValueStorage {
            var value: String? = null
            override fun write(value: String) { this.value = value }
            override fun read(): String? = value
            override fun delete() { value = null }
        }
        val cipher = object : SessionCipher {
            override fun encrypt(plaintext: String): String =
                Base64.getEncoder().encodeToString(plaintext.toByteArray(Charsets.UTF_8))
            override fun decrypt(ciphertext: String): String =
                String(Base64.getDecoder().decode(ciphertext), Charsets.UTF_8)
        }
        return LibrusSessionPersistence(
            EncryptedSessionStore(storage, cipher),
            LibrusCookieSnapshotCodec(),
            jar
        )
    }

    private fun requiredCookies(): List<Cookie> = listOf(
        Cookie.Builder().name("DZIENNIKSID").value("synthetic-a")
            .domain("librus.pl").path("/gateway").secure().build(),
        Cookie.Builder().name("SDZIENNIKSID").value("synthetic-b")
            .domain("librus.pl").path("/gateway").secure().build()
    )
}
