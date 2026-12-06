package pl.mojaszkola.app.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Performs best-effort Synergia preparation for the separate Wiadomości domain.
 * The actual inbox or sent API response, not a preliminary /api/me probe,
 * determines whether the messages session is authenticated.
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
        val requiresReauthentication: Boolean = false,
        val apiResult: LibrusMessagesResult? = null,
        val selectedApiRoot: String? = null
    )

    fun establish(): Boolean = establishWithDiagnostics().ready

    fun establishWithDiagnostics(selectedApiRoot: String? = null): Result =
        establishWithDiagnosticsUsingRoot(resolveApiRoot(selectedApiRoot))

    private fun establishWithDiagnosticsUsingRoot(selectedApiRoot: ApiRootProbe?): Result {
        // Match WolnaSzkola: Synergia activation and HTML page visits are
        // best-effort preparation, not proof or a gate for messages API auth.
        val apiRoot = selectedApiRoot ?: resolveApiRoot()
        val refresh = execute(REFRESH_TOKEN_ENDPOINT_ID)
        storeRefreshedOauthToken(refresh)
        val tokenInfo = apiRoot?.let { execute(it.tokenInfoEndpointId) }
        val tokenData = tokenInfo?.body?.let { body ->
            runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        }
        val tokenObject = tokenData?.get("data") as? JsonObject ?: tokenData
        val userIdentifier = (tokenObject?.get("UserIdentifier") as? JsonPrimitive)?.content?.trim().orEmpty()
        val userInfo = if (apiRoot != null && userIdentifier.matches(Regex("[A-Za-z0-9_-]{1,128}"))) {
            execute(apiRoot.userInfoEndpointId, mapOf("id" to userIdentifier))
        } else null

        val wiadomosci2 = execute(WIADOMOSCI2_ENDPOINT_ID)
        val wiadomosci3 = execute(WIADOMOSCI3_ENDPOINT_ID)
        // Do not copy Synergia cookies during ordinary bootstrap. WolnaSzkola
        // copies them to the messages host only after a successful AutoLoginToken
        // hand-off; an early copy can overwrite cookies created by the messages host.
        val cookieNames = cookieJar.cookieNamesForRequest(MESSAGES_API_URL)
        val cookieTrace = "messages_cookie_names=${cookieNames.joinToString(",").ifBlank { "none" }}"
        val trace = listOfNotNull(
            refresh?.let { "messages_refresh_token=${stage(it, includePath = true)}" },
            apiRoot?.let { "messages_api_root=${it.label}" },
            tokenInfo?.let { "token_info=${stage(it, includePath = true)}" },
            userInfo?.let { "user_info=${stage(it)}" },
            handoffTrace("wiadomosci2", wiadomosci2),
            handoffTrace("wiadomosci3", wiadomosci3)
        ).joinToString("; ")
        // Only the real inbox/sent request can validate the messages session.
        return Result(
            ready = true,
            diagnostic = "messages_handoff=attempted; messages_cookie_present=${cookieNames.isNotEmpty()}; $cookieTrace; $trace",
            selectedApiRoot = apiRoot?.label
        )
    }

    private fun handoffTrace(name: String, response: LibrusAuthenticationHttpResponse?): String? =
        response?.let { "$name=${stage(it, includePath = true)}" }

    /**
     * Runs the two recovery stages used by the working client. A hand-off is
     * not considered successful until the caller's real inbox/sent API request
     * returns valid JSON successfully.
     */
    fun recoverAfterApiUnauthorized(
        reauthenticate: () -> Boolean,
        validateInbox: (selectedApiRoot: String?) -> LibrusMessagesResult,
        selectedApiRoot: String? = null
    ): Result {
        // Keep the API root selected by the initial successful bootstrap. The
        // reference client retains apiRoot from login; probing /Me again here can
        // silently switch from the working gateway to api-v2/api-v3 on an idle session.
        val tokenRecovery = establishWithAutoLoginToken(selectedApiRoot, reauthenticate)
        if (tokenRecovery.ready) {
            val firstResult = runCatching { validateInbox(tokenRecovery.selectedApiRoot ?: selectedApiRoot) }.getOrNull()
            if (firstResult.isLiveMailboxSuccess()) {
                return tokenRecovery.copy(
                    ready = true,
                    diagnostic = "${tokenRecovery.diagnostic}; auto_login_token=success; inbox_retry=success",
                    apiResult = firstResult
                )
            }
            // Only a repeated authentication failure justifies a password re-login.
            // Transport, server, or malformed-response failures are not session expiry.
            val notLiveSuccess = firstResult is LibrusMessagesResult.Success && !firstResult.isLiveMailboxSuccess()
            if (firstResult != LibrusMessagesResult.Unauthorized && !notLiveSuccess) {
                return tokenRecovery.copy(
                    ready = false,
                    diagnostic = "${tokenRecovery.diagnostic}; inbox_retry=not_authenticated_or_unavailable",
                    apiResult = firstResult
                )
            }
        }

        val authenticated = runCatching(reauthenticate).getOrDefault(false)
        if (!authenticated) {
            return tokenRecovery.copy(
                ready = false,
                diagnostic = "${tokenRecovery.diagnostic}; full_reauthentication=failed"
            )
        }

        // Full Synergia re-login is attempt 1. Re-run the normal bootstrap
        // (refresh + activation + hand-off pages), then validate the real API.
        val retry = establishWithDiagnostics()
        if (!retry.ready) {
            return retry.copy(
                ready = false,
                diagnostic = "${retry.diagnostic}; recovery_stage=full_reauthentication; inbox_retry=handoff_failed"
            )
        }
        val secondResult = runCatching { validateInbox(retry.selectedApiRoot ?: tokenRecovery.selectedApiRoot ?: selectedApiRoot) }.getOrNull()
        val inboxReady = secondResult.isLiveMailboxSuccess()
        return retry.copy(
            ready = inboxReady,
            diagnostic = "${tokenRecovery.diagnostic}; first_inbox_retry=unauthorized; ${retry.diagnostic}; recovery_stage=full_reauthentication; inbox_retry=${if (inboxReady) "success" else "failed"}",
            apiResult = secondResult
        )
    }

    private fun LibrusMessagesResult?.isLiveMailboxSuccess(): Boolean =
        this is LibrusMessagesResult.Success &&
            !fromCache &&
            !diagnostic.orEmpty().contains("source=synergia")


    /**
     * Reproduces the working client's first recovery stage after a lost
     * Wiadomości session: AutoLoginToken, cross-host cookie hand-off, inbox visit,
     * and then the regular bootstrap sequence.
     */
    private fun establishWithAutoLoginToken(
        selectedApiRoot: String?,
        reauthenticate: () -> Boolean
    ): Result {
        // WolnaSzkola keeps the root selected during login and uses it directly
        // for AutoLoginToken. Do not re-probe /Me during recovery: an idle
        // session can make a different API root appear first and return 401.
        val apiRoot = resolveApiRoot(selectedApiRoot)
            ?: return Result(false, "messages_auto_login_token=no_usable_api_root")
        storeRefreshedOauthToken(execute(REFRESH_TOKEN_ENDPOINT_ID))

        // Best-effort like the reference client: a failed or missing step is recorded
        // but never stops the hand-off. Only the real inbox/sent API call decides success.
        // WolnaSzkola's apiJson retries an AutoLoginToken 401 after re-login.
        // Keep the selected root for the first retry; after re-authentication,
        // select the active root again just as loginNumericOAuth does.
        var activeApiRoot = apiRoot
        var resolvedTokenResponse = execute(activeApiRoot.autoLoginTokenEndpointId)
        for (attempt in 0 until 2) {
            if (resolvedTokenResponse?.statusCode != 401) break
            if (!runCatching(reauthenticate).getOrDefault(false)) break
            activeApiRoot = resolveApiRoot()?.takeIf { it.label.isNotBlank() } ?: activeApiRoot
            resolvedTokenResponse = execute(activeApiRoot.autoLoginTokenEndpointId)
        }
        val tokenRoot = activeApiRoot.label
        val token = resolvedTokenResponse
            ?.takeIf { it.statusCode in 200..299 }
            ?.body
            ?.let(::extractAutoLoginToken)
        val login = token?.let { execute(MESSAGES_LOGIN_TOKEN_ENDPOINT_ID, mapOf("token" to it)) }

        // copyHost semantics: transfer every unexpired cookie visible to
        // Synergia, including cookiesession1 and any future session cookies.
        val synergiaCookieNames = cookieJar.cookieNamesForHost(SYNERGIA_ROOT_URL)
        val copiedCookieNames = cookieJar.copyCookiesToHost(
            SYNERGIA_ROOT_URL,
            MESSAGES_ROOT_URL,
            synergiaCookieNames
        )

        // The reference opens the inbox and then repeats the Synergia hand-off.
        val inboxPage = execute(MESSAGES_INBOX_PAGE_ENDPOINT_ID)

        val retry = establishWithDiagnosticsUsingRoot(activeApiRoot)
        val cookieNames = cookieJar.cookieNamesForRequest(MESSAGES_API_URL)
        val cookieTrace = "messages_cookie_names=${cookieNames.joinToString(",").ifBlank { "none"}}; messages_handoff_copied_cookie_names=${copiedCookieNames.joinToString(",").ifBlank { "none" }}"
        return retry.copy(
            diagnostic = "${retry.diagnostic}; auto_login_token_status=${resolvedTokenResponse?.statusCode ?: "transport_error"}; " +
                "messages_auto_login_token=${if (token != null) "present" else "missing"}; messages_auto_login_token_root=$tokenRoot; " +
                "messages_login=${login?.let { stage(it) } ?: "skipped_or_transport_error"}; " +
                "messages_inbox_page=${inboxPage?.let { stage(it, includePath = true) } ?: "transport_error"}; $cookieTrace"
        )
    }

    /** Mirrors the reference refreshOauth: keep a body-provided oauth_token regardless of status. Never logged. */
    private fun storeRefreshedOauthToken(refresh: LibrusAuthenticationHttpResponse?) {
        val refreshToken = refresh?.body?.let(::extractOauthToken)
        if (refreshToken.isNullOrBlank()) return
        runCatching {
            cookieJar.saveFromResponse(
                SYNERGIA_ROOT_URL,
                listOf(
                    okhttp3.Cookie.Builder()
                        .name("oauth_token")
                        .value(refreshToken)
                        .hostOnlyDomain("synergia.librus.pl")
                        .path("/")
                        .secure()
                        .httpOnly()
                        .build()
                )
            )
        }
    }

    private data class ApiRootProbe(
        val label: String,
        val meEndpointId: String,
        val tokenInfoEndpointId: String,
        val userInfoEndpointId: String,
        val autoLoginTokenEndpointId: String
    )

    /**
     * Selects the first API root with a valid /Me response in the same order as
     * WolnaSzkola loginNumericOAuth. All subsequent activation calls use this root.
     */
    private fun resolveApiRoot(preferredApiRoot: String? = null): ApiRootProbe? {
        val probes = listOf(
            ApiRootProbe("gateway", API_ROOT_GATEWAY_ME_ENDPOINT_ID, TOKEN_INFO_ENDPOINT_ID,
                USER_INFO_ENDPOINT_ID, AUTO_LOGIN_TOKEN_ENDPOINT_ID),
            ApiRootProbe("api-v2", API_ROOT_V2_ME_ENDPOINT_ID, TOKEN_INFO_API_V2_ENDPOINT_ID,
                USER_INFO_API_V2_ENDPOINT_ID, AUTO_LOGIN_TOKEN_API_V2_ENDPOINT_ID),
            ApiRootProbe("api-v3", API_ROOT_V3_ME_ENDPOINT_ID, TOKEN_INFO_API_V3_ENDPOINT_ID,
                USER_INFO_API_V3_ENDPOINT_ID, AUTO_LOGIN_TOKEN_API_V3_ENDPOINT_ID)
        )
        // The preferred root was already validated during the initial bootstrap.
        // Retain it for token hand-off exactly as the reference client retains apiRoot.
        probes.firstOrNull { it.label == preferredApiRoot }?.let { return it }
        return probes.firstOrNull { probe ->
            val me = execute(probe.meEndpointId)
            me != null && me.statusCode in 200..299 && !me.body.isNullOrBlank() &&
                runCatching { json.parseToJsonElement(me.body!!) }.isSuccess
        }
    }

    private fun extractAutoLoginToken(body: String?): String? {
        if (body.isNullOrBlank()) return null
        val payload = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val data = payload["data"] as? JsonObject ?: payload
        val nested = data["AutoLoginToken"] as? JsonObject
        return sequenceOf(
            data["Token"] as? JsonPrimitive,
            data["AutoLoginToken"] as? JsonPrimitive,
            nested?.get("Token") as? JsonPrimitive,
            nested?.get("token") as? JsonPrimitive
        ).filterNotNull().map { it.content.trim() }.firstOrNull {
            it.length in 1..2048 && it.matches(Regex("[A-Za-z0-9._~+/=-]+"))
        }
    }

    private fun execute(endpointId: String, pathParameters: Map<String, String> = emptyMap()): LibrusAuthenticationHttpResponse? =
        runCatching {
            val request = requestFactory.create(endpointId, pathParameters = pathParameters)
            val accept = when (endpointId) {
                REFRESH_TOKEN_ENDPOINT_ID -> "application/json, text/html, */*"
                WIADOMOSCI2_ENDPOINT_ID, WIADOMOSCI3_ENDPOINT_ID,
                MESSAGES_LOGIN_TOKEN_ENDPOINT_ID, MESSAGES_INBOX_PAGE_ENDPOINT_ID ->
                    "text/html,application/xhtml+xml"
                else -> null
            }
            val prepared = accept?.let { request.newBuilder().header("Accept", it).build() } ?: request
            executor.execute(prepared)
        }.getOrNull()

    private fun extractOauthToken(body: String?): String? {
        if (body.isNullOrBlank()) return null
        val token = OAUTH_TOKEN_PATTERN.find(body)?.groupValues?.getOrNull(1)?.trim()
            ?: return null
        return token.takeIf { it.length in 1..4096 && it.none(Char::isWhitespace) }
    }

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
        const val TOKEN_INFO_API_V2_ENDPOINT_ID = "messages-token-info-api-v2"
        const val USER_INFO_API_V2_ENDPOINT_ID = "messages-user-info-api-v2"
        const val TOKEN_INFO_API_V3_ENDPOINT_ID = "messages-token-info-api-v3"
        const val USER_INFO_API_V3_ENDPOINT_ID = "messages-user-info-api-v3"
        const val WIADOMOSCI2_ENDPOINT_ID = "messages-bootstrap-wiadomosci2"
        const val WIADOMOSCI3_ENDPOINT_ID = "messages-bootstrap-wiadomosci3"
        const val MESSAGES_ME_ENDPOINT_ID = "messages-session-me"
        const val API_ROOT_GATEWAY_ME_ENDPOINT_ID = "messages-api-root-gateway-me"
        const val API_ROOT_V2_ME_ENDPOINT_ID = "messages-api-root-v2-me"
        const val API_ROOT_V3_ME_ENDPOINT_ID = "messages-api-root-v3-me"
        const val AUTO_LOGIN_TOKEN_ENDPOINT_ID = "messages-auto-login-token"
        const val AUTO_LOGIN_TOKEN_API_V2_ENDPOINT_ID = "messages-auto-login-token-api-v2"
        const val AUTO_LOGIN_TOKEN_API_V3_ENDPOINT_ID = "messages-auto-login-token-api-v3"
        const val MESSAGES_LOGIN_TOKEN_ENDPOINT_ID = "messages-login-token"
        const val MESSAGES_INBOX_PAGE_ENDPOINT_ID = "messages-inbox-page"
        private val MESSAGES_API_URL = "https://wiadomosci.librus.pl/api/".toHttpUrl()
        private val SYNERGIA_ROOT_URL = "https://synergia.librus.pl/".toHttpUrl()
        private val MESSAGES_ROOT_URL = "https://wiadomosci.librus.pl/".toHttpUrl()
        private val OAUTH_TOKEN_PATTERN = Regex("""oauth_token["']?\s*[:=]\s*["']([^"']+)""", RegexOption.IGNORE_CASE)
        private val SAFE_DIAGNOSTIC_PATHS = setOf(
            "/gateway/api/2.0/Auth/TokenInfo/",
            "/wiadomosci2",
            "/wiadomosci3",
            "/nowy/inbox"
        )
    }
}
