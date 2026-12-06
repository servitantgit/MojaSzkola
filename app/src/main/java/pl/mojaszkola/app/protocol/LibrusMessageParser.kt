package pl.mojaszkola.app.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

enum class LibrusMessageFolder { INBOX, SENT, ANNOUNCEMENT }

data class LibrusMessageSummary(
    val id: String,
    val subject: String,
    val sender: String,
    val senderId: String?,
    val sentAt: String,
    val isRead: Boolean,
    val hasAttachments: Boolean,
    val folder: LibrusMessageFolder
)

/** Defensive normalizer for the observed Wiadomości JSON response shapes. */
object LibrusMessageParser {
    fun parse(payload: JsonElement, folder: LibrusMessageFolder): List<LibrusMessageSummary> =
        messageItems(payload).mapNotNull { item -> parseOne(item, folder) }

    private fun messageItems(payload: JsonElement): List<JsonElement> {
        if (payload is JsonArray) return payload.toList()
        val root = payload as? JsonObject ?: return emptyList()
        val directKeys = listOf("Messages", "messages", "data", "Items", "items")
        directKeys.forEach { key ->
            val value = root[key] ?: return@forEach
            if (value is JsonArray) return value.toList()
            val nested = value as? JsonObject ?: return@forEach
            directKeys.forEach { nestedKey ->
                val nestedValue = nested[nestedKey]
                if (nestedValue is JsonArray) return nestedValue.toList()
                if (nestedValue is JsonObject) {
                    val deeper = directKeys.firstNotNullOfOrNull { nestedValue[it] as? JsonArray }
                    if (deeper != null) return deeper.toList()
                }
            }
        }
        return emptyList()
    }

    private fun parseOne(value: JsonElement, folder: LibrusMessageFolder): LibrusMessageSummary? {
        val raw = unwrap(value) as? JsonObject ?: return null
        val id = firstString(raw, "messageId", "message_id", "Id", "id")
        if (id.isBlank() || id == "0") return null

        val senderValue = raw["Sender"] ?: raw["sender"] ?: raw["from"]
        val senderObject = senderValue as? JsonObject
        val sender = when {
            senderObject != null -> firstString(senderObject, "Name", "name", "Short", "short")
                .ifBlank {
                    listOf(firstString(senderObject, "FirstName", "firstName"), firstString(senderObject, "LastName", "lastName"))
                        .filter(String::isNotBlank).joinToString(" ")
                }
            senderValue is JsonPrimitive -> senderValue.contentOrNull.orEmpty()
            else -> ""
        }.ifBlank { firstString(raw, "senderName", "SenderName") }.ifBlank { "Szkoła" }

        val senderId = if (senderObject != null) {
            firstString(senderObject, "Id", "id", "UserId", "userId")
        } else {
            firstString(raw, "senderId", "SenderId", "userId", "UserId", "accountId", "AccountId")
        }.takeIf(String::isNotBlank)

        val readDate = raw["ReadDate"] ?: raw["readDate"]
        val isRead = hasValue(readDate) || booleanValue(raw["IsRead"]) || booleanValue(raw["read"])
        val hasAttachments = booleanValue(raw["HasAttachments"]) ||
            booleanValue(raw["isAnyFileAttached"]) ||
            hasItems(raw["files"]) || hasItems(raw["Attachments"])

        return LibrusMessageSummary(
            id = id,
            subject = firstString(raw, "Subject", "subject", "topic", "Topic", "title").ifBlank { "(bez tematu)" },
            sender = sender,
            senderId = senderId,
            sentAt = firstString(raw, "SendDate", "sendDate", "Date", "sentAt"),
            isRead = isRead,
            hasAttachments = hasAttachments,
            folder = folder
        )
    }

    private fun unwrap(value: JsonElement): JsonElement {
        var current = value
        repeat(4) {
            val objectValue = current as? JsonObject ?: return current
            val message = objectValue["Message"]
            if (message is JsonObject) return message
            val data = objectValue["data"]
            if (data is JsonObject) {
                val keys = setOf("messageId", "Message", "content", "topic", "Body")
                if (data.keys.any { it in keys }) return data
                current = data
            } else {
                return current
            }
        }
        return current
    }

    private fun firstString(value: JsonObject, vararg keys: String): String {
        keys.forEach { key ->
            val item = value[key] ?: return@forEach
            val primitive = item as? JsonPrimitive ?: return@forEach
            val text = primitive.contentOrNull ?: return@forEach
            if (text.isNotBlank()) return text.take(MAX_FIELD_LENGTH)
        }
        return ""
    }

    private fun booleanValue(value: JsonElement?): Boolean {
        val primitive = value as? JsonPrimitive ?: return false
        if (primitive.booleanOrNull == true) return true
        return primitive.contentOrNull in setOf("1", "true", "TRUE")
    }

    private fun hasValue(value: JsonElement?): Boolean {
        if (value == null || value === JsonNull) return false
        val primitive = value as? JsonPrimitive ?: return true
        return !primitive.contentOrNull.isNullOrBlank()
    }

    private fun hasItems(value: JsonElement?): Boolean =
        when (value) {
            is JsonArray -> value.isNotEmpty()
            is JsonObject -> value.isNotEmpty()
            else -> false
        }

    private const val MAX_FIELD_LENGTH = 2_000
}
