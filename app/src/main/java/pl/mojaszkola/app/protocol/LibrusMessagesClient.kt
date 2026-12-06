package pl.mojaszkola.app.protocol

import java.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

sealed interface LibrusMessagesInboxResult {
    data class Success(val messages: List<LibrusMessageSummary>, val payload: kotlinx.serialization.json.JsonElement) : LibrusMessagesInboxResult
    data object Unauthorized : LibrusMessagesInboxResult
    data object Unavailable : LibrusMessagesInboxResult
    data object InvalidResponse : LibrusMessagesInboxResult
}

sealed interface LibrusMessagesDetailResult {
    data class Success(val detail: LibrusMessageDetail) : LibrusMessagesDetailResult
    data object Unauthorized : LibrusMessagesDetailResult
    data object Unavailable : LibrusMessagesDetailResult
    data object InvalidResponse : LibrusMessagesDetailResult
}

/**
 * Native Kotlin implementation of the observed WolnaSzkola Wiadomości session flow.
 *
 * The selected Synergia API root is sticky for this account/client instance. A mailbox
 * session is considered valid only after the actual inbox JSON endpoint returns JSON.
 */
class LibrusMessagesClient(
    private val cookieJar: LibrusCookieJar,
    private val transport: LibrusAuthenticationExecutor,
    apiRoots: List<String>,
    private val reauthenticate: (() -> Boolean)? = null
) {
    private val roots: List<HttpUrl> = apiRoots.map { raw ->
        val url = raw.toHttpUrlOrNull() ?: throw CatalogValidationException("Invalid Librus API root")
        validateApiRoot(url)
        url
    }
    private val lock = Any()
    @Volatile private var selectedApiRoot: HttpUrl? = null
    @Volatile private var wiadomosciReady = false

    fun selectedApiRootForDiagnostics(): String? = selectedApiRoot?.toString()

    fun loadInbox(): LibrusMessagesInboxResult =
        synchronized(lock) { loadMessagesLocked("api/inbox/messages", LibrusMessageFolder.INBOX) }

    /** The reference tries outbox first, then the alternate sent endpoint when the first is empty. */
    fun loadSent(): LibrusMessagesInboxResult = synchronized(lock) {
        val outbox = loadMessagesLocked("api/outbox/messages", LibrusMessageFolder.SENT)
        if (outbox is LibrusMessagesInboxResult.Success && outbox.messages.isNotEmpty()) {
            outbox
        } else {
            val alternate = loadMessagesLocked("api/sent/messages", LibrusMessageFolder.SENT)
            if (alternate is LibrusMessagesInboxResult.Success || outbox !is LibrusMessagesInboxResult.Success) {
                alternate
            } else {
                outbox
            }
        }
    }

    private fun loadMessagesLocked(path: String, folder: LibrusMessageFolder): LibrusMessagesInboxResult {
        try {
            val response = executeMessagesWithRecovery { requestMessages(path) }
            return when {
                isSessionLost(response) || response.statusCode == 401 || response.statusCode == 403 ->
                    LibrusMessagesInboxResult.Unauthorized
                response.statusCode !in 200..299 -> LibrusMessagesInboxResult.Unavailable
                response.body.isNullOrBlank() -> LibrusMessagesInboxResult.InvalidResponse
                isHtml(response) -> LibrusMessagesInboxResult.Unauthorized
                else -> {
                    val json = runCatching { Json.parseToJsonElement(response.body!!) }.getOrNull()
                    if (json == null) LibrusMessagesInboxResult.InvalidResponse
                    else LibrusMessagesInboxResult.Success(LibrusMessageParser.parse(json, folder), json)
                }
            }
        } catch (_: IOException) {
            return LibrusMessagesInboxResult.Unavailable
        } catch (_: CatalogValidationException) {
            return LibrusMessagesInboxResult.InvalidResponse
        } catch (_: IllegalArgumentException) {
            return LibrusMessagesInboxResult.InvalidResponse
        }
    }

    /** Opens a message; the inbox detail GET is the observed mark-as-read operation. */
    fun loadMessageDetail(id: String, folder: LibrusMessageFolder): LibrusMessagesDetailResult = synchronized(lock) {
        if (folder == LibrusMessageFolder.ANNOUNCEMENT) return@synchronized LibrusMessagesDetailResult.InvalidResponse
        val numericId = id.removePrefix("w-").substringAfterLast('-')
        if (numericId.isBlank() || numericId.length > 32 || !numericId.all(Char::isDigit)) {
            return@synchronized LibrusMessagesDetailResult.InvalidResponse
        }
        try {
            val folderPath = if (folder == LibrusMessageFolder.SENT) "api/outbox/messages" else "api/inbox/messages"
            val response = executeMessagesWithRecovery { requestMessageDetail(folderPath, numericId) }
            if (response.statusCode in 200..299 && !isHtml(response) && !response.body.isNullOrBlank()) {
                val payload = runCatching { Json.parseToJsonElement(response.body!!) }.getOrNull()
                val detail = payload?.let { LibrusMessageParser.parseDetail(it, id, folder) }
                if (detail != null && (detail.body.isNotBlank() || detail.summary.subject != "(bez tematu)")) {
                    return@synchronized LibrusMessagesDetailResult.Success(detail)
                }
            }

            val legacyFolder = if (folder == LibrusMessageFolder.SENT) "6" else "5"
            val legacyUrl = SYNERGIA_URL.newBuilder()
                .addPathSegments("wiadomosci/1")
                .addPathSegment(legacyFolder)
                .addPathSegment(numericId)
                .build()
            val htmlResponse = runCatching { executeGet(legacyUrl, "text/html,application/xhtml+xml") }.getOrNull()
            val html = htmlResponse?.body
            if (htmlResponse != null && htmlResponse.statusCode in 200..299 && !html.isNullOrBlank()) {
                val detail = LibrusMessageParser.parseHtmlDetail(html, id, folder)
                if (detail != null) return@synchronized LibrusMessagesDetailResult.Success(detail)
            }

            val fallbackPayload = runCatching {
                apiGet(selectApiRoot(), "/Messages", extraPathSegments = listOf(numericId))
            }.getOrNull()
            val fallbackDetail = fallbackPayload?.let {
                runCatching { LibrusMessageParser.parseDetail(Json.parseToJsonElement(it), id, folder) }.getOrNull()
            }
            if (fallbackDetail != null && (fallbackDetail.body.isNotBlank() || fallbackDetail.summary.subject != "(bez tematu)")) {
                LibrusMessagesDetailResult.Success(fallbackDetail)
            } else if (response.statusCode == 401 || response.statusCode == 403 || isHtml(response)) {
                LibrusMessagesDetailResult.Unauthorized
            } else {
                LibrusMessagesDetailResult.InvalidResponse
            }
        } catch (_: IOException) {
            LibrusMessagesDetailResult.Unavailable
        } catch (_: IllegalArgumentException) {
            LibrusMessagesDetailResult.InvalidResponse
        }
    }

    private fun executeMessagesWithRecovery(request: () -> LibrusAuthenticationHttpResponse): LibrusAuthenticationHttpResponse {
        ensureWiadomosci(force = false)
        var response = request()
        if (isSessionLost(response)) {
            wiadomosciReady = false
            recoverWiadomosciSession()
            ensureWiadomosci(force = true)
            response = request()
        }
        if (isSessionLost(response)) {
            wiadomosciReady = false
            if (reauthenticate?.invoke() == true) {
                selectedApiRoot = null
                ensureWiadomosci(force = true)
                response = request()
            }
        }
        return response
    }

    private fun requestMessageDetail(path: String, id: String): LibrusAuthenticationHttpResponse {
        val url = MESSAGES_URL.newBuilder()
            .addPathSegments(path)
            .addPathSegment(id)
            .build()
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", MESSAGES_URL.newBuilder().addPathSegments("nowy/inbox").build().toString())
            .build()
        return transport.execute(request)
    }

    private fun ensureWiadomosci(force: Boolean) {
        if (wiadomosciReady && !force) return
        selectApiRoot()
        refreshOauth()
        activateWiadomosciUser()
        visit(SYNERGIA_URL.newBuilder().addPathSegment("wiadomosci2").build())
        visit(SYNERGIA_URL.newBuilder().addPathSegment("wiadomosci3").build())
        wiadomosciReady = true
    }

    /** First successful /Me wins: Gateway, API v2, then API v3. */
    private fun selectApiRoot(): HttpUrl {
        selectedApiRoot?.let { return it }
        roots.forEach { root ->
            val response = runCatching { executeGet(root.newBuilder().addPathSegment("Me").build(), JSON_ACCEPT) }
                .getOrNull() ?: return@forEach
            if (response.statusCode in 200..299 && !response.body.isNullOrBlank() &&
                runCatching { Json.parseToJsonElement(response.body!!) }.isSuccess
            ) {
                selectedApiRoot = root
                return root
            }
        }
        throw IOException("No authenticated Librus API root responded to /Me")
    }

    private fun refreshOauth() {
        val response = runCatching {
            executeGet(SYNERGIA_URL.newBuilder().addPathSegment("refreshToken").build(), "application/json, text/html, */*")
        }.getOrNull() ?: return
        val bodyToken = response.body?.let { OAUTH_TOKEN_PATTERN.find(it)?.groupValues?.getOrNull(1) }
        if (!bodyToken.isNullOrBlank() && bodyToken.length <= 4096 && bodyToken.none(Char::isWhitespace)) {
            cookieJar.saveFromResponse(
                SYNERGIA_URL,
                listOf(
                    okhttp3.Cookie.Builder()
                        .name("oauth_token")
                        .value(bodyToken)
                        .hostOnlyDomain(SYNERGIA_URL.host)
                        .path("/")
                        .secure()
                        .httpOnly()
                        .build()
                )
            )
        }
    }

    private fun activateWiadomosciUser() {
        runCatching {
            val tokenInfo = apiGet(selectApiRoot(), "/Auth/TokenInfo")
            val identifier = (Json.parseToJsonElement(tokenInfo) as? JsonObject)
                ?.get("UserIdentifier")?.jsonPrimitive?.content
            if (!identifier.isNullOrBlank()) {
                apiGet(selectApiRoot(), "/Auth/UserInfo", extraPathSegments = listOf(identifier))
            }
        }
    }

    /** Recovery after a real inbox 401/403 or HTML response, in WolnaSzkola order. */
    private fun recoverWiadomosciSession() {
        refreshOauth()
        val root = selectedApiRoot ?: runCatching { selectApiRoot() }.getOrNull()
        val token = root?.let { selectedRoot ->
            runCatching {
                val tokenPayload = apiGet(selectedRoot, "/Auth/AutoLoginToken")
                val tokenObject = Json.parseToJsonElement(tokenPayload) as? JsonObject
                    ?: return@runCatching null
                val nested = tokenObject["AutoLoginToken"] as? JsonObject
                tokenObject["Token"]?.jsonPrimitive?.content
                    ?: nested?.get("Token")?.jsonPrimitive?.content
                    ?: nested?.get("token")?.jsonPrimitive?.content
            }.getOrNull()
        }

        // The reference treats AutoLoginToken as best-effort: a failed token request
        // must not skip the following inbox retry or the later full-login recovery.
        if (!token.isNullOrBlank()) {
            val handoffUrl = MESSAGES_URL.newBuilder()
                .addPathSegment("loguj")
                .addPathSegment(token)
                .build()
            visit(handoffUrl)
        }

        // WolnaSzkola copies every unexpired Synergia cookie only after attempting /loguj/{token}.
        val sourceNames = cookieJar.cookieNamesForHost(SYNERGIA_URL)
        cookieJar.copyCookiesToHost(SYNERGIA_URL, MESSAGES_URL, sourceNames)
        visit(MESSAGES_URL.newBuilder().addPathSegments("nowy/inbox").build())
    }

    private fun apiGet(root: HttpUrl, path: String, attempt: Int = 0, extraPathSegments: List<String> = emptyList()): String {
        val segments = path.removePrefix("/").split('/') + extraPathSegments
        if (segments.any { it.isBlank() || it == "." || it == ".." }) throw CatalogValidationException("Invalid Librus API path")
        val urlBuilder = root.newBuilder()
        segments.forEach { segment -> urlBuilder.addPathSegment(segment) }
        val response = executeGet(urlBuilder.build(), JSON_ACCEPT)
        if (response.statusCode == 401 && attempt < 2) {
            if (attempt == 1) {
                if (reauthenticate?.invoke() != true) throw IOException("Librus API reauthentication failed")
                selectedApiRoot = null
                wiadomosciReady = false
                val newRoot = selectApiRoot()
                return apiGet(newRoot, path, attempt + 1, extraPathSegments)
            }
            return apiGet(root, path, attempt + 1, extraPathSegments)
        }
        if (response.statusCode !in 200..299) throw IOException("Librus API request failed: ${response.statusCode}")
        return response.body ?: "{}"
    }

    private fun requestMessages(path: String): LibrusAuthenticationHttpResponse {
        val url = MESSAGES_URL.newBuilder()
            .addPathSegments(path)
            .addQueryParameter("page", "1")
            .addQueryParameter("limit", "80")
            .addQueryParameter("sort", "date:DESC")
            .build()
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", MESSAGES_URL.newBuilder().addPathSegments("nowy/inbox").build().toString())
            .build()
        return transport.execute(request)
    }

    private fun executeGet(url: HttpUrl, accept: String): LibrusAuthenticationHttpResponse {
        val request = Request.Builder().url(url).get().header("Accept", accept).build()
        return transport.execute(request)
    }

    private fun visit(url: HttpUrl) {
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "text/html,application/xhtml+xml")
            .build()
        runCatching { transport.execute(request) }
    }

    private fun isSessionLost(response: LibrusAuthenticationHttpResponse): Boolean =
        response.statusCode == 401 || response.statusCode == 403 ||
            (response.statusCode in 200..299 && isHtml(response))

    private fun isHtml(response: LibrusAuthenticationHttpResponse): Boolean {
        val type = response.contentType.orEmpty().lowercase()
        val body = response.body.orEmpty().trimStart().lowercase()
        return "text/html" in type || body.startsWith("<!doctype html") ||
            body.startsWith("<html") || body.startsWith("<form") || body.startsWith("<head")
    }

    private fun validateApiRoot(url: HttpUrl) {
        val valid = url.scheme == "https" && url.port == 443 && when {
            url.host == "synergia.librus.pl" && url.encodedPath.trimEnd('/') == "/gateway/api/2.0" -> true
            url.host == "api.librus.pl" && url.encodedPath.trimEnd('/') in setOf("/2.0", "/3.0") -> true
            else -> false
        }
        if (!valid || url.query != null || url.fragment != null || url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw CatalogValidationException("Untrusted Librus API root")
        }
    }

    companion object {
        private const val JSON_ACCEPT = "application/json"
        private val SYNERGIA_URL = "https://synergia.librus.pl/".toHttpUrlOrNull()!!
        private val MESSAGES_URL = "https://wiadomosci.librus.pl/".toHttpUrlOrNull()!!
        private val OAUTH_TOKEN_PATTERN = Regex("""oauth_token["']?\s*[:=]\s*["']([^"']+)""", RegexOption.IGNORE_CASE)
    }
}
