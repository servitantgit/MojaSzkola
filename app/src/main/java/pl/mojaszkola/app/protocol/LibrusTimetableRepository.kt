package pl.mojaszkola.app.protocol

import java.io.IOException
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class LibrusTimetableLesson(
    val date: String,
    val number: Int?,
    val subject: String,
    val teacher: String,
    val room: String,
    val start: String,
    val end: String,
    val cancelled: Boolean,
    val substitution: Boolean,
    val originalSubject: String?,
    val originalTeacher: String?,
    val originalRoom: String?,
    val substitutionNote: String? = null
)

@Serializable
data class LibrusTimetableWeek(
    val weekStart: String,
    val timetable: JsonObject,
    val resources: JsonObject?,
    val days: Map<String, List<LibrusTimetableLesson>>
)

sealed interface LibrusTimetableResult {
    data class Success(val week: LibrusTimetableWeek, val fromCache: Boolean = false) : LibrusTimetableResult
    data object Unauthorized : LibrusTimetableResult
    data object Unavailable : LibrusTimetableResult
    data object Unknown : LibrusTimetableResult
}

/**
 * Loads and normalizes one week from GET /Timetables?weekStart=YYYY-MM-DD.
 * Normalize Librus payloads: period
 * arrays are flattened and Subject/Teacher/Classroom references are resolved
 * through the response's Resources directory.
 */
interface LibrusTimetableCache {
    fun read(weekStart: String): LibrusTimetableWeek?
    fun write(week: LibrusTimetableWeek)
}

