package pl.mojaszkola.app.protocol

import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * One-shot, read-only comparison of three independent Wiadomości SSO paths.
 * Each invocation receives a fresh cookie jar cloned from the account session.
 * No credentials, cookie values, tokens, or response bodies are returned.
 */
internal object LibrusMailboxAuthExperiment {
    private const val SYNERGIA = "https://synergia.librus.pl"
    private const val MESSAGES = "https://wiadomosci.librus.pl"

    fun run(
        method: String,
        cookieJar: LibrusCookieJar,
        transport: LibrusAuthenticationExecutor,
        apiRoots: List<String>
    ): String {
        val lines = mutableListOf<String>()
        fun log(value: String) { lines += value }
        return try {
            when (method) {
                "oauth" -> runOAuthAutoLogin(cookieJar, transport, apiRoots, ::log)
                "legacy" -> runLegacyMultiDomain(cookieJar, transport, ::log)
                "direct" -> runDirectWiadomosci3(cookieJar, transport, ::log)
                else -> return "Невідомий сценарій."
            }
            probeInbox(cookieJar, transport, ::log)
            lines.joinToString("\n")
        } catch (error: Exception) {
            log("experiment=failed type=${error::class.simpleName ?: "Exception"}")
            lines.joinToString("\n")
        }
    }

    private fun runOAuthAutoLogin(
        jar: LibrusCookieJar,
        transport: LibrusAuthenticationExecutor,
        roots: List<String>,
        log: (String) -> Unit
    ) {
        log("method=OAuth AutoLoginToken")
        val root = selectApiRoot(roots, transport, log)
            ?: throw IOException("No Synergia API root accepted /Me")
        val refresh = get(transport, "$SYNERGIA/refreshToken")
        log("step=refreshToken status=${refresh.statusCode} setCookieNames=${refresh.setCookieNames.sorted().joinToString(",").ifEmpty { "none" }}")
        val tokenResponse = get(transport, "${root.trimEnd('/')}/Auth/AutoLoginToken")
        log("step=AutoLoginToken status=${tokenResponse.statusCode}")
        val token = extractToken(tokenResponse.body.orEmpty())
            ?: throw IOException("AutoLoginToken missing")
        val handoff = get(transport, "$MESSAGES/loguj/${encodePath(token)}")
        log("step=loguj status=${handoff.statusCode} host=${handoff.finalUrl.host} setCookieNames=${handoff.setCookieNames.sorted().joinToString(",").ifEmpty { "none" }}")
        val copied = jar.copyHostWithDiagnostics("synergia.librus.pl", "wiadomosci.librus.pl")
        log("step=cookie-host-copy copiedCount=${copied.size} copiedNames=${copied.map { it.name }.distinct().sorted().joinToString(",").ifEmpty { "none" }}")
        val inboxPage = get(transport, "$MESSAGES/nowy/inbox")
        log("step=nowy-inbox status=${inboxPage.statusCode} html=${LibrusMessageParser.isHtml(inboxPage.body.orEmpty(), inboxPage.contentType)}")
    }

    private fun runLegacyMultiDomain(
        jar: LibrusCookieJar,
        transport: LibrusAuthenticationExecutor,
        log: (String) -> Unit
    ) {
        log("method=Legacy MultiDomainLogon / AutoLogon")
        followManualRedirects("$SYNERGIA/wiadomosci2", transport, log, "legacy-wiadomosci2")
        val names = jar.cookieNamesForHost("https://wiadomosci.librus.pl/".toHttpUrlOrNull()!!)
        log("step=messages-host-cookies names=${names.sorted().joinToString(",").ifEmpty { "none" }}")
    }

    private fun runDirectWiadomosci3(
        jar: LibrusCookieJar,
        transport: LibrusAuthenticationExecutor,
        log: (String) -> Unit
    ) {
        log("method=Direct /wiadomosci3 redirect flow")
        followManualRedirects("$SYNERGIA/wiadomosci3", transport, log, "direct-wiadomosci3")
        val messagesUrl = "$MESSAGES/api/me".toHttpUrlOrNull()!!
        val me = get(transport, messagesUrl.toString())
        log("step=messages-api-me status=${me.statusCode} html=${LibrusMessageParser.isHtml(me.body.orEmpty(), me.contentType)}")
        val names = jar.cookieNamesForHost(messagesUrl)
        log("step=messages-host-cookies names=${names.sorted().joinToString(",").ifEmpty { "none" }}")
    }

