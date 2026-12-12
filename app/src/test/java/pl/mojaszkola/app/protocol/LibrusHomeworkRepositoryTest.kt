package pl.mojaszkola.app.protocol

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.JsonObject

class LibrusHomeworkRepositoryTest {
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
            {"id":"homework-assignments","method":"GET","baseUrlId":"gateway","path":"/HomeWorkAssignments"},
            {"id":"subjects","method":"GET","baseUrlId":"gateway","path":"/Subjects"},
            {"id":"users","method":"GET","baseUrlId":"gateway","path":"/Users"},
            {"id":"homeworks-agenda","method":"GET","baseUrlId":"gateway","path":"/HomeWorks"},
            {"id":"homeworks-categories","method":"GET","baseUrlId":"gateway","path":"/HomeWorks/Categories"}
          ],
          "compatibility":{"engineApiLevel":1,"catalogExecutable":false,"arbitraryRemoteCode":false}
        }
        """.trimIndent()
    )
    private val endpoints = ProtocolEndpointCatalog.from(catalog)
    private val factory = ProtocolRequestFactory(endpoints, ProtocolUrlResolver(catalog, endpoints))

    private fun repository(
        status: Int = 200,
        body: String? = """{"HomeWorkAssignments":[]}""",
        contentType: String? = "application/json",
        failure: IOException? = null,
        cache: LibrusHomeworkCache? = null,
        subjectsBody: String? = """{"Subjects":[]}""",
        usersBody: String? = """{"Users":[]}""",
        agendaBody: String? = """{"HomeWorks":[]}""",
        categoriesBody: String? = """{"Categories":[]}"""
    ) = LibrusHomeworkRepository(factory, LibrusAuthenticationExecutor { request ->
        failure?.let { throw it }
        if (request.url.encodedPath == "/gateway/api/2.0/Subjects") {
            LibrusAuthenticationHttpResponse(200, subjectsBody, "application/json", null, request.url)
        } else if (request.url.encodedPath == "/gateway/api/2.0/Users") {
            LibrusAuthenticationHttpResponse(200, usersBody, "application/json", null, request.url)
        } else if (request.url.encodedPath == "/gateway/api/2.0/HomeWorks") {
            LibrusAuthenticationHttpResponse(200, agendaBody, "application/json", null, request.url)
        } else if (request.url.encodedPath == "/gateway/api/2.0/HomeWorks/Categories") {
            LibrusAuthenticationHttpResponse(200, categoriesBody, "application/json", null, request.url)
        } else {
            assertEquals("/gateway/api/2.0/HomeWorkAssignments", request.url.encodedPath)
            LibrusAuthenticationHttpResponse(status, body, contentType, null, request.url)
        }
    }, cache)

    @Test fun parsesAssignmentsAndResolvesSubjectAndTeacherResources() {
        val result = repository(body = """
            {
              "HomeWorkAssignments":[
                {"Id":17,"Topic":"Read chapter 3","Text":"Answer questions",
                 "DueDate":"2026-12-03T00:00:00","Subject":{"Id":4},"Teacher":{"Id":9}},
                {"Id":18,"Topic":"Prepare","Subject":{"Name":"Physics"},
                 "Teacher":{"FirstName":"Jan","LastName":"Kowalski"}}
              ],
              "Resources":{
                "Subjects":[{"Id":4,"Name":"Biology"}],
                "Users":[{"Id":9,"FirstName":"Anna","LastName":"Nowak"}]
              }
            }
        """.trimIndent()).load() as LibrusHomeworkResult.Success

        assertEquals(2, result.sourceCount)
        assertEquals("Biology", result.items[0].subject)
        assertEquals("Anna Nowak", result.items[0].teacher)
        assertEquals("Read chapter 3 — Answer questions", result.items[0].text)
        assertEquals("2026-12-03", result.items[0].date)
        assertEquals("Physics", result.items[1].subject)
        assertEquals("Jan Kowalski", result.items[1].teacher)
    }


    @Test fun importsLessonBoundOtherAgendaEntriesAndPreservesLessonNumbers() {
        val result = repository(
            agendaBody = """{"HomeWorks":[
                {"Id":91,"Content":"Akademia Pana Kleksa - kartkówka z treści i początek omawiania lektury",
                 "Date":"2026-12-09","SubjectName":"Język polski","Category":{"Name":"kartkówka"},"Lesson":1},
                {"Id":92,"Content":"Nasza lekcja kleksografii - potrzebne będą materiały",
                 "Date":"2026-12-09","SubjectName":"Język polski","Category":{"Name":"Inne"},"Lesson":2},
                {"Id":93,"Content":"School trip","Date":"2026-12-09","Category":{"Name":"Wycieczka"}}
            ]}"""
        ).load() as LibrusHomeworkResult.Success

        assertEquals(listOf("librus-ex-91", "librus-ex-92"), result.items.map { it.id })
        assertEquals(listOf(1, 2), result.items.map { it.lessonNumber })
        assertEquals(listOf("kartkowka", "homework"), result.items.map { it.kind })
        assertEquals("kartkówka", result.items[0].category)
        assertEquals("Inne", result.items[1].category)
    }
    @Test fun importsOnlyTestAndExamEntriesFromTheGeneralAgenda() {
        val result = repository(
            body = """{"HomeWorkAssignments":[{"Id":70,"Text":"Homework","DueDate":"2026-12-03"}]}""",
            subjectsBody = """{"Subjects":[{"Id":14,"Name":"Biology"}]}""",
            agendaBody = """{"HomeWorks":[
                {"Id":81,"Content":"Chapter 4 test","Date":"2026-12-08","Subject":{"Id":14},
                 "Category":{"Id":5},"TimeFrom":"09:45:00"},
                {"Id":82,"Content":"School trip","Date":"2026-12-09","Category":{"Id":6}},
                {"Id":83,"Content":"Kartkówka","Date":"2026-12-10","SubjectName":"Mathematics",
                 "Category":{"Id":7}}
            ]}""",
            categoriesBody = """{"Categories":[
                {"Id":5,"Name":"Sprawdzian"},
                {"Id":6,"Name":"Wycieczka"},
                {"Id":7,"Name":"Kartkówka"}
            ]}"""
        ).load() as LibrusHomeworkResult.Success

        assertEquals(1, result.sourceCount)
        assertEquals(listOf("librus-hw-70", "librus-ex-81", "librus-ex-83"), result.items.map { it.id })
        assertEquals(listOf("homework", "sprawdzian", "kartkowka"), result.items.map { it.kind })
        assertEquals("Sprawdzian", result.items[1].category)
        assertEquals("Kartkówka", result.items[2].category)
        assertEquals("09:45", result.items[1].time)
        assertEquals("Biology", result.items[1].subject)
    }

    @Test fun resolvesSubjectIdsThroughTheGlobalSubjectsDirectory() {
        val result = repository(
            body = """{"HomeWorkAssignments":[
                {"Id":31,"Text":"Solve exercises","Subject":{"Id":12}}
            ]}""",
            subjectsBody = """{"Subjects":[
                {"Id":12,"Name":"Mathematics"},
                {"Id":13,"Name":"History"}
            ]}"""
        ).load() as LibrusHomeworkResult.Success

        assertEquals("Mathematics", result.items.single().subject)
    }


    @Test fun resolvesPrimitiveAndLessonSubjectReferencesThroughDirectory() {
        val result = repository(
            body = """{"HomeWorkAssignments":[
                {"Id":41,"Text":"Read","Subject":12},
                {"Id":42,"Text":"Write","Lesson":{"Subject":{"id":13}}}
            ]}""",
            subjectsBody = """{"Resources":{"Subjects":[
                {"Id":12,"Name":"Mathematics"},
                {"Id":13,"Name":"History"}
            ]}}"""
        ).load() as LibrusHomeworkResult.Success

        assertEquals(listOf("Mathematics", "History"), result.items.map { it.subject })
    }


    @Test fun infersHomeworkSubjectFromTimetableOnlyForUniqueTeacherMatches() {
        fun lesson(subject: String, teacher: String) = LibrusTimetableLesson(
            date = "2026-12-01",
            number = 1,
            subject = subject,
            teacher = teacher,
            room = "",
            start = "",
            end = "",
            cancelled = false,
            substitution = false,
            originalSubject = null,
            originalTeacher = null,
            originalRoom = null
        )
        val week = LibrusTimetableWeek(
            weekStart = "2026-11-30",
            timetable = JsonObject(emptyMap()),
            resources = null,
            days = mapOf("2026-12-01" to listOf(
                lesson("Mathematics", "Jan Kowalski"),
                lesson("Mathematics", "Jan Kowalski"),
                lesson("Biology", "Anna Nowak"),
                lesson("History", "Anna Nowak")
            ))
        )
        val teacherSubjects = LibrusHomeworkRepository.teacherSubjectMap(week)
        assertEquals("Mathematics", teacherSubjects["jan kowalski"])
        assertTrue("Ambiguous teacher must not be assigned a guessed subject", "anna nowak" !in teacherSubjects)

        val result = repository(
            body = """{"HomeWorkAssignments":[
                {"Id":51,"Text":"Solve","Teacher":{"Name":"Jan Kowalski"}},
                {"Id":52,"Text":"Read","Teacher":{"Name":"Anna Nowak"}}
            ]}"""
        ).load(teacherSubjects) as LibrusHomeworkResult.Success

        assertEquals("Mathematics", result.items[0].subject)
        assertEquals("", result.items[1].subject)
    }


    @Test fun teacherSubjectMapCombinesCurrentAndNextWeekWithoutGuessingAmbiguousTeachers() {
        fun week(start: String, date: String, lessons: List<Pair<String, String>>) =
            LibrusTimetableWeek(
                weekStart = start,
                timetable = JsonObject(emptyMap()),
                resources = null,
                days = mapOf(date to lessons.mapIndexed { index, pair ->
                    LibrusTimetableLesson(
                        date = date, number = index + 1, subject = pair.first, teacher = pair.second,
                        room = "", start = "", end = "", cancelled = false, substitution = false,
                        originalSubject = null, originalTeacher = null, originalRoom = null
                    )
                })
            )

        val current = week("2026-11-30", "2026-12-01", listOf(
            "Mathematics" to "Jan Kowalski",
            "History" to "Anna Nowak"
        ))
        val next = week("2026-12-07", "2026-12-08", listOf(
            "Geography" to "Piotr Zielinski",
            "Chemistry" to "Anna Nowak"
        ))

        val mapping = LibrusHomeworkRepository.teacherSubjectMap(listOf(current, next))

        assertEquals("Mathematics", mapping["jan kowalski"])
        assertEquals("Geography", mapping["piotr zielinski"])
        assertTrue("A teacher with different subjects across two weeks must remain unresolved",
            "anna nowak" !in mapping)
    }

    @Test fun resolvesIdOnlyHomeworkTeacherThroughGlobalUsersDirectory() {
        val teacherSubjects = mapOf("jan kowalski" to "Mathematics")
        val result = repository(
            body = """{"HomeWorkAssignments":[
                {"Id":61,"Text":"Solve equations","Teacher":{"Id":9}}
            ]}""",
            usersBody = """{"Users":[
                {"Id":9,"FirstName":"Jan","LastName":"Kowalski"}
            ]}"""
        ).load(teacherSubjects) as LibrusHomeworkResult.Success

        assertEquals("Jan Kowalski", result.items.single().teacher)
        assertEquals("Mathematics", result.items.single().subject)
    }

    @Test fun acceptsAlternateCollectionAndDoesNotTreatAgendaAsHomework() {
        val result = repository(body = """{"Resources":{"homeWorkAssignments":{"a":{"Id":1,"Text":"Task"}}}}""")
            .load() as LibrusHomeworkResult.Success
        assertEquals(1, result.items.size)
        assertEquals("Task", result.items.single().text)
    }

    @Test fun mapsUnauthorizedAndUnavailableResponses() {
        assertEquals(LibrusHomeworkResult.Unauthorized, repository(status = 401).load())
        assertEquals(LibrusHomeworkResult.Unknown, repository(status = 403).load())
        assertEquals(LibrusHomeworkResult.Unavailable, repository(status = 503).load())
        assertEquals(
            LibrusHomeworkResult.Unavailable,
            repository(failure = IOException("synthetic timeout")).load()
        )
    }

    @Test fun rejectsUnknownPayloadAndNonJson() {
        assertEquals(LibrusHomeworkResult.Unknown, repository(body = """{"HomeWorks":[]}""").load())
        assertEquals(LibrusHomeworkResult.Unknown, repository(contentType = "text/html").load())
    }

    @Test fun successfulEmptyCollectionIsNotAnError() {
        val result = repository().load() as LibrusHomeworkResult.Success
        assertTrue(result.items.isEmpty())
        assertEquals(0, result.sourceCount)
    }

    @Test fun storesAssignmentsAndRestoresThemAfterNetworkFailure() {
        val cache = FakeHomeworkCache()
        val online = repository(body = """{"HomeWorkAssignments":[{"Id":5,"Topic":"Read","SubjectName":"Biology"}]}""", cache = cache)
            .load() as LibrusHomeworkResult.Success
        assertEquals(1, online.items.size)
        assertEquals(online.items, cache.read())

        val offline = repository(failure = IOException("synthetic offline"), cache = cache)
            .load() as LibrusHomeworkResult.Success
        assertEquals(online.items, offline.items)
    }

    @Test fun doesNotUseCachedAssignmentsForUnauthorizedOrUnknownResponses() {
        val cache = FakeHomeworkCache().apply { write(listOf(LibrusHomework("cached", "Math", "Task", "2026-12-01", "Teacher"))) }
        assertEquals(LibrusHomeworkResult.Unauthorized, repository(status = 401, cache = cache).load())
        assertEquals(LibrusHomeworkResult.Unknown, repository(status = 403, cache = cache).load())
        assertEquals(LibrusHomeworkResult.Unknown, repository(body = """{"HomeWorks":[]}""", cache = cache).load())
    }

    private class FakeHomeworkCache : LibrusHomeworkCache {
        private var items: List<LibrusHomework>? = null
        override fun read(): List<LibrusHomework>? = items
        override fun write(items: List<LibrusHomework>) { this.items = items }
    }

}
