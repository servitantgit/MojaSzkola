package pl.mojaszkola.app.protocol

import java.io.IOException
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrusMessagesClientTest {
    private val roots = listOf(
        "https://synergia.librus.pl/gateway/api/2.0",
        "https://api.librus.pl/2.0",
        "https://api.librus.pl/3.0"
    )

    @Test
    fun inboxUsesPrimaryHtmlPageWithoutCallingRetiredMailboxRoutes() {
        val hits = mutableListOf<String>()
        val html = """<table><tr><td>Jan Kowalski</td><td><a href="/wiadomosci/1/5/42">Wizyta studyjna</a></td><td>2026-12-05</td></tr></table>"""
        val executor = LibrusAuthenticationExecutor { request ->
            hits += "${request.method} ${request.url.host}${request.url.encodedPath}"
            if (request.url.encodedPath == "/wiadomosci/5") response(request, 200, html, "text/html")
            else response(request, 404, "not found", "text/plain")
        }
        val result = LibrusMessagesClient(executor, roots).loadInbox()
        assertTrue(result is LibrusMessagesInboxResult.Success)
        assertEquals(listOf("5-42"), (result as LibrusMessagesInboxResult.Success).messages.map { it.id })
        assertEquals(listOf("GET synergia.librus.pl/wiadomosci/5"), hits)
        assertFalse(hits.any { it.contains("wiadomosci.librus.pl") || it.contains("/wiadomosci2") ||
            it.contains("/wiadomosci3") || it.contains("/api/") || it.contains("/Messages") ||
            it.contains("/Auth/TokenInfo") || it.contains("/Auth/UserInfo") || it.contains("/Auth/AutoLoginToken") ||
            it.contains("/nowy/inbox") })
    }

    @Test
    fun inboxRetainsSecondHtmlRouteOnlyAsFallback() {
        val hits = mutableListOf<String>()
        val html = """<table><tr><td>Jan Kowalski</td><td><a href="/wiadomosci/1/5/43">Plan wycieczki</a></td><td>2026-12-06</td></tr></table>"""
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.url.encodedPath
            when (request.url.encodedPath) {
                "/wiadomosci/5" -> response(request, 200, "<html><body>empty</body></html>", "text/html")
                "/wiadomosci" -> response(request, 200, html, "text/html")
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val result = LibrusMessagesClient(executor, roots).loadInbox()
        assertTrue(result is LibrusMessagesInboxResult.Success)
        assertEquals(listOf("5-43"), (result as LibrusMessagesInboxResult.Success).messages.map { it.id })
        assertEquals(listOf("/wiadomosci/5", "/wiadomosci"), hits)
    }

    @Test
    fun sentListUsesSynergiaHtmlRoute() {
        val hits = mutableListOf<String>()
        val html = """<table><tr><td>Maria Nowak</td><td><a href="/wiadomosci/1/6/77">Wysłane</a></td><td>2026-12-06</td></tr></table>"""
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.url.host + request.url.encodedPath
            if (request.url.encodedPath == "/wiadomosci/6") response(request, 200, html, "text/html")
            else response(request, 404, "not found", "text/plain")
        }
        val result = LibrusMessagesClient(executor, roots).loadSent()
        assertTrue(result is LibrusMessagesInboxResult.Success)
        assertEquals(listOf("6-77"), (result as LibrusMessagesInboxResult.Success).messages.map { it.id })
        assertEquals(listOf("synergia.librus.pl/wiadomosci/6"), hits)
    }

    @Test
    fun inboxAndSentDetailsUseSynergiaHtmlOnly() {
        val hits = mutableListOf<String>()
        val inboxHtml = """<table><tr><td>Nadawca</td><td>Anna</td></tr><tr><td>Temat</td><td>Wiadomość otrzymana</td></tr></table><div class="container-message-content"><p>Pełna treść otrzymanej wiadomości</p></div>"""
        val sentHtml = """<table><tr><td>Adresat</td><td>Maria</td></tr><tr><td>Temat</td><td>Wiadomość wysłana</td></tr></table><div class="container-message-content"><p>Pełna treść wysłanego listu</p></div>"""
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.url.host + request.url.encodedPath
            when (request.url.encodedPath) {
                "/wiadomosci/1/5/89" -> response(request, 200, inboxHtml, "text/html")
                "/wiadomosci/1/6/88" -> response(request, 200, sentHtml, "text/html")
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val client = LibrusMessagesClient(executor, roots)
        val inbox = client.loadMessageDetail("89", LibrusMessageFolder.INBOX)
        val sent = client.loadMessageDetail("w-88", LibrusMessageFolder.SENT)
        assertTrue(inbox is LibrusMessagesDetailResult.Success)
        assertTrue(sent is LibrusMessagesDetailResult.Success)
        assertEquals("Pełna treść otrzymanej wiadomości", (inbox as LibrusMessagesDetailResult.Success).detail.body)
        assertEquals("Pełna treść wysłanego listu", (sent as LibrusMessagesDetailResult.Success).detail.body)
        assertEquals(
            listOf("synergia.librus.pl/wiadomosci/1/5/89", "synergia.librus.pl/wiadomosci/1/6/88"),
            hits
        )
    }

    @Test
    fun inboxRecoversSynergiaSessionOnceForDeniedPrimaryPage() {
        var primaryCalls = 0
        var forcedRefreshCalls = 0
        val html = """<table><tr><td>Jan Kowalski</td><td><a href="/wiadomosci/1/5/61">Po odzyskaniu sesji</a></td><td>2026-12-11</td></tr></table>"""
        val executor = LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath == "/wiadomosci/5") {
                primaryCalls++
                if (primaryCalls == 1) response(request, 200, "<html><body>Brak dostępu do wiadomości</body></html>", "text/html")
                else response(request, 200, html, "text/html")
            } else response(request, 404, "not found", "text/plain")
        }
        val client = LibrusMessagesClient(
            executor, roots,
            reauthenticate = { false },
            refreshSession = { force ->
                if (force) {
                    forcedRefreshCalls++
                    LibrusSessionRefreshResult.Refreshed
                } else LibrusSessionRefreshResult.NotRefreshed
            }
        )
        val result = client.loadInbox()
        assertTrue(result is LibrusMessagesInboxResult.Success)
        assertEquals(listOf("5-61"), (result as LibrusMessagesInboxResult.Success).messages.map { it.id })
        assertEquals(2, primaryCalls)
        assertEquals(1, forcedRefreshCalls)
    }

    @Test
    fun deniedPrimaryAfterOneRecoveryUsesSecondHtmlPageWithoutMoreRetries() {
        var primaryCalls = 0
        var fallbackCalls = 0
        var forcedRefreshCalls = 0
        val html = """<table><tr><td>Jan Kowalski</td><td><a href="/wiadomosci/1/5/62">Zapasowa lista</a></td><td>2026-12-11</td></tr></table>"""
        val executor = LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/wiadomosci/5" -> {
                    primaryCalls++
                    response(request, 200, "<html><body>Brak dostępu do wiadomości</body></html>", "text/html")
                }
                "/wiadomosci" -> {
                    fallbackCalls++
                    response(request, 200, html, "text/html")
                }
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val client = LibrusMessagesClient(
            executor, roots,
            reauthenticate = { false },
            refreshSession = { force ->
                if (force) {
                    forcedRefreshCalls++
                    LibrusSessionRefreshResult.Refreshed
                } else LibrusSessionRefreshResult.NotRefreshed
            }
        )
        val result = client.loadInbox()
        assertTrue(result is LibrusMessagesInboxResult.Success)
        assertEquals(listOf("5-62"), (result as LibrusMessagesInboxResult.Success).messages.map { it.id })
        assertEquals(2, primaryCalls)
        assertEquals(1, fallbackCalls)
        assertEquals(1, forcedRefreshCalls)
    }

    @Test
    fun sendsNewMessageThroughSynergiaComposeFormWithCsrf() {
        val requests = mutableListOf<Request>()
        val compose = """<form><input type="hidden" name="requestkey" value="csrf-new"><input type="hidden" name="poprzednia" value="5"><input type="radio" name="typAdresata" value="nauczyciel" checked><input name="temat"><textarea name="tresc"></textarea></form>"""
        val executor = LibrusAuthenticationExecutor { request ->
            requests += request
            when {
                request.url.encodedPath == "/wiadomosci/2/5" -> response(request, 200, compose, "text/html")
                request.url.encodedPath == "/wiadomosci/5" && request.method == "POST" ->
                    response(request, 200, """<div class="container-background"><p>Wiadomość została wysłana.</p></div>""", "text/html")
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val result = LibrusMessagesClient(executor, roots).sendMessage(
            LibrusMessageSendRequest("12345", "nauczyciel", "Test", "Treść testowa")
        )
        assertEquals(LibrusMessagesSendResult.Sent, result)
        val post = requests.single { it.method == "POST" }
        assertEquals("/wiadomosci/5", post.url.encodedPath)
        assertEquals("csrf-new", post.header("requestkey"))
        val buffer = Buffer()
        post.body!!.writeTo(buffer)
        val form = buffer.readUtf8()
        assertTrue(form.contains("DoKogo%5B%5D=12345"))
        assertTrue(form.contains("typAdresata=nauczyciel"))
        assertTrue(form.contains("temat=Test"))
        assertTrue(form.contains("tresc=Tre%C5%9B%C4%87+testowa"))
    }

    @Test
    fun repliesUsingLibrusGeneratedAddresseeAndOriginalMessageFields() {
        val requests = mutableListOf<Request>()
        val compose = """<table><tr><td>Nadawca</td><td>Jan Kowalski</td></tr></table><form><input type="hidden" name="idOdpowiadajacego" value="54321"><input type="hidden" name="typAdresata" value="rodzic"><input type="hidden" name="klasa_rodzice" value="456"><input type="hidden" name="Wid" value="88"><input type="hidden" name="idWiadomosciOrg" value="88"><input type="hidden" name="requestkey" value="csrf-reply"><input name="temat"><textarea name="tresc"></textarea></form>"""
        val executor = LibrusAuthenticationExecutor { request ->
            requests += request
            when {
                request.url.encodedPath == "/wiadomosci/3/5/88" -> response(request, 200, compose, "text/html")
                request.url.encodedPath == "/wiadomosci/5" && request.method == "POST" ->
                    response(request, 200, """<div class="container-background"><p>Wiadomość została wysłана.</p></div>""", "text/html")
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val result = LibrusMessagesClient(executor, roots).sendMessage(
            LibrusMessageSendRequest("", "", "Re: Plan", "Dziękuję", replyToId = "w-5-88")
        )
        assertEquals(LibrusMessagesSendResult.Sent, result)
        val post = requests.single { it.method == "POST" }
        val buffer = Buffer()
        post.body!!.writeTo(buffer)
        val form = buffer.readUtf8()
        assertTrue(requests.any { it.url.encodedPath == "/wiadomosci/3/5/88" })
        assertTrue(form.contains("DoKogo%5B%5D=54321"))
        assertTrue(form.contains("typAdresata=rodzic"))
        assertTrue(form.contains("klasa_rodzice=456"))
        assertTrue(form.contains("Wid=88"))
        assertTrue(form.contains("idWiadomosciOrg=88"))
    }

    @Test
    fun rejectsInvalidMessageIdsBeforeNetworkAccess() {
        var calls = 0
        val executor = LibrusAuthenticationExecutor { request ->
            calls++
            response(request, 200, "<html>unexpected</html>", "text/html")
        }
        val result = LibrusMessagesClient(executor, roots)
            .loadMessageDetail("not-an-id", LibrusMessageFolder.INBOX)
        assertEquals(LibrusMessagesDetailResult.InvalidResponse, result)
        assertEquals(0, calls)
    }

    @Test
    fun rejectsUntrustedApiRoot() {
        val error = runCatching {
            LibrusMessagesClient(
                LibrusAuthenticationExecutor { throw IOException("unused") },
                listOf("https://example.com/api")
            )
        }.exceptionOrNull()
        assertTrue(error is CatalogValidationException)
    }

    private fun response(request: Request, status: Int, body: String, type: String) =
        LibrusAuthenticationHttpResponse(status, body, type, null, request.url)
}
