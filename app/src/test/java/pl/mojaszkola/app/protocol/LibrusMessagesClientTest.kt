package pl.mojaszkola.app.protocol

import java.io.IOException
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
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
    fun initialBootstrapPreparesSynergiaAndRealInboxJsonProvesAccess() {
        val jar = sessionJar()
        val hits = mutableListOf<String>()
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.method + " " + request.url
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath == "/wiadomosci2" || request.url.encodedPath == "/wiadomosci3" ->
                    response(request, 200, "<html>bootstrap</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/api/inbox/messages" ->
                    response(request, 200, """{"data":[{"id":"11","Subject":"Inbox","Sender":"Sekretariat"}]}""", "application/json")
                else -> response(request, 404, "not found", "text/plain")
            }
        }

        val client = LibrusMessagesClient(jar, executor, roots)
        val result = client.loadInbox()

        assertTrue(result is LibrusMessagesInboxResult.Success)
        assertEquals(
            listOf(
                "GET https://synergia.librus.pl/gateway/api/2.0/Me",
                "GET https://synergia.librus.pl/gateway/api/2.0/Auth/TokenInfo",
                "GET https://synergia.librus.pl/gateway/api/2.0/Auth/UserInfo/student-1",
                "GET https://synergia.librus.pl/wiadomosci2",
                "GET https://synergia.librus.pl/wiadomosci3",
                "GET https://wiadomosci.librus.pl/api/inbox/messages?page=1&limit=10&sort=date:DESC"
            ),
            hits
        )
        assertEquals(roots[0], client.selectedApiRootForDiagnostics())
    }

    @Test
    fun inboxUnauthorizedUsesAutoLoginTokenHandoffAndCopiesSynergiaCookies() {
        val jar = sessionJar()
        val hits = mutableListOf<String>()
        var inboxCalls = 0
        var refreshCalls = 0
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.method + " " + request.url.encodedPath
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath.endsWith("/Auth/AutoLoginToken") ->
                    response(request, 200, """{"Token":"one-time-token"}""", "application/json")
                request.url.encodedPath == "/wiadomosci2" || request.url.encodedPath == "/wiadomosci3" ->
                    response(request, 200, "<html>bootstrap</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath.startsWith("/loguj/") -> {
                    jar.saveFromResponse(
                        "https://wiadomosci.librus.pl/".toHttpUrl(),
                        listOf(cookie("messages-session", "mail-session", "wiadomosci.librus.pl"))
                    )
                    response(request, 200, "<html>handoff</html>", "text/html")
                }
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/nowy/inbox" -> {
                    assertTrue(jar.loadForRequest(request.url).any { it.name == "DZIENNIKSID" })
                    response(request, 200, "<html>inbox</html>", "text/html")
                }
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/api/inbox/messages" -> {
                    inboxCalls++
                    if (inboxCalls == 1) {
                        response(request, 401, "unauthorized", "application/json")
                    } else {
                        val names = jar.cookieNamesForRequest(request.url)
                        assertTrue(names.contains("DZIENNIKSID"))
                        assertTrue(names.contains("SDZIENNIKSID"))
                        assertTrue(names.contains("messages-session"))
                        response(request, 200, """{"data":[{"id":"21","Subject":"Recovered","Sender":"Sekretariat"}]}""", "application/json")
                    }
                }
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val client = LibrusMessagesClient(
            jar, executor, roots,
            reauthenticate = { false },
            refreshSession = { refreshCalls++; LibrusSessionRefreshResult.NotRefreshed }
        )

        val result = client.loadInbox()

        assertTrue(result is LibrusMessagesInboxResult.Success)
        assertEquals(2, inboxCalls)
        assertEquals(2, refreshCalls)
        assertTrue(hits.indexOfFirst { it.endsWith("/Auth/AutoLoginToken") } < hits.indexOf("GET /loguj/one-time-token"))
        assertTrue(hits.indexOf("GET /loguj/one-time-token") < hits.indexOf("GET /nowy/inbox"))
        assertTrue(jar.snapshotCookies().any { it.name == "DZIENNIKSID" && it.domain == "wiadomosci.librus.pl" })
    }

    @Test
    fun inboxUsesHtmlFallbackWithoutCallingGatewayMessagesEndpoint() {
        val jar = sessionJar()
        val hits = mutableListOf<String>()
        var gatewayMessagesCalls = 0
        val html = """<table><tr><td>Jan Kowalski</td><td><a href="/wiadomosci/1/5/42">Fallback HTML</a></td><td>2026-12-11</td></tr></table>"""
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.method + " " + request.url.host + request.url.encodedPath
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath == "/wiadomosci2" || request.url.encodedPath == "/wiadomosci3" ->
                    response(request, 200, "<html>bootstrap</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/api/inbox/messages" ->
                    response(request, 200, """{"data":[]}""", "application/json")
                request.url.encodedPath.endsWith("/Messages") -> {
                    gatewayMessagesCalls++
                    response(request, 401, "unauthorized", "application/json")
                }
                request.url.encodedPath == "/wiadomosci/5" ->
                    response(request, 200, html, "text/html")
                else -> response(request, 404, "not found", "text/plain")
            }
        }

        val result = LibrusMessagesClient(
            jar, executor, roots,
            reauthenticate = { false }
        ).loadInbox()

        assertTrue(result is LibrusMessagesInboxResult.Success)
        assertEquals(listOf("5-42"), (result as LibrusMessagesInboxResult.Success).messages.map { it.id })
        assertEquals(0, gatewayMessagesCalls)
        assertTrue(hits.none { it.endsWith("/Messages") })
        assertTrue(hits.contains("GET synergia.librus.pl/wiadomosci/5"))
    }

    @Test
    fun repeatedInboxUnauthorizedTriggersOnlyOneFullLoginAfterBootstrapRetry() {
        val jar = sessionJar()
        var bootstrapCalls = 0
        var inboxCalls = 0
        var reauthenticationCalls = 0
        val executor = LibrusAuthenticationExecutor { request ->
            when {
                request.url.encodedPath == "/wiadomosci3" -> {
                    bootstrapCalls++
                    jar.saveFromResponse(
                        "https://wiadomosci.librus.pl/".toHttpUrl(),
                        listOf(cookie("messages-session", "mail-session-" + bootstrapCalls, "wiadomosci.librus.pl"))
                    )
                    response(request, 200, "<html>bootstrap</html>", "text/html")
                }
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/api/inbox/messages" -> {
                    inboxCalls++
                    if (inboxCalls < 3) response(request, 401, "unauthorized", "application/json")
                    else response(request, 200, """{"data":[{"id":"31","Subject":"After login","Sender":"Sekretariat"}]}""", "application/json")
                }
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val client = LibrusMessagesClient(
            jar, executor, roots,
            reauthenticate = { reauthenticationCalls++; true }
        )

        val result = client.loadInbox()

        assertTrue(result is LibrusMessagesInboxResult.Success)
        assertEquals(3, bootstrapCalls)
        assertEquals(3, inboxCalls)
        assertEquals(1, reauthenticationCalls)
    }

    @Test
    fun forbiddenAfterOneBootstrapRetryDoesNotTriggerPasswordLogin() {
        val jar = sessionJar()
        var bootstrapCalls = 0
        var inboxCalls = 0
        var reauthenticationCalls = 0
        val executor = LibrusAuthenticationExecutor { request ->
            when {
                request.url.encodedPath == "/wiadomosci3" -> {
                    bootstrapCalls++
                    response(request, 200, "<html>bootstrap</html>", "text/html")
                }
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/api/inbox/messages" -> {
                    inboxCalls++
                    response(request, 403, "forbidden", "application/json")
                }
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val result = LibrusMessagesClient(
            jar, executor, roots,
            reauthenticate = { reauthenticationCalls++; true }
        ).loadInbox()

        assertEquals(LibrusMessagesInboxResult.Unauthorized, result)
        assertEquals(2, bootstrapCalls)
        assertEquals(2, inboxCalls)
        assertEquals(0, reauthenticationCalls)
    }

    @Test
    fun fullSavedCredentialLoginRunsOnlyAfterTheRecoveredInboxRetryFails() {
        val jar = sessionJar()
        var inboxCalls = 0
        var relogins = 0
        val executor = LibrusAuthenticationExecutor { request ->
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/refreshToken") ->
                    response(request, 200, "{}", "text/plain")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath.endsWith("/Auth/AutoLoginToken") ->
                    response(request, 200, """{"Token":"one-time-token"}""", "application/json")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/api/inbox/messages" -> {
                    inboxCalls++
                    if (inboxCalls < 3) response(request, 401, "unauthorized", "application/json")
                    else response(request, 200, """{"data":[]}""", "application/json")
                }
                else -> response(request, 200, "<html>ok</html>", "text/html")
            }
        }
        val client = LibrusMessagesClient(
            jar,
            executor,
            roots,
            reauthenticate = {
                relogins++
                true
            }
        )

        val result = client.loadInbox()

        assertTrue(result is LibrusMessagesInboxResult.Success)
        assertEquals(3, inboxCalls)
        assertEquals(1, relogins)
        assertEquals(roots[0], client.selectedApiRootForDiagnostics())
    }

    @Test
    fun sentFolderTriesAlternateEndpointWhenOutboxIsEmpty() {
        val jar = sessionJar()
        val hits = mutableListOf<String>()
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.url.toString()
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/refreshToken") ->
                    response(request, 200, "{}", "text/plain")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath.endsWith("/wiadomosci2") || request.url.encodedPath.endsWith("/wiadomosci3") ->
                    response(request, 200, "<html>ok</html>", "text/html")
                request.url.encodedPath == "/api/outbox/messages" ->
                    response(request, 200, """{"data":[]}""", "application/json")
                request.url.encodedPath == "/api/sent/messages" ->
                    response(request, 200, """{"data":[{"Id":"77","Subject":"Sent","Sender":"Me"}]}""", "application/json")
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val result = LibrusMessagesClient(jar, executor, roots).loadSent()
        assertTrue(result is LibrusMessagesInboxResult.Success)
        val success = result as LibrusMessagesInboxResult.Success
        assertEquals(listOf("w-77"), success.messages.map { it.id })
        assertEquals(LibrusMessageFolder.SENT, success.messages.single().folder)
        assertTrue(hits.any { it.contains("/api/outbox/messages?") })
        assertTrue(hits.any { it.contains("/api/sent/messages?") })
    }

    @Test
    fun sentUnauthorizedContinuesToAlternateMessagesEndpoint() {
        val jar = sessionJar()
        val hits = mutableListOf<String>()
        var outboxCalls = 0
        var sentCalls = 0
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.url.toString()
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/refreshToken") ->
                    response(request, 200, "{}", "text/plain")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath == "/api/outbox/messages" -> {
                    outboxCalls++
                    response(request, 401, "unauthorized", "application/json")
                }
                request.url.encodedPath == "/api/sent/messages" -> {
                    sentCalls++
                    response(request, 200, """{"data":[{"Id":"77","Subject":"Sent","Sender":"Me"}]}""", "application/json")
                }
                request.url.encodedPath.endsWith("/Auth/AutoLoginToken") ->
                    response(request, 200, """{"Token":"one-time-token"}""", "application/json")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath.startsWith("/loguj/") ->
                    response(request, 200, "<html>handoff</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/nowy/inbox" ->
                    response(request, 200, "<html>inbox</html>", "text/html")
                request.url.encodedPath.endsWith("/wiadomosci2") || request.url.encodedPath.endsWith("/wiadomosci3") ->
                    response(request, 200, "<html>ok</html>", "text/html")
                else -> response(request, 404, "not found", "text/plain")
            }
        }

        val result = LibrusMessagesClient(
            jar,
            executor,
            roots,
            reauthenticate = { true }
        ).loadSent()

        assertTrue(result is LibrusMessagesInboxResult.Success)
        assertEquals(listOf("w-77"), (result as LibrusMessagesInboxResult.Success).messages.map { it.id })
        assertEquals(3, outboxCalls)
        assertEquals(1, sentCalls)
        assertTrue(hits.indexOfLast { it.contains("/api/sent/messages?") } >
            hits.indexOfLast { it.contains("/api/outbox/messages?") })
    }

    @Test
    fun opensInboxDetailFromMessagesJsonApi() {
        val jar = sessionJar()
        val hits = mutableListOf<String>()
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.url.toString()
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/refreshToken") ->
                    response(request, 200, "{}", "text/plain")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath.endsWith("/wiadomosci2") || request.url.encodedPath.endsWith("/wiadomosci3") ->
                    response(request, 200, "<html>ok</html>", "text/html")
                request.url.encodedPath == "/api/inbox/messages/77" ->
                    response(request, 200, """{"data":{"messageId":"77","Subject":"Temat","Sender":{"Name":"Anna"},"Body":"Treść wiadomości","ReadDate":null}}""", "application/json")
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val result = LibrusMessagesClient(jar, executor, roots).loadMessageDetail("w-77", LibrusMessageFolder.INBOX)
        assertTrue(result is LibrusMessagesDetailResult.Success)
        val detail = (result as LibrusMessagesDetailResult.Success).detail
        assertEquals("Temat", detail.summary.subject)
        assertEquals("Anna", detail.summary.sender)
        assertEquals("Treść wiadomości", detail.body)
        assertTrue(hits.any { it.contains("/api/inbox/messages/77") })
    }

    @Test
    fun fallsBackToLegacyHtmlWhenSentDetailJsonContainsOnlyMessageHeader() {
        val jar = sessionJar()
        val hits = mutableListOf<String>()
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.url.encodedPath
            when {
                request.url.encodedPath == "/wiadomosci3" ->
                    response(request, 200, "<html>bootstrap</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" &&
                    request.url.encodedPath == "/api/outbox/messages/88" ->
                    response(
                        request, 200,
                        """{"data":{"messageId":"88","Subject":"Wiadomość wysłana","receiverName":"Maria"}}""",
                        "application/json"
                    )
                request.url.encodedPath == "/wiadomosci/1/6/88" ->
                    response(
                        request, 200,
                        """<table><tr><td>Adresat</td><td>Maria</td></tr><tr><td>Temat</td><td>Wiadomość wysłana</td></tr></table><div class="container-message-content"><p>Pełna treść wysłanego listu</p></div>""",
                        "text/html"
                    )
                else -> response(request, 404, "not found", "text/plain")
            }
        }

        val result = LibrusMessagesClient(jar, executor, roots)
            .loadMessageDetail("w-88", LibrusMessageFolder.SENT)

        assertTrue(result is LibrusMessagesDetailResult.Success)
        val detail = (result as LibrusMessagesDetailResult.Success).detail
        assertEquals("Wiadomość wysłana", detail.summary.subject)
        assertEquals("Pełna treść wysłanego listu", detail.body)
        assertTrue(hits.contains("/wiadomosci/1/6/88"))
    }

    @Test
    fun fallsBackToLegacyHtmlWhenInboxDetailJsonContainsOnlyMessageHeader() {
        val jar = sessionJar()
        val hits = mutableListOf<String>()
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.url.encodedPath
            when {
                request.url.encodedPath == "/wiadomosci3" ->
                    response(request, 200, "<html>bootstrap</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" &&
                    request.url.encodedPath == "/api/inbox/messages/89" ->
                    response(
                        request, 200,
                        """{"data":{"messageId":"89","Subject":"Wiadomość otrzymana","senderName":"Anna"}}""",
                        "application/json"
                    )
                request.url.encodedPath == "/wiadomosci/1/5/89" ->
                    response(
                        request, 200,
                        """<table><tr><td>Nadawca</td><td>Anna</td></tr><tr><td>Temat</td><td>Wiadomość otrzymana</td></tr></table><div class="container-message-content"><p>Pełna treść otrzymanej wiadomości</p></div>""",
                        "text/html"
                    )
                else -> response(request, 404, "not found", "text/plain")
            }
        }

        val result = LibrusMessagesClient(jar, executor, roots)
            .loadMessageDetail("w-89", LibrusMessageFolder.INBOX)

        assertTrue(result is LibrusMessagesDetailResult.Success)
        val detail = (result as LibrusMessagesDetailResult.Success).detail
        assertEquals("Wiadomość otrzymana", detail.summary.subject)
        assertEquals("Pełna treść otrzymanej wiadomości", detail.body)
        assertTrue(hits.contains("/wiadomosci/1/5/89"))
    }

    @Test
    fun fallsBackToLegacyHtmlWhenMessagesDetailApiIsUnavailable() {
        val jar = sessionJar()
        val executor = LibrusAuthenticationExecutor { request ->
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/refreshToken") ->
                    response(request, 200, "{}", "text/plain")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath.endsWith("/wiadomosci2") || request.url.encodedPath.endsWith("/wiadomosci3") ->
                    response(request, 200, "<html>ok</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/api/inbox/messages/88" ->
                    response(request, 404, "not found", "application/json")
                request.url.encodedPath == "/wiadomosci/1/5/88" ->
                    response(request, 200, """<table><tr><td>Nadawca</td><td>Anna</td></tr><tr><td>Temat</td><td>Legacy</td></tr></table><div class="container-message-content">HTML treść</div>""", "text/html")
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val result = LibrusMessagesClient(jar, executor, roots).loadMessageDetail("88", LibrusMessageFolder.INBOX)
        assertTrue(result is LibrusMessagesDetailResult.Success)
        val detail = (result as LibrusMessagesDetailResult.Success).detail
        assertEquals("Legacy", detail.summary.subject)
        assertEquals("HTML treść", detail.body)
    }

    @Test
    fun messageDetailDoesNotCallGatewayMessagesEndpoint() {
        val hits = mutableListOf<String>()
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.url.host + request.url.encodedPath
            when {
                request.url.encodedPath == "/wiadomosci3" ->
                    response(request, 200, "<html>bootstrap</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" &&
                    request.url.encodedPath == "/api/inbox/messages/99" ->
                    response(request, 404, "not found", "application/json")
                request.url.encodedPath == "/wiadomosci/1/5/99" ->
                    response(request, 404, "not found", "text/html")
                else -> response(request, 404, "not found", "text/plain")
            }
        }

        val result = LibrusMessagesClient(sessionJar(), executor, roots)
            .loadMessageDetail("99", LibrusMessageFolder.INBOX)

        assertEquals(LibrusMessagesDetailResult.InvalidResponse, result)
        assertTrue(hits.none { it.endsWith("/Messages/99") })
    }

    @Test
    fun messageDetailReturnsUnavailableWhenLegacyHtmlRequestHasNetworkFailure() {
        val executor = LibrusAuthenticationExecutor { request ->
            when {
                request.url.encodedPath == "/wiadomosci3" ->
                    response(request, 200, "<html>bootstrap</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" &&
                    request.url.encodedPath == "/api/inbox/messages/100" ->
                    response(request, 404, "not found", "application/json")
                request.url.encodedPath == "/wiadomosci/1/5/100" ->
                    throw IOException("network timeout")
                else -> response(request, 404, "not found", "text/plain")
            }
        }

        val result = LibrusMessagesClient(sessionJar(), executor, roots)
            .loadMessageDetail("100", LibrusMessageFolder.INBOX)

        assertEquals(LibrusMessagesDetailResult.Unavailable, result)
    }

    @Test
    fun rejectsUntrustedApiRoot() {
        val error = runCatching {
            LibrusMessagesClient(sessionJar(), LibrusAuthenticationExecutor { throw IOException() }, listOf("https://example.com/api"))
        }.exceptionOrNull()
        assertTrue(error is CatalogValidationException)
    }


    @Test
    fun sendsNewMessageThroughSynergiaComposeFormWithCsrf() {
        val jar = sessionJar()
        val requests = mutableListOf<Request>()
        val compose = """<form><input type="hidden" name="requestkey" value="csrf-new"><input type="hidden" name="poprzednia" value="5"><input type="radio" name="typAdresata" value="nauczyciel" checked><input name="temat"><textarea name="tresc"></textarea></form>"""
        val executor = LibrusAuthenticationExecutor { request ->
            requests += request
            when {
                request.url.encodedPath == "/wiadomosci/2/5" ->
                    response(request, 200, compose, "text/html")
                request.url.encodedPath == "/wiadomosci/5" && request.method == "POST" ->
                    response(request, 200, """<div class="container-background"><p>Wiadomość została wysłana.</p></div>""", "text/html")
                else -> response(request, 404, "not found", "text/plain")
            }
        }

        val result = LibrusMessagesClient(jar, executor, roots).sendMessage(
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
        val jar = sessionJar()
        val requests = mutableListOf<Request>()
        val compose = """<table><tr><td>Nadawca</td><td>Jan Kowalski</td></tr></table><form><input type="hidden" name="idOdpowiadajacego" value="54321"><input type="hidden" name="typAdresata" value="rodzic"><input type="hidden" name="klasa_rodzice" value="456"><input type="hidden" name="Wid" value="88"><input type="hidden" name="idWiadomosciOrg" value="88"><input type="hidden" name="requestkey" value="csrf-reply"><input name="temat"><textarea name="tresc"></textarea></form>"""
        val executor = LibrusAuthenticationExecutor { request ->
            requests += request
            when {
                request.url.encodedPath == "/wiadomosci/3/5/88" ->
                    response(request, 200, compose, "text/html")
                request.url.encodedPath == "/wiadomosci/5" && request.method == "POST" ->
                    response(request, 200, """<div class="container-background"><p>Wiadomość została wysłana.</p></div>""", "text/html")
                else -> response(request, 404, "not found", "text/plain")
            }
        }

        val result = LibrusMessagesClient(jar, executor, roots).sendMessage(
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
    fun synergiaTextRejectsAccessDeniedHtmlInsteadOfReturningEmptyFolder() {
        val jar = sessionJar()
        val executor = LibrusAuthenticationExecutor { request ->
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/refreshToken") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath.endsWith("/wiadomosci2") || request.url.encodedPath.endsWith("/wiadomosci3") ->
                    response(request, 200, "<html>ok</html>", "text/html")
                request.url.encodedPath == "/wiadomosci/6" ->
                    response(request, 200, """<html><body>brak dostępu do wiadomości</body></html>""", "text/html")
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val result = LibrusMessagesClient(jar, executor, roots).loadSent()
        assertEquals(LibrusMessagesInboxResult.Unauthorized, result)
    }

    @Test
    fun isConnectivityClassifiesNetworkErrorsAsUnavailable() {
        val jar = sessionJar()
        val executor = LibrusAuthenticationExecutor { request ->
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/api/inbox/messages") ->
                    throw IOException("Connection timed out")
                else -> response(request, 200, "<html>ok</html>", "text/html")
            }
        }
        val result = LibrusMessagesClient(jar, executor, roots).loadInbox()
        assertEquals(LibrusMessagesInboxResult.Unavailable, result)
    }

    @Test
    fun diagnosticsDoNotContainCookieValuesTokensOrFullUrls() {
        val captured = mutableListOf<String>()
        val diagnostics = object : LibrusMailboxDiagnostics {
            override fun logMailboxResponse(path: String, statusCode: Int, bodyLengthChars: Int, outcome: String) {
                captured.add("mailbox path=$path status=$statusCode bodyLengthChars=$bodyLengthChars outcome=$outcome")
            }
            override fun logEvent(event: String, outcome: String) {
                captured.add("$event outcome=$outcome")
            }
            override fun logCookieHandoff(sourceCookieNames: Set<String>, copiedCookies: List<LibrusCookieMetadata>) {
                captured.add("cookie-handoff sourceCount=${sourceCookieNames.size} copiedCount=${copiedCookies.size}")
            }
            override fun logTransportFailure(host: String, path: String, failureType: String) {
                captured.add("http host=$host path=$path failureType=$failureType")
            }
        }
        val jar = sessionJar()
        val hits = mutableListOf<String>()
        val executor = LibrusAuthenticationExecutor { request ->
            hits += "${request.method} ${request.url}"
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/refreshToken") ->
                    response(request, 200, """{"oauth_token":"secret-token-value"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath.endsWith("/Auth/AutoLoginToken") ->
                    response(request, 200, """{"Token":"auto-login-token-12345"}""", "application/json")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath.startsWith("/loguj/") ->
                    response(request, 200, "<html>handoff</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/nowy/inbox" ->
                    response(request, 200, "<html>inbox</html>", "text/html")
                request.url.encodedPath.endsWith("/wiadomosci2") || request.url.encodedPath.endsWith("/wiadomosci3") ->
                    response(request, 200, "<html>ok</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/api/inbox/messages" -> {
                    if (hits.count { it.contains("/api/inbox/messages?") } == 0) {
                        response(request, 401, "unauthorized", "application/json")
                    } else {
                        response(request, 200, """{"data":[{"id":"1","Subject":"Test","Sender":"Sekretariat"}]}""", "application/json")
                    }
                }
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val client = LibrusMessagesClient(jar, executor, roots, diagnostics = diagnostics)
        val result = client.loadInbox()
        assertTrue(result is LibrusMessagesInboxResult.Success)

        val allLogs = captured.joinToString("\n")
        assertFalse("log must not contain cookie value: $allLogs", allLogs.contains("session-a") || allLogs.contains("session-b"))
        assertFalse("log must not contain oauth token: $allLogs", allLogs.contains("secret-token-value"))
        assertFalse("log must not contain autologin token: $allLogs", allLogs.contains("auto-login-token-12345"))
        assertFalse("log must not contain full loguj URL: $allLogs", allLogs.contains("/loguj/auto-login-token-12345"))
    }

    @Test
    fun inbox404DoesNotBootstrapAgainOrPasswordLogin() {
        val jar = sessionJar()
        var bootstrapCalls = 0
        var inboxCalls = 0
        var reauthenticationCalls = 0
        val executor = LibrusAuthenticationExecutor { request ->
            when {
                request.url.encodedPath == "/wiadomosci3" -> {
                    bootstrapCalls++
                    response(request, 200, "<html>bootstrap</html>", "text/html")
                }
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/api/inbox/messages" -> {
                    inboxCalls++
                    response(request, 404, "not found", "application/json")
                }
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        LibrusMessagesClient(
            jar, executor, roots,
            reauthenticate = { reauthenticationCalls++; true }
        ).loadInbox()

        assertEquals(1, bootstrapCalls)
        assertEquals(1, inboxCalls)
        assertEquals(0, reauthenticationCalls)
    }

    @Test
    fun rateLimitAndServerErrorsDoNotTriggerBootstrapOrPasswordLogin() {
        for (status in listOf(429, 503)) {
            val jar = sessionJar()
            var bootstrapCalls = 0
            var inboxCalls = 0
            var reauthenticationCalls = 0
            val executor = LibrusAuthenticationExecutor { request ->
                when {
                    request.url.encodedPath == "/wiadomosci3" -> {
                        bootstrapCalls++
                        response(request, 200, "<html>bootstrap</html>", "text/html")
                    }
                    request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/api/inbox/messages" -> {
                        inboxCalls++
                        response(request, status, "temporary", "application/json")
                    }
                    else -> response(request, 404, "not found", "text/plain")
                }
            }
            LibrusMessagesClient(
                jar, executor, roots,
                reauthenticate = { reauthenticationCalls++; true }
            ).loadInbox()

            assertEquals(1, bootstrapCalls)
            assertEquals(1, inboxCalls)
            assertEquals(0, reauthenticationCalls)
        }
    }

    @Test
    fun brakDostepuIsClassifiedAsModuleUnavailableNotExpiredSession() {
        val jar = sessionJar()
        var bootstrapCalls = 0
        var inboxCalls = 0
        var reauthenticationCalls = 0
        val executor = LibrusAuthenticationExecutor { request ->
            when {
                request.url.encodedPath == "/wiadomosci3" -> {
                    bootstrapCalls++
                    response(request, 200, "<html><body>Brak dostępu</body></html>", "text/html")
                }
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 401, "unauthorized", "application/json")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/api/inbox/messages" -> {
                    inboxCalls++
                    response(request, 401, "unauthorized", "application/json")
                }
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        LibrusMessagesClient(
            jar, executor, roots,
            reauthenticate = { reauthenticationCalls++; true }
        ).loadInbox()

        assertEquals(1, bootstrapCalls)
        assertEquals(0, inboxCalls)
        assertEquals(0, reauthenticationCalls)
    }

    @Test
    fun oauthRefreshOfAnExistingMailboxSessionForcesMessagesBootstrapAgain() {
        val jar = sessionJar()
        val hits = mutableListOf<String>()
        val refreshForceFlags = mutableListOf<Boolean>()
        var inboxCalls = 0
        var bootstrap2Calls = 0
        var bootstrap3Calls = 0
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.method + " " + request.url.encodedPath
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath == "/wiadomosci2" -> {
                    bootstrap2Calls++
                    response(request, 200, "<html>bootstrap</html>", "text/html")
                }
                request.url.encodedPath == "/wiadomosci3" -> {
                    bootstrap3Calls++
                    response(request, 200, "<html>bootstrap</html>", "text/html")
                }
                request.url.host == "wiadomosci.librus.pl" &&
                    request.url.encodedPath == "/api/inbox/messages" -> {
                    inboxCalls++
                    response(
                        request, 200,
                        """{"data":[{"id":"${inboxCalls}","Subject":"Inbox ${inboxCalls}","Sender":"Sekretariat"}]}""",
                        "application/json"
                    )
                }
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val client = LibrusMessagesClient(
            jar,
            executor,
            roots,
            refreshSession = { force ->
                refreshForceFlags += force
                if (refreshForceFlags.size == 2) LibrusSessionRefreshResult.Refreshed
                else LibrusSessionRefreshResult.NotRefreshed
            }
        )

        val first = client.loadInbox()
        val second = client.loadInbox()

        assertTrue(first is LibrusMessagesInboxResult.Success)
        assertTrue(second is LibrusMessagesInboxResult.Success)
        assertEquals(2, inboxCalls)
        assertEquals(2, bootstrap2Calls)
        assertEquals(2, bootstrap3Calls)
        assertEquals(listOf(false, false), refreshForceFlags)
        val secondInbox = hits.indexOfLast { it == "GET /api/inbox/messages" }
        val secondBootstrap = hits.indexOfLast { it == "GET /wiadomosci3" }
        assertTrue("A refreshed OAuth session must be followed by a fresh mailbox bootstrap", secondBootstrap in 0 until secondInbox)
    }

    @Test
    fun sentMessageDetailUnauthorizedUsesTheSameAutoLoginHandoffAndRetriesDetailApi() {
        val jar = sessionJar()
        val hits = mutableListOf<String>()
        var detailCalls = 0
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.method + " " + request.url.host + request.url.encodedPath
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath.endsWith("/Auth/AutoLoginToken") ->
                    response(request, 200, """{"Token":"detail-handoff-token"}""", "application/json")
                request.url.host == "wiadomosci.librus.pl" &&
                    request.url.encodedPath.startsWith("/loguj/") -> {
                    jar.saveFromResponse(
                        "https://wiadomosci.librus.pl/".toHttpUrl(),
                        listOf(cookie("messages-session", "detail-session", "wiadomosci.librus.pl"))
                    )
                    response(request, 200, "<html>handoff</html>", "text/html")
                }
                request.url.host == "wiadomosci.librus.pl" &&
                    request.url.encodedPath == "/nowy/inbox" ->
                    response(request, 200, "<html>inbox</html>", "text/html")
                request.url.encodedPath == "/wiadomosci2" || request.url.encodedPath == "/wiadomosci3" ->
                    response(request, 200, "<html>bootstrap</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" &&
                    request.url.encodedPath == "/api/outbox/messages/88" -> {
                    detailCalls++
                    if (detailCalls == 1) {
                        response(request, 401, "unauthorized", "application/json")
                    } else {
                        assertTrue(jar.cookieNamesForRequest(request.url).contains("DZIENNIKSID"))
                        assertTrue(jar.cookieNamesForRequest(request.url).contains("SDZIENNIKSID"))
                        assertTrue(jar.cookieNamesForRequest(request.url).contains("messages-session"))
                        response(
                            request, 200,
                            """{"data":{"messageId":"88","Subject":"Sent subject","Sender":{"Name":"Me"},"Body":"Sent message body"}}""",
                            "application/json"
                        )
                    }
                }
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val client = LibrusMessagesClient(
            jar,
            executor,
            roots,
            reauthenticate = { false },
            refreshSession = { LibrusSessionRefreshResult.NotRefreshed }
        )

        val result = client.loadMessageDetail("w-88", LibrusMessageFolder.SENT)

        assertTrue(result is LibrusMessagesDetailResult.Success)
        val detail = (result as LibrusMessagesDetailResult.Success).detail
        assertEquals("Sent subject", detail.summary.subject)
        assertEquals("Sent message body", detail.body)
        assertEquals(2, detailCalls)
        val tokenIndex = hits.indexOfFirst { it.endsWith("/Auth/AutoLoginToken") }
        val handoffIndex = hits.indexOf("GET wiadomosci.librus.pl/loguj/detail-handoff-token")
        val inboxIndex = hits.indexOf("GET wiadomosci.librus.pl/nowy/inbox")
        val retriedDetailIndex = hits.indexOfLast { it == "GET wiadomosci.librus.pl/api/outbox/messages/88" }
        assertTrue(tokenIndex >= 0 && tokenIndex < handoffIndex)
        assertTrue(handoffIndex < inboxIndex)
        assertTrue(inboxIndex < retriedDetailIndex)
    }


    @Test
    fun inboxUsesPrimaryHtmlPageWithoutRequestingDuplicateFallback() {
        val jar = sessionJar()
        val hits = mutableListOf<String>()
        val html = """<table><tr><td>Jan Kowalski</td><td><a href="/wiadomosci/1/5/42">Wizyta studyjna</a></td><td>2026-12-05 10:30</td></tr></table>"""
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.method + " " + request.url.encodedPath
            when {
                request.url.encodedPath.endsWith("/Me") -> response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") -> response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") -> response(request, 200, "{}", "application/json")
                request.url.encodedPath == "/wiadomosci2" || request.url.encodedPath == "/wiadomosci3" -> response(request, 200, "<html>bootstrap</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" -> response(request, 401, "unauthorized", "text/plain")
                request.url.encodedPath == "/wiadomosci/5" -> response(request, 200, html, "text/html")
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val result = LibrusMessagesClient(jar, executor, roots).loadInbox()
        assertTrue(result is LibrusMessagesInboxResult.Success)
        assertEquals(listOf("5-42"), (result as LibrusMessagesInboxResult.Success).messages.map { it.id })
        assertEquals(1, hits.count { it == "GET /wiadomosci/5" })
        assertEquals(0, hits.count { it == "GET /wiadomosci" })
    }

    @Test
    fun inboxNoModuleSkipsGatewayAndUsesHtmlWithoutPasswordLogin() {
        val jar = sessionJar()
        val hits = mutableListOf<String>()
        var passwordLogins = 0
        val html = """<table><tr><td>Jan Kowalski</td><td><a href="/wiadomosci/1/5/51">Wiadomość z HTML</a></td><td>2026-12-11</td></tr></table>"""
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.method + " " + request.url.host + request.url.encodedPath
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath == "/wiadomosci2" ->
                    response(request, 200, "<html>portal redirect target</html>", "text/html")
                request.url.encodedPath == "/wiadomosci3" ->
                    response(request, 200, "<html><body>Brak dostępu do modułu</body></html>", "text/html")
                request.url.encodedPath == "/wiadomosci/5" ->
                    response(request, 200, html, "text/html")
                else -> response(request, 404, "not found", "text/plain")
            }
        }

        val result = LibrusMessagesClient(
            jar,
            executor,
            roots,
            reauthenticate = { passwordLogins++; true }
        ).loadInbox()

        assertTrue(result is LibrusMessagesInboxResult.Success)
        assertEquals(listOf("5-51"), (result as LibrusMessagesInboxResult.Success).messages.map { it.id })
        assertEquals(0, passwordLogins)
        assertTrue(hits.none { it.endsWith("/Messages") })
        assertEquals(1, hits.count { it == "GET synergia.librus.pl/wiadomosci/5" })
    }

    @Test
    fun inboxRecoversSynergiaSessionOnceWhenPrimaryHtmlPageIsAccessDenied() {
        val jar = sessionJar()
        var primaryCalls = 0
        var forcedRefreshCalls = 0
        var passwordLogins = 0
        val html = """<table><tr><td>Jan Kowalski</td><td><a href="/wiadomosci/1/5/61">Po odzyskaniu sesji</a></td><td>2026-12-11</td></tr></table>"""
        val executor = LibrusAuthenticationExecutor { request ->
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath == "/wiadomosci2" ->
                    response(request, 200, "<html>portal</html>", "text/html")
                request.url.encodedPath == "/wiadomosci3" ->
                    response(request, 200, "<html><body>Brak dostępu do modułu</body></html>", "text/html")
                request.url.encodedPath == "/wiadomosci/5" -> {
                    primaryCalls++
                    if (primaryCalls == 1) {
                        response(request, 200, "<html><body>Brak dostępu do wiadomości</body></html>", "text/html")
                    } else {
                        response(request, 200, html, "text/html")
                    }
                }
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val client = LibrusMessagesClient(
            jar,
            executor,
            roots,
            reauthenticate = { passwordLogins++; false },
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
        assertEquals(0, passwordLogins)
    }

    @Test
    fun inboxAccessDeniedAfterOneRecoveryUsesSecondHtmlPageWithoutFurtherRetries() {
        val jar = sessionJar()
        var primaryCalls = 0
        var fallbackCalls = 0
        var forcedRefreshCalls = 0
        val html = """<table><tr><td>Jan Kowalski</td><td><a href="/wiadomosci/1/5/62">Zapasowa lista</a></td><td>2026-12-11</td></tr></table>"""
        val executor = LibrusAuthenticationExecutor { request ->
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath == "/wiadomosci2" ->
                    response(request, 200, "<html>portal</html>", "text/html")
                request.url.encodedPath == "/wiadomosci3" ->
                    response(request, 200, "<html><body>Brak dostępu do modułu</body></html>", "text/html")
                request.url.encodedPath == "/wiadomosci/5" -> {
                    primaryCalls++
                    response(request, 200, "<html><body>Brak dostępu do wiadomości</body></html>", "text/html")
                }
                request.url.encodedPath == "/wiadomosci" -> {
                    fallbackCalls++
                    response(request, 200, html, "text/html")
                }
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val client = LibrusMessagesClient(
            jar,
            executor,
            roots,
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
    fun inboxUsesSecondHtmlPageWhenPrimaryPageHasNoMessages() {
        val jar = sessionJar()
        val hits = mutableListOf<String>()
        val html = """<table><tr><td>Jan Kowalski</td><td><a href="/wiadomosci/1/5/43">Plan wycieczki</a></td><td>2026-12-06</td></tr></table>"""
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.method + " " + request.url.encodedPath
            when {
                request.url.encodedPath.endsWith("/Me") -> response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") -> response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") -> response(request, 200, "{}", "application/json")
                request.url.encodedPath == "/wiadomosci2" || request.url.encodedPath == "/wiadomosci3" -> response(request, 200, "<html>bootstrap</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" -> response(request, 401, "unauthorized", "text/plain")
                request.url.encodedPath == "/wiadomosci/5" -> response(request, 200, "<html><body>empty</body></html>", "text/html")
                request.url.encodedPath == "/wiadomosci" -> response(request, 200, html, "text/html")
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val result = LibrusMessagesClient(jar, executor, roots).loadInbox()
        assertTrue(result is LibrusMessagesInboxResult.Success)
        assertEquals(listOf("5-43"), (result as LibrusMessagesInboxResult.Success).messages.map { it.id })
        assertEquals(1, hits.count { it == "GET /wiadomosci/5" })
        assertEquals(1, hits.count { it == "GET /wiadomosci" })
    }

    @Test
    fun inboxHtmlOverlapSummaryCountsDuplicatesWithoutExposingMessageIds() {
        val first = listOf(
            summary("1", "First"),
            summary("2", "Second"),
            summary("2", "Duplicate in first source")
        )
        val second = listOf(
            summary("2", "Second"),
            summary("3", "Third")
        )

        assertEquals(
            LibrusInboxHtmlOverlapSummary(
                firstCount = 2,
                secondCount = 2,
                overlapCount = 1,
                uniqueCount = 3,
                onlyFirstCount = 1,
                onlySecondCount = 1,
                identicalIds = false
            ),
            summarizeInboxHtmlOverlap(first, second)
        )
    }


    @Test
    fun inboxHtmlOverlapSummaryIdentifiesIdenticalIdSets() {
        val first = listOf(summary("10", "First"), summary("20", "Second"))
        val second = listOf(summary("20", "Second"), summary("10", "First"))

        assertEquals(
            LibrusInboxHtmlOverlapSummary(
                firstCount = 2,
                secondCount = 2,
                overlapCount = 2,
                uniqueCount = 2,
                onlyFirstCount = 0,
                onlySecondCount = 0,
                identicalIds = true
            ),
            summarizeInboxHtmlOverlap(first, second)
        )
    }

    private fun summary(id: String, subject: String) = LibrusMessageSummary(
        id = id,
        subject = subject,
        sender = "Sekretariat",
        senderId = null,
        sentAt = "",
        isRead = true,
        hasAttachments = false,
        folder = LibrusMessageFolder.INBOX
    )

    private fun response(request: Request, status: Int, body: String, type: String) =
        LibrusAuthenticationHttpResponse(status, body, type, null, request.url)

    private fun sessionJar() = LibrusCookieJar().apply {
        restoreCookies(
            listOf(
                cookie("DZIENNIKSID", "session-a", "synergia.librus.pl"),
                cookie("SDZIENNIKSID", "session-b", "synergia.librus.pl")
            )
        )
    }

    private fun cookie(name: String, value: String, host: String) = Cookie.Builder()
        .name(name)
        .value(value)
        .hostOnlyDomain(host)
        .path("/")
        .secure()
        .httpOnly()
        .build()
}
