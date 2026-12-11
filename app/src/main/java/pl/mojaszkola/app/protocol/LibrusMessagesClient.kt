package pl.mojaszkola.app.protocol

import java.io.IOException
import kotlinx.serialization.Serializable
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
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
    private val cookieJar: LibrusCookieJar,
    private val transport: LibrusAuthenticationExecutor,
    apiRoots: List<String>,
    private val reauthenticate: (() -> Boolean)? = null,
    private val diagnostics: LibrusMailboxDiagnostics = NoOpLibrusMailboxDiagnostics,
    private val refreshSession: ((Boolean) -> LibrusSessionRefreshResult)? = null,
    private val mailboxAccessBootstrap: (() -> Boolean)? = null
) {
    private val roots = apiRoots.map { raw ->
        val url = raw.toHttpUrlOrNull() ?: throw CatalogValidationException("Invalid Librus API root")
        validateApiRoot(url)
        url
    }
    private val lock = Any()
    @Volatile private var selectedApiRoot: HttpUrl? = null
    @Volatile private var wiadomosciReady = false
    private enum class BootstrapOutcome { AVAILABLE, NO_MODULE, SESSION_REJECTED }
    private var receiverContext: ReceiverContext? = null
    private val receiverClassIds = linkedSetOf<String>()
    private val receivers = linkedMapOf<String, LibrusMessageReceiver>()

    fun selectedApiRootForDiagnostics(): String? = selectedApiRoot?.toString()

    fun loadInbox(): LibrusMessagesInboxResult = synchronized(lock) {
        val inboxLoadId = inboxLoadSequence.incrementAndGet()
        diagnostics.logEvent("loadinbox-start",
            "loadId=$inboxLoadId client=є apiRoots=${roots.size} account=є")
        var wiadomosciError: Exception? = null
        var spaParsedCount = 0
        var spaSessionLost = false
        var spaExceptionType: String? = null
        try {
            val payload = wiadomosciJson("/api/inbox/messages?page=1&limit=10&sort=date:DESC")
            val parsed = LibrusMessageParser.parse(payload, LibrusMessageFolder.INBOX)
                .map { it.copy(id = "w-" + it.id.removePrefix("w-")) }
            spaParsedCount = parsed.size
            if (parsed.isNotEmpty()) return@synchronized LibrusMessagesInboxResult.Success(parsed, payload)
        } catch (error: IOException) {
            spaExceptionType = error::class.simpleName ?: "IOException"
            if (isConnectivity(error)) return@synchronized LibrusMessagesInboxResult.Unavailable
            wiadomosciError = error
            spaSessionLost = isUnauthorized(error)
        } catch (error: Exception) {
            spaExceptionType = error::class.simpleName ?: "Exception"
            wiadomosciError = error
            spaSessionLost = isUnauthorized(error)
        }
        if (MAILBOX_DIAGNOSTICS_ENABLED) {
            diagnostics.logEvent("loadinbox-spa", "exceptionType=$spaExceptionType sessionLost=$spaSessionLost parsedCount=$spaParsedCount")
        }
        try {
            val payload = apiJson(
                "/Messages?alternativeBody=true&changeNewLine=1&getAllTypes=1&page=1&limit=80",
                retryUnauthorized = false
            )
            val parsed = LibrusMessageParser.parse(payload, LibrusMessageFolder.INBOX)
            if (parsed.isNotEmpty()) return@synchronized LibrusMessagesInboxResult.Success(parsed, payload)
        } catch (error: Exception) {
            if (isConnectivity(error)) return@synchronized LibrusMessagesInboxResult.Unavailable
        }

        var htmlError: Exception? = null
        var fallbackReason = "primary_unavailable"
        for (path in listOf("/wiadomosci/5", "/wiadomosci")) {
            try {
                var response = execute("$SYNERGIA$path", "GET", mapOf("Accept" to "text/html,application/xhtml+xml"))
                var html = response.body.orEmpty()
                val initiallyRejected = response.statusCode == 401 || response.statusCode == 403 ||
                    LibrusMessageParser.isLoginHtml(html) || LibrusMessageParser.isAccessDeniedHtml(html)

                // Match the bounded Synergia recovery already used for message details.
                // Retry only the primary Inbox page once; otherwise keep the existing fallback.
                if (path == "/wiadomosci/5" && initiallyRejected) {
                    val recovered = runCatching { recoverSynergiaAccess() }.isSuccess
                    if (MAILBOX_DIAGNOSTICS_ENABLED) {
                        diagnostics.logEvent(
                            "loadinbox-html-recovery",
                            "loadId=$inboxLoadId path=$path outcome=${if (recovered) "recovered" else "failed"} initialStatus=${response.statusCode}"
                        )
                    }
                    if (recovered) {
                        response = execute("$SYNERGIA$path", "GET", mapOf("Accept" to "text/html,application/xhtml+xml"))
                        html = response.body.orEmpty()
                        if (MAILBOX_DIAGNOSTICS_ENABLED) {
                            diagnostics.logEvent(
                                "loadinbox-html-retry",
                                "loadId=$inboxLoadId path=$path status=${response.statusCode} isLoginHtml=${LibrusMessageParser.isLoginHtml(html)} isAccessDeniedHtml=${LibrusMessageParser.isAccessDeniedHtml(html)}"
                            )
                        }
                    }
                }

                val linkCount = Regex("""wiadomosci/1/\d+/\d+""", RegexOption.IGNORE_CASE).findAll(html).count()
                val parsed = LibrusMessageParser.parseInboxHtml(html, LibrusMessageFolder.INBOX)
                if (MAILBOX_DIAGNOSTICS_ENABLED) {
                    diagnostics.logEvent("loadinbox-html", "loadId=$inboxLoadId path=$path status=${response.statusCode} bodyLength=${html.length} isLoginHtml=${LibrusMessageParser.isLoginHtml(html)} isAccessDeniedHtml=${LibrusMessageParser.isAccessDeniedHtml(html)} linkCount=$linkCount parsedCount=${parsed.size}")
                }
                val validMessages = parsed.filter { it.id.isNotBlank() }.distinctBy { it.id }
                if (validMessages.isNotEmpty()) {
                    val fallbackUsed = path != "/wiadomosci/5"
                    if (MAILBOX_DIAGNOSTICS_ENABLED) {
                        diagnostics.logEvent("loadinbox-html-selection", "loadId=$inboxLoadId source=$path fallbackUsed=$fallbackUsed fallbackReason=$fallbackReason parsedCount=${validMessages.size}")
                    }
                    return@synchronized LibrusMessagesInboxResult.Success(validMessages)
                }
                fallbackReason = if (LibrusMessageParser.isLoginHtml(html)) "primary_login_html"
                    else if (LibrusMessageParser.isAccessDeniedHtml(html) || response.statusCode == 401 || response.statusCode == 403) "primary_access_denied"
                    else "primary_empty_or_unparseable"
            } catch (error: Exception) {
                htmlError = error
                fallbackReason = if (isConnectivity(error)) "primary_network_error" else "primary_request_error"
            }
        }
        if (MAILBOX_DIAGNOSTICS_ENABLED) {
            diagnostics.logEvent("loadinbox-html-selection", "loadId=$inboxLoadId source=none fallbackUsed=true fallbackReason=$fallbackReason parsedCount=0")
        }
        val failure = wiadomosciError ?: htmlError
        if (failure != null) {
            return@synchronized when {
                isConnectivity(failure) -> LibrusMessagesInboxResult.Unavailable
                isUnauthorized(failure) -> LibrusMessagesInboxResult.Unauthorized
                else -> LibrusMessagesInboxResult.InvalidResponse
            }
        }
        LibrusMessagesInboxResult.Success(emptyList())
    }

    fun loadSent(): LibrusMessagesInboxResult = synchronized(lock) {
        for (path in listOf("/api/outbox/messages?page=1&limit=10&sort=date:DESC", "/api/sent/messages?page=1&limit=80&sort=date:DESC")) {
            try {
                val payload = wiadomosciJson(path)
                val parsed = LibrusMessageParser.parse(payload, LibrusMessageFolder.SENT)
                    .map { it.copy(id = "w-" + it.id.removePrefix("w-"), isRead = true) }
                if (parsed.isNotEmpty()) return@synchronized LibrusMessagesInboxResult.Success(parsed, payload)
            } catch (error: Exception) {
                if (isConnectivity(error)) return@synchronized LibrusMessagesInboxResult.Unavailable
            }
        }
        try {
            LibrusMessagesInboxResult.Success(LibrusMessageParser.parseInboxHtml(synergiaText("/wiadomosci/6"), LibrusMessageFolder.SENT))
        } catch (error: Exception) {
            if (isUnauthorized(error)) LibrusMessagesInboxResult.Unauthorized else LibrusMessagesInboxResult.Unavailable
        }
    }

    fun loadMessageDetail(id: String, folder: LibrusMessageFolder): LibrusMessagesDetailResult = synchronized(lock) {
        val numeric = id.removePrefix("w-").substringAfterLast('-')
        if (numeric.isBlank() || numeric.length > 32 || !numeric.all(Char::isDigit)) {
            return@synchronized LibrusMessagesDetailResult.InvalidResponse
        }
        val apiPath = if (folder == LibrusMessageFolder.SENT) "/api/outbox/messages/$numeric" else "/api/inbox/messages/$numeric"
        try {
            val payload = wiadomosciJson(apiPath)
            LibrusMessageParser.parseDetail(payload, id, folder)?.let {
                if (it.body.isNotBlank()) {
                    return@synchronized LibrusMessagesDetailResult.Success(it)
                }
                diagnostics.logEvent(
                    "detail-json-empty",
                    "folder=${folder.name} path=$apiPath; trying legacy HTML detail"
                )
            }
        } catch (error: Exception) {
            if (isConnectivity(error)) return@synchronized LibrusMessagesDetailResult.Unavailable
        }
        try {
            val legacyFolder = if (folder == LibrusMessageFolder.SENT) "6" else "5"
            val html = synergiaText("/wiadomosci/1/$legacyFolder/$numeric")
            LibrusMessageParser.parseHtmlDetail(html, id, folder)?.let {
                return@synchronized LibrusMessagesDetailResult.Success(it)
            }
        } catch (error: Exception) {
            if (isUnauthorized(error)) return@synchronized LibrusMessagesDetailResult.Unauthorized
        }
        try {
            val payload = apiJson("/Messages/$numeric")
            LibrusMessageParser.parseDetail(payload, id, folder)?.let {
                return@synchronized LibrusMessagesDetailResult.Success(it)
            }
        } catch (error: Exception) {
            return@synchronized if (isUnauthorized(error)) LibrusMessagesDetailResult.Unauthorized else LibrusMessagesDetailResult.Unavailable
        }
        LibrusMessagesDetailResult.InvalidResponse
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
        runCatching { wiadomosciJson("/api/inbox/messages?page=1&limit=1&sort=date:DESC") }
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

    private fun wiadomosciJson(path: String): kotlinx.serialization.json.JsonElement {
        if (wiadomosciReady) {
            when (refreshSession?.invoke(false)) {
                LibrusSessionRefreshResult.Refreshed -> {
                    wiadomosciReady = false
                    diagnostics.logEvent("oauth-refresh", "outcome=refreshed; mailboxBootstrap=required")
                    ensureWiadomosci(force = true, refreshSessionFirst = false)
                }
                LibrusSessionRefreshResult.Unavailable ->
                    diagnostics.logEvent("oauth-refresh", "outcome=unavailable; mailboxProbe=continue")
                LibrusSessionRefreshResult.NotRefreshed, null -> Unit
            }
        }
        ensureWiadomosci(force = false)
        var response = executeMailboxRequest(path)
        parseMailboxJson(path, response)?.let { return it }

        if (response.statusCode == 404 || !mailboxResponseNeedsBootstrap(response)) {
            throw mailboxResponseError(path, response)
        }

        // Restore the proven two-stage recovery: first hand off a fresh messages-domain
        // session, then use one full saved-credential login only if the real API still rejects it.
        val bootstrap = recoverWiadomosciHandoff()
        if (bootstrap == BootstrapOutcome.NO_MODULE) {
            requireMailboxBootstrap(bootstrap)
        }
        if (bootstrap == BootstrapOutcome.SESSION_REJECTED) {
            requireMailboxBootstrap(fullMailboxReauthentication())
        }

        response = executeMailboxRequest(path)
        parseMailboxJson(path, response)?.let { return it }

        if (response.statusCode == 401) {
            requireMailboxBootstrap(fullMailboxReauthentication())
            response = executeMailboxRequest(path)
            parseMailboxJson(path, response)?.let { return it }
        }

        throw mailboxResponseError(path, response)
    }

    private fun executeMailboxRequest(path: String): LibrusAuthenticationHttpResponse {
        val response = execute(
            MESSAGES + path,
            "GET",
            mapOf(
                "Accept" to "application/json, text/plain, */*",
                "Referer" to (MESSAGES + "/nowy/inbox")
            )
        )
        diagnostics.logMailboxResponse(
            path = path.substringBefore("?"),
            statusCode = response.statusCode,
            bodyLengthChars = response.body.orEmpty().length,
            outcome = when {
                response.statusCode == 401 -> "unauthorized"
                response.statusCode == 403 -> "forbidden"
                response.statusCode == 404 -> "not-found"
                response.statusCode !in 200..299 -> "http-error"
                isMailboxHtmlResponse(response) -> "html-not-json"
                response.body.isNullOrBlank() -> "empty"
                else -> "json-response"
            }
        )
        return response
    }

    private fun parseMailboxJson(
        path: String,
        response: LibrusAuthenticationHttpResponse
    ): kotlinx.serialization.json.JsonElement? {
        if (response.statusCode !in 200..299 || isMailboxHtmlResponse(response)) return null
        val body = response.body?.takeIf(String::isNotBlank) ?: return null
        val parsed = runCatching { Json.parseToJsonElement(body) }.getOrNull() ?: return null
        val isMessageList = path.substringBefore("?").endsWith("/messages")
        if (isMessageList) {
            val hasListShape = parsed is kotlinx.serialization.json.JsonArray ||
                ((parsed as? JsonObject)?.let { root ->
                    listOf("data", "messages", "Messages", "items", "Items")
                        .any { root[it] is kotlinx.serialization.json.JsonArray }
                } == true)
            if (!hasListShape) return null
        }
        return parsed
    }

    private fun mailboxResponseNeedsBootstrap(response: LibrusAuthenticationHttpResponse): Boolean {
        if (response.statusCode == 429 || response.statusCode >= 500) return false
        if (response.statusCode in 400..499) return response.statusCode != 404
        return response.statusCode in 200..299 && isMailboxHtmlResponse(response)
    }

    private fun isMailboxHtmlResponse(response: LibrusAuthenticationHttpResponse): Boolean {
        val body = response.body.orEmpty().trimStart().lowercase()
        val htmlByBody = body.startsWith("<!doctype html") ||
            body.startsWith("<html") || body.startsWith("<form") ||
            body.startsWith("<head") || body.startsWith("<body")
        return htmlByBody || LibrusMessageParser.isHtml(response.body.orEmpty(), response.contentType)
    }

    private fun mailboxResponseError(
        path: String,
        response: LibrusAuthenticationHttpResponse
    ): IOException {
        val reason = when {
            response.statusCode == 401 -> "unauthorized"
            response.statusCode == 403 -> "forbidden"
            response.statusCode == 404 -> "endpoint not found"
            response.statusCode == 429 -> "rate limited"
            response.statusCode >= 500 -> "server error"
            isMailboxHtmlResponse(response) -> "HTML returned instead of mailbox JSON"
            response.body.isNullOrBlank() -> "empty response"
            else -> "invalid JSON response"
        }
        return IOException("Wiadomosci request " + reason + " (" + response.statusCode + ")")
    }

    private fun ensureWiadomosci(force: Boolean, refreshSessionFirst: Boolean = true) {
        if (force) wiadomosciReady = false
        if (wiadomosciReady) return
        when (val outcome = prepareWiadomosciSession(refreshSessionFirst)) {
            BootstrapOutcome.AVAILABLE -> wiadomosciReady = true
            BootstrapOutcome.NO_MODULE -> requireMailboxBootstrap(outcome)
            BootstrapOutcome.SESSION_REJECTED ->
                requireMailboxBootstrap(fullMailboxReauthentication())
        }
    }

    /**
     * Best-effort Synergia preparation. API root selection and TokenInfo/UserInfo
     * help establish the handoff, but the actual inbox/sent JSON response remains
     * the only proof that the separate messages session is authenticated.
     */
    private fun prepareWiadomosciSession(refreshSessionFirst: Boolean): BootstrapOutcome {
        runCatching { selectApiRoot() }.onFailure {
            diagnostics.logEvent("messages-api-root", "outcome=unavailable type=${it::class.simpleName ?: "Exception"}")
        }
        if (refreshSessionFirst) {
            when (refreshSession?.invoke(false)) {
                LibrusSessionRefreshResult.Refreshed ->
                    diagnostics.logEvent("oauth-refresh", "outcome=refreshed; mailboxBootstrap=required")
                LibrusSessionRefreshResult.Unavailable ->
                    diagnostics.logEvent("oauth-refresh", "outcome=unavailable; mailboxProbe=continue")
                LibrusSessionRefreshResult.NotRefreshed, null -> Unit
            }
        }
        val moduleBootstrapSucceeded = runCatching { mailboxAccessBootstrap?.invoke() == true }
            .getOrDefault(false)
        diagnostics.logEvent(
            "mailbox-module-access-bootstrap",
            "outcome=${if (moduleBootstrapSucceeded) "all-modules-responded" else "partial-or-unavailable"}"
        )
        activateWiadomosciUser()
        visit("$SYNERGIA/wiadomosci2")
        val outcome = bootstrapWiadomosci()
        if (outcome == BootstrapOutcome.AVAILABLE) wiadomosciReady = true
        return outcome
    }

    /** First recovery stage: AutoLoginToken, host-scoped cookie handoff, inbox visit, then bootstrap. */
    private fun recoverWiadomosciHandoff(): BootstrapOutcome {
        wiadomosciReady = false
        runCatching { selectApiRoot() }.onFailure {
            diagnostics.logEvent("messages-api-root", "recovery=unavailable type=${it::class.simpleName ?: "Exception"}")
        }
        when (refreshSession?.invoke(true)) {
            LibrusSessionRefreshResult.Refreshed ->
                diagnostics.logEvent("oauth-refresh", "outcome=refreshed; recovery=forced")
            LibrusSessionRefreshResult.Unavailable ->
                diagnostics.logEvent("oauth-refresh", "outcome=unavailable; recovery=continue")
            LibrusSessionRefreshResult.NotRefreshed, null -> Unit
        }
        bootstrapWiadomosciToken()
        val sourceCookieNames = cookieJar.cookieNamesForHost(SYNERGIA_URL)
        val copiedCookies = cookieJar.copyHostWithDiagnostics(SYNERGIA_HOST, MESSAGES_HOST)
        diagnostics.logCookieHandoff(sourceCookieNames, copiedCookies)
        cookieJar.explicitCookies = true
        visit("$MESSAGES/nowy/inbox")
        return prepareWiadomosciSession(refreshSessionFirst = false)
    }

    private fun bootstrapWiadomosciToken() {
        runCatching {
            val payload = apiJson("/Auth/AutoLoginToken") as? JsonObject
            if (payload == null) {
                diagnostics.logEvent("autologin-token", "outcome=invalid-response")
                return@runCatching
            }
            val data = payload["data"] as? JsonObject ?: payload
            val nested = data["AutoLoginToken"] as? JsonObject
            val token = listOf(
                (data["Token"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content,
                (data["AutoLoginToken"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content,
                (nested?.get("Token") as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content,
                (nested?.get("token") as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
            ).firstNotNullOfOrNull {
                it?.trim()?.takeIf { value ->
                    value.length in 1..2048 && value.matches(Regex("[A-Za-z0-9._~+/=-]+"))
                }
            }
            if (!token.isNullOrBlank()) {
                diagnostics.logEvent("autologin-token", "outcome=present")
                visit("$MESSAGES/loguj/${encodePath(token)}")
            } else {
                diagnostics.logEvent("autologin-token", "outcome=missing")
            }
        }.onFailure {
            diagnostics.logEvent("autologin-token", "outcome=error type=${it::class.simpleName ?: "Exception"}")
        }
    }

    private fun activateWiadomosciUser() {
        if (selectedApiRoot == null) return
        runCatching {
            val tokenInfo = apiJson("/Auth/TokenInfo") as? JsonObject ?: return
            val data = tokenInfo["data"] as? JsonObject ?: tokenInfo
            val identifier = data["UserIdentifier"]?.jsonPrimitive?.content ?: return
            if (identifier.matches(Regex("[A-Za-z0-9_-]{1,128}"))) {
                apiJson("/Auth/UserInfo/${encodePath(identifier)}")
            }
        }.onFailure {
            diagnostics.logEvent("messages-user-activation", "outcome=best-effort-failed type=${it::class.simpleName ?: "Exception"}")
        }
    }

    private fun bootstrapWiadomosci(): BootstrapOutcome {
        val response = execute(
            SYNERGIA + "/wiadomosci3",
            "GET",
            mapOf("Accept" to "text/html,application/xhtml+xml")
        )
        val body = response.body.orEmpty()
        val loginPage = LibrusMessageParser.isLoginHtml(body)
        val noModule = !loginPage && body.contains("brak dostępu", ignoreCase = true)
        val outcome = when {
            response.statusCode == 401 || response.statusCode == 403 -> BootstrapOutcome.SESSION_REJECTED
            response.statusCode == 404 -> throw IOException("Wiadomosci bootstrap endpoint not found")
            response.statusCode == 429 || response.statusCode >= 500 ->
                throw IOException("Wiadomosci bootstrap unavailable (" + response.statusCode + ")")
            response.statusCode !in 200..299 -> throw IOException("Wiadomosci bootstrap failed (" + response.statusCode + ")")
            loginPage -> BootstrapOutcome.SESSION_REJECTED
            noModule -> BootstrapOutcome.NO_MODULE
            LibrusMessageParser.isAccessDeniedHtml(body) -> BootstrapOutcome.SESSION_REJECTED
            else -> BootstrapOutcome.AVAILABLE
        }
        diagnostics.logMailboxResponse(
            path = "/wiadomosci3",
            statusCode = response.statusCode,
            bodyLengthChars = body.length,
            outcome = when (outcome) {
                BootstrapOutcome.AVAILABLE -> "bootstrap-ready"
                BootstrapOutcome.NO_MODULE -> "module-unavailable"
                BootstrapOutcome.SESSION_REJECTED -> "session-rejected"
            }
        )
        return outcome
    }

    private fun fullMailboxReauthentication(): BootstrapOutcome {
        wiadomosciReady = false
        if (reauthenticate?.invoke() != true) {
            throw IOException("Wiadomosci session unauthorized")
        }
        receiverContext = null
        return prepareWiadomosciSession(refreshSessionFirst = true)
    }

    private fun requireMailboxBootstrap(outcome: BootstrapOutcome) {
        when (outcome) {
            BootstrapOutcome.AVAILABLE -> wiadomosciReady = true
            BootstrapOutcome.NO_MODULE -> {
                throw IOException("Wiadomosci module unavailable for this school")
            }
            BootstrapOutcome.SESSION_REJECTED -> throw IOException("Wiadomosci session unauthorized")
        }
    }

    private fun recoverSynergiaAccess() {
        wiadomosciReady = false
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
        val requestHeaders = if (
            path.substringBefore("?") == "/Messages" ||
            path.substringBefore("?").startsWith("/Messages/")
        ) {
            mapOf(
                "Accept" to "application/json",
                "Origin" to LIBRUS_MOBILE_ORIGIN,
                "User-Agent" to LIBRUS_MOBILE_USER_AGENT
            )
        } else {
            mapOf("Accept" to "application/json")
        }
        val response = execute(url.toString(), "GET", requestHeaders)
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

    private fun visit(url: String) {
        runCatching { execute(url, "GET", mapOf("Accept" to "text/html,application/xhtml+xml")) }
            .onSuccess { response ->
                val body = response.body.orEmpty()
                if (response.statusCode in 300..399) {
                    val location = response.location ?: "none"
                    val parsed = location.toHttpUrlOrNull()
                    val logPath = response.finalUrl.encodedPath.replace(Regex("/loguj/[^/]+"), "/loguj/{token}")
                    diagnostics.logEvent("visit-redirect", "status=${response.statusCode} locationScheme=${parsed?.scheme ?: "none"} hasFragment=${parsed?.fragment != null} path=$logPath")
                }
                if (response.finalUrl.encodedPath.contains("/loguj/")) {
                    diagnostics.logEvent("loguj-setcookie", "count=${response.setCookieMetadata.size} cookies=${response.setCookieMetadata.joinToString(",") { it.name + "(path=" + it.path + ",secure=" + it.secure + ")" }}")
                }
                diagnostics.logMailboxResponse(
                    path = response.finalUrl.encodedPath.replace(Regex("/loguj/[^/]+"), "/loguj/{token}"),
                    statusCode = response.statusCode,
                    bodyLengthChars = body.length,
                    outcome = when {
                        LibrusMessageParser.isLoginHtml(body) -> "login-html"
                        response.statusCode !in 200..299 -> "http-error"
                        body.isBlank() -> "empty"
                        else -> "response"
                    }
                )
            }
            .onFailure { error ->
                diagnostics.logEvent("visit", "outcome=error type=${error::class.simpleName ?: "Unknown"}")
            }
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
        private const val MESSAGES_HOST = "wiadomosci.librus.pl"
        private const val SYNERGIA = "https://synergia.librus.pl"
        private const val MESSAGES = "https://wiadomosci.librus.pl"
        private const val LIBRUS_MOBILE_ORIGIN = "app://librus"
        private const val LIBRUS_MOBILE_USER_AGENT =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 LibrusMobileApp"
        private val SYNERGIA_URL = "https://synergia.librus.pl/".toHttpUrlOrNull()!!
        private val FORM_MEDIA_TYPE = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()
        private val CORE_TYPES = listOf(
            "wychowawca" to "Wychowawcy", "rodzic" to "Rodzice", "opiekun" to "Opiekunowie",
            "rada" to "Rady klasowe rodziców", "szkolna_rada" to "Szkolna rada rodziców",
            "nauczyciel" to "Nauczyciele", "bibliotekarz" to "Pracownik biblioteki",
            "admin" to "Administrator Szkoły", "sekretariat" to "Sekretariat"
        )
        private fun encodePath(value: String) = URLEncoder.encode(value, StandardCharsets.UTF_8.name())
    }
}