    private fun selectApiRoot(
        roots: List<String>,
        transport: LibrusAuthenticationExecutor,
        log: (String) -> Unit
    ): String? {
        roots.forEach { raw ->
            val url = raw.trimEnd('/') + "/Me"
            val response = runCatching { get(transport, url) }.getOrNull()
            log("step=Me host=${url.toHttpUrlOrNull()?.host ?: "unknown"} status=${response?.statusCode ?: "transport-error"}")
            if (response != null && response.statusCode in 200..299 &&
                runCatching { Json.parseToJsonElement(response.body.orEmpty()) }.isSuccess) return raw
        }
        return null
    }

    private fun followManualRedirects(
        initialUrl: String,
        transport: LibrusAuthenticationExecutor,
        log: (String) -> Unit,
        label: String
    ) {
        var current = initialUrl.toHttpUrlOrNull() ?: throw IOException("Invalid initial URL")
        val visited = mutableSetOf<String>()
        repeat(10) { hop ->
            if (!visited.add(current.toString())) throw IOException("Redirect loop")
            val request = Request.Builder()
                .url(current)
                .header("Accept", "text/html,application/xhtml+xml,application/xml")
                .tag(LibrusManualRedirectRequest::class.java, LibrusManualRedirectRequest)
                .get()
                .build()
            val response = transport.execute(request)
            val location = response.location
            val marker = when {
                location?.contains("MultiDomainLogon", true) == true -> "MultiDomainLogon"
                location?.contains("AutoLogon", true) == true -> "AutoLogon"
                response.body.orEmpty().contains("AutoLogon", true) -> "body-AutoLogon"
                else -> "none"
            }
            log("step=$label hop=${hop + 1} host=${response.finalUrl.host} path=${safePath(response.finalUrl.encodedPath)} status=${response.statusCode} locationHost=${location?.let { current.resolve(it)?.host } ?: "none"} marker=$marker setCookieNames=${response.setCookieNames.sorted().joinToString(",").ifEmpty { "none" }}")
            if (response.statusCode !in 300..399 || location.isNullOrBlank()) return
            current = current.resolve(location) ?: throw IOException("Invalid redirect location")
            if (current.scheme != "https" || !current.host.endsWith("librus.pl")) {
                throw IOException("Redirect outside Librus host boundary")
            }
        }
        throw IOException("Redirect limit exceeded")
    }

    private fun probeInbox(
        jar: LibrusCookieJar,
        transport: LibrusAuthenticationExecutor,
        log: (String) -> Unit
    ) {
        val url = "$MESSAGES/api/inbox/messages?page=1&limit=10&sort=date:DESC"
        val response = get(transport, url)
        val body = response.body.orEmpty()
        val isHtml = LibrusMessageParser.isHtml(body, response.contentType)
        val parsedCount = if (response.statusCode in 200..299 && !isHtml) {
            runCatching {
                val json = Json.parseToJsonElement(body)
                LibrusMessageParser.parse(json, LibrusMessageFolder.INBOX).size
            }.getOrDefault(-1)
        } else -1
        val names = jar.cookieNamesForRequest(url.toHttpUrlOrNull()!!)
        log("probe=inbox status=${response.statusCode} html=$isHtml jsonParsedCount=$parsedCount requestCookieNames=${names.sorted().joinToString(",").ifEmpty { "none" }}")
    }

    private fun get(transport: LibrusAuthenticationExecutor, url: String): LibrusAuthenticationHttpResponse {
        val request = Request.Builder().url(url).header("Accept", "application/json, text/plain, text/html, */*").get().build()
        return transport.execute(request)
    }

    private fun extractToken(body: String): String? = runCatching {
        val json = Json.parseToJsonElement(body) as? JsonObject ?: return@runCatching null
        val nested = json["AutoLoginToken"] as? JsonObject
        listOf(json["Token"], nested?.get("Token"), nested?.get("token"))
            .filterIsInstance<JsonPrimitive>()
            .firstOrNull()?.content?.takeIf { it.isNotBlank() && it.length <= 4096 }
    }.getOrNull()

    private fun encodePath(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name())
    private fun safePath(path: String): String = path.replace(Regex("/loguj/[^/]+"), "/loguj/{token}")
        .replace(Regex("/UserInfo/[^/]+"), "/UserInfo/{identifier}")
}
