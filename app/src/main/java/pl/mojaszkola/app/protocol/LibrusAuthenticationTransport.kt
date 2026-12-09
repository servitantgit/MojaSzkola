package pl.mojaszkola.app.protocol

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer

internal object LibrusManualRedirectRequest

data class LibrusAuthenticationHttpResponse(
    val statusCode: Int,
    val body: String?,
    val contentType: String?,
    val location: String?,
    val finalUrl: HttpUrl,
    val setCookieNames: Set<String> = emptySet(),
    val setCookieMetadata: List<LibrusCookieMetadata> = emptyList()
)

fun interface LibrusAuthenticationExecutor {
    @Throws(IOException::class)
    fun execute(request: Request): LibrusAuthenticationHttpResponse
}

/**
 * Executes the bounded Librus authentication HTTP flow.
 *
 * Redirects are handled one hop at a time. Every destination is validated
 * before a request is made, and every redirect is converted to a GET without
 * forwarding credentials or arbitrary headers. The default User-Agent is the
 * existing fixed browser value; pass null to use OkHttp's own default.
 * OkHttp obtains cookies from the supplied host/path-aware jar.
 */
class LibrusAuthenticationTransport internal constructor(
    cookieJar: CookieJar,
    private val redirectResolver: LibrusRedirectResolver,
    baseClient: OkHttpClient,
    private val onResponse: (() -> Unit)? = null,
    private val onExchange: ((LibrusHttpExchangeDiagnostic) -> Unit)? = null,
    private val userAgent: String? = DEFAULT_USER_AGENT,
    private val onRequest: ((String, String) -> Unit)? = null
) : LibrusAuthenticationExecutor {
    constructor(
        cookieJar: LibrusCookieJar,
        redirectResolver: LibrusRedirectResolver = LibrusRedirectResolver(),
        onResponse: (() -> Unit)? = null,
        userAgent: String? = DEFAULT_USER_AGENT
    ) : this(cookieJar, redirectResolver, OkHttpClient(), onResponse, null, userAgent, null)

    internal constructor(
        cookieJar: LibrusCookieJar,
        onExchange: (LibrusHttpExchangeDiagnostic) -> Unit,
        userAgent: String? = DEFAULT_USER_AGENT,
        onResponse: (() -> Unit)? = null,
        onRequest: ((String, String) -> Unit)? = null
    ) : this(cookieJar, LibrusRedirectResolver(), OkHttpClient(), onResponse, onExchange, userAgent, onRequest)

    private val client = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .cookieJar(cookieJar)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    @Throws(IOException::class)
    override fun execute(request: Request): LibrusAuthenticationHttpResponse {
        val requestBuilder = request.newBuilder()
        if (userAgent == null) requestBuilder.removeHeader("User-Agent")
        else requestBuilder.header("User-Agent", userAgent)
        val requestWithUserAgent = requestBuilder.build()
        validateInitialRequest(requestWithUserAgent)
        var currentRequest = requestWithUserAgent
        var followedRedirects = 0
        val shouldFollowRedirects = request.tag(LibrusManualRedirectRequest::class.java) == null

        while (true) {
            val eligibleRequestCookies = client.cookieJar.loadForRequest(currentRequest.url)
            onRequest?.invoke(currentRequest.url.host, currentRequest.url.encodedPath)
            client.newCall(currentRequest).execute().use { response ->
                onResponse?.invoke()
                val location = response.header("Location")
                val isRedirect = response.code in REDIRECT_STATUS_RANGE && !location.isNullOrBlank()
                // OkHttp's response.request may be the pre-Bridge request and omit the
                // Cookie header added by CookieJar. The jar's URL-matched list is the
                // authoritative set supplied to this exchange; never log cookie values.
                val requestCookies = eligibleRequestCookies.map {
                    LibrusCookieMetadata(it.name, it.path, it.secure)
                }

                if (isRedirect && shouldFollowRedirects) {
                    onExchange?.invoke(
                        LibrusHttpExchangeDiagnostic(
                            requestHost = currentRequest.url.host,
                            requestPath = currentRequest.url.encodedPath,
                            statusCode = response.code,
                            location = currentRequest.url.resolve(location)?.toString() ?: location,
                            requestCookies = requestCookies,
                            responseCookieNames = Cookie.parseAll(currentRequest.url, response.headers)
                                .mapTo(sortedSetOf()) { it.name },
                            bodyLengthBytes = response.body?.contentLength()?.takeIf { it >= 0L }
                        )
                    )
                    val target = redirectResolver.resolve(
                        currentRequest.url,
                        location,
                        followedRedirects,
                        isRedirect = true
                    )
                    currentRequest = createRedirectRequest(currentRequest, target)
                    followedRedirects++
                    return@use
                }

                val body = readBoundedBody(response.body?.source())
                val responseCookies = Cookie.parseAll(currentRequest.url, response.headers)
                val httpResponse = LibrusAuthenticationHttpResponse(
                    statusCode = response.code,
                    body = body,
                    contentType = response.header("Content-Type"),
                    location = location,
                    finalUrl = currentRequest.url,
                    setCookieNames = responseCookies.mapTo(linkedSetOf()) { it.name },
                    setCookieMetadata = responseCookies.map { LibrusCookieMetadata(it.name, it.path, it.secure) }
                )
                onExchange?.invoke(
                    LibrusHttpExchangeDiagnostic(
                        requestHost = currentRequest.url.host,
                        requestPath = currentRequest.url.encodedPath,
                        statusCode = response.code,
                        location = location,
                        requestCookies = requestCookies,
                        responseCookieNames = httpResponse.setCookieNames,
                        bodyLengthBytes = body?.toByteArray(Charsets.UTF_8)?.size?.toLong()
                    )
                )
                return httpResponse
            }
        }
    }

    private fun validateInitialRequest(request: Request) {
        redirectResolver.resolve(request.url, request.url.toString())

        if (request.method != "GET" && request.method != "POST") {
            throw CatalogValidationException("Unsupported Librus authentication method")
        }
        if (request.method == "POST") {
            val url = request.url
            val oauthLogin = url.host == LOGIN_HOST && url.encodedPath == LOGIN_PATH &&
                url.queryParameterNames == setOf(CLIENT_ID_PARAMETER) &&
                url.queryParameter(CLIENT_ID_PARAMETER) == CLIENT_ID
            val mailboxPost = url.host == SYNERGIA_HOST &&
                url.encodedPath in setOf("/getRecipients", "/wiadomosci/5")
            if ((!oauthLogin && !mailboxPost) ||
                request.body?.contentType()?.let { it.type == "application" && it.subtype == "x-www-form-urlencoded" } != true
            ) {
                throw CatalogValidationException("Unsupported Librus POST request")
            }
        }

        val allowedHeaders = setOf(
            "accept",
            "accept-language",
            "cache-control",
            "content-type",
            "origin",
            "pragma",
            "referer",
            "sec-fetch-dest",
            "sec-fetch-mode",
            "sec-fetch-site",
            "x-requested-with",
            "requestkey",
            "user-agent"
        )
        if (request.headers.names().any { it.lowercase() !in allowedHeaders }) {
            throw CatalogValidationException("Authentication request contains unsupported headers")
        }
    }

    internal fun createRedirectRequest(sourceRequest: Request, target: HttpUrl): Request =
        Request.Builder()
            .url(target)
            .get()
            .build()

    private fun readBoundedBody(source: okio.BufferedSource?): String? {
        if (source == null) return null
        val buffer = Buffer()
        while (buffer.size <= MAX_RESPONSE_BYTES.toLong()) {
            val remaining = MAX_RESPONSE_BYTES.toLong() + 1 - buffer.size
            if (source.read(buffer, remaining) == -1L) break
        }
        if (buffer.size > MAX_RESPONSE_BYTES) {
            throw IOException("Librus authentication response is too large")
        }
        return buffer.readByteArray().toString(Charsets.UTF_8)
    }


    companion object {
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        private val REDIRECT_STATUS_RANGE = 300..399
        private const val LOGIN_HOST = "api.librus.pl"
        private const val SYNERGIA_HOST = "synergia.librus.pl"
        private const val LOGIN_PATH = "/OAuth/Authorization"
        private const val CLIENT_ID_PARAMETER = "client_id"
        private const val CLIENT_ID = "46"
        internal const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/146.0.0.0 Safari/537.36"
    }
}
