package pl.mojaszkola.app.protocol

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.FormBody
import okio.Buffer

/**
 * Mailbox-only transport. It shares the selected account's cookie jar but has
 * a deliberately separate request policy from authentication and dashboard APIs.
 *
 * Reads are limited to the observed Wiadomości API and Synergia message pages.
 * The only write operation currently admitted is the legacy message compose
 * form at /wiadomosci/5. No other module receives this executor.
 */
class LibrusMailboxTransport internal constructor(
    cookieJar: CookieJar,
    private val redirectResolver: LibrusRedirectResolver,
    baseClient: OkHttpClient
) : LibrusAuthenticationExecutor {

    constructor(
        cookieJar: LibrusCookieJar,
        redirectResolver: LibrusRedirectResolver = LibrusRedirectResolver()
    ) : this(cookieJar, redirectResolver, OkHttpClient())

    private val client = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .cookieJar(cookieJar)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    @Throws(IOException::class)
    override fun execute(request: Request): LibrusAuthenticationHttpResponse {
        val initial = request.newBuilder()
            .header("User-Agent", MAILBOX_USER_AGENT)
            .build()
        validateRequest(initial)

        var current = initial
        var redirects = 0
        while (true) {
            client.newCall(current).execute().use { response ->
                val location = response.header("Location")
                if (response.code in REDIRECT_CODES && !location.isNullOrBlank()) {
                    val target = redirectResolver.resolve(current.url, location, redirects)
                    // Match WolnaSzkola's sessionFetchFollow: every 3xx hop becomes GET,
                    // while the request headers survive except for the form Content-Type.
                    // In particular Referer, X-Requested-With and requestkey must survive
                    // redirects from Synergia's compose/recipient forms.
                    val redirectedHeaders = current.headers.newBuilder()
                        .removeAll("Content-Type")
                        .build()
                    val redirected = current.newBuilder()
                        .url(target)
                        .headers(redirectedHeaders)
                        .get()
                        .build()
                    validateRequest(redirected)
                    current = redirected
                    redirects++
                    return@use
                }

                val body = response.body?.source()?.let { source ->
                    val buffer = Buffer()
                    while (buffer.size <= MAX_RESPONSE_BYTES.toLong()) {
                        val remaining = MAX_RESPONSE_BYTES.toLong() + 1 - buffer.size
                        if (source.read(buffer, remaining) == -1L) break
                    }
                    if (buffer.size > MAX_RESPONSE_BYTES) {
                        throw IOException("Mailbox response is too large")
                    }
                    buffer.readByteArray().toString(Charsets.UTF_8)
                }
                return LibrusAuthenticationHttpResponse(
                    statusCode = response.code,
                    body = body,
                    contentType = response.header("Content-Type"),
                    location = location,
                    finalUrl = current.url,
                    setCookieNames = Cookie.parseAll(current.url, response.headers).mapTo(linkedSetOf()) { it.name }
                )
            }
        }
    }

    private fun validateRequest(request: Request) {
        val url = request.url
        if (url.scheme != "https" || url.port != 443 ||
            url.encodedUsername.isNotEmpty() || url.encodedPassword.isNotEmpty() || url.fragment != null
        ) throw CatalogValidationException("Mailbox request URL is not trusted")

        val host = url.host.lowercase()
        if (host !in setOf(MESSAGES_HOST, SYNERGIA_HOST, API_HOST)) {
            throw CatalogValidationException("Mailbox request host is not allowed")
        }

        val allowedHeaders = setOf("accept", "content-type", "referer", "requestkey", "user-agent", "x-requested-with")
        if (request.headers.names().any { it.lowercase() !in allowedHeaders }) {
            throw CatalogValidationException("Mailbox request contains unsupported headers")
        }

        when (request.method) {
            "GET" -> {
                if (request.body != null || !isAllowedReadPath(host, url.encodedPath)) {
                    throw CatalogValidationException("Mailbox GET path is not allowed")
                }
                if (request.header("Content-Type") != null) {
                    throw CatalogValidationException("Mailbox GET contains a write-only content type")
                }
            }
            "POST" -> validateComposePost(request, host, url.encodedPath)
            else -> throw CatalogValidationException("Mailbox HTTP method is not allowed")
        }
    }

    private fun validateComposePost(request: Request, host: String, path: String) {
        if (host != SYNERGIA_HOST || path !in setOf(COMPOSE_SUBMIT_PATH, RECIPIENTS_SUBMIT_PATH)) {
            throw CatalogValidationException("Mailbox POST destination is not allowed")
        }
        val referer = request.header("Referer")?.toHttpUrlOrNull()
            ?: throw CatalogValidationException("Mailbox form Referer is missing")
        if (referer.scheme != "https" || referer.host != SYNERGIA_HOST || referer.port != 443 ||
            !COMPOSE_REFERER.matches(referer.encodedPath)
        ) throw CatalogValidationException("Mailbox form Referer is not allowed")

        val body = request.body as? FormBody
            ?: throw CatalogValidationException("Mailbox POST must use URL-encoded form data")
        if (body.contentLength() !in 1..MAX_FORM_BYTES.toLong()) {
            throw CatalogValidationException("Mailbox form size is invalid")
        }
        val fields = (0 until body.size).mapTo(mutableSetOf()) { body.name(it) }
        if (request.header("Content-Type")?.substringBefore(';') != "application/x-www-form-urlencoded") {
            throw CatalogValidationException("Mailbox form content type is invalid")
        }

        if (path == COMPOSE_SUBMIT_PATH) {
            val hasRecipient = "DoKogo" in fields || "DoKogo[]" in fields
            if (!hasRecipient || "temat" !in fields || "tresc" !in fields || "wyslij" !in fields ||
                request.header("Accept")?.contains("text/html", ignoreCase = true) != true
            ) throw CatalogValidationException("Mailbox compose form is incomplete")
        } else {
            val required = setOf("poprzednia", "tabZaznaczonych", "czyWirtualneKlasy", "idGrupy")
            if (!fields.containsAll(required) ||
                request.header("Accept")?.contains("text/html", ignoreCase = true) != true ||
                request.header("X-Requested-With")?.equals("XMLHttpRequest", ignoreCase = true) != true
            ) throw CatalogValidationException("Mailbox recipient lookup form is incomplete")
        }
    }

    private fun isAllowedReadPath(host: String, path: String): Boolean {
        if (host == API_HOST) {
            return path.matches(Regex("^/(?:2\\.0|3\\.0)/(?:Messages(?:/[1-9]\\d{0,11})?|Classes)$"))
        }
        if (host == MESSAGES_HOST) {
            return path == "/api/me" ||
                path == "/nowy/inbox" ||
                path.startsWith("/api/inbox/") ||
                path.startsWith("/api/outbox/") ||
                path.startsWith("/api/sent/") ||
                path.startsWith("/api/receivers") ||
                path == "/api/tags"
        }
        return path == "/wiadomosci" ||
            path == "/wiadomosci/5" ||
            path == "/wiadomosci/6" ||
            path == "/wiadomosci/2/5" ||
            path == "/wiadomosci/2/6" ||
            path.matches(Regex("^/wiadomosci/(?:1/[56]|2/5|3/[56])/\\d+$")) ||
            path == "/Messages" || path == "/Messages/" || path.matches(Regex("^/Messages/[1-9]\\d{0,11}$")) ||
            path == "/gateway/api/2.0/Classes" ||
            path == "/gateway/api/2.0/Messages" ||
            path.matches(Regex("^/gateway/api/2.0/Messages/[1-9]\\d{0,11}$")) ||
            path == "/loguj" || path.startsWith("/loguj/")
    }

    companion object {
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        const val MAX_FORM_BYTES = 64 * 1024
        private const val MESSAGES_HOST = "wiadomosci.librus.pl"
        private const val API_HOST = "api.librus.pl"
        private const val SYNERGIA_HOST = "synergia.librus.pl"
        private const val COMPOSE_SUBMIT_PATH = "/wiadomosci/5"
        private const val RECIPIENTS_SUBMIT_PATH = "/getRecipients"
        private val COMPOSE_REFERER = Regex("^/wiadomosci/(?:2/[56]|3/[56]/\\d+|2/5/\\d+)$")
        private val REDIRECT_CODES = 300..399
        private const val MAILBOX_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }
}
