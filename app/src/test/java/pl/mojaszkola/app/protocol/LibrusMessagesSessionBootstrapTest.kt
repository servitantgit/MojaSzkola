package pl.mojaszkola.app.protocol

import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrusMessagesSessionBootstrapTest {
    private val messagesUrl = "https://wiadomosci.librus.pl/api/".toHttpUrl()
    private val catalog = ProtocolCatalogValidator().validate(
        """
        {
          "catalogFormatVersion":"1.0",
          "protocolId":"librus-synergia",
          "protocolVersion":"1.0.0",
          "minimumEngineVersion":"1.0.0",
          "baseUrls":{
            "gateway":"https://synergia.librus.pl/gateway/api/2.0",
            "api-v2":"https://api.librus.pl/2.0",
            "api-v3":"https://api.librus.pl/3.0",
            "messages":"https://wiadomosci.librus.pl/api",
            "messages-app":"https://wiadomosci.librus.pl"
          },
          "security":{"httpsOnly":true},
          "endpoints":[
            {"id":"messages-refresh-token","method":"GET","url":"https://synergia.librus.pl/refreshToken"},
            {"id":"token-info","method":"GET","url":"https://synergia.librus.pl/gateway/api/2.0/Auth/TokenInfo/"},
            {"id":"messages-user-info","method":"GET","baseUrlId":"gateway","path":"/Auth/UserInfo/{id}"},
            {"id":"messages-token-info-api-v2","method":"GET","baseUrlId":"api-v2","path":"/Auth/TokenInfo/"},
            {"id":"messages-user-info-api-v2","method":"GET","baseUrlId":"api-v2","path":"/Auth/UserInfo/{id}"},
            {"id":"messages-token-info-api-v3","method":"GET","baseUrlId":"api-v3","path":"/Auth/TokenInfo/"},
            {"id":"messages-user-info-api-v3","method":"GET","baseUrlId":"api-v3","path":"/Auth/UserInfo/{id}"},
            {"id":"messages-bootstrap-wiadomosci2","method":"GET","url":"https://synergia.librus.pl/wiadomosci2"},
            {"id":"messages-bootstrap-wiadomosci3","method":"GET","url":"https://synergia.librus.pl/wiadomosci3"},
            {"id":"messages-session-me","method":"GET","baseUrlId":"messages","path":"/me"},
            {"id":"messages-auto-login-token","method":"GET","baseUrlId":"gateway","path":"/Auth/AutoLoginToken"},
            {"id":"messages-auto-login-token-api-v2","method":"GET","baseUrlId":"api-v2","path":"/Auth/AutoLoginToken"},
            {"id":"messages-api-root-gateway-me","method":"GET","baseUrlId":"gateway","path":"/Me"},
            {"id":"messages-api-root-v2-me","method":"GET","baseUrlId":"api-v2","path":"/Me"},
            {"id":"messages-api-root-v3-me","method":"GET","baseUrlId":"api-v3","path":"/Me"},
            {"id":"messages-auto-login-token-api-v3","method":"GET","baseUrlId":"api-v3","path":"/Auth/AutoLoginToken"},
            {"id":"messages-login-token","method":"GET","baseUrlId":"messages-app","path":"/loguj/{token}"},
            {"id":"messages-inbox-page","method":"GET","baseUrlId":"messages-app","path":"/nowy/inbox"}
          ],
          "compatibility":{"engineApiLevel":1,"catalogExecutable":false,"arbitraryRemoteCode":false}
        }
        """.trimIndent()
    )
    private val endpoints = ProtocolEndpointCatalog.from(catalog)
    private val requestFactory = ProtocolRequestFactory(endpoints, ProtocolUrlResolver(catalog, endpoints))

    private fun addMessagesCookie(jar: LibrusCookieJar) {
        jar.saveFromResponse(
            messagesUrl,
            listOf(Cookie.Builder().name("WiadomosciSession").value("synthetic")
                .domain("wiadomosci.librus.pl").path("/").secure().build())
        )
    }

    private fun successfulExecutor(
        jar: LibrusCookieJar,
        onRequest: (String) -> Unit = {},
        onHeaders: (okhttp3.Request) -> Unit = {}
    ): LibrusAuthenticationExecutor =
        LibrusAuthenticationExecutor { request ->
            val path = request.url.encodedPath
            onRequest(path)
            onHeaders(request)
            when (path) {
                "/refreshToken" -> {
                    jar.saveFromResponse(request.url, listOf(
                        Cookie.Builder().name("cookiesession1").value("synthetic-session")
                            .hostOnlyDomain("synergia.librus.pl").path("/").secure().httpOnly().build()
                    ))
                    LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
                }
                "/gateway/api/2.0/Me" -> LibrusAuthenticationHttpResponse(
                    200, """{"Me":{"User":{"Id":1}}}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/TokenInfo/" -> LibrusAuthenticationHttpResponse(
                    200, """{"UserIdentifier":"LID-AUTH-USER-TEST-123"}""",
                    "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/UserInfo/LID-AUTH-USER-TEST-123" -> LibrusAuthenticationHttpResponse(
                    200, """{"data":{}}""", "application/json", null, request.url
                )
                "/wiadomosci2", "/wiadomosci3" -> {
                    if (path == "/wiadomosci3") addMessagesCookie(jar)
                    LibrusAuthenticationHttpResponse(200, "<html>handoff</html>", "text/html", null, request.url)
                }
                "/api/me" -> LibrusAuthenticationHttpResponse(
                    200, """{"data":{"authenticated":true}}""", "application/json", null, request.url
                )
                else -> error("Unexpected endpoint: ${request.url}")
            }
        }

    @Test
    fun activatesUserVisitsBothHandoffPagesWithoutCallingMessagesMe() {
        val jar = LibrusCookieJar()
        val visited = mutableListOf<String>()
        val bootstrap = LibrusMessagesSessionBootstrap(successfulExecutor(jar, visited::add), jar, requestFactory)

        val result = bootstrap.establishWithDiagnostics()

        assertTrue(result.ready)
        assertEquals(
            listOf(
                "/gateway/api/2.0/Me",
                "/refreshToken",
                "/gateway/api/2.0/Auth/TokenInfo/",
                "/gateway/api/2.0/Auth/UserInfo/LID-AUTH-USER-TEST-123",
                "/wiadomosci2",
                "/wiadomosci3"
            ),
            visited
        )
        assertTrue(result.diagnostic.contains("messages_handoff=attempted"))
        assertTrue(result.diagnostic.contains("messages_refresh_token=status=200"))
        assertTrue(result.diagnostic.contains("messages_cookie_present=true"))
        assertFalse(visited.any { it == "/api/me" })
        assertFalse(result.diagnostic.contains("LID-AUTH-USER-TEST-123"))
    }

    @Test
    fun normalBootstrapDoesNotCopySynergiaCookiesBeforeAutoLoginTokenHandoff() {
        val jar = LibrusCookieJar()
        val executor = LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/refreshToken" -> {
                    jar.saveFromResponse(request.url, listOf(
                        Cookie.Builder().name("cookiesession1").value("synergia-session")
                            .hostOnlyDomain("synergia.librus.pl").path("/").secure().build()
                    ))
                    LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
                }
                "/gateway/api/2.0/Me" -> LibrusAuthenticationHttpResponse(
                    200, """{"Me":{"User":{"Id":1}}}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/TokenInfo/" -> LibrusAuthenticationHttpResponse(
                    200, """{"UserIdentifier":"TEST-USER"}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/UserInfo/TEST-USER" -> LibrusAuthenticationHttpResponse(
                    200, "{}", "application/json", null, request.url
                )
                "/wiadomosci2", "/wiadomosci3" -> LibrusAuthenticationHttpResponse(
                    200, "<html>handoff</html>", "text/html", null, request.url
                )
                else -> error("Unexpected endpoint: ${request.url}")
            }
        }
        val bootstrap = LibrusMessagesSessionBootstrap(executor, jar, requestFactory)

        val result = bootstrap.establishWithDiagnostics()

        assertTrue(result.ready)
        assertTrue(jar.cookieNamesForHost("https://synergia.librus.pl/".toHttpUrl()).contains("cookiesession1"))
        assertTrue(jar.cookieNamesForRequest(messagesUrl).isEmpty())
        assertFalse(result.diagnostic.contains("messages_proactive_copied"))
    }

    @Test
    fun rejectsMissingUserIdentifierWithoutVisitingHandoff() {
        val jar = LibrusCookieJar()
        var handoffRequests = 0
        val executor = LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath == "/refreshToken") {
                LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
            } else if (request.url.encodedPath == "/gateway/api/2.0/Me") {
                LibrusAuthenticationHttpResponse(200, """{"Me":{"User":{"Id":1}}}""", "application/json", null, request.url)
            } else if (request.url.encodedPath == "/gateway/api/2.0/Auth/TokenInfo/") {
                LibrusAuthenticationHttpResponse(200, """{"Scopes":["mydata"]}""", "application/json", null, request.url)
            } else {
                handoffRequests++
                LibrusAuthenticationHttpResponse(200, "<html>handoff</html>", "text/html", null, request.url)
            }
        }

        val result = LibrusMessagesSessionBootstrap(executor, jar, requestFactory).establishWithDiagnostics()

        assertTrue(result.ready)
        assertEquals(2, handoffRequests)
        assertTrue(result.diagnostic.contains("messages_handoff=attempted"))
        assertFalse(result.diagnostic.contains("messages_user_identifier"))
    }


    @Test
    fun selectsAutoLoginTokenRootFromFirstSuccessfulSynergiaMeProbe() {
        val jar = LibrusCookieJar()
        val visited = mutableListOf<String>()
        val executor = LibrusAuthenticationExecutor { request ->
            val path = request.url.encodedPath
            visited += path
            when (path) {
                "/gateway/api/2.0/Me" ->
                    LibrusAuthenticationHttpResponse(401, """{"error":"unauthorized"}""", "application/json", null, request.url)
                "/2.0/Me" ->
                    LibrusAuthenticationHttpResponse(200, """{"Me":{"User":{"Id":1}}}""", "text/plain", null, request.url)
                "/2.0/Auth/AutoLoginToken" ->
                    LibrusAuthenticationHttpResponse(200, """{"Token":"synthetic-token"}""", "text/plain", null, request.url)
                "/3.0/Me" ->
                    LibrusAuthenticationHttpResponse(200, """{"Me":{"User":{"Id":1}}}""", "application/json", null, request.url)
                "/3.0/Auth/AutoLoginToken" ->
                    LibrusAuthenticationHttpResponse(200, """{"Token":"must-not-be-used"}""", "application/json", null, request.url)
                "/loguj/synthetic-token", "/nowy/inbox" ->
                    LibrusAuthenticationHttpResponse(200, "<html>ok</html>", "text/html", null, request.url)
                "/refreshToken" ->
                    LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
                "/2.0/Auth/TokenInfo/" ->
                    LibrusAuthenticationHttpResponse(200, """{"UserIdentifier":"TEST-USER"}""", "application/json", null, request.url)
                "/2.0/Auth/UserInfo/TEST-USER" ->
                    LibrusAuthenticationHttpResponse(200, "{}", "application/json", null, request.url)
                "/wiadomosci2", "/wiadomosci3" ->
                    LibrusAuthenticationHttpResponse(200, "<html>handoff</html>", "text/html", null, request.url)
                else -> error("Unexpected endpoint: ${request.url}")
            }
        }
        val bootstrap = LibrusMessagesSessionBootstrap(executor, jar, requestFactory)

        val recovery = bootstrap.recoverAfterApiUnauthorized(
            reauthenticate = { false },
            validateInbox = { _ -> LibrusMessagesResult.Success(emptyList(), null) }
        )

        assertTrue(recovery.ready)
        assertTrue(visited.indexOf("/gateway/api/2.0/Me") < visited.indexOf("/2.0/Me"))
        assertTrue(visited.indexOf("/2.0/Me") < visited.indexOf("/refreshToken"))
        assertTrue(visited.indexOf("/refreshToken") < visited.indexOf("/2.0/Auth/AutoLoginToken"))
        assertFalse(visited.contains("/3.0/Me"))
        assertFalse(visited.contains("/3.0/Auth/AutoLoginToken"))
        assertTrue(recovery.diagnostic.contains("messages_auto_login_token_root=api-v2"))
        assertFalse(recovery.diagnostic.contains("synthetic-token"))
    }

    @Test
    fun recoveryKeepsApiRootSelectedByInitialBootstrapWhenOtherMeProbeStartsWorking() {
        val jar = LibrusCookieJar()
        val visited = mutableListOf<String>()
        var gatewayMeCalls = 0
        val executor = LibrusAuthenticationExecutor { request ->
            val path = request.url.encodedPath
            visited += path
            when (path) {
                "/refreshToken" -> LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
                "/gateway/api/2.0/Me" -> {
                    gatewayMeCalls++
                    if (gatewayMeCalls == 1) LibrusAuthenticationHttpResponse(
                        200, """{"Me":{"User":{"Id":1}}}""", "application/json", null, request.url
                    ) else LibrusAuthenticationHttpResponse(401, "unauthorized", "application/json", null, request.url)
                }
                "/2.0/Me" -> LibrusAuthenticationHttpResponse(
                    200, """{"Me":{"User":{"Id":1}}}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/TokenInfo/" -> LibrusAuthenticationHttpResponse(
                    200, """{"UserIdentifier":"TEST-USER"}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/UserInfo/TEST-USER" -> LibrusAuthenticationHttpResponse(
                    200, "{}", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/AutoLoginToken" -> LibrusAuthenticationHttpResponse(
                    200, """{"Token":"gateway-token"}""", "application/json", null, request.url
                )
                "/2.0/Auth/AutoLoginToken" -> error("Recovery must not switch to api-v2")
                "/loguj/gateway-token", "/nowy/inbox", "/wiadomosci2", "/wiadomosci3" ->
                    LibrusAuthenticationHttpResponse(200, "<html>ok</html>", "text/html", null, request.url)
                else -> error("Unexpected endpoint: ${request.url}")
            }
        }
        val bootstrap = LibrusMessagesSessionBootstrap(executor, jar, requestFactory)
        val initial = bootstrap.establishWithDiagnostics()
        assertEquals("gateway", initial.selectedApiRoot)
        visited.clear()

        val recovery = bootstrap.recoverAfterApiUnauthorized(
            reauthenticate = { false },
            validateInbox = { _ -> LibrusMessagesResult.Success(emptyList(), null) },
            selectedApiRoot = initial.selectedApiRoot
        )

        assertTrue(recovery.ready)
        assertTrue(visited.contains("/gateway/api/2.0/Auth/AutoLoginToken"))
        assertFalse(visited.contains("/2.0/Auth/AutoLoginToken"))
        assertFalse(visited.contains("/2.0/Me"))
        assertTrue(recovery.diagnostic.contains("messages_auto_login_token_root=gateway"))
    }

    @Test
    fun recoveryRunsOnlyAfterActualInboxFailureAndDoesNotProbeMe() {
        val jar = LibrusCookieJar()
        val visited = mutableListOf<String>()
        val executor = LibrusAuthenticationExecutor { request ->
            val path = request.url.encodedPath
            visited += path
            when (path) {
                "/refreshToken" -> {
                    jar.saveFromResponse(request.url, listOf(
                        Cookie.Builder().name("cookiesession1").value("synthetic-session")
                            .hostOnlyDomain("synergia.librus.pl").path("/").secure().httpOnly().build()
                    ))
                    LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
                }
                "/gateway/api/2.0/Me" -> LibrusAuthenticationHttpResponse(
                    200, """{"Me":{"User":{"Id":1}}}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/TokenInfo/" -> LibrusAuthenticationHttpResponse(
                    200, """{"UserIdentifier":"LID-AUTH-USER-TEST-123"}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/UserInfo/LID-AUTH-USER-TEST-123" ->
                    LibrusAuthenticationHttpResponse(200, "{}", "application/json", null, request.url)
                "/wiadomosci2", "/wiadomosci3" ->
                    LibrusAuthenticationHttpResponse(200, "<html>handoff</html>", "text/html", null, request.url)
                "/gateway/api/2.0/Me" ->
                    LibrusAuthenticationHttpResponse(200, """{"Me":{"User":{"Id":1}}}""", "application/json", null, request.url)
                "/gateway/api/2.0/Auth/AutoLoginToken" ->
                    LibrusAuthenticationHttpResponse(200, """{"Token":"synthetic-token"}""", "application/json", null, request.url)
                "/loguj/synthetic-token" ->
                    LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
                "/nowy/inbox" ->
                    LibrusAuthenticationHttpResponse(200, "<html>inbox</html>", "text/html", null, request.url)
                else -> error("Unexpected endpoint: ${request.url}")
            }
        }
        val bootstrap = LibrusMessagesSessionBootstrap(executor, jar, requestFactory)
        val prepared = bootstrap.establishWithDiagnostics()
        assertTrue(prepared.ready)
        assertFalse(visited.contains("/api/me"))
        visited.clear()

        var validationAttempts = 0
        var reauthenticationAttempts = 0
        val recovery = bootstrap.recoverAfterApiUnauthorized(
            reauthenticate = { reauthenticationAttempts++; true },
            validateInbox = { _ ->
                validationAttempts++
                if (validationAttempts == 1) LibrusMessagesResult.Unauthorized
                else LibrusMessagesResult.Success(emptyList(), null)
            }
        )
        assertTrue(recovery.ready)
        assertEquals(1, visited.count { it == "/gateway/api/2.0/Auth/AutoLoginToken" })
        assertEquals(2, visited.count { it == "/gateway/api/2.0/Me" })
        assertEquals(3, visited.count { it == "/refreshToken" })
        assertEquals(1, reauthenticationAttempts)
        assertEquals(2, validationAttempts)
        assertTrue(recovery.apiResult is LibrusMessagesResult.Success)
        assertTrue(visited.indexOf("/refreshToken") < visited.indexOf("/gateway/api/2.0/Auth/AutoLoginToken"))
        assertTrue(jar.cookieNamesForRequest(messagesUrl).contains("cookiesession1"))
        assertTrue(visited.contains("/loguj/synthetic-token"))
        assertTrue(visited.contains("/nowy/inbox"))
        assertFalse(visited.contains("/api/me"))
        assertTrue(recovery.diagnostic.contains("first_inbox_retry=unauthorized"))
        assertTrue(recovery.diagnostic.contains("recovery_stage=full_reauthentication"))
        assertTrue(recovery.diagnostic.contains("inbox_retry=success"))
        assertFalse(recovery.diagnostic.contains("synthetic-token"))
    }
    @Test
    fun recoveryDoesNotTreatSynergiaHtmlFallbackAsMessagesApiSessionValidation() {
        val jar = LibrusCookieJar()
        val executor = LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/refreshToken" -> LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
                "/gateway/api/2.0/Me", "/2.0/Me", "/3.0/Me" ->
                    LibrusAuthenticationHttpResponse(200, """{"Me":{"User":{"Id":1}}}""", "application/json", null, request.url)
                "/gateway/api/2.0/Auth/AutoLoginToken", "/2.0/Auth/AutoLoginToken", "/3.0/Auth/AutoLoginToken" ->
                    LibrusAuthenticationHttpResponse(404, """{"error":"not found"}""", "application/json", null, request.url)
                "/gateway/api/2.0/Me" ->
                    LibrusAuthenticationHttpResponse(200, """{"Me":{"User":{"Id":1}}}""", "application/json", null, request.url)
                "/gateway/api/2.0/Auth/TokenInfo/" ->
                    LibrusAuthenticationHttpResponse(200, """{"UserIdentifier":"TEST-USER"}""", "application/json", null, request.url)
                "/gateway/api/2.0/Auth/UserInfo/TEST-USER" ->
                    LibrusAuthenticationHttpResponse(200, "{}", "application/json", null, request.url)
                "/wiadomosci2", "/wiadomosci3" ->
                    LibrusAuthenticationHttpResponse(200, "<html>handoff</html>", "text/html", null, request.url)
                else -> error("Unexpected endpoint: ${request.url}")
            }
        }
        val bootstrap = LibrusMessagesSessionBootstrap(executor, jar, requestFactory)
        var reauthenticationAttempts = 0
        val recovery = bootstrap.recoverAfterApiUnauthorized(
            reauthenticate = { reauthenticationAttempts++; true },
            validateInbox = { _ ->
                LibrusMessagesResult.Success(
                    emptyList(), null, diagnostic = "inbox_source=synergia_html"
                )
            }
        )

        assertFalse(recovery.ready)
        assertEquals(1, reauthenticationAttempts)
        assertTrue(recovery.diagnostic.contains("inbox_retry=failed"))
        assertTrue(recovery.apiResult is LibrusMessagesResult.Success)
        assertTrue((recovery.apiResult as LibrusMessagesResult.Success).diagnostic.orEmpty().contains("source=synergia"))
    }

    @Test
    fun handoffContinuesAfterFailedLoginTokenStepAndStillRetriesInbox() {
        val jar = LibrusCookieJar()
        val visited = mutableListOf<String>()
        val executor = LibrusAuthenticationExecutor { request ->
            val path = request.url.encodedPath
            visited += path
            when (path) {
                "/refreshToken" -> {
                    jar.saveFromResponse(request.url, listOf(
                        Cookie.Builder().name("cookiesession1").value("synthetic-session")
                            .hostOnlyDomain("synergia.librus.pl").path("/").secure().build()
                    ))
                    LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
                }
                "/gateway/api/2.0/Me" -> LibrusAuthenticationHttpResponse(
                    200, """{"Me":{"User":{"Id":1}}}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/AutoLoginToken" -> LibrusAuthenticationHttpResponse(
                    200, """{"Token":"synthetic-token"}""", "application/json", null, request.url
                )
                "/loguj/synthetic-token" -> LibrusAuthenticationHttpResponse(404, "", "text/html", null, request.url)
                "/nowy/inbox", "/wiadomosci2", "/wiadomosci3" ->
                    LibrusAuthenticationHttpResponse(200, "<html>ok</html>", "text/html", null, request.url)
                "/gateway/api/2.0/Auth/TokenInfo/" -> LibrusAuthenticationHttpResponse(
                    200, """{"UserIdentifier":"TEST-USER"}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/UserInfo/TEST-USER" ->
                    LibrusAuthenticationHttpResponse(200, "{}", "application/json", null, request.url)
                else -> error("Unexpected endpoint: ${request.url}")
            }
        }
        val bootstrap = LibrusMessagesSessionBootstrap(executor, jar, requestFactory)

        val recovery = bootstrap.recoverAfterApiUnauthorized(
            reauthenticate = { false },
            validateInbox = { _ -> LibrusMessagesResult.Success(emptyList(), null) }
        )

        assertTrue(recovery.ready)
        assertTrue(visited.contains("/loguj/synthetic-token"))
        assertTrue(visited.contains("/nowy/inbox"))
        assertTrue(jar.cookieNamesForRequest(messagesUrl).contains("cookiesession1"))
        assertTrue(recovery.diagnostic.contains("messages_login=status=404"))
        assertFalse(recovery.diagnostic.contains("synthetic-token"))
    }

    @Test
    fun normalBootstrapStoresOauthTokenFromRefreshBodyRegardlessOfStatus() {
        val jar = LibrusCookieJar()
        val executor = LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/refreshToken" -> LibrusAuthenticationHttpResponse(
                    500, """{"oauth_token":"synthetic-oauth"}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Me" -> LibrusAuthenticationHttpResponse(
                    200, """{"Me":{"User":{"Id":1}}}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/TokenInfo/" -> LibrusAuthenticationHttpResponse(
                    200, """{"UserIdentifier":"TEST-USER"}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/UserInfo/TEST-USER" ->
                    LibrusAuthenticationHttpResponse(200, "{}", "application/json", null, request.url)
                "/wiadomosci2", "/wiadomosci3" ->
                    LibrusAuthenticationHttpResponse(200, "<html>ok</html>", "text/html", null, request.url)
                else -> error("Unexpected endpoint: ${request.url}")
            }
        }

        val result = LibrusMessagesSessionBootstrap(executor, jar, requestFactory).establishWithDiagnostics()

        assertTrue(result.ready)
        assertTrue(jar.hasCookie("https://synergia.librus.pl/".toHttpUrl(), "oauth_token"))
        assertFalse(result.diagnostic.contains("synthetic-oauth"))
    }

    @Test
    fun autoLoginToken401IsRetriedAfterReauthenticationLikeReferenceClient() {
        val jar = LibrusCookieJar()
        val visited = mutableListOf<String>()
        var tokenRequests = 0
        var reauthenticationAttempts = 0
        val executor = LibrusAuthenticationExecutor { request ->
            val path = request.url.encodedPath
            visited += path
            when (path) {
                "/gateway/api/2.0/Me" -> LibrusAuthenticationHttpResponse(
                    200, """{"Me":{"User":{"Id":1}}}""", "application/json", null, request.url
                )
                "/refreshToken" -> LibrusAuthenticationHttpResponse(
                    200, "", "text/html", null, request.url
                )
                "/gateway/api/2.0/Auth/AutoLoginToken" -> {
                    tokenRequests++
                    if (tokenRequests == 1) LibrusAuthenticationHttpResponse(
                        401, """{"error":"unauthorized"}""", "application/json", null, request.url
                    ) else LibrusAuthenticationHttpResponse(
                        200, """{"Token":"synthetic-token"}""", "application/json", null, request.url
                    )
                }
                "/loguj/synthetic-token" -> LibrusAuthenticationHttpResponse(
                    200, "", "text/html", null, request.url
                )
                "/nowy/inbox", "/wiadomosci2", "/wiadomosci3" -> LibrusAuthenticationHttpResponse(
                    200, "<html>ok</html>", "text/html", null, request.url
                )
                "/gateway/api/2.0/Auth/TokenInfo/" -> LibrusAuthenticationHttpResponse(
                    200, """{"UserIdentifier":"TEST-USER"}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/UserInfo/TEST-USER" -> LibrusAuthenticationHttpResponse(
                    200, "{}", "application/json", null, request.url
                )
                else -> error("Unexpected endpoint: ${request.url}")
            }
        }
        val bootstrap = LibrusMessagesSessionBootstrap(executor, jar, requestFactory)

        val recovery = bootstrap.recoverAfterApiUnauthorized(
            reauthenticate = { reauthenticationAttempts++; true },
            validateInbox = { _ -> LibrusMessagesResult.Success(emptyList(), null) }
        )

        assertTrue(recovery.ready)
        assertEquals(2, tokenRequests)
        assertEquals(1, reauthenticationAttempts)
        assertTrue(visited.contains("/loguj/synthetic-token"))
        assertTrue(recovery.diagnostic.contains("messages_auto_login_token=present"))
    }


    @Test
    fun usesReferenceAcceptHeadersForRefreshAndSynergiaActivationPages() {
        val jar = LibrusCookieJar()
        val acceptByPath = mutableMapOf<String, String?>()
        val executor = successfulExecutor(jar, onHeaders = { request ->
            acceptByPath[request.url.encodedPath] = request.header("Accept")
        })
        val result = LibrusMessagesSessionBootstrap(executor, jar, requestFactory).establishWithDiagnostics()

        assertTrue(result.ready)
        assertEquals("application/json, text/html, */*", acceptByPath["/refreshToken"])
        assertEquals("text/html,application/xhtml+xml", acceptByPath["/wiadomosci2"])
        assertEquals("text/html,application/xhtml+xml", acceptByPath["/wiadomosci3"])
    }


    @Test
    fun retriesInboxUsingApiRootSelectedAfterAutomaticReauthentication() {
        val jar = LibrusCookieJar()
        val visited = mutableListOf<String>()
        var tokenCalls = 0
        var validatedRoot: String? = null
        val executor = LibrusAuthenticationExecutor { request ->
            val path = request.url.encodedPath
            visited += path
            when (path) {
                "/gateway/api/2.0/Me" -> LibrusAuthenticationHttpResponse(
                    401, "unauthorized", "application/json", null, request.url
                )
                "/2.0/Me" -> LibrusAuthenticationHttpResponse(
                    200, """{"Me":{"User":{"Id":1}}}""", "application/json", null, request.url
                )
                "/2.0/Auth/AutoLoginToken" -> {
                    tokenCalls++
                    if (tokenCalls == 1) LibrusAuthenticationHttpResponse(
                        401, "unauthorized", "application/json", null, request.url
                    ) else LibrusAuthenticationHttpResponse(
                        200, """{"Token":"new-root-token"}""", "application/json", null, request.url
                    )
                }
                "/refreshToken" -> LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
                "/loguj/new-root-token", "/nowy/inbox" ->
                    LibrusAuthenticationHttpResponse(200, "<html>ok</html>", "text/html", null, request.url)
                "/2.0/Auth/TokenInfo/" ->
                    LibrusAuthenticationHttpResponse(200, """{"UserIdentifier":"TEST-USER"}""", "application/json", null, request.url)
                "/2.0/Auth/UserInfo/TEST-USER" ->
                    LibrusAuthenticationHttpResponse(200, "{}", "application/json", null, request.url)
                "/wiadomosci2", "/wiadomosci3" ->
                    LibrusAuthenticationHttpResponse(200, "<html>handoff</html>", "text/html", null, request.url)
                else -> error("Unexpected endpoint: ${request.url}")
            }
        }
        val bootstrap = LibrusMessagesSessionBootstrap(executor, jar, requestFactory)

        val recovery = bootstrap.recoverAfterApiUnauthorized(
            reauthenticate = { true },
            validateInbox = { root ->
                validatedRoot = root
                LibrusMessagesResult.Success(emptyList(), null)
            },
            selectedApiRoot = "api-v2"
        )

        assertTrue(recovery.ready)
        assertEquals("api-v2", validatedRoot)
        assertEquals("api-v2", recovery.selectedApiRoot)
        assertEquals(2, tokenCalls)
        assertTrue(visited.contains("/2.0/Auth/AutoLoginToken"))
        assertFalse(visited.contains("/gateway/api/2.0/Auth/AutoLoginToken"))
    }

}
