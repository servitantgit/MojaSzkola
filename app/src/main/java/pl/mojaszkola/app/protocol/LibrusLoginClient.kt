package pl.mojaszkola.app.protocol

import java.io.IOException
import okhttp3.HttpUrl
import okhttp3.Request

data class LibrusLoginSession(
    val gatewayUrl: HttpUrl
)

class LibrusSessionNotEstablishedException(
    val lastStatusCode: Int
) : Exception("Librus did not establish a complete session")

/**
 * Executes the observed Synergia OAuth flow:
 * portal warm-up, credential POST, optional goTo, 2FA completion and optional grant.
 * Credentials are never persisted by this class.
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
        LibrusSessionNotEstablishedException::class
    )
    fun login(login: String, password: String, sessionValidationUrl: HttpUrl): LibrusLoginSession {
        // Do not let cookies from an earlier attempt make a failed login look successful.
        cookieJar.clear()

        val warmup = transport.execute(requestFactory.createPortalWarmupRequest())
        if (warmup.statusCode !in SUCCESS_STATUS_RANGE) {
            throw LibrusSessionNotEstablishedException(warmup.statusCode)
        }

        var response = transport.execute(requestFactory.createLoginRequest(login, password))
        val visitedDestinations = linkedSetOf(response.finalUrl.toString())
        var destinationHops = 0

        while (true) {
            // The credential POST must not follow its Location: Librus expects the
            // explicit 2FA -> PerformLogin -> Grant sequence to run afterwards.
            val destination = if (response.statusCode in 300..399) null
                else responseParser.parse(response.body, null).destination

            if (destination == null || destination == response.finalUrl) {
                val pendingPostRedirect = response.statusCode in 300..399 && !response.location.isNullOrBlank()
                if (response.statusCode !in SUCCESS_STATUS_RANGE && !pendingPostRedirect) {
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
            response = transport.execute(
                Request.Builder()
                    .url(destination)
                    .get()
                    .build()
            )
        }

        // Librus only completes the Synergia session after this explicit OAuth step.
        val twoFactorResponse = transport.execute(requestFactory.createTwoFactorCompletionRequest())
        if (twoFactorResponse.statusCode !in SUCCESS_STATUS_RANGE) {
            throw LibrusSessionNotEstablishedException(twoFactorResponse.statusCode)
        }

        // The official OAuth sequence performs this step before the optional grant.
        val performLoginResponse = transport.execute(requestFactory.createPerformLoginRequest())
        if (performLoginResponse.statusCode !in SUCCESS_STATUS_RANGE) {
            throw LibrusSessionNotEstablishedException(performLoginResponse.statusCode)
        }

        // Grant is optional because not every deployment requires it.
        runCatching {
            transport.execute(requestFactory.createGrantRequest())
        }

        // Validate cookies against the actual protected gateway resource, not the
        // OAuth endpoint: session cookies are commonly scoped to /gateway.
        if (!cookieJar.hasRequiredSessionCookies(sessionValidationUrl)) {
            throw LibrusSessionNotEstablishedException(twoFactorResponse.statusCode)
        }

        return LibrusLoginSession(sessionValidationUrl)
    }

    private companion object {
        val SUCCESS_STATUS_RANGE = 200..299
        const val MAX_DESTINATION_HOPS = 10
    }
}
