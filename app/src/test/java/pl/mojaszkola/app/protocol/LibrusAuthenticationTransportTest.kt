package pl.mojaszkola.app.protocol

import java.io.IOException
import java.net.InetAddress
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LibrusAuthenticationTransportTest {
    private lateinit var server: MockWebServer
    private lateinit var transport: LibrusAuthenticationTransport
    private lateinit var cookieJar: TestPortMappingCookieJar
    private lateinit var baseClient: OkHttpClient

    @Before
    fun setUp() {
        val heldCertificate = HeldCertificate.Builder()
            .addSubjectAlternativeName("api.librus.pl")
            .addSubjectAlternativeName("synergia.librus.pl")
            .addSubjectAlternativeName("wiadomosci.librus.pl")
            .build()
        val serverCertificates = HandshakeCertificates.Builder()
            .heldCertificate(heldCertificate)
            .build()
        val clientCertificates = HandshakeCertificates.Builder()
            .addTrustedCertificate(heldCertificate.certificate)
            .build()

        server = MockWebServer()
        server.useHttps(serverCertificates.sslSocketFactory())
        server.start()

        cookieJar = TestPortMappingCookieJar(LibrusCookieJar())
        baseClient = OkHttpClient.Builder()
            .sslSocketFactory(clientCertificates.sslSocketFactory(), clientCertificates.trustManager)
            .dns(Dns { listOf(InetAddress.getByName("127.0.0.1")) })
            .addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                if (response.header("Set-Cookie")?.startsWith("DZIENNIKSID=") == true) {
                    cookieJar.saveSyntheticSessionCookie(chain.request().url)
                    response.newBuilder().removeHeader("Set-Cookie").build()
                } else {
                    response
                }
            }
            .addInterceptor { chain ->
                val request = chain.request()
                val testUrl = request.url.newBuilder()
                    .port(server.port)
                    .build()
                chain.proceed(request.newBuilder().url(testUrl).build())
            }
            .build()
        transport = LibrusAuthenticationTransport(
            cookieJar,
            LibrusRedirectResolver(),
            baseClient
        )
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun followsOAuthRedirectAsGetAndSendsMatchingSessionCookie() {
        server.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", "https://synergia.librus.pl/gateway/check")
                .addHeader(
                    "Set-Cookie",
                    "DZIENNIKSID=synthetic-session; Domain=librus.pl; Path=/gateway; Secure; HttpOnly"
                )
                .build()
        )
        server.enqueue(MockResponse(code = 200, body = "authenticated"))

        val response = transport.execute(oauthLoginRequest())

        val loginRequest = server.takeRequest()
        val gatewayRequest = server.takeRequest()
        assertEquals("POST", loginRequest.method)
        assertEquals("/OAuth/Authorization?client_id=46", loginRequest.target)
        assertEquals(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/146.0.0.0 Safari/537.36",
            loginRequest.headers["User-Agent"]
        )
        assertEquals("GET", gatewayRequest.method)
        assertEquals("/gateway/check", gatewayRequest.target)
        assertEquals("DZIENNIKSID=synthetic-session", gatewayRequest.headers["Cookie"])
        assertEquals(200, response.statusCode)
        assertEquals("authenticated", response.body)
        assertEquals("https://synergia.librus.pl/gateway/check", response.finalUrl.toString())
    }

    @Test
    fun returnsCredentialPostRedirectWithoutFollowingItWhenTaggedManual() {
        server.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", "https://synergia.librus.pl/gateway/")
                .build()
        )
        val request = Request.Builder()
            .url("https://api.librus.pl/OAuth/Authorization?client_id=46")
            .tag(LibrusManualRedirectRequest::class.java, LibrusManualRedirectRequest)
            .post(FormBody.Builder().add("action", "login").build())
            .build()

        val response = transport.execute(request)

        assertEquals(302, response.statusCode)
        assertEquals("https://synergia.librus.pl/gateway/", response.location)
        assertEquals(1, server.requestCount)
        assertEquals("POST", server.takeRequest().method)
    }

    @Test
    fun redirectDoesNotForwardCredentialHeadersToTheNextHost() {
        server.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", "https://synergia.librus.pl/gateway/next")
                .build()
        )
        server.enqueue(MockResponse(code = 200, body = "ok"))
        val request = Request.Builder()
            .url("https://api.librus.pl/OAuth/Authorization?client_id=46")
            .header("Origin", "https://api.librus.pl")
            .header("Referer", "https://api.librus.pl/OAuth/Authorization?client_id=46")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Accept-Language", "en-US,en;q=0.9")
            .tag(LibrusManualRedirectRequest::class.java, LibrusManualRedirectRequest)
            .post(FormBody.Builder().add("action", "login").build())
            .build()
        // The first request is intentionally manual. Follow its Location as a fresh GET.
        val first = transport.execute(request)
        assertEquals(302, first.statusCode)
        val redirectRequest = transport.createRedirectRequest(request, "https://synergia.librus.pl/gateway/next".toHttpUrl())
        transport.execute(redirectRequest)
        val firstRecorded = server.takeRequest()
        val next = server.takeRequest()
        assertEquals("POST", firstRecorded.method)
        assertEquals("GET", next.method)
        assertEquals(null, next.headers["Origin"])
        assertEquals(null, next.headers["Referer"])
        assertEquals(null, next.headers["X-Requested-With"])
        assertEquals("Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/146.0.0.0 Safari/537.36", next.headers["User-Agent"])
    }

    @Test
    fun configurableNullUserAgentUsesOkHttpDefault() {
        server.enqueue(MockResponse(code = 200, body = "ok"))
        val noExplicitUserAgent = LibrusAuthenticationTransport(
            cookieJar = cookieJar,
            redirectResolver = LibrusRedirectResolver(),
            baseClient = baseClient,
            userAgent = null
        )
        val request = Request.Builder()
            .url("https://api.librus.pl/2.0/Auth/TokenInfo")
            .build()

        noExplicitUserAgent.execute(request)

        assertEquals("okhttp/5.5.1", server.takeRequest().headers["User-Agent"])
    }

    @Test
    fun configurableUserAgentOverridesTheDefault() {
        server.enqueue(MockResponse(code = 200, body = "ok"))
        val configured = LibrusAuthenticationTransport(
            cookieJar = cookieJar,
            redirectResolver = LibrusRedirectResolver(),
            baseClient = baseClient,
            userAgent = "MojaSzkola-test-agent"
        )
        val request = Request.Builder()
            .url("https://api.librus.pl/2.0/Auth/TokenInfo")
            .build()

        configured.execute(request)

        assertEquals("MojaSzkola-test-agent", server.takeRequest().headers["User-Agent"])
    }

    @Test
    fun copiedCookiesAreAttachedToInboxRequestAndReportedWithoutValues() {
        val sourceUrl = "https://synergia.librus.pl/refreshToken".toHttpUrl()
        cookieJar.saveFromResponse(
            sourceUrl,
            listOf(
                Cookie.Builder().name("path-session").value("synthetic-path-value")
                    .hostOnlyDomain(sourceUrl.host).path("/gateway").secure().build(),
                Cookie.Builder().name("root-session").value("synthetic-root-value")
                    .hostOnlyDomain(sourceUrl.host).path("/").build()
            )
        )
        cookieJar.delegate.copyHost(sourceUrl.host, "wiadomosci.librus.pl")
        var exchange: LibrusHttpExchangeDiagnostic? = null
        val diagnosticTransport = LibrusAuthenticationTransport(
            cookieJar = cookieJar,
            redirectResolver = LibrusRedirectResolver(),
            baseClient = baseClient,
            onExchange = { exchange = it }
        )
        server.enqueue(MockResponse(code = 200, body = """{"data":[]}"""))
        val request = Request.Builder()
            .url("https://wiadomosci.librus.pl/api/inbox/messages?page=1&limit=80")
            .build()

        diagnosticTransport.execute(request)

        val recordedRequest = server.takeRequest()
        val cookieNames = recordedRequest.headers["Cookie"].orEmpty()
            .split(';')
            .mapNotNull { it.substringBefore('=').trim().takeIf(String::isNotEmpty) }
            .toSet()
        val diagnostic = checkNotNull(exchange)
        assertEquals(setOf("path-session", "root-session"), cookieNames)
        assertEquals(
            setOf("path-session", "root-session"),
            diagnostic.requestCookies.mapTo(mutableSetOf()) { it.name }
        )
        assertTrue(diagnostic.requestCookies.all { it.path == "/" })
        assertEquals(setOf(true, false), diagnostic.requestCookies.map { it.secure }.toSet())
    }

    @Test
    fun rejectsUntrustedRedirectBeforeMakingSecondRequest() {
        server.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", "https://example.com/steal")
                .build()
        )

        assertThrows(CatalogValidationException::class.java) {
            transport.execute(oauthLoginRequest())
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun rejectsRedirectChainLongerThanTenHops() {
        repeat(11) {
            server.enqueue(
                MockResponse.Builder()
                    .code(302)
                    .addHeader("Location", "https://api.librus.pl/redirect/$it")
                    .build()
            )
        }

        val request = Request.Builder()
            .url("https://api.librus.pl/start")
            .get()
            .build()

        assertThrows(CatalogValidationException::class.java) {
            transport.execute(request)
        }
        assertEquals(11, server.requestCount)
    }

    @Test
    fun rejectsOversizedAuthenticationResponse() {
        server.enqueue(
            MockResponse.Builder()
                .body("x".repeat(LibrusAuthenticationTransport.MAX_RESPONSE_BYTES + 1))
                .build()
        )

        assertThrows(IOException::class.java) {
            transport.execute(
                Request.Builder()
                    .url("https://api.librus.pl/start")
                    .get()
                    .build()
            )
        }
        assertNotNull(server.takeRequest())
    }

    @Test
    fun propagatesSessionSnapshotPersistenceFailure() {
        server.enqueue(MockResponse(code = 200, body = "ok"))
        val failingTransport = LibrusAuthenticationTransport(
            cookieJar,
            LibrusRedirectResolver(),
            baseClient,
            onResponse = { throw IllegalStateException("synthetic snapshot write failure") }
        )
        val request = Request.Builder()
            .url("https://api.librus.pl/start")
            .get()
            .build()

        assertThrows(IllegalStateException::class.java) {
            failingTransport.execute(request)
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun redirectRequestUsesGetAndPreservesSafeSessionHeadersWithoutFormBody() {
        val source = Request.Builder()
            .url("https://api.librus.pl/OAuth/Authorization?client_id=46")
            .header("Accept", "text/html,application/xhtml+xml")
            .header("Referer", "https://api.librus.pl/OAuth/Authorization?client_id=46")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("X-Baner", "synthetic-baner")
            .header("Content-Type", "application/x-www-form-urlencoded")
            .post(FormBody.Builder().add("action", "login").build())
            .build()

        val redirected = transport.createRedirectRequest(
            source,
            "https://synergia.librus.pl/gateway/".toHttpUrl()
        )

        assertEquals("GET", redirected.method)
        assertEquals(null, redirected.body)
        assertEquals("https://synergia.librus.pl/gateway/", redirected.url.toString())
        assertEquals(null, redirected.header("Accept"))
        assertEquals(null, redirected.header("Referer"))
        assertEquals(null, redirected.header("X-Requested-With"))
        assertEquals(null, redirected.header("Content-Type"))
    }

    @Test
    fun rejectsPostRequestsOutsideTheExplicitOAuthLoginEndpoint() {
        val request = Request.Builder()
            .url("https://api.librus.pl/other?client_id=46")
            .post(FormBody.Builder().add("field", "value").build())
            .build()

        assertThrows(CatalogValidationException::class.java) {
            transport.execute(request)
        }
    }


    @Test
    fun allowsOnlyTheTwoWiadomosciFormPostEndpointsWithCsrf() {
        server.enqueue(MockResponse(code = 200, body = "recipients"))
        server.enqueue(MockResponse(code = 200, body = "sent"))

        val recipientRequest = Request.Builder()
            .url("https://synergia.librus.pl/getRecipients")
            .header("Accept", "text/html,application/xhtml+xml,application/json")
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Referer", "https://synergia.librus.pl/wiadomosci/2/5")
            .header("requestkey", "csrf-recipient")
            .post(FormBody.Builder().add("typAdresata", "nauczyciel").build())
            .build()
        val sendRequest = Request.Builder()
            .url("https://synergia.librus.pl/wiadomosci/5")
            .header("Accept", "text/html,application/xhtml+xml")
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("Referer", "https://synergia.librus.pl/wiadomosci/2/5")
            .header("requestkey", "csrf-send")
            .post(FormBody.Builder().add("temat", "Test").build())
            .build()

        assertEquals(200, transport.execute(recipientRequest).statusCode)
        assertEquals(200, transport.execute(sendRequest).statusCode)
        val recipientRecorded = server.takeRequest()
        val sendRecorded = server.takeRequest()
        assertEquals("POST", recipientRecorded.method)
        assertEquals("/getRecipients", recipientRecorded.target)
        assertEquals("csrf-recipient", recipientRecorded.headers["requestkey"])
        assertEquals("POST", sendRecorded.method)
        assertEquals("/wiadomosci/5", sendRecorded.target)
        assertEquals("csrf-send", sendRecorded.headers["requestkey"])
    }

    @Test
    fun rejectsCredentialAndCookieHeadersBeforeNetworkAccess() {
        val request = Request.Builder()
            .url("https://api.librus.pl/OAuth/Authorization?client_id=46")
            .header("Authorization", "Bearer synthetic")
            .post(FormBody.Builder().add("action", "login").build())
            .build()

        assertThrows(CatalogValidationException::class.java) {
            transport.execute(request)
        }
    }

    @Test
    fun rejectsUntrustedInitialDestinationBeforeNetworkAccess() {
        val request = Request.Builder()
            .url("https://example.com/")
            .get()
            .build()

        assertThrows(CatalogValidationException::class.java) {
            transport.execute(request)
        }
    }

    private class TestPortMappingCookieJar(
        val delegate: LibrusCookieJar
    ) : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            delegate.saveFromResponse(url.newBuilder().port(443).build(), cookies)
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            delegate.loadForRequest(url.newBuilder().port(443).build())

        fun saveSyntheticSessionCookie(url: HttpUrl) {
            val cookie = Cookie.Builder()
                .name("DZIENNIKSID")
                .value("synthetic-session")
                .domain("librus.pl")
                .path("/gateway")
                .secure()
                .httpOnly()
                .build()
            saveFromResponse(url, listOf(cookie))
        }
    }

    private fun oauthLoginRequest() = Request.Builder()
        .url("https://api.librus.pl/OAuth/Authorization?client_id=46")
        .header("Accept", "*/*")
        .header("Accept-Language", "en-US,en;q=0.9,pl;q=0.8")
        .header("Cache-Control", "no-cache")
        .header("Origin", "https://api.librus.pl")
        .header("Pragma", "no-cache")
        .header("Referer", "https://api.librus.pl/OAuth/Authorization?client_id=46")
        .header("Sec-Fetch-Dest", "empty")
        .header("Sec-Fetch-Mode", "cors")
        .header("Sec-Fetch-Site", "same-origin")
        .header("X-Requested-With", "XMLHttpRequest")
        .post(
            FormBody.Builder()
                .add("action", "login")
                .add("login", "synthetic-user")
                .add("pass", "synthetic-password")
                .build()
        )
        .build()
}
