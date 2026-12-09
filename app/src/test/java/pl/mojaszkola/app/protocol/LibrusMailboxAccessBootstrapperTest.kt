package pl.mojaszkola.app.protocol

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrusMailboxAccessBootstrapperTest {
    private val catalog = ProtocolCatalogValidator().validate(
        """
        {
          "catalogFormatVersion":"1.0",
          "protocolId":"librus-synergia",
          "protocolVersion":"1.0.0",
          "minimumEngineVersion":"1.0.0",
          "baseUrls":{"gateway":"https://synergia.librus.pl/gateway/api/2.0"},
          "security":{"httpsOnly":true},
          "endpoints":[
            {"id":"me","method":"GET","baseUrlId":"gateway","path":"/Me"},
            {"id":"class","method":"GET","baseUrlId":"gateway","path":"/Classes"},
            {"id":"timetables","method":"GET","baseUrlId":"gateway","path":"/Timetables","query":{"weekStart":"YYYY-MM-DD"}},
            {"id":"grades-standard","method":"GET","baseUrlId":"gateway","path":"/Grades"},
            {"id":"homework-assignments","method":"GET","baseUrlId":"gateway","path":"/HomeWorkAssignments"}
          ],
          "compatibility":{"engineApiLevel":1,"catalogExecutable":false,"arbitraryRemoteCode":false}
        }
        """.trimIndent()
    )
    private val endpoints = ProtocolEndpointCatalog.from(catalog)
    private val factory = ProtocolRequestFactory(endpoints, ProtocolUrlResolver(catalog, endpoints))

    @Test
    fun performsExactlyFiveReadOnlyRequestsForTheCurrentWeek() {
        val requests = mutableListOf<String>()
        val executor = LibrusAuthenticationExecutor { request ->
            requests += "${request.method} ${request.url}"
            LibrusAuthenticationHttpResponse(200, "{}", "application/json", null, request.url)
        }
        val bootstrapper = LibrusMailboxAccessBootstrapper(
            factory,
            executor,
            currentDate = { LocalDate.parse("2026-12-09") }
        )

        assertTrue(bootstrapper.run())
        assertEquals(
            listOf(
                "GET https://synergia.librus.pl/gateway/api/2.0/Me",
                "GET https://synergia.librus.pl/gateway/api/2.0/Classes",
                "GET https://synergia.librus.pl/gateway/api/2.0/Timetables?weekStart=2026-12-07",
                "GET https://synergia.librus.pl/gateway/api/2.0/Grades",
                "GET https://synergia.librus.pl/gateway/api/2.0/HomeWorkAssignments"
            ),
            requests
        )
    }

    @Test
    fun doesNotTreatHtmlOrUnauthorizedResponsesAsSuccessfulBootstrap() {
        var call = 0
        val executor = LibrusAuthenticationExecutor { request ->
            call++
            val response = if (call == 3) {
                LibrusAuthenticationHttpResponse(200, "<html>login</html>", "text/html", null, request.url)
            } else {
                LibrusAuthenticationHttpResponse(200, "{}", "application/json", null, request.url)
            }
            response
        }
        val htmlBootstrapper = LibrusMailboxAccessBootstrapper(
            factory, executor, currentDate = { LocalDate.parse("2026-12-09") }
        )
        assertFalse(htmlBootstrapper.run())

        val unauthorized = LibrusMailboxAccessBootstrapper(
            factory,
            LibrusAuthenticationExecutor { request ->
                LibrusAuthenticationHttpResponse(401, "{}", "application/json", null, request.url)
            },
            currentDate = { LocalDate.parse("2026-12-09") }
        )
        assertFalse(unauthorized.run())
    }
}
