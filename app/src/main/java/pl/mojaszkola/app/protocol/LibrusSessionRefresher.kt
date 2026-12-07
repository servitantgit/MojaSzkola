package pl.mojaszkola.app.protocol

import java.io.IOException
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

sealed interface LibrusSessionRefreshResult {
    data object Refreshed : LibrusSessionRefreshResult
    data object NotRefreshed : LibrusSessionRefreshResult
    data object Unavailable : LibrusSessionRefreshResult
}

/**
 * Renews the short-lived Synergia OAuth cookie. Librus may return oauth_token
 * either as Set-Cookie or in the refresh response body. Body tokens are stored
 * as host-only Synergia cookies, matching the observed working web client flow.
 * One instance must be shared per account.
 */
class LibrusSessionRefresher(
    private val cookieJar: LibrusCookieJar,
    private val executor: LibrusAuthenticationExecutor,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val idleThresholdMillis: Long = DEFAULT_IDLE_THRESHOLD_MILLIS,
    private val failedRefreshCooldownMillis: Long = DEFAULT_FAILED_REFRESH_COOLDOWN_MILLIS,
    private val sessionRefreshAfterMillis: Long = DEFAULT_SESSION_REFRESH_AFTER_MILLIS
) {
    private val lock = Any()
    private var lastActivityAt: Long? = null
    private var lastSessionRenewedAt: Long? = null
    private var lastFailedRefreshAt: Long? = null

    /** Call after successful password login or another confirmed active session operation. */
    fun recordActivity() = synchronized(lock) {
        lastActivityAt = nowMillis()
    }

    /** A successful password login resets the failed-refresh cooldown. */
    fun recordSuccessfulLogin() = synchronized(lock) {
        val now = nowMillis()
        lastActivityAt = now
        lastSessionRenewedAt = now
        lastFailedRefreshAt = null
    }

    fun refresh(gatewayUrl: HttpUrl, force: Boolean = false): LibrusSessionRefreshResult = synchronized(lock) {
        val now = nowMillis()
        if (!cookieJar.hasRequiredSessionCookies(gatewayUrl)) {
            return@synchronized LibrusSessionRefreshResult.NotRefreshed
        }

        val lastActivity = lastActivityAt
        val idleRefreshDue = lastActivity == null || now - lastActivity >= idleThresholdMillis
        val lastRenewal = lastSessionRenewedAt
        val ageRefreshDue = lastRenewal == null || now - lastRenewal >= sessionRefreshAfterMillis
        if (!force && !idleRefreshDue && !ageRefreshDue) {
            lastActivityAt = now
            return@synchronized LibrusSessionRefreshResult.NotRefreshed
        }

        val lastFailure = lastFailedRefreshAt
        if (lastFailure != null && now - lastFailure < failedRefreshCooldownMillis) {
            lastActivityAt = now
            return@synchronized LibrusSessionRefreshResult.NotRefreshed
        }

        val response = try {
            executor.execute(
                Request.Builder()
                    .url(REFRESH_URL)
                    .get()
                    .header("Accept", "application/json, text/html, */*")
                    .build()
            )
        } catch (_: IOException) {
            lastActivityAt = now
            lastFailedRefreshAt = now
            return@synchronized LibrusSessionRefreshResult.Unavailable
        }

        val bodyToken = extractOauthToken(response.body)
        if (!bodyToken.isNullOrBlank()) {
            runCatching {
                cookieJar.saveFromResponse(
                    REFRESH_URL,
                    listOf(
                        Cookie.Builder()
                            .name(OAUTH_TOKEN_COOKIE)
                            .value(bodyToken)
                            .hostOnlyDomain(SYNERGIA_HOST)
                            .path("/")
                            .secure()
                            .httpOnly()
                            .build()
                    )
                )
            }
        }
        val tokenWasReturned = response.setCookieNames.any {
            it.equals(OAUTH_TOKEN_COOKIE, ignoreCase = true)
        } || !bodyToken.isNullOrBlank()
        val refreshed = response.statusCode == 200 &&
            tokenWasReturned &&
            cookieJar.hasCookie(gatewayUrl, OAUTH_TOKEN_COOKIE) &&
            cookieJar.hasRequiredSessionCookies(gatewayUrl)

        lastActivityAt = now
        if (refreshed) {
            lastSessionRenewedAt = now
            lastFailedRefreshAt = null
            LibrusSessionRefreshResult.Refreshed
        } else {
            lastFailedRefreshAt = now
            LibrusSessionRefreshResult.NotRefreshed
        }
    }

    private fun extractOauthToken(body: String?): String? {
        if (body.isNullOrBlank()) return null
        val match = OAUTH_TOKEN_PATTERN.find(body)?.groupValues?.getOrNull(1)?.trim()
            ?: return null
        return match.takeIf { it.length in 1..4096 && it.none(Char::isWhitespace) }
    }

    companion object {
        val REFRESH_URL: HttpUrl = "https://synergia.librus.pl/refreshToken".toHttpUrl()
        const val DEFAULT_IDLE_THRESHOLD_MILLIS = 8 * 60 * 1000L
        const val DEFAULT_SESSION_REFRESH_AFTER_MILLIS = 2 * 60 * 60 * 1000L
        const val DEFAULT_FAILED_REFRESH_COOLDOWN_MILLIS = 30 * 60 * 1000L
        private const val OAUTH_TOKEN_COOKIE = "oauth_token"
        private const val SYNERGIA_HOST = "synergia.librus.pl"
        private val OAUTH_TOKEN_PATTERN = Regex(
            """oauth_token["']?\s*[:=]\s*["']([^"']+)""",
            RegexOption.IGNORE_CASE
        )
    }
}
