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

        val senderObjectCandidate = raw["Sender"] ?: raw["sender"] ?: raw["from"]
        val senderObject = senderObjectCandidate as? JsonObject
        val sender = when {
            folder == LibrusMessageFolder.SENT -> {
                firstString(raw, "receiverName", "ReceiverName", "recipientName", "RecipientName")
                    .ifBlank {
                        listOf(
                            firstString(raw, "receiverFirstName", "receiverFirstName"),
                            firstString(raw, "receiverLastName", "receiverLastName")
                        ).filter(String::isNotBlank).joinToString(" ")
                    }
            }
            senderObject != null -> firstString(senderObject, "Name", "name", "Short", "short")
                .ifBlank {
                    listOf(firstString(senderObject, "FirstName", "firstName"), firstString(senderObject, "LastName", "lastName"))
                        .filter(String::isNotBlank).joinToString(" ")
                }
            senderObjectCandidate is JsonPrimitive -> senderObjectCandidate.contentOrNull.orEmpty()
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

    fun parseInboxHtml(html: String, folder: LibrusMessageFolder): List<LibrusMessageSummary> {
        if (html.isBlank() || html.length > MAX_HTML_CHARS) return emptyList()
        val result = linkedMapOf<String, LibrusMessageSummary>()
        val rowMatches = Regex("""<tr[\s\S]*?</tr>""", RegexOption.IGNORE_CASE).findAll(html).toList()
        if (rowMatches.isEmpty()) {
            // Legacy markup: a <tr> row where the link is only in the subject cell
            // and the sender is in the cell before it (per WolnaSzkola scrape.ts).
            Regex("""<tr[^>]*>[\s\S]*?</tr>""", RegexOption.IGNORE_CASE).findAll(html).forEach { rowMatch ->
                val row = rowMatch.value
                val link = Regex("""wiadomosci/1/(\d+)/(\d+)""", RegexOption.IGNORE_CASE).find(row) ?: return@forEach
                val folderId = link.groupValues[1]
                if (folder == LibrusMessageFolder.SENT && folderId != "6") return@forEach
                if (folder == LibrusMessageFolder.INBOX && folderId == "6") return@forEach
                val id = "${folderId}-${link.groupValues[2]}"

                val cells = Regex("""<td[^>]*>([\s\S]*?)</td>""", RegexOption.IGNORE_CASE)
                    .findAll(row).map { it.groupValues[1] }.toList()
                val linkCellIndex = cells.indexOfFirst { Regex("""wiadomosci/1/""", RegexOption.IGNORE_CASE).containsMatchIn(it) }
                if (linkCellIndex < 0) return@forEach

                val subject = Regex("""wiadomosci/1/\d+/\d+[^>]*>([\s\S]*?)</a>""", RegexOption.IGNORE_CASE)
                    .find(cells[linkCellIndex])?.groupValues?.getOrNull(1)
                    ?.let { htmlToText(it).ifBlank { "(bez tematu)" } } ?: "(bez tematu)"
                val sender = if (linkCellIndex > 0) {
                    htmlToText(cells[linkCellIndex - 1]).takeIf { it.isNotBlank() } ?: "Школа"
                } else {
                    "Школа"
                }

                result.putIfAbsent(id, LibrusMessageSummary(
                    id, subject, sender, null, "",
                    folder == LibrusMessageFolder.SENT, false, folder
                ))
            }
            return result.values.toList()
        }
        rowMatches.forEach { match ->
            val row = match.value
            val link = Regex("""wiadomosci/1/(\d+)/(\d+)""", RegexOption.IGNORE_CASE).find(row) ?: return@forEach
            val folderId = link.groupValues[1]
            if (folder == LibrusMessageFolder.SENT && folderId != "6") return@forEach
            if (folder == LibrusMessageFolder.INBOX && folderId == "6") return@forEach
            val cells = Regex("""<td[^>]*>([\s\S]*?)</td>""", RegexOption.IGNORE_CASE).findAll(row)
                .map { it.groupValues[1] }.toList()
            val texts = cells.map(::htmlToText).filter(String::isNotBlank)
            val date = texts.firstOrNull { Regex("""\d{4}-\d{2}-\d{2}|\d{1,2}\.\d{1,2}\.\d{4}""").containsMatchIn(it) }
                ?: texts.lastOrNull().orEmpty()
            val cellMatches = Regex("""<td[^>]*>([\s\S]*?)</td>""", RegexOption.IGNORE_CASE).findAll(row).toList()
            val linked = cellMatches
                .filter { Regex("""wiadomosci/1/""", RegexOption.IGNORE_CASE).containsMatchIn(it.value) }
                .map { htmlToText(it.groupValues[1]) }
                .filter { it.isNotBlank() && it != date && !isMessageFieldLabel(it) }
            val singleLinkCellIndex = cellMatches.indexOfFirst {
                Regex("""wiadomosci/1/""", RegexOption.IGNORE_CASE).containsMatchIn(it.value)
            }
            val singleLinkSender = if (linked.size == 1 && singleLinkCellIndex > 0) {
                htmlToText(cellMatches[singleLinkCellIndex - 1].groupValues[1])
            } else ""
            val topic = linked.getOrNull(1)
                ?: linked.singleOrNull()
                ?: texts.firstOrNull { it != date && !isMessageFieldLabel(it) }.orEmpty()
            val sender = linked.firstOrNull().takeIf { linked.size >= 2 }
                ?: singleLinkSender.takeIf(String::isNotBlank)
                ?: texts.firstOrNull { it != date && it != topic && !isMessageFieldLabel(it) }.orEmpty()
            val id = "${folderId}-${link.groupValues[2]}"
            result[id] = LibrusMessageSummary(
                id, topic.ifBlank { "(bez tematu)" }, sender.ifBlank { "Szkoła" }, null, date,
                folder == LibrusMessageFolder.SENT || !Regex("""font-weight:\s*bold""", RegexOption.IGNORE_CASE).containsMatchIn(row),
                Regex("""za[lł]acznik|filetype|paperclip""", RegexOption.IGNORE_CASE).containsMatchIn(row), folder
            )
        }
        return result.values.toList()
    }

    fun parseRecipientsHtml(html: String, group: String, typeId: String): List<LibrusMessageReceiver> {
        if (html.isBlank() || html.length > MAX_HTML_CHARS) return emptyList()
        val found = linkedMapOf<String, LibrusMessageReceiver>()
        val chunks = Regex("""<tr[^>]*>([\s\S]*?)</tr>""", RegexOption.IGNORE_CASE).findAll(html)
            .map { it.groupValues[1] }.toMutableList()
        if (chunks.isEmpty()) {
            chunks += Regex("""<(?:div|li)[^>]*class=["'][^"']*\bline[01]\b[^"']*["'][^>]*>([\s\S]*?)</(?:div|li)>""", RegexOption.IGNORE_CASE)
                .findAll(html).map { it.groupValues[1] }
        }
        chunks.forEach { chunk ->
            val id = Regex("""name=["']DoKogo(?:\[\])?["'][^>]*value=["']?(\d{3,12})""", RegexOption.IGNORE_CASE).find(chunk)?.groupValues?.get(1)
                ?: Regex("""value=["']?(\d{3,12})["']?[^>]*name=["']DoKogo(?:\[\])?["']""", RegexOption.IGNORE_CASE).find(chunk)?.groupValues?.get(1)
                ?: Regex("""name=["'](?:adresat|receiverId)(?:\[\])?["'][^>]*value=["']?(\d{3,12})""", RegexOption.IGNORE_CASE).find(chunk)?.groupValues?.get(1)
            val label = Regex("""<label[^>]*>([\s\S]*?)</label>""", RegexOption.IGNORE_CASE).find(chunk)?.groupValues?.get(1)
                ?: Regex("""<span[^>]*>([\s\S]*?)</span>""", RegexOption.IGNORE_CASE).find(chunk)?.groupValues?.get(1)
            val name = htmlToText(label ?: chunk.replace(Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE), " "))
                .replace(Regex("""\s+"""), " ").trim()
            if (id != null && id.length in 3..12 && id.any { it != '0' } && name.isNotBlank() &&
                name.length <= 90 && !Regex("""^(zaznacz|wybierz|klasa)\b""", RegexOption.IGNORE_CASE).containsMatchIn(name) &&
                !Regex("""^[0-9]{1,2}[a-z]?$""", RegexOption.IGNORE_CASE).matches(name)
            ) found[id] = LibrusMessageReceiver(id, name, group, typeId)
        }
        return found.values.toList()
    }


    fun parseRecipientsPayload(payload: JsonElement, group: String, typeId: String): List<LibrusMessageReceiver> {
        val root = payload as? JsonObject
        val html = listOf("html", "Html", "data", "Data")
            .firstNotNullOfOrNull { key -> (root?.get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.contains('<') } }
        if (html != null) {
            val parsed = parseRecipientsHtml(html, group, typeId)
            if (parsed.isNotEmpty()) return parsed
        }
        val items = recipientItems(payload)
        val receivers = linkedMapOf<String, LibrusMessageReceiver>()
        items.forEach { item ->
            val raw = item as? JsonObject ?: return@forEach
            val id = firstString(raw, "Id", "id", "UserId", "userId", "ReceiverId", "receiverId", "PersonId", "personId")
            val name = firstString(raw, "Name", "name", "Short", "short", "DisplayName", "displayName")
                .ifBlank {
                    listOf(firstString(raw, "FirstName", "firstName"), firstString(raw, "LastName", "lastName"))
                        .filter(String::isNotBlank).joinToString(" ")
                }
            if (id.matches(Regex("""\d{3,12}""")) && id.any { it != '0' } &&
                name.isNotBlank() && name.length <= 90
            ) receivers[id] = LibrusMessageReceiver(id, name, group, typeId)
        }
        return receivers.values.toList()
    }

    fun parseRecipientClassIdsFromJson(payload: JsonElement): List<String> {
        val ids = linkedSetOf<String>()
        recipientItems(payload).forEach { item ->
            val raw = item as? JsonObject ?: return@forEach
            firstString(raw, "Id", "id", "ClassId", "classId", "ClassID").takeIf {
                it.matches(Regex("""\d{2,8}""")) && it != "0"
            }?.let(ids::add)
        }
        return ids.toList()
    }

    private fun recipientItems(value: JsonElement, depth: Int = 0): List<JsonElement> {
        if (depth > 5) return emptyList()
        if (value is JsonArray) return value.toList()
        val raw = value as? JsonObject ?: return emptyList()
        val keys = listOf("Receivers", "receivers", "Recipients", "recipients", "Users", "users", "Items", "items", "data", "Data", "Classes", "classes")
        keys.forEach { key ->
            val child = raw[key] ?: return@forEach
            if (child is JsonArray) return child.toList()
            if (child is JsonObject) {
                val nested = recipientItems(child, depth + 1)
                if (nested.isNotEmpty()) return nested
            }
        }
        return if (raw.keys.any { it in setOf("Id", "id", "UserId", "userId", "ClassId", "classId") }) listOf(raw) else emptyList()
    }

    fun parseRecipientTypes(html: String): List<Pair<String, String>> {
        val result = linkedMapOf<String, String>()
        Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(html).forEach { match ->
            val tag = match.value
            if (!Regex("radio", RegexOption.IGNORE_CASE).containsMatchIn(tag) ||
                !Regex("typAdresata|recipiantTypeRadio|adresat", RegexOption.IGNORE_CASE).containsMatchIn(tag)) return@forEach
            val id = Regex("""value=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1) ?: return@forEach
            val around = html.substring(match.range.first, minOf(html.length, match.range.last + 500))
            val label = Regex("""<label[^>]*>([\s\S]*?)</label>""", RegexOption.IGNORE_CASE).find(around)?.groupValues?.get(1)
            result.putIfAbsent(canonicalType(id), htmlToText(label.orEmpty()).ifBlank { id })
        }
        Regex("""selectRecipients\(\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE).findAll(html)
            .forEach { result.putIfAbsent(canonicalType(it.groupValues[1]), it.groupValues[1]) }
        if (result.isEmpty()) result.putAll(CORE_RECIPIENT_TYPES)
        CORE_RECIPIENT_TYPES.forEach { result.putIfAbsent(it.first, it.second) }
        return result.toList()
    }

    fun parseRecipientClassIds(html: String): List<String> {
        val ids = linkedSetOf<String>()
        val patterns = listOf(
            Regex("""selectRecipients\(\s*['"][^'"]+['"]\s*,\s*(?:true|false)\s*,\s*\d+\s*,\s*(\d+)""", RegexOption.IGNORE_CASE),
            Regex("""false\s*,\s*0\s*,\s*(\d+)"""),
            Regex("""klasa_(?:rodzice|opiekunowie|rada_rodzicow)["']?\s*[:=]\s*["']?(\d+)""", RegexOption.IGNORE_CASE),
            Regex("""name=["']klasa_[^"']+["'][^>]*value=["'](\d+)["']""", RegexOption.IGNORE_CASE)
        )
        patterns.forEach { regex -> regex.findAll(html).forEach { match ->
            match.groupValues[1].takeIf { it.length >= 2 && it != "0" }?.let(ids::add)
        } }
        Regex("""<select[^>]*(?:name|id)=["'][^"']*klasa[^"']*["'][^>]*>([\s\S]*?)</select>""", RegexOption.IGNORE_CASE)
            .findAll(html).forEach { select ->
                Regex("""value=["'](\d+)["']""", RegexOption.IGNORE_CASE).findAll(select.groupValues[1])
                    .forEach { it.groupValues[1].takeIf { id -> id.length >= 2 && id != "0" }?.let(ids::add) }
            }
        return ids.toList()
    }


    fun extractSelectedRecipientType(html: String): String? {
        Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(html).forEach { match ->
            val tag = match.value
            if (Regex("""type=["']radio["']""", RegexOption.IGNORE_CASE).containsMatchIn(tag) &&
                Regex("""\bchecked(?:=["'][^"']*["'])?""", RegexOption.IGNORE_CASE).containsMatchIn(tag)
            ) {
                return Regex("""\bvalue=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(tag)?.groupValues?.get(1)
            }
        }
        return null
    }

    fun extractCsrf(html: String): String? {
        val patterns = listOf(
            Regex("""csrfTokenValue\s*=\s*["']([^"']+)["']"""),
            Regex("""requestkey["']?\s*[:=]\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""name=["']requestkey["'][^>]*value=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""value=["']([^"']+)["'][^>]*name=["']requestkey["']""", RegexOption.IGNORE_CASE)
        )
        return patterns.firstNotNullOfOrNull { it.find(html)?.groupValues?.get(1) }
    }

    fun extractHiddenInputs(html: String): Map<String, String> {
        val fields = linkedMapOf<String, String>()
        Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(html).forEach { match ->
            val tag = match.value
            if (!Regex("""type=["']hidden["']""", RegexOption.IGNORE_CASE).containsMatchIn(tag)) return@forEach
            val name = Regex("""\bname=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1) ?: return@forEach
            if (name == "wyslij") return@forEach
            fields[name] = Regex("""\bvalue=["']([^"']*)["']""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1).orEmpty()
        }
        return fields
    }

    fun extractReplyAddressee(html: String): Pair<String, String> {
        val hidden = extractHiddenInputs(html)
        val sender = extractLabeledCell(html, "Nadawca")?.let(::htmlToText).orEmpty()
        val optionId = Regex("""name=["']DoKogo(?:\[\])?["'][^>]*value=["'](\d+)["'][^>]*>\s*<label[^>]*>([\s\S]*?)</label>""", RegexOption.IGNORE_CASE)
            .findAll(html).firstOrNull { htmlToText(it.groupValues[2]).equals(sender, true) }?.groupValues?.get(1).orEmpty()
        val id = listOf(hidden["idOdpowiadajacego"], hidden["idNadawcy"], optionId, hidden["DoKogo"])
            .firstNotNullOfOrNull { it?.takeIf { value -> value.matches(Regex("""\d{3,12}""")) && value.any { ch -> ch != '0' } } }.orEmpty()
        return id to sender
    }

    fun parseSendResult(html: String): Pair<Boolean, String> {
        if (isLoginHtml(html) || isAccessDeniedHtml(html)) return false to ""
        val green = Regex("""class=["'][^"']*green[^"']*container[^"']*["'][^>]*>([\s\S]*?)</(?:div|p|td)>""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
            ?: Regex("""container-background[^>]*>\s*<p[^>]*>([\s\S]*?)</p>""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1).orEmpty()
        val text = htmlToText(green).ifBlank { htmlToText(html) }
        if (Regex("została wysłana|zostala wyslana|wysłano wiadomość", RegexOption.IGNORE_CASE).containsMatchIn(text)) return true to text
        if (Regex("nie zosta[łl]a|błędneg[oa] adresat|nieprawidłow[ey] adresat|brak adresat", RegexOption.IGNORE_CASE).containsMatchIn(text)) return false to text.take(180)
        val error = Regex("""class=["'][^"']*\b(?:container-red|error-box|red container)\b[^"']*["'][^>]*>([\s\S]*?)</(?:div|p|td)>""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
        return false to htmlToText(error.orEmpty()).take(180)
    }

    fun isLoginHtml(html: String): Boolean =
        Regex("""name=["']pass["']""", RegexOption.IGNORE_CASE).containsMatchIn(html) &&
            Regex("""name=["']login["']""", RegexOption.IGNORE_CASE).containsMatchIn(html)

    fun isAccessDeniedHtml(html: String): Boolean =
        Regex("brak dostępu|nie masz uprawnie|brak uprawnie", RegexOption.IGNORE_CASE).containsMatchIn(html)

    fun isHtml(body: String, contentType: String?): Boolean {
        val ct = contentType.orEmpty()
        if (ct.contains("json", true)) return false
        val trimmed = body.trimStart().lowercase()
        return ct.contains("text/html", true) ||
            trimmed.startsWith("<!doctype html") || trimmed.startsWith("<html") ||
            trimmed.startsWith("<form") || trimmed.startsWith("<head") || trimmed.startsWith("<body")
    }

    private fun isMessageFieldLabel(value: String): Boolean =
        value.equals("Nadawca", true) || value.equals("Temat", true) || value.equals("Data", true)

    private fun canonicalType(value: String): String = when (value.trim().lowercase()) {
        "wychowawcy" -> "wychowawca"
        "nauczyciele" -> "nauczyciel"
        "rodzice" -> "rodzic"
        "opiekunowie" -> "opiekun"
        "rada_klasowa", "rada_rodzicow" -> "rada"
        "szkolnarada" -> "szkolna_rada"
        "biblioteka" -> "bibliotekarz"
        "administrator", "administracja" -> "admin"
        else -> value.trim().lowercase()
    }

    private val CORE_RECIPIENT_TYPES = listOf(
        "wychowawca" to "Wychowawcy", "rodzic" to "Rodzice", "opiekun" to "Opiekunowie",
        "rada" to "Rady klasowe rodziców", "szkolna_rada" to "Szkolna rada rodziców",
        "nauczyciel" to "Nauczyciele", "bibliotekarz" to "Pracownik biblioteki",
        "admin" to "Administrator Szkoły", "sekretariat" to "Sekretariat"
    )

}
