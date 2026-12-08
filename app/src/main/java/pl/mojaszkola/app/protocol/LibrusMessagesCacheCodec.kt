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
