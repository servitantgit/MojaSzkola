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
        // Match the proven WolnaSzkola activation order: refresh the Synergia OAuth
        // cookie before TokenInfo/UserInfo and the two cross-domain hand-off pages.
        // This is best-effort, as in the reference client; /api/me remains authoritative.
        val refreshToken = execute(REFRESH_TOKEN_ENDPOINT_ID)
        val refreshTrace = refreshToken?.let {
            "messages_refresh_token=${stage(it, includePath = true)}"
        } ?: "messages_refresh_token=transport_error"

        val tokenInfo = execute(TOKEN_INFO_ENDPOINT_ID)
            ?: return Result(false, "messages_token_info=transport_error; $refreshTrace")
        if (tokenInfo.statusCode !in 200..299 || !isJson(tokenInfo.contentType) || tokenInfo.body.isNullOrBlank()) {
            return Result(false, "messages_token_info=${stage(tokenInfo, includePath = true)}; $refreshTrace")
        }

        val tokenInfoObject = runCatching {
            json.parseToJsonElement(tokenInfo.body!!) as? JsonObject
        }.getOrNull() ?: return Result(false, "messages_token_info_json=invalid; $refreshTrace")
        val tokenData = tokenInfoObject["data"] as? JsonObject ?: tokenInfoObject
        val userIdentifier = (tokenData["UserIdentifier"] as? JsonPrimitive)?.content?.trim().orEmpty()
        if (!userIdentifier.matches(Regex("[A-Za-z0-9_-]{1,128}"))) {
            return Result(false, "messages_user_identifier=missing_or_invalid; $refreshTrace")
        }

        val userInfo = execute(USER_INFO_ENDPOINT_ID, mapOf("id" to userIdentifier))
            ?: return Result(false, "messages_user_info=transport_error; $refreshTrace")
        if (userInfo.statusCode !in 200..299) {
            return Result(false, "messages_user_info=${stage(userInfo)}; $refreshTrace")
        }

        val wiadomosci2 = execute(WIADOMOSCI2_ENDPOINT_ID)
            ?: return Result(false, "messages_handoff_wiadomosci2=transport_error; $refreshTrace")
        if (wiadomosci2.statusCode !in 200..299) {
            return Result(false, "messages_handoff_wiadomosci2=${stage(wiadomosci2, includePath = true)}; $refreshTrace")
        }
        val wiadomosci3 = execute(WIADOMOSCI3_ENDPOINT_ID)
            ?: return Result(false, "messages_handoff_wiadomosci3=transport_error; $refreshTrace")
        if (wiadomosci3.statusCode !in 200..299) {
            return Result(false, "messages_handoff_wiadomosci3=${stage(wiadomosci3, includePath = true)}; $refreshTrace")
        }

        val me = execute(MESSAGES_ME_ENDPOINT_ID)
            ?: return Result(false, "messages_api_me=transport_error; $refreshTrace")
        val contentType = safeContentType(me.contentType)
        val cookieNames = cookieJar.cookieNamesForRequest(MESSAGES_API_URL)
        val cookiePresent = cookieNames.isNotEmpty()
        val handoffTrace = "user_info=${stage(userInfo)}; wiadomosci2=${stage(wiadomosci2, includePath = true)}; wiadomosci3=${stage(wiadomosci3, includePath = true)}"
        val cookieTrace = "messages_cookie_names=${cookieNames.joinToString(",").ifBlank { "none" }}"
        if (me.statusCode == 401 || me.statusCode == 403) {
            return Result(
                ready = false,
                diagnostic = "messages_api_me_status=${me.statusCode}; content_type=$contentType; messages_cookie_present=$cookiePresent; $cookieTrace; $refreshTrace; $handoffTrace",
                requiresReauthentication = true
            )
        }
        if (me.statusCode !in 200..299) {
            return Result(false, "messages_api_me_status=${me.statusCode}; content_type=$contentType; messages_cookie_present=$cookiePresent; $cookieTrace; $refreshTrace; $handoffTrace")
        }
        if (!isJson(me.contentType) || me.body.isNullOrBlank()) {
            val htmlResponse = me.contentType?.contains("text/html", ignoreCase = true) == true
            return Result(
                ready = false,
                diagnostic = "messages_api_me_content_type=$contentType; messages_cookie_present=$cookiePresent; $cookieTrace; $handoffTrace",
                requiresReauthentication = htmlResponse
            )
        }
        runCatching { json.parseToJsonElement(me.body!!) as? JsonObject }.getOrNull()
            ?: return Result(false, "messages_api_me_json=invalid; content_type=$contentType; $refreshTrace")

        return Result(
            ready = true,
            diagnostic = "messages_session=ready; token_info=${stage(tokenInfo, includePath = true)}; $handoffTrace; api_me_status=${me.statusCode}; messages_cookie_present=$cookiePresent; $cookieTrace; $refreshTrace"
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
        if (retry.ready) {
            return retry.copy(diagnostic = "${retry.diagnostic}; reauthentication=success")
        }
        if (!retry.requiresReauthentication) {
            return retry.copy(diagnostic = "${retry.diagnostic}; reauthentication=success_retry_failed")
        }

        val tokenRecovery = establishWithAutoLoginToken()
        return if (tokenRecovery.ready) {
            tokenRecovery.copy(diagnostic = "${tokenRecovery.diagnostic}; reauthentication=success; auto_login_token=success")
        } else {
            tokenRecovery.copy(diagnostic = "${tokenRecovery.diagnostic}; reauthentication=success_retry_failed; auto_login_token=failed")
        }
    }


    /**
     * Alternative read-only activation path observed in a parallel Librus client.
     * It is attempted only after the normal hand-off and one fresh OAuth login
     * still leave the messages API unauthorized.
     */
    private fun establishWithAutoLoginToken(): Result {
        val tokenResponse = execute(AUTO_LOGIN_TOKEN_ENDPOINT_ID)
            ?: return Result(false, "messages_auto_login_token=transport_error")
        if (tokenResponse.statusCode !in 200..299 || !isJson(tokenResponse.contentType) || tokenResponse.body.isNullOrBlank()) {
            return Result(false, "messages_auto_login_token=${stage(tokenResponse, includePath = true)}")
        }
        val payload = runCatching { json.parseToJsonElement(tokenResponse.body!!) as? JsonObject }.getOrNull()
            ?: return Result(false, "messages_auto_login_token_json=invalid")
        val data = payload["data"] as? JsonObject ?: payload
        val nested = data["AutoLoginToken"] as? JsonObject
        val token = sequenceOf(
            data["Token"] as? JsonPrimitive,
            (data["AutoLoginToken"] as? JsonPrimitive),
            nested?.get("Token") as? JsonPrimitive,
            nested?.get("token") as? JsonPrimitive
        ).filterNotNull().map { it.content.trim() }.firstOrNull {
            it.length in 1..2048 && it.matches(Regex("[A-Za-z0-9._~+/=-]+"))
        } ?: return Result(false, "messages_auto_login_token=missing_or_invalid")

        val login = execute(MESSAGES_LOGIN_TOKEN_ENDPOINT_ID, mapOf("token" to token))
            ?: return Result(false, "messages_login_token=transport_error")
        if (login.statusCode !in 200..299) {
            return Result(false, "messages_login_token=${stage(login)}")
        }
        val copiedCookieNames = cookieJar.copyCookiesToHost(
            SYNERGIA_ROOT_URL,
            MESSAGES_ROOT_URL,
            HANDOFF_COOKIE_NAMES
        )

        val inboxPage = execute(MESSAGES_INBOX_PAGE_ENDPOINT_ID)
            ?: return Result(false, "messages_inbox_page=transport_error")
        if (inboxPage.statusCode !in 200..299) {
            return Result(false, "messages_inbox_page=${stage(inboxPage, includePath = true)}")
        }

        val me = execute(MESSAGES_ME_ENDPOINT_ID)
            ?: return Result(false, "messages_api_me=transport_error")
        val cookieNames = cookieJar.cookieNamesForRequest(MESSAGES_API_URL)
        val cookieTrace = "messages_cookie_names=${cookieNames.joinToString(",").ifBlank { "none"}}; messages_handoff_copied_cookie_names=${copiedCookieNames.joinToString(",").ifBlank { "none" }}"
        if (me.statusCode !in 200..299 || !isJson(me.contentType) || me.body.isNullOrBlank()) {
            return Result(
                ready = false,
                diagnostic = "messages_api_me_status=${me.statusCode}; content_type=${safeContentType(me.contentType)}; messages_cookie_present=${cookieNames.isNotEmpty()}; $cookieTrace; auto_login_token_status=${tokenResponse.statusCode}; messages_login_status=${login.statusCode}; messages_inbox_page_status=${inboxPage.statusCode}",
                requiresReauthentication = me.statusCode == 401 || me.statusCode == 403
            )
        }
        runCatching { json.parseToJsonElement(me.body!!) as? JsonObject }.getOrNull()
            ?: return Result(false, "messages_api_me_json=invalid; auto_login_token_status=${tokenResponse.statusCode}; messages_login_status=${login.statusCode}; messages_inbox_page_status=${inboxPage.statusCode}")

        return Result(
            ready = true,
            diagnostic = "messages_session=ready; auto_login_token_status=${tokenResponse.statusCode}; messages_login=${stage(login)}; messages_inbox_page=${stage(inboxPage, includePath = true)}; api_me_status=${me.statusCode}; messages_cookie_present=${cookieNames.isNotEmpty()}; $cookieTrace"
        )
    }

    private fun execute(endpointId: String, pathParameters: Map<String, String> = emptyMap()): LibrusAuthenticationHttpResponse? =
        runCatching {
            val request = requestFactory.create(endpointId, pathParameters = pathParameters)
            val prepared = if (endpointId == MESSAGES_LOGIN_TOKEN_ENDPOINT_ID || endpointId == MESSAGES_INBOX_PAGE_ENDPOINT_ID) {
                request.newBuilder().header("Accept", "text/html,application/xhtml+xml").build()
            } else request
            executor.execute(prepared)
        }.getOrNull()

    private fun isJson(value: String?): Boolean =
        value?.substringBefore(';')?.trim()?.equals("application/json", ignoreCase = true) == true

    private fun safeContentType(value: String?): String =
        value?.substringBefore(';')?.take(80) ?: "missing"

    /** Emits only status, media type, and an allowlisted final host/path. Never emits query strings or bodies. */
    private fun stage(response: LibrusAuthenticationHttpResponse, includePath: Boolean = false): String {
        val endpoint = if (includePath) {
            val path = response.finalUrl.encodedPath
            val safePath = path.takeIf { it in SAFE_DIAGNOSTIC_PATHS } ?: "/<redacted>"
            "${response.finalUrl.host}$safePath"
        } else {
            response.finalUrl.host
        }
        return "status=${response.statusCode},content_type=${safeContentType(response.contentType)},final_endpoint=$endpoint"
    }

    companion object {
        const val REFRESH_TOKEN_ENDPOINT_ID = "messages-refresh-token"
        const val TOKEN_INFO_ENDPOINT_ID = "token-info"
        const val USER_INFO_ENDPOINT_ID = "messages-user-info"
        const val WIADOMOSCI2_ENDPOINT_ID = "messages-bootstrap-wiadomosci2"
        const val WIADOMOSCI3_ENDPOINT_ID = "messages-bootstrap-wiadomosci3"
        const val MESSAGES_ME_ENDPOINT_ID = "messages-session-me"
        const val AUTO_LOGIN_TOKEN_ENDPOINT_ID = "messages-auto-login-token"
        const val MESSAGES_LOGIN_TOKEN_ENDPOINT_ID = "messages-login-token"
        const val MESSAGES_INBOX_PAGE_ENDPOINT_ID = "messages-inbox-page"
        private val MESSAGES_API_URL = "https://wiadomosci.librus.pl/api/".toHttpUrl()
        private val SYNERGIA_ROOT_URL = "https://synergia.librus.pl/".toHttpUrl()
        private val MESSAGES_ROOT_URL = "https://wiadomosci.librus.pl/".toHttpUrl()
        private val HANDOFF_COOKIE_NAMES = setOf("DZIENNIKSID", "SDZIENNIKSID", "oauth_token", "DeviceCookie")
        private val SAFE_DIAGNOSTIC_PATHS = setOf(
            "/gateway/api/2.0/Auth/TokenInfo/",
            "/wiadomosci2",
            "/wiadomosci3",
            "/nowy/inbox"
        )
    }
}
