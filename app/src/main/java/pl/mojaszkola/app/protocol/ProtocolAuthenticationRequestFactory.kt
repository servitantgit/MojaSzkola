package pl.mojaszkola.app.protocol

import okhttp3.FormBody
import okhttp3.Request

/**
 * Builds the explicitly modeled Librus Synergia OAuth sequence.
 *
 * The portal warm-up, credential POST, 2FA completion and optional grant
 * request implement the observed Librus login flow. This factory performs no I/O.
 */
class ProtocolAuthenticationRequestFactory(
    private val endpoints: ProtocolEndpointCatalog,
    private val urlResolver: ProtocolUrlResolver
) {
    fun createPortalWarmupRequest(): Request =
        Request.Builder()
            .url("$PORTAL_RODZINA_URL?v=${System.currentTimeMillis() / 1000}")
            .header("Referer", PORTAL_REFERER)
            .get()
            .build()

    fun createAuthorizationWarmupRequest(): Request =
        Request.Builder()
            .url(urlResolver.resolve(LOGIN_ENDPOINT_ID))
            .header("Accept", "text/html,application/xhtml+xml")
            .header("Referer", PORTAL_REFERER)
            .get()
            .build()

    fun createLoginRequest(login: String, password: String): Request {
        if (login.isBlank() || password.isEmpty()) {
            throw CatalogValidationException("Login and password must not be empty")
        }

        val endpoint = endpoints[LOGIN_ENDPOINT_ID]
            ?: throw CatalogValidationException("Missing Librus login endpoint")
        if (endpoint.method != HttpMethod.POST) {
            throw CatalogValidationException("Librus login endpoint must use POST")
        }

        val url = urlResolver.resolve(LOGIN_ENDPOINT_ID)
        if (url.host != LOGIN_HOST || url.encodedPath != LOGIN_PATH ||
            url.queryParameterNames != setOf(CLIENT_ID_PARAMETER) ||
            url.queryParameter(CLIENT_ID_PARAMETER) != CLIENT_ID
        ) {
            throw CatalogValidationException("Librus login endpoint does not match the supported contract")
        }

        val body = FormBody.Builder()
            .add("action", "login")
            .add("login", login)
            .add("pass", password)
            .build()

        return Request.Builder()
            .url(url)
            .header("Accept", "application/json, text/javascript, */*; q=0.01")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("X-Baner", createBanerHeader())
            .header("Origin", "https://api.librus.pl")
            .tag(LibrusManualRedirectRequest::class.java, LibrusManualRedirectRequest)
            .header("Referer", url.toString())
            .post(body)
            .build()
    }

    fun createTwoFactorCompletionRequest(): Request =
        Request.Builder()
            .url(OAUTH_TWO_FACTOR_URL)
            .header("Referer", OAUTH_LOGIN_URL)
            .get()
            .build()

    fun createPerformLoginRequest(): Request =
        Request.Builder()
            .url(OAUTH_PERFORM_LOGIN_URL)
            .header("Referer", OAUTH_TWO_FACTOR_URL)
            .get()
            .build()

    fun createGrantRequest(): Request =
        Request.Builder()
            .url(OAUTH_GRANT_URL)
            .header("Referer", OAUTH_PERFORM_LOGIN_URL)
            .get()
            .build()

    private fun createBanerHeader(): String {
        fun encode(value: String): String = value.map { (it.code + 20).toChar() }.joinToString("")
        return "${encode(kotlin.random.Random.nextDouble().toString())}_${encode(System.currentTimeMillis().toString())}"
    }

    private companion object {
        const val LOGIN_ENDPOINT_ID = "oauth-login"
        const val LOGIN_HOST = "api.librus.pl"
        const val LOGIN_PATH = "/OAuth/Authorization"
        const val CLIENT_ID_PARAMETER = "client_id"
        const val CLIENT_ID = "46"
        const val OAUTH_LOGIN_URL = "https://api.librus.pl/OAuth/Authorization?client_id=46"
        const val OAUTH_TWO_FACTOR_URL = "https://api.librus.pl/OAuth/Authorization/2FA?client_id=46"
        const val OAUTH_PERFORM_LOGIN_URL = "https://api.librus.pl/OAuth/Authorization/PerformLogin?client_id=46"
        const val OAUTH_GRANT_URL = "https://api.librus.pl/OAuth/Authorization/Grant?client_id=46"
        const val PORTAL_RODZINA_URL = "https://synergia.librus.pl/loguj/portalRodzina"
        const val PORTAL_REFERER = "https://portal.librus.pl/"
    }
}
