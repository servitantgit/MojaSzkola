package pl.mojaszkola.app.protocol

import java.io.IOException
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrusSessionRefresherTest {
    private val gateway = "https://synergia.librus.pl/gateway/api/2.0/Me".toHttpUrl()

    @Test
    fun acceptsRefreshOnlyWhenResponseSetsUsableOauthCookie() {
        val jar = LibrusCookieJar().apply { restoreCookies(requiredCookies()) }
        val executor = LibrusAuthenticationExecutor { request ->
            assertEquals(LibrusSessionRefresher.REFRESH_URL, request.url)
            saveRefreshedCookies(jar, request.url)
            LibrusAuthenticationHttpResponse(
                statusCode = 200,
                body = "",
                contentType = "text/plain",
                location = null,
                finalUrl = request.url,
                setCookieNames = setOf("oauth_token", "SDZIENNIKSID")
            )
        }

        val result = LibrusSessionRefresher(jar, executor).refresh(gateway)

        assertEquals(LibrusSessionRefreshResult.Refreshed, result)
        assertTrue(jar.hasCookie(gateway, "oauth_token"))
        assertTrue(jar.hasRequiredSessionCookies(gateway))
    }

    @Test
    fun acceptsOauthTokenReturnedInRefreshResponseBody() {
        val jar = LibrusCookieJar().apply { restoreCookies(requiredCookies()) }
        val executor = LibrusAuthenticationExecutor { request ->
            LibrusAuthenticationHttpResponse(
                statusCode = 200,
                body = """{"oauth_token":"body-token"}""",
                contentType = "application/json",
                location = null,
                finalUrl = request.url
            )
        }

        val result = LibrusSessionRefresher(jar, executor).refresh(gateway)

        assertEquals(LibrusSessionRefreshResult.Refreshed, result)
        assertTrue(jar.hasCookie(gateway, "oauth_token"))
        assertEquals("body-token", jar.snapshotCookies().first { it.name == "oauth_token" }.value)
    }

    @Test
    fun doesNotAcceptHttp200WithoutOauthCookie() {
        val jar = LibrusCookieJar().apply { restoreCookies(requiredCookies()) }
        val executor = LibrusAuthenticationExecutor { request ->
            LibrusAuthenticationHttpResponse(200, "", "text/plain", null, request.url)
        }
        assertEquals(LibrusSessionRefreshResult.NotRefreshed, LibrusSessionRefresher(jar, executor).refresh(gateway))
    }

    @Test
    fun doesNotAcceptNonSuccessfulRefreshResponse() {
        val jar = LibrusCookieJar().apply { restoreCookies(requiredCookies()) }
        val executor = LibrusAuthenticationExecutor { request ->
            LibrusAuthenticationHttpResponse(401, "", "text/plain", null, request.url)
        }
        assertEquals(LibrusSessionRefreshResult.NotRefreshed, LibrusSessionRefresher(jar, executor).refresh(gateway))
    }

    @Test
    fun refreshesOnlyAfterEightMinutesWithoutActivity() {
        var now = 1_000L
        var refreshCalls = 0
        val jar = LibrusCookieJar().apply { restoreCookies(requiredCookies()) }
        val executor = LibrusAuthenticationExecutor { request ->
            refreshCalls++
            saveRefreshedCookies(jar, request.url)
            LibrusAuthenticationHttpResponse(
                200, "", "text/plain", null, request.url,
                setCookieNames = setOf("oauth_token", "SDZIENNIKSID")
            )
        }
        val refresher = LibrusSessionRefresher(jar, executor, nowMillis = { now })
        refresher.recordSuccessfulLogin()

        assertEquals(LibrusSessionRefreshResult.NotRefreshed, refresher.refresh(gateway))
        assertEquals(0, refreshCalls)

        now += LibrusSessionRefresher.DEFAULT_IDLE_THRESHOLD_MILLIS
        assertEquals(LibrusSessionRefreshResult.Refreshed, refresher.refresh(gateway))
        assertEquals(1, refreshCalls)
    }

    @Test
    fun refreshesAfterTwoHoursEvenWhenThereWasRecentActivity() {
        var now = 1_000L
        var refreshCalls = 0
        val jar = LibrusCookieJar().apply { restoreCookies(requiredCookies()) }
        val executor = LibrusAuthenticationExecutor { request ->
            refreshCalls++
            saveRefreshedCookies(jar, request.url)
            LibrusAuthenticationHttpResponse(
                200, "", "text/plain", null, request.url,
                setCookieNames = setOf("oauth_token", "SDZIENNIKSID")
            )
        }
        val refresher = LibrusSessionRefresher(jar, executor, nowMillis = { now })
        refresher.recordSuccessfulLogin()

        now += LibrusSessionRefresher.DEFAULT_SESSION_REFRESH_AFTER_MILLIS - 60_000L
        refresher.recordActivity()
        now += 60_000L

        assertEquals(LibrusSessionRefreshResult.Refreshed, refresher.refresh(gateway))
        assertEquals(1, refreshCalls)
    }

    @Test
    fun failedRefreshIsNotRepeatedDuringThirtyMinuteCooldown() {
        var now = 1_000L
        var refreshCalls = 0
        val jar = LibrusCookieJar().apply { restoreCookies(requiredCookies()) }
        val executor = LibrusAuthenticationExecutor { request ->
            refreshCalls++
            if (refreshCalls == 1) {
                LibrusAuthenticationHttpResponse(401, "", "text/plain", null, request.url)
            } else {
                saveRefreshedCookies(jar, request.url)
                LibrusAuthenticationHttpResponse(
                    200, "", "text/plain", null, request.url,
                    setCookieNames = setOf("oauth_token", "SDZIENNIKSID")
                )
            }
        }
        val refresher = LibrusSessionRefresher(jar, executor, nowMillis = { now })
        refresher.recordSuccessfulLogin()
        now += LibrusSessionRefresher.DEFAULT_IDLE_THRESHOLD_MILLIS

        assertEquals(LibrusSessionRefreshResult.NotRefreshed, refresher.refresh(gateway))
        assertEquals(1, refreshCalls)

        now += 5 * 60 * 1000L
        assertEquals(LibrusSessionRefreshResult.NotRefreshed, refresher.refresh(gateway))
        assertEquals(1, refreshCalls)

        now += LibrusSessionRefresher.DEFAULT_FAILED_REFRESH_COOLDOWN_MILLIS -
            5 * 60 * 1000L
        assertEquals(LibrusSessionRefreshResult.Refreshed, refresher.refresh(gateway))
        assertEquals(2, refreshCalls)
    }

    @Test
    fun forcedRefreshBypassesIdleThresholdButStillHonorsFailureCooldown() {
        var now = 1_000L
        var refreshCalls = 0
        val jar = LibrusCookieJar().apply { restoreCookies(requiredCookies()) }
        val executor = LibrusAuthenticationExecutor { request ->
            refreshCalls++
            if (refreshCalls == 1) {
                LibrusAuthenticationHttpResponse(401, "", "text/plain", null, request.url)
            } else {
                saveRefreshedCookies(jar, request.url)
                LibrusAuthenticationHttpResponse(
                    200, "", "text/plain", null, request.url,
                    setCookieNames = setOf("oauth_token", "SDZIENNIKSID")
                )
            }
        }
        val refresher = LibrusSessionRefresher(jar, executor, nowMillis = { now })
        refresher.recordSuccessfulLogin()

        assertEquals(
            LibrusSessionRefreshResult.NotRefreshed,
            refresher.refresh(gateway, force = true)
        )
        assertEquals(1, refreshCalls)

        now += 5 * 60 * 1000L
        assertEquals(
            LibrusSessionRefreshResult.NotRefreshed,
            refresher.refresh(gateway, force = true)
        )
        assertEquals(1, refreshCalls)

        now += LibrusSessionRefresher.DEFAULT_FAILED_REFRESH_COOLDOWN_MILLIS -
            5 * 60 * 1000L
        assertEquals(
            LibrusSessionRefreshResult.Refreshed,
            refresher.refresh(gateway, force = true)
        )
        assertEquals(2, refreshCalls)
    }

    @Test
    fun reportsNetworkFailureWithoutInvalidatingSession() {
        val jar = LibrusCookieJar().apply { restoreCookies(requiredCookies()) }
        val executor = LibrusAuthenticationExecutor { throw IOException("offline") }
        assertEquals(LibrusSessionRefreshResult.Unavailable, LibrusSessionRefresher(jar, executor).refresh(gateway))
        assertTrue(jar.hasRequiredSessionCookies(gateway))
    }

    private fun saveRefreshedCookies(jar: LibrusCookieJar, url: HttpUrl) {
        jar.saveFromResponse(url, listOf(
            Cookie.Builder().name("oauth_token").value("fresh-token")
                .hostOnlyDomain("synergia.librus.pl").path("/").secure().httpOnly().build(),
            Cookie.Builder().name("SDZIENNIKSID").value("rotated-session")
                .hostOnlyDomain("synergia.librus.pl").path("/").secure().httpOnly().build()
        ))
    }

    private fun requiredCookies(): List<Cookie> = listOf(
        Cookie.Builder().name("DZIENNIKSID").value("session-a")
            .hostOnlyDomain("synergia.librus.pl").path("/").secure().httpOnly().build(),
        Cookie.Builder().name("SDZIENNIKSID").value("session-b")
            .hostOnlyDomain("synergia.librus.pl").path("/").secure().httpOnly().build()
    )
}