class LibrusTimetableRepository(
    private val requestFactory: ProtocolRequestFactory,
    private val executor: LibrusAuthenticationExecutor,
    private val cache: LibrusTimetableCache? = null,
    private val onSubstitutionAttempt: (variant: String, statusCode: Int?, recordCount: Int) -> Unit = { _, _, _ -> }
) {
    fun load(weekStart: String): LibrusTimetableResult {
        if (!DATE_PATTERN.matches(weekStart) || runCatching { LocalDate.parse(weekStart) }.isFailure) {
            return LibrusTimetableResult.Unknown
        }

        val request = try {
            requestFactory.create(
                endpointId = ENDPOINT_ID,
                queryParameters = mapOf(WEEK_START_PARAMETER to weekStart)
            )
        } catch (_: CatalogValidationException) {
            return LibrusTimetableResult.Unknown
        }

        val firstResponse = try {
            executor.execute(request)
        } catch (_: IOException) {
            null
        } catch (_: CatalogValidationException) {
            return LibrusTimetableResult.Unknown
        }
        // Retry one transient failure before serving stale cached data. Manual sync and
        // the selected-week action share this repository, so both get the same behavior.
        val response = if (firstResponse == null || firstResponse.statusCode in 500..599) {
            try {
                executor.execute(request)
            } catch (_: IOException) {
                return cachedOrUnavailable(weekStart)
            } catch (_: CatalogValidationException) {
                return LibrusTimetableResult.Unknown
            }
        } else {
            firstResponse
        }

        return when {
            response.statusCode == 401 -> LibrusTimetableResult.Unauthorized
            response.statusCode == 403 -> LibrusTimetableResult.Unknown
            response.statusCode in 500..599 -> cachedOrUnavailable(weekStart)
            response.statusCode !in 200..299 -> LibrusTimetableResult.Unknown
            !isJson(response.contentType) -> LibrusTimetableResult.Unknown
            else -> {
                val directoryMaps = loadDirectoryMaps()
                val week = parseWeek(weekStart, response.body, directoryMaps) ?: return LibrusTimetableResult.Unknown
                when (val substitutions = loadSubstitutions(weekStart)) {
                    SubstitutionLoadResult.Unauthorized -> LibrusTimetableResult.Unauthorized
                    is SubstitutionLoadResult.Records -> {
                        val enriched = week.copy(days = enrichDays(week.days, substitutions.records, substitutions.resources, week.resources, directoryMaps))
                        runCatching { cache?.write(enriched) }
                        LibrusTimetableResult.Success(enriched)
                    }
                }
            }
        }
    }

    private fun cachedOrUnavailable(weekStart: String): LibrusTimetableResult =
        runCatching { cache?.read(weekStart) }.getOrNull()
            ?.takeIf { it.weekStart == weekStart }
            ?.let { LibrusTimetableResult.Success(it, fromCache = true) }
            ?: LibrusTimetableResult.Unavailable

    private sealed interface SubstitutionLoadResult {
        data class Records(val records: List<JsonObject>, val resources: JsonObject?) : SubstitutionLoadResult
        data object Unauthorized : SubstitutionLoadResult
    }

    /** Load optional substitution records using the catalog's primary and fallback endpoints. */
    private fun loadSubstitutions(weekStart: String): SubstitutionLoadResult {
        val attempts = listOf(
            Triple("substitutions_unfiltered", ENDPOINT_SUBSTITUTIONS, emptyMap()),
            Triple("substitutions_week", ENDPOINT_SUBSTITUTIONS, mapOf(WEEK_START_PARAMETER to weekStart)),
            Triple("calendar_fallback", ENDPOINT_SUBSTITUTIONS_CALENDAR, emptyMap())
        )
        fun report(variant: String, statusCode: Int?, recordCount: Int) {
            runCatching { onSubstitutionAttempt(variant, statusCode, recordCount) }
        }
        var unfilteredForbidden = false
        for ((index, attempt) in attempts.withIndex()) {
            val (variant, endpointId, queryParameters) = attempt
            // The device log confirmed that Librus returns 403 for the unfiltered
            // endpoint. Retrying the same endpoint with weekStart adds no value in
            // that case; go directly to the distinct calendar fallback instead.
            if (index == 1 && unfilteredForbidden) continue
            val request = try {
                requestFactory.create(endpointId = endpointId, queryParameters = queryParameters)
            } catch (_: CatalogValidationException) {
                report(variant, null, 0)
                continue
            }
            val response = try {
                executor.execute(request)
            } catch (_: IOException) {
                report(variant, null, 0)
                continue
            } catch (_: CatalogValidationException) {
                report(variant, null, 0)
                continue
            }
            if (response.statusCode == 401) {
                report(variant, response.statusCode, 0)
                return SubstitutionLoadResult.Unauthorized
            }
            if (index == 0 && response.statusCode == 403) {
                unfilteredForbidden = true
            }
            if (response.statusCode !in 200..299 || !isJson(response.contentType)) {
                report(variant, response.statusCode, 0)
                continue
            }
            val payload = response.body?.let {
                runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull()
            }
            if (payload == null) {
                report(variant, response.statusCode, 0)
                continue
            }
            val extracted = extractSubstitutionRecords(payload)
            report(variant, response.statusCode, extracted.first.size)
            if (extracted.first.isNotEmpty()) {
                return SubstitutionLoadResult.Records(extracted.first, extracted.second)
            }
        }
        return SubstitutionLoadResult.Records(emptyList(), null)
    }

    private fun extractSubstitutionRecords(payload: JsonObject): Pair<List<JsonObject>, JsonObject?> {
        val resources = (payload["Resources"] ?: payload["resources"]) as? JsonObject
        val collection = listOf("Substitutions", "substitutions", "Changes", "TimetableSubstitutions", "Items", "items")
            .firstNotNullOfOrNull { payload[it] }
            ?: (payload["Resources"] as? JsonObject)?.get("Substitutions")
            ?: (payload["resources"] as? JsonObject)?.get("Substitutions")
            ?: payload
        val records = mutableListOf<JsonObject>()
        when (collection) {
            is JsonArray -> records.addAll(collection.filterIsInstance<JsonObject>())
            is JsonObject -> {
                val dateMap = collection.isNotEmpty() && collection.keys.all(DATE_KEY_PATTERN::matches)
                collection.forEach { (key, value) ->
                    fun append(item: JsonObject) {
                        records += if (!dateMap) item else JsonObject(item.toMutableMap().apply { put("Date", JsonPrimitive(key)) })
                    }
                    when (value) {
                        is JsonArray -> value.filterIsInstance<JsonObject>().forEach(::append)
                        is JsonObject -> if (dateMap) append(value)
                        else -> Unit
                    }
                }
            }
            else -> Unit
        }
        return records to resources
    }

    private fun enrichDays(days: Map<String, List<LibrusTimetableLesson>>, records: List<JsonObject>, substitutionResources: JsonObject?, timetableResources: JsonObject?, directoryMaps: ResourceMaps): Map<String, List<LibrusTimetableLesson>> {
        if (records.isEmpty()) return days
        val maps = ResourceMaps.from(timetableResources).merge(ResourceMaps.from(substitutionResources)).merge(directoryMaps)
        val indexed = records.mapNotNull { record ->
            val date = substitutionDate(record) ?: return@mapNotNull null
            val number = substitutionNumber(record) ?: return@mapNotNull null
            val originalTeacher = listOf("OrgTeacher", "ReplacedTeacher", "TeacherFrom").firstNotNullOfOrNull { maps.personName(record[it]) }
            val teacher = listOf("Teacher", "SubstituteTeacher", "TeacherTo").firstNotNullOfOrNull { maps.personName(record[it]) }
            val originalSubject = listOf("OrgSubject", "SubjectFrom").firstNotNullOfOrNull { maps.subjectName(record[it]) }
            val subject = listOf("Subject", "SubjectTo").firstNotNullOfOrNull { maps.subjectName(record[it]) }
            val originalRoom = listOf("OrgClassroom", "OrgRoom", "ClassroomFrom", "RoomFrom").firstNotNullOfOrNull { maps.roomName(record[it]) }
            val room = listOf("Classroom", "Room", "ClassroomTo", "RoomTo").firstNotNullOfOrNull { maps.roomName(record[it]) }
            val note = listOf("Note", "SubstitutionNote", "Reason", "Description").firstNotNullOfOrNull {
                (record[it] as? JsonPrimitive)?.content?.takeIf { value -> value.isNotBlank() }
            }
            (date to number) to SubstitutionValues(teacher, originalTeacher, subject, originalSubject, room, originalRoom, note)
        }.toMap()
        if (indexed.isEmpty()) return days
        return days.mapValues { (date, lessons) -> lessons.map { lesson ->
            val values = lesson.number?.let { indexed[date to it] } ?: return@map lesson
            val originalTeacher = values.originalTeacher ?: lesson.originalTeacher
                ?: lesson.teacher.takeIf { values.teacher != null && values.teacher != lesson.teacher }
            val originalSubject = values.originalSubject ?: lesson.originalSubject
                ?: lesson.subject.takeIf { values.subject != null && values.subject != lesson.subject }
            val originalRoom = values.originalRoom ?: lesson.originalRoom
                ?: lesson.room.takeIf { values.room != null && values.room != lesson.room }
            val teacher = values.teacher ?: lesson.teacher
            val subject = values.subject ?: lesson.subject
            val room = values.room ?: lesson.room
            val note = values.note ?: lesson.substitutionNote
            val differs = (originalTeacher != null && originalTeacher != teacher) ||
                (originalSubject != null && originalSubject != subject) ||
                (originalRoom != null && originalRoom != room) || !note.isNullOrBlank()
            lesson.copy(subject = subject, teacher = teacher, room = room, substitution = lesson.substitution || differs,
                originalSubject = originalSubject?.takeIf { it.isNotBlank() },
                originalTeacher = originalTeacher?.takeIf { it.isNotBlank() },
                originalRoom = originalRoom?.takeIf { it.isNotBlank() }, substitutionNote = note)
        } }
    }

    private data class SubstitutionValues(
        val teacher: String?, val originalTeacher: String?,
        val subject: String?, val originalSubject: String?,
        val room: String?, val originalRoom: String?, val note: String?
    )

    private fun substitutionDate(record: JsonObject): String? {
        val keys = listOf("Date", "date", "Day", "day", "LessonDate", "lessonDate", "From", "from", "StartDate", "startDate")
        val direct = keys.firstNotNullOfOrNull { normalizeSubstitutionDate(record[it]) }
            ?: (record["Lesson"] as? JsonObject)?.let { lesson ->
                keys.firstNotNullOfOrNull { normalizeSubstitutionDate(lesson[it]) }
            }
        if (direct != null) return direct

        fun nested(element: JsonElement, depth: Int): String? {
            if (depth > 3) return null
            return when (element) {
                is JsonObject -> element.entries.firstNotNullOfOrNull { (key, value) ->
                    val ignored = key.contains("teacher", true) || key.contains("subject", true) ||
                        key.contains("classroom", true) || key.contains("name", true) ||
                        key.equals("id", true) || key.contains("url", true) ||
                        key.contains("note", true) || key.contains("reason", true)
                    if (ignored) null else nested(value, depth + 1)
                }
                is JsonArray -> element.firstNotNullOfOrNull { nested(it, depth + 1) }
                is JsonPrimitive -> normalizeSubstitutionDate(element)
                else -> null
            }
        }
        return nested(record, 0)
    }

    private fun normalizeSubstitutionDate(value: JsonElement?): String? {
        val raw = (value as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (DATE_KEY_PATTERN.matches(raw)) return raw
        val dmy = SUBSTITUTION_DATE_PATTERN.matchEntire(raw)
        if (dmy != null) {
            val year = dmy.groupValues[3].toIntOrNull() ?: return null
            if (year < 2000) return null
            return "${dmy.groupValues[3]}-${dmy.groupValues[2].padStart(2, '0')}-${dmy.groupValues[1].padStart(2, '0')}"
        }
        if (raw.matches(Regex("^\\d{9,13}$"))) {
            val numeric = raw.toLongOrNull() ?: return null
            val millis = if (numeric < 1_000_000_000_000L) numeric * 1000 else numeric
            return runCatching { Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate().toString() }
                .getOrNull()?.takeIf { it.substringBefore('-').toIntOrNull()?.let { year -> year >= 2000 } == true }
        }
        if (raw.length > 10 && DATE_KEY_PATTERN.matches(raw.take(10))) return raw.take(10)
        return null
    }

    private fun substitutionNumber(record: JsonObject): Int? {
        val lesson = record["Lesson"] as? JsonObject
        return listOf("LessonNo", "lessonNo", "LessonNumber", "lesson_number", "Period", "period",
            "OrgLessonNo", "HourNo", "hourNo", "No", "no")
            .firstNotNullOfOrNull { (record[it] as? JsonPrimitive)?.content?.toIntOrNull() }
            ?: listOf("Number", "No", "LessonNo").firstNotNullOfOrNull {
                (lesson?.get(it) as? JsonPrimitive)?.content?.toIntOrNull()
            }
    }
    /** Loads global Librus directories; missing optional endpoints remain non-fatal. */
    private fun loadDirectoryMaps(): ResourceMaps = ResourceMaps(
        subjects = loadDirectory("subjects", "Subjects", "Subject", "Items", nameKeys = arrayOf("Name", "name", "Short")),
        users = loadDirectory("users", "Users", "User", "Items", nameKeys = arrayOf("FirstName", "LastName", "Name", "name")),
        classrooms = loadDirectory("classrooms", "Classrooms", "Classroom", "Items", nameKeys = arrayOf("Name", "name", "Symbol", "symbol", "Number"))
    )

    private fun loadDirectory(endpointId: String, vararg collectionKeys: String, nameKeys: Array<String>): Map<String, String> {
        val request = runCatching { requestFactory.create(endpointId) }.getOrNull() ?: return emptyMap()
        val response = runCatching { executor.execute(request) }.getOrNull() ?: return emptyMap()
        if (response.statusCode !in 200..299 || !isJson(response.contentType) || response.body.isNullOrBlank()) {
            return emptyMap()
        }
        val root = runCatching { Json.parseToJsonElement(response.body!!) }.getOrNull() ?: return emptyMap()
        val objectRoot = root as? JsonObject
        val collection = when (root) {
            is JsonArray -> root.toList()
            is JsonObject -> {
                val source = root["Resources"] as? JsonObject
                val value = collectionKeys.firstNotNullOfOrNull { root[it] ?: source?.get(it) }
                    ?: root["Items"] ?: root
                when (value) {
                    is JsonArray -> value.toList()
                    is JsonObject -> value.values.toList()
                    else -> emptyList()
                }
            }
            else -> emptyList()
        }
        val result = mutableMapOf<String, String>()
        collection.filterIsInstance<JsonObject>().forEach { item ->
            val id = (item["Id"] ?: item["id"]).asJsonString() ?: return@forEach
            val name = if ("FirstName" in nameKeys || "LastName" in nameKeys) {
                listOfNotNull(item["FirstName"].asJsonString(), item["LastName"].asJsonString())
                    .joinToString(" ").takeIf { it.isNotBlank() }
                    ?: nameKeys.firstNotNullOfOrNull { item[it].asJsonString()?.takeIf(String::isNotBlank) }
            } else {
                nameKeys.firstNotNullOfOrNull { item[it].asJsonString()?.takeIf(String::isNotBlank) }
            }
            if (!name.isNullOrBlank()) result[id] = name
        }
        return result
    }

    private fun parseWeek(weekStart: String, body: String?, directoryMaps: ResourceMaps): LibrusTimetableWeek? {
        if (body.isNullOrBlank()) return null
        val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val timetable = when (val value = root["Timetable"] ?: root["timetable"]) {
            is JsonObject -> value
            null -> root.takeIf { candidate -> candidate.keys.any(DATE_KEY_PATTERN::matches) }
            else -> null
        } ?: return null
        val resources = (root["Resources"] ?: root["resources"]) as? JsonObject
        val maps = ResourceMaps.from(resources).merge(directoryMaps)
        val days = timetable.entries
            .filter { (date, _) -> DATE_KEY_PATTERN.matches(date) }
            .associate { (date, entries) -> date to normalizeDay(date, entries, maps) }
        return LibrusTimetableWeek(weekStart, timetable, resources, days)
    }

    private fun normalizeDay(
        date: String,
        entries: JsonElement,
        maps: ResourceMaps
    ): List<LibrusTimetableLesson> {
        val flattened = mutableListOf<Pair<JsonObject, Int?>>()
        when (entries) {
            is JsonArray -> {
                val nested = entries.any { it is JsonArray }
                val sparse = entries.any { it == kotlinx.serialization.json.JsonNull }
                entries.forEachIndexed { index, slot ->
                    val period = index + 1
                    when (slot) {
                        is JsonArray -> slot.forEach { item ->
                            (item as? JsonObject)?.let { flattened += it to if (nested) period else null }
                        }
                        is JsonObject -> flattened += slot to if (nested || sparse) period else null
                        else -> Unit
                    }
                }
            }
            is JsonObject -> entries.forEach { (key, slot) ->
                val period = key.toIntOrNull()?.takeIf { it > 0 }
                when (slot) {
                    is JsonArray -> slot.forEach { (it as? JsonObject)?.let { item -> flattened += item to period } }
                    is JsonObject -> flattened += slot to period
                    else -> Unit
                }
            }
            else -> Unit
        }
        return flattened.mapNotNull { (entry, period) -> entry.toLesson(date, period, maps) }
    }

    private fun JsonObject.toLesson(date: String, period: Int?, maps: ResourceMaps): LibrusTimetableLesson? {
        val currentSubject = maps.subjectName(this["Subject"])
            ?: stringAt("subject", "name")
            ?: maps.subjectName(this["VirtualClass"])
            ?: primitiveString("VirtualClassName")
            ?: ""
        val currentTeacher = maps.personName(this["Teacher"]) ?: stringAt("Teacher", "Name") ?: ""
        val currentRoom = maps.roomName(this["Classroom"] ?: this["Room"]) ?: ""

        val originalSubject = maps.subjectName(this["OrgSubject"]) ?: stringAt("OrgSubject", "Name")
        val originalTeacher = maps.personName(this["OrgTeacher"]) ?: stringAt("OrgTeacher", "Name")
        val originalRoom = maps.roomName(this["OrgClassroom"] ?: this["OrgRoom"])

        val cancelled = boolean("IsCanceled", "isCanceled", "canceled", "cancelled", "IsCancelled")
        val substitutionFlag = boolean("IsSubstitutionClass", "isSubstitution", "substitution")
        val substitution = substitutionFlag ||
            (originalTeacher != null && currentTeacher.isNotEmpty() && originalTeacher != currentTeacher) ||
            (originalSubject != null && currentSubject.isNotEmpty() && originalSubject != currentSubject) ||
            differentIds("OrgTeacher", "Teacher")

        var subject = currentSubject
        var teacher = currentTeacher
        var room = currentRoom
        if (cancelled && subject.isBlank()) subject = originalSubject.orEmpty()
        if (cancelled && teacher.isBlank()) teacher = originalTeacher.orEmpty()
        if (subject.isBlank()) subject = originalSubject.orEmpty()
        if (teacher.isBlank()) teacher = originalTeacher.orEmpty()
        if (room.isBlank()) room = originalRoom.orEmpty()
        if (subject.isBlank()) return null

        val number = int("LessonNo", "lessonNo", "OrgLessonNo")
            ?: (this["Lesson"] as? JsonObject)?.get("Number").asJsonInt()
            ?: period
        val start = time("HourFrom", "OrgHourFrom", "TimeFrom", "start")
        val end = time("HourTo", "OrgHourTo", "TimeTo", "end")

        val hasSubstitutionDifference =
            (originalSubject != null && originalSubject != subject) ||
            (originalTeacher != null && originalTeacher != teacher) ||
            (originalRoom != null && originalRoom != room)
        return LibrusTimetableLesson(
            date = date,
            number = number,
            subject = subject.trim(),
            teacher = teacher.trim(),
            room = room.trim(),
            start = start,
            end = end,
            cancelled = cancelled,
            substitution = substitution && (hasSubstitutionDifference || primitiveString("SubstitutionNote")?.isNotBlank() == true),
            originalSubject = originalSubject?.takeIf { it.isNotBlank() },
            originalTeacher = originalTeacher?.takeIf { it.isNotBlank() },
            originalRoom = originalRoom?.takeIf { it.isNotBlank() }
        )
    }

    private fun JsonObject.boolean(vararg keys: String): Boolean =
        keys.any { key -> (this[key] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() == true }

    private fun JsonObject.int(vararg keys: String): Int? =
        keys.firstNotNullOfOrNull { key -> (this[key] as? JsonPrimitive)?.content?.toIntOrNull() }

    private fun JsonObject.time(vararg keys: String): String {
        val raw = keys.firstNotNullOfOrNull { key -> (this[key] as? JsonPrimitive)?.content }
            ?: return ""
        val match = TIME_PATTERN.find(raw) ?: return raw.take(5)
        return match.groupValues[1].padStart(2, '0') + ":" + match.groupValues[2]
    }

    private fun JsonObject.primitiveString(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }

    private fun JsonObject.stringAt(vararg keys: String): String? {
        var current: JsonElement? = this
        keys.forEach { key -> current = (current as? JsonObject)?.get(key) }
        return (current as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
    }

    private fun JsonObject.differentIds(original: String, current: String): Boolean {
        val originalId = (this[original] as? JsonObject)?.get("Id").asJsonString()
        val currentId = (this[current] as? JsonObject)?.get("Id").asJsonString()
        return originalId != null && currentId != null && originalId != currentId
    }

        private fun isJson(value: String?): Boolean =
        value?.substringBefore(';')?.trim()?.equals("application/json", ignoreCase = true) == true

    private data class ResourceMaps(
        val subjects: Map<String, String>,
        val users: Map<String, String>,
        val classrooms: Map<String, String>
    ) {
        fun merge(other: ResourceMaps) = ResourceMaps(
            subjects = subjects + other.subjects,
            users = users + other.users,
            classrooms = classrooms + other.classrooms
        )

        fun subjectName(ref: JsonElement?): String? =
            resolve(ref, subjects, "Name", "name", "Short")

        fun personName(ref: JsonElement?): String? {
            val objectRef = ref as? JsonObject
            val first = objectRef?.get("FirstName").asJsonString()
            val last = objectRef?.get("LastName").asJsonString()
            val direct = listOfNotNull(first, last).joinToString(" ").takeIf { it.isNotBlank() }
            return direct ?: resolve(ref, users, "Name", "name")
        }

        fun roomName(ref: JsonElement?): String? =
            resolve(ref, classrooms, "Name", "name", "Symbol", "symbol", "Number")

        private fun resolve(ref: JsonElement?, index: Map<String, String>, vararg nameKeys: String): String? {
            when (ref) {
                is JsonPrimitive -> return index[ref.content] ?: ref.content.takeIf { it.isNotBlank() }
                is JsonObject -> {
                    nameKeys.forEach { key ->
                        (ref[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }?.let { return it }
                    }
                    val id = (ref["Id"] ?: ref["id"]).asJsonString()
                    if (id != null) return index[id]
                }
                else -> Unit
            }
            return null
        }

        companion object {
            fun from(resources: JsonObject?): ResourceMaps {
                if (resources == null) return ResourceMaps(emptyMap(), emptyMap(), emptyMap())
                val subjects = index(resources["Subjects"] ?: resources["subjects"], "Name", "name", "Short").toMutableMap()
                val users = index(resources["Users"] ?: resources["users"] ?: resources["Teachers"], "FirstName", "LastName", "Name", "name").toMutableMap()
                val classrooms = index(resources["Classrooms"] ?: resources["classrooms"], "Name", "name", "Symbol", "symbol", "Number").toMutableMap()

                // Fallback: some Librus payloads put typed resources in otherwise
                // unrelated buckets and identify them through the resource Url.
                resources.forEach { (bucketName, bucket) ->
                    val items = when (bucket) {
                        is JsonArray -> bucket.toList()
                        is JsonObject -> bucket.values.toList()
                        else -> emptyList()
                    }
                    items.forEach { item ->
                        val objects = when (item) {
                            is JsonObject -> listOf(item) + item.values.filterIsInstance<JsonObject>()
                            else -> emptyList()
                        }
                        objects.forEach resourceLoop@{ resource ->
                            val id = (resource["Id"] ?: resource["id"]).asJsonString() ?: return@resourceLoop
                            val url = resource["Url"].asJsonString().orEmpty()
                            val type = "$bucketName $url"
                            when {
                                type.contains("Classroom", ignoreCase = true) ->
                                    index(JsonArray(listOf(resource)), "Name", "name", "Symbol", "symbol", "Number")[id]?.let { classrooms[id] = it }
                                type.contains("Subject", ignoreCase = true) ->
                                    index(JsonArray(listOf(resource)), "Name", "name", "Short")[id]?.let { subjects[id] = it }
                                type.contains("User", ignoreCase = true) || type.contains("Teacher", ignoreCase = true) ->
                                    index(JsonArray(listOf(resource)), "FirstName", "LastName", "Name", "name")[id]?.let { users[id] = it }
                            }
                        }
                    }
                }
                return ResourceMaps(subjects, users, classrooms)
            }

            private fun index(bucket: JsonElement?, vararg nameKeys: String): Map<String, String> {
                val result = mutableMapOf<String, String>()
                val items = when (bucket) {
                    is JsonArray -> bucket.toList()
                    is JsonObject -> bucket.values.toList()
                    else -> emptyList()
                }
                items.forEach { item ->
                    val objects = when (item) {
                        is JsonObject -> listOf(item) + item.values.filterIsInstance<JsonObject>()
                        else -> emptyList()
                    }
                    objects.forEach { resource ->
                        val id = (resource["Id"] ?: resource["id"]).asJsonString() ?: return@forEach
                        val name = if ("FirstName" in nameKeys || "LastName" in nameKeys) {
                            listOfNotNull(
                                (resource["FirstName"] as? JsonPrimitive)?.content,
                                (resource["LastName"] as? JsonPrimitive)?.content
                            ).joinToString(" ").takeIf { it.isNotBlank() }
                                ?: nameKeys.firstNotNullOfOrNull { key ->
                                    (resource[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
                                }
                        } else {
                            nameKeys.firstNotNullOfOrNull { key ->
                                (resource[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
                            }
                        }
                        if (name != null) result[id] = name
                    }
                }
                return result
            }
        }
    }

    companion object {
        const val ENDPOINT_ID = "timetables"
        const val WEEK_START_PARAMETER = "weekStart"
        const val ENDPOINT_SUBSTITUTIONS = "substitutions"
        const val ENDPOINT_SUBSTITUTIONS_CALENDAR = "substitutions-calendar-fallback"
        private val SUBSTITUTION_DATE_PATTERN = Regex("^(\\d{1,2})[./-](\\d{1,2})[./-](\\d{4})$")
        private val DATE_PATTERN = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        private val DATE_KEY_PATTERN = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        private val TIME_PATTERN = Regex("(\\d{1,2}):(\\d{2})")
    }
}

private fun JsonElement?.asJsonString(): String? = (this as? JsonPrimitive)?.content
private fun JsonElement?.asJsonInt(): Int? = (this as? JsonPrimitive)?.content?.toIntOrNull()
