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
    val subject: String?,
    val lessonId: String = ""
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
    val lessons: List<LibrusJustificationLesson>,
    val rawLessonsCount: Int = lessons.size,
    val rawLessonEntries: List<String> = emptyList()
)

private fun isLateAttendanceType(typeName: String?): Boolean {
    val normalized = typeName?.trim()?.lowercase().orEmpty()
    return normalized.startsWith("spóźn") || normalized.startsWith("spozn")
}

@Serializable
data class LibrusAttendanceSnapshot(
    val records: List<LibrusAttendanceRecord>,
    val types: List<LibrusAttendanceType>,
    val justifications: List<LibrusAttendanceJustification>,
    val justificationsAvailable: Boolean,
    val typesFetchedAtEpochMillis: Long = 0L,
    val justificationsHttpStatus: Int? = null,
    val justificationsResponseContentType: String? = null,
    val justificationsRawItemCount: Int = justifications.size,
    val justificationsRawItems: List<String> = emptyList()
) {
    val absenceCount: Int get() = records.count { it.isPresenceKind == false }
    val lateCount: Int get() = records.count { isLateAttendanceType(it.typeName) }
    val presenceKindCount: Int get() = records.count {
        it.isPresenceKind == true && !isLateAttendanceType(it.typeName)
    }
    val unknownTypeCount: Int get() = records.count { it.isPresenceKind == null }
}

private data class JustificationsLoadResult(
    val items: List<LibrusAttendanceJustification>,
    val available: Boolean,
    val httpStatus: Int?,
    val contentType: String?,
    val rawItemCount: Int,
    val rawItemSummaries: List<String>
)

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
 * Read-only attendance reader. School-defined type metadata is cached for 24 hours.
 * Lesson-to-subject mappings are reused from the account snapshot and only missing
 * lesson IDs trigger a Lessons/Subjects directory lookup. Justifications remain optional.
 */
