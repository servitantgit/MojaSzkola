package pl.mojaszkola.app.session

import java.util.Base64
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.mojaszkola.app.protocol.LibrusCookieJar

class LibrusSessionPersistenceTest {
    private val gateway = "https://synergia.librus.pl/".toHttpUrl()

    @Test
    fun persistsAndRestoresOnlyAnEstablishedSession() {
        val sourceJar = LibrusCookieJar().apply { restoreCookies(requiredCookies()) }
        val sourceStore = memoryStore()
        val persistence = LibrusSessionPersistence(sourceStore, LibrusCookieSnapshotCodec(), sourceJar)

        persistence.persistEstablishedSession(gateway)

        val restoredJar = LibrusCookieJar()
        val restored = LibrusSessionPersistence(sourceStore, LibrusCookieSnapshotCodec(), restoredJar)
        assertTrue(restored.restoreSession(gateway))
        assertTrue(restoredJar.hasRequiredSessionCookies(gateway))
        assertEquals(2, restoredJar.storedCookieCount())
    }

    @Test
    fun recoversMissingSnapshotFromCompleteInMemoryAccountSession() {
        val store = memoryStore()
        val jar = LibrusCookieJar().apply { restoreCookies(requiredCookies()) }
        val persistence = LibrusSessionPersistence(store, LibrusCookieSnapshotCodec(), jar)

        assertTrue(persistence.restoreSession(gateway))
        jar.clear()
        assertTrue(persistence.restoreSession(gateway))
        assertTrue(jar.hasRequiredSessionCookies(gateway))
    }

    @Test
    fun persistsOauthTokenRotationEvenWhenRequiredSessionCookiesAreUnchanged() {
        val storage = CountingStorage()
        val store = EncryptedSessionStore(storage, Base64TestCipher())
        val jar = LibrusCookieJar().apply { restoreCookies(requiredCookies()) }
        val persistence = LibrusSessionPersistence(store, LibrusCookieSnapshotCodec(), jar)
        persistence.persistEstablishedSession(gateway)
        val initialWrites = storage.writeCount

        jar.saveFromResponse(gateway, listOf(cookie("oauth_token", "fresh-token", "synergia.librus.pl")))

        assertEquals(initialWrites + 1, storage.writeCount)
        jar.clear()
        assertTrue(persistence.restoreSession(gateway))
        assertEquals("fresh-token", jar.loadForRequest(gateway).first { it.name == "oauth_token" }.value)
    }

    @Test
    fun automaticallyPersistsChangedSessionCookiesButNotUnrelatedOrIdenticalCookies() {
        val storage = CountingStorage()
        val store = EncryptedSessionStore(storage, Base64TestCipher())
        val jar = LibrusCookieJar().apply { restoreCookies(requiredCookies()) }
        val persistence = LibrusSessionPersistence(store, LibrusCookieSnapshotCodec(), jar)
        persistence.persistEstablishedSession(gateway)
        val initialWrites = storage.writeCount

        jar.saveFromResponse(gateway, listOf(cookie("analytics", "one", "librus.pl")))
        jar.saveFromResponse(gateway, listOf(sessionCookie("DZIENNIKSID", "session-a")))
        assertEquals(initialWrites, storage.writeCount)

        jar.saveFromResponse(gateway, listOf(sessionCookie("DZIENNIKSID", "rotated-session")))
        assertEquals(initialWrites + 1, storage.writeCount)

        jar.clear()
        assertTrue(persistence.restoreSession(gateway))
        assertEquals(
            "rotated-session",
            jar.loadForRequest(gateway).first { it.name == "DZIENNIKSID" }.value
        )
    }

