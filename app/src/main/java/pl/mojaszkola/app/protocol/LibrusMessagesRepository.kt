package pl.mojaszkola.app.protocol

import java.util.Base64
import java.text.Normalizer
import okhttp3.Request
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class LibrusMessageSummary(
    val id: String,
    val sender: String,
    val subject: String,
    val preview: String,
    val sentAt: String,
    val readAt: String? = null,
    val hasAttachments: Boolean = false
) {
    val isUnread: Boolean get() = readAt.isNullOrBlank()
}

@Serializable
data class LibrusMessageRecipient(
    val id: String,
    val name: String,
    val typeId: String,
    val group: String,
    val classId: String? = null
)

data class LibrusMessageDetail(
    val id: String,
    val sender: String,
    val subject: String,
    val body: String,
    val sentAt: String,
    val readAt: String? = null,
    val hasAttachments: Boolean = false,
    val replyRecipientId: String? = null
)

sealed interface LibrusMessagesResult {
    data class Success(
        val messages: List<LibrusMessageSummary>,
        val unreadCount: Int?,
        val fromCache: Boolean = false,
        val diagnostic: String? = null
    ) : LibrusMessagesResult
    data class Failure(val diagnostic: String) : LibrusMessagesResult
    data object Unauthorized : LibrusMessagesResult
    data object Unavailable : LibrusMessagesResult
    data object Unknown : LibrusMessagesResult
}

sealed interface LibrusMessageDetailResult {
    data class Success(val message: LibrusMessageDetail, val fromCache: Boolean = false) : LibrusMessageDetailResult
    data object Unauthorized : LibrusMessageDetailResult
    data object Unavailable : LibrusMessageDetailResult
    data object Unknown : LibrusMessageDetailResult
}

interface LibrusMessagesCache {
    fun readInbox(): List<LibrusMessageSummary>?
    fun writeInbox(messages: List<LibrusMessageSummary>)
    fun readSent(): List<LibrusMessageSummary>? = null
    fun writeSent(messages: List<LibrusMessageSummary>) {}
    fun readMessage(id: String): LibrusMessageDetail?
    fun writeMessage(message: LibrusMessageDetail)
}

