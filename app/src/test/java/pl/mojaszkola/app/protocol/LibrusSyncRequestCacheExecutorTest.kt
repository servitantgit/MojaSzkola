package pl.mojaszkola.app.protocol

import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrusSyncRequestCacheExecutorTest {
    @Test
    fun reusesSuccessfulSubjectsResponseWithinSync() {
        val delegate = FakeExecutor()
        val executor = LibrusSyncRequestCacheExecutor(delegate)
        val request = request("https://api.librus.pl/2.0/Subjects")

        val first = executor.execute(request)
        val second = executor.execute(request)

        assertSame(first, second)
        assertEquals(1, delegate.calls)
        assertEquals(1, executor.directoryCacheHitCount)
    }

    @Test
    fun reusesSuccessfulUsersResponseWithinSync() {
        val delegate = FakeExecutor()
        val executor = LibrusSyncRequestCacheExecutor(delegate)
        val request = request("https://api.librus.pl/2.0/Users")

        executor.execute(request)
        executor.execute(request)

        assertEquals(1, delegate.calls)
        assertEquals(1, executor.directoryCacheHitCount)
    }


    @Test
    fun reusesSuccessfulCategoriesResponseWithinSync() {
        val delegate = FakeExecutor()
        val executor = LibrusSyncRequestCacheExecutor(delegate)
        val request = request("https://api.librus.pl/2.0/Categories")

        val first = executor.execute(request)
        val second = executor.execute(request)

        assertSame(first, second)
        assertEquals(1, delegate.calls)
        assertEquals(1, executor.directoryCacheHitCount)
    }

    @Test
    fun doesNotMergeDifferentDirectoryUrlsOrQueryParameters() {
        val delegate = FakeExecutor()
        val executor = LibrusSyncRequestCacheExecutor(delegate)

        executor.execute(request("https://api.librus.pl/2.0/Subjects"))
        executor.execute(request("https://api.librus.pl/2.0/Subjects?page=2"))

        assertEquals(2, delegate.calls)
        assertEquals(0, executor.directoryCacheHitCount)
    }

    @Test
    fun doesNotCacheFailedOrNonJsonDirectoryResponses() {
        val unauthorized = FakeExecutor(statusCode = 401)
        val unauthorizedCache = LibrusSyncRequestCacheExecutor(unauthorized)
        val subjects = request("https://api.librus.pl/2.0/Subjects")
        unauthorizedCache.execute(subjects)
        unauthorizedCache.execute(subjects)
        assertEquals(2, unauthorized.calls)

        val html = FakeExecutor(contentType = "text/html")
        val htmlCache = LibrusSyncRequestCacheExecutor(html)
        val users = request("https://api.librus.pl/2.0/Users")
        htmlCache.execute(users)
        htmlCache.execute(users)
        assertEquals(2, html.calls)
    }

    @Test
    fun trackerCountsEachHttpRequestByEndpointAndStatus() {
        val tracker = LibrusSyncNetworkRequestTracker()
        tracker.recordRequest("api.librus.pl", "/2.0/Subjects")
        tracker.recordResponse(exchange("/2.0/Subjects", 200))
        tracker.recordRequest("api.librus.pl", "/2.0/Subjects")
        tracker.recordResponse(exchange("/2.0/Subjects", 304))
        tracker.recordRequest("api.librus.pl", "/2.0/Users")
        tracker.recordResponse(exchange("/2.0/Users", 200))
        tracker.recordRequest("synergia.librus.pl", "/gateway/api/2.0/Auth/UserInfo/student-1")
        tracker.recordResponse(exchange("/gateway/api/2.0/Auth/UserInfo/student-1", 403))
        tracker.recordRequest(
            "wiadomosci.librus.pl",
            "/api/inbox/messages",
            LibrusSyncNetworkRequestTracker.TrafficSource.MAILBOX
        )
        tracker.recordResponse(
            exchange("/api/inbox/messages", 200),
            LibrusSyncNetworkRequestTracker.TrafficSource.MAILBOX
        )

        val snapshot = tracker.snapshot()
        assertEquals(5, snapshot.totalRequests)
        assertEquals(4, snapshot.requestsBySource[LibrusSyncNetworkRequestTracker.TrafficSource.DASHBOARD])
        assertEquals(1, snapshot.requestsBySource[LibrusSyncNetworkRequestTracker.TrafficSource.MAILBOX])
        assertEquals(1, snapshot.statusesBySource[LibrusSyncNetworkRequestTracker.TrafficSource.MAILBOX]?.get(200))
        assertEquals(2, snapshot.byEndpoint["Subjects"])
        assertEquals(1, snapshot.byEndpoint["Users"])
        assertEquals(1, snapshot.byEndpoint["AuthUserInfo"])
        assertEquals(1, snapshot.byEndpointStatus["AuthUserInfo"]?.get(403))
        assertEquals(1, snapshot.endpointStatusesBySource[LibrusSyncNetworkRequestTracker.TrafficSource.DASHBOARD]
            ?.get("AuthUserInfo")?.get(403))
        assertEquals(1, snapshot.endpointStatusesBySource[LibrusSyncNetworkRequestTracker.TrafficSource.MAILBOX]
            ?.get("MailboxInbox")?.get(200))
        assertEquals(3, snapshot.byStatus[200])
        assertEquals(1, snapshot.byStatus[304])

        val log = tracker.summaryLine(directoryCacheHits = 4)
        assertTrue(log.contains("dataHttpRequests=5"))
        assertTrue(log.contains("dashboardHttpRequests=4"))
        assertTrue(log.contains("mailboxHttpRequests=1"))
        assertTrue(log.contains("dashboardResponseStatuses=200:2,304:1,403:1"))
        assertTrue(log.contains("mailboxResponseStatuses=200:1"))
        assertTrue(log.contains("directoryCacheHits=4"))
        assertTrue(log.contains("Subjects:2"))
        assertTrue(log.contains("Users:1"))
        assertTrue(log.contains("AuthUserInfo:1"))
        assertTrue(log.contains("endpointStatuses="))
        assertTrue(log.contains("dashboardEndpointStatuses="))
        assertTrue(log.contains("mailboxEndpointStatuses=MailboxInbox:200:1"))
        assertTrue(log.contains("dashboardEndpointStatuses="))
        assertTrue(log.contains("AuthUserInfo:403=1"))
        assertTrue(log.contains("200:3"))
        assertTrue(log.contains("304:1"))
    }

    @Test
    fun trackerKeepsDistinctNestedLibrusEndpointPaths() {
        val tracker = LibrusSyncNetworkRequestTracker()
        val paths = listOf(
            "/gateway/api/2.0/HomeWorks/Categories" to "HomeworkCategories",
            "/gateway/api/2.0/Grades/Categories" to "GradesCategories",
            "/gateway/api/2.0/PointGrades/Categories" to "PointGradesCategories",
            "/gateway/api/2.0/TextGrades/Categories" to "TextGradesCategories",
            "/gateway/api/2.0/PointGrades/Comments" to "PointGradesComments",
            "/gateway/api/2.0/DescriptiveGrades/Skills" to "DescriptiveGradesSkills",
            "/gateway/api/2.0/DescriptiveGrades/Comments" to "DescriptiveGradesComments",
            "/gateway/api/2.0/BehaviourGrades/Points" to "BehaviourGradesPoints",
            "/gateway/api/2.0/BehaviourGrades/Types" to "BehaviourGradesTypes",
            "/gateway/api/2.0/BehaviourGrades/Points/Comments" to "BehaviourGradesPointComments",
            "/gateway/api/2.0/GradingSystem" to "GradingSystem"
        )

        paths.forEach { (path, expectedEndpoint) ->
            tracker.recordRequest("synergia.librus.pl", path)
            tracker.recordResponse(exchange(path, 200))
            assertEquals(1, tracker.snapshot().byEndpoint[expectedEndpoint])
        }
        assertEquals(paths.size, tracker.snapshot().totalRequests)
        assertTrue(tracker.summaryLine(0).contains("GradingSystem:1"))
    }


    @Test
    fun trackerLabelsMessagesCollectionApiSeparatelyFromOtherSynergiaCalls() {
        val tracker = LibrusSyncNetworkRequestTracker()
        tracker.recordRequest("synergia.librus.pl", "/gateway/api/2.0/Messages")
        tracker.recordResponse(exchange(
            "/gateway/api/2.0/Messages",
            401,
            host = "synergia.librus.pl"
        ))
        tracker.recordRequest("synergia.librus.pl", "/gateway/api/2.0/Messages/123")
        tracker.recordResponse(exchange(
            "/gateway/api/2.0/Messages/123",
            200,
            host = "synergia.librus.pl"
        ))

        val snapshot = tracker.snapshot()
        assertEquals(1, snapshot.byEndpoint["MailboxMessagesApi"])
        assertEquals(1, snapshot.byEndpoint["MailboxMessageDetail"])
        assertEquals(1, snapshot.byEndpointStatus["MailboxMessagesApi"]?.get(401))
        assertTrue(tracker.summaryLine(0).contains("MailboxMessagesApi:401=1"))
    }

    @Test
    fun trackerUsesSafeSpecificLabelsForOauthAuthorizationAndKnownHostRoots() {
        val tracker = LibrusSyncNetworkRequestTracker()
        tracker.recordRequest("api.librus.pl", "/OAuth/Authorization")
        tracker.recordResponse(exchange("/OAuth/Authorization", 302, host = "api.librus.pl"))
        tracker.recordRequest("portal.librus.pl", "/")
        tracker.recordResponse(exchange("/", 200, host = "portal.librus.pl"))

        val snapshot = tracker.snapshot()
        assertEquals(1, snapshot.byEndpoint["OAuthAuthorization"])
        assertEquals(1, snapshot.byEndpoint["PortalRoot"])
        assertTrue(tracker.summaryLine(0).contains("OAuthAuthorization:302=1"))
    }

    private fun request(url: String): Request = Request.Builder()
        .url(url)
        .header("Accept", "application/json")
        .get()
        .build()

    private fun exchange(path: String, status: Int, host: String = "api.librus.pl") = LibrusHttpExchangeDiagnostic(
        requestHost = host,
        requestPath = path,
        statusCode = status,
        location = null,
        requestCookies = emptyList(),
        responseCookieNames = emptySet(),
        bodyLengthBytes = 20
    )

    private class FakeExecutor(
        private val statusCode: Int = 200,
        private val contentType: String = "application/json",
        private val body: String = """{"Items":[]}"""
    ) : LibrusAuthenticationExecutor {
        var calls = 0
        override fun execute(request: Request): LibrusAuthenticationHttpResponse {
            calls++
            return LibrusAuthenticationHttpResponse(
                statusCode = statusCode,
                body = body,
                contentType = contentType,
                location = null,
                finalUrl = request.url
            )
        }
    }
}
