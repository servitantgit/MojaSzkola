package pl.mojaszkola.app.protocol

import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrusMessagesSessionBootstrapTest {
    private val bootstrapUrl = "https://synergia.librus.pl/wiadomosci3".toHttpUrl()
    private val messagesUrl = "https://wiadomosci.librus.pl/api/".toHttpUrl()

    private fun addMessagesCookie(jar: LibrusCookieJar) {
        jar.saveFromResponse(
            messagesUrl,
            listOf(Cookie.Builder().name("WiadomosciSession").value("session")
                .domain("wiadomosci.librus.pl").path("/").secure().build())
        )
    }

    @Test
    fun acceptsSuccessfulBootstrapWhenMessagesCookieWasIssued() {
        val jar = LibrusCookieJar()
        val executor = LibrusAuthenticationExecutor { _ ->
            addMessagesCookie(jar)
            LibrusAuthenticationHttpResponse(200, "<html>OK</html>", "text/html", null, bootstrapUrl)
        }

        assertTrue(LibrusMessagesSessionBootstrap(executor, jar).establish())
    }

    @Test
    fun rejectsSuccessfulBootstrapWithoutMessagesCookie() {
        val jar = LibrusCookieJar()
        val executor = LibrusAuthenticationExecutor { _ ->
            LibrusAuthenticationHttpResponse(200, "<html>OK</html>", "text/html", null, bootstrapUrl)
        }

        val result = LibrusMessagesSessionBootstrap(executor, jar).establishWithDiagnostics()
        assertFalse(result.ready)
        assertTrue(result.diagnostic.contains("bootstrap_cookie_for_messages_host=false"))
    }

    @Test
    fun identifiesAccessDeniedPageEvenWhenResponseIsSuccessful() {
        val jar = LibrusCookieJar()
        val executor = LibrusAuthenticationExecutor { _ ->
            addMessagesCookie(jar)
            LibrusAuthenticationHttpResponse(200, "<html>Brak dostępu</html>", "text/html", null, bootstrapUrl,
                setCookieNames = setOf("WiadomosciSession"))
        }

        val result = LibrusMessagesSessionBootstrap(executor, jar).establishWithDiagnostics()
        assertFalse(result.ready)
        assertTrue(result.requiresReauthentication)
        assertTrue(result.diagnostic.contains("bootstrap_access_denied=true"))
        assertTrue(result.diagnostic.contains("body_length="))
        assertTrue(result.diagnostic.contains("denial_marker_count=1"))
        assertTrue(result.diagnostic.contains("response_cookie_names=WiadomosciSession"))
        assertTrue(result.diagnostic.contains("oauth_token_present=false"))
        assertTrue(result.diagnostic.contains("messages_cookie_present=true"))
        assertFalse(result.diagnostic.contains("<html>"))
    }

    @Test
    fun reauthenticatesOnceAndRepeatsDeniedBootstrap() {
        val jar = LibrusCookieJar()
        var requests = 0
        var logins = 0
        val executor = LibrusAuthenticationExecutor { _ ->
            requests++
            if (requests == 1) {
                LibrusAuthenticationHttpResponse(200, "<html>Brak dostępu</html>", "text/html", null, bootstrapUrl)
            } else {
                addMessagesCookie(jar)
                LibrusAuthenticationHttpResponse(200, "<html>OK</html>", "text/html", null, bootstrapUrl)
            }
        }

        val result = LibrusMessagesSessionBootstrap(executor, jar).establishWithRecovery {
            logins++
            true
        }

        assertTrue(result.ready)
        assertEquals(2, requests)
        assertEquals(1, logins)
        assertTrue(result.diagnostic.contains("reauthentication=success"))
    }

    @Test
    fun doesNotRepeatBootstrapWhenReauthenticationFails() {
        val jar = LibrusCookieJar()
        var requests = 0
        var logins = 0
        val executor = LibrusAuthenticationExecutor { _ ->
            requests++
            LibrusAuthenticationHttpResponse(200, "<html>Brak dostępu</html>", "text/html", null, bootstrapUrl)
        }

        val result = LibrusMessagesSessionBootstrap(executor, jar).establishWithRecovery {
            logins++
            false
        }

        assertFalse(result.ready)
        assertEquals(1, requests)
        assertEquals(1, logins)
        assertTrue(result.diagnostic.contains("reauthentication=failed"))
    }

    @Test
    fun reportsWhenBootstrapRemainsDeniedAfterReauthentication() {
        val jar = LibrusCookieJar()
        var requests = 0
        val executor = LibrusAuthenticationExecutor { _ ->
            requests++
            LibrusAuthenticationHttpResponse(200, "<html>Brak dostępu</html>", "text/html", null, bootstrapUrl)
        }

        val result = LibrusMessagesSessionBootstrap(executor, jar).establishWithRecovery { true }

        assertFalse(result.ready)
        assertEquals(2, requests)
        assertTrue(result.diagnostic.contains("reauthentication=success_retry_failed"))
    }

    @Test
    fun rejectsNonSuccessfulBootstrap() {
        val jar = LibrusCookieJar()
        val executor = LibrusAuthenticationExecutor { _ ->
            LibrusAuthenticationHttpResponse(403, "Forbidden", "text/plain", null, bootstrapUrl)
        }

        val result = LibrusMessagesSessionBootstrap(executor, jar).establishWithDiagnostics()
        assertFalse(result.ready)
        assertTrue(result.diagnostic.contains("bootstrap_http_status=403"))
    }

    @Test
    fun rejectsBootstrapNetworkFailure() {
        val jar = LibrusCookieJar()
        val executor = LibrusAuthenticationExecutor { throw java.io.IOException("offline") }

        assertFalse(LibrusMessagesSessionBootstrap(executor, jar).establish())
    }
}
