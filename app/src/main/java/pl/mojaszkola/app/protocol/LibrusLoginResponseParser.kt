package pl.mojaszkola.app.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

class LibrusLoginRejectedException(message: String) : Exception(message)

data class LibrusLoginResponse(
    val destination: HttpUrl?
)

/**
 * Extracts the optional post-login destination from the observed OAuth response.
 *
 * The destination is treated as untrusted input and resolved through the same
 * HTTPS Librus allowlist used for HTTP redirects. This parser performs no I/O.
 */
class LibrusLoginResponseParser(
    private val redirectResolver: LibrusRedirectResolver = LibrusRedirectResolver()
) {
    fun parse(body: String?, location: String?): LibrusLoginResponse {
        val jsonObject = body
            ?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }

        if (jsonObject?.get("status")?.jsonPrimitive?.contentOrNull == "error") {
            val messages = jsonObject["errors"]
                ?.let { runCatching { it.jsonArray }.getOrNull() }
                ?.mapNotNull { error ->
                    runCatching {
                        val value = error.jsonObject["message"]?.jsonPrimitive?.contentOrNull
                            ?: error.jsonPrimitive.contentOrNull
                        value?.takeIf(String::isNotBlank)
                    }.getOrNull()
                }
                .orEmpty()
            throw LibrusLoginRejectedException(
                messages.joinToString("; ").ifBlank { "Librus rejected the login request" }
            )
        }

        val goTo = jsonObject?.get("goTo")
            ?.let { runCatching { it.jsonPrimitive }.getOrNull() }
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.takeIf(String::isNotBlank)

        val target = goTo ?: location?.takeIf(String::isNotBlank)
        return LibrusLoginResponse(
            destination = target?.let {
                redirectResolver.resolve(OAUTH_AUTHORIZATION_WITH_SCOPE_URL, it)
            }
        )
    }

    private companion object {
        val OAUTH_AUTHORIZATION_WITH_SCOPE_URL: HttpUrl = "https://api.librus.pl/OAuth/Authorization?client_id=46&response_type=code&scope=mydata".toHttpUrl()
    }
}
