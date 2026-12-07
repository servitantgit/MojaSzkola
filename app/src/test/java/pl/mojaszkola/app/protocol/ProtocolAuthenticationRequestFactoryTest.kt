package pl.mojaszkola.app.protocol

import okhttp3.FormBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolAuthenticationRequestFactoryTest {
    private val validator = ProtocolCatalogValidator()

    @Test
    fun createsSeparateAuthorizationPageWarmupRequest() {
        val request = factory(catalogJson()).createAuthorizationWarmupRequest()
        assertEquals("GET", request.method)
        assertEquals("https://api.librus.pl/OAuth/Authorization?client_id=46", request.url.toString())
        assertEquals("text/html,application/xhtml+xml", request.header("Accept"))
        assertEquals("https://portal.librus.pl/", request.header("Referer"))
    }

    @Test
    fun createsOnlyTheExplicitLibrusLoginFormRequest() {
        val factory = factory(catalogJson())
        val request = factory.createLoginRequest("student@example.test", "synthetic password")

        assertEquals("POST", request.method)
        assertEquals(
            "https://api.librus.pl/OAuth/Authorization?client_id=46",
            request.url.toString()
        )
        assertEquals("application/x-www-form-urlencoded", request.body?.contentType().toString())
        assertEquals("application/json, text/javascript, */*; q=0.01", request.header("Accept"))
        assertEquals("XMLHttpRequest", request.header("X-Requested-With"))
        assertTrue(request.header("X-Baner").orEmpty().contains("_"))
        assertEquals(LibrusManualRedirectRequest, request.tag(LibrusManualRedirectRequest::class.java))
        assertEquals("https://api.librus.pl", request.header("Origin"))
        assertEquals(request.url.toString(), request.header("Referer"))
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
    fun createsPerformLoginAndGrantRequestsInProtocolOrder() {
        val factory = factory(catalogJson())
        val performLogin = factory.createPerformLoginRequest()
        val grant = factory.createGrantRequest()

        assertEquals("GET", performLogin.method)
        assertEquals(
            "https://api.librus.pl/OAuth/Authorization/PerformLogin?client_id=46",
            performLogin.url.toString()
        )
        assertEquals(
            "https://api.librus.pl/OAuth/Authorization/2FA?client_id=46",
            performLogin.header("Referer")
        )
        assertEquals("GET", grant.method)
        assertEquals(
            "https://api.librus.pl/OAuth/Authorization/Grant?client_id=46",
            grant.url.toString()
        )
        assertEquals(performLogin.url.toString(), grant.header("Referer"))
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
