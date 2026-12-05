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
 * Renews the short-lived Synergia OAuth session cookie using Librus's own
 * refresh endpoint. Librus may return oauth_token either as Set-Cookie or
 * inside the response body, as observed by the working WolnaSzkola client.
 */
class LibrusSessionRefresher(
    private val cookieJar: LibrusCookieJar,
    private val executor: LibrusAuthenticationExecutor
) {
    fun refresh(gatewayUrl: HttpUrl): LibrusSessionRefreshResult {
        if (!cookieJar.hasRequiredSessionCookies(gatewayUrl)) {
            return LibrusSessionRefreshResult.NotRefreshed
        }

        val request = Request.Builder()
            .url(REFRESH_URL)
            .get()
            .header("Accept", "application/json, text/html, */*")
            .build()

        val response = try {
            executor.execute(request)
        } catch (_: IOException) {
            return LibrusSessionRefreshResult.Unavailable
        }

        if (response.statusCode != 200) return LibrusSessionRefreshResult.NotRefreshed

        val bodyToken = extractOauthToken(response.body)
        if (!bodyToken.isNullOrBlank()) {
            runCatching {
                cookieJar.saveFromResponse(
                    response.finalUrl,
                    listOf(
                        Cookie.Builder()
                            .name("oauth_token")
                            .value(bodyToken)
                            .hostOnlyDomain(response.finalUrl.host)
                            .path("/")
                            .secure()
                            .httpOnly()
                            .build()
                    )
                )
            }
        }

        val tokenWasReturned = "oauth_token" in response.setCookieNames || !bodyToken.isNullOrBlank()
        if (!tokenWasReturned ||
            !cookieJar.hasCookie(gatewayUrl, "oauth_token") ||
            !cookieJar.hasRequiredSessionCookies(gatewayUrl)
        ) {
            return LibrusSessionRefreshResult.NotRefreshed
        }

        return LibrusSessionRefreshResult.Refreshed
    }

    private fun extractOauthToken(body: String?): String? {
        if (body.isNullOrBlank()) return null
        val match = OAUTH_TOKEN_PATTERN.find(body)?.groupValues?.getOrNull(1)?.trim()
            ?: return null
        return match.takeIf { it.length in 1..4096 && it.none(Char::isWhitespace) }
    }

    companion object {
        val REFRESH_URL: HttpUrl = "https://synergia.librus.pl/refreshToken".toHttpUrl()
        private val OAUTH_TOKEN_PATTERN = Regex("""oauth_token["']?\\s*[:=]\\s*["']([^"']+)""", RegexOption.IGNORE_CASE)
    }
}
