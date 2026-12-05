package pl.mojaszkola.app.protocol

import java.util.Base64
import okhttp3.Request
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
    val hasAttachments: Boolean = false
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
    fun loadInbox(page: Int = 1, limit: Int = 20): LibrusMessagesResult {
        require(page >= 1 && limit in 1..50)
        val request = runCatching {
            withMessagesHeaders(requestFactory.create(INBOX_ENDPOINT_ID, queryParameters = mapOf("page" to page.toString(), "limit" to limit.toString(), "sort" to "date:DESC")))
        }.getOrElse { return withInboxDiagnostic("inbox_request_build=${it::class.simpleName}") }
        val response = runCatching { executor.execute(request) }
            .getOrElse { return withInboxDiagnostic("inbox_transport_exception=${it::class.simpleName}") }
        val endpoint = "${response.finalUrl.host}${response.finalUrl.encodedPath}"
        val contentType = response.contentType?.substringBefore(';')?.take(80) ?: "missing"
        if (response.statusCode == 401 || response.statusCode == 403) return LibrusMessagesResult.Unauthorized
        if (response.statusCode !in 200..299) {
            return withInboxDiagnostic("inbox_http_status=${response.statusCode}; content_type=$contentType; endpoint=$endpoint")
        }
        if (!isJson(response.contentType)) return LibrusMessagesResult.Unauthorized
        if (response.body.isNullOrBlank()) {
            return withInboxDiagnostic("inbox_body=empty; http_status=${response.statusCode}; endpoint=$endpoint")
        }
        val root = runCatching { json.parseToJsonElement(response.body!!) as? JsonObject }.getOrNull()
            ?: return withInboxDiagnostic("inbox_json=invalid_object; http_status=${response.statusCode}; endpoint=$endpoint")
        val collection = root["data"] as? JsonArray
            ?: return withInboxDiagnostic("inbox_json=data_array_missing; http_status=${response.statusCode}; endpoint=$endpoint")
        val parsed = collection.mapNotNull(::parseSummary)
        if (collection.isNotEmpty() && parsed.isEmpty()) {
            return withInboxDiagnostic("inbox_json=unrecognized_message_fields; item_count=${collection.size}; endpoint=$endpoint")
        }
        runCatching { cache.writeInbox(parsed) }
        val unreadCount = loadUnreadCount()
        return LibrusMessagesResult.Success(parsed, unreadCount)
    }

    /** Loads the independently paginated sent folder from the observed messages SPA API. */
    fun loadSent(page: Int = 1, limit: Int = 80): LibrusMessagesResult {
        require(page >= 1 && limit in 1..100)
        val request = runCatching {
            requestFactory.create(
                SENT_ENDPOINT_ID,
                queryParameters = mapOf("page" to page.toString(), "limit" to limit.toString(), "sort" to "date:DESC")
            ).newBuilder()
                .header("Accept", "application/json, text/plain, */*")
                .header("Referer", MESSAGES_INBOX_REFERER)
                .build()
        }.getOrElse { return withSentDiagnostic("sent_request_build=${it::class.simpleName}") }
        val response = runCatching { executor.execute(request) }
            .getOrElse { return withSentDiagnostic("sent_transport_exception=${it::class.simpleName}") }
        val endpoint = "${response.finalUrl.host}${response.finalUrl.encodedPath}"
        val contentType = response.contentType?.substringBefore(';')?.take(80) ?: "missing"
        if (response.statusCode == 401 || response.statusCode == 403) return LibrusMessagesResult.Unauthorized
        if (response.statusCode !in 200..299) {
            return withSentDiagnostic("sent_http_status=${response.statusCode}; content_type=$contentType; endpoint=$endpoint")
        }
        if (!isJson(response.contentType)) return LibrusMessagesResult.Unauthorized
        if (response.body.isNullOrBlank()) {
            return withSentDiagnostic("sent_content_type=$contentType; endpoint=$endpoint")
        }
        val root = runCatching { json.parseToJsonElement(response.body!!) as? JsonObject }.getOrNull()
            ?: return withSentDiagnostic("sent_json=invalid_object; endpoint=$endpoint")
        val collection = root["data"] as? JsonArray
            ?: return withSentDiagnostic("sent_json=data_array_missing; endpoint=$endpoint")
        val parsed = collection.mapNotNull { parseSummary(it, sent = true) }
        if (collection.isNotEmpty() && parsed.isEmpty()) {
            return withSentDiagnostic("sent_json=unrecognized_message_fields; item_count=${collection.size}; endpoint=$endpoint")
        }
        runCatching { cache.writeSent(parsed) }
        return LibrusMessagesResult.Success(parsed, null)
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

    private fun openMessageFromFolder(id: String, endpointId: String, sent: Boolean): LibrusMessageDetailResult {
        if (!id.matches(Regex("[A-Za-z0-9_-]{1,96}"))) return LibrusMessageDetailResult.Unknown
        val cacheId = if (sent) "sent_$id" else id
        val request = runCatching {
            withMessagesHeaders(requestFactory.create(endpointId, pathParameters = mapOf("id" to id)))
        }.getOrNull() ?: return LibrusMessageDetailResult.Unknown
        val response = runCatching { executor.execute(request) }.getOrNull()
            ?: return cachedMessage(cacheId)
        if (response.statusCode == 401 || response.statusCode == 403) return LibrusMessageDetailResult.Unauthorized
        if (response.statusCode !in 200..299 || !isJson(response.contentType) || response.body.isNullOrBlank()) {
            return cachedMessage(cacheId)
        }
        val root = runCatching { json.parseToJsonElement(response.body!!) as? JsonObject }.getOrNull()
            ?: return LibrusMessageDetailResult.Unknown
        val data = root["data"] as? JsonObject ?: return LibrusMessageDetailResult.Unknown
        val message = parseDetail(data, sent) ?: return LibrusMessageDetailResult.Unknown
        runCatching { cache.writeMessage(message.copy(id = cacheId)) }
        if (!sent) {
            runCatching {
                val current = cache.readInbox().orEmpty()
                cache.writeInbox(current.map { item ->
                    if (item.id == id) item.copy(readAt = message.readAt ?: item.readAt ?: "read") else item
                })
            }
        }
        return LibrusMessageDetailResult.Success(message)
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
        val id = item.string("messageId")
        if (id.isBlank()) return null
        val sender = if (sent) {
            sequenceOf("recipientName", "receiverName", "toName").map { item.string(it) }.firstOrNull(String::isNotBlank)
                ?: listOf(item.string("recipientFirstName"), item.string("recipientLastName")).filter(String::isNotBlank).joinToString(" ")
        } else item.string("senderName").ifBlank {
            listOf(item.string("senderFirstName"), item.string("senderLastName")).filter(String::isNotBlank).joinToString(" ")
        }
        return LibrusMessageSummary(
            id = id,
            sender = sender,
            subject = item.string("topic"),
            preview = decodeContent(item.string("content")),
            sentAt = item.string("sendDate"),
            readAt = item.string("readDate").takeIf(String::isNotBlank),
            hasAttachments = item.boolean("isAnyFileAttached")
        )
    }

    private fun parseDetail(item: JsonObject, sent: Boolean = false): LibrusMessageDetail? {
        val id = item.string("messageId")
        if (id.isBlank()) return null
        val sender = if (sent) {
            sequenceOf("recipientName", "receiverName", "toName").map { item.string(it) }.firstOrNull(String::isNotBlank)
                ?: listOf(item.string("recipientFirstName"), item.string("recipientLastName")).filter(String::isNotBlank).joinToString(" ")
        } else item.string("senderName").ifBlank {
            listOf(item.string("senderFirstName"), item.string("senderLastName")).filter(String::isNotBlank).joinToString(" ")
        }
        return LibrusMessageDetail(
            id = id,
            sender = sender,
            subject = item.string("topic"),
            body = decodeContent(item.string("Message")),
            sentAt = item.string("sendDate"),
            readAt = item.string("readDate").takeIf(String::isNotBlank),
            hasAttachments = (item["attachments"] as? JsonArray)?.isNotEmpty() == true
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
        const val SENT_DETAIL_ENDPOINT_ID = "messages-outbox-detail"
        private const val MESSAGES_INBOX_REFERER = "https://wiadomosci.librus.pl/nowy/inbox"
    }
}
