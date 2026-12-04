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
    fun establish(): Boolean {
        val response = runCatching {
            executor.execute(
                Request.Builder()
                    .url(BOOTSTRAP_URL)
                    .get()
                    .build()
            )
        }.getOrNull() ?: return false

        if (response.statusCode !in 200..299) return false
        if (response.body.orEmpty().contains(ACCESS_DENIED_TEXT, ignoreCase = true)) return false
        return cookieJar.hasAnyCookie(MESSAGES_API_URL)
    }

    companion object {
        private const val BOOTSTRAP_URL = "https://synergia.librus.pl/wiadomosci3"
        private const val ACCESS_DENIED_TEXT = "Brak dostępu"
        private val MESSAGES_API_URL = "https://wiadomosci.librus.pl/api/".toHttpUrl()
    }
}
