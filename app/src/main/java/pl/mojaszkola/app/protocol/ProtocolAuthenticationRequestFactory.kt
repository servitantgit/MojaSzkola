package pl.mojaszkola.app.protocol

import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.Request

/**
 * Builds the current Librus portal login requests. It performs no I/O.
 * The portal and authorization warm-up redirects are intentionally manual.
 */
class ProtocolAuthenticationRequestFactory(
    private val endpoints: ProtocolEndpointCatalog,
    private val urlResolver: ProtocolUrlResolver
) {
    fun createPortalWarmupRequest(): Request =
        Request.Builder()
            .url(PORTAL_RODZINA_URL)
            .tag(LibrusManualRedirectRequest::class.java, LibrusManualRedirectRequest)
            .get()
            .build()

    fun createAuthorizationWarmupRequest(authorizationUrl: HttpUrl): Request {
        val validated = LibrusRedirectResolver().resolve(authorizationUrl, authorizationUrl.toString())
        if (validated.host != LOGIN_HOST ||
            validated.encodedPath != LOGIN_PATH ||
            validated.queryParameter("client_id") != CLIENT_ID ||
            validated.queryParameter("response_type") != "code" ||
            validated.queryParameter("scope") != "mydata"
        ) {
            throw CatalogValidationException("Librus authorization URL does not match the supported contract")
        }
        return Request.Builder()
            .url(validated)
            .tag(LibrusManualRedirectRequest::class.java, LibrusManualRedirectRequest)
            .get()
            .build()
    }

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
            .header("Accept", "*/*")
            .header("Accept-Language", "en-US,en;q=0.9,pl;q=0.8")
            .header("Cache-Control", "no-cache")
            .header("Origin", "https://api.librus.pl")
            .header("Pragma", "no-cache")
            .header("Referer", AUTHORIZATION_REFERER)
            .header("Sec-Fetch-Dest", "empty")
            .header("Sec-Fetch-Mode", "cors")
            .header("Sec-Fetch-Site", "same-origin")
            .header("X-Requested-With", "XMLHttpRequest")
            .tag(LibrusManualRedirectRequest::class.java, LibrusManualRedirectRequest)
            .post(body)
            .build()
    }

    private companion object {
        const val LOGIN_ENDPOINT_ID = "oauth-login"
        const val LOGIN_HOST = "api.librus.pl"
        const val LOGIN_PATH = "/OAuth/Authorization"
        const val CLIENT_ID_PARAMETER = "client_id"
        const val CLIENT_ID = "46"
        const val AUTHORIZATION_REFERER = "https://api.librus.pl/OAuth/Authorization?client_id=46"
        const val PORTAL_RODZINA_URL = "https://synergia.librus.pl/loguj/portalRodzina"
    }
}
