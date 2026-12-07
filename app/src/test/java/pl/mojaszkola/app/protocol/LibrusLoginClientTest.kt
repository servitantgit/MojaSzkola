package pl.mojaszkola.app.protocol

import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrusLoginClientTest {
    private val portalUrl = "https://synergia.librus.pl/loguj/portalRodzina".toHttpUrl()
    private val authorizationUrl =
        "https://api.librus.pl/OAuth/Authorization?client_id=46&response_type=code&scope=mydata&state=synthetic".toHttpUrl()
    private val apiLoginUrl = "https://api.librus.pl/OAuth/Authorization?client_id=46".toHttpUrl()
    private val sessionValidationUrl = "https://synergia.librus.pl/gateway/api/2.0/Me".toHttpUrl()
    private val portalAfterLoginUrl = "https://synergia.librus.pl/portalRodzina".toHttpUrl()

    @Test
    fun followsCurrentPortalLoginAndValidatesOnlyOauthCookieAndMe() {
        val jar = LibrusCookieJar().apply { restoreCookies(listOf(deviceCookie())) }
        val executor = RecordingExecutor { request ->
            when {
                request.url == portalUrl ->
                    LibrusAuthenticationHttpResponse(302, "", "text/html", authorizationUrl.toString(), portalUrl)
                request.url == authorizationUrl ->
                    LibrusAuthenticationHttpResponse(200, "authorization warmup", "text/html", null, authorizationUrl)
                request.method == "POST" -> {
                    assertEquals("*/*", request.header("Accept"))
                    assertEquals("en-US,en;q=0.9,pl;q=0.8", request.header("Accept-Language"))
                    assertEquals("no-cache", request.header("Cache-Control"))
                    assertEquals("https://api.librus.pl", request.header("Origin"))
                    assertEquals("no-cache", request.header("Pragma"))
                    assertEquals("https://api.librus.pl/OAuth/Authorization?client_id=46", request.header("Referer"))
                    assertEquals("empty", request.header("Sec-Fetch-Dest"))
                    assertEquals("cors", request.header("Sec-Fetch-Mode"))
                    assertEquals("same-origin", request.header("Sec-Fetch-Site"))
                    assertEquals("XMLHttpRequest", request.header("X-Requested-With"))
                    assertFalse(request.headers.names().any { it.equals("X-Baner", true) })
                    LibrusAuthenticationHttpResponse(
                        200,
                        """{"status":"ok","goTo":"/OAuth/Authorization/2FA?client_id=46"}""",
                        "application/json",
                        null,
                        apiLoginUrl
                    )
                }
                request.url.encodedPath == "/OAuth/Authorization/2FA" ->
                    LibrusAuthenticationHttpResponse(
                        302, "", "text/html", "/OAuth/Authorization/complete?client_id=46", request.url
                    )
                request.url.encodedPath == "/OAuth/Authorization/complete" ->
                    LibrusAuthenticationHttpResponse(
                        302, "", "text/html", portalAfterLoginUrl.toString(), request.url
                    )
                request.url == portalAfterLoginUrl -> {
                    jar.saveFromResponse(
                        request.url,
                        listOf(
                            Cookie.Builder().name("oauth_token").value("fresh-oauth")
                                .hostOnlyDomain("synergia.librus.pl").path("/").secure().httpOnly().build()
                        ) + sessionCookies()
                    )
                    LibrusAuthenticationHttpResponse(200, "logged in", "text/html", null, request.url)
                }
                request.url == sessionValidationUrl ->
                    LibrusAuthenticationHttpResponse(200, """{"Account":{"Id":1}}""", "application/json", null, request.url)
                else -> throw AssertionError("Unexpected request")
            }
        }

        val result = client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)

        assertEquals(sessionValidationUrl, result.gatewayUrl)
        assertEquals(7, executor.requests.size)
        assertEquals(portalUrl, executor.requests[0].url)
        assertEquals(authorizationUrl, executor.requests[1].url)
        assertEquals("POST", executor.requests[2].method)
        assertEquals("/OAuth/Authorization/2FA", executor.requests[3].url.encodedPath)
        assertEquals("/OAuth/Authorization/complete", executor.requests[4].url.encodedPath)
        assertEquals(portalAfterLoginUrl, executor.requests[5].url)
        assertEquals(sessionValidationUrl, executor.requests[6].url)
        assertTrue(jar.hasCookie("https://synergia.librus.pl/".toHttpUrl(), "oauth_token"))
        assertTrue(jar.loadForRequest("https://api.librus.pl/OAuth/Authorization".toHttpUrl()).any {
            it.name == "DeviceCookie" && it.path == "/OAuth"
        })
    }

    @Test
    fun followsCredentialPostLocationAsGetWithoutOldGrantSequence() {
        val jar = LibrusCookieJar()
        val executor = RecordingExecutor { request ->
            when {
                request.url == portalUrl ->
                    LibrusAuthenticationHttpResponse(302, "", "text/html", authorizationUrl.toString(), portalUrl)
                request.url == authorizationUrl ->
                    LibrusAuthenticationHttpResponse(200, "warmup", "text/html", null, authorizationUrl)
                request.method == "POST" ->
                    LibrusAuthenticationHttpResponse(302, "", "text/html", "/OAuth/Authorization/2FA?client_id=46", apiLoginUrl)
                request.url.encodedPath == "/OAuth/Authorization/2FA" ->
                    LibrusAuthenticationHttpResponse(302, "", "text/html", portalAfterLoginUrl.toString(), request.url)
                request.url == portalAfterLoginUrl -> {
                    jar.saveFromResponse(
                        request.url,
                        listOf(Cookie.Builder().name("oauth_token").value("fresh")
                            .hostOnlyDomain("synergia.librus.pl").path("/").secure().build()) + sessionCookies()
                    )
                    LibrusAuthenticationHttpResponse(200, "done", "text/html", null, request.url)
                }
                request.url == sessionValidationUrl ->
                    LibrusAuthenticationHttpResponse(200, """{"Account":{}}""", "application/json", null, request.url)
                else -> throw AssertionError("Unexpected request")
            }
        }

        client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)

        assertEquals("POST", executor.requests[2].method)
        assertEquals("GET", executor.requests[3].method)
        assertEquals("/OAuth/Authorization/2FA", executor.requests[3].url.encodedPath)
        assertFalse(executor.requests.any { it.url.encodedPath.endsWith("/Grant") })
        assertFalse(executor.requests.any { it.url.encodedPath.endsWith("/Auth/TokenInfo") })
        assertFalse(executor.requests.any { it.url.encodedPath.endsWith("/Auth/UserInfo") })
    }

    @Test
    fun preservesDeviceCookieButDiscardsOldSessionCookiesBeforeLogin() {
        val jar = LibrusCookieJar().apply { restoreCookies(listOf(deviceCookie()) + apiSessionCookies() + sessionCookies()) }
        val executor = RecordingExecutor { request ->
            when {
                request.url == portalUrl ->
                    LibrusAuthenticationHttpResponse(302, "", "text/html", authorizationUrl.toString(), portalUrl)
                request.url == authorizationUrl ->
                    LibrusAuthenticationHttpResponse(200, "warmup", "text/html", null, authorizationUrl)
                request.method == "POST" ->
                    LibrusAuthenticationHttpResponse(200, """{"goTo":"/OAuth/Authorization/next"}""", "application/json", null, apiLoginUrl)
                request.url.encodedPath == "/OAuth/Authorization/next" ->
                    LibrusAuthenticationHttpResponse(200, "no oauth cookie", "text/html", null, request.url)
                else -> throw AssertionError("Unexpected request")
            }
        }

        assertThrows(LibrusSessionNotEstablishedException::class.java) {
            client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)
        }
        assertEquals(setOf("DeviceCookie", "DZIENNIKSID", "SDZIENNIKSID"), jar.snapshotCookies().map { it.name }.toSet())
        assertTrue(jar.snapshotCookies().all { it.domain == "api.librus.pl" })
    }

    @Test
    fun rejectsLoginWhenRedirectChainDoesNotSetOauthToken() {
        val jar = LibrusCookieJar()
        val executor = RecordingExecutor { request ->
            when {
                request.url == portalUrl ->
                    LibrusAuthenticationHttpResponse(302, "", "text/html", authorizationUrl.toString(), portalUrl)
                request.url == authorizationUrl ->
                    LibrusAuthenticationHttpResponse(200, "warmup", "text/html", null, authorizationUrl)
                request.method == "POST" ->
                    LibrusAuthenticationHttpResponse(200, """{"goTo":"/OAuth/Authorization/finish"}""", "application/json", null, apiLoginUrl)
                request.url.encodedPath == "/OAuth/Authorization/finish" ->
                    LibrusAuthenticationHttpResponse(200, "finished without session", "text/html", null, request.url)
                else -> throw AssertionError("Unexpected request")
            }
        }

        val error = assertThrows(LibrusSessionNotEstablishedException::class.java) {
            client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)
        }
        assertEquals(200, error.lastStatusCode)
        assertFalse(executor.requests.any { it.url == sessionValidationUrl })
    }

    @Test
    fun rejectsExpiredProtectedMeAfterSuccessfulOauthRedirectChain() {
        val jar = LibrusCookieJar()
        val executor = successfulLoginExecutor(jar, meStatus = 401)
        val error = assertThrows(LibrusSessionNotEstablishedException::class.java) {
            client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)
        }
        assertEquals(401, error.lastStatusCode)
    }

    @Test
    fun detectsCaptchaChallengeWithoutContinuingLogin() {
        val jar = LibrusCookieJar()
        val executor = RecordingExecutor { request ->
            when {
                request.url == portalUrl ->
                    LibrusAuthenticationHttpResponse(302, "", "text/html", authorizationUrl.toString(), portalUrl)
                request.url == authorizationUrl ->
                    LibrusAuthenticationHttpResponse(200, "captcha helper library loaded", "text/html", null, authorizationUrl)
                request.method == "POST" ->
                    LibrusAuthenticationHttpResponse(200, "<div class='g-recaptcha'>", "text/html", null, apiLoginUrl)
                else -> throw AssertionError("Unexpected request")
            }
        }
        assertThrows(LibrusCaptchaRequiredException::class.java) {
            client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)
        }
        assertEquals(3, executor.requests.size)
    }

    private fun successfulLoginExecutor(jar: LibrusCookieJar, meStatus: Int = 200) =
        RecordingExecutor { request ->
            when {
                request.url == portalUrl ->
                    LibrusAuthenticationHttpResponse(302, "", "text/html", authorizationUrl.toString(), portalUrl)
                request.url == authorizationUrl ->
                    LibrusAuthenticationHttpResponse(200, "warmup", "text/html", null, authorizationUrl)
                request.method == "POST" ->
                    LibrusAuthenticationHttpResponse(200, """{"goTo":"/OAuth/Authorization/complete"}""", "application/json", null, apiLoginUrl)
                request.url.encodedPath == "/OAuth/Authorization/complete" -> {
                    jar.saveFromResponse(
                        portalAfterLoginUrl,
                        listOf(Cookie.Builder().name("oauth_token").value("fresh")
                            .hostOnlyDomain("synergia.librus.pl").path("/").secure().build()) + sessionCookies()
                    )
                    LibrusAuthenticationHttpResponse(200, "done", "text/html", null, request.url)
                }
                request.url == sessionValidationUrl ->
                    LibrusAuthenticationHttpResponse(meStatus, if (meStatus == 200) """{"Account":{}}""" else "unauthorized", "application/json", null, request.url)
                else -> throw AssertionError("Unexpected request")
            }
        }

    private fun client(jar: LibrusCookieJar, executor: RecordingExecutor) = LibrusLoginClient(
        requestFactory = loginRequestFactory(),
        transport = executor,
        cookieJar = jar
    )

    private fun loginRequestFactory(): ProtocolAuthenticationRequestFactory {
        val catalog = ProtocolCatalogValidator().validate(
            """
            {
              "catalogFormatVersion": "1.0",
              "protocolId": "librus-synergia",
              "protocolVersion": "1.0.0",
              "minimumEngineVersion": "1.0.0",
              "baseUrls": {"api": "https://api.librus.pl"},
              "security": {"httpsOnly": true},
              "endpoints": [
                {"id": "oauth-login", "method": "POST", "url": "https://api.librus.pl/OAuth/Authorization?client_id=46", "body": "application/x-www-form-urlencoded"}
              ],
              "compatibility": {"engineApiLevel": 1, "catalogExecutable": false, "arbitraryRemoteCode": false}
            }
            """.trimIndent()
        )
        val endpoints = ProtocolEndpointCatalog.from(catalog)
        return ProtocolAuthenticationRequestFactory(endpoints, ProtocolUrlResolver(catalog, endpoints))
    }

    private fun deviceCookie(): Cookie = Cookie.Builder()
        .name("DeviceCookie").value("synthetic-device")
        .hostOnlyDomain("api.librus.pl").path("/OAuth").secure()
        .expiresAt(System.currentTimeMillis() + 31_536_000_000L).build()

    private fun apiSessionCookies(): List<Cookie> = listOf(
        Cookie.Builder().name("DZIENNIKSID").value("api-session-a")
            .hostOnlyDomain("api.librus.pl").path("/OAuth").secure().build(),
        Cookie.Builder().name("SDZIENNIKSID").value("api-session-b")
            .hostOnlyDomain("api.librus.pl").path("/OAuth").secure().build()
    )

    private fun sessionCookies(): List<Cookie> = listOf(
        Cookie.Builder().name("DZIENNIKSID").value("synthetic-a")
            .hostOnlyDomain("synergia.librus.pl").path("/gateway").secure().build(),
        Cookie.Builder().name("SDZIENNIKSID").value("synthetic-b")
            .hostOnlyDomain("synergia.librus.pl").path("/gateway").secure().build()
    )

    private class RecordingExecutor(
        private val responder: (Request) -> LibrusAuthenticationHttpResponse
    ) : LibrusAuthenticationExecutor {
        val requests = mutableListOf<Request>()
        override fun execute(request: Request): LibrusAuthenticationHttpResponse {
            requests += request
            return responder(request)
        }
    }
}
