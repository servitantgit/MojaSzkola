package pl.mojaszkola.app.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Establishes the separate Wiadomości session using the read-only hand-off
 * observed in Librus clients: TokenInfo/UserInfo activation, both Synergia
 * hand-off pages, and an authoritative messages-domain /api/me probe.
 *
 * A messages-domain cookie is diagnostic evidence only. A valid JSON response
 * from /api/me is the actual proof that the separate API session works.
 */
class LibrusMessagesSessionBootstrap(
    private val executor: LibrusAuthenticationExecutor,
    private val cookieJar: LibrusCookieJar,
    private val requestFactory: ProtocolRequestFactory,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    data class Result(
        val ready: Boolean,
        val diagnostic: String,
        val requiresReauthentication: Boolean = false
    )

    fun establish(): Boolean = establishWithDiagnostics().ready

    fun establishWithDiagnostics(): Result {
        val tokenInfo = execute(TOKEN_INFO_ENDPOINT_ID)
            ?: return Result(false, "messages_token_info=transport_error")
        if (tokenInfo.statusCode !in 200..299 || !isJson(tokenInfo.contentType) || tokenInfo.body.isNullOrBlank()) {
            return Result(false, "messages_token_info_status=${tokenInfo.statusCode}; content_type=${safeContentType(tokenInfo.contentType)}")
        }

        val tokenInfoObject = runCatching {
            json.parseToJsonElement(tokenInfo.body!!) as? JsonObject
        }.getOrNull() ?: return Result(false, "messages_token_info_json=invalid")
        val tokenData = tokenInfoObject["data"] as? JsonObject ?: tokenInfoObject
        val userIdentifier = (tokenData["UserIdentifier"] as? JsonPrimitive)?.content?.trim().orEmpty()
        if (!userIdentifier.matches(Regex("[A-Za-z0-9_-]{1,128}"))) {
            return Result(false, "messages_user_identifier=missing_or_invalid")
        }

        val userInfo = execute(USER_INFO_ENDPOINT_ID, mapOf("id" to userIdentifier))
            ?: return Result(false, "messages_user_info=transport_error")
        if (userInfo.statusCode !in 200..299) {
            return Result(false, "messages_user_info_status=${userInfo.statusCode}")
        }

        val wiadomosci2 = execute(WIADOMOSCI2_ENDPOINT_ID)
            ?: return Result(false, "messages_handoff_wiadomosci2=transport_error")
        val wiadomosci3 = execute(WIADOMOSCI3_ENDPOINT_ID)
            ?: return Result(false, "messages_handoff_wiadomosci3=transport_error")

        val me = execute(MESSAGES_ME_ENDPOINT_ID)
            ?: return Result(false, "messages_api_me=transport_error")
        val contentType = safeContentType(me.contentType)
        val cookiePresent = cookieJar.hasAnyCookie(MESSAGES_API_URL)
        if (me.statusCode == 401 || me.statusCode == 403) {
            return Result(
                ready = false,
                diagnostic = "messages_api_me_status=${me.statusCode}; content_type=$contentType; messages_cookie_present=$cookiePresent",
                requiresReauthentication = true
            )
        }
        if (me.statusCode !in 200..299) {
            return Result(false, "messages_api_me_status=${me.statusCode}; content_type=$contentType; messages_cookie_present=$cookiePresent")
        }
        if (!isJson(me.contentType) || me.body.isNullOrBlank()) {
            val htmlResponse = me.contentType?.contains("text/html", ignoreCase = true) == true
            return Result(
                ready = false,
                diagnostic = "messages_api_me_content_type=$contentType; messages_cookie_present=$cookiePresent",
                requiresReauthentication = htmlResponse
            )
        }
        runCatching { json.parseToJsonElement(me.body!!) as? JsonObject }.getOrNull()
            ?: return Result(false, "messages_api_me_json=invalid; content_type=$contentType")

        return Result(
            ready = true,
            diagnostic = "messages_session=ready; token_info_status=${tokenInfo.statusCode}; user_info_status=${userInfo.statusCode}; wiadomosci2_status=${wiadomosci2.statusCode}; wiadomosci3_status=${wiadomosci3.statusCode}; api_me_status=${me.statusCode}; messages_cookie_present=$cookiePresent"
        )
    }

    /** Retry the bounded hand-off once after an explicit messages API auth failure. */
    fun establishWithRecovery(reauthenticate: () -> Boolean): Result {
        val initial = establishWithDiagnostics()
        if (!initial.requiresReauthentication) return initial

        val authenticated = runCatching(reauthenticate).getOrDefault(false)
        if (!authenticated) {
            return initial.copy(diagnostic = "${initial.diagnostic}; reauthentication=failed")
        }

        val retry = establishWithDiagnostics()
        return if (retry.ready) {
            retry.copy(diagnostic = "${retry.diagnostic}; reauthentication=success")
        } else {
            retry.copy(diagnostic = "${retry.diagnostic}; reauthentication=success_retry_failed")
        }
    }

    private fun execute(endpointId: String, pathParameters: Map<String, String> = emptyMap()): LibrusAuthenticationHttpResponse? =
        runCatching {
            executor.execute(requestFactory.create(endpointId, pathParameters = pathParameters))
        }.getOrNull()

    private fun isJson(value: String?): Boolean =
        value?.substringBefore(';')?.trim()?.equals("application/json", ignoreCase = true) == true

    private fun safeContentType(value: String?): String =
        value?.substringBefore(';')?.take(80) ?: "missing"

    companion object {
        const val TOKEN_INFO_ENDPOINT_ID = "token-info"
        const val USER_INFO_ENDPOINT_ID = "messages-user-info"
        const val WIADOMOSCI2_ENDPOINT_ID = "messages-bootstrap-wiadomosci2"
        const val WIADOMOSCI3_ENDPOINT_ID = "messages-bootstrap-wiadomosci3"
        const val MESSAGES_ME_ENDPOINT_ID = "messages-session-me"
        private val MESSAGES_API_URL = "https://wiadomosci.librus.pl/api/".toHttpUrl()
    }
}
