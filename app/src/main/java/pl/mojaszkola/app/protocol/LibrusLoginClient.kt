package pl.mojaszkola.app.protocol

import java.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

data class LibrusLoginSession(val gatewayUrl: HttpUrl)

class LibrusSessionNotEstablishedException(val lastStatusCode: Int) :
    Exception("Librus did not establish a complete session")

class LibrusCaptchaRequiredException :
    Exception("Librus requires an additional captcha verification")

/**
 * Implements the current portal login flow documented by librus-synergia 0.3.33:
 * portal Location, authorization warm-up, credential POST, manual goTo/Location
 * chain, oauth_token validation and a separate protected /Me check.
 */
class LibrusLoginClient(
    private val requestFactory: ProtocolAuthenticationRequestFactory,
    private val transport: LibrusAuthenticationExecutor,
    private val cookieJar: LibrusCookieJar,
    private val responseParser: LibrusLoginResponseParser = LibrusLoginResponseParser()
) {
    @Throws(
        IOException::class,
        LibrusLoginRejectedException::class,
        LibrusSessionNotEstablishedException::class,
        LibrusCaptchaRequiredException::class
    )
    fun login(login: String, password: String, sessionValidationUrl: HttpUrl): LibrusLoginSession {
        // Keep only the long-lived known-device cookie. The old implementation
        // cleared it before every login, defeating the upstream session design.
        cookieJar.clearForNewLogin()

        val portalResponse = transport.execute(requestFactory.createPortalWarmupRequest())
        val portalLocation = portalResponse.location
            ?.takeIf { portalResponse.statusCode in REDIRECT_STATUS_RANGE && it.isNotBlank() }
            ?: throw LibrusSessionNotEstablishedException(portalResponse.statusCode)
        val authorizationUrl = LibrusRedirectResolver().resolve(
            portalResponse.finalUrl,
            portalLocation,
            isRedirect = true
        )

        val authorizationWarmup = transport.execute(
            requestFactory.createAuthorizationWarmupRequest(authorizationUrl)
        )
        requireWarmupResponse(authorizationWarmup.statusCode)
        rejectCaptcha(authorizationWarmup.body)

        var response = transport.execute(requestFactory.createLoginRequest(login, password))
        rejectCaptcha(response.body)

        var destination = if (response.statusCode in REDIRECT_STATUS_RANGE) {
            response.location?.takeIf(String::isNotBlank)?.let {
                LibrusRedirectResolver().resolve(
                    response.finalUrl,
                    it,
                    followedRedirects = 0,
                    isRedirect = true
                )
            }
        } else {
            responseParser.parse(response.body, null).destination
        }

        if (destination == null) {
            throw LibrusSessionNotEstablishedException(response.statusCode)
        }

        val visitedDestinations = linkedSetOf(authorizationUrl.toString())
        var followedRedirects = 0
        while (destination != null) {
            if (followedRedirects >= MAX_OAUTH_REDIRECTS) {
                throw CatalogValidationException("Librus login redirect chain exceeded the hop limit")
            }
            if (!visitedDestinations.add(destination.toString())) {
                throw CatalogValidationException("Librus login redirect loop detected")
            }

            followedRedirects++
            response = transport.execute(manualGet(destination))
            rejectCaptcha(response.body)

            if (response.statusCode in REDIRECT_STATUS_RANGE) {
                val location = response.location?.takeIf(String::isNotBlank)
                    ?: throw LibrusSessionNotEstablishedException(response.statusCode)
                destination = LibrusRedirectResolver().resolve(
                    response.finalUrl,
                    location,
                    followedRedirects = followedRedirects,
                    isRedirect = true
                )
            } else {
                requireSuccessful(response.statusCode)
                destination = null
            }
        }

        val synergiaRoot = SYNERGIA_ROOT
        if (!cookieJar.hasCookie(synergiaRoot, OAUTH_TOKEN_COOKIE)) {
            throw LibrusSessionNotEstablishedException(response.statusCode)
        }

        // /Me is a separate protected-data validation, not an OAuth handshake step.
        val validatedSessionUrl = LibrusRedirectResolver().resolve(
            sessionValidationUrl,
            sessionValidationUrl.toString()
        )
        val meResponse = transport.execute(jsonGet(validatedSessionUrl))
        requireSuccessful(meResponse.statusCode)
        requireJsonObject(meResponse)
        if (!cookieJar.hasCookie(synergiaRoot, OAUTH_TOKEN_COOKIE) ||
            !cookieJar.hasRequiredSessionCookies(validatedSessionUrl)
        ) {
            throw LibrusSessionNotEstablishedException(meResponse.statusCode)
        }

        return LibrusLoginSession(validatedSessionUrl)
    }

    private fun manualGet(url: HttpUrl): Request =
        Request.Builder()
            .url(url)
            .tag(LibrusManualRedirectRequest::class.java, LibrusManualRedirectRequest)
            .get()
            .build()

    private fun jsonGet(url: HttpUrl): Request =
        Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
            .build()

    private fun requireSuccessful(statusCode: Int) {
        if (statusCode !in SUCCESS_STATUS_RANGE) {
            throw LibrusSessionNotEstablishedException(statusCode)
        }
    }

    private fun requireWarmupResponse(statusCode: Int) {
        // Upstream reads the authorization warm-up response without following its redirects.
        if (statusCode !in 200..399) throw LibrusSessionNotEstablishedException(statusCode)
    }

    private fun requireJsonObject(response: LibrusAuthenticationHttpResponse) {
        val parsed = runCatching { Json.parseToJsonElement(response.body.orEmpty()).jsonObject }
        if (parsed.isFailure) throw LibrusSessionNotEstablishedException(response.statusCode)
    }

    private fun rejectCaptcha(body: String?) {
        val normalized = body.orEmpty().lowercase()
        if (CAPTCHA_MARKERS.any(normalized::contains)) throw LibrusCaptchaRequiredException()
    }

    private companion object {
        val SUCCESS_STATUS_RANGE = 200..299
        val REDIRECT_STATUS_RANGE = 300..399
        val SYNERGIA_ROOT: HttpUrl = "https://synergia.librus.pl/".toHttpUrl()
        const val OAUTH_TOKEN_COOKIE = "oauth_token"
        const val MAX_OAUTH_REDIRECTS = 10
        val CAPTCHA_MARKERS = listOf("captcha", "recaptcha", "g-recaptcha", "hcaptcha")
    }
}
