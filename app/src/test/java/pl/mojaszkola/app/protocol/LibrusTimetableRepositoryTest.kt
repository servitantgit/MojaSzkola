package pl.mojaszkola.app.protocol

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrusTimetableRepositoryTest {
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
            {
              "id":"timetables",
              "method":"GET",
              "baseUrlId":"gateway",
              "path":"/Timetables",
              "query":{"weekStart":"YYYY-MM-DD"}
            },
            {
              "id":"substitutions",
              "method":"GET",
              "baseUrlId":"gateway",
              "path":"/Substitutions",
              "query":{"weekStart":"YYYY-MM-DD"}
            },
            {
              "id":"substitutions-calendar-fallback",
              "method":"GET",
              "baseUrlId":"gateway",
              "path":"/Calendars/Substitutions"
            }
          ],
          "compatibility":{"engineApiLevel":1,"catalogExecutable":false,"arbitraryRemoteCode":false}
        }
        """.trimIndent()
    )
    private val endpoints = ProtocolEndpointCatalog.from(catalog)
    private val factory = ProtocolRequestFactory(endpoints, ProtocolUrlResolver(catalog, endpoints))

    private fun repository(
        status: Int = 200,
        body: String? = """{"Timetable":{"2026-11-30":[[],[{"Subject":{"Name":"Mathematics"}}]]},"Resources":{"Subjects":[]}}""",
        contentType: String? = "application/json",
        failure: IOException? = null,
        cache: LibrusTimetableCache? = null
    ) = LibrusTimetableRepository(factory, LibrusAuthenticationExecutor { request ->
        failure?.let { throw it }
        if (request.url.encodedPath == "/gateway/api/2.0/Timetables") {
            assertEquals("2026-11-30", request.url.queryParameter("weekStart"))
            LibrusAuthenticationHttpResponse(status, body, contentType, null, request.url)
        } else {
            assertTrue(request.url.encodedPath.endsWith("/Substitutions"))
            LibrusAuthenticationHttpResponse(404, null, "application/json", null, request.url)
        }
    }, cache)

    @Test fun requestsTheDeclaredWeekStartAndPreservesTimetableAndResources() {
        val result = repository().load("2026-11-30") as LibrusTimetableResult.Success
        assertEquals("2026-11-30", result.week.weekStart)
        assertTrue(result.week.timetable.containsKey("2026-11-30"))
        assertTrue(result.week.resources?.containsKey("Subjects") == true)
    }

    @Test fun acceptsLowercaseAndRootDateKeyPayloadForms() {
        val lowercase = repository(
            body = """{"timetable":{"2026-11-30":[]},"Resources":{}}"""
        ).load("2026-11-30") as LibrusTimetableResult.Success
        assertTrue(lowercase.week.timetable.containsKey("2026-11-30"))

        val root = repository(body = """{"2026-11-30":[]}""")
            .load("2026-11-30") as LibrusTimetableResult.Success
        assertTrue(root.week.timetable.containsKey("2026-11-30"))
    }

    @Test fun rejectsInvalidDatesBeforeMakingARequest() {
        val result = repository().load("2026-02-30")
        assertEquals(LibrusTimetableResult.Unknown, result)
    }

    @Test fun mapsUnauthorizedAndForbiddenConservatively() {
        assertEquals(LibrusTimetableResult.Unauthorized, repository(status = 401).load("2026-11-30"))
        assertEquals(LibrusTimetableResult.Unknown, repository(status = 403).load("2026-11-30"))
    }

    @Test fun mapsServerAndNetworkFailuresToUnavailable() {
        assertEquals(LibrusTimetableResult.Unavailable, repository(status = 503).load("2026-11-30"))
        assertEquals(
            LibrusTimetableResult.Unavailable,
            repository(failure = IOException("synthetic timeout")).load("2026-11-30")
        )
    }

    @Test fun retriesOneServerFailureBeforeUsingTheCachedWeek() {
        val cache = FakeTimetableCache()
        var timetableRequests = 0
        val repository = LibrusTimetableRepository(factory, LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath.endsWith("/Timetables")) {
                timetableRequests++
                val status = if (timetableRequests == 1) 503 else 200
                LibrusAuthenticationHttpResponse(
                    status,
                    """{"Timetable":{"2026-11-30":[]}}""",
                    "application/json", null, request.url
                )
            } else {
                LibrusAuthenticationHttpResponse(404, null, "application/json", null, request.url)
            }
        }, cache)

        val result = repository.load("2026-11-30") as LibrusTimetableResult.Success

        assertEquals(2, timetableRequests)
        assertFalse(result.fromCache)
        assertEquals(result.week, cache.read("2026-11-30"))
    }

    @Test fun retriesOneNetworkFailureBeforeUsingTheCachedWeek() {
        val cache = FakeTimetableCache()
        var timetableRequests = 0
        val repository = LibrusTimetableRepository(factory, LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath.endsWith("/Timetables")) {
                timetableRequests++
                if (timetableRequests == 1) throw IOException("synthetic transient timeout")
                LibrusAuthenticationHttpResponse(
                    200,
                    """{"Timetable":{"2026-11-30":[]}}""",
                    "application/json", null, request.url
                )
            } else {
                LibrusAuthenticationHttpResponse(404, null, "application/json", null, request.url)
            }
        }, cache)

        val result = repository.load("2026-11-30") as LibrusTimetableResult.Success

        assertEquals(2, timetableRequests)
        assertFalse(result.fromCache)
        assertEquals(result.week, cache.read("2026-11-30"))
    }

    @Test fun rejectsUnsupportedPayloadsAndNonJsonResponses() {
        assertEquals(LibrusTimetableResult.Unknown, repository(body = """{"Lessons":[]}""").load("2026-11-30"))
        assertEquals(LibrusTimetableResult.Unknown, repository(body = """{"Timetable":[]}""").load("2026-11-30"))
        assertEquals(LibrusTimetableResult.Unknown, repository(contentType = "text/html").load("2026-11-30"))
    }
    @Test fun normalizesNestedPeriodsAndResolvesResourceIds() {
        val result = repository(
            body = """{
              "Timetable": {
                "2026-11-30": [
                  [],
                  [{
                    "Subject":{"Id":10},
                    "Teacher":{"Id":20},
                    "Classroom":{"Id":30},
                    "HourFrom":"8:00:00",
                    "HourTo":"08:45",
                    "LessonNo":2
                  }]
                ]
              },
              "Resources": {
                "Subjects":[{"Id":10,"Name":"Mathematics"}],
                "Users":[{"Id":20,"FirstName":"Jan","LastName":"Kowalski"}],
                "Classrooms":[{"Id":30,"Symbol":"B12"}]
              }
            }"""
        ).load("2026-11-30") as LibrusTimetableResult.Success

        val lesson = result.week.days.getValue("2026-11-30").single()
        assertEquals(2, lesson.number)
        assertEquals("Mathematics", lesson.subject)
        assertEquals("Jan Kowalski", lesson.teacher)
        assertEquals("B12", lesson.room)
        assertEquals("08:00", lesson.start)
        assertEquals("08:45", lesson.end)
    }

    @Test fun preservesCancellationAndSubstitutionInformation() {
        val result = repository(
            body = """{
              "Timetable": {
                "2026-11-30": [[{
                  "Subject":{"Name":"Physics"},
                  "Teacher":{"Name":"Anna Nowak"},
                  "OrgTeacher":{"Name":"Jan Kowalski"},
                  "IsSubstitutionClass":true,
                  "IsCanceled":false,
                  "HourFrom":"09:00",
                  "HourTo":"09:45"
                }]]
              }
            }"""
        ).load("2026-11-30") as LibrusTimetableResult.Success

        val lesson = result.week.days.getValue("2026-11-30").single()
        assertTrue(lesson.substitution)
        assertEquals("Jan Kowalski", lesson.originalTeacher)
        assertFalse(lesson.cancelled)
    }

    @Test fun skipsEntriesWithoutAResolvableSubject() {
        val result = repository(
            body = """{"Timetable":{"2026-11-30":[[{"Teacher":{"Name":"Jan Kowalski"}}]]}}"""
        ).load("2026-11-30") as LibrusTimetableResult.Success
        assertTrue(result.week.days.getValue("2026-11-30").isEmpty())
    }

    @Test fun resolvesSubstitutionIdsUsingTimetableResourcesWhenSubstitutionResponseHasNoResources() {
        val timetable = """{
          "Timetable":{"2026-11-30":[[{
            "LessonNo":1,"Subject":{"Id":10},"Teacher":{"Id":20},"Classroom":{"Id":30}
          }]]},
          "Resources":{
            "Subjects":[{"Id":10,"Name":"Mathematics"},{"Id":11,"Name":"Physics"}],
            "Users":[{"Id":20,"FirstName":"Jan","LastName":"Kowalski"},{"Id":21,"FirstName":"Anna","LastName":"Nowak"}],
            "Classrooms":[{"Id":30,"Symbol":"A1"},{"Id":31,"Symbol":"B2"}]
          }
        }"""
        val repository = LibrusTimetableRepository(factory, LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath.endsWith("/Timetables")) {
                LibrusAuthenticationHttpResponse(200, timetable, "application/json", null, request.url)
            } else {
                LibrusAuthenticationHttpResponse(200, """{"Substitutions":[{
                  "Date":"2026-11-30","LessonNo":1,
                  "OrgSubject":{"Id":10},"Subject":{"Id":11},
                  "OrgTeacher":{"Id":20},"Teacher":{"Id":21},
                  "OrgClassroom":{"Id":30},"Classroom":{"Id":31}
                }]}""", "application/json", null, request.url)
            }
        })

        val lesson = (repository.load("2026-11-30") as LibrusTimetableResult.Success)
            .week.days.getValue("2026-11-30").single()
        assertEquals("Physics", lesson.subject)
        assertEquals("Mathematics", lesson.originalSubject)
        assertEquals("Anna Nowak", lesson.teacher)
        assertEquals("Jan Kowalski", lesson.originalTeacher)
        assertEquals("B2", lesson.room)
        assertEquals("A1", lesson.originalRoom)
        assertTrue(lesson.substitution)
    }

    @Test fun resolvesPrimitiveTeacherAndSubjectIdsInSubstitutionRecords() {
        val timetable = """{
          "Timetable":{"2026-11-30":[[{
            "LessonNo":1,"Subject":{"Id":10},"Teacher":{"Id":20}
          }]]},
          "Resources":{
            "Subjects":[{"Id":10,"Name":"Mathematics"},{"Id":11,"Name":"Physics"}],
            "Users":[{"Id":20,"FirstName":"Jan","LastName":"Kowalski"},{"Id":21,"FirstName":"Anna","LastName":"Nowak"}]
          }
        }"""
        val repository = LibrusTimetableRepository(factory, LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath.endsWith("/Timetables")) {
                LibrusAuthenticationHttpResponse(200, timetable, "application/json", null, request.url)
            } else {
                LibrusAuthenticationHttpResponse(200, """{"Substitutions":[{
                    "Date":"2026-11-30","LessonNo":1,
                    "OrgSubject":"10","Subject":"11",
                    "OrgTeacher":"20","Teacher":"21"
                }]}""", "application/json", null, request.url)
            }
        })

        val lesson = (repository.load("2026-11-30") as LibrusTimetableResult.Success)
            .week.days.getValue("2026-11-30").single()
        assertEquals("Physics", lesson.subject)
        assertEquals("Mathematics", lesson.originalSubject)
        assertEquals("Anna Nowak", lesson.teacher)
        assertEquals("Jan Kowalski", lesson.originalTeacher)
        assertTrue(lesson.substitution)
    }

    @Test fun enrichesLessonsFromTheSubstitutionEndpoint() {
        val timetable = """{"Timetable":{"2026-11-30":[[{
          "LessonNo":1,"Subject":{"Name":"Mathematics"},"Teacher":{"Name":"Jan Kowalski"}
        }]]}}"""
        val repository = LibrusTimetableRepository(factory, LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/gateway/api/2.0/Timetables" ->
                    LibrusAuthenticationHttpResponse(200, timetable, "application/json", null, request.url)
                "/gateway/api/2.0/Substitutions" -> {
                    assertEquals(null, request.url.queryParameter("weekStart"))
                    LibrusAuthenticationHttpResponse(
                        200,
                        """{"Substitutions":[{"Date":"2026-11-30","LessonNo":1,
                          "OrgTeacher":{"Name":"Jan Kowalski"},"Teacher":{"Name":"Anna Nowak"},
                          "Note":"Zastępstwo"}]}""",
                        "application/json", null, request.url
                    )
                }
                else -> error("Unexpected request: ${request.url}")
            }
        })

        val lesson = (repository.load("2026-11-30") as LibrusTimetableResult.Success)
            .week.days.getValue("2026-11-30").single()
        assertEquals("Anna Nowak", lesson.teacher)
        assertEquals("Jan Kowalski", lesson.originalTeacher)
        assertEquals("Zastępstwo", lesson.substitutionNote)
        assertTrue(lesson.substitution)
    }

    @Test fun acceptsDateKeyedSubstitutionCollections() {
        val timetable = """{"Timetable":{"2026-11-30":[[{
          "LessonNo":2,"Subject":{"Name":"Physics"},"Teacher":{"Name":"Jan"}
        }]]}}"""
        val repository = LibrusTimetableRepository(factory, LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath.endsWith("/Timetables")) {
                LibrusAuthenticationHttpResponse(200, timetable, "application/json", null, request.url)
            } else {
                LibrusAuthenticationHttpResponse(
                    200,
                    """{"2026-11-30":[{"LessonNo":2,"Teacher":{"Name":"Anna"}}]}""",
                    "application/json", null, request.url
                )
            }
        })

        val lesson = (repository.load("2026-11-30") as LibrusTimetableResult.Success)
            .week.days.getValue("2026-11-30").single()
        assertEquals("Anna", lesson.teacher)
        assertEquals("Jan", lesson.originalTeacher)
        assertTrue(lesson.substitution)
    }

    @Test fun retriesTheCalendarFallbackWhenPrimarySubstitutionsAreEmpty() {
        val requests = mutableListOf<String>()
        val attempts = mutableListOf<String>()
        val timetable = """{"Timetable":{"2026-11-30":[]}}"""
        val repository = LibrusTimetableRepository(
            factory,
            LibrusAuthenticationExecutor { request ->
                requests += request.url.encodedPath
                when (request.url.encodedPath) {
                    "/gateway/api/2.0/Timetables" ->
                        LibrusAuthenticationHttpResponse(200, timetable, "application/json", null, request.url)
                    "/gateway/api/2.0/Substitutions" ->
                        LibrusAuthenticationHttpResponse(200, """{"Substitutions":[]}""", "application/json", null, request.url)
                    "/gateway/api/2.0/Calendars/Substitutions" ->
                        LibrusAuthenticationHttpResponse(200, """{"Substitutions":[]}""", "application/json", null, request.url)
                    else -> error("Unexpected request")
                }
            },
            onSubstitutionAttempt = { variant, status, count ->
                attempts += "$variant:${status ?: "io"}:$count"
            }
        )

        assertTrue(repository.load("2026-11-30") is LibrusTimetableResult.Success)
        assertTrue(requests.contains("/gateway/api/2.0/Calendars/Substitutions"))
        assertEquals(
            listOf("substitutions_unfiltered:200:0", "substitutions_week:200:0", "calendar_fallback:200:0"),
            attempts
        )
    }


    @Test fun skipsWeeklySubstitutionsRetryAfterUnfilteredForbiddenAndUsesCalendarFallback() {
        val requests = mutableListOf<String>()
        val attempts = mutableListOf<String>()
        val timetable = """{"Timetable":{"2026-11-30":[]}}"""
        val repository = LibrusTimetableRepository(
            factory,
            LibrusAuthenticationExecutor { request ->
                requests += request.url.encodedPath + (request.url.query?.let { "?$it" } ?: "")
                when (request.url.encodedPath) {
                    "/gateway/api/2.0/Timetables" ->
                        LibrusAuthenticationHttpResponse(200, timetable, "application/json", null, request.url)
                    "/gateway/api/2.0/Substitutions" ->
                        LibrusAuthenticationHttpResponse(403, null, "application/json", null, request.url)
                    "/gateway/api/2.0/Calendars/Substitutions" ->
                        LibrusAuthenticationHttpResponse(
                            200,
                            """{"Substitutions":[{"Date":"2026-11-30","LessonNo":1}]}""",
                            "application/json", null, request.url
                        )
                    else -> error("Unexpected request: ${request.url}")
                }
            },
            onSubstitutionAttempt = { variant, status, count ->
                attempts += "$variant:${status ?: "io"}:$count"
            }
        )

        val result = repository.load("2026-11-30") as LibrusTimetableResult.Success
        assertEquals(1, result.week.days.getValue("2026-11-30").size)
        assertEquals(
            listOf(
                "/gateway/api/2.0/Timetables?weekStart=2026-11-30",
                "/gateway/api/2.0/Substitutions",
                "/gateway/api/2.0/Calendars/Substitutions"
            ),
            requests
        )
        assertEquals(
            listOf("substitutions_unfiltered:403:0", "calendar_fallback:200:1"),
            attempts
        )
    }

    @Test fun supportsNestedDateFieldsInSubstitutionRecords() {
        val timetable = """{"Timetable":{"2026-11-30":[[{
          "LessonNo":3,"Subject":{"Name":"Physics"},"Teacher":{"Name":"Jan"}
        }]]}}"""
        val repository = LibrusTimetableRepository(factory, LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/gateway/api/2.0/Timetables" ->
                    LibrusAuthenticationHttpResponse(200, timetable, "application/json", null, request.url)
                "/gateway/api/2.0/Substitutions" ->
                    LibrusAuthenticationHttpResponse(200, """{"Substitutions":[
                      {"Lesson":{"Date":"30.11.2026","LessonNo":3},"Teacher":{"Name":"Anna"}}
                    ]}""", "application/json", null, request.url)
                else -> error("Unexpected request: ${request.url}")
            }
        })
        val lesson = (repository.load("2026-11-30") as LibrusTimetableResult.Success)
            .week.days.getValue("2026-11-30").single()
        assertEquals("Anna", lesson.teacher)
        assertEquals("Jan", lesson.originalTeacher)
    }

    @Test fun unauthorizedSubstitutionResponseExpiresTheSession() {
        val repository = LibrusTimetableRepository(factory, LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath.endsWith("/Timetables")) {
                LibrusAuthenticationHttpResponse(
                    200, """{"Timetable":{"2026-11-30":[]}}""", "application/json", null, request.url
                )
            } else {
                LibrusAuthenticationHttpResponse(401, null, "application/json", null, request.url)
            }
        })
        assertEquals(LibrusTimetableResult.Unauthorized, repository.load("2026-11-30"))
    }

    @Test fun unavailableSubstitutionEndpointsDoNotDiscardTheTimetable() {
        val repository = LibrusTimetableRepository(factory, LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath.endsWith("/Timetables")) {
                LibrusAuthenticationHttpResponse(
                    200, """{"Timetable":{"2026-11-30":[]}}""", "application/json", null, request.url
                )
            } else {
                LibrusAuthenticationHttpResponse(503, null, "application/json", null, request.url)
            }
        })
        assertTrue(repository.load("2026-11-30") is LibrusTimetableResult.Success)
    }


    @Test fun storesValidatedTimetableAndUsesItForNetworkFailures() {
        val cache = FakeTimetableCache()
        val fresh = repository(cache = cache).load("2026-11-30") as LibrusTimetableResult.Success
        assertEquals(fresh.week, cache.read("2026-11-30"))

        val offline = repository(failure = IOException("synthetic offline"), cache = cache)
            .load("2026-11-30") as LibrusTimetableResult.Success
        assertEquals(fresh.week, offline.week)
    }

    @Test fun doesNotUseCachedTimetableForUnauthorizedResponses() {
        val cache = FakeTimetableCache().apply {
            write(LibrusTimetableWeek("2026-11-30", kotlinx.serialization.json.buildJsonObject {
                put("2026-11-30", kotlinx.serialization.json.buildJsonArray { })
            }, null, emptyMap()))
        }
        assertEquals(LibrusTimetableResult.Unauthorized, repository(status = 401, cache = cache).load("2026-11-30"))
    }

    @Test fun keepsTimetableSubstitutionWhenMatchedRecordHasNoReplacementDetails() {
        val timetable = """{"Timetable":{"2026-11-30":[[{
          "LessonNo":1,"Subject":{"Name":"Physics"},"Teacher":{"Name":"Anna Nowak"},
          "OrgTeacher":{"Name":"Jan Kowalski"},"IsSubstitutionClass":true
        }]]}}"""
        val repository = LibrusTimetableRepository(factory, LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath.endsWith("/Timetables")) {
                LibrusAuthenticationHttpResponse(200, timetable, "application/json", null, request.url)
            } else {
                LibrusAuthenticationHttpResponse(200, """{"Substitutions":[{"Date":"2026-11-30","LessonNo":1}]}""",
                    "application/json", null, request.url)
            }
        })

        val lesson = (repository.load("2026-11-30") as LibrusTimetableResult.Success)
            .week.days.getValue("2026-11-30").single()
        assertTrue(lesson.substitution)
        assertEquals("Jan Kowalski", lesson.originalTeacher)
        assertEquals("Anna Nowak", lesson.teacher)
    }

    @Test fun showsOriginalAndReplacementForSubjectTeacherAndRoom() {
        val timetable = """{"Timetable":{"2026-11-30":[[{
          "LessonNo":1,"Subject":{"Name":"Mathematics"},"Teacher":{"Name":"Jan Kowalski"},
          "Classroom":{"Name":"201"}
        }]]}}"""
        val repository = LibrusTimetableRepository(factory, LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath.endsWith("/Timetables")) {
                LibrusAuthenticationHttpResponse(200, timetable, "application/json", null, request.url)
            } else {
                LibrusAuthenticationHttpResponse(200, """{"Substitutions":[{"Date":"2026-11-30","LessonNo":1,
                  "OrgSubject":{"Name":"Mathematics"},"Subject":{"Name":"Physics"},
                  "OrgTeacher":{"Name":"Jan Kowalski"},"Teacher":{"Name":"Anna Nowak"},
                  "OrgClassroom":{"Name":"201"},"Classroom":{"Name":"305"}}]}""",
                    "application/json", null, request.url)
            }
        })

        val lesson = (repository.load("2026-11-30") as LibrusTimetableResult.Success)
            .week.days.getValue("2026-11-30").single()
        assertTrue(lesson.substitution)
        assertEquals("Mathematics", lesson.originalSubject)
        assertEquals("Physics", lesson.subject)
        assertEquals("Jan Kowalski", lesson.originalTeacher)
        assertEquals("Anna Nowak", lesson.teacher)
        assertEquals("201", lesson.originalRoom)
        assertEquals("305", lesson.room)
    }

    @Test fun treatsRoomOnlyChangeAsSubstitutionAndKeepsBothRooms() {
        val timetable = """{"Timetable":{"2026-11-30":[[{
          "LessonNo":2,"Subject":{"Name":"History"},"Teacher":{"Name":"Jan Kowalski"},
          "Classroom":{"Name":"201"}
        }]]}}"""
        val repository = LibrusTimetableRepository(factory, LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath.endsWith("/Timetables")) {
                LibrusAuthenticationHttpResponse(200, timetable, "application/json", null, request.url)
            } else {
                LibrusAuthenticationHttpResponse(200, """{"Substitutions":[{"Date":"2026-11-30","Period":2,
                  "OrgRoom":{"Name":"201"},"RoomTo":{"Name":"105"}}]}""",
                    "application/json", null, request.url)
            }
        })

        val lesson = (repository.load("2026-11-30") as LibrusTimetableResult.Success)
            .week.days.getValue("2026-11-30").single()
        assertTrue(lesson.substitution)
        assertEquals("201", lesson.originalRoom)
        assertEquals("105", lesson.room)
        assertEquals("History", lesson.subject)
        assertEquals("Jan Kowalski", lesson.teacher)
    }

    @Test fun removesEmptySubstitutionFlagWhenAllOriginalValuesMatch() {
        val timetable = """{"Timetable":{"2026-11-30":[[{
          "LessonNo":3,"Subject":{"Name":"Art"},"Teacher":{"Name":"Anna Nowak"},
          "Classroom":{"Name":"201"},"OrgSubject":{"Name":"Art"},
          "OrgTeacher":{"Name":"Anna Nowak"},"OrgClassroom":{"Name":"201"},
          "IsSubstitutionClass":true
        }]]}}"""
        val repository = LibrusTimetableRepository(factory, LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath.endsWith("/Timetables")) {
                LibrusAuthenticationHttpResponse(200, timetable, "application/json", null, request.url)
            } else {
                LibrusAuthenticationHttpResponse(200, """{"Substitutions":[]}""",
                    "application/json", null, request.url)
            }
        })

        val lesson = (repository.load("2026-11-30") as LibrusTimetableResult.Success)
            .week.days.getValue("2026-11-30").single()
        assertFalse(lesson.substitution)
    }

    @Test fun mergesPartialSubstitutionResourcesAndFallsBackAfterUnresolvableCandidates() {
        val timetable = """{
          "Timetable":{"2026-11-30":[[{
            "LessonNo":1,"Subject":{"Id":10},"Teacher":{"Id":20},"Classroom":{"Id":30}
          }]]},
          "Resources":{
            "Subjects":[{"Id":10,"Name":"Język polski"},{"Id":11,"Name":"Historia"}],
            "Users":[
              {"Id":20,"FirstName":"Magdalena","LastName":"Nowak"},
              {"Id":21,"FirstName":"Anna","LastName":"Kowalska"}
            ],
            "Classrooms":[{"Id":30,"Symbol":"101"},{"Id":31,"Symbol":"205"}]
          }
        }"""
        val repository = LibrusTimetableRepository(factory, LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath.endsWith("/Timetables")) {
                LibrusAuthenticationHttpResponse(200, timetable, "application/json", null, request.url)
            } else {
                LibrusAuthenticationHttpResponse(200, """{
                  "Resources":{"Subjects":[{"Id":11,"Name":"Historia"}]},
                  "Substitutions":[{
                    "Date":"2026-11-30","LessonNo":1,
                    "OrgSubject":{"Id":999},"SubjectFrom":{"Id":10},"Subject":{"Id":11},
                    "OrgTeacher":{"Id":20},"Teacher":{"Id":21},
                    "OrgClassroom":{"Id":30},"Classroom":{"Id":31}
                  }]
                }""", "application/json", null, request.url)
            }
        })

        val lesson = (repository.load("2026-11-30") as LibrusTimetableResult.Success)
            .week.days.getValue("2026-11-30").single()
        assertEquals("Język polski", lesson.originalSubject)
        assertEquals("Historia", lesson.subject)
        assertEquals("Magdalena Nowak", lesson.originalTeacher)
        assertEquals("Anna Kowalska", lesson.teacher)
        assertEquals("101", lesson.originalRoom)
        assertEquals("205", lesson.room)
        assertTrue(lesson.substitution)
    }

    @Test fun resolvesTypedResourcesStoredInOtherBucketsLikeFsc() {
        val timetable = """{
          "Timetable":{"2026-11-30":[[{
            "LessonNo":1,"Subject":{"Id":10},"Teacher":{"Id":20},"Classroom":{"Id":30}
          }]]},
          "Resources":{"Directory":[
            {"Id":10,"Name":"Język polski","Url":"/Subjects/10"},
            {"Id":20,"FirstName":"Magdalena","LastName":"Nowak","Url":"/Users/20"},
            {"Id":30,"Name":"101","Url":"/Classrooms/30"}
          ]}
        }"""
        val repository = LibrusTimetableRepository(factory, LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath.endsWith("/Timetables")) {
                LibrusAuthenticationHttpResponse(200, timetable, "application/json", null, request.url)
            } else {
                LibrusAuthenticationHttpResponse(200, """{"Substitutions":[]}""",
                    "application/json", null, request.url)
            }
        })

        val lesson = (repository.load("2026-11-30") as LibrusTimetableResult.Success)
            .week.days.getValue("2026-11-30").single()
        assertEquals("Język polski", lesson.subject)
        assertEquals("Magdalena Nowak", lesson.teacher)
        assertEquals("101", lesson.room)
    }

    @Test fun resolvesTimetableAndSubstitutionIdsFromFscGlobalDirectories() {
        val directoryCatalog = ProtocolCatalogValidator().validate("""{
          "catalogFormatVersion":"1.0","protocolId":"librus-synergia","protocolVersion":"1.0.0",
          "minimumEngineVersion":"1.0.0","baseUrls":{"gateway":"https://synergia.librus.pl/gateway/api/2.0"},
          "security":{"httpsOnly":true},
          "endpoints":[
            {"id":"timetables","method":"GET","baseUrlId":"gateway","path":"/Timetables","query":{"weekStart":"YYYY-MM-DD"}},
            {"id":"substitutions","method":"GET","baseUrlId":"gateway","path":"/Substitutions"},
            {"id":"substitutions-calendar-fallback","method":"GET","baseUrlId":"gateway","path":"/Calendars/Substitutions"},
            {"id":"subjects","method":"GET","baseUrlId":"gateway","path":"/Subjects"},
            {"id":"users","method":"GET","baseUrlId":"gateway","path":"/Users"},
            {"id":"classrooms","method":"GET","baseUrlId":"gateway","path":"/Classrooms"}
          ],
          "compatibility":{"engineApiLevel":1,"catalogExecutable":false,"arbitraryRemoteCode":false}
        }""")
        val directoryEndpoints = ProtocolEndpointCatalog.from(directoryCatalog)
        val directoryFactory = ProtocolRequestFactory(
            directoryEndpoints, ProtocolUrlResolver(directoryCatalog, directoryEndpoints)
        )
        val repository = LibrusTimetableRepository(directoryFactory, LibrusAuthenticationExecutor { request ->
            val response = when (request.url.encodedPath) {
                "/gateway/api/2.0/Timetables" -> """{"Timetable":{"2026-11-30":[[{
                    "LessonNo":1,"Subject":{"Id":10},"Teacher":{"Id":20},"Classroom":{"Id":30}
                }]]}}"""
                "/gateway/api/2.0/Subjects" -> """{"Subjects":[
                    {"Id":10,"Name":"Język polski"},{"Id":11,"Name":"Historia"}]}"""
                "/gateway/api/2.0/Users" -> """{"Users":[
                    {"Id":20,"FirstName":"Magdalena","LastName":"Nowak"},
                    {"Id":21,"FirstName":"Anna","LastName":"Kowalska"}]}"""
                "/gateway/api/2.0/Classrooms" -> """{"Classrooms":[
                    {"Id":30,"Name":"101"},{"Id":31,"Name":"205"}]}"""
                "/gateway/api/2.0/Substitutions" -> """{"Substitutions":[{
                    "Date":"2026-11-30","LessonNo":1,
                    "OrgSubject":{"Id":10},"Subject":{"Id":11},
                    "OrgTeacher":{"Id":20},"Teacher":{"Id":21},
                    "OrgClassroom":{"Id":30},"Classroom":{"Id":31}
                }]}"""
                else -> """{"Substitutions":[]}"""
            }
            LibrusAuthenticationHttpResponse(200, response, "application/json", null, request.url)
        })

        val lesson = (repository.load("2026-11-30") as LibrusTimetableResult.Success)
            .week.days.getValue("2026-11-30").single()
        assertEquals("Język polski", lesson.originalSubject)
        assertEquals("Historia", lesson.subject)
        assertEquals("Magdalena Nowak", lesson.originalTeacher)
        assertEquals("Anna Kowalska", lesson.teacher)
        assertEquals("101", lesson.originalRoom)
        assertEquals("205", lesson.room)
        assertTrue(lesson.substitution)
    }

    private class FakeTimetableCache : LibrusTimetableCache {
        private val records = mutableMapOf<String, LibrusTimetableWeek>()
        override fun read(weekStart: String): LibrusTimetableWeek? = records[weekStart]
        override fun write(week: LibrusTimetableWeek) { records[week.weekStart] = week }
    }

}
