package pl.mojaszkola.app.protocol

import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolAuthenticationRequestFactoryTest {
    private val validator = ProtocolCatalogValidator()

    @Test
    fun createsManualPortalWarmupWithoutInventedQueryParameters() {
        val request = factory(catalogJson()).createPortalWarmupRequest()
        assertEquals("GET", request.method)
        assertEquals("https://synergia.librus.pl/loguj/portalRodzina", request.url.toString())
        assertEquals(LibrusManualRedirectRequest, request.tag(LibrusManualRedirectRequest::class.java))
    }

    @Test
    fun createsManualAuthorizationWarmupFromPortalLocation() {
        val authorizationUrl = "https://api.librus.pl/OAuth/Authorization?client_id=46&response_type=code&scope=mydata&state=synthetic".toHttpUrl()
        val request = factory(catalogJson()).createAuthorizationWarmupRequest(authorizationUrl)
        assertEquals("GET", request.method)
        assertEquals(authorizationUrl, request.url)
        assertEquals(LibrusManualRedirectRequest, request.tag(LibrusManualRedirectRequest::class.java))
    }

    @Test
    fun rejectsAuthorizationWarmupOutsideTheCurrentContract() {
        val factory = factory(catalogJson())
        assertThrows(CatalogValidationException::class.java) {
            factory.createAuthorizationWarmupRequest(
                "https://example.com/OAuth/Authorization?client_id=46&response_type=code&scope=mydata".toHttpUrl()
            )
        }
        assertThrows(CatalogValidationException::class.java) {
            factory.createAuthorizationWarmupRequest(
                "https://api.librus.pl/OAuth/Authorization?client_id=28&response_type=code&scope=mydata".toHttpUrl()
            )
        }
    }

    @Test
    fun createsLoginFormWithTheCurrentBrowserXhrHeaders() {
        val request = factory(catalogJson()).createLoginRequest("student@example.test", "synthetic password")

        assertEquals("POST", request.method)
        assertEquals(
            "https://api.librus.pl/OAuth/Authorization?client_id=46",
            request.url.toString()
        )
        assertEquals("application/x-www-form-urlencoded", request.body?.contentType().toString())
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
        assertNull(request.header("X-Baner"))
        assertEquals(LibrusManualRedirectRequest, request.tag(LibrusManualRedirectRequest::class.java))
        assertNull(request.header("Authorization"))
        assertNull(request.header("Cookie"))
        assertNull(request.header("Proxy-Authorization"))

        val body = request.body as FormBody
        val fields = (0 until body.size).associate { body.encodedName(it) to body.value(it) }
        assertEquals(
            mapOf(
                "action" to "login",
                "login" to "student@example.test",
                "pass" to "synthetic password"
            ),
            fields
        )
    }

    @Test
    fun encodesCredentialsAsFormValues() {
        val request = factory(catalogJson()).createLoginRequest("user+test@example.test", "p&ss=word")
        val body = request.body as FormBody

        assertEquals("user+test@example.test", body.value(1))
        assertEquals("p&ss=word", body.value(2))
        assertFalse(body.encodedValue(2).contains("&"))
        assertFalse(body.encodedValue(2).contains("="))
    }

    @Test
    fun rejectsEmptyCredentials() {
        val factory = factory(catalogJson())
        assertThrows(CatalogValidationException::class.java) {
            factory.createLoginRequest("", "password")
        }
        assertThrows(CatalogValidationException::class.java) {
            factory.createLoginRequest("student", "")
        }
    }

    @Test
    fun rejectsCatalogLoginEndpointWithUnexpectedDestination() {
        val altered = catalogJson().replace(
            "https://api.librus.pl/OAuth/Authorization?client_id=46",
            "https://synergia.librus.pl/OAuth/Authorization?client_id=46"
        )
        assertThrows(CatalogValidationException::class.java) {
            factory(altered).createLoginRequest("student", "password")
        }
    }

    private fun factory(json: String): ProtocolAuthenticationRequestFactory {
        val catalog = validator.validate(json)
        val endpoints = ProtocolEndpointCatalog.from(catalog)
        return ProtocolAuthenticationRequestFactory(
            endpoints,
            ProtocolUrlResolver(catalog, endpoints)
        )
    }

    private fun catalogJson(): String = """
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
}
