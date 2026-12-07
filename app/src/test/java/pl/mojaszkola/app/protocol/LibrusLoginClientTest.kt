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
    fun executesCompleteOAuthAndSynergiaActivationSequence() {
        val jar = LibrusCookieJar()
        val executor = RecordingExecutor { request ->
            when {
                request.url.encodedPath == "/loguj/portalRodzina" ->
                    LibrusAuthenticationHttpResponse(200, "portal", "text/html", null, request.url)
                request.url.encodedPath == "/OAuth/Authorization" && request.method == "GET" ->
                    LibrusAuthenticationHttpResponse(200, "authorization form", "text/html", null, request.url)
                request.method == "POST" -> {
                    jar.saveFromResponse(apiUrl, sessionCookies())
                    LibrusAuthenticationHttpResponse(200, """{"goTo":"https://synergia.librus.pl/gateway/"}""", "application/json", null, apiUrl)
                }
                request.url == gatewayUrl ->
                    LibrusAuthenticationHttpResponse(200, """{"status":"ok"}""", "application/json", null, gatewayUrl)
                request.url.encodedPath == "/OAuth/Authorization/2FA" ->
                    LibrusAuthenticationHttpResponse(200, "2fa", "text/html", null, request.url)
                request.url.encodedPath == "/OAuth/Authorization/PerformLogin" ->
                    LibrusAuthenticationHttpResponse(200, "perform", "text/html", null, request.url)
                request.url.encodedPath == "/OAuth/Authorization/Grant" ->
                    LibrusAuthenticationHttpResponse(200, "grant", "text/html", null, request.url)
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    LibrusAuthenticationHttpResponse(200, """{"UserIdentifier":"student-123"}""", "application/json", null, request.url)
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-123") ->
                    LibrusAuthenticationHttpResponse(200, """{"UserIdentifier":"student-123"}""", "application/json", null, request.url)
                request.url == sessionValidationUrl ->
                    LibrusAuthenticationHttpResponse(200, """{"Account":{"Id":123}}""", "application/json", null, request.url)
                else -> throw AssertionError("Unexpected request: ${request.method} ${request.url}")
            }
        }

        val result = client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)

        assertEquals(sessionValidationUrl, result.gatewayUrl)
        assertEquals(10, executor.requests.size)
        assertEquals("/loguj/portalRodzina", executor.requests[0].url.encodedPath)
        assertEquals("GET", executor.requests[1].method)
        assertEquals("POST", executor.requests[2].method)
        assertTrue(executor.requests[2].header("X-Baner").orEmpty().contains("_"))
        assertEquals("/gateway/", executor.requests[3].url.encodedPath)
        assertEquals("/OAuth/Authorization/2FA", executor.requests[4].url.encodedPath)
        assertEquals("/OAuth/Authorization/PerformLogin", executor.requests[5].url.encodedPath)
        assertEquals("/OAuth/Authorization/Grant", executor.requests[6].url.encodedPath)
        assertEquals("/gateway/api/2.0/Auth/TokenInfo", executor.requests[7].url.encodedPath)
        assertEquals("/gateway/api/2.0/Auth/UserInfo/student-123", executor.requests[8].url.encodedPath)
        assertEquals("/gateway/api/2.0/Me", executor.requests[9].url.encodedPath)
        assertFalse(executor.requests[6].headers.names().any {
            it.equals("Authorization", ignoreCase = true) || it.equals("Cookie", ignoreCase = true)
        })
    }

    @Test
    fun followsManualCredentialPostLocationAsGetBeforeCompletingOAuth() {
        val jar = LibrusCookieJar()
        val executor = RecordingExecutor { request ->
            when {
                request.url.encodedPath == "/loguj/portalRodzina" ->
                    LibrusAuthenticationHttpResponse(200, "portal", "text/html", null, request.url)
                request.url.encodedPath == "/OAuth/Authorization" && request.method == "GET" ->
                    LibrusAuthenticationHttpResponse(200, "authorization form", "text/html", null, request.url)
                request.method == "POST" -> {
                    jar.saveFromResponse(apiUrl, sessionCookies())
                    LibrusAuthenticationHttpResponse(302, "", "text/html", "https://synergia.librus.pl/gateway/", apiUrl)
                }
                request.url.encodedPath == "/gateway/" ->
                    LibrusAuthenticationHttpResponse(200, """{"status":"ok"}""", "application/json", null, request.url)
                request.url.encodedPath == "/OAuth/Authorization/2FA" ->
                    LibrusAuthenticationHttpResponse(200, "2fa", "text/html", null, request.url)
                request.url.encodedPath == "/OAuth/Authorization/PerformLogin" ->
                    LibrusAuthenticationHttpResponse(200, "perform", "text/html", null, request.url)
                request.url.encodedPath == "/OAuth/Authorization/Grant" ->
                    LibrusAuthenticationHttpResponse(200, "grant", "text/html", null, request.url)
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    LibrusAuthenticationHttpResponse(200, """{"UserIdentifier":"student-123"}""", "application/json", null, request.url)
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-123") ->
                    LibrusAuthenticationHttpResponse(200, """{"UserIdentifier":"student-123"}""", "application/json", null, request.url)
                request.url == sessionValidationUrl ->
                    LibrusAuthenticationHttpResponse(200, """{"Account":{}}""", "application/json", null, request.url)
                else -> throw AssertionError("Unexpected request: ${request.method} ${request.url}")
            }
        }

        client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)

        assertEquals(10, executor.requests.size)
        assertEquals("POST", executor.requests[2].method)
        assertEquals("/gateway/", executor.requests[3].url.encodedPath)
        assertEquals("GET", executor.requests[3].method)
        assertEquals("/OAuth/Authorization/2FA", executor.requests[4].url.encodedPath)
        assertEquals("/OAuth/Authorization/PerformLogin", executor.requests[5].url.encodedPath)
        assertEquals("/OAuth/Authorization/Grant", executor.requests[6].url.encodedPath)
        assertEquals("/gateway/api/2.0/Auth/TokenInfo", executor.requests[7].url.encodedPath)
    }

    @Test
    fun rejectsLoginWhenGrantFailsInsteadOfIgnoringTheFailure() {
        val jar = LibrusCookieJar()
        val executor = RecordingExecutor { request ->
            when {
                request.url.encodedPath == "/OAuth/Authorization/Grant" ->
                    LibrusAuthenticationHttpResponse(401, "unauthorized", "text/plain", null, request.url)
                request.method == "POST" -> {
                    jar.saveFromResponse(apiUrl, sessionCookies())
                    LibrusAuthenticationHttpResponse(200, """{"status":"ok"}""", "application/json", null, apiUrl)
                }
                else -> LibrusAuthenticationHttpResponse(200, "warmup", "text/html", null, request.url)
            }
        }

        val error = assertThrows(LibrusSessionNotEstablishedException::class.java) {
            client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)
        }
        assertEquals(401, error.lastStatusCode)
        assertFalse(executor.requests.any { it.url.encodedPath.endsWith("/Auth/TokenInfo") })
    }

    @Test
    fun rejectsLoginWhenRequiredGatewaySessionCookiesAreMissing() {
        val executor = RecordingExecutor { request ->
            when {
                request.url.encodedPath.endsWith("/Auth/TokenInfo") ->
                    LibrusAuthenticationHttpResponse(200, """{"UserIdentifier":"student-123"}""", "application/json", null, request.url)
                request.url.encodedPath.endsWith("/Auth/UserInfo/student-123") ->
                    LibrusAuthenticationHttpResponse(200, """{"UserIdentifier":"student-123"}""", "application/json", null, request.url)
                request.url.encodedPath.endsWith("/Me") ->
                    LibrusAuthenticationHttpResponse(200, """{"Account":{}}""", "application/json", null, request.url)
                else -> LibrusAuthenticationHttpResponse(200, "ok", "text/html", null, request.url)
            }
        }
        assertThrows(LibrusSessionNotEstablishedException::class.java) {
            client(LibrusCookieJar(), executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)
        }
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
            if (request.method == "POST") {
                LibrusAuthenticationHttpResponse(200, """{"status":"error","errors":[{"message":"Invalid credentials"}]}""", "application/json", null, apiUrl)
            } else {
                LibrusAuthenticationHttpResponse(200, "warmup", "text/html", null, request.url)
            }
        }
        val error = assertThrows(LibrusLoginRejectedException::class.java) {
            client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)
        }
        assertEquals("Invalid credentials", error.message)
        assertEquals(3, executor.requests.size)
    }

    @Test
    fun rejectsDestinationLoops() {
        val jar = LibrusCookieJar()
        val executor = RecordingExecutor { request ->
            when {
                request.method == "POST" ->
                    LibrusAuthenticationHttpResponse(200, """{"goTo":"https://synergia.librus.pl/gateway/"}""", "application/json", null, apiUrl)
                request.url.encodedPath == "/gateway/" ->
                    LibrusAuthenticationHttpResponse(200, """{"goTo":"$apiUrl"}""", "application/json", null, gatewayUrl)
                else -> LibrusAuthenticationHttpResponse(200, "warmup", "text/html", null, request.url)
            }
        }
        assertThrows(CatalogValidationException::class.java) {
            client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)
        }
        assertEquals(4, executor.requests.size)
    }

    @Test
    fun rejectsUnsuccessfulTwoFactorCompletion() {
        val jar = LibrusCookieJar()
        val executor = RecordingExecutor { request ->
            if (request.url.encodedPath == "/OAuth/Authorization/2FA") {
                LibrusAuthenticationHttpResponse(401, "unauthorized", "text/plain", null, request.url)
            } else LibrusAuthenticationHttpResponse(200, "warmup", "text/html", null, request.url)
        }
        assertThrows(LibrusSessionNotEstablishedException::class.java) {
            client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)
        }
        assertEquals(4, executor.requests.size)
    }

    @Test
    fun rejectsUnsuccessfulPerformLoginBeforeGrant() {
        val jar = LibrusCookieJar()
        val executor = RecordingExecutor { request ->
            if (request.url.encodedPath == "/OAuth/Authorization/PerformLogin") {
                LibrusAuthenticationHttpResponse(401, "unauthorized", "text/plain", null, request.url)
            } else LibrusAuthenticationHttpResponse(200, "warmup", "text/html", null, request.url)
        }
        assertThrows(LibrusSessionNotEstablishedException::class.java) {
            client(jar, executor).login("synthetic-user", "synthetic-password", sessionValidationUrl)
        }
        assertFalse(executor.requests.any { it.url.encodedPath == "/OAuth/Authorization/Grant" })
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

    private fun sessionCookies(): List<Cookie> = listOf(
        Cookie.Builder().name("DZIENNIKSID").value("synthetic-a").domain("librus.pl").path("/gateway").secure().build(),
        Cookie.Builder().name("SDZIENNIKSID").value("synthetic-b").domain("librus.pl").path("/gateway").secure().build()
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
