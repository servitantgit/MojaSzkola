package pl.mojaszkola.app.protocol

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrusSchoolNoticesRepositoryTest {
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
            {"id":"school-notices","method":"GET","baseUrlId":"gateway","path":"/SchoolNotices"}
          ],
          "compatibility":{"engineApiLevel":1,"catalogExecutable":false,"arbitraryRemoteCode":false}
        }
        """.trimIndent()
    )
    private val endpoints = ProtocolEndpointCatalog.from(catalog)
    private val factory = ProtocolRequestFactory(endpoints, ProtocolUrlResolver(catalog, endpoints))

    private fun repository(
        status: Int = 200,
        body: String? = """{"SchoolNotices":[]}""",
        contentType: String? = "application/json",
        failure: IOException? = null,
        cache: FakeCache = FakeCache()
    ) = LibrusSchoolNoticesRepository(factory, LibrusAuthenticationExecutor { request ->
        assertEquals("/gateway/api/2.0/SchoolNotices", request.url.encodedPath)
        failure?.let { throw it }
        LibrusAuthenticationHttpResponse(status, body, contentType, null, request.url)
    }, cache)

    @Test fun parsesNoticeFieldsWithoutMarkingThemRead() {
        val cache = FakeCache()
        val result = repository(
            body = """{"SchoolNotices":[
                {"Id":"LID-NBOARD-NOTICE-17","Subject":"Class meeting","Content":"Meeting on Friday",
                 "CreationDate":"2026-12-01T10:00:00","StartDate":"2026-12-02","EndDate":"2026-12-10","WasRead":false}
            ]}""",
            cache = cache
        ).load() as LibrusSchoolNoticesResult.Success
        assertEquals(1, result.notices.size)
        val notice = result.notices.single()
        assertEquals("LID-NBOARD-NOTICE-17", notice.id)
        assertEquals("Class meeting", notice.subject)
        assertEquals("Meeting on Friday", notice.content)
        assertEquals("2026-12-01T10:00:00", notice.creationDate)
        assertEquals("2026-12-02", notice.startDate)
        assertEquals("2026-12-10", notice.endDate)
        assertTrue(!notice.wasRead)
        assertEquals(result.notices, cache.items)
    }

    @Test fun acceptsResourcesEnvelopeAndEmptyCollection() {
        val result = repository(body = """{"Resources":{"SchoolNotices":{"n":{"Id":"n","Subject":"Notice"}}}}""")
            .load() as LibrusSchoolNoticesResult.Success
        assertEquals("n", result.notices.single().id)
        assertTrue((repository().load() as LibrusSchoolNoticesResult.Success).notices.isEmpty())
    }

    @Test fun mapsAuthorizationAndInvalidResponses() {
        assertEquals(LibrusSchoolNoticesResult.Unauthorized, repository(status = 401).load())
        assertEquals(LibrusSchoolNoticesResult.Forbidden, repository(status = 403).load())
        assertEquals(LibrusSchoolNoticesResult.Unknown, repository(body = """{"Other":[]}""").load())
        assertEquals(LibrusSchoolNoticesResult.Unknown, repository(contentType = "text/html").load())
    }

    @Test fun preservesCachedNoticesOnTransientFailure() {
        val cache = FakeCache().apply {
            items = listOf(LibrusSchoolNotice("old", "Old notice", "Saved offline"))
        }
        val result = repository(status = 503, cache = cache).load() as LibrusSchoolNoticesResult.Success
        assertTrue(result.fromCache)
        assertEquals("old", result.notices.single().id)
        val offline = repository(failure = IOException("offline"), cache = cache).load()
            as LibrusSchoolNoticesResult.Success
        assertTrue(offline.fromCache)
    }

    private class FakeCache : LibrusSchoolNoticesCache {
        var items: List<LibrusSchoolNotice>? = null
        override fun read(): List<LibrusSchoolNotice>? = items
        override fun write(notices: List<LibrusSchoolNotice>) { items = notices }
    }
}
