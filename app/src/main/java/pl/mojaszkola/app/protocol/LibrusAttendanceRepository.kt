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
data class LibrusAttendanceType(
    val id: String,
    val name: String,
    val isPresenceKind: Boolean?
)

@Serializable
data class LibrusAttendanceRecord(
    val id: String,
    val date: String,
    val lessonNo: Int?,
    val semester: String,
    val typeId: String,
    val typeName: String?,
    val isPresenceKind: Boolean?,
    val subject: String?
)

@Serializable
data class LibrusJustificationLesson(
    val date: String,
    val number: Int?
)

@Serializable
data class LibrusAttendanceJustification(
    val id: String,
    val dateFrom: String,
    val dateTo: String,
    val postDate: String,
    val status: String,
    val justifiedAbsences: Int?,
    val lessons: List<LibrusJustificationLesson>
)

@Serializable
data class LibrusAttendanceSnapshot(
    val records: List<LibrusAttendanceRecord>,
    val types: List<LibrusAttendanceType>,
    val justifications: List<LibrusAttendanceJustification>,
    val justificationsAvailable: Boolean
) {
    val absenceCount: Int get() = records.count { it.isPresenceKind == false }
    val presenceKindCount: Int get() = records.count { it.isPresenceKind == true }
    val unknownTypeCount: Int get() = records.count { it.isPresenceKind == null }
}

sealed interface LibrusAttendanceResult {
    data class Success(val snapshot: LibrusAttendanceSnapshot, val fromCache: Boolean = false) : LibrusAttendanceResult
    data object Unauthorized : LibrusAttendanceResult
    data object Forbidden : LibrusAttendanceResult
    data object Unavailable : LibrusAttendanceResult
    data object Unknown : LibrusAttendanceResult
}

interface LibrusAttendanceCache {
    fun read(): LibrusAttendanceSnapshot?
    fun write(snapshot: LibrusAttendanceSnapshot)
}

/**
 * Read-only attendance reader. Attendance type metadata is mandatory: the app must
 * never guess whether a school-specific type represents presence or absence.
 * Lessons and Subjects resolve the subject attached to each attendance record.
 * Justifications are optional and are kept separate from the attendance marks.
 */