class LibrusMessagesRepository(
    private val requestFactory: ProtocolRequestFactory,
    private val executor: LibrusAuthenticationExecutor,
    private val cache: LibrusMessagesCache,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val recoverSynergiaAccess: () -> Boolean = { false },
    private val apiRootProvider: () -> String = { "gateway" }
) {
    /** Primary messages SPA API request. This result is used to validate session recovery. */
    fun loadInboxPrimary(page: Int = 1, limit: Int = 80): LibrusMessagesResult {
        require(page >= 1 && limit in 1..100)
        val request = runCatching {
            withMessagesHeaders(requestFactory.create(INBOX_ENDPOINT_ID, queryParameters = mapOf(
                "page" to page.toString(), "limit" to limit.toString(), "sort" to "date:DESC"
            )))
        }.getOrNull() ?: return LibrusMessagesResult.Failure("inbox_api=request_unavailable")
        var inboxError = ""
        val response = runCatching { executor.execute(request) }
            .onFailure { inboxError = it.javaClass.simpleName }
            .getOrNull()
            ?: return LibrusMessagesResult.Failure("inbox_api=transport_error:$inboxError")
        val endpoint = "${response.finalUrl.host}${response.finalUrl.encodedPath}"
        if (response.statusCode == 401 || response.statusCode == 403 ||
            (response.statusCode in 200..299 && isHtmlResponse(response.contentType, response.body))
        ) return LibrusMessagesResult.Unauthorized
        if (response.statusCode !in 200..299) {
            return LibrusMessagesResult.Failure("inbox_api=status_${response.statusCode}; content_type=${response.contentType ?: "missing"}; endpoint=$endpoint")
        }
        val parsed = parseJsonMessages(response.body, sent = false)
        if (parsed == null) return LibrusMessagesResult.Failure("inbox_api=empty_or_unrecognized; endpoint=$endpoint")
        cacheInbox(parsed)
        return LibrusMessagesResult.Success(parsed, loadUnreadCount())
    }

    /** Synergia fallbacks are deliberately separate from the SPA API session check. */
    fun loadInboxFallback(page: Int = 1, limit: Int = 80): LibrusMessagesResult {
        require(page >= 1 && limit in 1..100)
        var lastDiagnostic = "inbox_fallbacks=empty"
        val synergia = runCatching {
            requestFactory.create(synergiaInboxEndpointId(), queryParameters = mapOf(
                "alternativeBody" to "true", "changeNewLine" to "1", "getAllTypes" to "1",
                "page" to page.toString(), "limit" to limit.toString()
            )).newBuilder().header("Accept", "application/json").build()
        }.getOrNull()
        if (synergia != null) {
            var synergiaError = ""
            val response = runCatching { executor.execute(synergia) }
                .onFailure { synergiaError = it.javaClass.simpleName }
                .getOrNull()
            if (response == null) lastDiagnostic = "inbox_synergia=exception:$synergiaError"
            if (response != null && response.statusCode in 200..299 &&
                !isHtmlResponse(response.contentType, response.body)) {
                val parsed = parseJsonMessages(response.body, sent = false)
                if (!parsed.isNullOrEmpty()) {
                    cacheInbox(parsed)
                    return LibrusMessagesResult.Success(parsed, null, diagnostic = "inbox_source=synergia_messages")
                }
                lastDiagnostic = "inbox_synergia=empty_or_unrecognized"
            } else if (response != null) {
                lastDiagnostic = "inbox_synergia=status_${response.statusCode}"
            }
        }
        val htmlMessages = mutableListOf<LibrusMessageSummary>()
        var htmlUnauthorized = false
        for (path in listOf("/wiadomosci/5", "/wiadomosci")) {
            val response = executeSynergiaGet(path) ?: continue
            if (response.statusCode == 401 || response.statusCode == 403 ||
                isLoginOrDeniedHtml(response.body.orEmpty())
            ) {
                htmlUnauthorized = true
                continue
            }
            if (response.statusCode in 200..299) {
                htmlMessages += parseInboxHtml(response.body.orEmpty(), sent = false)
            }
        }
        val uniqueHtml = htmlMessages.distinctBy { it.id }
        if (uniqueHtml.isNotEmpty()) {
            cacheInbox(uniqueHtml)
            return LibrusMessagesResult.Success(uniqueHtml, null, diagnostic = "inbox_source=synergia_html")
        }
        if (htmlUnauthorized) return LibrusMessagesResult.Unauthorized
        return withInboxDiagnostic("$lastDiagnostic; inbox_html=empty")
    }

    fun loadInbox(page: Int = 1, limit: Int = 80): LibrusMessagesResult {
        val primary = loadInboxPrimary(page, limit)
        if (primary is LibrusMessagesResult.Success && primary.messages.isNotEmpty()) return primary
        val fallback = loadInboxFallback(page, limit)
        if (fallback is LibrusMessagesResult.Success && fallback.messages.isNotEmpty()) return fallback
        if (primary is LibrusMessagesResult.Success) return primary
        if (fallback is LibrusMessagesResult.Success) return fallback
        if (primary is LibrusMessagesResult.Unauthorized && fallback is LibrusMessagesResult.Unauthorized) {
            return LibrusMessagesResult.Unauthorized
        }
        if (primary is LibrusMessagesResult.Failure && fallback is LibrusMessagesResult.Failure) {
            return LibrusMessagesResult.Failure(primary.diagnostic + "; " + fallback.diagnostic)
        }
        return fallback
    }

    /** Primary SPA outbox API only; use this when validating a recovered messages session. */
    fun loadSentPrimary(page: Int = 1, limit: Int = 80): LibrusMessagesResult {
        require(page >= 1 && limit in 1..100)
        var unauthorized = false
        var validEmptyResponse = false
        var lastDiagnostic = "sent_api=unavailable"
        for (pathId in listOf(SENT_ENDPOINT_ID, SENT_ALTERNATE_ENDPOINT_ID)) {
            val request = runCatching {
                requestFactory.create(pathId, queryParameters = mapOf(
                    "page" to page.toString(), "limit" to limit.toString(), "sort" to "date:DESC"
                )).newBuilder()
                    .header("Accept", "application/json, text/plain, */*")
                    .header("Referer", MESSAGES_INBOX_REFERER)
                    .build()
            }.getOrNull() ?: continue
            val response = runCatching { executor.execute(request) }.getOrNull() ?: continue
            if (response.statusCode == 401 || response.statusCode == 403 ||
                (response.statusCode in 200..299 && isHtmlResponse(response.contentType, response.body))
            ) {
                unauthorized = true
                lastDiagnostic = "sent_api=unauthorized"
                continue
            }
            if (response.statusCode in 200..299 && !isHtmlResponse(response.contentType, response.body)) {
                val parsed = parseJsonMessages(response.body, sent = true)
                if (parsed != null) {
                    if (parsed.isNotEmpty()) {
                        cacheSent(parsed)
                        return LibrusMessagesResult.Success(parsed, null)
                    }
                    validEmptyResponse = true
                    lastDiagnostic = "sent_api=empty"
                } else {
                    lastDiagnostic = "sent_api=empty_or_unrecognized"
                }
            } else lastDiagnostic = "sent_api=status_${response.statusCode}"
        }
        return when {
            unauthorized -> LibrusMessagesResult.Unauthorized
            validEmptyResponse -> LibrusMessagesResult.Success(emptyList(), null)
            else -> LibrusMessagesResult.Failure(lastDiagnostic)
        }
    }

    fun loadSentFallback(): LibrusMessagesResult {
        val html = executeSynergiaGet("/wiadomosci/6")
        val htmlUnauthorized = html != null && (
            html.statusCode == 401 || html.statusCode == 403 || isLoginOrDeniedHtml(html.body.orEmpty())
        )
        if (html != null && html.statusCode in 200..299 && !htmlUnauthorized) {
            val parsed = parseInboxHtml(html.body.orEmpty(), sent = true)
            if (parsed.isNotEmpty()) {
                cacheSent(parsed)
                return LibrusMessagesResult.Success(parsed, null, diagnostic = "sent_source=synergia_html")
            }
        }
        return if (htmlUnauthorized) LibrusMessagesResult.Unauthorized
        else withSentDiagnostic("sent_html=empty")
    }

    fun loadSent(page: Int = 1, limit: Int = 80): LibrusMessagesResult {
        val primary = loadSentPrimary(page, limit)
        if (primary is LibrusMessagesResult.Success && primary.messages.isNotEmpty()) return primary
        val fallback = loadSentFallback()
        if (fallback is LibrusMessagesResult.Success && fallback.messages.isNotEmpty()) return fallback
        if (primary is LibrusMessagesResult.Success) return primary
        if (fallback is LibrusMessagesResult.Success) return fallback
        if (primary is LibrusMessagesResult.Unauthorized && fallback is LibrusMessagesResult.Unauthorized) {
            return LibrusMessagesResult.Unauthorized
        }
        if (primary is LibrusMessagesResult.Failure && fallback is LibrusMessagesResult.Failure) {
            return LibrusMessagesResult.Failure(primary.diagnostic + "; " + fallback.diagnostic)
        }
        return fallback
    }

    private fun synergiaInboxEndpointId(): String = when (apiRootProvider()) {
        "api-v2" -> SYNERGIA_INBOX_API_V2_ENDPOINT_ID
        "api-v3" -> SYNERGIA_INBOX_API_V3_ENDPOINT_ID
        else -> SYNERGIA_INBOX_ENDPOINT_ID
    }

    private fun synergiaMessageDetailEndpointId(): String = when (apiRootProvider()) {
        "api-v2" -> SYNERGIA_MESSAGE_DETAIL_API_V2_ENDPOINT_ID
        "api-v3" -> SYNERGIA_MESSAGE_DETAIL_API_V3_ENDPOINT_ID
        else -> SYNERGIA_MESSAGE_DETAIL_ENDPOINT_ID
    }

    private fun classEndpointId(): String = when (apiRootProvider()) {
        "api-v2" -> CLASS_API_V2_ENDPOINT_ID
        "api-v3" -> CLASS_API_V3_ENDPOINT_ID
        else -> "class"
    }

    private fun cacheInbox(messages: List<LibrusMessageSummary>) {
        runCatching { cache.writeInbox(messages) }
    }

    private fun cacheSent(messages: List<LibrusMessageSummary>) {
        runCatching { cache.writeSent(messages) }
    }

    private fun executeSynergiaGet(path: String): LibrusAuthenticationHttpResponse? {
        if (!path.startsWith("/") || path.startsWith("//") || path.contains("..") ||
            path.contains("?") || path.contains("#")
        ) return null
        val request = Request.Builder()
            .url("https://synergia.librus.pl$path".toHttpUrl())
            .header("Accept", "text/html,application/xhtml+xml,application/json")
            .get()
            .build()
        val response = runCatching { executor.execute(request) }.getOrNull() ?: return null
        val denied = response.statusCode == 401 || response.statusCode == 403 ||
            isLoginOrDeniedHtml(response.body.orEmpty())
        if (denied && recoverSynergiaAccess()) {
            return runCatching { executor.execute(request) }.getOrNull()
        }
        return response
    }

    private fun parseJsonMessages(body: String?, sent: Boolean): List<LibrusMessageSummary>? {
        if (body.isNullOrBlank()) return null
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return null
        val candidates = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["data"] as? JsonArray)
                ?: (root["Messages"] as? JsonArray)
                ?: (root["messages"] as? JsonArray)
                ?: ((root["data"] as? JsonObject)?.get("Messages") as? JsonArray)
            else -> null
        } ?: return null
        return candidates.mapNotNull { parseSummary(it, sent) }
    }

    private fun parseInboxHtml(html: String, sent: Boolean): List<LibrusMessageSummary> {
        val result = mutableListOf<LibrusMessageSummary>()
        val rows = Regex("<tr\\b[\\s\\S]*?</tr>", RegexOption.IGNORE_CASE).findAll(html)
        for (rowMatch in rows) {
            val row = rowMatch.value
            val link = Regex("wiadomosci/1/(\\d+)/(\\d+)", RegexOption.IGNORE_CASE).find(row) ?: continue
            val folder = link.groupValues[1]
            val id = link.groupValues[2]
            if (sent && folder != "6") continue
            if (!sent && folder == "6") continue
            val cells = Regex("<td\\b[^>]*>([\\s\\S]*?)</td>", RegexOption.IGNORE_CASE)
                .findAll(row).toList()
            val texts = cells.map { htmlToText(it.groupValues[1]) }.filter(String::isNotBlank)
            val date = texts.firstOrNull { Regex("\\d{4}-\\d{2}-\\d{2}|\\d{1,2}\\.\\d{1,2}\\.\\d{4}").containsMatchIn(it) }
                ?: texts.lastOrNull().orEmpty()
            val linked = cells.filter { Regex("wiadomosci/1/", RegexOption.IGNORE_CASE).containsMatchIn(it.value) }
                .map { htmlToText(it.groupValues[1]) }
                .filter { it.isNotBlank() && it != date }
            val subject = linked.getOrNull(1) ?: linked.firstOrNull()
                ?: texts.firstOrNull { it != date && it.length > 2 }.orEmpty()
            val sender = if (sent) {
                linked.firstOrNull().orEmpty()
            } else linked.firstOrNull().orEmpty()
            val read = sent || !Regex("font-weight\\s*:\\s*bold", RegexOption.IGNORE_CASE).containsMatchIn(row)
            result += LibrusMessageSummary(
                id = "$folder-$id",
                sender = htmlToText(sender).ifBlank { if (sent) "Одержувач" else "Школа" },
                subject = htmlToText(subject).ifBlank { "(без теми)" },
                preview = "",
                sentAt = date,
                readAt = if (read) date.ifBlank { "read" } else null,
                hasAttachments = Regex("za[lł]acznik|filetype|paperclip", RegexOption.IGNORE_CASE).containsMatchIn(row)
            )
        }
        return result.distinctBy { it.id }
    }

    private fun htmlToText(value: String): String = value
        .replace(Regex("(?is)<script\\b[^>]*>[\\s\\S]*?</script>"), " ")
        .replace(Regex("(?is)<style\\b[^>]*>[\\s\\S]*?</style>"), " ")
        .replace(Regex("(?i)<br\\s*/?>"), "\\n")
        .replace(Regex("(?i)</(?:p|div|li|tr|h[1-6])\\s*>"), "\\n")
        .replace(Regex("<[^>]*>"), " ")
        .replace("&nbsp;", " ").replace("&#160;", " ")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'")
        .replace(Regex("[\\t ]+"), " ")
        .replace(Regex(" *\\n *"), "\\n")
        .trim()

    private fun isLoginOrDeniedHtml(value: String): Boolean {
        val loginForm = Regex("""name=["']pass["']""", RegexOption.IGNORE_CASE).containsMatchIn(value) &&
            Regex("""name=["']login["']""", RegexOption.IGNORE_CASE).containsMatchIn(value)
        val denied = Regex(
            """bootstrap_access_denied|access denied|brak dostępu|nie masz uprawnie|brak uprawnie|zaloguj się|logowanie|<title[^>]*>[^<]*(?:login|logowanie)""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(value)
        return loginForm || denied
    }

    private fun withSentDiagnostic(diagnostic: String): LibrusMessagesResult =
        runCatching { cache.readSent() }.getOrNull()?.let {
            LibrusMessagesResult.Success(it, null, true, diagnostic)
        } ?: LibrusMessagesResult.Failure(diagnostic)

    /** Fetching incoming details intentionally uses Librus' read endpoint and marks the message read. */
    fun openMessage(id: String): LibrusMessageDetailResult =
        openMessageFromFolder(id, MESSAGE_DETAIL_ENDPOINT_ID, sent = false)

    /** Sent messages use their own detail route and must not mutate inbox read state. */
    fun openSentMessage(id: String): LibrusMessageDetailResult =
        openMessageFromFolder(id, SENT_DETAIL_ENDPOINT_ID, sent = true)

    fun openMessagePrimary(id: String, sent: Boolean): LibrusMessageDetailResult {
        if (!id.matches(Regex("[A-Za-z0-9_-]{1,96}"))) return LibrusMessageDetailResult.Unknown
        val cacheId = if (sent) "sent_$id" else id
        val cached = cachedMessage(cacheId)
        if (cached is LibrusMessageDetailResult.Success && cached.message.body.isNotBlank()) return cached
        // WolnaSzkola prefixes SPA message IDs with "w-" to distinguish them from
        // Synergia folder IDs. The prefix is local-only and must never reach Librus.
        if (Regex("""\d{1,12}-\d{1,12}""").matches(id)) return LibrusMessageDetailResult.Unavailable
        val apiMessageId = id.removePrefix("w-")
        if (!apiMessageId.matches(Regex("""[A-Za-z0-9_-]{1,96}"""))) return LibrusMessageDetailResult.Unavailable
        val endpointId = if (sent) SENT_DETAIL_ENDPOINT_ID else MESSAGE_DETAIL_ENDPOINT_ID
        val request = runCatching {
            withMessagesHeaders(requestFactory.create(endpointId, pathParameters = mapOf("id" to apiMessageId)))
        }.getOrNull() ?: return LibrusMessageDetailResult.Unavailable
        val response = runCatching { executor.execute(request) }.getOrNull()
            ?: return LibrusMessageDetailResult.Unavailable
        if (response.statusCode == 401 || response.statusCode == 403 ||
            (response.statusCode in 200..299 && isHtmlResponse(response.contentType, response.body))
        ) return LibrusMessageDetailResult.Unauthorized
        if (response.statusCode !in 200..299) return LibrusMessageDetailResult.Unavailable
        val root = runCatching { json.parseToJsonElement(response.body.orEmpty()) as? JsonObject }.getOrNull()
            ?: return LibrusMessageDetailResult.Unavailable
        val payload = root["data"] as? JsonObject ?: root["Message"] as? JsonObject ?: root
        val parsed = parseDetail(payload, sent) ?: return LibrusMessageDetailResult.Unavailable
        if (parsed.body.isBlank() && (parsed.subject.isBlank() || parsed.subject == "(bez tematu)")) {
            return LibrusMessageDetailResult.Unavailable
        }
        val normalized = parsed.copy(id = id)
        cacheMessage(normalized, cacheId, sent, id)
        return LibrusMessageDetailResult.Success(normalized)
    }

    fun openMessageFallback(id: String, sent: Boolean): LibrusMessageDetailResult {
        if (!id.matches(Regex("[A-Za-z0-9_-]{1,96}"))) return LibrusMessageDetailResult.Unknown
        val cacheId = if (sent) "sent_$id" else id
        val numeric = id.substringAfterLast('-').removePrefix("w-")
        var legacyHtmlUnauthorized = false
        var synergiaApiUnauthorized = false
        if (numeric.matches(Regex("\\d{1,12}"))) {
            val folder = if (sent) "6" else "5"
            val html = executeSynergiaGet("/wiadomosci/1/$folder/$numeric")
            if (html != null && html.statusCode in 200..299 && !isLoginOrDeniedHtml(html.body.orEmpty())) {
                val parsed = parseMessageDetailHtml(html.body.orEmpty(), "$folder-$numeric", sent)
                if (parsed.body.isNotBlank() || parsed.subject.isNotBlank() && parsed.subject != "(bez tematu)") {
                    val normalized = parsed.copy(id = id)
                    cacheMessage(normalized, cacheId, sent, id)
                    return LibrusMessageDetailResult.Success(normalized)
                }
            } else if (html != null && (html.statusCode == 401 || html.statusCode == 403 ||
                    isLoginOrDeniedHtml(html.body.orEmpty()))) {
                legacyHtmlUnauthorized = true
            }

            val synergiaRequest = runCatching {
                requestFactory.create(synergiaMessageDetailEndpointId(), pathParameters = mapOf("id" to numeric))
                    .newBuilder().header("Accept", "application/json").build()
            }.getOrNull()
            val synergiaResponse = synergiaRequest?.let { runCatching { executor.execute(it) }.getOrNull() }
            if (synergiaResponse != null && synergiaResponse.statusCode in 200..299 &&
                !isHtmlResponse(synergiaResponse.contentType, synergiaResponse.body)) {
                val root = runCatching { json.parseToJsonElement(synergiaResponse.body.orEmpty()) as? JsonObject }.getOrNull()
                val payload = root?.get("data") as? JsonObject ?: root?.get("Message") as? JsonObject ?: root
                val parsed = payload?.let { parseDetail(it, sent) }
                if (parsed != null) {
                    val normalized = parsed.copy(id = id)
                    cacheMessage(normalized, cacheId, sent, id)
                    return LibrusMessageDetailResult.Success(normalized)
                }
            } else if (synergiaResponse != null &&
                (synergiaResponse.statusCode == 401 || synergiaResponse.statusCode == 403)
            ) {
                synergiaApiUnauthorized = true
            }
        }
        val cached = cachedMessage(cacheId)
        if (cached is LibrusMessageDetailResult.Success) return cached
        return if (legacyHtmlUnauthorized || synergiaApiUnauthorized) LibrusMessageDetailResult.Unauthorized
        else LibrusMessageDetailResult.Unavailable
    }

    private fun openMessageFromFolder(id: String, endpointId: String, sent: Boolean): LibrusMessageDetailResult {
        val primary = openMessagePrimary(id, sent)
        if (primary is LibrusMessageDetailResult.Success || primary == LibrusMessageDetailResult.Unknown) return primary
        val fallback = openMessageFallback(id, sent)
        if (fallback is LibrusMessageDetailResult.Success || fallback == LibrusMessageDetailResult.Unknown) return fallback
        if (primary == LibrusMessageDetailResult.Unauthorized && fallback == LibrusMessageDetailResult.Unauthorized) {
            return LibrusMessageDetailResult.Unauthorized
        }
        return fallback
    }

    private fun cacheMessage(message: LibrusMessageDetail, cacheId: String, sent: Boolean, id: String) {
        runCatching { cache.writeMessage(message.copy(id = cacheId)) }
        if (!sent) runCatching {
            val current = cache.readInbox().orEmpty()
            cache.writeInbox(current.map { item ->
                if (item.id == id || item.id == "5-$id") item.copy(readAt = message.readAt ?: item.readAt ?: "read") else item
            })
        }
    }

    private fun parseMessageDetailHtml(html: String, id: String, sent: Boolean): LibrusMessageDetail {
        fun labeled(label: String): String {
            val match = Regex("(?is)(?:$label)[\\s\\S]{0,300}?<t[dh][^>]*>([\\s\\S]*?)</t[dh]>")
                .find(html)
            return match?.groupValues?.getOrNull(1)?.let(::htmlToText).orEmpty()
        }
        val sender = (if (sent) labeled("Adresat|Odbiorca|Do") else labeled("Nadawca|Adresat"))
            .ifBlank { if (sent) "Odbiorca" else "Szkoła" }
        val subject = labeled("Temat").ifBlank { "(bez tematu)" }
        val date = labeled("Data(?:\\s+wysłania)?|Wysłano")
        val bodyHtml = Regex("(?is)container-message-content[^>]*>([\\s\\S]*?)</div>")
            .find(html)?.groupValues?.getOrNull(1)
            ?: Regex("(?is)Treść[\\s\\S]{0,100}?<td[^>]*>([\\s\\S]*?)</td>")
                .find(html)?.groupValues?.getOrNull(1).orEmpty()
        val recipientId = Regex("(?is)name=[\"']idOdpowiadajacego[\"'][^>]*value=[\"'](\\d+)[\"']")
            .find(html)?.groupValues?.getOrNull(1)
            ?: Regex("(?is)value=[\"'](\\d+)[\"'][^>]*name=[\"']idOdpowiadajacego[\"']")
                .find(html)?.groupValues?.getOrNull(1)
        return LibrusMessageDetail(
            id = id, sender = sender, subject = subject, body = htmlToText(bodyHtml),
            sentAt = date, readAt = date.takeIf { it.isNotBlank() }, hasAttachments =
                Regex("za[lł]acznik|pobierz_zalacznik", RegexOption.IGNORE_CASE).containsMatchIn(html),
            replyRecipientId = recipientId
        )
    }

    /** Discovers actual recipients through the same Synergia form endpoint used by WolnaSzkola. */
    fun loadRecipients(): List<LibrusMessageRecipient> = loadRecipients(recovered = false)

    private fun loadRecipients(recovered: Boolean): List<LibrusMessageRecipient> {
        var composePath = "/wiadomosci/2/5"
        var composeHtml: String? = null
        for (path in listOf("/wiadomosci/2/5", "/wiadomosci/2/6")) {
            val response = executeSynergiaGet(path) ?: continue
            val html = response.body.orEmpty()
            if (response.statusCode in 200..299 && !isLoginOrDeniedHtml(html) &&
                Regex("""selectRecipients\s*\(|typAdresata|recipiantTypeRadio""", RegexOption.IGNORE_CASE).containsMatchIn(html)
            ) {
                composePath = path
                composeHtml = html
                break
            }
        }
        val html = composeHtml ?: return emptyList()
        val csrf = extractCsrf(html)
        val discoveredTypes = mutableListOf<String>()
        Regex("""selectRecipients\s*\(\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .findAll(html).forEach { discoveredTypes += it.groupValues[1] }
        Regex("""<input\b[^>]*(?:typAdresata|recipiantTypeRadio|adresat)[^>]*value=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .findAll(html).forEach { discoveredTypes += it.groupValues[1] }
        val types = (discoveredTypes + DEFAULT_RECIPIENT_TYPES).map(::canonicalRecipientType)
            .filter(String::isNotBlank).distinct()
        val classIds = linkedSetOf<String>()
        Regex("""selectRecipients\s*\(\s*["'][^"']+["']\s*,\s*(?:true|false)\s*,\s*\d+\s*,\s*(\d+)""", RegexOption.IGNORE_CASE)
            .findAll(html).forEach { it.groupValues[1].takeIf { id -> id != "0" }?.let(classIds::add) }
        Regex("""name=["']klasa_[^"']+["'][^>]*value=["'](\d+)["']""", RegexOption.IGNORE_CASE)
            .findAll(html).forEach { it.groupValues[1].takeIf { id -> id != "0" }?.let(classIds::add) }
        if (classIds.isEmpty()) classIds.addAll(loadClassIds())
        val recipients = linkedMapOf<String, LibrusMessageRecipient>()
        for (type in types) {
            val needsClass = type in setOf("rodzic", "opiekun", "rada")
            val classes = if (needsClass) classIds.take(2) else listOf("") + classIds.take(1)
            if (classes.isEmpty()) continue
            for (alias in recipientAliases(type)) {
                var foundForType = false
                for (classId in classes) {
                    val form = FormBody.Builder()
                        .add("poprzednia", "5")
                        .add("tabZaznaczonych", "")
                        .add("czyWirtualneKlasy", "false")
                        .add("idGrupy", "0")
                        .add("typAdresata", alias)
                    if (classId.isNotBlank() && needsClass) {
                        form.add("klasa_rodzice", classId)
                            .add("klasa_opiekunowie", classId)
                            .add("klasa_rada_rodzicow", classId)
                            .add("klasa", classId)
                    }
                    if (classId.isNotBlank() && type == "nauczyciel") form.add("nauczyciele", classId)
                    if (!csrf.isNullOrBlank()) form.add("requestkey", csrf)
                    val requestBuilder = Request.Builder()
                        .url("https://synergia.librus.pl/getRecipients".toHttpUrl())
                        .header("Accept", "text/html,application/xhtml+xml,application/json")
                        .header("Referer", "https://synergia.librus.pl$composePath")
                        .header("X-Requested-With", "XMLHttpRequest")
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .post(form.build())
                    csrf?.let { requestBuilder.header("requestkey", it) }
                    val response = runCatching { executor.execute(requestBuilder.build()) }.getOrNull() ?: continue
                    if (response.statusCode == 401 || response.statusCode == 403 ||
                        isLoginOrDeniedHtml(response.body.orEmpty())
                    ) {
                        if (!recovered && recoverSynergiaAccess()) return loadRecipients(recovered = true)
                        continue
                    }
                    if (response.statusCode !in 200..299) continue
                    val payload = response.body.orEmpty()
                    val parsedJson = runCatching { json.parseToJsonElement(payload) }.getOrNull()
                    val htmlFragment = (parsedJson as? JsonObject)?.firstString("html", "data")
                        ?.takeIf(String::isNotBlank) ?: payload
                    val parsedHtml = parseRecipientsHtml(htmlFragment, type, classId)
                    val parsed = if (parsedHtml.isNotEmpty()) parsedHtml
                        else parsedJson?.let { parseRecipientsJson(it, type, classId) }.orEmpty()
                    parsed.forEach { recipient -> recipients.putIfAbsent(recipient.id, recipient) }
                    if (parsed.isNotEmpty()) {
                        foundForType = true
                        break
                    }
                }
                if (foundForType) break
            }
        }
        return recipients.values.sortedBy { it.name.lowercase() }
    }

    /** Sends a new message through the observed Synergia HTML compose form. */
    fun sendNewMessage(recipient: LibrusMessageRecipient, subject: String, body: String): Boolean =
        sendNewMessage(recipient, subject, body, recovered = false)

    private fun sendNewMessage(
        recipient: LibrusMessageRecipient,
        subject: String,
        body: String,
        recovered: Boolean
    ): Boolean {
        val topic = subject.trim()
        val content = body.trim()
        if (!recipient.id.matches(Regex("""\d{3,12}""")) || topic.isBlank() || content.isBlank() ||
            topic.length > 300 || content.length > 50_000
        ) return false
        val composePath = "/wiadomosci/2/5"
        val compose = executeSynergiaGet(composePath) ?: return false
        val html = compose.body.orEmpty()
        if (compose.statusCode !in 200..299 || isLoginOrDeniedHtml(html)) return false
        val hidden = linkedMapOf<String, String>()
        Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(html).forEach { match ->
            val tag = match.value
            if (!Regex("""type=["']hidden["']""", RegexOption.IGNORE_CASE).containsMatchIn(tag)) return@forEach
            val name = Regex("""name=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1) ?: return@forEach
            if (name == "wyslij" || name.startsWith("DoKogo")) return@forEach
            hidden[name] = Regex("""value=["']([^"']*)["']""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1).orEmpty()
        }
        val csrf = extractCsrf(html)
        val form = FormBody.Builder()
        hidden.filterKeys { it !in setOf("filtrUzytkownikow", "idPojemnika", "Rodzaj", "poprzednia", "fileStorageIdentifier", "typAdresata", "temat", "tresc", "wyslij", "requestkey") }
            .forEach { (name, value) -> form.add(name, value) }
        form.add("filtrUzytkownikow", hidden["filtrUzytkownikow"] ?: "0")
            .add("idPojemnika", hidden["idPojemnika"] ?: "")
            .add("Rodzaj", hidden["Rodzaj"] ?: "0")
            .add("poprzednia", hidden["poprzednia"] ?: "5")
            .add("fileStorageIdentifier", hidden["fileStorageIdentifier"] ?: "")
            .add("typAdresata", recipient.typeId)
            .add("temat", topic)
            .add("tresc", content)
            .add("wyslij", "Wyślij")
            .add("DoKogo[]", recipient.id)
        if (!recipient.classId.isNullOrBlank() && recipient.typeId in setOf("rodzic", "opiekun", "rada")) {
            form.add("klasa_rodzice", recipient.classId)
                .add("klasa_opiekunowie", recipient.classId)
                .add("klasa_rada_rodzicow", recipient.classId)
                .add("klasa", recipient.classId)
        }
        csrf?.let { form.add("requestkey", it) }
        val requestBuilder = Request.Builder()
            .url("https://synergia.librus.pl/wiadomosci/5".toHttpUrl())
            .header("Accept", "text/html,application/xhtml+xml")
            .header("Referer", "https://synergia.librus.pl$composePath")
            .header("Content-Type", "application/x-www-form-urlencoded")
        csrf?.let { requestBuilder.header("requestkey", it) }
        val firstForm = form.build()
        val response = runCatching { executor.execute(requestBuilder.post(firstForm).build()) }.getOrNull() ?: return false
        val responseHtml = response.body.orEmpty()
        val denied = response.statusCode == 401 || response.statusCode == 403 ||
            isLoginOrDeniedHtml(responseHtml)
        if (denied && !recovered && recoverSynergiaAccess()) {
            return sendNewMessage(recipient, topic, content, recovered = true)
        }
        val confirmed = response.statusCode in 200..299 && !denied &&
            Regex("""została wysłana|zostala wyslana|wysłano wiadomość""", RegexOption.IGNORE_CASE)
                .containsMatchIn(htmlToText(responseHtml))
        if (confirmed) return true
        // WolnaSzkola retries an otherwise ambiguous 2xx with the legacy
        // scalar DoKogo field after first trying DoKogo[].
        if (response.statusCode !in 200..299 || denied) return false
        val alternate = alternateRecipientForm(firstForm, recipient.id)
        val alternateResponse = runCatching {
            executor.execute(requestBuilder.post(alternate).build())
        }.getOrNull() ?: return false
        val alternateHtml = alternateResponse.body.orEmpty()
        val alternateDenied = alternateResponse.statusCode == 401 || alternateResponse.statusCode == 403 ||
            isLoginOrDeniedHtml(alternateHtml)
        if (alternateDenied && !recovered && recoverSynergiaAccess()) {
            return sendNewMessage(recipient, topic, content, recovered = true)
        }
        return alternateResponse.statusCode in 200..299 && !alternateDenied &&
            Regex("""została wysłana|zostala wyslana|wysłano wiadomość""", RegexOption.IGNORE_CASE)
                .containsMatchIn(htmlToText(alternateHtml))
    }

    private fun alternateRecipientForm(form: FormBody, recipientId: String): FormBody {
        val alternate = FormBody.Builder()
        for (index in 0 until form.size) {
            val name = form.name(index)
            if (name == "DoKogo[]" || name == "DoKogo") continue
            alternate.add(name, form.value(index))
        }
        alternate.add("DoKogo", recipientId)
        return alternate.build()
    }

    private fun loadClassIds(): List<String> {
        val request = runCatching { requestFactory.create(classEndpointId()) }.getOrNull() ?: return emptyList()
        val response = runCatching { executor.execute(request) }.getOrNull() ?: return emptyList()
        if (response.statusCode !in 200..299 || isHtmlResponse(response.contentType, response.body) || response.body.isNullOrBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(response.body!!) }.getOrNull() ?: return emptyList()
        val candidates = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["Classes"] as? JsonArray)
                ?: (root["classes"] as? JsonArray)
                ?: (root["data"] as? JsonArray)
                ?: ((root["data"] as? JsonObject)?.get("Classes") as? JsonArray)
            else -> null
        } ?: return emptyList()
        return candidates.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            obj.firstString("Id", "id", "ClassId", "classId").takeIf { it.matches(Regex("""[1-9]\d{0,7}""")) }
        }.distinct()
    }

    private fun extractCsrf(html: String): String? =
        Regex("""csrfTokenValue\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
            ?: Regex("""name=["']requestkey["'][^>]*value=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
            ?: Regex("""value=["']([^"']+)["'][^>]*name=["']requestkey["']""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)

    private fun namesMatch(left: String, right: String): Boolean {
        fun normalized(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(Regex("""\p{Mn}+"""), "")
            .lowercase()
            .replace(Regex("""[^a-z0-9]"""), "")
        val a = normalized(left)
        val b = normalized(right)
        return a.isNotBlank() && b.isNotBlank() && (a == b || a.contains(b) || b.contains(a))
    }

    private fun canonicalRecipientType(value: String): String {
        val id = value.trim().lowercase()
        return when (id) {
            "wychowawcy" -> "wychowawca"
            "nauczyciele" -> "nauczyciel"
            "rodzice" -> "rodzic"
            "opiekunowie" -> "opiekun"
            "rada_klasowa", "rada_rodzicow" -> "rada"
            "szkolnarada" -> "szkolna_rada"
            "biblioteka" -> "bibliotekarz"
            "administrator", "administracja" -> "admin"
            else -> id
        }
    }

    private fun recipientAliases(type: String): List<String> = when (type) {
        "wychowawca" -> listOf("wychowawca", "wychowawcy")
        "nauczyciel" -> listOf("nauczyciel", "nauczyciele")
        "rodzic" -> listOf("rodzic", "rodzice")
        "opiekun" -> listOf("opiekun", "opiekunowie")
        "rada" -> listOf("rada", "rada_klasowa", "rada_rodzicow")
        "szkolna_rada" -> listOf("szkolna_rada", "szkolnaRada")
        "bibliotekarz" -> listOf("bibliotekarz", "biblioteka")
        "admin" -> listOf("admin", "administrator")
        else -> listOf(type)
    }

    private fun parseRecipientsJson(payload: JsonElement, type: String, classId: String): List<LibrusMessageRecipient> {
        val result = linkedMapOf<String, LibrusMessageRecipient>()
        fun walk(node: JsonElement, group: String, depth: Int) {
            if (depth > 8) return
            when (node) {
                is JsonArray -> node.forEach { walk(it, group, depth + 1) }
                is JsonObject -> {
                    val id = node.firstString("Id", "id", "accountId", "accountID", "userId", "UserId", "receiverId")
                    val name = node.firstString("Name", "name", "FullName", "fullName", "DisplayName", "displayName")
                        .ifBlank {
                            listOf(node.firstString("FirstName", "firstName"), node.firstString("LastName", "lastName"))
                                .filter(String::isNotBlank).joinToString(" ")
                        }
                    if (id.matches(Regex("""[1-9]\d{2,11}""")) && name.isNotBlank() && name.length <= 90) {
                        result.putIfAbsent(id, LibrusMessageRecipient(id, name, type, group.ifBlank { type }, classId.takeIf(String::isNotBlank)))
                    }
                    val nestedGroup = node.firstString("GroupName", "groupName", "TypeName", "typeName").ifBlank { group }
                    node.values.forEach { child ->
                        if (child is JsonArray || child is JsonObject) walk(child, nestedGroup, depth + 1)
                    }
                }
                else -> Unit
            }
        }
        walk(payload, type, 0)
        return result.values.toList()
    }

    private fun parseRecipientsHtml(html: String, type: String, classId: String): List<LibrusMessageRecipient> {
        val result = linkedMapOf<String, LibrusMessageRecipient>()
        fun add(idValue: String?, nameValue: String?) {
            val id = idValue?.trim().orEmpty()
            val name = nameValue?.replace(Regex("""\s+"""), " ")?.trim().orEmpty()
            if (!id.matches(Regex("""[1-9]\d{2,11}""")) || name.isBlank() || name.length > 90) return
            if (name.matches(Regex("""\d{1,2}[a-z]?""", RegexOption.IGNORE_CASE)) ||
                name.startsWith("wybierz", true) || name.startsWith("zaznacz", true) ||
                name.startsWith("klasa", true)
            ) return
            result.putIfAbsent(id, LibrusMessageRecipient(id, name, type, type, classId.takeIf(String::isNotBlank)))
        }
        fun receiverId(chunk: String): String? =
            Regex("""name=["']DoKogo(?:\[\])?["'][^>]*value=["']?(\d{3,12})""", RegexOption.IGNORE_CASE)
                .find(chunk)?.groupValues?.get(1)
                ?: Regex("""value=["']?(\d{3,12})["']?[^>]*name=["']DoKogo(?:\[\])?["']""", RegexOption.IGNORE_CASE)
                    .find(chunk)?.groupValues?.get(1)
                ?: Regex("""name=["'](?:adresat|receiverId)(?:\[\])?["'][^>]*value=["']?(\d{3,12})""", RegexOption.IGNORE_CASE)
                    .find(chunk)?.groupValues?.get(1)
                ?: Regex("""<label[^>]*for=["'][^"']*?(\d{3,12})["']""", RegexOption.IGNORE_CASE)
                    .find(chunk)?.groupValues?.get(1)
        fun receiverName(chunk: String): String =
            Regex("""<label[^>]*>([\s\S]*?)</label>""", RegexOption.IGNORE_CASE).find(chunk)?.groupValues?.get(1)?.let(::htmlToText)
                ?.takeIf(String::isNotBlank)
                ?: Regex("""<span[^>]*>([\s\S]*?)</span>""", RegexOption.IGNORE_CASE).find(chunk)?.groupValues?.get(1)?.let(::htmlToText)
                    ?.takeIf(String::isNotBlank)
                ?: htmlToText(Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE).replace(chunk, ""))

        Regex("""<tr[^>]*>([\s\S]*?)</tr>""", RegexOption.IGNORE_CASE).findAll(html).forEach { match ->
            add(receiverId(match.groupValues[1]), receiverName(match.groupValues[1]))
        }
        if (result.isEmpty()) {
            Regex("""<(?:div|li)[^>]*class=["'][^"']*\bline[01]\b[^"']*["'][^>]*>([\s\S]*?)</(?:div|li)>""", RegexOption.IGNORE_CASE)
                .findAll(html).forEach { match -> add(receiverId(match.groupValues[1]), receiverName(match.groupValues[1])) }
        }
        if (result.isEmpty()) {
            Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(html).forEach { match ->
                val tag = match.value
                if (!Regex("""DoKogo|adresat|receiverId""", RegexOption.IGNORE_CASE).containsMatchIn(tag)) return@forEach
                val around = html.substring((match.range.first - 120).coerceAtLeast(0), (match.range.last + 400).coerceAtMost(html.length))
                add(receiverId(tag), receiverName(around))
            }
        }
        if (result.isEmpty()) {
            Regex("""<label\b([^>]*)>([\s\S]*?)</label>""", RegexOption.IGNORE_CASE).findAll(html).forEach { match ->
                val forId = Regex("""\bfor=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(match.groupValues[1])?.groupValues?.get(1).orEmpty()
                if (forId.contains("klasa", true)) return@forEach
                val id = Regex("""(\d{3,12})(?:\D*$)""").find(forId)?.groupValues?.get(1)
                    ?: forId.split(Regex("""[_-]""")).lastOrNull()
                add(id, htmlToText(match.groupValues[2]))
            }
        }
        if (result.isEmpty()) {
            Regex("""<select[^>]*(?:name|id)=["'][^"']*DoKogo[^"']*["'][^>]*>([\s\S]*?)</select>""", RegexOption.IGNORE_CASE)
                .findAll(html).forEach { select ->
                    Regex("""<option[^>]*value=["'](\d{3,12})["'][^>]*>([\s\S]*?)</option>""", RegexOption.IGNORE_CASE)
                        .findAll(select.groupValues[1]).forEach { option ->
                            add(option.groupValues[1], htmlToText(option.groupValues[2]))
                        }
                }
        }
        return result.values.toList()
    }


    private val DEFAULT_RECIPIENT_TYPES = listOf(
        "wychowawca", "rodzic", "opiekun", "rada", "szkolna_rada",
        "nauczyciel", "bibliotekarz", "admin", "sekretariat"
    )

    /**
     * Sends a reply through the legacy Synergia compose form, as WolnaSzkola does.
     * A 2xx response alone is not treated as success: the returned page must
     * contain Librus' positive send confirmation.
     */
    fun replyToMessage(messageId: String, body: String): Boolean =
        replyToMessage(messageId, body, recovered = false)

    private fun replyToMessage(messageId: String, body: String, recovered: Boolean): Boolean {
        val text = body.trim()
        if (text.isBlank() || text.length > 50_000) return false
        val numericId = messageId.substringAfterLast('-').removePrefix("w-")
        if (!numericId.matches(Regex("""\d{1,12}"""))) return false
        val detail = (openMessage(messageId) as? LibrusMessageDetailResult.Success)?.message
            ?: runCatching { cache.readMessage(messageId) }.getOrNull()
            ?: return false

        val composePaths = listOf("/wiadomosci/3/5/$numericId", "/wiadomosci/2/5/$numericId", "/wiadomosci/2/5")
        for (composePath in composePaths) {
            val compose = executeSynergiaGet(composePath) ?: continue
            val html = compose.body.orEmpty()
            if (compose.statusCode !in 200..299 || isLoginOrDeniedHtml(html)) continue
            if (!Regex("""name=["'](?:DoKogo|temat|tresc)|requestkey|csrfTokenValue""", RegexOption.IGNORE_CASE).containsMatchIn(html)) continue

            val hidden = linkedMapOf<String, String>()
            Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(html).forEach { match ->
                val tag = match.value
                if (!Regex("""type=["']hidden["']""", RegexOption.IGNORE_CASE).containsMatchIn(tag)) return@forEach
                val name = Regex("""name=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1) ?: return@forEach
                if (name == "wyslij") return@forEach
                val value = Regex("""value=["']([^"']*)["']""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1).orEmpty()
                hidden[name] = value
            }
            val selectedOptionId = Regex("""<option[^>]*value=["'](\d{3,12})["'][^>]*selected""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.get(1)
            val candidateRecipient = sequenceOf(
                detail.replyRecipientId.orEmpty(),
                hidden["idOdpowiadajacego"].orEmpty(),
                hidden["idNadawcy"].orEmpty(),
                hidden["DoKogo"].orEmpty(),
                hidden["DoKogo[]"].orEmpty(),
                selectedOptionId.orEmpty()
            ).firstOrNull { it.matches(Regex("""\d{3,12}""")) }
            val matchedRecipient = if (candidateRecipient.isNullOrBlank()) {
                runCatching { loadRecipients().firstOrNull { namesMatch(it.name, detail.sender) } }.getOrNull()
            } else null
            val recipient = candidateRecipient ?: matchedRecipient?.id.orEmpty()
            if (recipient.isBlank()) continue

            // Match WolnaSzkola's applyRecipientClassFields(): recipient type and class
            // context are part of the Synergia POST contract.
            val recipientType = canonicalRecipientType(
                hidden["typAdresata"].orEmpty().ifBlank {
                    Regex("""selectRecipients\s*\(\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                        .find(html)?.groupValues?.get(1).orEmpty()
                }.ifBlank { matchedRecipient?.typeId.orEmpty() }.ifBlank { "nauczyciel" }
            )
            val classId = matchedRecipient?.classId?.takeIf(String::isNotBlank)
                ?: Regex("""selectRecipients\s*\(\s*["'][^"']+["']\s*,\s*(?:true|false)\s*,\s*\d+\s*,\s*(\d+)""", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.get(1)?.takeIf { it != "0" }
                ?: Regex("""name=["']klasa_[^"']+["'][^>]*value=["'](\d+)["']""", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.get(1)?.takeIf { it != "0" }
            val csrf = Regex("""csrfTokenValue\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.get(1)
                ?: Regex("""name=["']requestkey["'][^>]*value=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.get(1)
                ?: Regex("""value=["']([^"']+)["'][^>]*name=["']requestkey["']""", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.get(1)

            val form = FormBody.Builder()
            hidden.filterKeys {
                it !in setOf("DoKogo", "DoKogo[]", "idOdpowiadajacego", "idNadawcy", "wyslij",
                    "filtrUzytkownikow", "idPojemnika", "Rodzaj", "poprzednia", "fileStorageIdentifier",
                    "typAdresata", "temat", "tresc", "requestkey")
            }.forEach { (name, value) -> form.add(name, value) }
            val subject = detail.subject.trim().let { if (it.startsWith("Re:", true)) it else "Re: $it" }
            form.add("filtrUzytkownikow", hidden["filtrUzytkownikow"] ?: "0")
                .add("idPojemnika", hidden["idPojemnika"] ?: "")
                .add("Rodzaj", hidden["Rodzaj"] ?: "0")
                .add("poprzednia", hidden["poprzednia"] ?: "5")
                .add("fileStorageIdentifier", hidden["fileStorageIdentifier"] ?: "")
                .add("typAdresata", recipientType)
                .add("temat", subject)
                .add("tresc", text)
                .add("wyslij", "Wyślij")
                .add("DoKogo[]", recipient)
            val originalMessageId = sequenceOf(
                hidden["idWiadomosciOrg"].orEmpty(), hidden["Wid"].orEmpty(), numericId
            ).firstOrNull { it.matches(Regex("""\d{1,12}""")) }.orEmpty()
            if (originalMessageId.isNotBlank()) {
                if (hidden["Wid"].isNullOrBlank()) form.add("Wid", originalMessageId)
                if (hidden["idWiadomosciOrg"].isNullOrBlank()) form.add("idWiadomosciOrg", originalMessageId)
            }
            if (classId != null && recipientType in setOf("rodzic", "opiekun", "rada")) {
                form.add("klasa_rodzice", classId)
                    .add("klasa_opiekunowie", classId)
                    .add("klasa_rada_rodzicow", classId)
                    .add("klasa", classId)
            }
            csrf?.let { form.add("requestkey", it) }

            val requestBuilder = Request.Builder()
                .url("https://synergia.librus.pl/wiadomosci/5".toHttpUrl())
                .header("Accept", "text/html,application/xhtml+xml")
                .header("Referer", "https://synergia.librus.pl$composePath")
                .header("Content-Type", "application/x-www-form-urlencoded")
            csrf?.let { requestBuilder.header("requestkey", it) }
            val firstForm = form.build()
            val posted = runCatching { executor.execute(requestBuilder.post(firstForm).build()) }.getOrNull() ?: continue
            val responseHtml = posted.body.orEmpty()
            val confirmed = posted.statusCode in 200..299 && !isLoginOrDeniedHtml(responseHtml) &&
                Regex("""została wysłana|zostala wyslana|wysłano wiadomość""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(htmlToText(responseHtml))
            if (confirmed) return true
            val denied = posted.statusCode == 401 || posted.statusCode == 403 ||
                isLoginOrDeniedHtml(responseHtml)
            if (denied) {
                if (!recovered && recoverSynergiaAccess()) return replyToMessage(messageId, text, recovered = true)
                return false
            }
            if (posted.statusCode in 200..299) {
                val alternate = alternateRecipientForm(firstForm, recipient)
                val alternatePosted = runCatching {
                    executor.execute(requestBuilder.post(alternate).build())
                }.getOrNull() ?: continue
                val alternateHtml = alternatePosted.body.orEmpty()
                if (alternatePosted.statusCode in 200..299 && !isLoginOrDeniedHtml(alternateHtml) &&
                    Regex("""została wysłana|zostala wyslana|wysłano wiadomość""", RegexOption.IGNORE_CASE)
                        .containsMatchIn(htmlToText(alternateHtml))
                ) return true
                val alternateDenied = alternatePosted.statusCode == 401 || alternatePosted.statusCode == 403 ||
                    isLoginOrDeniedHtml(alternateHtml)
                if (alternateDenied) {
                    if (!recovered && recoverSynergiaAccess()) return replyToMessage(messageId, text, recovered = true)
                    return false
                }
            }
        }
        return false
    }

    private fun loadUnreadCount(): Int? {
        val request = runCatching { withMessagesHeaders(requestFactory.create(UNREAD_COUNT_ENDPOINT_ID)) }.getOrNull() ?: return null
        val response = runCatching { executor.execute(request) }.getOrNull() ?: return null
        if (response.statusCode !in 200..299 || isHtmlResponse(response.contentType, response.body) || response.body.isNullOrBlank()) return null
        val root = runCatching { json.parseToJsonElement(response.body!!) as? JsonObject }.getOrNull() ?: return null
        val data = root["data"] as? JsonObject ?: return null
        return data.int("inbox")
    }

    private fun withMessagesHeaders(request: Request): Request =
        request.newBuilder()
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", MESSAGES_INBOX_REFERER)
            .build()

    private fun withInboxDiagnostic(diagnostic: String): LibrusMessagesResult =
        runCatching { cache.readInbox() }.getOrNull()?.let {
            LibrusMessagesResult.Success(it, null, true, diagnostic)
        } ?: LibrusMessagesResult.Failure(diagnostic)

    private fun cachedMessage(id: String): LibrusMessageDetailResult =
        runCatching { cache.readMessage(id) }.getOrNull()?.let { LibrusMessageDetailResult.Success(it, true) }
            ?: LibrusMessageDetailResult.Unavailable

    private fun parseSummary(element: JsonElement, sent: Boolean = false): LibrusMessageSummary? {
        val item = element as? JsonObject ?: return null
        val id = item.firstString("messageId", "message_id", "Id", "id")
        if (id.isBlank()) return null
        val sender = if (sent) {
            item.firstString("recipientName", "receiverName", "toName", "RecipientName", "ReceiverName")
                .ifBlank { item.personName("Recipient", "recipient", "Receiver", "receiver", "To", "to") }
                .ifBlank { listOf(item.firstString("recipientFirstName", "RecipientFirstName"), item.firstString("recipientLastName", "RecipientLastName")).filter(String::isNotBlank).joinToString(" ") }
        } else {
            item.firstString("senderName", "SenderName", "sender", "Sender")
                .ifBlank { item.personName("Sender", "sender", "From", "from") }
                .ifBlank { listOf(item.firstString("senderFirstName", "SenderFirstName"), item.firstString("senderLastName", "SenderLastName")).filter(String::isNotBlank).joinToString(" ") }
        }
        val readAt = item.firstString("readDate", "ReadDate").takeIf(String::isNotBlank)
            ?: "read".takeIf { item.boolean("IsRead") || item.boolean("read") }
        return LibrusMessageSummary(
            id = id,
            sender = sender,
            subject = item.firstString("topic", "Topic", "Subject", "title"),
            preview = decodeContent(item.firstString("content", "Content", "Body", "body")),
            sentAt = item.firstString("sendDate", "SendDate", "Date", "sentAt"),
            readAt = readAt,
            hasAttachments = item.boolean("isAnyFileAttached") || item.boolean("HasAttachments") ||
                (item["Attachments"] as? JsonArray)?.isNotEmpty() == true || (item["files"] as? JsonArray)?.isNotEmpty() == true
        )
    }

    private fun parseDetail(item: JsonObject, sent: Boolean = false): LibrusMessageDetail? {
        val id = item.firstString("messageId", "message_id", "Id", "id")
        if (id.isBlank()) return null
        val sender = if (sent) {
            item.firstString("recipientName", "receiverName", "toName", "RecipientName", "ReceiverName")
                .ifBlank { item.personName("Recipient", "recipient", "Receiver", "receiver", "To", "to") }
                .ifBlank { listOf(item.firstString("recipientFirstName", "RecipientFirstName"), item.firstString("recipientLastName", "RecipientLastName")).filter(String::isNotBlank).joinToString(" ") }
        } else {
            item.firstString("senderName", "SenderName", "sender", "Sender")
                .ifBlank { item.personName("Sender", "sender", "From", "from") }
                .ifBlank { listOf(item.firstString("senderFirstName", "SenderFirstName"), item.firstString("senderLastName", "SenderLastName")).filter(String::isNotBlank).joinToString(" ") }
        }
        val senderObject = sequenceOf("Sender", "sender", "From", "from").mapNotNull { item[it] as? JsonObject }.firstOrNull()
        val replyId = item.firstString("senderId", "SenderId", "UserId", "userId")
            .ifBlank { senderObject?.firstString("Id", "id", "UserId", "userId").orEmpty() }
            .takeIf { it.matches(Regex("""\d{3,12}""")) }
        return LibrusMessageDetail(
            id = id,
            sender = sender,
            subject = item.firstString("topic", "Topic", "Subject", "title"),
            body = decodeContent(item.firstString("Message", "Body", "body", "content", "Content")),
            sentAt = item.firstString("sendDate", "SendDate", "Date", "sentAt"),
            readAt = item.firstString("readDate", "ReadDate").takeIf(String::isNotBlank),
            hasAttachments = (item["attachments"] as? JsonArray)?.isNotEmpty() == true ||
                (item["Attachments"] as? JsonArray)?.isNotEmpty() == true || item.boolean("HasAttachments"),
            replyRecipientId = replyId
        )
    }

    private fun JsonObject.personName(vararg keys: String): String {
        for (key in keys) {
            val person = this[key] as? JsonObject ?: continue
            val direct = person.firstString("Name", "name", "FullName", "fullName", "DisplayName", "displayName")
            if (direct.isNotBlank()) return direct
            val first = person.firstString("FirstName", "firstName", "GivenName")
            val last = person.firstString("LastName", "lastName", "Surname")
            val combined = listOf(first, last).filter(String::isNotBlank).joinToString(" ")
            if (combined.isNotBlank()) return combined
        }
        return ""
    }

    private fun decodeContent(value: String): String {
        if (value.isBlank()) return ""
        val decoded = runCatching { Base64.getMimeDecoder().decode(value).toString(Charsets.UTF_8) }
            .getOrElse { value }
        return decoded
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</(p|div|li|tr|h[1-6])\\s*>"), "\n")
            .replace(Regex("<[^>]*>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(Regex("[\\t ]+"), " ")
            .replace(Regex(" *\\n *"), "\n")
            .trim()
    }

    private fun isHtmlResponse(contentType: String?, body: String?): Boolean {
        val type = contentType.orEmpty()
        val text = body.orEmpty().trimStart()
        return type.contains("text/html", ignoreCase = true) ||
            type.contains("application/xhtml+xml", ignoreCase = true) ||
            text.startsWith("<")
    }

    private fun isJson(value: String?): Boolean =
        value?.substringBefore(';')?.trim()?.equals("application/json", ignoreCase = true) == true

    private fun JsonObject.firstString(vararg keys: String): String = keys.asSequence().map { key -> string(key) }.firstOrNull(String::isNotBlank).orEmpty()

    private fun JsonObject.string(key: String): String {
        val value = this[key] as? JsonPrimitive ?: return ""
        if (value == JsonNull) return ""
        return value.content.trim()
    }

    private fun JsonObject.boolean(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.content?.lowercase() in setOf("true", "1", "yes")

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

    companion object {
        const val INBOX_ENDPOINT_ID = "messages-inbox"
        const val UNREAD_COUNT_ENDPOINT_ID = "messages-unread-count"
        const val MESSAGE_DETAIL_ENDPOINT_ID = "messages-detail"
        const val SENT_ENDPOINT_ID = "messages-outbox"
        const val SENT_ALTERNATE_ENDPOINT_ID = "messages-sent-alternate"
        const val SYNERGIA_INBOX_ENDPOINT_ID = "messages-synergia-inbox"
        const val SYNERGIA_MESSAGE_DETAIL_ENDPOINT_ID = "messages-synergia-detail"
        const val SYNERGIA_INBOX_API_V2_ENDPOINT_ID = "messages-synergia-inbox-api-v2"
        const val SYNERGIA_INBOX_API_V3_ENDPOINT_ID = "messages-synergia-inbox-api-v3"
        const val SYNERGIA_MESSAGE_DETAIL_API_V2_ENDPOINT_ID = "messages-synergia-detail-api-v2"
        const val SYNERGIA_MESSAGE_DETAIL_API_V3_ENDPOINT_ID = "messages-synergia-detail-api-v3"
        const val CLASS_API_V2_ENDPOINT_ID = "class-api-v2"
        const val CLASS_API_V3_ENDPOINT_ID = "class-api-v3"
        const val SENT_DETAIL_ENDPOINT_ID = "messages-outbox-detail"
        private const val MESSAGES_INBOX_REFERER = "https://wiadomosci.librus.pl/nowy/inbox"
    }
}
