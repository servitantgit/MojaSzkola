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
            {"id":"messages-bootstrap-wiadomosci2","method":"GET","url":"https://synergia.librus.pl/wiadomosci2"},
            {"id":"messages-bootstrap-wiadomosci3","method":"GET","url":"https://synergia.librus.pl/wiadomosci3"},
            {"id":"messages-session-me","method":"GET","baseUrlId":"messages","path":"/me"},
            {"id":"messages-auto-login-token","method":"GET","baseUrlId":"gateway","path":"/Auth/AutoLoginToken"},
            {"id":"messages-auto-login-token-api-v2","method":"GET","baseUrlId":"api-v2","path":"/Auth/AutoLoginToken"},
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

    private fun successfulExecutor(jar: LibrusCookieJar, onRequest: (String) -> Unit = {}): LibrusAuthenticationExecutor =
        LibrusAuthenticationExecutor { request ->
            val path = request.url.encodedPath
            onRequest(path)
            when (path) {
                "/refreshToken" -> LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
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
    fun activatesUserVisitsBothHandoffPagesAndValidatesMessagesSession() {
        val jar = LibrusCookieJar()
        val visited = mutableListOf<String>()
        val bootstrap = LibrusMessagesSessionBootstrap(successfulExecutor(jar, visited::add), jar, requestFactory)

        val result = bootstrap.establishWithDiagnostics()

        assertTrue(result.ready)
        assertEquals(
            listOf(
                "/refreshToken",
                "/gateway/api/2.0/Auth/TokenInfo/",
                "/gateway/api/2.0/Auth/UserInfo/LID-AUTH-USER-TEST-123",
                "/wiadomosci2",
                "/wiadomosci3",
                "/api/me"
            ),
            visited
        )
        assertTrue(result.diagnostic.contains("messages_session=ready"))
        assertTrue(result.diagnostic.contains("messages_refresh_token=status=200"))
        assertTrue(result.diagnostic.contains("messages_cookie_present=true"))
        assertFalse(result.diagnostic.contains("LID-AUTH-USER-TEST-123"))
    }

    @Test
    fun rejectsMissingUserIdentifierWithoutVisitingHandoff() {
        val jar = LibrusCookieJar()
        var handoffRequests = 0
        val executor = LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath == "/refreshToken") {
                LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
            } else if (request.url.encodedPath == "/gateway/api/2.0/Auth/TokenInfo/") {
                LibrusAuthenticationHttpResponse(200, """{"Scopes":["mydata"]}""", "application/json", null, request.url)
            } else {
                handoffRequests++
                error("Handoff must not run without user identifier")
            }
        }

        val result = LibrusMessagesSessionBootstrap(executor, jar, requestFactory).establishWithDiagnostics()

        assertFalse(result.ready)
        assertEquals(0, handoffRequests)
        assertTrue(result.diagnostic.contains("messages_user_identifier=missing_or_invalid"))
    }

    @Test
    fun marksUnauthorizedMessagesProbeForSingleReauthentication() {
        val jar = LibrusCookieJar()
        val executor = LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/gateway/api/2.0/Auth/TokenInfo/" -> LibrusAuthenticationHttpResponse(
                    200, """{"UserIdentifier":"LID-AUTH-USER-TEST-123"}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/UserInfo/LID-AUTH-USER-TEST-123" -> LibrusAuthenticationHttpResponse(
                    200, "{}", "application/json", null, request.url
                )
                "/wiadomosci2" -> LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
                "/wiadomosci3" -> {
                    addMessagesCookie(jar)
                    LibrusAuthenticationHttpResponse(
                        200, "", "text/html", null, "https://wiadomosci.librus.pl/loguj/redirect-token-secret".toHttpUrl()
                    )
                }
                "/api/me" -> LibrusAuthenticationHttpResponse(401, null, "application/json", null, request.url)
                else -> error("Unexpected endpoint")
            }
        }

        val result = LibrusMessagesSessionBootstrap(executor, jar, requestFactory).establishWithDiagnostics()

        assertFalse(result.ready)
        assertTrue(result.requiresReauthentication)
        assertTrue(result.diagnostic.contains("messages_api_me_status=401"))
        assertTrue(result.diagnostic.contains("messages_cookie_names=WiadomosciSession"))
        assertTrue(result.diagnostic.contains("wiadomosci2=status=200"))
        assertTrue(result.diagnostic.contains("wiadomosci3=status=200"))
        assertTrue(result.diagnostic.contains("final_endpoint=wiadomosci.librus.pl/<redacted>"))
        assertFalse(result.diagnostic.contains("LID-AUTH-USER-TEST-123"))
        assertFalse(result.diagnostic.contains("redirect-token-secret"))
    }

    @Test
    fun reauthenticatesOnceAndRepeatsCompleteHandoff() {
        val jar = LibrusCookieJar()
        var meRequests = 0
        var logins = 0
        val executor = LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/gateway/api/2.0/Auth/TokenInfo/" -> LibrusAuthenticationHttpResponse(
                    200, """{"UserIdentifier":"LID-AUTH-USER-TEST-123"}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/UserInfo/LID-AUTH-USER-TEST-123" -> LibrusAuthenticationHttpResponse(200, "{}", "application/json", null, request.url)
                "/wiadomosci2", "/wiadomosci3" -> LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
                "/api/me" -> {
                    meRequests++
                    if (meRequests == 1) LibrusAuthenticationHttpResponse(401, null, "text/html", null, request.url)
                    else LibrusAuthenticationHttpResponse(200, """{"data":{}}""", "application/json", null, request.url)
                }
                else -> error("Unexpected endpoint")
            }
        }

        val result = LibrusMessagesSessionBootstrap(executor, jar, requestFactory).establishWithRecovery {
            logins++
            true
        }

        assertTrue(result.ready)
        assertEquals(2, meRequests)
        assertEquals(1, logins)
        assertTrue(result.diagnostic.contains("reauthentication=success"))
    }


    @Test
    fun usesReferenceAutoLoginRecoveryBeforeFullReauthentication() {
        val jar = LibrusCookieJar()
        val visited = mutableListOf<String>()
        var meRequests = 0
        val executor = LibrusAuthenticationExecutor { request ->
            val path = request.url.encodedPath
            visited += path
            when (path) {
                "/gateway/api/2.0/Auth/TokenInfo/" -> LibrusAuthenticationHttpResponse(
                    200, """{"UserIdentifier":"LID-AUTH-USER-TEST-123"}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/UserInfo/LID-AUTH-USER-TEST-123" ->
                    LibrusAuthenticationHttpResponse(200, "{}", "application/json", null, request.url)
                "/wiadomosci2" ->
                    LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
                "/wiadomosci3" -> {
                    jar.saveFromResponse(
                        "https://synergia.librus.pl/".toHttpUrl(),
                        listOf(Cookie.Builder().name("SDZIENNIKSID").value("synthetic-session")
                            .hostOnlyDomain("synergia.librus.pl").path("/").secure().build())
                    )
                    LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
                }
                "/api/me" -> {
                    meRequests++
                    if (meRequests < 2) LibrusAuthenticationHttpResponse(401, null, "application/json", null, request.url)
                    else LibrusAuthenticationHttpResponse(200, """{"data":{"authenticated":true}}""", "application/json", null, request.url)
                }
                "/gateway/api/2.0/Auth/AutoLoginToken" ->
                    LibrusAuthenticationHttpResponse(200, """{"Token":"autologin-test-token"}""", "application/json", null, request.url)
                "/loguj/autologin-test-token" -> {
                    addMessagesCookie(jar)
                    LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
                }
                "/nowy/inbox" -> LibrusAuthenticationHttpResponse(200, "<html>inbox</html>", "text/html", null, request.url)
                else -> error("Unexpected endpoint: ${request.url}")
            }
        }
        val result = LibrusMessagesSessionBootstrap(executor, jar, requestFactory)
            .establishWithRecovery { true }

        assertTrue(result.ready)
        assertEquals(2, meRequests)
        assertTrue(visited.contains("/gateway/api/2.0/Auth/AutoLoginToken"))
        assertTrue(visited.contains("/loguj/autologin-test-token"))
        assertTrue(visited.contains("/nowy/inbox"))
        assertTrue(jar.hasCookie(messagesUrl, "SDZIENNIKSID"))
        assertTrue(result.diagnostic.contains("messages_handoff_copied_cookie_names=SDZIENNIKSID"))
        assertTrue(result.diagnostic.contains("auto_login_token=success"))
        assertFalse(result.diagnostic.contains("autologin-test-token"))
    }

    @Test
    fun doesNotRepeatHandoffWhenReauthenticationFails() {
        val jar = LibrusCookieJar()
        var meRequests = 0
        val executor = LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/gateway/api/2.0/Auth/TokenInfo/" -> LibrusAuthenticationHttpResponse(
                    200, """{"UserIdentifier":"LID-AUTH-USER-TEST-123"}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/UserInfo/LID-AUTH-USER-TEST-123" -> LibrusAuthenticationHttpResponse(200, "{}", "application/json", null, request.url)
                "/wiadomosci2", "/wiadomosci3" -> LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
                "/api/me" -> {
                    meRequests++
                    LibrusAuthenticationHttpResponse(401, null, "text/html", null, request.url)
                }
                else -> error("Unexpected endpoint")
            }
        }

        val result = LibrusMessagesSessionBootstrap(executor, jar, requestFactory).establishWithRecovery { false }

        assertFalse(result.ready)
        assertEquals(1, meRequests)
        assertTrue(result.diagnostic.contains("reauthentication=failed"))
    }

    @Test
    fun rejectsHtmlLoginPageFromMessagesMeEvenWhenStatusIsSuccessful() {
        val jar = LibrusCookieJar()
        val executor = LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/gateway/api/2.0/Auth/TokenInfo/" -> LibrusAuthenticationHttpResponse(
                    200, """{"UserIdentifier":"LID-AUTH-USER-TEST-123"}""", "application/json", null, request.url
                )
                "/gateway/api/2.0/Auth/UserInfo/LID-AUTH-USER-TEST-123" -> LibrusAuthenticationHttpResponse(200, "{}", "application/json", null, request.url)
                "/wiadomosci2", "/wiadomosci3" -> LibrusAuthenticationHttpResponse(200, "", "text/html", null, request.url)
                "/api/me" -> LibrusAuthenticationHttpResponse(200, "<html>login</html>", "text/html", null, request.url)
                else -> error("Unexpected endpoint")
            }
        }

        val result = LibrusMessagesSessionBootstrap(executor, jar, requestFactory).establishWithDiagnostics()

        assertFalse(result.ready)
        assertTrue(result.requiresReauthentication)
        assertTrue(result.diagnostic.contains("messages_api_me_content_type=text/html"))
        assertFalse(result.diagnostic.contains("login"))
    }

    @Test
    fun retriesAutoLoginTokenOnApiV2WhenGatewayRouteReturnsNotFound() {
        val jar = LibrusCookieJar()
        val visited = mutableListOf<String>()
        var meRequests = 0
        val executor = LibrusAuthenticationExecutor { request ->
            val url = request.url
            val path = url.encodedPath
            visited += "${url.host}$path"
            when {
                path == "/gateway/api/2.0/Auth/TokenInfo/" ->
                    LibrusAuthenticationHttpResponse(200, """{"UserIdentifier":"LID-AUTH-USER-TEST-123"}""", "application/json", null, url)
                path == "/gateway/api/2.0/Auth/UserInfo/LID-AUTH-USER-TEST-123" ->
                    LibrusAuthenticationHttpResponse(200, "{}", "application/json", null, url)
                path == "/wiadomosci2" || path == "/wiadomosci3" ->
                    LibrusAuthenticationHttpResponse(200, "", "text/html", null, url)
                path == "/api/me" -> {
                    meRequests++
                    if (meRequests == 1) LibrusAuthenticationHttpResponse(401, null, "application/json", null, url)
                    else LibrusAuthenticationHttpResponse(200, """{"data":{}}""", "application/json", null, url)
                }
                path == "/gateway/api/2.0/Auth/AutoLoginToken" ->
                    LibrusAuthenticationHttpResponse(404, """{"error":"not found"}""", "application/json", null, url)
                path == "/2.0/Auth/AutoLoginToken" ->
                    LibrusAuthenticationHttpResponse(200, """{"Token":"api-v2-token"}""", "application/json", null, url)
                path == "/loguj/api-v2-token" -> {
                    addMessagesCookie(jar)
                    LibrusAuthenticationHttpResponse(200, "", "text/html", null, url)
                }
                path == "/nowy/inbox" -> LibrusAuthenticationHttpResponse(200, "<html>inbox</html>", "text/html", null, url)
                else -> error("Unexpected endpoint: $url")
            }
        }

        val result = LibrusMessagesSessionBootstrap(executor, jar, requestFactory)
            .establishWithRecovery { false }

        assertTrue(result.ready)
        assertTrue(visited.contains("api.librus.pl/2.0/Auth/AutoLoginToken"))
        assertTrue(result.diagnostic.contains("messages_auto_login_token_root=api-v2"))
        assertTrue(result.diagnostic.contains("auto_login_token=success"))
        assertFalse(result.diagnostic.contains("api-v2-token"))
    }

}
