package pl.mojaszkola.app.protocol

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/**
 * Establishes and validates the separate Wiadomości-domain session.
 *
 * A successful Synergia session alone is insufficient: Librus must complete
 * the MultiDomainLogon handoff and issue a cookie usable by the messages API.
 */
class LibrusMessagesSessionBootstrap(
    private val executor: LibrusAuthenticationExecutor,
    private val cookieJar: LibrusCookieJar
) {
    data class Result(
        val ready: Boolean,
        val diagnostic: String,
        val requiresReauthentication: Boolean = false
    )

    fun establish(): Boolean = establishWithDiagnostics().ready

    fun establishWithDiagnostics(): Result {
        val response = runCatching {
            executor.execute(
                Request.Builder()
                    .url(BOOTSTRAP_URL)
                    .get()
                    .build()
            )
        }.getOrElse {
            return Result(false, "bootstrap_transport_exception=${it::class.simpleName}")
        }
        val endpoint = "${response.finalUrl.host}${response.finalUrl.encodedPath}"
        val contentType = response.contentType?.substringBefore(';')?.take(80) ?: "missing"
        val oauthTokenPresent = cookieJar.hasCookie(SYNERGIA_OAUTH_URL, OAUTH_TOKEN_COOKIE)
        val messagesCookiePresent = cookieJar.hasAnyCookie(MESSAGES_API_URL)
        if (response.statusCode !in 200..299) {
            return Result(false, "bootstrap_http_status=${response.statusCode}; content_type=$contentType; endpoint=$endpoint")
        }

        val body = response.body.orEmpty()
        if (body.contains(ACCESS_DENIED_TEXT, ignoreCase = true)) {
            val markerCount = Regex(Regex.escape(ACCESS_DENIED_TEXT), RegexOption.IGNORE_CASE)
                .findAll(body).count()
            val responseCookies = response.setCookieNames.sorted().joinToString(",").ifBlank { "none" }
            return Result(
                ready = false,
                diagnostic = "bootstrap_access_denied=true; http_status=${response.statusCode}; content_type=$contentType; endpoint=$endpoint; body_length=${body.length}; denial_marker_count=$markerCount; response_cookie_names=$responseCookies; oauth_token_present=$oauthTokenPresent; messages_cookie_present=$messagesCookiePresent",
                requiresReauthentication = true
            )
        }

        if (!messagesCookiePresent) {
            return Result(false, "bootstrap_cookie_for_messages_host=false; http_status=${response.statusCode}; content_type=$contentType; endpoint=$endpoint; oauth_token_present=$oauthTokenPresent")
        }
        return Result(true, "bootstrap=ok; http_status=${response.statusCode}; endpoint=$endpoint; oauth_token_present=$oauthTokenPresent; cookie_for_messages_host=true")
    }

    /**
     * Librus can return HTTP 200 with its "Brak dostępu" page when the saved
     * Synergia session has expired. Reauthenticate once with locally saved
     * credentials, then repeat the bootstrap once. Never loop on a denial.
     */
    fun establishWithRecovery(reauthenticate: () -> Boolean): Result {
        val initial = establishWithDiagnostics()
        if (!initial.requiresReauthentication) return initial

        val authenticated = runCatching(reauthenticate).getOrDefault(false)
        if (!authenticated) {
            return initial.copy(diagnostic = "${initial.diagnostic}; reauthentication=failed")
        }

        val retry = establishWithDiagnostics()
        return if (retry.ready) {
            retry.copy(diagnostic = "${retry.diagnostic}; reauthentication=success")
        } else {
            retry.copy(diagnostic = "${retry.diagnostic}; reauthentication=success_retry_failed")
        }
    }

    companion object {
        private const val BOOTSTRAP_URL = "https://synergia.librus.pl/wiadomosci3"
        private const val ACCESS_DENIED_TEXT = "Brak dostępu"
        private const val OAUTH_TOKEN_COOKIE = "oauth_token"
        private val SYNERGIA_OAUTH_URL = "https://synergia.librus.pl/OAuth/Authorization".toHttpUrl()
        private val MESSAGES_API_URL = "https://wiadomosci.librus.pl/api/".toHttpUrl()
    }
}
