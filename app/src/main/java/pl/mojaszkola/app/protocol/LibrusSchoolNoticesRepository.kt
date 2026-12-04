package pl.mojaszkola.app.protocol

import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class LibrusSchoolNotice(
    val id: String,
    val subject: String,
    val content: String,
    val creationDate: String = "",
    val startDate: String = "",
    val endDate: String = "",
    val wasRead: Boolean = false
)

sealed interface LibrusSchoolNoticesResult {
    data class Success(val notices: List<LibrusSchoolNotice>, val fromCache: Boolean = false) : LibrusSchoolNoticesResult
    data object Unauthorized : LibrusSchoolNoticesResult
    data object Forbidden : LibrusSchoolNoticesResult
    data object Unavailable : LibrusSchoolNoticesResult
    data object Unknown : LibrusSchoolNoticesResult
}

interface LibrusSchoolNoticesCache {
    fun read(): List<LibrusSchoolNotice>?
    fun write(notices: List<LibrusSchoolNotice>)
}

/** Read-only reader for the Synergia SchoolNotices feed. */
class LibrusSchoolNoticesRepository(
    private val requestFactory: ProtocolRequestFactory,
    private val executor: LibrusAuthenticationExecutor,
    private val cache: LibrusSchoolNoticesCache,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    fun load(): LibrusSchoolNoticesResult {
        val request = runCatching { requestFactory.create(ENDPOINT_ID) }.getOrNull()
            ?: return LibrusSchoolNoticesResult.Unknown
        val response = try {
            executor.execute(request)
        } catch (_: IOException) {
            return cachedOrUnavailable()
        }
        return when {
            response.statusCode == 401 -> LibrusSchoolNoticesResult.Unauthorized
            response.statusCode == 403 -> LibrusSchoolNoticesResult.Forbidden
            response.statusCode in 500..599 -> cachedOrUnavailable()
            response.statusCode !in 200..299 -> LibrusSchoolNoticesResult.Unknown
            !isJson(response.contentType) || response.body.isNullOrBlank() -> LibrusSchoolNoticesResult.Unknown
            else -> parse(response.body!!)
        }
    }

    private fun parse(body: String): LibrusSchoolNoticesResult {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull()
            ?: return LibrusSchoolNoticesResult.Unknown
        val collection = extractCollection(root) ?: return LibrusSchoolNoticesResult.Unknown
        val notices = collection.mapNotNull(::parseNotice)
        if (collection.isNotEmpty() && notices.isEmpty()) return LibrusSchoolNoticesResult.Unknown
        runCatching { cache.write(notices) }
        return LibrusSchoolNoticesResult.Success(notices)
    }

    private fun extractCollection(root: JsonElement): List<JsonElement>? {
        if (root is JsonArray) return root.toList()
        val obj = root as? JsonObject ?: return null
        val source = obj["SchoolNotices"] ?: (obj["Resources"] as? JsonObject)?.get("SchoolNotices")
        return when (source) {
            is JsonArray -> source.toList()
            is JsonObject -> source.values.toList()
            else -> null
        }
    }

    private fun parseNotice(element: JsonElement): LibrusSchoolNotice? {
        val item = element as? JsonObject ?: return null
        val id = item.string("Id")
        if (id.isBlank()) return null
        return LibrusSchoolNotice(
            id = id,
            subject = item.string("Subject"),
            content = item.string("Content"),
            creationDate = item.string("CreationDate"),
            startDate = item.string("StartDate"),
            endDate = item.string("EndDate"),
            wasRead = item.boolean("WasRead")
        )
    }

    private fun cachedOrUnavailable(): LibrusSchoolNoticesResult =
        runCatching { cache.read() }.getOrNull()?.let { LibrusSchoolNoticesResult.Success(it, true) }
            ?: LibrusSchoolNoticesResult.Unavailable

    private fun isJson(value: String?): Boolean =
        value?.substringBefore(';')?.trim()?.equals("application/json", ignoreCase = true) == true

    private fun JsonObject.string(key: String): String {
        val value = this[key] as? JsonPrimitive ?: return ""
        if (value == JsonNull) return ""
        return value.content.trim()
    }

    private fun JsonObject.boolean(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.content?.lowercase() in setOf("true", "1", "yes")

    companion object {
        const val ENDPOINT_ID = "school-notices"
    }
}
