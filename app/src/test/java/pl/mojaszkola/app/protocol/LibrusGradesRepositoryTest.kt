package pl.mojaszkola.app.protocol

import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrusGradesRepositoryTest {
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
            {"id":"grades-categories","method":"GET","baseUrlId":"gateway","path":"/Grades/Categories"},
            {"id":"grading-system","method":"GET","baseUrlId":"gateway","path":"/GradingSystem"},
            {"id":"grades-standard","method":"GET","baseUrlId":"gateway","path":"/Grades",
             "pagination":{"nextLink":"Pages.Next","maxPages":10,"sameOrigin":true,"samePath":true,"httpsOnly":true,"detectLoops":true}},
            {"id":"units","method":"GET","baseUrlId":"gateway","path":"/Units"},
            {"id":"subjects","method":"GET","baseUrlId":"gateway","path":"/Subjects"},
            {"id":"users","method":"GET","baseUrlId":"gateway","path":"/Users"},
            {"id":"grades-point","method":"GET","baseUrlId":"gateway","path":"/PointGrades"},
            {"id":"grades-point-categories","method":"GET","baseUrlId":"gateway","path":"/PointGrades/Categories"},
            {"id":"grades-point-comments","method":"GET","baseUrlId":"gateway","path":"/PointGrades/Comments"},
            {"id":"grades-descriptive","method":"GET","baseUrlId":"gateway","path":"/DescriptiveGrades"},
            {"id":"grades-descriptive-skills","method":"GET","baseUrlId":"gateway","path":"/DescriptiveGrades/Skills"},
            {"id":"grades-descriptive-comments","method":"GET","baseUrlId":"gateway","path":"/DescriptiveGrades/Comments"},
            {"id":"grades-text","method":"GET","baseUrlId":"gateway","path":"/BaseTextGrades"},
            {"id":"grades-text-categories","method":"GET","baseUrlId":"gateway","path":"/TextGrades/Categories"},
            {"id":"grades-behaviour","method":"GET","baseUrlId":"gateway","path":"/BehaviourGrades/Points"},
            {"id":"grades-behaviour-types","method":"GET","baseUrlId":"gateway","path":"/BehaviourGrades/Types"},
            {"id":"grades-behaviour-comments","method":"GET","baseUrlId":"gateway","path":"/BehaviourGrades/Points/Comments"}
          ],
          "compatibility":{"engineApiLevel":1,"catalogExecutable":false,"arbitraryRemoteCode":false}
        }
        """.trimIndent()
    )
    private val endpoints = ProtocolEndpointCatalog.from(catalog)
    private val factory = ProtocolRequestFactory(endpoints, ProtocolUrlResolver(catalog, endpoints))

    private fun repository(
        handler: (okhttp3.Request) -> LibrusAuthenticationHttpResponse
    ): LibrusGradesRepository = repository(handler, null)

    private fun repository(
        handler: (okhttp3.Request) -> LibrusAuthenticationHttpResponse,
        cache: LibrusGradesCache?
    ): LibrusGradesRepository {
        val standardResponseBodies = mutableSetOf<String>()
        return LibrusGradesRepository(factory, LibrusAuthenticationExecutor { request ->
            val path = request.url.encodedPath.removePrefix("/gateway/api/2.0")
            val response = handler(request)
            if (path == "/Grades") {
                response.body?.let(standardResponseBodies::add)
                response
            } else if (response.body != null && response.body in standardResponseBodies) {
                val emptyBody = when (path) {
                    "/Units" -> """{"Units":[]}"""
                    "/PointGrades/Categories", "/TextGrades/Categories" -> """{"Categories":[]}"""
                    "/DescriptiveGrades/Skills" -> """{"Skills":[]}"""
                    "/BehaviourGrades/Types" -> """{"Types":[]}"""
                    "/PointGrades/Comments", "/DescriptiveGrades/Comments", "/BehaviourGrades/Points/Comments" ->
                        """{"Comments":[]}"""
                    else -> """{"Grades":[]}"""
                }
                LibrusAuthenticationHttpResponse(200, emptyBody, "application/json", null, request.url)
            } else {
                response
            }
        }, cache)
    }

    @Test fun appliesCategoryWeightAndSchoolGradeRulesToStandardGrades() {
        val result = repository { request ->
            val path = request.url.encodedPath.removePrefix("/gateway/api/2.0")
            val body = when (path) {
                "/Grades" -> """{"Grades":[
                    {"Id":1,"Grade":"5","SubjectName":"Math","Category":{"Id":10,"Name":"Test"},"Semester":"I"},
                    {"Id":2,"Grade":"4+","SubjectName":"Math","Category":{"Id":11,"Name":"Quiz"},"Semester":"I"},
                    {"Id":3,"Grade":"6","SubjectName":"Math","Category":{"Id":12,"Name":"Optional"},"Semester":"I"},
                    {"Id":4,"Grade":"6","SubjectName":"Math","Category":{"Id":13,"Name":"Final"},"Semester":"I","IsFinal":true}
                ]}"""
                "/Grades/Categories" -> """{"Categories":[
                    {"Id":10,"Name":"Test","Weight":2,"CountToTheAverage":true},
                    {"Id":11,"Name":"Quiz","Weight":"1,5","CountToTheAverage":true},
                    {"Id":12,"Name":"Optional","Weight":1,"CountToTheAverage":false},
                    {"Id":13,"Name":"Final","Weight":1,"CountToTheAverage":true}
                ]}"""
                "/GradingSystem" -> """{"GradingSystem":{"plusValue":0.75,"minusValue":"0.5","countZero":true}}"""
                "/Subjects" -> """{"Subjects":[]}"""
                "/Users" -> """{"Users":[]}"""
                "/Units" -> """{"Units":[]}"""
                "/BaseTextGrades", "/BehaviourGrades/Points" -> """{"Grades":[]}"""
                else -> throw AssertionError("Unexpected endpoint: $path")
            }
            LibrusAuthenticationHttpResponse(200, body, "application/json", null, request.url)
        }.load() as LibrusGradesResult.Success

        val byId = result.grades.associateBy { it.id }
        assertEquals(2.0, byId.getValue("librus-standard-1").weight, 0.001)
        assertEquals(1.5, byId.getValue("librus-standard-2").weight, 0.001)
        assertEquals(false, byId.getValue("librus-standard-3").countsToAverage)
        assertEquals(false, byId.getValue("librus-standard-4").countsToAverage)
        assertEquals(0.75, byId.getValue("librus-standard-2").plusValue, 0.001)
        assertEquals(0.5, byId.getValue("librus-standard-2").minusValue, 0.001)
        assertEquals(true, byId.getValue("librus-standard-2").countZero)
    }

    @Test fun parsesStandardGradesAndResolvesSubjectResources() {
        val result = repository { request ->
            LibrusAuthenticationHttpResponse(200, """
              {"Grades":[
                {"Id":7,"Grade":"5-","Subject":{"Id":12},"Category":{"Name":"Test"},
                 "Date":"01.12.2026","Semester":{"Name":"I"},"Teacher":{"FirstName":"Jan","LastName":"Kowalski"},
                 "Comment":"Poprawna praca"},
                {"Id":8,"Grade":"+","Subject":{"Name":"Mathematics"}}
              ],"Resources":{"Subjects":[{"Id":12,"Name":"Physics"}]}}
            """.trimIndent(), "application/json", null, request.url)
        }.load() as LibrusGradesResult.Success

        assertEquals(1, result.pageCount)
        assertEquals(2, result.grades.size)
        assertEquals("5-", result.grades[0].value)
        assertEquals("Physics", result.grades[0].subject)
        assertEquals("2026-12-01", result.grades[0].date)
        assertEquals("Jan Kowalski", result.grades[0].teacher)
        assertEquals("+", result.grades[1].value)
    }

    @Test fun resolvesStandardAndAdditionalGradeTeacherIdsThroughUsersDirectory() {
        val result = repository { request ->
            val path = request.url.encodedPath.removePrefix("/gateway/api/2.0")
            val body = when (path) {
                "/Grades" -> """{"Grades":[{"Id":901,"Grade":"5","SubjectName":"Math","Teacher":{"Id":20}}]}"""
                "/Subjects" -> """{"Subjects":[]}"""
                "/Users" -> """{"Users":[
                    {"Id":20,"FirstName":"Jan","LastName":"Kowalski"},
                    {"Id":21,"FirstName":"Anna","LastName":"Nowak"}
                ]}"""
                "/Units" -> """{"Units":[{"GradesSettings":{"PointGradesEnabled":true}}]}"""
                "/PointGrades" -> """{"Grades":[{"Id":902,"Grade":"9","GradeValue":9,"SubjectName":"Math","AddedBy":{"Id":21}}]}"""
                "/PointGrades/Categories" -> """{"Categories":[]}"""
                "/PointGrades/Comments" -> """{"Comments":[]}"""
                "/BaseTextGrades", "/BehaviourGrades/Points" -> """{"Grades":[]}"""
                else -> throw AssertionError("Unexpected endpoint: $path")
            }
            LibrusAuthenticationHttpResponse(200, body, "application/json", null, request.url)
        }.load() as LibrusGradesResult.Success

        assertEquals("Jan Kowalski", result.grades.single { it.id == "librus-standard-901" }.teacher)
        assertEquals("Anna Nowak", result.grades.single { it.id == "librus-point-902" }.teacher)
    }

    @Test fun keepsGradeDateSeparateFromTheDateItWasAdded() {
        val result = repository { request ->
            val path = request.url.encodedPath.removePrefix("/gateway/api/2.0")
            val body = when (path) {
                "/Grades" -> """{"Grades":[{"Id":201,"Grade":"5","SubjectName":"Math","Date":"01.12.2026","AddDate":"02.12.2026"}]}"""
                "/Subjects" -> """{"Subjects":[]}"""
                "/Units" -> """{"Units":[]}"""
                "/BaseTextGrades", "/BehaviourGrades/Points" -> """{"Grades":[]}"""
                else -> throw AssertionError("Unexpected endpoint: $path")
            }
            LibrusAuthenticationHttpResponse(200, body, "application/json", null, request.url)
        }.load() as LibrusGradesResult.Success

        assertEquals("2026-12-01", result.grades.single().date)
        assertEquals("2026-12-02", result.grades.single().addedDate)
    }

    @Test fun resolvesSubjectIdsThroughTheSubjectsDirectory() {
        val result = repository { request ->
            val path = request.url.encodedPath.removePrefix("/gateway/api/2.0")
            val body = when (path) {
                "/Grades" -> """{"Grades":[{"Id":101,"Grade":"5","Subject":{"Id":12}}]}"""
                "/Subjects" -> """{"Subjects":[{"Id":12,"Name":"Mathematics"},{"Id":13,"Name":"History"}]}"""
                "/Units" -> """{"Units":[]}"""
                "/BaseTextGrades" -> """{"Grades":[{"Id":102,"Grade":"very good","Subject":{"Id":13}}]}"""
                "/TextGrades/Categories" -> """{"Categories":[]}"""
                "/BehaviourGrades/Points" -> """{"Grades":[]}"""
                else -> throw AssertionError("Unexpected endpoint: $path")
            }
            LibrusAuthenticationHttpResponse(200, body, "application/json", null, request.url)
        }.load() as LibrusGradesResult.Success

        assertEquals("Mathematics", result.grades.first { it.id == "librus-standard-101" }.subject)
        assertEquals("History", result.grades.first { it.id == "librus-text-102" }.subject)
    }

    @Test fun followsOnlySameOriginSamePathPages() {
        val requested = mutableListOf<String>()
        val result = repository { request ->
            requested += request.url.toString()
            if (request.url.queryParameter("cursor") == null) {
                LibrusAuthenticationHttpResponse(200, """
                  {"Grades":[{"Id":1,"Grade":"4","SubjectName":"Math"}],
                   "Pages":{"Next":{"Url":"?cursor=next"}}}
                """.trimIndent(), "application/json", null, request.url)
            } else {
                LibrusAuthenticationHttpResponse(200, """{"Grades":[{"Id":2,"Grade":"6"}]}""",
                    "application/json", null, request.url)
            }
        }.load() as LibrusGradesResult.Success
        assertEquals(2, result.pageCount)
        assertEquals(2, result.grades.size)
        assertEquals(2, requested.count { it.substringBefore("?").endsWith("/gateway/api/2.0/Grades") })
    }

    @Test fun rejectsUntrustedPaginationAndRepeatedLinks() {
        val external = repository { request ->
            LibrusAuthenticationHttpResponse(200, """
              {"Grades":[],"Pages":{"Next":"https://example.com/Grades?page=2"}}
            """.trimIndent(), "application/json", null, request.url)
        }.load()
        assertEquals(LibrusGradesResult.Unknown, external)
    }

    @Test fun mapsAuthenticationServerAndNetworkFailures() {
        assertEquals(LibrusGradesResult.Unauthorized, repository { request ->
            LibrusAuthenticationHttpResponse(401, null, "application/json", null, request.url)
        }.load())
        assertEquals(LibrusGradesResult.Unknown, repository { request ->
            LibrusAuthenticationHttpResponse(403, null, "application/json", null, request.url)
        }.load())
        assertEquals(LibrusGradesResult.Unavailable, repository { request ->
            LibrusAuthenticationHttpResponse(503, null, "application/json", null, request.url)
        }.load())
        assertEquals(LibrusGradesResult.Unavailable,
            LibrusGradesRepository(factory, LibrusAuthenticationExecutor { throw IOException("offline") }).load())
    }


    @Test fun loadsOptionalGradeSourcesUsingUnitsFlagsAndLookupCollections() {
        val requested = mutableListOf<String>()
        val result = repository { request ->
            val path = request.url.encodedPath.removePrefix("/gateway/api/2.0")
            requested += path
            val body = when (path) {
                "/Grades" -> """{"Grades":[{"Id":1,"Grade":"5","SubjectName":"Math"}]}"""
                "/Units" -> """{"Units":[{"GradesSettings":{"PointGradesEnabled":true,"DescriptiveGradesEnabled":true}}]}"""
                "/PointGrades" -> """{"Grades":[{"Id":21,"Grade":"8","GradeValue":8,"SubjectName":"Math","Category":{"Id":4},"Comments":[{"Id":9}]}]}"""
                "/PointGrades/Categories" -> """{"Categories":[{"Id":4,"Name":"Test","ValueTo":10}]}"""
                "/PointGrades/Comments" -> """{"Comments":[{"Id":9,"Text":"Good work"}]}"""
                "/DescriptiveGrades" -> """{"Grades":[{"Id":22,"Map":"B","Grade":"2-5","SubjectName":"Math","Skill":{"Id":5},"Date":"03.12.2026"}]}"""
                "/DescriptiveGrades/Skills" -> """{"Skills":[{"Id":5,"Name":"Reading"}]}"""
                "/DescriptiveGrades/Comments" -> """{"Comments":[]}"""
                "/BaseTextGrades" -> """{"Grades":[{"Id":23,"Grade":"bardzo dobrze","SubjectName":"Polish","Category":{"Id":7}}]}"""
                "/TextGrades/Categories" -> """{"Categories":[{"Id":7,"Name":"Description"}]}"""
                "/BehaviourGrades/Points" -> """{"Grades":[{"Id":24,"BehaviourGrade":{"Id":3},"Date":"04.12.2026","Comments":[{"Id":10}]}]}"""
                "/BehaviourGrades/Types" -> """{"Types":[{"Id":3,"Shortcut":"+"}]}"""
                "/BehaviourGrades/Points/Comments" -> """{"Comments":[{"Id":10,"Text":"Helpful"}]}"""
                else -> throw AssertionError("Unexpected endpoint: $path")
            }
            LibrusAuthenticationHttpResponse(200, body, "application/json", null, request.url)
        }.load() as LibrusGradesResult.Success

        assertEquals(listOf("standard", "point", "descriptive", "text", "behaviour"),
            result.grades.map { it.sourceType })
        assertEquals("Test", result.grades[1].category)
        assertTrue(result.grades[1].comment.contains("Good work"))
        assertEquals("B", result.grades[2].value)
        assertEquals("Reading", result.grades[2].category)
        assertEquals("bardzo dobrze", result.grades[3].value)
        assertEquals("Description", result.grades[3].category)
        assertEquals("Zachowanie", result.grades[4].subject)
        assertEquals("+", result.grades[4].value)
        assertTrue(result.grades[4].comment.contains("Helpful"))
        assertTrue(requested.contains("/Units"))
        assertTrue(requested.contains("/PointGrades"))
        assertTrue(requested.contains("/DescriptiveGrades"))
    }

    @Test fun calculatesPointGradePercentageFromGradeValueAndCategoryMaximum() {
        val result = repository { request ->
            val path = request.url.encodedPath.removePrefix("/gateway/api/2.0")
            val body = when (path) {
                "/Grades" -> """{"Grades":[]}"""
                "/Units" -> """{"Units":[{"GradesSettings":{"PointGradesEnabled":true}}]}"""
                "/PointGrades" -> """{"Grades":[
                    {"Id":301,"Grade":"9,5","GradeValue":"9.5","Category":{"Id":4},"SubjectName":"Math"},
                    {"Id":302,"Grade":"8","GradeValue":8,"Category":{"Id":4},"SubjectName":"Math"},
                    {"Id":303,"Grade":"5","GradeValue":5,"Category":{"Id":5},"SubjectName":"Math"},
                    {"Id":304,"Grade":"11","GradeValue":11,"Category":{"Id":4},"SubjectName":"Math"}
                ]}"""
                "/PointGrades/Categories" -> """{"Categories":[
                    {"Id":4,"Name":"Test","ValueFrom":0,"ValueTo":10},
                    {"Id":5,"Name":"No maximum","ValueFrom":0}
                ]}"""
                "/PointGrades/Comments" -> """{"Comments":[]}"""
                "/BaseTextGrades", "/BehaviourGrades/Points" -> """{"Grades":[]}"""
                else -> throw AssertionError("Unexpected endpoint: $path")
            }
            LibrusAuthenticationHttpResponse(200, body, "application/json", null, request.url)
        }.load() as LibrusGradesResult.Success

        val byId = result.grades.associateBy { it.id }
        assertEquals(95.0, byId.getValue("librus-point-301").percentage!!, 0.001)
        assertEquals(80.0, byId.getValue("librus-point-302").percentage!!, 0.001)
        assertEquals(null, byId.getValue("librus-point-303").percentage)
        assertEquals(null, byId.getValue("librus-point-304").percentage)
    }

    @Test fun doesNotRequestDisabledPointOrDescriptiveGradeSources() {
        val requested = mutableListOf<String>()
        val result = repository { request ->
            val path = request.url.encodedPath.removePrefix("/gateway/api/2.0")
            requested += path
            val body = when (path) {
                "/Grades" -> """{"Grades":[]}"""
                "/Units" -> """{"Units":[{"GradesSettings":{"PointGradesEnabled":false,"DescriptiveGradesEnabled":false}}]}"""
                "/BaseTextGrades" -> """{"Grades":[]}"""
                "/BehaviourGrades/Points" -> """{"Grades":[]}"""
                else -> throw AssertionError("Disabled or unexpected endpoint requested: $path")
            }
            LibrusAuthenticationHttpResponse(200, body, "application/json", null, request.url)
        }.load()
        assertTrue(result is LibrusGradesResult.Success)
        assertTrue(!requested.contains("/PointGrades"))
        assertTrue(!requested.contains("/DescriptiveGrades"))
    }


    @Test fun persistsSuccessfulGradesAndUsesCacheOnlyForNetworkFailuresOrServerErrors() {
        var stored: LibrusGradesCacheSnapshot? = null
        val cache = object : LibrusGradesCache {
            override fun read(): LibrusGradesCacheSnapshot? = stored
            override fun write(snapshot: LibrusGradesCacheSnapshot) { stored = snapshot }
        }
        val fresh = repository({ request ->
            val path = request.url.encodedPath.removePrefix("/gateway/api/2.0")
            val body = when (path) {
                "/Grades" -> """{"Grades":[{"Id":77,"Grade":"6","SubjectName":"Mathematics"}]}"""
                "/Units" -> """{"Units":[]}"""
                "/BaseTextGrades", "/BehaviourGrades/Points" -> """{"Grades":[]}"""
                else -> throw AssertionError("Unexpected endpoint: $path")
            }
            LibrusAuthenticationHttpResponse(200, body, "application/json", null, request.url)
        }, cache).load() as LibrusGradesResult.Success

        assertEquals(1, stored?.grades?.size)
        assertEquals(fresh.grades, stored?.grades)
        val offline = LibrusGradesRepository(factory, LibrusAuthenticationExecutor {
            throw IOException("offline")
        }, cache).load() as LibrusGradesResult.Success
        assertEquals(fresh.grades, offline.grades)

        val serverFallback = repository({ request ->
            LibrusAuthenticationHttpResponse(503, null, "application/json", null, request.url)
        }, cache).load() as LibrusGradesResult.Success
        assertEquals(fresh.grades, serverFallback.grades)
    }

    @Test fun cacheNeverMasksUnauthorizedOrInvalidGradeResponses() {
        val cache = object : LibrusGradesCache {
            override fun read() = LibrusGradesCacheSnapshot(
                listOf(LibrusGrade("cached", "5", "Math", "", "", "", "", "")), 1
            )
            override fun write(snapshot: LibrusGradesCacheSnapshot) = Unit
        }
        assertEquals(LibrusGradesResult.Unauthorized, repository({ request ->
            LibrusAuthenticationHttpResponse(401, null, "application/json", null, request.url)
        }, cache).load())
        assertEquals(LibrusGradesResult.Unknown, repository({ request ->
            LibrusAuthenticationHttpResponse(200, """{"Unexpected":[]}""", "application/json", null, request.url)
        }, cache).load())
        assertEquals(LibrusGradesResult.Unknown, repository({ request ->
            LibrusAuthenticationHttpResponse(403, null, "application/json", null, request.url)
        }, cache).load())
    }

    @Test fun rejectsUnknownPayloadAndNonJsonContent() {
        assertEquals(LibrusGradesResult.Unknown, repository { request ->
            LibrusAuthenticationHttpResponse(200, """{"ItemsUnknown":[]}""", "application/json", null, request.url)
        }.load())
        assertEquals(LibrusGradesResult.Unknown, repository { request ->
            LibrusAuthenticationHttpResponse(200, """{"Grades":[]}""", "text/html", null, request.url)
        }.load())
    }

    @Test fun marksTeacherForecastsAndSemesterGradesSeparatelyAndHonoursAverageFlag() {
        val result = repository { request ->
            val path = request.url.encodedPath.removePrefix("/gateway/api/2.0")
            val body = when (path) {
                "/Grades" -> """{"Grades":[
                    {"Id":801,"Grade":"95","SubjectName":"German","Category":{"Id":10,"Name":"Test"}},
                    {"Id":802,"Grade":"Ocena 5","SubjectName":"German","Category":{"Id":11,"Name":"przewidywana śródroczna"}},
                    {"Id":803,"Grade":"5","SubjectName":"German","Category":{"Id":12,"Name":"śródroczna"}},
                    {"Id":804,"Grade":"87","SubjectName":"German","Category":{"Id":13,"Name":"Optional"}}
                ]}"""
                "/Grades/Categories" -> """{"Categories":[
                    {"Id":10,"Name":"Test","Weight":1,"CountToTheAverage":true},
                    {"Id":11,"Name":"przewidywana śródroczna","Weight":1,"CountToTheAverage":true},
                    {"Id":12,"Name":"śródroczna","Weight":1,"CountToTheAverage":true},
                    {"Id":13,"Name":"Optional","Weight":1,"CountToTheAverage":false}
                ]}"""
                "/GradingSystem" -> """{"GradingSystem":{"plusValue":0.5,"minusValue":0.25,"countZero":false}}"""
                "/Subjects" -> """{"Subjects":[]}"""
                "/Users" -> """{"Users":[]}"""
                "/Units" -> """{"Units":[]}"""
                "/BaseTextGrades", "/BehaviourGrades/Points" -> """{"Grades":[]}"""
                else -> throw AssertionError("Unexpected endpoint: $path")
            }
            LibrusAuthenticationHttpResponse(200, body, "application/json", null, request.url)
        }.load() as LibrusGradesResult.Success

        val byId = result.grades.associateBy { it.id }
        assertEquals(true, byId.getValue("librus-standard-801").countsToAverage)
        assertEquals(true, byId.getValue("librus-standard-802").isForecast)
        assertEquals(false, byId.getValue("librus-standard-802").countsToAverage)
        assertEquals(true, byId.getValue("librus-standard-803").isFinalGrade)
        assertEquals(false, byId.getValue("librus-standard-803").countsToAverage)
        assertEquals(false, byId.getValue("librus-standard-804").countsToAverage)
    }

}
