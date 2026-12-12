package pl.mojaszkola.app.protocol

import java.io.IOException
import kotlinx.serialization.Serializable
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import pl.mojaszkola.app.protocol.MAILBOX_DIAGNOSTICS_ENABLED

@Serializable
enum class LibrusMessageFolder { INBOX, SENT }

@Serializable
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

@Serializable
data class LibrusMessageDetail(val summary: LibrusMessageSummary, val body: String)
data class LibrusMessageReceiver(val id: String, val name: String, val group: String, val typeId: String)
data class LibrusMessageReceiverGroup(val id: String, val label: String)
data class LibrusMessageSendRequest(
    val receiverId: String,
    val receiverTypeId: String,
    val topic: String,
    val body: String,
    val replyToId: String? = null
)

sealed interface LibrusMessagesInboxResult {
    data class Success(val messages: List<LibrusMessageSummary>, val payload: kotlinx.serialization.json.JsonElement? = null) : LibrusMessagesInboxResult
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
sealed interface LibrusMessagesSendResult {
    data object Sent : LibrusMessagesSendResult
    data class Rejected(val reason: String) : LibrusMessagesSendResult
    data object Unauthorized : LibrusMessagesSendResult
    data object Unavailable : LibrusMessagesSendResult
}

internal data class LibrusInboxHtmlOverlapSummary(
    val firstCount: Int,
    val secondCount: Int,
    val overlapCount: Int,
    val uniqueCount: Int,
    val onlyFirstCount: Int,
    val onlySecondCount: Int,
    val identicalIds: Boolean
)

internal fun summarizeInboxHtmlOverlap(
    first: List<LibrusMessageSummary>,
    second: List<LibrusMessageSummary>
): LibrusInboxHtmlOverlapSummary {
    val firstIds = first.asSequence().map { it.id }.filter(String::isNotBlank).toSet()
    val secondIds = second.asSequence().map { it.id }.filter(String::isNotBlank).toSet()
    return LibrusInboxHtmlOverlapSummary(
        firstCount = firstIds.size,
        secondCount = secondIds.size,
        overlapCount = firstIds.intersect(secondIds).size,
        uniqueCount = firstIds.union(secondIds).size,
        onlyFirstCount = firstIds.subtract(secondIds).size,
        onlySecondCount = secondIds.subtract(firstIds).size,
        identicalIds = firstIds == secondIds
    )
}

class LibrusMessagesClient internal constructor(
    private val transport: LibrusAuthenticationExecutor,
    apiRoots: List<String>,
    private val reauthenticate: (() -> Boolean)? = null,
    private val diagnostics: LibrusMailboxDiagnostics = NoOpLibrusMailboxDiagnostics,
    private val refreshSession: ((Boolean) -> LibrusSessionRefreshResult)? = null,
) {
    private val roots = apiRoots.map { raw ->
        val url = raw.toHttpUrlOrNull() ?: throw CatalogValidationException("Invalid Librus API root")
        validateApiRoot(url)
        url
    }
    private val lock = Any()
    @Volatile private var selectedApiRoot: HttpUrl? = null
    private var receiverContext: ReceiverContext? = null
    private val receiverClassIds = linkedSetOf<String>()
    private val receivers = linkedMapOf<String, LibrusMessageReceiver>()

    fun selectedApiRootForDiagnostics(): String? = selectedApiRoot?.toString()

    fun loadInbox(): LibrusMessagesInboxResult = synchronized(lock) {
        val loadId = inboxLoadSequence.incrementAndGet()
        if (MAILBOX_DIAGNOSTICS_ENABLED) diagnostics.logEvent("loadinbox-start", "loadId=$loadId source=synergia-html")
        var lastError: Exception? = null
        var fallbackReason = "not-needed"
        for (path in listOf("/wiadomosci/5", "/wiadomosci")) {
            try {
                var response = execute("$SYNERGIA$path", "GET", mapOf("Accept" to "text/html,application/xhtml+xml"))
                var html = response.body.orEmpty()
                val denied = response.statusCode == 401 || response.statusCode == 403 ||
                    LibrusMessageParser.isLoginHtml(html) || LibrusMessageParser.isAccessDeniedHtml(html)
                if (path == "/wiadomosci/5" && denied) {
                    val recovered = runCatching { recoverSynergiaAccess() }.isSuccess
                    if (MAILBOX_DIAGNOSTICS_ENABLED) diagnostics.logEvent("loadinbox-html-recovery", "loadId=$loadId outcome=${if (recovered) "recovered" else "failed"} initialStatus=${response.statusCode}")
                    if (recovered) {
                        response = execute("$SYNERGIA$path", "GET", mapOf("Accept" to "text/html,application/xhtml+xml"))
                        html = response.body.orEmpty()
                        if (MAILBOX_DIAGNOSTICS_ENABLED) diagnostics.logEvent("loadinbox-html-retry", "loadId=$loadId path=$path status=${response.statusCode} isLoginHtml=${LibrusMessageParser.isLoginHtml(html)} isAccessDeniedHtml=${LibrusMessageParser.isAccessDeniedHtml(html)}")
                    }
                }
                val links = Regex("""wiadomosci/1/\d+/\d+""", RegexOption.IGNORE_CASE).findAll(html).count()
                val parsed = LibrusMessageParser.parseInboxHtml(html, LibrusMessageFolder.INBOX)
                if (MAILBOX_DIAGNOSTICS_ENABLED) diagnostics.logEvent("loadinbox-html", "loadId=$loadId path=$path status=${response.statusCode} bodyLength=${html.length} linkCount=$links parsedCount=${parsed.size}")
                val messages = parsed.filter { it.id.isNotBlank() }.distinctBy { it.id }
                if (messages.isNotEmpty()) {
                    if (MAILBOX_DIAGNOSTICS_ENABLED) diagnostics.logEvent("loadinbox-html-selection", "loadId=$loadId source=$path fallbackUsed=${path != "/wiadomosci/5"} fallbackReason=$fallbackReason parsedCount=${messages.size}")
                    return@synchronized LibrusMessagesInboxResult.Success(messages)
                }
                fallbackReason = when {
                    LibrusMessageParser.isLoginHtml(html) -> "primary_login_html"
                    denied -> "primary_access_denied"
                    else -> "primary_empty_or_unparseable"
                }
            } catch (error: Exception) {
                lastError = error
                fallbackReason = if (isConnectivity(error)) "primary_network_error" else "primary_request_error"
            }
        }
        if (MAILBOX_DIAGNOSTICS_ENABLED) diagnostics.logEvent("loadinbox-html-selection", "loadId=$loadId source=none fallbackUsed=true fallbackReason=$fallbackReason parsedCount=0")
        when {
            lastError == null -> LibrusMessagesInboxResult.Success(emptyList())
            isConnectivity(lastError) -> LibrusMessagesInboxResult.Unavailable
            isUnauthorized(lastError) -> LibrusMessagesInboxResult.Unauthorized
            else -> LibrusMessagesInboxResult.InvalidResponse
        }
    }

    fun loadSent(): LibrusMessagesInboxResult = synchronized(lock) {
        try {
            val html = synergiaText("/wiadomosci/6")
            LibrusMessagesInboxResult.Success(
                LibrusMessageParser.parseInboxHtml(html, LibrusMessageFolder.SENT)
                    .filter { it.id.isNotBlank() }.distinctBy { it.id }.map { it.copy(isRead = true) }
            )
        } catch (error: Exception) {
            when {
                isConnectivity(error) -> LibrusMessagesInboxResult.Unavailable
                isUnauthorized(error) -> LibrusMessagesInboxResult.Unauthorized
                else -> LibrusMessagesInboxResult.InvalidResponse
            }
        }
    }

    fun loadMessageDetail(id: String, folder: LibrusMessageFolder): LibrusMessagesDetailResult = synchronized(lock) {
        val numeric = id.removePrefix("w-").substringAfterLast('-')
        if (numeric.isBlank() || numeric.length > 32 || !numeric.all(Char::isDigit)) {
            return@synchronized LibrusMessagesDetailResult.InvalidResponse
        }
        val legacyFolder = if (folder == LibrusMessageFolder.SENT) "6" else "5"
        try {
            val html = synergiaText("/wiadomosci/1/$legacyFolder/$numeric")
            LibrusMessageParser.parseHtmlDetail(html, id, folder)?.let {
                return@synchronized LibrusMessagesDetailResult.Success(it)
            }
            LibrusMessagesDetailResult.InvalidResponse
        } catch (error: Exception) {
            when {
                isConnectivity(error) -> LibrusMessagesDetailResult.Unavailable
                isUnauthorized(error) -> LibrusMessagesDetailResult.Unauthorized
                else -> LibrusMessagesDetailResult.InvalidResponse
            }
        }
    }

    fun loadReceiverGroups(): List<LibrusMessageReceiverGroup> = synchronized(lock) {
        val context = ensureReceiverContext(force = true)
        context.types.map { LibrusMessageReceiverGroup(it.first, it.second) }
    }

    fun loadReceivers(typeId: String): List<LibrusMessageReceiver> = synchronized(lock) {
        var context = ensureReceiverContext()
        val type = canonicalType(typeId)
        val label = context.types.firstOrNull { canonicalType(it.first) == type }?.second ?: labelForType(type)
        if (needsClass(type) && receiverClassIds.isEmpty()) {
            runCatching {
                val probe = postGetRecipients("rodzic", "", context.csrf, context.path)
                receiverClassIds.addAll(LibrusMessageParser.parseRecipientClassIds(probe))
                receiverClassIds.addAll(LibrusMessageParser.parseRecipientClassIdsFromJson(apiJson("/Classes")))
            }
        }
        val classIds = if (needsClass(type)) receiverClassIds.take(2) else listOf("") + receiverClassIds.take(1)
        if (needsClass(type) && classIds.isEmpty()) return@synchronized emptyList()
        for (alias in aliasesFor(type)) {
            for (classId in classIds) {
                var response = runCatching { postGetRecipients(alias, classId, context.csrf, context.path) }.getOrNull()
                if (response == null || LibrusMessageParser.isLoginHtml(response) || LibrusMessageParser.isAccessDeniedHtml(response)) {
                    context = runCatching {
                        recoverSynergiaAccess()
                        val page = synergiaText(context.path)
                        context.copy(csrf = LibrusMessageParser.extractCsrf(page))
                    }.getOrNull() ?: continue
                    receiverContext = context
                    response = runCatching { postGetRecipients(alias, classId, context.csrf, context.path) }.getOrNull()
                }
                val body = response ?: continue
                if (LibrusMessageParser.isLoginHtml(body) || LibrusMessageParser.isAccessDeniedHtml(body)) continue
                val parsed = parseRecipientResponse(body, label, type)
                if (parsed.isNotEmpty()) {
                    parsed.forEach { receivers[it.id] = it }
                    return@synchronized parsed
                }
            }
        }
        emptyList()
    }

    private fun parseRecipientResponse(response: String, label: String, typeId: String): List<LibrusMessageReceiver> {
        val payload = runCatching { Json.parseToJsonElement(response) }.getOrNull()
        val parsed = payload?.let { LibrusMessageParser.parseRecipientsPayload(it, label, typeId) }.orEmpty()
        if (parsed.isNotEmpty()) return parsed
        return LibrusMessageParser.parseRecipientsHtml(response, label, typeId)
    }

    fun sendMessage(input: LibrusMessageSendRequest): LibrusMessagesSendResult = synchronized(lock) {
        val topic = input.topic.trim()
        val body = input.body.trim()
        if (topic.isBlank() || body.isBlank()) return@synchronized LibrusMessagesSendResult.Rejected("Wpisz temat i treść wiadomości.")
        if (input.replyToId.isNullOrBlank() &&
            (!input.receiverId.matches(Regex("\\d{3,12}")) || input.receiverId.all { it == '0' })
        ) {
            return@synchronized LibrusMessagesSendResult.Rejected("Wybierz adresata z listy.")
        }
        try {
            for (round in 0..1) {
                if (round > 0) recoverSynergiaAccess()
                when (val result = postComposeMessage(input.copy(topic = topic, body = body))) {
                    "ok" -> return@synchronized LibrusMessagesSendResult.Sent
                    "denied" -> if (round == 0) continue else return@synchronized LibrusMessagesSendResult.Unauthorized
                    else -> return@synchronized LibrusMessagesSendResult.Rejected("Librus nie przyjął wiadomości.")
                }
            }
            LibrusMessagesSendResult.Unauthorized
        } catch (error: IOException) {
            if (isUnauthorized(error)) LibrusMessagesSendResult.Unauthorized else LibrusMessagesSendResult.Unavailable
        } catch (error: Exception) {
            LibrusMessagesSendResult.Rejected(error.message ?: "Nie udało się wysłać wiadomości.")
        }
    }

    private fun ensureReceiverContext(force: Boolean = false): ReceiverContext {
        receiverContext?.let { if (!force) return it }

        var context: ReceiverContext? = null
        for (path in listOf("/wiadomosci/2/5", "/wiadomosci/2/6")) {
            val html = runCatching { synergiaText(path) }.getOrNull() ?: continue
            if (LibrusMessageParser.isLoginHtml(html)) continue
            receiverClassIds.addAll(LibrusMessageParser.parseRecipientClassIds(html))
            context = ReceiverContext(path, LibrusMessageParser.extractCsrf(html), LibrusMessageParser.parseRecipientTypes(html))
            break
        }
        val resolved = context ?: ReceiverContext("/wiadomosci/2/5", null, CORE_TYPES)
        receiverContext = resolved
        return resolved
    }

    private fun postGetRecipients(typeId: String, classId: String, csrf: String?, refererPath: String): String {
        val form = linkedMapOf(
            "poprzednia" to "5",
            "tabZaznaczonych" to "",
            "czyWirtualneKlasy" to "false",
            "idGrupy" to "0",
            "typAdresata" to typeId
        )
        if (classId.isNotBlank() && needsClass(typeId)) {
            form["klasa_rodzice"] = classId
            form["klasa_opiekunowie"] = classId
            form["klasa_rada_rodzicow"] = classId
            form["klasa"] = classId
        }
        if (classId.isNotBlank() && canonicalType(typeId) == "nauczyciel") form["nauczyciele"] = classId
        csrf?.let { form["requestkey"] = it }
        val headers = mutableMapOf(
            "Accept" to "text/html,application/xhtml+xml,application/json",
            "Content-Type" to "application/x-www-form-urlencoded",
            "X-Requested-With" to "XMLHttpRequest",
            "Referer" to "$SYNERGIA$refererPath"
        )
        csrf?.let { headers["requestkey"] = it }
        val response = execute("$SYNERGIA/getRecipients", "POST", headers, encodeForm(form))
        if (response.statusCode !in 200..299) throw IOException("Recipient lookup failed: ${response.statusCode}")
        return response.body.orEmpty()
    }

    private fun postComposeMessage(input: LibrusMessageSendRequest): String {
        val numericReply = input.replyToId?.removePrefix("w-")?.substringAfterLast('-')?.takeIf { it.all(Char::isDigit) }
        val paths = if (numericReply != null) {
            listOf("/wiadomosci/3/5/$numericReply", "/wiadomosci/2/5/$numericReply", "/wiadomosci/2/5")
        } else listOf("/wiadomosci/2/5")
        var html = ""
        var composePath = paths.first()
        for (path in paths) {
            val page = runCatching { synergiaText(path) }.getOrNull() ?: continue
            if (LibrusMessageParser.isLoginHtml(page) || LibrusMessageParser.isAccessDeniedHtml(page)) continue
            if (Regex("""name=["'](?:DoKogo|temat|tresc)""", RegexOption.IGNORE_CASE).containsMatchIn(page)) {
                html = page
                composePath = path
                break
            }
            if (html.isBlank() && Regex("csrfTokenValue|requestkey", RegexOption.IGNORE_CASE).containsMatchIn(page)) {
                html = page
                composePath = path
            }
        }
        if (html.isBlank() || LibrusMessageParser.isLoginHtml(html) || LibrusMessageParser.isAccessDeniedHtml(html)) return "denied"
        val csrf = LibrusMessageParser.extractCsrf(html)
        val hidden = LibrusMessageParser.extractHiddenInputs(html)
        val official = if (numericReply != null) LibrusMessageParser.extractReplyAddressee(html) else null
        val targetId = input.receiverId.ifBlank { official?.first.orEmpty() }.ifBlank { hidden["DoKogo"].orEmpty() }
        if (targetId.isBlank()) throw IllegalArgumentException("Nie udało się ustalić adresata.")
        val typeId = canonicalType(input.receiverTypeId.ifBlank {
            hidden["typAdresata"] ?: LibrusMessageParser.extractSelectedRecipientType(html) ?: "nauczyciel"
        })
        val classId = if (needsClass(typeId)) receiverClassIds.firstOrNull()
            ?: LibrusMessageParser.parseRecipientClassIds(html).firstOrNull().orEmpty() else ""
        val form = linkedMapOf<String, String>()
        hidden.forEach { (name, value) -> if (!name.startsWith("DoKogo") && name != "wyslij") form[name] = value }
        form["filtrUzytkownikow"] = form["filtrUzytkownikow"].orEmpty().ifBlank { "0" }
        form["idPojemnika"] = form["idPojemnika"].orEmpty()
        form["Rodzaj"] = form["Rodzaj"].orEmpty().ifBlank { "0" }
        form["poprzednia"] = form["poprzednia"].orEmpty().ifBlank { "5" }
        form["fileStorageIdentifier"] = form["fileStorageIdentifier"].orEmpty()
        form["temat"] = input.topic
        form["tresc"] = input.body
        form["wyslij"] = "Wyślij"
        form["DoKogo[]"] = targetId
        form["typAdresata"] = typeId
        if (classId.isNotBlank()) {
            form["klasa_rodzice"] = classId
            form["klasa_opiekunowie"] = classId
            form["klasa_rada_rodzicow"] = classId
            form["klasa"] = classId
        }
        csrf?.let { form["requestkey"] = it }
        if (numericReply != null) {
            form["Wid"] = hidden["Wid"].orEmpty().ifBlank { numericReply }
            form["idWiadomosciOrg"] = hidden["idWiadomosciOrg"].orEmpty().ifBlank { numericReply }
        }
        val headers = mutableMapOf(
            "Accept" to "text/html,application/xhtml+xml",
            "Content-Type" to "application/x-www-form-urlencoded",
            "Referer" to "$SYNERGIA$composePath"
        )
        csrf?.let { headers["requestkey"] = it }
        val first = postMessageForm(headers, form)
        if (first != "unknown") return first
        form.remove("DoKogo[]")
        form["DoKogo"] = targetId
        return postMessageForm(headers, form)
    }

    private fun postMessageForm(headers: Map<String, String>, form: Map<String, String>): String {
        val response = execute("$SYNERGIA/wiadomosci/5", "POST", headers, encodeForm(form))
        val html = response.body.orEmpty()
        if (LibrusMessageParser.isLoginHtml(html) || LibrusMessageParser.isAccessDeniedHtml(html)) return "denied"
        val result = LibrusMessageParser.parseSendResult(html)
        if (result.first) return "ok"
        if (result.second.isNotBlank()) throw IOException(result.second)
        return if (response.statusCode in 200..299) "unknown" else "rejected"
    }

    private fun recoverSynergiaAccess() {
        val refreshed = refreshSession?.invoke(true) == LibrusSessionRefreshResult.Refreshed
        if (!refreshed) {
            if (reauthenticate?.invoke() != true) throw IOException("Synergia session recovery failed")
            receiverContext = null
        }
    }

    private fun selectApiRoot(): HttpUrl {
        selectedApiRoot?.let { return it }
        for (root in roots) {
            val probeUrl = root.newBuilder().addPathSegment("Me").build()
            val response = runCatching {
                execute(probeUrl.toString(), "GET", mapOf("Accept" to "application/json"))
            }.getOrNull() ?: continue
            if (response.statusCode in 200..299 && !response.body.isNullOrBlank() &&
                runCatching { Json.parseToJsonElement(response.body!!) }.isSuccess
            ) {
                selectedApiRoot = root
                return root
            }
        }
        throw IOException("No Librus API root responded to /Me")
    }

    private fun apiJson(
        path: String,
        attempt: Int = 0,
        retryUnauthorized: Boolean = true
    ): kotlinx.serialization.json.JsonElement {
        val root = selectedApiRoot ?: selectApiRoot()
        val urlBuilder = root.newBuilder()
        path.substringBefore("?").removePrefix("/").split("/")
            .filter(String::isNotBlank).forEach { segment -> urlBuilder.addPathSegment(segment) }
        path.substringAfter("?", "").takeIf(String::isNotBlank)?.split("&")?.forEach { pair ->
            val key = pair.substringBefore("=")
            val value = pair.substringAfter("=", "")
            urlBuilder.addQueryParameter(key, value)
        }
        val url = urlBuilder.build()
        if (url.host != root.host || url.scheme != "https" || !url.encodedPath.startsWith(root.encodedPath.trimEnd('/') + "/")) {
            throw IOException("Untrusted Librus API path")
        }
        val response = execute(url.toString(), "GET", mapOf("Accept" to "application/json"))
        if (response.statusCode == 401 && retryUnauthorized && attempt < 1) {
            if (reauthenticate?.invoke() != true) throw IOException("Librus API reauthentication failed")
            return apiJson(path, attempt + 1, retryUnauthorized = true)
        }
        if (response.statusCode !in 200..299) throw IOException("Librus API request failed: ${response.statusCode}")
        return Json.parseToJsonElement(response.body.orEmpty().ifBlank { "{}" })
    }

    private fun synergiaText(path: String, retry: Boolean = true): String {
        val response = execute("$SYNERGIA$path", "GET", mapOf("Accept" to "text/html,application/xhtml+xml"))
        val html = response.body.orEmpty()
        val loginPage = LibrusMessageParser.isLoginHtml(html)
        val accessDenied = LibrusMessageParser.isAccessDeniedHtml(html)
        val unauthorizedStatus = response.statusCode == 401 || response.statusCode == 403
        val expired = unauthorizedStatus || loginPage || accessDenied
        if (expired && retry) {
            val recovered = runCatching { recoverSynergiaAccess() }.isSuccess
            if (recovered) return synergiaText(path, retry = false)
            throw IOException("Synergia page unauthorized")
        }
        if (response.statusCode !in 200..299 || expired) {
            throw IOException(if (expired) "Synergia page unauthorized" else "Synergia page unavailable")
        }
        return html
    }

    private fun execute(
        url: String,
        method: String,
        headers: Map<String, String> = emptyMap(),
        body: String? = null
    ): LibrusAuthenticationHttpResponse {
        val builder = Request.Builder().url(url)
        headers.forEach { (name, value) -> builder.header(name, value) }
        if (method == "POST") {
            builder.post((body ?: "").toRequestBody(FORM_MEDIA_TYPE))
        } else builder.get()
        val request = builder.build()
        return try {
            transport.execute(request)
        } catch (error: IOException) {
            diagnostics.logTransportFailure(
                host = request.url.host,
                path = request.url.encodedPath,
                failureType = error::class.simpleName ?: "IOException"
            )
            throw error
        }
    }

    private fun encodeForm(fields: Map<String, String>): String =
        fields.entries.joinToString("&") { "${encodeFormPart(it.key)}=${encodeFormPart(it.value)}" }

    private fun encodeFormPart(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun validateApiRoot(url: HttpUrl) {
        val valid = url.scheme == "https" && url.port == 443 && when {
            url.host == SYNERGIA_HOST && url.encodedPath.trimEnd('/') == "/gateway/api/2.0" -> true
            url.host == "api.librus.pl" && url.encodedPath.trimEnd('/') in setOf("/2.0", "/3.0") -> true
            else -> false
        }
        if (!valid || url.query != null || url.fragment != null || url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw CatalogValidationException("Untrusted Librus API root")
        }
    }

    private fun isConnectivity(error: Throwable): Boolean {
        if (error !is IOException || isUnauthorized(error)) return false
        val message = error.message.orEmpty().lowercase()
        if (Regex("""\b(?:http|status|request failed):?\s*\d{3}\b""").containsMatchIn(message)) return false
        return listOf("timeout", "timed out", "connect", "connection", "network", "resolve host", "socket", "offline")
            .any { it in message }
    }
    private fun isUnauthorized(error: Throwable): Boolean =
        error.message.orEmpty().let { it.contains("unauthorized", true) || it.contains("401") || it.contains("403") }
    private fun canonicalType(raw: String): String = when (raw.trim().lowercase()) {
        "wychowawcy" -> "wychowawca"
        "nauczyciele" -> "nauczyciel"
        "rodzice" -> "rodzic"
        "opiekunowie" -> "opiekun"
        "rada_klasowa", "rada_rodzicow" -> "rada"
        "szkolnarada" -> "szkolna_rada"
        "biblioteka" -> "bibliotekarz"
        "administrator", "administracja" -> "admin"
        else -> raw.trim().lowercase()
    }
    private fun needsClass(type: String): Boolean = !type.startsWith("szkolna") &&
        (type.startsWith("rodzic") || type.startsWith("opiekun") || type.startsWith("rada"))
    private fun aliasesFor(type: String): List<String> = when (type) {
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
    private fun labelForType(type: String): String = when (type) {
        "wychowawca" -> "Wychowawcy"
        "nauczyciel" -> "Nauczyciele"
        "rodzic" -> "Rodzice"
        "opiekun" -> "Opiekunowie"
        "rada" -> "Rady klasowe rodziców"
        "szkolna_rada" -> "Szkolna rada rodziców"
        "bibliotekarz" -> "Pracownik biblioteki"
        "admin" -> "Administrator Szkoły"
        "sekretariat" -> "Sekretariat"
        else -> type
    }

    private data class ReceiverContext(
        val path: String,
        val csrf: String?,
        val types: List<Pair<String, String>>
    )

    companion object {
        private val inboxLoadSequence = AtomicLong(0)
        private const val SYNERGIA_HOST = "synergia.librus.pl"
        private const val SYNERGIA = "https://synergia.librus.pl"
        private val FORM_MEDIA_TYPE = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()
        private val CORE_TYPES = listOf(
            "wychowawca" to "Wychowawcy", "rodzic" to "Rodzice", "opiekun" to "Opiekunowie",
            "rada" to "Rady klasowe rodziców", "szkolna_rada" to "Szkolna rada rodziców",
            "nauczyciel" to "Nauczyciele", "bibliotekarz" to "Pracownik biblioteki",
            "admin" to "Administrator Szkoły", "sekretariat" to "Sekretariat"
        )

    }
}
