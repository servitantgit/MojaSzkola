package pl.mojaszkola.app.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class LibrusLoginResponseParserTest {
    private val parser = LibrusLoginResponseParser()

    @Test
    fun resolvesAbsolutePathGoToAgainstScopedOAuthUrl() {
        val result = parser.parse("""{"goTo":"/OAuth/Authorization/2FA?client_id=46"}""", null)
        assertEquals(
            "https://api.librus.pl/OAuth/Authorization/2FA?client_id=46",
            result.destination.toString()
        )
    }

    @Test
    fun resolvesQueryOnlyGoToAgainstScopedOAuthAuthorizationUrl() {
        val result = parser.parse("""{"goTo":"?code=synthetic-code"}""", null)
        assertEquals(
            "https://api.librus.pl/OAuth/Authorization?code=synthetic-code",
            result.destination.toString()
        )
    }

    @Test
    fun prefersGoToOverLocationHeader() {
        val result = parser.parse(
            """{"goTo":"https://synergia.librus.pl/loguj/portalRodzina"}""",
            "https://api.librus.pl/ignored"
        )
        assertEquals("synergia.librus.pl", result.destination?.host)
        assertEquals("/loguj/portalRodzina", result.destination?.encodedPath)
    }

    @Test
    fun usesLocationWhenResponseHasNoGoTo() {
        val result = parser.parse("{}", "/OAuth/Authorization/2FA")
        assertEquals(
            "https://api.librus.pl/OAuth/Authorization/2FA",
            result.destination.toString()
        )
    }

    @Test
    fun toleratesNonJsonBodyAndMissingDestination() {
        assertEquals(
            "https://api.librus.pl/next",
            parser.parse("not-json", "/next").destination.toString()
        )
        assertNull(parser.parse(null, null).destination)
    }

    @Test
    fun rejectsUntrustedGoToAndLocationTargets() {
        assertThrows(CatalogValidationException::class.java) {
            parser.parse("""{"goTo":"https://example.com/"}""", null)
        }
        assertThrows(CatalogValidationException::class.java) {
            parser.parse("{}", "http://api.librus.pl/next")
        }
    }

    @Test
    fun reportsExplicitLoginRejection() {
        val error = assertThrows(LibrusLoginRejectedException::class.java) {
            parser.parse(
                """{"status":"error","errors":[{"message":"Invalid credentials"}]}""",
                "/next"
            )
        }
        assertEquals("Invalid credentials", error.message)
    }

    @Test
    fun usesFallbackMessageWhenLoginErrorHasNoDetails() {
        val error = assertThrows(LibrusLoginRejectedException::class.java) {
            parser.parse("""{"status":"error","errors":[]}""", null)
        }
        assertEquals("Librus rejected the login request", error.message)
    }
}