    @Test
    fun doesNotPersistCookiesUntilLoginIsConfirmed() {
        val storage = CountingStorage()
        val jar = LibrusCookieJar().apply { restoreCookies(requiredCookies()) }
        val persistence = LibrusSessionPersistence(
            EncryptedSessionStore(storage, Base64TestCipher()),
            LibrusCookieSnapshotCodec(),
            jar
        )
        persistence.persistEstablishedSession(gateway)
        val initialWrites = storage.writeCount

        persistence.beginLoginAttempt()
        jar.clear()
        jar.saveFromResponse(gateway, requiredCookies())

        assertEquals(initialWrites, storage.writeCount)
        persistence.persistEstablishedSession(gateway)
        assertEquals(initialWrites + 1, storage.writeCount)
    }

    @Test
    fun refusesToPersistIncompleteSession() {
        val jar = LibrusCookieJar().apply { restoreCookies(listOf(sessionCookie("DZIENNIKSID", "only-one"))) }
        val persistence = LibrusSessionPersistence(memoryStore(), LibrusCookieSnapshotCodec(), jar)

        val error = runCatching { persistence.persistEstablishedSession(gateway) }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
    }

    @Test
    fun invalidSnapshotIsDiscardedAndExistingCookiesAreCleared() {
        val store = memoryStore().apply { save("not-a-cookie-snapshot") }
        val jar = LibrusCookieJar().apply { restoreCookies(requiredCookies()) }
        val persistence = LibrusSessionPersistence(store, LibrusCookieSnapshotCodec(), jar)

        assertFalse(persistence.restoreSession(gateway))
        assertEquals(0, jar.storedCookieCount())
        assertEquals(null, store.load())
    }

    @Test
    fun undecryptableSnapshotIsDiscardedWithoutKeepingMemoryCookies() {
        val storage = MemoryStorage().apply { value = "corrupt-ciphertext" }
        val store = EncryptedSessionStore(storage, object : SessionCipher {
            override fun encrypt(plaintext: String): String = plaintext
            override fun decrypt(ciphertext: String): String = error("synthetic decryption failure")
        })
        val jar = LibrusCookieJar().apply { restoreCookies(requiredCookies()) }
        val persistence = LibrusSessionPersistence(store, LibrusCookieSnapshotCodec(), jar)

        assertFalse(persistence.restoreSession(gateway))
        assertEquals(0, jar.storedCookieCount())
        assertEquals(null, storage.value)
    }

    @Test
    fun restoreTracksMissingAndRestoredOutcomes() {
        val store = memoryStore()
        val jar = LibrusCookieJar()
        val persistence = LibrusSessionPersistence(store, LibrusCookieSnapshotCodec(), jar)
        assertFalse(persistence.restoreSession(gateway))
        assertEquals(LibrusSessionRestoreOutcome.Missing, persistence.lastRestoreOutcome)
        jar.restoreCookies(requiredCookies())
        assertTrue(persistence.restoreSession(gateway))
        assertEquals(LibrusSessionRestoreOutcome.Restored, persistence.lastRestoreOutcome)
    }

    @Test
    fun incompleteSnapshotRecordsCookieSummaryBeforeClearing() {
        val store = memoryStore().apply {
            save(LibrusCookieSnapshotCodec().encode(listOf(sessionCookie("DZIENNIKSID", "secret-value"))))
        }
        val persistence = LibrusSessionPersistence(store, LibrusCookieSnapshotCodec(), LibrusCookieJar())
        assertFalse(persistence.restoreSession(gateway))
        assertEquals(LibrusSessionRestoreOutcome.Incomplete, persistence.lastRestoreOutcome)
        assertEquals("DZIENNIKSID:session", persistence.lastRestoreCookieSummary)
        assertEquals(null, store.load())
    }

    @Test
    fun corruptSnapshotIsDistinguishedFromMissingSnapshot() {
        val store = memoryStore().apply { save("not-a-cookie-snapshot") }
        val persistence = LibrusSessionPersistence(store, LibrusCookieSnapshotCodec(), LibrusCookieJar())
        assertFalse(persistence.restoreSession(gateway))
        assertEquals(LibrusSessionRestoreOutcome.Corrupt, persistence.lastRestoreOutcome)
        assertEquals("unparseable", persistence.lastRestoreCookieSummary)
    }

