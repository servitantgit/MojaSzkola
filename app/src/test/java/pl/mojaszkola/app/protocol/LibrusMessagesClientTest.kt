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
    fun initialBootstrapUsesFirstWorkingRootAndInboxIsTheSessionCheck() {
        val jar = sessionJar()
        val hits = mutableListOf<String>()
        val executor = LibrusAuthenticationExecutor { request ->
            hits += "${request.method} ${request.url}"
            when {
                request.url.encodedPath == "/gateway/api/2.0/Me" ->
                    response(request, 401, "unauthorized", "application/json")
                request.url.encodedPath == "/2.0/Me" ->
                    response(request, 200, """{"Me":{"Account":{}}}""", "application/json")
                request.url.encodedPath.endsWith("/refreshToken") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath.endsWith("/wiadomosci2") || request.url.encodedPath.endsWith("/wiadomosci3") ->
                    response(request, 200, "<html>ok</html>", "text/html")
                request.url.encodedPath == "/api/inbox/messages" ->
                    response(request, 200, """{"data":[{"id":"11","Subject":"Inbox","Sender":"Sekretariat"}]}""", "application/json")
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val client = LibrusMessagesClient(jar, executor, roots)

        val result = client.loadInbox()

        assertTrue("result=$result; hits=$hits", result is LibrusMessagesInboxResult.Success)
        assertEquals(roots[1], client.selectedApiRootForDiagnostics())
        assertEquals(
            listOf(
                "GET https://synergia.librus.pl/gateway/api/2.0/Me",
                "GET https://api.librus.pl/2.0/Me",
                "GET https://synergia.librus.pl/refreshToken",
                "GET https://api.librus.pl/2.0/Auth/TokenInfo",
                "GET https://api.librus.pl/2.0/Auth/UserInfo/student-1",
                "GET https://synergia.librus.pl/wiadomosci2",
                "GET https://synergia.librus.pl/wiadomosci3",
                "GET https://wiadomosci.librus.pl/api/inbox/messages?page=1&limit=80&sort=date:DESC"
            ),
            hits
        )
    }

    @Test
    fun autoLoginTokenRetryKeepsApiRootSelectedBeforeRecovery() {
        val jar = sessionJar()
        var loggedInAgain = false
        var reauthenticationCalls = 0
        var apiV2AutoLoginCalls = 0
        var gatewayAutoLoginCalls = 0
        var inboxCalls = 0
        val executor = LibrusAuthenticationExecutor { request ->
            when {
                request.url.encodedPath == "/gateway/api/2.0/Me" ->
                    if (loggedInAgain) response(request, 200, """{"Me":{}}""", "application/json")
                    else response(request, 401, "unauthorized", "application/json")
                request.url.encodedPath == "/2.0/Me" ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/refreshToken") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath == "/2.0/Auth/TokenInfo" ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath == "/2.0/Auth/UserInfo/student-1" ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath == "/gateway/api/2.0/Auth/AutoLoginToken" -> {
                    gatewayAutoLoginCalls++
                    response(request, 401, "unauthorized", "application/json")
                }
                request.url.encodedPath == "/2.0/Auth/AutoLoginToken" -> {
                    apiV2AutoLoginCalls++
                    if (apiV2AutoLoginCalls == 1) response(request, 401, "unauthorized", "application/json")
                    else response(request, 200, """{"Token":"one-time-token"}""", "application/json")
                }
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath.startsWith("/loguj/") ->
                    response(request, 200, "<html>handoff</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/nowy/inbox" ->
                    response(request, 200, "<html>inbox</html>", "text/html")
                request.url.encodedPath.endsWith("/wiadomosci2") || request.url.encodedPath.endsWith("/wiadomosci3") ->
                    response(request, 200, "<html>ok</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/api/inbox/messages" -> {
                    inboxCalls++
                    if (inboxCalls == 1) response(request, 401, "unauthorized", "application/json")
                    else response(request, 200, """{"data":[{"id":"21","Subject":"Recovered","Sender":"Sekretariat"}]}""", "application/json")
                }
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val client = LibrusMessagesClient(
            jar,
            executor,
            roots,
            reauthenticate = {
                reauthenticationCalls++
                loggedInAgain = true
                true
            }
        )

        val result = client.loadInbox()

        assertTrue("result=$result", result is LibrusMessagesInboxResult.Success)
        assertEquals(roots[1], client.selectedApiRootForDiagnostics())
        assertEquals(1, reauthenticationCalls)
        assertEquals(2, apiV2AutoLoginCalls)
        assertEquals(0, gatewayAutoLoginCalls)
        assertEquals(2, inboxCalls)
    }

    @Test
    fun inboxUnauthorizedContinuesToSynergiaApiFallback() {
        val jar = sessionJar()
        val hits = mutableListOf<String>()
        var inboxCalls = 0
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.url.toString()
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/refreshToken") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath.endsWith("/Auth/AutoLoginToken") ->
                    response(request, 200, """{"Token":"one-time-token"}""", "application/json")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath.startsWith("/loguj/") ->
                    response(request, 200, "<html>handoff</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/nowy/inbox" ->
                    response(request, 200, "<html>inbox</html>", "text/html")
                request.url.encodedPath.endsWith("/wiadomosci2") || request.url.encodedPath.endsWith("/wiadomosci3") ->
                    response(request, 200, "<html>ok</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/api/inbox/messages" -> {
                    inboxCalls++
                    response(request, 401, "unauthorized", "application/json")
                }
                request.url.encodedPath.endsWith("/Messages") ->
                    response(request, 200, """{"data":[{"id":"42","Subject":"Fallback","Sender":"Sekretariat"}]}""", "application/json")
                else -> response(request, 404, "not found", "text/plain")
            }
        }

        val result = LibrusMessagesClient(jar, executor, roots).loadInbox()

        assertTrue(result is LibrusMessagesInboxResult.Success)
        assertEquals(listOf("42"), (result as LibrusMessagesInboxResult.Success).messages.map { it.id })
        assertEquals(2, inboxCalls)
        assertTrue(hits.indexOfFirst { it.endsWith("/Messages?alternativeBody=true&changeNewLine=1&getAllTypes=1&page=1&limit=80") } >
            hits.indexOfLast { it.contains("/api/inbox/messages?") })
    }

    @Test
    fun inboxUnauthorizedRunsTokenHandoffCopiesSynergiaCookiesAndRetries() {
        val jar = sessionJar()
        val hits = mutableListOf<String>()
        var inboxCalls = 0
        val executor = LibrusAuthenticationExecutor { request ->
            hits += request.url.toString()
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/refreshToken") ->
                    response(request, 200, """{"oauth_token":"fresh-token"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath.endsWith("/Auth/AutoLoginToken") ->
                    response(request, 200, """{"Token":"one-time-token"}""", "application/json")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/loguj/one-time-token" -> {
                    jar.saveFromResponse(request.url, listOf(cookie("messages-session", "messages-value", "wiadomosci.librus.pl")))
                    response(request, 200, "handoff", "text/html")
                }
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/nowy/inbox" ->
                    response(request, 200, "<html>inbox</html>", "text/html")
                request.url.encodedPath.endsWith("/wiadomosci2") || request.url.encodedPath.endsWith("/wiadomosci3") ->
                    response(request, 200, "<html>ok</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/api/inbox/messages" -> {
                    inboxCalls++
                    val sentCookies = jar.loadForRequest(request.url).map { it.name }.toSet()
                    if (inboxCalls == 1) response(request, 401, "unauthorized", "application/json")
                    else {
                        assertTrue(sentCookies.containsAll(setOf("DZIENNIKSID", "SDZIENNIKSID", "messages-session")))
                        response(request, 200, """{"data":[{"id":"1"}]}""", "application/json")
                    }
                }
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val client = LibrusMessagesClient(jar, executor, roots)

        val result = client.loadInbox()

        assertTrue(result is LibrusMessagesInboxResult.Success)
        assertEquals(2, inboxCalls)
        assertEquals(roots[0], client.selectedApiRootForDiagnostics())
        val autoLogin = hits.indexOfFirst { it.endsWith("/Auth/AutoLoginToken") }
        val handoff = hits.indexOfFirst { it.endsWith("/loguj/one-time-token") }
        val nowyInbox = hits.indexOfFirst { it.endsWith("/nowy/inbox") }
        val retry = hits.indexOfLast { it.contains("/api/inbox/messages?") }
        assertTrue(autoLogin >= 0 && handoff > autoLogin && nowyInbox > handoff && retry > nowyInbox)
    }

    @Test
    fun failedAutoLoginTokenDoesNotSkipInboxRetryOrRecoveryPreparation() {
        val jar = sessionJar()
        var inboxCalls = 0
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
                request.url.encodedPath.endsWith("/Auth/AutoLoginToken") ->
                    response(request, 401, "unauthorized", "application/json")
                request.url.encodedPath.endsWith("/wiadomosci2") || request.url.encodedPath.endsWith("/wiadomosci3") ->
                    response(request, 200, "<html>ok</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/nowy/inbox" ->
                    response(request, 200, "<html>inbox</html>", "text/html")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath == "/api/inbox/messages" -> {
                    inboxCalls++
                    if (inboxCalls == 1) response(request, 401, "unauthorized", "application/json")
                    else response(request, 200, """{"data":[{"id":"12","Subject":"Recovered inbox","Sender":"Sekretariat"}]}""", "application/json")
                }
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        val result = LibrusMessagesClient(jar, executor, roots).loadInbox()
        assertTrue(result is LibrusMessagesInboxResult.Success)
        assertEquals(2, inboxCalls)
        assertTrue(hits.any { it.endsWith("/nowy/inbox") })
        assertTrue(hits.last().contains("/api/inbox/messages?"))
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
    fun bootstrapWiadomosciTokenSkipsJsonNullToken() {
        val hits = mutableListOf<String>()
        // A JSON null token must not produce a /loguj/ request.
        val executor2 = LibrusAuthenticationExecutor { request ->
            hits += "${request.method} ${request.url}"
            when {
                request.url.encodedPath.endsWith("/Me") ->
                    response(request, 200, """{"Me":{}}""", "application/json")
                request.url.encodedPath.endsWith("/refreshToken") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    response(request, 200, """{"UserIdentifier":"student-1"}""", "application/json")
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-1") ->
                    response(request, 200, "{}", "application/json")
                request.url.encodedPath.endsWith("/Auth/AutoLoginToken") ->
                    response(request, 200, """{"Token":null}""", "application/json")
                request.url.host == "wiadomosci.librus.pl" && request.url.encodedPath.startsWith("/loguj/") ->
                    throw AssertionError("/loguj/ must not be called with null token: ${request.url}")
                else -> response(request, 404, "not found", "text/plain")
            }
        }
        LibrusMessagesClient(sessionJar(), executor2, roots).loadInbox()
        assertFalse(hits.any { it.contains("/loguj/") })
    }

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
