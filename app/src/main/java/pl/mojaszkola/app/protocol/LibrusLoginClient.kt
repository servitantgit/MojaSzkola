package pl.mojaszkola.app.protocol

import java.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.Request

data class LibrusLoginSession(val gatewayUrl: HttpUrl)

class LibrusSessionNotEstablishedException(val lastStatusCode: Int) :
    Exception("Librus did not establish a complete session")

/**
 * Executes the complete observed Librus OAuth login:
 * portal warm-up, authorization-page warm-up, credential POST, 2FA,
 * PerformLogin, mandatory Grant, TokenInfo, UserInfo and protected /Me.
 * Credentials are never persisted by this class.
 */
class LibrusLoginClient(
    private val requestFactory: ProtocolAuthenticationRequestFactory,
    private val transport: LibrusAuthenticationExecutor,
    private val cookieJar: LibrusCookieJar,
    private val responseParser: LibrusLoginResponseParser = LibrusLoginResponseParser()
) {
    @Throws(IOException::class, LibrusLoginRejectedException::class, LibrusSessionNotEstablishedException::class)
    fun login(login: String, password: String, sessionValidationUrl: HttpUrl): LibrusLoginSession {
        cookieJar.clear()

        val portalWarmup = transport.execute(requestFactory.createPortalWarmupRequest())
        requireSuccessful(portalWarmup.statusCode)

        // The working Librusek flow initializes the OAuth authorization page separately.
        val authorizationWarmup = transport.execute(requestFactory.createAuthorizationWarmupRequest())
        requireSuccessful(authorizationWarmup.statusCode)

        var response = transport.execute(requestFactory.createLoginRequest(login, password))
        val visitedDestinations = linkedSetOf(response.finalUrl.toString())
        var destinationHops = 0

        while (true) {
            // WolnaSzkola follows both JSON goTo and a manual credential-POST Location.
            // Keep the POST itself manual, then follow each trusted destination as GET.
            val destination = if (response.statusCode in REDIRECT_STATUS_RANGE) {
                response.location?.let {
                    LibrusRedirectResolver().resolve(
                        response.finalUrl,
                        it,
                        followedRedirects = destinationHops,
                        isRedirect = true
                    )
                }
            } else {
                responseParser.parse(response.body, null).destination
            }
            if (destination == null || destination == response.finalUrl) {
                if (response.statusCode !in SUCCESS_STATUS_RANGE) {
                    throw LibrusSessionNotEstablishedException(response.statusCode)
                }
                break
            }
            if (!visitedDestinations.add(destination.toString())) {
                throw CatalogValidationException("Librus login destination loop detected")
            }
            if (destinationHops >= MAX_DESTINATION_HOPS) {
                throw CatalogValidationException("Librus login destination limit exceeded")
            }
            destinationHops++
            response = transport.execute(Request.Builder().url(destination).get().build())
        }

        val twoFactorResponse = transport.execute(requestFactory.createTwoFactorCompletionRequest())
        requireSuccessful(twoFactorResponse.statusCode)

        val performLoginResponse = transport.execute(requestFactory.createPerformLoginRequest())
        requireSuccessful(performLoginResponse.statusCode)

        // Grant is mandatory. The production transport follows its trusted redirects.
        val grantResponse = transport.execute(requestFactory.createGrantRequest())
        requireSuccessful(grantResponse.statusCode)

        // A cookie snapshot alone is not proof of an activated Synergia user.
        activateSynergiaUser(sessionValidationUrl)

        if (!cookieJar.hasRequiredSessionCookies(sessionValidationUrl)) {
            throw LibrusSessionNotEstablishedException(grantResponse.statusCode)
        }
        return LibrusLoginSession(sessionValidationUrl)
    }

    private fun activateSynergiaUser(sessionValidationUrl: HttpUrl) {
        val apiRoot = sessionValidationUrl.newBuilder()
            .removePathSegment(sessionValidationUrl.encodedPathSegments.lastIndex)
            .build()

        val tokenInfoUrl = apiRoot.newBuilder().addPathSegment("Auth").addPathSegment("TokenInfo").build()
        val tokenInfo = transport.execute(jsonGet(tokenInfoUrl))
        requireSuccessful(tokenInfo.statusCode)
        val identifier = runCatching {
            Json.parseToJsonElement(tokenInfo.body.orEmpty()).jsonObject["UserIdentifier"]?.jsonPrimitive?.content
        }.getOrNull()?.takeIf { it.isNotBlank() && it.length <= 256 }
            ?: throw LibrusSessionNotEstablishedException(tokenInfo.statusCode)

        val userInfoUrl = apiRoot.newBuilder()
            .addPathSegment("Auth").addPathSegment("UserInfo").addPathSegment(identifier).build()
        val userInfo = transport.execute(jsonGet(userInfoUrl))
        requireSuccessful(userInfo.statusCode)
        requireJsonResponse(userInfo)

        val me = transport.execute(jsonGet(sessionValidationUrl))
        requireSuccessful(me.statusCode)
        requireJsonResponse(me)
    }

    private fun jsonGet(url: HttpUrl): Request =
        Request.Builder().url(url).header("Accept", "application/json").get().build()

    private fun requireSuccessful(statusCode: Int) {
        if (statusCode !in SUCCESS_STATUS_RANGE) throw LibrusSessionNotEstablishedException(statusCode)
    }

    private fun requireJsonResponse(response: LibrusAuthenticationHttpResponse) {
        if (runCatching { Json.parseToJsonElement(response.body.orEmpty()) }.isFailure) {
            throw LibrusSessionNotEstablishedException(response.statusCode)
        }
    }

    private companion object {
        val SUCCESS_STATUS_RANGE = 200..299
        val REDIRECT_STATUS_RANGE = 300..399
        const val MAX_DESTINATION_HOPS = 10
    }
}
