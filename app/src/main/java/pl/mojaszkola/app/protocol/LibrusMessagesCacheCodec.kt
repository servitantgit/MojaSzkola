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


/** One freshness interval shared by dashboard AutoSync and mailbox lists/details. */
object LibrusAutoSyncFreshness {
    const val MAX_AGE_MILLIS = 30 * 60 * 1000L

    /** Missing, future-dated, or at-least-30-minute-old sync timestamps are due. */
    fun isDue(lastSuccessfulSyncAtEpochMillis: Long?, nowEpochMillis: Long): Boolean {
        val lastSuccessfulSyncAt = lastSuccessfulSyncAtEpochMillis ?: return true
        val age = nowEpochMillis - lastSuccessfulSyncAt
        return age < 0 || age >= MAX_AGE_MILLIS
    }

    fun isFresh(lastSuccessfulSyncAtEpochMillis: Long?, nowEpochMillis: Long): Boolean =
        !isDue(lastSuccessfulSyncAtEpochMillis, nowEpochMillis)
}

/** Avoids repeating mailbox list/detail requests on every tab revisit. */
object LibrusMessagesCacheFreshness {
    const val MAX_AGE_MILLIS = LibrusAutoSyncFreshness.MAX_AGE_MILLIS

    fun isFresh(updatedAtEpochMillis: Long?, nowEpochMillis: Long): Boolean =
        LibrusAutoSyncFreshness.isFresh(updatedAtEpochMillis, nowEpochMillis)
}