class LibrusAttendanceRepository(
    private val requestFactory: ProtocolRequestFactory,
    private val executor: LibrusAuthenticationExecutor,
    private val cache: LibrusAttendanceCache,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val clock: () -> Long = System::currentTimeMillis
) {
    fun load(): LibrusAttendanceResult {
        val cached = runCatching { cache.read() }.getOrNull()
        val now = clock()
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

        val cachedTypesFresh = cached != null &&
            cached.typesFetchedAtEpochMillis > 0L &&
            now >= cached.typesFetchedAtEpochMillis &&
            now - cached.typesFetchedAtEpochMillis < LOOKUP_CACHE_TTL_MILLIS
        val types: List<LibrusAttendanceType>
        val typesFetchedAt: Long
        if (cachedTypesFresh) {
            types = cached!!.types
            typesFetchedAt = cached.typesFetchedAtEpochMillis
        } else {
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
            types = rawTypes.mapNotNull(::parseType)
            if (rawTypes.isNotEmpty() && types.isEmpty()) return LibrusAttendanceResult.Unknown
            if (rawRecords.isNotEmpty() && types.isEmpty()) return cachedOrUnavailable()
            typesFetchedAt = now
        }

        val cachedSubjectsByLesson = cached?.records.orEmpty().mapNotNull { record ->
            if (record.lessonId.isBlank() || record.subject.isNullOrBlank()) null
            else record.lessonId to record.subject
        }.toMap()
        val currentLessonIds = rawRecords.mapNotNull { (it as? JsonObject)?.referenceId("Lesson") }
            .filter(String::isNotBlank).toSet()
        val missingLessonIds = currentLessonIds - cachedSubjectsByLesson.keys
        val freshLessonSubjectIds = if (missingLessonIds.isEmpty()) emptyMap()
            else loadLessonSubjects(missingLessonIds)
        val freshSubjectNames = if (freshLessonSubjectIds.isEmpty()) emptyMap()
            else loadSubjects()
        val freshSubjectsByLesson = freshLessonSubjectIds.mapNotNull { (lessonId, subjectId) ->
            freshSubjectNames[subjectId]?.let { lessonId to it }
        }.toMap()
        val subjectsByLesson = cachedSubjectsByLesson + freshSubjectsByLesson
        val typeById = types.associateBy { it.id }
        val records = rawRecords.mapIndexedNotNull { index, element ->
            val item = element as? JsonObject ?: return@mapIndexedNotNull null
            val date = item.string("Date") ?: return@mapIndexedNotNull null
            val lessonId = item.referenceId("Lesson") ?: return@mapIndexedNotNull null
            val typeId = item.referenceId("Type") ?: return@mapIndexedNotNull null
            val lessonNo = item.string("LessonNo")?.toIntOrNull()
            val type = typeById[typeId]
            LibrusAttendanceRecord(
                id = item.string("Id")?.takeIf(String::isNotBlank)
                    ?: "$date:${lessonNo ?: 0}:$lessonId:$typeId:$index",
                date = date,
                lessonNo = lessonNo,
                semester = item.string("Semester").orEmpty(),
                typeId = typeId,
                typeName = type?.name,
                isPresenceKind = type?.isPresenceKind,
                subject = subjectsByLesson[lessonId],
                lessonId = lessonId
            )
        }
        if (rawRecords.isNotEmpty() && records.isEmpty()) return LibrusAttendanceResult.Unknown

        val justificationResult = loadJustifications()
        val snapshot = LibrusAttendanceSnapshot(
            records = records.sortedWith(compareByDescending<LibrusAttendanceRecord> { it.date }
                .thenBy { it.lessonNo ?: Int.MAX_VALUE }),
            types = types.sortedBy { it.name.lowercase() },
            justifications = justificationResult.items.sortedByDescending { it.postDate },
            justificationsAvailable = justificationResult.available,
            typesFetchedAtEpochMillis = typesFetchedAt,
            justificationsHttpStatus = justificationResult.httpStatus,
            justificationsResponseContentType = justificationResult.contentType,
            justificationsRawItemCount = justificationResult.rawItemCount,
            justificationsRawItems = justificationResult.rawItemSummaries
        )
        return try {
            cache.write(snapshot)
            LibrusAttendanceResult.Success(snapshot)
        } catch (_: Exception) {
            LibrusAttendanceResult.Success(snapshot)
        }
    }

    private fun loadLessonSubjects(lessonIds: Set<String>): Map<String, String> {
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

    private fun loadJustifications(): JustificationsLoadResult {
        val response = executeOptional(JUSTIFICATIONS_ENDPOINT)
            ?: return JustificationsLoadResult(emptyList(), false, null, null, 0, emptyList())
        val contentType = response.contentType
        if (response.statusCode !in 200..299 || !isJson(contentType)) {
            return JustificationsLoadResult(emptyList(), false, response.statusCode, contentType, 0, emptyList())
        }
        val root = response.body?.let(::parseRoot)
            ?: return JustificationsLoadResult(emptyList(), false, response.statusCode, contentType, 0, emptyList())
        val items = collection(root, "data")
            ?: return JustificationsLoadResult(emptyList(), false, response.statusCode, contentType, 0, emptyList())

        // Keep a compact, user-copyable representation of the upstream fields so we can
        // distinguish records omitted by Librus from lesson entries rejected by our parser.
        val rawItemSummaries = items.mapIndexed { index, element ->
            val item = element as? JsonObject
            val rawLessons = item?.get("lessons") as? JsonArray
            buildString {
                append("item[").append(index).append("]")
                append(" dateFrom=").append(item?.string("dateFrom") ?: "<missing>")
                append(" dateTo=").append(item?.string("dateTo") ?: "<missing>")
                append(" postDate=").append(item?.string("postDate") ?: "<missing>")
                append(" status=").append(item?.string("justificationStatus") ?: "<missing>")
                append(" justifiedAbsences=").append(item?.string("justifiedAbsences") ?: "<missing>")
                append(" rawLessonsCount=").append(rawLessons?.size?.toString() ?: "<missing>")
                append(" rawLessons=").append(rawLessons?.mapIndexed { lessonIndex, lessonElement ->
                    val lesson = lessonElement as? JsonObject
                    "lesson[$lessonIndex](date=${lesson?.string("date") ?: "<missing>"},number=${lesson?.string("number") ?: "<missing>"},object=${lesson != null})"
                }?.joinToString(separator = " || ") ?: "<missing>")
            }
        }

        val parsed = items.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val id = item.string("id") ?: return@mapNotNull null
            val rawLessonElements = item["lessons"] as? JsonArray
            val rawLessonEntries = rawLessonElements.orEmpty().mapIndexed { index, lessonElement ->
                val lesson = lessonElement as? JsonObject
                "lesson[$index](date=${lesson?.string("date") ?: "<missing>"},number=${lesson?.string("number") ?: "<missing>"},object=${lesson != null})"
            }
            val lessons = rawLessonElements.orEmpty().mapNotNull { lessonElement ->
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
                lessons = lessons,
                rawLessonsCount = rawLessonElements?.size ?: 0,
                rawLessonEntries = rawLessonEntries
            )
        }
        val available = !(items.isNotEmpty() && parsed.isEmpty())
        return JustificationsLoadResult(
            items = if (available) parsed else emptyList(),
            available = available,
            httpStatus = response.statusCode,
            contentType = contentType,
            rawItemCount = items.size,
            rawItemSummaries = rawItemSummaries
        )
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
        const val LOOKUP_CACHE_TTL_MILLIS = 24 * 60 * 60 * 1000L
    }
}

private fun JsonPrimitive.contentOrNull(): String? =
    takeUnless { it is JsonNull }?.content
