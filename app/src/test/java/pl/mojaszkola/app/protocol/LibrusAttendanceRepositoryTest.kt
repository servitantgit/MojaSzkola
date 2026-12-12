package pl.mojaszkola.app.protocol

import java.io.IOException
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrusAttendanceRepositoryTest {
    private val now = 1_800_000_000_000L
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
            {"id":"attendances","method":"GET","baseUrlId":"gateway","path":"/Attendances"},
            {"id":"attendance-types","method":"GET","baseUrlId":"gateway","path":"/Attendances/Types"},
            {"id":"lessons","method":"GET","baseUrlId":"gateway","path":"/Lessons"},
            {"id":"subjects","method":"GET","baseUrlId":"gateway","path":"/Subjects"},
            {"id":"justifications","method":"GET","baseUrlId":"gateway","path":"/Justifications"}
          ],
          "compatibility":{"engineApiLevel":1,"catalogExecutable":false,"arbitraryRemoteCode":false}
        }
        """.trimIndent()
    )
    private val endpoints = ProtocolEndpointCatalog.from(catalog)
    private val factory = ProtocolRequestFactory(endpoints, ProtocolUrlResolver(catalog, endpoints))

    private fun repository(
        responses: Map<String, LibrusAuthenticationHttpResponse>,
        cache: FakeCache = FakeCache(),
        failure: IOException? = null,
        clock: () -> Long = { now },
        calls: MutableList<String>? = null
    ) = LibrusAttendanceRepository(factory, LibrusAuthenticationExecutor { request: Request ->
        calls?.add(request.url.encodedPath)
        failure?.let { throw it }
        responses[request.url.encodedPath]
            ?: LibrusAuthenticationHttpResponse(404, null, null, null, request.url)
    }, cache, clock = clock)

    @Test
    fun parsesAttendanceTypesSubjectsAndJustificationsWithoutHardCodedTypeIds() {
        val cache = FakeCache()
        val result = repository(
            mapOf(
                "/gateway/api/2.0/Attendances" to response(
                    "/Attendances",
                    """{"Attendances":[
                      {"Id":"t41685","Lesson":{"Id":"41999"},"LessonNo":"2","Date":"2026-12-10","Semester":"1","Type":{"Id":1}},
                      {"Id":"t41686","Lesson":{"Id":"42000"},"LessonNo":3,"Date":"2026-12-11","Semester":"1","Type":{"Id":77}}
                    ]}"""
                ),
                "/gateway/api/2.0/Attendances/Types" to response(
                    "/Attendances/Types",
                    """{"Types":[
                      {"Id":1,"Name":"Nieobecność","IsPresenceKind":false},
                      {"Id":77,"Name":"Spóźnienie","IsPresenceKind":true}
                    ]}"""
                ),
                "/gateway/api/2.0/Lessons" to response(
                    "/Lessons",
                    """{"Lessons":[
                      {"Id":"41999","Subject":{"Id":11}},
                      {"Id":"42000","Subject":{"Id":12}}
                    ]}"""
                ),
                "/gateway/api/2.0/Subjects" to response(
                    "/Subjects",
                    """{"Subjects":[{"Id":11,"Name":"Matematyka"},{"Id":12,"Name":"Polski"}]}"""
                ),
                "/gateway/api/2.0/Justifications" to response(
                    "/Justifications",
                    """{"status":"OK","data":[
                      {"id":5,"dateFrom":"2026-12-10","dateTo":"2026-12-10","postDate":"2026-12-11 08:00:00",
                       "justificationStatus":"accept","justifiedAbsences":1,"lessons":[{"number":2,"date":"2026-12-10"}]}
                    ]}"""
                )
            ),
            cache
        ).load() as LibrusAttendanceResult.Success

        assertEquals(2, result.snapshot.records.size)
        assertEquals("t41686", result.snapshot.records[0].id)
        assertEquals("Polski", result.snapshot.records[0].subject)
        assertEquals("Spóźnienie", result.snapshot.records[0].typeName)
        assertEquals(true, result.snapshot.records[0].isPresenceKind)
        assertEquals("t41685", result.snapshot.records[1].id)
        assertEquals("Matematyka", result.snapshot.records[1].subject)
        assertEquals("Nieobecność", result.snapshot.records[1].typeName)
        assertEquals(false, result.snapshot.records[1].isPresenceKind)
        assertEquals(1, result.snapshot.absenceCount)
        assertEquals(1, result.snapshot.lateCount)
        assertEquals(0, result.snapshot.presenceKindCount)
        assertEquals("accept", result.snapshot.justifications.single().status)
        assertTrue(result.snapshot.justificationsAvailable)
        assertEquals(now, result.snapshot.typesFetchedAtEpochMillis)
        assertEquals(result.snapshot, cache.snapshot)
    }

    @Test
    fun retainsRawJustificationLessonEntriesWhenParserRejectsMalformedLessons() {
        val result = repository(
            mapOf(
                "/gateway/api/2.0/Attendances" to response(
                    "/Attendances",
                    """{"Attendances":[]}"""
                ),
                "/gateway/api/2.0/Attendances/Types" to response(
                    "/Attendances/Types",
                    """{"Types":[]}"""
                ),
                "/gateway/api/2.0/Justifications" to response(
                    "/Justifications",
                    """{"status":"OK","data":[
                      {"id":5,"dateFrom":"2026-12-10","dateTo":"2026-12-10","postDate":"2026-12-11",
                       "justificationStatus":"accept","justifiedAbsences":1,
                       "lessons":[{"number":2,"date":"2026-12-10"},{"number":3}]}
                    ]}"""
                )
            )
        ).load() as LibrusAttendanceResult.Success

        val justification = result.snapshot.justifications.single()
        assertEquals(2, justification.rawLessonsCount)
        assertEquals(1, justification.lessons.size)
        assertEquals(2, justification.rawLessonEntries.size)
        assertTrue(justification.rawLessonEntries[1].contains("\"number\":3"))
        assertEquals(1, result.snapshot.justificationsRawItemCount)
        assertEquals(200, result.snapshot.justificationsHttpStatus)
        assertEquals(1, result.snapshot.justificationsRawItems.size)
        assertTrue(result.snapshot.justificationsRawItems.single().contains("rawLessonsCount=2"))
    }

    @Test
    fun reusesFreshTypeAndLessonLookupsWithoutExtraDirectoryRequests() {
        val cache = FakeCache().apply {
            snapshot = LibrusAttendanceSnapshot(
                records = listOf(
                    LibrusAttendanceRecord(
                        id = "old", date = "2026-12-10", lessonNo = 2, semester = "1",
                        typeId = "1", typeName = "Nieobecność", isPresenceKind = false,
                        subject = "Matematyka", lessonId = "41999"
                    )
                ),
                types = listOf(LibrusAttendanceType("1", "Nieobecność", false)),
                justifications = emptyList(),
                justificationsAvailable = true,
                typesFetchedAtEpochMillis = now
            )
        }
        val calls = mutableListOf<String>()
        val result = repository(
            mapOf(
                "/gateway/api/2.0/Attendances" to response(
                    "/Attendances",
                    """{"Attendances":[{"Id":"t2","Lesson":{"Id":"41999"},"LessonNo":2,"Date":"2026-12-11","Type":{"Id":1}}]}"""
                ),
                "/gateway/api/2.0/Justifications" to LibrusAuthenticationHttpResponse(
                    403, null, "application/json", null, factory.create("justifications").url
                )
            ),
            cache = cache,
            clock = { now + 60_000L },
            calls = calls
        ).load() as LibrusAttendanceResult.Success

        assertEquals(listOf("/gateway/api/2.0/Attendances", "/gateway/api/2.0/Justifications"), calls)
        assertEquals("Matematyka", result.snapshot.records.single().subject)
        assertEquals("41999", result.snapshot.records.single().lessonId)
        assertEquals(now, result.snapshot.typesFetchedAtEpochMillis)
    }

    @Test
    fun doesNotInventAbsenceClassificationForUnknownSchoolType() {
        val result = repository(
            mapOf(
                "/gateway/api/2.0/Attendances" to response(
                    "/Attendances",
                    """{"Attendances":[{"Id":"t1","Lesson":{"Id":"1"},"LessonNo":"1","Date":"2026-12-10","Type":{"Id":999}}]}"""
                ),
                "/gateway/api/2.0/Attendances/Types" to response(
                    "/Attendances/Types",
                    """{"Types":[{"Id":1,"Name":"Nieobecność","IsPresenceKind":false}]}"""
                )
            )
        ).load() as LibrusAttendanceResult.Success

        assertNull(result.snapshot.records.single().typeName)
        assertNull(result.snapshot.records.single().isPresenceKind)
        assertEquals(1, result.snapshot.unknownTypeCount)
    }

    @Test
    fun mapsUnauthorizedForbiddenAndInvalidResponses() {
        assertEquals(
            LibrusAttendanceResult.Unauthorized,
            repository(mapOf("/gateway/api/2.0/Attendances" to LibrusAuthenticationHttpResponse(
                401, "Unauthorized", "application/json", null, factory.create("attendances").url
            ))).load()
        )
        assertEquals(
            LibrusAttendanceResult.Forbidden,
            repository(mapOf("/gateway/api/2.0/Attendances" to LibrusAuthenticationHttpResponse(
                403, null, "application/json", null, factory.create("attendances").url
            ))).load()
        )
        assertEquals(
            LibrusAttendanceResult.Unknown,
            repository(mapOf("/gateway/api/2.0/Attendances" to response(
                "/Attendances", """{"Other":[]}"""
            ))).load()
        )
    }

    @Test
    fun preservesCachedSnapshotOnTransientFailure() {
        val cache = FakeCache().apply { snapshot = sampleSnapshot() }
        val result = repository(
            mapOf("/gateway/api/2.0/Attendances" to LibrusAuthenticationHttpResponse(
                503, null, "application/json", null, factory.create("attendances").url
            )),
            cache
        ).load() as LibrusAttendanceResult.Success
        assertTrue(result.fromCache)
        assertEquals(sampleSnapshot(), result.snapshot)
    }

    @Test
    fun keepsJustificationsOptionalWhenEndpointIsUnavailable() {
        val result = repository(
            mapOf(
                "/gateway/api/2.0/Attendances" to response("/Attendances", """{"Attendances":[]}"""),
                "/gateway/api/2.0/Attendances/Types" to response("/Attendances/Types", """{"Types":[]}"""),
                "/gateway/api/2.0/Justifications" to LibrusAuthenticationHttpResponse(
                    403, null, "application/json", null, factory.create("justifications").url
                )
            )
        ).load() as LibrusAttendanceResult.Success
        assertFalse(result.snapshot.justificationsAvailable)
        assertTrue(result.snapshot.justifications.isEmpty())
    }

    private fun response(path: String, body: String) = LibrusAuthenticationHttpResponse(
        200, body, "application/json", null,
        factory.create(when (path) {
            "/Attendances" -> "attendances"
            "/Attendances/Types" -> "attendance-types"
            "/Lessons" -> "lessons"
            "/Subjects" -> "subjects"
            else -> "justifications"
        }).url
    )

    private fun sampleSnapshot() = LibrusAttendanceSnapshot(
        records = listOf(LibrusAttendanceRecord("t1", "2026-12-10", 2, "1", "1", "Nieobecność", false, "Matematyka", "41999")),
        types = listOf(LibrusAttendanceType("1", "Nieobecność", false)),
        justifications = emptyList(),
        justificationsAvailable = true,
        typesFetchedAtEpochMillis = now
    )

    private class FakeCache : LibrusAttendanceCache {
        var snapshot: LibrusAttendanceSnapshot? = null
        override fun read(): LibrusAttendanceSnapshot? = snapshot
        override fun write(snapshot: LibrusAttendanceSnapshot) { this.snapshot = snapshot }
    }
}
