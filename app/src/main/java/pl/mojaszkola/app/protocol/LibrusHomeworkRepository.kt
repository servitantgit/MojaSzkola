package pl.mojaszkola.app.protocol

import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class LibrusHomework(
    val id: String,
    val subject: String,
    val text: String,
    val date: String,
    val teacher: String,
    val kind: String = "homework",
    val category: String = "",
    val time: String = "",
    val lessonNumber: Int? = null,
    val categoryReferenceId: String = "",
    val categoryReferenceShape: String = "legacy-cache",
    val categoryResolution: String = "legacy-cache-metadata-unavailable",
    val categoryDirectoryName: String = ""
)

sealed interface LibrusHomeworkResult {
    data class Success(val items: List<LibrusHomework>, val sourceCount: Int, val fromCache: Boolean = false) : LibrusHomeworkResult
    data object Unauthorized : LibrusHomeworkResult
    data object Unavailable : LibrusHomeworkResult
    data object Unknown : LibrusHomeworkResult
}

/**
 * Loads actual homework assignments and, separately, test/exam entries from
 * the general agenda. Unrelated agenda events are never presented as homework.
 */
interface LibrusHomeworkCache {
    fun read(): List<LibrusHomework>?
    fun write(items: List<LibrusHomework>)
}

class LibrusHomeworkRepository(
    private val requestFactory: ProtocolRequestFactory,
    private val executor: LibrusAuthenticationExecutor,
    private val cache: LibrusHomeworkCache? = null
) {
    fun load(teacherSubjects: Map<String, String> = emptyMap()): LibrusHomeworkResult {
        val request = try {
            requestFactory.create(ENDPOINT_ID)
        } catch (_: CatalogValidationException) {
            return LibrusHomeworkResult.Unknown
        }
        val response = try {
            executor.execute(request)
        } catch (_: IOException) {
            return cachedOrUnavailable()
        } catch (_: CatalogValidationException) {
            return LibrusHomeworkResult.Unknown
        }
        return when {
            response.statusCode == 401 -> LibrusHomeworkResult.Unauthorized
            response.statusCode == 403 -> LibrusHomeworkResult.Unknown
            response.statusCode in 500..599 -> cachedOrUnavailable()
            response.statusCode !in 200..299 -> LibrusHomeworkResult.Unknown
            !isJson(response.contentType) -> LibrusHomeworkResult.Unknown
            else -> {
                val subjectDirectory = loadSubjectDirectory()
                parseAssignments(response.body, subjectDirectory, teacherSubjects)?.let { homework ->
                val exams = loadExams(subjectDirectory)
                val combined = (homework.first + exams).distinctBy { it.id }
                runCatching { cache?.write(combined) }
                LibrusHomeworkResult.Success(combined, homework.second)
                } ?: LibrusHomeworkResult.Unknown
            }
        }
    }

    /**
     * HomeWorks is a general agenda, so only entries that look
     * like tests/exams are included. Failure of this optional feed must not
     * discard successfully loaded homework assignments.
     */
    private fun loadExams(directorySubjects: Map<String, String>): List<LibrusHomework> {
        val agendaRequest = runCatching { requestFactory.create(AGENDA_ENDPOINT_ID) }.getOrNull()
            ?: return emptyList()
        val agendaResponse = runCatching { executor.execute(agendaRequest) }.getOrNull()
            ?: return emptyList()
        if (agendaResponse.statusCode !in 200..299 || !isJson(agendaResponse.contentType) ||
            agendaResponse.body.isNullOrBlank()) return emptyList()
        val root = runCatching { Json.parseToJsonElement(agendaResponse.body!!) }.getOrNull()
            ?: return emptyList()
        val collection = extractCollection(root, AGENDA_COLLECTION_KEYS) ?: return emptyList()

        val categories = mutableMapOf<String, String>()
        val categoryRequest = runCatching { requestFactory.create(CATEGORIES_ENDPOINT_ID) }.getOrNull()
        if (categoryRequest != null) {
            val categoryResponse = runCatching { executor.execute(categoryRequest) }.getOrNull()
            if (categoryResponse != null && categoryResponse.statusCode in 200..299 &&
                isJson(categoryResponse.contentType) && !categoryResponse.body.isNullOrBlank()) {
                val categoryRoot = runCatching { Json.parseToJsonElement(categoryResponse.body!!) }.getOrNull()
                val categoryItems = categoryRoot?.let(::extractCategoryCollection).orEmpty()
                categoryItems.forEach { value ->
                    val item = value as? JsonObject ?: return@forEach
                    val id = item.string("Id", "id")
                    val name = item.string("Name", "CategoryName", "name")
                    if (id.isNotBlank() && name.isNotBlank()) categories[id] = name
                }
            }
        }

        val resources = (root as? JsonObject)?.get("Resources") as? JsonObject
        val subjects = directorySubjects.toMutableMap().apply {
            putAll(resourceNames(resources, listOf("Subjects", "subjects"), ::subjectName))
        }
        return collection.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val categoryRef = item["Category"] ?: item["category"]
            val categoryObject = categoryRef as? JsonObject
            val categoryId = when (categoryRef) {
                is JsonPrimitive -> categoryRef.content.takeIf { it.toLongOrNull() != null }.orEmpty()
                is JsonObject -> categoryRef.string("Id", "id")
                else -> ""
            }
            val embeddedCategoryName = categoryObject?.string("Name", "CategoryName", "name").orEmpty()
            val directoryCategoryName = categories[categoryId].orEmpty()
            val literalCategoryName = (categoryRef as? JsonPrimitive)?.content
                ?.takeIf { it.toLongOrNull() == null }.orEmpty()
            val categoryName = embeddedCategoryName.ifBlank { directoryCategoryName }
                .ifBlank { literalCategoryName }
            val categoryReferenceShape = when (categoryRef) {
                null -> "missing"
                is JsonObject -> "object"
                is JsonPrimitive -> if (categoryRef.content.toLongOrNull() != null) "numeric-primitive" else "string-primitive"
                else -> "unsupported"
            }
            val categoryResolution = when {
                embeddedCategoryName.isNotBlank() -> "embedded-name"
                directoryCategoryName.isNotBlank() -> "directory-match"
                literalCategoryName.isNotBlank() -> "literal-label"
                categoryId.isNotBlank() -> "unresolved-id"
                else -> "missing-reference"
            }
            val lessonNumber = parseLessonNumber(item)
            val assessmentKind = assessmentKindForCategory(categoryName)
            // Keep lesson-bound agenda records even when their category is "Inne".
            // Unrelated school events without a lesson number remain excluded.
            if (assessmentKind == null && lessonNumber == null) return@mapNotNull null

            val text = item.string("Content", "content", "Text", "text", "Title", "title",
                "Name", "name", "Description", "description", "Topic", "topic")
            val subject = resolveSubject(item["Subject"] ?: item["subject"], subjects)
                .ifBlank { item.string("SubjectName", "subjectName") }
            if (text.isBlank() && subject.isBlank()) return@mapNotNull null
            val date = item.string("Date", "date", "Day", "day").take(10)
            val id = item.string("Id", "id").takeIf(String::isNotBlank)?.let { "librus-ex-$it" }
                ?: "librus-ex-" + URLEncoder.encode(
                    listOf(subject, text, date, categoryName).joinToString("|"), Charsets.UTF_8.name()
                )
            val time = item.string("TimeFrom", "Time", "time").take(5)
            LibrusHomework(
                id, subject, text, date, "",
                kind = assessmentKind ?: "homework",
                category = categoryName,
                time = time,
                lessonNumber = lessonNumber,
                categoryReferenceId = categoryId,
                categoryReferenceShape = categoryReferenceShape,
                categoryResolution = categoryResolution,
                categoryDirectoryName = directoryCategoryName
            )
        }.distinctBy { it.id }
    }

    private fun parseLessonNumber(item: JsonObject): Int? {
        fun number(value: JsonElement?): Int? = (value as? JsonPrimitive)
            ?.content?.trim()?.toIntOrNull()?.takeIf { it > 0 }

        val direct = listOf("LessonNumber", "LessonNo", "NrLekcji", "NumberOfLesson", "LessonNr")
            .firstNotNullOfOrNull { key -> number(item[key]) }
        if (direct != null) return direct

        val lesson = item["Lesson"] ?: item["lesson"]
        return when (lesson) {
            is JsonPrimitive -> number(lesson)
            is JsonObject -> listOf("Number", "LessonNumber", "LessonNo", "NrLekcji", "No")
                .firstNotNullOfOrNull { key -> number(lesson[key]) }
            else -> null
        }
    }

    private fun extractCategoryCollection(root: JsonElement): List<JsonElement>? {
        if (root is JsonArray) return root
        val obj = root as? JsonObject ?: return null
        return when (val value = obj["Categories"] ?: (obj["Resources"] as? JsonObject)?.get("Categories")) {
            is JsonArray -> value.toList()
            is JsonObject -> value.values.toList()
            else -> null
        }
    }

    private fun cachedOrUnavailable(): LibrusHomeworkResult =
        runCatching { cache?.read() }.getOrNull()?.let { LibrusHomeworkResult.Success(it, it.size, fromCache = true) }
            ?: LibrusHomeworkResult.Unavailable

    private fun parseAssignments(
        body: String?,
        directorySubjects: Map<String, String>,
        teacherSubjects: Map<String, String>
    ): Pair<List<LibrusHomework>, Int>? {
        if (body.isNullOrBlank()) return null
        val root = runCatching { Json.parseToJsonElement(body) }.getOrNull() ?: return null
        val collection = extractCollection(root) ?: return null
        val resources = (root as? JsonObject)?.get("Resources") as? JsonObject
        val subjects = directorySubjects.toMutableMap().apply {
            putAll(resourceNames(resources, listOf("Subjects", "subjects"), ::subjectName))
        }
        val users = loadUserDirectory().toMutableMap().apply {
            putAll(resourceNames(resources, listOf("Users", "users", "Teachers"), ::personName))
        }
        val parsed = collection.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val topic = item.string("Topic", "topic")
            val bodyText = item.string("Text", "text", "Content", "content")
            val text = listOf(topic, bodyText).filter(String::isNotBlank).joinToString(" — ")
            if (text.isBlank()) return@mapNotNull null
            val teacherRef = item["Teacher"]
            val teacherObject = teacherRef as? JsonObject
            val teacherId = teacherObject?.string("Id")
            val teacher = resolvePerson(teacherRef, users)
            val subjectRef = item["Subject"] ?: item["subject"]
            val lessonSubjectRef = (item["Lesson"] as? JsonObject)?.get("Subject")
                ?: (item["lesson"] as? JsonObject)?.get("Subject")
            val subject = resolveSubject(subjectRef, subjects)
                .ifBlank { resolveSubject(lessonSubjectRef, subjects) }
                .ifBlank { item.string("SubjectName", "subjectName") }
                .ifBlank { teacher.trim().lowercase(Locale.ROOT).let(teacherSubjects::get).orEmpty() }
            val date = item.string("DueDate", "dueDate", "Date", "date").take(10)
            val id = item.string("Id").takeIf(String::isNotBlank)?.let { "librus-hw-$it" }
                ?: "librus-hw-" + URLEncoder.encode(
                    listOf(topic, bodyText, date, teacherId.orEmpty()).joinToString("|"),
                    Charsets.UTF_8.name()
                )
            LibrusHomework(id, subject, text, date, teacher,
                categoryReferenceShape = "assignment-feed",
                categoryResolution = "not-provided-by-assignment-feed")
        }
        return parsed.distinctBy { it.id } to collection.size
    }

    private fun extractCollection(root: JsonElement, keys: List<String> = COLLECTION_KEYS): List<JsonElement>? {
        if (root is JsonArray) return root
        val obj = root as? JsonObject ?: return null
        for (source in listOfNotNull(obj, obj["Resources"] as? JsonObject)) {
            for (key in keys) {
                when (val value = source[key]) {
                    is JsonArray -> return value
                    is JsonObject -> {
                        val values = value.values.toList()
                        if (values.isEmpty() || values.all { it is JsonObject }) return values
                    }
                    else -> Unit
                }
            }
        }
        return null
    }

    private fun resourceNames(
        resources: JsonObject?,
        keys: List<String>,
        name: (JsonObject) -> String
    ): Map<String, String> {
        val result = mutableMapOf<String, String>()
        keys.forEach { key ->
            val bucket = resources?.get(key)
            val values = when (bucket) {
                is JsonArray -> bucket.toList()
                is JsonObject -> bucket.values.toList()
                else -> emptyList()
            }
            values.forEach { value ->
                val item = value as? JsonObject ?: return@forEach
                val id = item.string("Id", "id")
                val label = name(item)
                if (id.isNotBlank() && label.isNotBlank()) result[id] = label
            }
        }
        return result
    }

    /** Loads the same global subject directory used by the grades repository. */
    private fun loadSubjectDirectory(): Map<String, String> {
        val request = runCatching { requestFactory.create(SUBJECTS_ENDPOINT_ID) }.getOrNull()
            ?: return emptyMap()
        val response = runCatching { executor.execute(request) }.getOrNull()
            ?: return emptyMap()
        if (response.statusCode !in 200..299 ||
            !isJson(response.contentType) || response.body.isNullOrBlank()) {
            return emptyMap()
        }
        val root = runCatching { Json.parseToJsonElement(response.body!!) }.getOrNull()
            ?: return emptyMap()
        val collection = extractSubjectCollection(root) ?: return emptyMap()
        val result = mutableMapOf<String, String>()
        collection.forEach { value ->
            val item = value as? JsonObject ?: return@forEach
            val id = item.string("Id", "id")
            val name = subjectName(item)
            if (id.isNotBlank() && name.isNotBlank()) result[id] = name
        }
        return result
    }

    private fun extractSubjectCollection(root: JsonElement): List<JsonElement>? {
        if (root is JsonArray) return root
        val obj = root as? JsonObject ?: return null
        for (source in listOfNotNull(obj, obj["Resources"] as? JsonObject)) {
            for (key in listOf("Subjects", "subjects", "Items")) {
                when (val value = source[key]) {
                    is JsonArray -> return value
                    is JsonObject -> return value.values.toList()
                    else -> Unit
                }
            }
        }
        return null
    }


    /** Loads the global user directory to resolve teachers represented only by IDs. */
    private fun loadUserDirectory(): Map<String, String> {
        val request = runCatching { requestFactory.create(USERS_ENDPOINT_ID) }.getOrNull()
            ?: return emptyMap()
        val response = runCatching { executor.execute(request) }.getOrNull()
            ?: return emptyMap()
        if (response.statusCode !in 200..299 ||
            !isJson(response.contentType) || response.body.isNullOrBlank()) {
            return emptyMap()
        }
        val root = runCatching { Json.parseToJsonElement(response.body!!) }.getOrNull()
            ?: return emptyMap()
        val collection = extractUserCollection(root) ?: return emptyMap()
        val result = mutableMapOf<String, String>()
        collection.forEach { value ->
            val item = value as? JsonObject ?: return@forEach
            val id = item.string("Id", "id")
            val name = personName(item)
            if (id.isNotBlank() && name.isNotBlank()) result[id] = name
        }
        return result
    }

    private fun extractUserCollection(root: JsonElement): List<JsonElement>? {
        if (root is JsonArray) return root
        val obj = root as? JsonObject ?: return null
        for (source in listOfNotNull(obj, obj["Resources"] as? JsonObject)) {
            for (key in listOf("Users", "users", "Items")) {
                when (val value = source[key]) {
                    is JsonArray -> return value
                    is JsonObject -> return value.values.toList()
                    else -> Unit
                }
            }
        }
        return null
    }

    private fun resolveSubject(value: JsonElement?, resources: Map<String, String>): String {
        return when (value) {
            is JsonPrimitive -> {
                val reference = value.content.trim()
                resources[reference] ?: reference.takeIf { it.toLongOrNull() == null }.orEmpty()
            }
            is JsonObject -> {
                subjectName(value).ifBlank {
                    (value.string("Id", "id")).let(resources::get).orEmpty()
                }
            }
            else -> ""
        }
    }

    private fun resolvePerson(value: JsonElement?, resources: Map<String, String>): String {
        if (value is JsonPrimitive) {
            val reference = value.content.trim()
            return resources[reference] ?: reference.takeIf { it.toLongOrNull() == null }.orEmpty()
        }
        val obj = value as? JsonObject ?: return ""
        return personName(obj).ifBlank { obj.string("Id", "id").let(resources::get).orEmpty() }
    }

    private fun subjectName(item: JsonObject): String =
        item.string("Name", "name", "Short", "ShortName")

    private fun personName(item: JsonObject): String {
        val first = item.string("FirstName")
        val last = item.string("LastName")
        return listOf(first, last).filter(String::isNotBlank).joinToString(" ")
            .ifBlank { item.string("Name", "name") }
    }

    private fun JsonObject.string(vararg names: String): String =
        names.firstNotNullOfOrNull { name ->
            (this[name] as? JsonPrimitive)?.takeIf { it.isString || it.content.toLongOrNull() != null }
                ?.content?.trim()
        }.orEmpty()

    private fun isJson(value: String?): Boolean =
        value?.substringBefore(';')?.trim()?.equals("application/json", ignoreCase = true) == true

    companion object {
        /**
         * Infer a subject conservatively: only
         * when every observed lesson for that teacher has the same subject.
         */
        fun teacherSubjectMap(week: LibrusTimetableWeek?): Map<String, String> =
            teacherSubjectMap(listOfNotNull(week))

        fun teacherSubjectMap(weeks: List<LibrusTimetableWeek>): Map<String, String> {
            val subjectsByTeacher = mutableMapOf<String, MutableSet<String>>()
            weeks.forEach { week ->
                week.days.values.flatten().forEach { lesson ->
                    val teacher = lesson.teacher.trim().lowercase(Locale.ROOT)
                    val subject = lesson.subject.trim()
                    if (teacher.isNotBlank() && subject.isNotBlank()) {
                        subjectsByTeacher.getOrPut(teacher) { linkedSetOf() }.add(subject)
                    }
                }
            }
            return subjectsByTeacher.mapNotNull { (teacher, subjects) ->
                subjects.singleOrNull()?.let { teacher to it }
            }.toMap()
        }

        const val ENDPOINT_ID = "homework-assignments"
        const val SUBJECTS_ENDPOINT_ID = "subjects"
        const val USERS_ENDPOINT_ID = "users"
        const val AGENDA_ENDPOINT_ID = "homeworks-agenda"
        const val CATEGORIES_ENDPOINT_ID = "homeworks-categories"
        private fun assessmentKindForCategory(category: String): String? {
            val normalized = category.trim().lowercase(Locale.ROOT)
                .replace('ó', 'o')
                .replace('ł', 'l')
            return when {
                "kartkow" in normalized -> "kartkowka"
                "sprawdzian" in normalized || "egzamin" in normalized ||
                    "dyktand" in normalized || normalized == "test" -> "sprawdzian"
                else -> null
            }
        }
        private val COLLECTION_KEYS = listOf("HomeWorkAssignments", "homeWorkAssignments", "Items")
        private val AGENDA_COLLECTION_KEYS = listOf("HomeWorks", "homeWorks", "Items")
    }
}
