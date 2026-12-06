package pl.mojaszkola.app.protocol

import android.util.Log
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Єдиний вмикач діагностики поштового модуля. Вимикається одним рядком:
 * MAILBOX_DIAGNOSTICS_ENABLED = false.
 */
internal const val MAILBOX_DIAGNOSTICS_ENABLED = true

internal data class LibrusHttpExchangeDiagnostic(
    val requestHost: String,
    val requestPath: String,
    val statusCode: Int,
    val location: String?,
    val requestCookies: List<LibrusCookieMetadata>,
    val responseCookieNames: Set<String>,
    val bodyLengthBytes: Long?
)

internal interface LibrusMailboxDiagnostics {
    fun logMailboxResponse(path: String, statusCode: Int, bodyLengthChars: Int, outcome: String)
    fun logEvent(event: String, outcome: String)
    fun logCookieHandoff(sourceCookieNames: Set<String>, copiedCookies: List<LibrusCookieMetadata>)
    fun logTransportFailure(host: String, path: String, failureType: String)
}

internal object NoOpLibrusMailboxDiagnostics : LibrusMailboxDiagnostics {
    override fun logMailboxResponse(path: String, statusCode: Int, bodyLengthChars: Int, outcome: String) = Unit
    override fun logEvent(event: String, outcome: String) = Unit
    override fun logCookieHandoff(sourceCookieNames: Set<String>, copiedCookies: List<LibrusCookieMetadata>) = Unit
    override fun logTransportFailure(host: String, path: String, failureType: String) = Unit
}

internal object LibrusMailboxDebugLogger : LibrusMailboxDiagnostics {
    private const val TAG = "LibrusMailbox"
    private val safePathSegments = setOf(
        "2.0", "3.0", "api", "Auth", "AutoLoginToken", "Authorization", "Classes",
        "gateway", "inbox", "login", "logowanie", "loguj", "Me", "Messages", "messages", "nowy", "OAuth",
        "outbox", "portalRodzina", "refreshToken", "sent", "synergia",
        "TokenInfo", "UserInfo", "wiadomosci", "wiadomosci2", "wiadomosci3"
    )

    fun logExchange(diagnostic: LibrusHttpExchangeDiagnostic) {
        if (!MAILBOX_DIAGNOSTICS_ENABLED) return

        val location = diagnostic.location?.let(::safeLocation) ?: "none"
        val line = "http host=${diagnostic.requestHost} path=${safePath(diagnostic.requestPath)} " +
            "status=${diagnostic.statusCode} location=$location " +
            "requestCookieCount=${diagnostic.requestCookies.size} " +
            "requestCookieNames=${diagnostic.requestCookies.map { it.name }.distinct().sorted().joinToString(",")} " +
            "requestCookies=${formatCookies(diagnostic.requestCookies)} " +
            "responseCookieCount=${diagnostic.responseCookieNames.size} " +
            "responseCookieNames=${diagnostic.responseCookieNames.sorted().joinToString(",")} " +
            "bodyLengthBytes=${diagnostic.bodyLengthBytes ?: "unknown"}"
        Log.d(TAG, line)
        LibrusMailboxRingBuffer.add(line)
    }

    override fun logMailboxResponse(path: String, statusCode: Int, bodyLengthChars: Int, outcome: String) {
        if (!MAILBOX_DIAGNOSTICS_ENABLED) return
        val line = "mailbox path=${safePath(path)} status=$statusCode bodyLengthChars=$bodyLengthChars outcome=$outcome"
        Log.d(TAG, line)
        LibrusMailboxRingBuffer.add(line)
    }

    override fun logEvent(event: String, outcome: String) {
        if (!MAILBOX_DIAGNOSTICS_ENABLED) return
        val line = "$event outcome=$outcome"
        Log.d(TAG, line)
        LibrusMailboxRingBuffer.add(line)
    }

    override fun logCookieHandoff(
        sourceCookieNames: Set<String>,
        copiedCookies: List<LibrusCookieMetadata>
    ) {
        if (!MAILBOX_DIAGNOSTICS_ENABLED) return
        val line = "cookie-handoff sourceCount=${sourceCookieNames.size} " +
            "sourceNames=${sourceCookieNames.sorted().joinToString(",")} " +
            "copiedCount=${copiedCookies.size} copiedCookies=${formatCookies(copiedCookies)}"
        Log.d(TAG, line)
        LibrusMailboxRingBuffer.add(line)
    }

    override fun logTransportFailure(host: String, path: String, failureType: String) {
        if (!MAILBOX_DIAGNOSTICS_ENABLED) return
        val line = "http host=$host path=${safePath(path)} failureType=$failureType"
        Log.d(TAG, line)
        LibrusMailboxRingBuffer.add(line)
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

    private fun formatCookies(cookies: List<LibrusCookieMetadata>): String =
        cookies.sortedWith(compareBy({ it.name }, { it.path }, { it.secure }))
            .joinToString(",") {
                "${it.name}(path=${safeCookiePath(it.path)},secure=${it.secure})"
            }
            .ifEmpty { "none" }

    private fun safeCookiePath(path: String): String {
        if (path == "/") return path
        val segments = path.split('/').filter(String::isNotEmpty)
        return if (segments.isNotEmpty() && segments.all { it in safePathSegments }) {
            path
        } else {
            "/{redacted}"
        }
    }
}
