package pl.mojaszkola.app.protocol

import android.util.Log
import pl.mojaszkola.app.BuildConfig
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class LibrusHttpExchangeDiagnostic(
    val requestHost: String,
    val requestPath: String,
    val statusCode: Int,
    val location: String?,
    val requestCookieNames: Set<String>,
    val responseCookieNames: Set<String>,
    val bodyLengthBytes: Long?
)

internal object LibrusMailboxDebugLogger {
    private const val TAG = "LibrusMailbox"
    private val safePathSegments = setOf(
        "2.0", "3.0", "api", "Auth", "AutoLoginToken", "Authorization", "Classes",
        "gateway", "inbox", "login", "logowanie", "loguj", "Messages", "messages", "nowy", "OAuth",
        "outbox", "portalRodzina", "refreshToken", "sent", "synergia",
        "TokenInfo", "UserInfo", "wiadomosci", "wiadomosci2", "wiadomosci3"
    )

    fun logExchange(diagnostic: LibrusHttpExchangeDiagnostic) {
        if (!BuildConfig.DEBUG) return

        val location = diagnostic.location?.let(::safeLocation) ?: "none"
        Log.d(
            TAG,
            "http host=${diagnostic.requestHost} path=${safePath(diagnostic.requestPath)} " +
                "status=${diagnostic.statusCode} location=$location " +
                "requestCookieCount=${diagnostic.requestCookieNames.size} " +
                "requestCookieNames=${diagnostic.requestCookieNames.sorted().joinToString(",")} " +
                "responseCookieCount=${diagnostic.responseCookieNames.size} " +
                "responseCookieNames=${diagnostic.responseCookieNames.sorted().joinToString(",")} " +
                "bodyLengthBytes=${diagnostic.bodyLengthBytes ?: "unknown"}"
        )
    }

    fun logMailboxResponse(path: String, statusCode: Int, bodyLengthChars: Int, outcome: String) {
        if (!BuildConfig.DEBUG) return
        Log.d(
            TAG,
            "mailbox path=${safePath(path)} status=$statusCode bodyLengthChars=$bodyLengthChars outcome=$outcome"
        )
    }

    fun logEvent(event: String, outcome: String) {
        if (!BuildConfig.DEBUG) return
        Log.d(TAG, "$event outcome=$outcome")
    }

    fun logTransportFailure(host: String, path: String, failureType: String) {
        if (!BuildConfig.DEBUG) return
        Log.d(TAG, "http host=$host path=${safePath(path)} failureType=$failureType")
    }

    private fun safeLocation(location: String): String {
        val parsed = location.toHttpUrlOrNull()
        if (parsed == null) return "unparseable"
        return "${parsed.host}${safePath(parsed.encodedPath)}"
    }

    private fun safePath(path: String): String {
        val segments = path.split('/').filter(String::isNotEmpty)
        val safeSegments = segments.mapIndexed { index, segment ->
            when {
                segment == "loguj" -> segment
                index > 0 && segments[index - 1] == "loguj" -> "{token}"
                segment == "UserInfo" -> segment
                index > 0 && segments[index - 1] == "UserInfo" -> "{identifier}"
                segment in safePathSegments -> segment
                segment.matches(Regex("\\d+")) -> "{id}"
                else -> "{segment}"
            }
        }
        return if (safeSegments.isEmpty()) "/" else "/${safeSegments.joinToString("/")}"
    }
}
