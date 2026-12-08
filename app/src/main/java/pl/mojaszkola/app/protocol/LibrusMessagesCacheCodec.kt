package pl.mojaszkola.app.protocol

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** JSON codec for encrypted, account-scoped mailbox snapshots. */
object LibrusMessagesCacheCodec {
    private val json = Json { ignoreUnknownKeys = true }
    fun encodeSummaries(messages: List<LibrusMessageSummary>): String = json.encodeToString(messages)
    fun decodeSummaries(payload: String): List<LibrusMessageSummary> = json.decodeFromString(payload)
    fun encodeDetail(detail: LibrusMessageDetail): String = json.encodeToString(detail)
    fun decodeDetail(payload: String): LibrusMessageDetail = json.decodeFromString(payload)
}


/** Avoids repeating mailbox list/detail requests on every tab revisit. */
object LibrusMessagesCacheFreshness {
    const val MAX_AGE_MILLIS = 5 * 60 * 1000L

    fun isFresh(updatedAtEpochMillis: Long?, nowEpochMillis: Long): Boolean {
        val updatedAt = updatedAtEpochMillis ?: return false
        val age = nowEpochMillis - updatedAt
        return age in 0..MAX_AGE_MILLIS
    }
}
