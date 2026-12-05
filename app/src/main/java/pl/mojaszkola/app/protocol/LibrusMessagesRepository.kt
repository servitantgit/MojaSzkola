package pl.mojaszkola.app.protocol

import java.util.Base64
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
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    fun loadInbox(page: Int = 1, limit: Int = 80): LibrusMessagesResult {
        require(page >= 1 && limit in 1..100)
        var apiUnauthorized = false
        var lastDiagnostic = "inbox_sources=empty"

        val request = runCatching {
            withMessagesHeaders(requestFactory.create(INBOX_ENDPOINT_ID, queryParameters = mapOf(
                "page" to page.toString(), "limit" to limit.toString(), "sort" to "date:DESC"
            )))
        }.getOrNull()
        if (request != null) {
            val response = runCatching { executor.execute(request) }.getOrNull()
            if (response != null) {
                val endpoint = "${response.finalUrl.host}${response.finalUrl.encodedPath}"
                if (response.statusCode == 401 || response.statusCode == 403) {
                    apiUnauthorized = true
                    lastDiagnostic = "inbox_api=unauthorized"
                } else if (response.statusCode in 200..299 && isJson(response.contentType)) {
                    val parsed = parseJsonMessages(response.body, sent = false)
                    if (parsed != null && parsed.isNotEmpty()) {
                        cacheInbox(parsed)
                        return LibrusMessagesResult.Success(parsed, loadUnreadCount())
                    }
                    lastDiagnostic = "inbox_api=empty_or_unrecognized; endpoint=$endpoint"
                } else {
                    lastDiagnostic = "inbox_api=status_${response.statusCode}; content_type=${response.contentType ?: "missing"}; endpoint=$endpoint"
                }
            } else lastDiagnostic = "inbox_api=transport_error"
        }

        // WolnaSzkola fallback 1: the Synergia /Messages collection. It is
        // independent from the messages SPA session and can work when /api is denied.
        val synergia = runCatching {
            requestFactory.create(SYNERGIA_INBOX_ENDPOINT_ID, queryParameters = mapOf(
                "alternativeBody" to "true", "changeNewLine" to "1", "getAllTypes" to "1",
                "page" to page.toString(), "limit" to limit.toString()
            )).newBuilder().header("Accept", "application/json").build()
        }.getOrNull()
        if (synergia != null) {
            val response = runCatching { executor.execute(synergia) }.getOrNull()
            if (response != null && response.statusCode in 200..299 && isJson(response.contentType)) {
                val parsed = parseJsonMessages(response.body, sent = false)
                if (parsed != null && parsed.isNotEmpty()) {
                    cacheInbox(parsed)
                    return LibrusMessagesResult.Success(parsed, null, diagnostic = "inbox_source=synergia_messages")
                }
                lastDiagnostic = "inbox_synergia=empty_or_unrecognized"
            } else if (response != null) {
                if (response.statusCode == 401 || response.statusCode == 403) apiUnauthorized = true
                lastDiagnostic = "inbox_synergia=status_${response.statusCode}"
            }
        }

        // WolnaSzkola fallback 2: legacy Synergia HTML inbox, including the
        // alternate unfiltered page. Do not treat a 200 login/denial page as data.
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
            if (response.statusCode !in 200..299) continue
            htmlMessages += parseInboxHtml(response.body.orEmpty(), sent = false)
        }
        val uniqueHtml = htmlMessages.distinctBy { it.id }
        if (uniqueHtml.isNotEmpty()) {
            cacheInbox(uniqueHtml)
            return LibrusMessagesResult.Success(uniqueHtml, null, diagnostic = "inbox_source=synergia_html")
        }
        if (apiUnauthorized && htmlUnauthorized) return LibrusMessagesResult.Unauthorized
        return withInboxDiagnostic("$lastDiagnostic; inbox_html=empty")
    }

    /** Mirrors WolnaSzkola: try both observed outbox APIs, then the legacy sent HTML folder. */
    fun loadSent(page: Int = 1, limit: Int = 80): LibrusMessagesResult {
        require(page >= 1 && limit in 1..100)
        var apiUnauthorized = false
        var lastDiagnostic = "sent_sources=empty"
        for (pathId in listOf(SENT_ENDPOINT_ID, SENT_ALTERNATE_ENDPOINT_ID)) {
            val request = runCatching {
                requestFactory.create(pathId, queryParameters = mapOf(
                    "page" to page.toString(), "limit" to limit.toString(), "sort" to "date:DESC"
                )).newBuilder()
                    .header("Accept", "application/json, text/plain, */*")
                    .header("Referer", MESSAGES_INBOX_REFERER)
                    .build()
            }.getOrNull() ?: continue
            val response = runCatching { executor.execute(request) }.getOrNull()
            if (response == null) {
                lastDiagnostic = "sent_api=transport_error"
                continue
            }
            if (response.statusCode == 401 || response.statusCode == 403) {
                apiUnauthorized = true
                lastDiagnostic = "sent_api=unauthorized"
                continue
            }
            if (response.statusCode in 200..299 && isJson(response.contentType)) {
                val parsed = parseJsonMessages(response.body, sent = true)
                if (parsed != null && parsed.isNotEmpty()) {
                    cacheSent(parsed)
                    return LibrusMessagesResult.Success(parsed, null)
                }
                lastDiagnostic = "sent_api=empty_or_unrecognized"
            } else lastDiagnostic = "sent_api=status_${response.statusCode}"
        }

        val html = executeSynergiaGet("/wiadomosci/6")
        if (html != null && html.statusCode in 200..299 &&
            !isLoginOrDeniedHtml(html.body.orEmpty())
        ) {
            val parsed = parseInboxHtml(html.body.orEmpty(), sent = true)
            if (parsed.isNotEmpty()) {
                cacheSent(parsed)
                return LibrusMessagesResult.Success(parsed, null, diagnostic = "sent_source=synergia_html")
            }
        } else if (html != null && (html.statusCode == 401 || html.statusCode == 403 ||
                isLoginOrDeniedHtml(html.body.orEmpty()))) apiUnauthorized = true

        if (apiUnauthorized && (html?.statusCode == 401 || html?.statusCode == 403)) return LibrusMessagesResult.Unauthorized
        return withSentDiagnostic("$lastDiagnostic; sent_html=empty")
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
        return runCatching { executor.execute(request) }.getOrNull()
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

    private fun isLoginOrDeniedHtml(value: String): Boolean =
        Regex("(?is)<form[^>]+(?:login|password)|bootstrap_access_denied|access denied|zaloguj się|logowanie|<html[^>]*>\\s*login").containsMatchIn(value)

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

    private fun openMessageFromFolder(id: String, endpointId: String, sent: Boolean): LibrusMessageDetailResult {
        if (!id.matches(Regex("[A-Za-z0-9_-]{1,96}"))) return LibrusMessageDetailResult.Unknown
        val cacheId = if (sent) "sent_$id" else id
        val numeric = id.substringAfterLast('-').removePrefix("w-")
        val request = runCatching {
            withMessagesHeaders(requestFactory.create(endpointId, pathParameters = mapOf("id" to id)))
        }.getOrNull()
        val response = request?.let { runCatching { executor.execute(it) }.getOrNull() }
        if (response?.statusCode == 401 || response?.statusCode == 403) {
            // The SPA can reject a message while the Synergia cookie session is
            // still valid. Match WolnaSzkola and try the legacy HTML detail first.
        } else if (response != null && response.statusCode in 200..299 && isJson(response.contentType)) {
            val root = runCatching { json.parseToJsonElement(response.body.orEmpty()) as? JsonObject }.getOrNull()
            val data = root?.get("data") as? JsonObject
            val message = data?.let { parseDetail(it, sent) }
            if (message != null) {
                cacheMessage(message, cacheId, sent, id)
                return LibrusMessageDetailResult.Success(message)
            }
        }

        if (numeric.matches(Regex("\\d{1,12}"))) {
            val folder = if (sent) "6" else "5"
            val html = executeSynergiaGet("/wiadomosci/1/$folder/$numeric")
            if (html != null && html.statusCode in 200..299 && !isLoginOrDeniedHtml(html.body.orEmpty())) {
                val parsed = parseMessageDetailHtml(html.body.orEmpty(), "$folder-$numeric", sent)
                if (parsed.body.isNotBlank() || parsed.subject.isNotBlank()) {
                    cacheMessage(parsed.copy(id = id), cacheId, sent, id)
                    return LibrusMessageDetailResult.Success(parsed.copy(id = id))
                }
            } else if (html != null && (html.statusCode == 401 || html.statusCode == 403 ||
                    isLoginOrDeniedHtml(html.body.orEmpty()))) {
                return cachedMessage(cacheId).takeIf { it is LibrusMessageDetailResult.Success }
                    ?: LibrusMessageDetailResult.Unauthorized
            }
        }
        return cachedMessage(cacheId)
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
            val match = Regex("(?is)$label[\\s\\S]{0,300}?<t[dh][^>]*>([\\s\\S]*?)</t[dh]>")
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

    /**
     * Sends a reply through the legacy Synergia compose form, as WolnaSzkola does.
     * A 2xx response alone is not treated as success: the returned page must
     * contain Librus' positive send confirmation.
     */
    fun replyToMessage(messageId: String, body: String): Boolean {
        val text = body.trim()
        if (text.isBlank() || text.length > 50_000) return false
        val numericId = messageId.substringAfterLast('-').removePrefix("w-")
        if (!numericId.matches(Regex("\\d{1,12}"))) return false
        val detail = (openMessage(messageId) as? LibrusMessageDetailResult.Success)?.message
            ?: runCatching { cache.readMessage(messageId) }.getOrNull()
            ?: return false

        val composePaths = listOf("/wiadomosci/3/5/$numericId", "/wiadomosci/2/5")
        for (composePath in composePaths) {
            val compose = executeSynergiaGet(composePath) ?: continue
            val html = compose.body.orEmpty()
            if (compose.statusCode !in 200..299 || isLoginOrDeniedHtml(html)) continue
            if (!Regex("name=[\\"'](?:DoKogo|temat|tresc)|requestkey|csrfTokenValue", RegexOption.IGNORE_CASE).containsMatchIn(html)) continue

            val hidden = linkedMapOf<String, String>()
            Regex("<input\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(html).forEach { match ->
                val tag = match.value
                if (!Regex("type=[\\"']hidden[\\"']", RegexOption.IGNORE_CASE).containsMatchIn(tag)) return@forEach
                val name = Regex("name=[\\"']([^\\"']+)[\\"']", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1) ?: return@forEach
                if (name == "wyslij") return@forEach
                val value = Regex("value=[\\"']([^\\"']*)[\\"']", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1).orEmpty()
                hidden[name] = value
            }
            val recipient = sequenceOf(
                detail.replyRecipientId.orEmpty(),
                hidden["idOdpowiadajacego"].orEmpty(),
                hidden["DoKogo"].orEmpty(),
                hidden["DoKogo[]"].orEmpty()
            ).firstOrNull { it.matches(Regex("\\d{3,12}")) }.orEmpty()
            if (recipient.isBlank()) continue

            val csrf = Regex("csrfTokenValue\\s*=\\s*[\\"']([^\\"']+)[\\"']", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.get(1)
                ?: Regex("name=[\\"']requestkey[\\"'][^>]*value=[\\"']([^\\"']+)[\\"']", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.get(1)
                ?: Regex("value=[\\"']([^\\"']+)[\\"'][^>]*name=[\\"']requestkey[\\"']", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.get(1)

            val form = FormBody.Builder()
            hidden.filterKeys { it !in setOf("DoKogo", "DoKogo[]", "idOdpowiadajacego", "wyslij") }
                .forEach { (name, value) -> form.add(name, value) }
            val subject = detail.subject.trim().let { if (it.startsWith("Re:", true)) it else "Re: $it" }
            form.add("poprzednia", hidden["poprzednia"] ?: "5")
                .add("temat", subject)
                .add("tresc", text)
                .add("wyslij", "Wyślij")
                .add("DoKogo[]", recipient)
            hidden["Wid"]?.takeIf(String::isNotBlank)?.let { form.add("Wid", it) }
            hidden["idWiadomosciOrg"]?.takeIf(String::isNotBlank)?.let { form.add("idWiadomosciOrg", it) }
            csrf?.let { form.add("requestkey", it) }

            val requestBuilder = Request.Builder()
                .url("https://synergia.librus.pl/wiadomosci/5".toHttpUrl())
                .header("Accept", "text/html,application/xhtml+xml")
                .header("Referer", "https://synergia.librus.pl$composePath")
                .post(form.build())
            csrf?.let { requestBuilder.header("requestkey", it) }
            val posted = runCatching { executor.execute(requestBuilder.build()) }.getOrNull() ?: continue
            val responseHtml = posted.body.orEmpty()
            if (posted.statusCode in 200..299 && !isLoginOrDeniedHtml(responseHtml) &&
                Regex("została wysłana|zostala wyslana|wysłano wiadomość", RegexOption.IGNORE_CASE).containsMatchIn(htmlToText(responseHtml))
            ) return true
            if (posted.statusCode == 401 || posted.statusCode == 403 || isLoginOrDeniedHtml(responseHtml)) return false
        }
        return false
    }

    private fun loadUnreadCount(): Int? {
        val request = runCatching { withMessagesHeaders(requestFactory.create(UNREAD_COUNT_ENDPOINT_ID)) }.getOrNull() ?: return null
        val response = runCatching { executor.execute(request) }.getOrNull() ?: return null
        if (response.statusCode !in 200..299 || !isJson(response.contentType) || response.body.isNullOrBlank()) return null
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
            sequenceOf("recipientName", "receiverName", "toName", "RecipientName", "ReceiverName").map { item.string(it) }.firstOrNull(String::isNotBlank)
                ?: listOf(item.string("recipientFirstName"), item.string("recipientLastName")).filter(String::isNotBlank).joinToString(" ")
        } else item.firstString("senderName", "SenderName", "sender", "Sender").ifBlank {
            listOf(item.string("senderFirstName"), item.string("senderLastName")).filter(String::isNotBlank).joinToString(" ")
        }
        return LibrusMessageSummary(
            id = id,
            sender = sender,
            subject = item.firstString("topic", "Topic", "Subject", "title"),
            preview = decodeContent(item.firstString("content", "Content", "Body", "body")),
            sentAt = item.firstString("sendDate", "SendDate", "Date", "sentAt"),
            readAt = item.firstString("readDate", "ReadDate").takeIf(String::isNotBlank),
            hasAttachments = item.boolean("isAnyFileAttached") || item.boolean("HasAttachments") || (item["Attachments"] as? JsonArray)?.isNotEmpty() == true
        )
    }

    private fun parseDetail(item: JsonObject, sent: Boolean = false): LibrusMessageDetail? {
        val id = item.firstString("messageId", "message_id", "Id", "id")
        if (id.isBlank()) return null
        val sender = if (sent) {
            sequenceOf("recipientName", "receiverName", "toName").map { item.string(it) }.firstOrNull(String::isNotBlank)
                ?: listOf(item.string("recipientFirstName"), item.string("recipientLastName")).filter(String::isNotBlank).joinToString(" ")
        } else item.firstString("senderName", "SenderName", "sender", "Sender").ifBlank {
            listOf(item.string("senderFirstName"), item.string("senderLastName")).filter(String::isNotBlank).joinToString(" ")
        }
        return LibrusMessageDetail(
            id = id,
            sender = sender,
            subject = item.firstString("topic", "Topic", "Subject", "title"),
            body = decodeContent(item.firstString("Message", "Body", "body", "content", "Content")),
            sentAt = item.firstString("sendDate", "SendDate", "Date", "sentAt"),
            readAt = item.firstString("readDate", "ReadDate").takeIf(String::isNotBlank),
            hasAttachments = (item["attachments"] as? JsonArray)?.isNotEmpty() == true || (item["Attachments"] as? JsonArray)?.isNotEmpty() == true || item.boolean("HasAttachments"),
            replyRecipientId = item.firstString("senderId", "SenderId", "UserId", "userId").takeIf { it.matches(Regex("\\d{3,12}")) }
        )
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
        const val SENT_DETAIL_ENDPOINT_ID = "messages-outbox-detail"
        private const val MESSAGES_INBOX_REFERER = "https://wiadomosci.librus.pl/nowy/inbox"
    }
}
