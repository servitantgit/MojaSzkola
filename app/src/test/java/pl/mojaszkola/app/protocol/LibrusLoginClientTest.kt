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
    private val apiUrl = "https://api.librus.pl/OAuth/Authorization?client_id=46".toHttpUrl()
    private val gatewayUrl = "https://synergia.librus.pl/gateway/".toHttpUrl()
    private val sessionValidationUrl = "https://synergia.librus.pl/gateway/api/2.0/Me".toHttpUrl()

    @Test
    fun executesFscOAuthSequenceAndReturnsOnlyAfterGatewayCookiesExist() {
        val jar = LibrusCookieJar()
        val executor = RecordingExecutor { request ->
            when {
                request.url.encodedPath == "/loguj/portalRodzina" -> {
                    assertEquals("GET", request.method)
                    assertEquals("https://portal.librus.pl/", request.header("Referer"))
                    LibrusAuthenticationHttpResponse(200, "portal", "text/html", null, request.url)
                }
                request.method == "POST" -> {
                    jar.saveFromResponse(apiUrl, sessionCookies())
                    LibrusAuthenticationHttpResponse(
                        200,
                        """{"goTo":"https://synergia.librus.pl/gateway/"}""",
                        "application/json",
                        null,
                        apiUrl
                    )
                }
                request.url == gatewayUrl -> {
                    assertEquals("GET", request.method)
                    assertEquals(0, request.headers.size)
                    LibrusAuthenticationHttpResponse(200, """{"status":"ok"}""", "application/json", null, gatewayUrl)
                }
                request.url.encodedPath == "/OAuth/Authorization/2FA" -> {
                    assertEquals("GET", request.method)
                    LibrusAuthenticationHttpResponse(200, "2fa complete", "text/html", null, request.url)
                }
                request.url.encodedPath == "/OAuth/Authorization/PerformLogin" ->
                    LibrusAuthenticationHttpResponse(200, "perform", "text/html", null, request.url)
                request.url.encodedPath == "/OAuth/Authorization/Grant" ->
                    LibrusAuthenticationHttpResponse(200, "grant", "text/html", null, request.url)
                else -> throw AssertionError("Unexpected request: ${request.method} ${request.url}")
            }
        }

        val result = client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)

        assertEquals(sessionValidationUrl, result.gatewayUrl)
        assertEquals(6, executor.requests.size)
        assertEquals("/loguj/portalRodzina", executor.requests.first().url.encodedPath)
        assertEquals("POST", executor.requests[1].method)
        assertTrue(executor.requests[1].header("X-Baner").orEmpty().contains("_"))
        assertEquals("/OAuth/Authorization/2FA", executor.requests[3].url.encodedPath)
        assertEquals("/OAuth/Authorization/PerformLogin", executor.requests[4].url.encodedPath)
        assertEquals("/OAuth/Authorization/Grant", executor.requests[5].url.encodedPath)
        assertFalse(executor.requests.last().headers.names().any {
            it.equals("Authorization", ignoreCase = true) ||
                it.equals("Cookie", ignoreCase = true)
        })
    }

    @Test
    fun doesNotFollowCredentialPostLocationBeforeTwoFactorAndPerformLogin() {
        val jar = LibrusCookieJar()
        val executor = RecordingExecutor { request ->
            when {
                request.url.encodedPath == "/loguj/portalRodzina" ->
                    LibrusAuthenticationHttpResponse(200, "portal", "text/html", null, request.url)
                request.method == "POST" -> {
                    jar.saveFromResponse(apiUrl, sessionCookies())
                    LibrusAuthenticationHttpResponse(
                        302,
                        "",
                        "text/html",
                        "https://synergia.librus.pl/gateway/",
                        apiUrl
                    )
                }
                request.url.encodedPath == "/OAuth/Authorization/2FA" ->
                    LibrusAuthenticationHttpResponse(200, "2fa", "text/html", null, request.url)
                request.url.encodedPath == "/OAuth/Authorization/PerformLogin" ->
                    LibrusAuthenticationHttpResponse(200, "perform", "text/html", null, request.url)
                request.url.encodedPath == "/OAuth/Authorization/Grant" ->
                    LibrusAuthenticationHttpResponse(200, "grant", "text/html", null, request.url)
                else -> throw AssertionError("Unexpected request: ${request.method} ${request.url}")
            }
        }

        client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)

        assertEquals(5, executor.requests.size)
        assertFalse(executor.requests.any { it.url.encodedPath == "/gateway/" })
        assertEquals("/OAuth/Authorization/2FA", executor.requests[2].url.encodedPath)
        assertEquals("/OAuth/Authorization/PerformLogin", executor.requests[3].url.encodedPath)
        assertEquals("/OAuth/Authorization/Grant", executor.requests[4].url.encodedPath)
    }

    @Test
    fun rejectsLoginWhenRequiredGatewaySessionCookiesAreMissing() {
        val jar = LibrusCookieJar()
        val executor = RecordingExecutor { request ->
            when {
                request.url.encodedPath == "/loguj/portalRodzina" ->
                    LibrusAuthenticationHttpResponse(200, "portal", "text/html", null, request.url)
                request.method == "POST" ->
                    LibrusAuthenticationHttpResponse(
                        200,
                        """{"goTo":"https://synergia.librus.pl/gateway/"}""",
                        "application/json",
                        null,
                        apiUrl
                    )
                request.url == gatewayUrl ->
                    LibrusAuthenticationHttpResponse(200, """{"status":"ok"}""", "application/json", null, gatewayUrl)
                else -> LibrusAuthenticationHttpResponse(200, "ok", "text/html", null, request.url)
            }
        }

        assertThrows(LibrusSessionNotEstablishedException::class.java) {
            client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)
        }
        assertEquals(6, executor.requests.size)
    }

    @Test
    fun doesNotAcceptCookiesFromAnEarlierLoginAttempt() {
        val jar = LibrusCookieJar()
        jar.saveFromResponse(apiUrl, sessionCookies())
        val executor = RecordingExecutor { request ->
            LibrusAuthenticationHttpResponse(200, null, null, null, request.url)
        }

        assertThrows(LibrusSessionNotEstablishedException::class.java) {
            client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)
        }
        assertEquals(0, jar.storedCookieCount())
    }

    @Test
    fun surfacesExplicitCredentialRejectionWithoutContinuingOAuthFlow() {
        val jar = LibrusCookieJar()
        val executor = RecordingExecutor { request ->
            if (request.url.encodedPath == "/loguj/portalRodzina") {
                LibrusAuthenticationHttpResponse(200, "portal", "text/html", null, request.url)
            } else {
                LibrusAuthenticationHttpResponse(
                    200,
                    """{"status":"error","errors":[{"message":"Invalid credentials"}]}""",
                    "application/json",
                    "https://synergia.librus.pl/gateway/",
                    apiUrl
                )
            }
        }

        val error = assertThrows(LibrusLoginRejectedException::class.java) {
            client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)
        }

        assertEquals("Invalid credentials", error.message)
        assertEquals(2, executor.requests.size)
    }

    @Test
    fun rejectsDestinationLoops() {
        val jar = LibrusCookieJar()
        val executor = RecordingExecutor { request ->
            when {
                request.url.encodedPath == "/loguj/portalRodzina" ->
                    LibrusAuthenticationHttpResponse(200, "portal", "text/html", null, request.url)
                request.method == "POST" ->
                    LibrusAuthenticationHttpResponse(
                        200,
                        """{"goTo":"https://synergia.librus.pl/gateway/"}""",
                        "application/json",
                        null,
                        apiUrl
                    )
                else ->
                    LibrusAuthenticationHttpResponse(
                        200,
                        """{"goTo":"$apiUrl"}""",
                        "application/json",
                        null,
                        gatewayUrl
                    )
            }
        }

        assertThrows(CatalogValidationException::class.java) {
            client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)
        }
        assertEquals(3, executor.requests.size)
    }

    @Test
    fun rejectsUnsuccessfulTwoFactorCompletion() {
        val jar = LibrusCookieJar()
        val executor = RecordingExecutor { request ->
            when {
                request.url.encodedPath == "/loguj/portalRodzina" ->
                    LibrusAuthenticationHttpResponse(200, "portal", "text/html", null, request.url)
                request.method == "POST" -> {
                    jar.saveFromResponse(apiUrl, sessionCookies())
                    LibrusAuthenticationHttpResponse(200, """{"status":"ok"}""", "application/json", null, apiUrl)
                }
                request.url.encodedPath == "/OAuth/Authorization/2FA" ->
                    LibrusAuthenticationHttpResponse(401, "unauthorized", "text/plain", null, request.url)
                else -> LibrusAuthenticationHttpResponse(200, "ok", "text/plain", null, request.url)
            }
        }

        assertThrows(LibrusSessionNotEstablishedException::class.java) {
            client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)
        }
        assertEquals(3, executor.requests.size)
    }

    @Test
    fun rejectsUnsuccessfulPerformLoginBeforeGrant() {
        val jar = LibrusCookieJar()
        val executor = RecordingExecutor { request ->
            when {
                request.url.encodedPath == "/loguj/portalRodzina" ->
                    LibrusAuthenticationHttpResponse(200, "portal", "text/html", null, request.url)
                request.method == "POST" -> {
                    jar.saveFromResponse(apiUrl, sessionCookies())
                    LibrusAuthenticationHttpResponse(200, """{"status":"ok"}""", "application/json", null, apiUrl)
                }
                request.url.encodedPath == "/OAuth/Authorization/PerformLogin" ->
                    LibrusAuthenticationHttpResponse(401, "unauthorized", "text/plain", null, request.url)
                else -> LibrusAuthenticationHttpResponse(200, "ok", "text/html", null, request.url)
            }
        }

        assertThrows(LibrusSessionNotEstablishedException::class.java) {
            client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)
        }
        assertFalse(executor.requests.any { it.url.encodedPath == "/OAuth/Authorization/Grant" })
    }

    private fun client(
        jar: LibrusCookieJar,
        executor: RecordingExecutor
    ): LibrusLoginClient = LibrusLoginClient(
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
                {
                  "id": "oauth-login",
                  "method": "POST",
                  "url": "https://api.librus.pl/OAuth/Authorization?client_id=46",
                  "body": "application/x-www-form-urlencoded"
                }
              ],
              "compatibility": {
                "engineApiLevel": 1,
                "catalogExecutable": false,
                "arbitraryRemoteCode": false
              }
            }
            """.trimIndent()
        )
        val endpoints = ProtocolEndpointCatalog.from(catalog)
        return ProtocolAuthenticationRequestFactory(
            endpoints,
            ProtocolUrlResolver(catalog, endpoints)
        )
    }

    private fun sessionCookies(): List<Cookie> = listOf(
        Cookie.Builder().name("DZIENNIKSID").value("synthetic-a")
            .domain("librus.pl").path("/gateway").secure().build(),
        Cookie.Builder().name("SDZIENNIKSID").value("synthetic-b")
            .domain("librus.pl").path("/gateway").secure().build()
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
