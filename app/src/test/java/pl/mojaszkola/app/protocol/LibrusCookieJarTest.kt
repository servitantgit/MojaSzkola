package pl.mojaszkola.app.protocol

import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrusCookieJarTest {
    private val jar = LibrusCookieJar()
    private val apiUrl = "https://api.librus.pl/OAuth/Authorization".toHttpUrl()
    private val gatewayUrl = "https://synergia.librus.pl/gateway/api/2.0/".toHttpUrl()
    private val externalUrl = "https://example.com/".toHttpUrl()

    @Test
    fun storesOnlyCookiesFromTrustedLibrusHosts() {
        jar.saveFromResponse(apiUrl, listOf(
            cookie("state", "oauth-state", "librus.pl"),
            cookie("foreign", "must-not-be-stored", "librus.pl")
        ))
        jar.saveFromResponse(externalUrl, listOf(
            cookie("external", "must-not-be-stored", "example.com")
        ))

        assertEquals(2, jar.storedCookieCount())
        assertTrue(jar.loadForRequest(externalUrl).isEmpty())
    }

    @Test
    fun usesCookieDomainMatchingToPreventCrossHostLeakage() {
        jar.saveFromResponse(apiUrl, listOf(
            cookie("hostOnly", "api-only", "api.librus.pl", hostOnly = true),
            cookie("shared", "librus-wide", "librus.pl")
        ))

        val gatewayCookies = jar.loadForRequest(gatewayUrl).associate { it.name to it.value }
        assertFalse("hostOnly" in gatewayCookies)
        assertEquals("librus-wide", gatewayCookies["shared"])

        val apiCookies = jar.loadForRequest(apiUrl).associate { it.name to it.value }
        assertEquals("api-only", apiCookies["hostOnly"])
        assertEquals("librus-wide", apiCookies["shared"])
    }

    @Test
    fun respectsCookiePathMatching() {
        val otherPathUrl = "https://api.librus.pl/other/page".toHttpUrl()
        jar.saveFromResponse(apiUrl, listOf(
            Cookie.Builder().name("oauth").value("path-bound")
                .domain("api.librus.pl").path("/OAuth").secure().build()
        ))
        jar.saveFromResponse(otherPathUrl, listOf(
            Cookie.Builder().name("other").value("other-path")
                .domain("api.librus.pl").path("/other").secure().build()
        ))

        assertEquals(listOf("oauth"), jar.loadForRequest(apiUrl).map { it.name })
        assertEquals(listOf("other"), jar.loadForRequest(otherPathUrl).map { it.name })
    }

    @Test
    fun gatewayPathCookiesAreCopiedToRootAndReachMessagesApi() {
        val source = "https://synergia.librus.pl/refreshToken".toHttpUrl()
        val destination = "https://wiadomosci.librus.pl/".toHttpUrl()
        jar.saveFromResponse(source, listOf(
            Cookie.Builder().name("cookiesession1").value("path-cookie")
                .hostOnlyDomain("synergia.librus.pl").path("/gateway").secure().build(),
            Cookie.Builder().name("root-session").value("root-cookie")
                .hostOnlyDomain("synergia.librus.pl").path("/").secure().build()
        ))

        val names = jar.cookieNamesForHost(source)
        val copied = jar.copyCookiesToHost(source, destination, names)
        val messagesCookies = jar.snapshotCookies().filter { it.domain == "wiadomosci.librus.pl" }
        val apiRequestUrl = "https://wiadomosci.librus.pl/api/inbox/messages?page=1".toHttpUrl()

        assertEquals(setOf("cookiesession1", "root-session"), names)
        assertEquals(names, copied)
        assertEquals(setOf("/"), messagesCookies.map { it.path }.toSet())
        assertTrue(messagesCookies.all { it.hostOnly })
        assertEquals(names, jar.cookieNamesForRequest(apiRequestUrl))
    }

    @Test
    fun requiresBothSessionCookiesToMatchTheSynergiaHost() {
        jar.saveFromResponse(apiUrl, listOf(
            cookie("DZIENNIKSID", "session-a", "librus.pl"),
            cookie("SDZIENNIKSID", "session-b", "librus.pl")
        ))

        assertTrue(jar.hasRequiredSessionCookies(gatewayUrl))
        assertFalse(jar.hasRequiredSessionCookies(externalUrl))
    }

    @Test
    fun doesNotAcceptSessionCookiesThatCannotReachSynergia() {
        jar.saveFromResponse(apiUrl, listOf(
            cookie("DZIENNIKSID", "session-a", "api.librus.pl", hostOnly = true),
            cookie("SDZIENNIKSID", "session-b", "api.librus.pl", hostOnly = true)
        ))

        assertFalse(jar.hasRequiredSessionCookies(gatewayUrl))
    }

    @Test
    fun notifiesOnlyWhenRequiredSessionCookieStateChanges() {
        var notifications = 0
        jar.setSessionCookieChangeListener { notifications++ }
        val sessionA = cookie("DZIENNIKSID", "session-a", "librus.pl")
        val sessionB = cookie("SDZIENNIKSID", "session-b", "librus.pl")

        jar.saveFromResponse(apiUrl, listOf(sessionA, sessionB))
        assertEquals(1, notifications)

        jar.saveFromResponse(apiUrl, listOf(sessionA, sessionB))
        assertEquals(1, notifications)

        jar.saveFromResponse(apiUrl, listOf(cookie("analytics", "x", "librus.pl")))
        assertEquals(1, notifications)

        jar.saveFromResponse(apiUrl, listOf(cookie("DZIENNIKSID", "rotated", "librus.pl")))
        assertEquals(2, notifications)
    }

    @Test
    fun replacesSameCookieIdentityAndCanClearSession() {
        jar.saveFromResponse(apiUrl, listOf(cookie("state", "old", "librus.pl")))
        jar.saveFromResponse(apiUrl, listOf(cookie("state", "new", "librus.pl")))

        assertEquals(1, jar.storedCookieCount())
        assertEquals("new", jar.loadForRequest(apiUrl).single().value)

        jar.clear()
        assertEquals(0, jar.storedCookieCount())
        assertTrue(jar.loadForRequest(apiUrl).isEmpty())
    }

    @Test
    fun snapshotAndRestorePreserveCookieMatching() {
        val messagesUrl = "https://wiadomosci.librus.pl/api/me".toHttpUrl()
        jar.saveFromResponse(apiUrl, listOf(
            cookie("hostOnly", "api-only", "api.librus.pl", hostOnly = true),
            cookie("shared", "librus-wide", "librus.pl")
        ))
        jar.saveFromResponse(messagesUrl, listOf(cookie("WiadomosciSession", "messages", "wiadomosci.librus.pl")))
        val restored = LibrusCookieJar()

        restored.restoreCookies(jar.snapshotCookies())

        assertEquals(
            jar.loadForRequest(apiUrl).map { it.name to it.value },
            restored.loadForRequest(apiUrl).map { it.name to it.value }
        )
        assertEquals(
            listOf("shared"),
            restored.loadForRequest(gatewayUrl).map { it.name }
        )
        assertEquals(listOf("shared", "WiadomosciSession"), restored.loadForRequest(messagesUrl).map { it.name })
    }

    @Test
    fun rejectsUntrustedCookieDuringRestoreWithoutChangingExistingJar() {
        jar.saveFromResponse(apiUrl, listOf(cookie("safe", "keep", "librus.pl")))
        val unsafe = Cookie.Builder().name("foreign").value("x")
            .domain("example.com").path("/").secure().build()

        val error = runCatching { jar.restoreCookies(listOf(unsafe)) }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertEquals("keep", jar.loadForRequest(apiUrl).single().value)
    }

    private fun cookie(
        name: String,
        value: String,
        domain: String,
        hostOnly: Boolean = false
    ): Cookie {
        val builder = Cookie.Builder().name(name).value(value).path("/")
        if (hostOnly) builder.hostOnlyDomain(domain) else builder.domain(domain)
        return builder.secure().build()
    }
}
