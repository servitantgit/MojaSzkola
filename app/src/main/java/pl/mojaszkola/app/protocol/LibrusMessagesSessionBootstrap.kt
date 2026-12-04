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
    data class Result(val ready: Boolean, val diagnostic: String)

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
        if (response.statusCode !in 200..299) {
            return Result(false, "bootstrap_http_status=${response.statusCode}; content_type=$contentType; endpoint=$endpoint")
        }
        if (response.body.orEmpty().contains(ACCESS_DENIED_TEXT, ignoreCase = true)) {
            return Result(false, "bootstrap_access_denied=true; http_status=${response.statusCode}; endpoint=$endpoint")
        }
        val cookieAvailable = cookieJar.hasAnyCookie(MESSAGES_API_URL)
        if (!cookieAvailable) {
            return Result(false, "bootstrap_cookie_for_messages_host=false; http_status=${response.statusCode}; endpoint=$endpoint")
        }
        return Result(true, "bootstrap=ok; http_status=${response.statusCode}; endpoint=$endpoint; cookie_for_messages_host=true")
    }

    companion object {
        private const val BOOTSTRAP_URL = "https://synergia.librus.pl/wiadomosci3"
        private const val ACCESS_DENIED_TEXT = "Brak dostępu"
        private val MESSAGES_API_URL = "https://wiadomosci.librus.pl/api/".toHttpUrl()
    }
}