    @Test
    fun persistsDeviceCookieWithOAuthPathAndRestoresPathMatching() {
        val deviceCookie = Cookie.Builder()
            .name("DeviceCookie").value("synthetic-device")
            .hostOnlyDomain("api.librus.pl").path("/OAuth")
            .secure().httpOnly().expiresAt(System.currentTimeMillis() + 31_536_000_000L)
            .build()
        val jar = LibrusCookieJar().apply { restoreCookies(requiredCookies() + apiSessionCookies() + deviceCookie) }
        val store = memoryStore()
        val persistence = LibrusSessionPersistence(store, LibrusCookieSnapshotCodec(), jar)
        persistence.persistEstablishedSession(gateway)

        jar.clear()
        assertTrue(persistence.restoreSession(gateway))

        val authorizationUrl = "https://api.librus.pl/OAuth/Authorization?client_id=46".toHttpUrl()
        val apiRootUrl = "https://api.librus.pl/".toHttpUrl()
        val restoredDeviceCookie = jar.loadForRequest(authorizationUrl).single { it.name == "DeviceCookie" }
        assertEquals("/OAuth", restoredDeviceCookie.path)
        assertTrue(restoredDeviceCookie.hostOnly)
        assertTrue(jar.loadForRequest(authorizationUrl).any { it.name == "DZIENNIKSID" })
        assertTrue(jar.loadForRequest(authorizationUrl).any { it.name == "SDZIENNIKSID" })
        assertFalse(jar.loadForRequest(apiRootUrl).any { it.name == "DeviceCookie" })
    }

    @Test
    fun clearRemovesPersistedAndInMemorySession() {
        val store = memoryStore()
        val jar = LibrusCookieJar().apply { restoreCookies(requiredCookies()) }
        val persistence = LibrusSessionPersistence(store, LibrusCookieSnapshotCodec(), jar)
        persistence.persistEstablishedSession(gateway)

        persistence.clear()

        assertEquals(0, jar.storedCookieCount())
        assertEquals(null, store.load())
    }

    private fun apiSessionCookies(): List<Cookie> = listOf(
        Cookie.Builder().name("DZIENNIKSID").value("api-session-a")
            .hostOnlyDomain("api.librus.pl").path("/OAuth").secure().build(),
        Cookie.Builder().name("SDZIENNIKSID").value("api-session-b")
            .hostOnlyDomain("api.librus.pl").path("/OAuth").secure().build()
    )

    private fun requiredCookies(): List<Cookie> =
        listOf(sessionCookie("DZIENNIKSID", "session-a"), sessionCookie("SDZIENNIKSID", "session-b"))

    private fun sessionCookie(name: String, value: String): Cookie =
        Cookie.Builder().name(name).value(value).hostOnlyDomain("synergia.librus.pl")
            .path("/").secure().httpOnly().build()

    private fun cookie(name: String, value: String, domain: String): Cookie =
        Cookie.Builder().name(name).value(value).domain(domain).path("/").secure().build()

    private fun memoryStore(): EncryptedSessionStore =
        EncryptedSessionStore(MemoryStorage(), Base64TestCipher())

    private open class MemoryStorage : EncryptedValueStorage {
        var value: String? = null
        override fun write(value: String) { this.value = value }
        override fun read(): String? = value
        override fun delete() { value = null }
    }

    private class CountingStorage : MemoryStorage() {
        var writeCount = 0
        override fun write(value: String) {
            writeCount++
            super.write(value)
        }
    }

    private class Base64TestCipher : SessionCipher {
        override fun encrypt(plaintext: String): String =
            Base64.getEncoder().encodeToString(plaintext.toByteArray(Charsets.UTF_8))

        override fun decrypt(ciphertext: String): String =
            String(Base64.getDecoder().decode(ciphertext), Charsets.UTF_8)
    }
}
