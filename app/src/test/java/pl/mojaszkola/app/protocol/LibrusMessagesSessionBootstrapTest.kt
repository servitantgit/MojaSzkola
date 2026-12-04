package pl.mojaszkola.app.protocol

import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrusMessagesSessionBootstrapTest {
    private val bootstrapUrl = "https://synergia.librus.pl/wiadomosci3".toHttpUrl()
    private val messagesUrl = "https://wiadomosci.librus.pl/api/".toHttpUrl()

    @Test
    fun acceptsSuccessfulBootstrapWhenMessagesCookieWasIssued() {
        val jar = LibrusCookieJar()
        val executor = LibrusAuthenticationExecutor { request ->
            jar.saveFromResponse(
                messagesUrl,
                listOf(Cookie.Builder().name("WiadomosciSession").value("session")
                    .domain("wiadomosci.librus.pl").path("/").secure().build())
            )
            LibrusAuthenticationHttpResponse(200, "<html>OK</html>", "text/html", null, bootstrapUrl)
        }

        assertTrue(LibrusMessagesSessionBootstrap(executor, jar).establish())
    }

    @Test
    fun rejectsSuccessfulBootstrapWithoutMessagesCookie() {
        val jar = LibrusCookieJar()
        val executor = LibrusAuthenticationExecutor { request ->
            LibrusAuthenticationHttpResponse(200, "<html>OK</html>", "text/html", null, bootstrapUrl)
        }

        val result = LibrusMessagesSessionBootstrap(executor, jar).establishWithDiagnostics()
        assertFalse(result.ready)
        assertTrue(result.diagnostic.contains("bootstrap_cookie_for_messages_host=false"))
    }

    @Test
    fun rejectsLibrusAccessDeniedPageEvenWhenResponseIsSuccessful() {
        val jar = LibrusCookieJar()
        val executor = LibrusAuthenticationExecutor { request ->
            jar.saveFromResponse(
                messagesUrl,
                listOf(Cookie.Builder().name("WiadomosciSession").value("session")
                    .domain("wiadomosci.librus.pl").path("/").secure().build())
            )
            LibrusAuthenticationHttpResponse(200, "<html>Brak dostępu</html>", "text/html", null, bootstrapUrl)
        }

        val result = LibrusMessagesSessionBootstrap(executor, jar).establishWithDiagnostics()
        assertFalse(result.ready)
        assertTrue(result.diagnostic.contains("bootstrap_access_denied=true"))
    }

    @Test
    fun rejectsNonSuccessfulBootstrap() {
        val jar = LibrusCookieJar()
        val executor = LibrusAuthenticationExecutor { request ->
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
