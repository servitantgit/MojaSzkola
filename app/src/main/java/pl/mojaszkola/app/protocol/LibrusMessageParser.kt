package pl.mojaszkola.app.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.nio.charset.StandardCharsets
import java.util.Base64

enum class LibrusMessageFolder { INBOX, SENT, ANNOUNCEMENT }

data class LibrusMessageDetail(val summary: LibrusMessageSummary, val body: String)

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

    fun parseDetail(payload: JsonElement, id: String, folder: LibrusMessageFolder): LibrusMessageDetail? {
        val raw = unwrap(payload) as? JsonObject ?: return null
        val summary = parseOne(raw, folder, id) ?: return null
        val bodyValue = listOf("Body", "body", "Message", "message", "content", "originalMessage", "Content")
            .firstNotNullOfOrNull { key -> (raw[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } }
            .orEmpty()
        return LibrusMessageDetail(summary.copy(id = id), decodeBody(bodyValue))
    }

    fun parseHtmlDetail(html: String, id: String, folder: LibrusMessageFolder): LibrusMessageDetail? {
        if (html.isBlank() || html.length > MAX_HTML_CHARS) return null
        val senderLabel = if (folder == LibrusMessageFolder.SENT) {
            listOf("Adresat", "Odbiorca", "Do", "Nadawca")
        } else {
            listOf("Nadawca", "Adresat")
        }
        val sender = senderLabel.firstNotNullOfOrNull { label -> extractLabeledCell(html, label)?.let(::htmlToText) }
            ?.takeIf { it.isNotBlank() } ?: "Szkoła"
        val subject = extractLabeledCell(html, "Temat")?.let(::htmlToText).orEmpty().ifBlank { "(bez tematu)" }
        val sentAt = listOf("Data wysłania", "Wysłano", "Data")
            .firstNotNullOfOrNull { label -> extractLabeledCell(html, label)?.let(::htmlToText)?.takeIf(String::isNotBlank) }
            .orEmpty()
        val bodyHtml = Regex("""container-message-content[^>]*>([\s\S]*?)</div>""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)
            ?: Regex("""Treść[\s\S]{0,80}?<td[^>]*>([\s\S]*?)</td>""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1).orEmpty()
        val body = htmlToText(bodyHtml)
        if (body.isBlank() && subject == "(bez tematu)") return null
        val senderId = Regex("""name=["']idOdpowiadajacego["'][^>]*value=["'](\d+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)
        return LibrusMessageDetail(
            LibrusMessageSummary(
                id = id,
                subject = subject,
                sender = sender,
                senderId = senderId,
                sentAt = sentAt,
                isRead = true,
                hasAttachments = Regex("""za[lł]acznik|pobierz_zalacznik""", RegexOption.IGNORE_CASE).containsMatchIn(html),
                folder = folder
            ),
            body
        )
    }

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

    private fun parseOne(value: JsonElement, folder: LibrusMessageFolder, fallbackId: String? = null): LibrusMessageSummary? {
        val raw = unwrap(value) as? JsonObject ?: return null
        val id = firstString(raw, "messageId", "message_id", "Id", "id").ifBlank { fallbackId.orEmpty() }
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
        primitive.booleanOrNull?.let { return it }
        return !primitive.contentOrNull.isNullOrBlank()
    }

    private fun hasItems(value: JsonElement?): Boolean =
        when (value) {
            is JsonArray -> value.isNotEmpty()
            is JsonObject -> value.isNotEmpty()
            else -> false
        }


    private fun decodeBody(value: String): String {
        if (value.isBlank()) return ""
        val compact = value.filterNot(Char::isWhitespace)
        if (compact.length >= 16 && compact.matches(Regex("^[A-Za-z0-9+/]+=*$"))) {
            runCatching {
                val decoded = String(Base64.getDecoder().decode(compact), StandardCharsets.UTF_8)
                val inner = Regex("<Content>([\\s\\S]*?)</Content>", RegexOption.IGNORE_CASE)
                    .find(decoded)?.groupValues?.getOrNull(1) ?: decoded
                if (inner.contains('<') || inner.contains(' ') || POLISH_CHARACTERS.containsMatchIn(inner)) {
                    return htmlToText(inner)
                }
            }
        }
        return htmlToText(value)
    }

    private fun extractLabeledCell(html: String, label: String): String? {
        val safeLabel = Regex.escape(label)
        return Regex("$safeLabel[\\s\\S]{0,240}?<t[dh][^>]*>([\\s\\S]*?)</t[dh]>", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)
    }

    private fun htmlToText(html: String): String {
        if (html.isBlank()) return ""
        val withoutScripts = Regex("<(script|style)[^>]*>[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE)
            .replace(html, " ")
        val withBreaks = Regex("<br\\s*/?>|</(p|div|li|tr|h[1-6])>", RegexOption.IGNORE_CASE)
            .replace(withoutScripts, "\n")
        val plain = Regex("<[^>]+>").replace(withBreaks, " ")
        return decodeEntities(plain)
            .replace('\r', '\n')
            .replace(Regex("[\\t ]+"), " ")
            .replace(Regex(" *\\n *"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    private fun decodeEntities(value: String): String {
        val named = value.replace("&nbsp;", " ", ignoreCase = true)
            .replace("&amp;", "&", ignoreCase = true)
            .replace("&lt;", "<", ignoreCase = true)
            .replace("&gt;", ">", ignoreCase = true)
            .replace("&quot;", "\"", ignoreCase = true)
            .replace("&#39;", "'", ignoreCase = true)
            .replace("&apos;", "'", ignoreCase = true)
        return Regex("&#(x[0-9a-fA-F]+|[0-9]+);").replace(named) { match ->
            val token = match.groupValues[1]
            val codePoint = if (token.startsWith("x", true)) token.drop(1).toIntOrNull(16) else token.toIntOrNull()
            codePoint?.takeIf { it in 0..0x10FFFF }?.let { String(Character.toChars(it)) } ?: match.value
        }
    }

    private val POLISH_CHARACTERS = Regex("[ąćęłńóśźżÄÅÃ]", RegexOption.IGNORE_CASE)
    private const val MAX_HTML_CHARS = 2_000_000

    private const val MAX_FIELD_LENGTH = 2_000
}