class LibrusAttendanceRepository(
    private val requestFactory: ProtocolRequestFactory,
    private val executor: LibrusAuthenticationExecutor,
    private val cache: LibrusAttendanceCache,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    fun load(): LibrusAttendanceResult {
        val attendanceResponse = executeRequired(ATTENDANCES_ENDPOINT)
            ?: return cachedOrUnavailable()
        when {
            attendanceResponse.statusCode == 401 ->
                return if (isInsufficientScopes(attendanceResponse)) LibrusAttendanceResult.Unknown
                else LibrusAttendanceResult.Unauthorized
            attendanceResponse.statusCode == 403 -> return LibrusAttendanceResult.Forbidden
            attendanceResponse.statusCode == 429 || attendanceResponse.statusCode in 500..599 ->
                return cachedOrUnavailable()
            attendanceResponse.statusCode !in 200..299 -> return LibrusAttendanceResult.Unknown
            !isJson(attendanceResponse.contentType) || attendanceResponse.body.isNullOrBlank() ->
                return LibrusAttendanceResult.Unknown
        }

        val attendanceRoot = parseRoot(attendanceResponse.body) ?: return LibrusAttendanceResult.Unknown
        val rawRecords = collection(attendanceRoot, "Attendances") ?: return LibrusAttendanceResult.Unknown

        val typesResponse = executeRequired(TYPES_ENDPOINT) ?: return cachedOrUnavailable()
        when {
            typesResponse.statusCode == 401 ->
                return if (isInsufficientScopes(typesResponse)) LibrusAttendanceResult.Unknown
                else LibrusAttendanceResult.Unauthorized
            typesResponse.statusCode == 403 -> return LibrusAttendanceResult.Forbidden
            typesResponse.statusCode == 429 || typesResponse.statusCode in 500..599 ->
                return cachedOrUnavailable()
            typesResponse.statusCode !in 200..299 -> return LibrusAttendanceResult.Unknown
            !isJson(typesResponse.contentType) || typesResponse.body.isNullOrBlank() ->
                return LibrusAttendanceResult.Unknown
        }
        val typesRoot = parseRoot(typesResponse.body) ?: return LibrusAttendanceResult.Unknown
        val rawTypes = collection(typesRoot, "Types") ?: return LibrusAttendanceResult.Unknown
        val types = rawTypes.mapNotNull(::parseType)
        if (rawTypes.isNotEmpty() && types.isEmpty()) return LibrusAttendanceResult.Unknown
        if (rawRecords.isNotEmpty() && types.isEmpty()) return cachedOrUnavailable()

        val typeById = types.associateBy { it.id }
        val lessonSubjects = loadLessonSubjects(rawRecords)
        val subjects = if (lessonSubjects.values.any { it.isNotBlank() }) loadSubjects() else emptyMap()
        val records = rawRecords.mapIndexedNotNull { index, element ->
            val item = element as? JsonObject ?: return@mapIndexedNotNull null
            val date = item.string("Date") ?: return@mapIndexedNotNull null
            val lessonId = item.referenceId("Lesson") ?: return@mapIndexedNotNull null
            val typeId = item.referenceId("Type") ?: return@mapIndexedNotNull null
            val lessonNo = item.string("LessonNo")?.toIntOrNull()
            val type = typeById[typeId]
            val subjectId = lessonSubjects[lessonId]
            LibrusAttendanceRecord(
                id = item.string("Id")?.takeIf(String::isNotBlank)
                    ?: "$date:${lessonNo ?: 0}:$lessonId:$typeId:$index",
                date = date,
                lessonNo = lessonNo,
                semester = item.string("Semester").orEmpty(),
                typeId = typeId,
                typeName = type?.name,
                isPresenceKind = type?.isPresenceKind,
                subject = subjectId?.let(subjects::get)
            )
        }
        if (rawRecords.isNotEmpty() && records.isEmpty()) return LibrusAttendanceResult.Unknown

        val (justifications, justificationsAvailable) = loadJustifications()
        val snapshot = LibrusAttendanceSnapshot(
            records = records.sortedWith(compareByDescending<LibrusAttendanceRecord> { it.date }
                .thenBy { it.lessonNo ?: Int.MAX_VALUE }),
            types = types.sortedBy { it.name.lowercase() },
            justifications = justifications.sortedByDescending { it.postDate },
            justificationsAvailable = justificationsAvailable
        )
        return try {
            cache.write(snapshot)
            LibrusAttendanceResult.Success(snapshot)
        } catch (_: Exception) {
            LibrusAttendanceResult.Success(snapshot)
        }
    }

    private fun loadLessonSubjects(records: List<JsonElement>): Map<String, String> {
        val lessonIds = records.mapNotNull { (it as? JsonObject)?.referenceId("Lesson") }
            .filter(String::isNotBlank).toSet()
        if (lessonIds.isEmpty()) return emptyMap()
        val response = executeOptional(LESSONS_ENDPOINT) ?: return emptyMap()
        if (response.statusCode !in 200..299 || !isJson(response.contentType)) return emptyMap()
        val root = response.body?.let(::parseRoot) ?: return emptyMap()
        val lessons = collection(root, "Lessons") ?: return emptyMap()
        return lessons.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val id = item.string("Id") ?: return@mapNotNull null
            if (id !in lessonIds) return@mapNotNull null
            val subjectId = item.referenceId("Subject") ?: return@mapNotNull null
            id to subjectId
        }.toMap()
    }

    private fun loadSubjects(): Map<String, String> {
        val response = executeOptional(SUBJECTS_ENDPOINT) ?: return emptyMap()
        if (response.statusCode !in 200..299 || !isJson(response.contentType)) return emptyMap()
        val root = response.body?.let(::parseRoot) ?: return emptyMap()
        val subjects = collection(root, "Subjects") ?: return emptyMap()
        return subjects.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val id = item.string("Id") ?: return@mapNotNull null
            val name = item.string("Name")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            id to name
        }.toMap()
    }

    private fun loadJustifications(): Pair<List<LibrusAttendanceJustification>, Boolean> {
        val response = executeOptional(JUSTIFICATIONS_ENDPOINT) ?: return emptyList<LibrusAttendanceJustification>() to false
        if (response.statusCode !in 200..299 || !isJson(response.contentType)) {
            return emptyList<LibrusAttendanceJustification>() to false
        }
        val root = response.body?.let(::parseRoot) ?: return emptyList<LibrusAttendanceJustification>() to false
        val items = collection(root, "data") ?: return emptyList<LibrusAttendanceJustification>() to false
        val parsed = items.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val id = item.string("id") ?: return@mapNotNull null
            val lessons = (item["lessons"] as? JsonArray).orEmpty().mapNotNull { lessonElement ->
                val lesson = lessonElement as? JsonObject ?: return@mapNotNull null
                val date = lesson.string("date") ?: return@mapNotNull null
                LibrusJustificationLesson(date, lesson.string("number")?.toIntOrNull())
            }
            LibrusAttendanceJustification(
                id = id,
                dateFrom = item.string("dateFrom").orEmpty(),
                dateTo = item.string("dateTo").orEmpty(),
                postDate = item.string("postDate").orEmpty(),
                status = item.string("justificationStatus").orEmpty(),
                justifiedAbsences = item.string("justifiedAbsences")?.toIntOrNull(),
                lessons = lessons
            )
        }
        if (items.isNotEmpty() && parsed.isEmpty()) return emptyList<LibrusAttendanceJustification>() to false
        return parsed to true
    }

    private fun executeRequired(endpointId: String): LibrusAuthenticationHttpResponse? =
        executeOptional(endpointId)

    private fun executeOptional(endpointId: String): LibrusAuthenticationHttpResponse? {
        val request = runCatching { requestFactory.create(endpointId) }.getOrNull() ?: return null
        return try {
            executor.execute(request)
        } catch (_: IOException) {
            null
        } catch (_: CatalogValidationException) {
            null
        }
    }

    private fun cachedOrUnavailable(): LibrusAttendanceResult =
        runCatching { cache.read() }.getOrNull()?.let { LibrusAttendanceResult.Success(it, true) }
            ?: LibrusAttendanceResult.Unavailable

    private fun parseRoot(body: String?): JsonObject? =
        body?.takeIf(String::isNotBlank)?.let {
            runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull()
        }

    private fun collection(root: JsonObject, key: String): List<JsonElement>? {
        val value = root[key] ?: (root["Resources"] as? JsonObject)?.get(key)
        return when (value) {
            is JsonArray -> value.toList()
            is JsonObject -> value.values.toList()
            else -> null
        }
    }

    private fun parseType(element: JsonElement): LibrusAttendanceType? {
        val item = element as? JsonObject ?: return null
        val id = item.string("Id") ?: return null
        val name = item.string("Name")?.takeIf(String::isNotBlank) ?: return null
        return LibrusAttendanceType(id, name, item.boolean("IsPresenceKind"))
    }

    private fun isInsufficientScopes(response: LibrusAuthenticationHttpResponse): Boolean =
        response.body?.contains("Insufficient scopes", ignoreCase = true) == true

    private fun isJson(contentType: String?): Boolean =
        contentType?.substringBefore(';')?.trim()?.equals("application/json", ignoreCase = true) == true

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull()

    private fun JsonObject.referenceId(key: String): String? {
        val value = this[key] ?: return null
        return when (value) {
            is JsonObject -> value.string("Id")
            is JsonPrimitive -> value.takeUnless { it is JsonNull }?.contentOrNull()
            else -> null
        }
    }

    private fun JsonObject.boolean(key: String): Boolean? =
        when ((this[key] as? JsonPrimitive)?.content?.lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }

    companion object {
        const val ATTENDANCES_ENDPOINT = "attendances"
        const val TYPES_ENDPOINT = "attendance-types"
        const val LESSONS_ENDPOINT = "lessons"
        const val SUBJECTS_ENDPOINT = "subjects"
        const val JUSTIFICATIONS_ENDPOINT = "justifications"
    }
}

private fun JsonPrimitive.contentOrNull(): String? =
    takeUnless { it is JsonNull }?.content
