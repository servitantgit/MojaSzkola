package pl.mojaszkola.app.protocol

import java.io.IOException
import java.net.InetAddress
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class LibrusMailboxTransportTest {
    private lateinit var server: MockWebServer
    private lateinit var transport: LibrusMailboxTransport
    private lateinit var baseClient: OkHttpClient
    private lateinit var cookieJar: PortMappingCookieJar

    @Before
    fun setUp() {
        val certificate = HeldCertificate.Builder()
            .addSubjectAlternativeName("wiadomosci.librus.pl")
            .addSubjectAlternativeName("synergia.librus.pl")
            .addSubjectAlternativeName("api.librus.pl")
            .build()
        val serverCertificates = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientCertificates = HandshakeCertificates.Builder()
            .addTrustedCertificate(certificate.certificate)
            .build()
        server = MockWebServer().apply {
            useHttps(serverCertificates.sslSocketFactory())
            start()
        }
        cookieJar = PortMappingCookieJar(LibrusCookieJar())
        baseClient = OkHttpClient.Builder()
            .sslSocketFactory(clientCertificates.sslSocketFactory(), clientCertificates.trustManager)
            .dns(Dns { listOf(InetAddress.getByName("127.0.0.1")) })
            .addInterceptor { chain ->
                val request = chain.request()
                chain.proceed(request.newBuilder().url(request.url.newBuilder().port(server.port).build()).build())
            }
            .build()
        transport = LibrusMailboxTransport(cookieJar, LibrusRedirectResolver(), baseClient)
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun allowsMailboxReadAndPreservesFinalResponse() {
        server.enqueue(MockResponse(code = 200, body = """{"data":[]}"""))
        val request = Request.Builder()
            .url("https://wiadomosci.librus.pl/api/inbox/messages?page=1&limit=20&sort=date%3ADESC")
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", "https://wiadomosci.librus.pl/nowy/inbox")
            .get()
            .build()

        val response = transport.execute(request)

        assertEquals(200, response.statusCode)
        assertEquals("""{"data":[]}""", response.body)
        assertEquals("GET", server.takeRequest().method)
    }

    @Test
    fun permitsOnlyComposeFormPostToLegacyMailboxSubmitRoute() {
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "/wiadomosci/5").build())
        server.enqueue(MockResponse(code = 200, body = "sent"))

        val response = transport.execute(composeRequest())

        val post = server.takeRequest()
        val redirect = server.takeRequest()
        assertEquals("POST", post.method)
        assertEquals("/wiadomosci/5", post.target)
        assertEquals("GET", redirect.method)
        assertEquals("/wiadomosci/5", redirect.target)
        assertEquals("sent", response.body)
    }

    @Test
    fun follows307AsGetAndPreservesReferenceSessionHeaders() {
        server.enqueue(MockResponse.Builder().code(307).addHeader("Location", "/wiadomosci/5").build())
        server.enqueue(MockResponse(code = 200, body = "sent"))

        val request = composeRequest().newBuilder()
            .header("X-Requested-With", "XMLHttpRequest")
            .header("requestkey", "synthetic-csrf")
            .build()
        val response = transport.execute(request)

        val post = server.takeRequest()
        val redirect = server.takeRequest()
        assertEquals("POST", post.method)
        assertEquals("GET", redirect.method)
        assertEquals("/wiadomosci/5", redirect.target)
        assertEquals("https://synergia.librus.pl/wiadomosci/2/5", redirect.getHeader("Referer"))
        assertEquals("XMLHttpRequest", redirect.getHeader("X-Requested-With"))
        assertEquals("synthetic-csrf", redirect.getHeader("requestkey"))
        assertEquals(null, redirect.getHeader("Content-Type"))
        assertEquals("sent", response.body)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun rejectsPostToAnyOtherRouteBeforeNetworkAccess() {
        val request = composeRequest().newBuilder()
            .url("https://synergia.librus.pl/wiadomosci/6")
            .build()

        assertThrows(CatalogValidationException::class.java) { transport.execute(request) }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun permitsRecipientLookupPostOnlyWithExpectedFormAndReferer() {
        server.enqueue(MockResponse(code = 200, body = "<select></select>"))
        val request = Request.Builder()
            .url("https://synergia.librus.pl/getRecipients")
            .header("Accept", "text/html,application/xhtml+xml,application/json")
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Referer", "https://synergia.librus.pl/wiadomosci/2/5")
            .post(
                FormBody.Builder()
                    .add("poprzednia", "5")
                    .add("tabZaznaczonych", "")
                    .add("czyWirtualneKlasy", "false")
                    .add("idGrupy", "0")
                    .build()
            )
            .build()

        assertEquals(200, transport.execute(request).statusCode)
        assertEquals("POST", server.takeRequest().method)
    }

    @Test
    fun rejectsIncompleteComposeFormBeforeNetworkAccess() {
        val request = Request.Builder()
            .url("https://synergia.librus.pl/wiadomosci/5")
            .header("Accept", "text/html")
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("Referer", "https://synergia.librus.pl/wiadomosci/2/5")
            .post(FormBody.Builder().add("temat", "Topic").add("tresc", "Body").build())
            .build()

        assertThrows(CatalogValidationException::class.java) { transport.execute(request) }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun permitsOnlySelectedRootSynergiaMessageCollectionOnApiHost() {
        server.enqueue(MockResponse(code = 200, body = """{"data":[]}"""))
        val request = Request.Builder()
            .url("https://api.librus.pl/2.0/Messages?page=1&limit=80")
            .header("Accept", "application/json")
            .get()
            .build()

        assertEquals(200, transport.execute(request).statusCode)
        assertEquals("/2.0/Messages?page=1&limit=80", server.takeRequest().target)

        val disallowed = Request.Builder()
            .url("https://api.librus.pl/2.0/Users")
            .get()
            .build()
        assertThrows(CatalogValidationException::class.java) { transport.execute(disallowed) }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun permitsGatewayRootMessageCollectionAndDetailOnly() {
        server.enqueue(MockResponse(code = 200, body = """{"data":[]}"""))
        server.enqueue(MockResponse(code = 200, body = """{"data":{}}"""))
        val list = Request.Builder()
            .url("https://synergia.librus.pl/gateway/api/2.0/Messages?page=1&limit=80")
            .header("Accept", "application/json")
            .get()
            .build()
        assertEquals(200, transport.execute(list).statusCode)
        val detail = Request.Builder()
            .url("https://synergia.librus.pl/gateway/api/2.0/Messages/123456")
            .header("Accept", "application/json")
            .get()
            .build()
        assertEquals(200, transport.execute(detail).statusCode)
        assertEquals(2, server.requestCount)

        listOf("Users", "Messages/abc", "Messages/0").forEach { tail ->
            val disallowed = Request.Builder()
                .url("https://synergia.librus.pl/gateway/api/2.0/$tail")
                .get()
                .build()
            assertThrows(CatalogValidationException::class.java) { transport.execute(disallowed) }
        }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun rejectsUntrustedHostsAndArbitraryHeaders() {
        val untrusted = Request.Builder().url("https://example.com/api/inbox/messages").get().build()
        assertThrows(CatalogValidationException::class.java) { transport.execute(untrusted) }

        val credentialHeader = Request.Builder()
            .url("https://wiadomosci.librus.pl/api/me")
            .header("Authorization", "Bearer synthetic")
            .get()
            .build()
        assertThrows(CatalogValidationException::class.java) { transport.execute(credentialHeader) }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun rejectsUnapprovedSynergiaReadPaths() {
        val request = Request.Builder().url("https://synergia.librus.pl/Me").get().build()
        assertThrows(CatalogValidationException::class.java) { transport.execute(request) }
        assertEquals(0, server.requestCount)
    }

    private fun composeRequest() = Request.Builder()
        .url("https://synergia.librus.pl/wiadomosci/5")
        .header("Accept", "text/html,application/xhtml+xml")
        .header("Content-Type", "application/x-www-form-urlencoded")
        .header("Referer", "https://synergia.librus.pl/wiadomosci/2/5")
        .post(
            FormBody.Builder()
                .add("DoKogo[]", "123")
                .add("temat", "Synthetic topic")
                .add("tresc", "Synthetic body")
                .add("wyslij", "Wyślij")
                .build()
        )
        .build()

    private class PortMappingCookieJar(private val delegate: LibrusCookieJar) : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            delegate.saveFromResponse(url.newBuilder().port(443).build(), cookies)
        }
        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            delegate.loadForRequest(url.newBuilder().port(443).build())
    }
}
