package pl.mojaszkola.app.protocol

import java.io.IOException
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.Request
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class LibrusGrade(
    val id: String, val value: String, val subject: String, val category: String,
    val date: String, val semester: String, val teacher: String, val comment: String,
    val sourceType: String = "standard",
    val addedDate: String = "",
    val percentage: Double? = null,
    val weight: Double = 1.0,
    val countsToAverage: Boolean = false,
    val plusValue: Double = 0.5,
    val minusValue: Double = 0.25,
    val countZero: Boolean = false,
    val isForecast: Boolean = false,
    val isFinalGrade: Boolean = false
)

@Serializable
data class LibrusGradesCacheSnapshot(
    val grades: List<LibrusGrade>,
    val pageCount: Int
)

interface LibrusGradesCache {
    fun read(): LibrusGradesCacheSnapshot?
    fun write(snapshot: LibrusGradesCacheSnapshot)
}

sealed interface LibrusGradesResult {
    data class Success(val grades: List<LibrusGrade>, val pageCount: Int, val fromCache: Boolean = false) : LibrusGradesResult
    data object Unauthorized : LibrusGradesResult
    data object Unavailable : LibrusGradesResult
    data object Unknown : LibrusGradesResult
}

/** Loads standard grades and follows only bounded, same-origin Pages.Next links. */
class LibrusGradesRepository(
    private val requestFactory: ProtocolRequestFactory,
    private val executor: LibrusAuthenticationExecutor,
    private val cache: LibrusGradesCache? = null
) {
    fun load(): LibrusGradesResult {
        val endpoint = requestFactory.endpoint(ENDPOINT_ID) ?: return LibrusGradesResult.Unknown
        val first = try { requestFactory.create(ENDPOINT_ID) }
        catch (_: CatalogValidationException) { return LibrusGradesResult.Unknown }
        val origin = first.url
        val visited = mutableSetOf<String>()
        val rawGrades = mutableListOf<JsonObject>()
        val subjectNames = mutableMapOf<String, String>()
        val teacherNames = mutableMapOf<String, String>()
        var current = first
        var pages = 0
        val maxPages = endpoint.pagination?.maxPages ?: DEFAULT_MAX_PAGES

        while (pages < maxPages) {
            val url = current.url
            if (!isTrustedCollectionUrl(origin, url) || !visited.add(url.toString())) {
                return LibrusGradesResult.Unknown
            }
            val response = try { executor.execute(current) }
            catch (_: IOException) { return cachedOrUnavailable() }
            catch (_: CatalogValidationException) { return LibrusGradesResult.Unknown }
            when {
                response.statusCode == 401 -> return LibrusGradesResult.Unauthorized
                response.statusCode == 403 -> return LibrusGradesResult.Unknown
                response.statusCode in 500..599 -> return cachedOrUnavailable()
                response.statusCode !in 200..299 -> return LibrusGradesResult.Unknown
                response.contentType?.substringBefore(';')?.trim()
                    ?.equals("application/json", true) != true -> return LibrusGradesResult.Unknown
            }
            val root = response.body?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
                ?: return LibrusGradesResult.Unknown
            val collection = extractCollection(root) ?: return LibrusGradesResult.Unknown
            collection.items.forEach { raw ->
                (raw as? JsonObject)?.let(rawGrades::add)
            }
            collectSubjects(collection.resources, subjectNames)
            collectPeople(collection.resources, teacherNames)
            pages++
            val next = nextPageUrl(root)
            if (next == null) {
                loadSubjectDirectory(subjectNames)
                loadPeopleDirectory(teacherNames)
                val categorySettings = if (rawGrades.isNotEmpty()) loadStandardGradeCategories() else emptyMap()
                val gradingSettings = if (rawGrades.isNotEmpty()) loadGradingSettings() else GradingSettings()
                val standard = rawGrades.mapNotNull { parseGrade(it, subjectNames, teacherNames, categorySettings, gradingSettings) }
                val result = loadAdditionalSources(standard, pages, subjectNames, teacherNames)
                if (result is LibrusGradesResult.Success) {
                    runCatching { cache?.write(LibrusGradesCacheSnapshot(result.grades, result.pageCount)) }
                }
                return result
            }
            val nextUrl = url.resolve(next) ?: return LibrusGradesResult.Unknown
            if (!isTrustedCollectionUrl(origin, nextUrl)) return LibrusGradesResult.Unknown
            current = Request.Builder().url(nextUrl).header("Accept", "application/json").get().build()
        }
        return LibrusGradesResult.Unknown
    }


    private fun cachedOrUnavailable(): LibrusGradesResult {
        val snapshot = runCatching { cache?.read() }.getOrNull()
            ?: return LibrusGradesResult.Unavailable
        return LibrusGradesResult.Success(snapshot.grades, snapshot.pageCount, fromCache = true)
    }

    /**
     * Loads optional Librus grade collections. Point and
     * descriptive grades are gated by the school's Units flags; text and
     * behaviour grades are independent collections. Optional source failures
     * never turn a valid standard-grade response into an empty result.
     */
    private fun loadAdditionalSources(
        standard: List<LibrusGrade>,
        pageCount: Int,
        subjectNames: Map<String, String>,
        teacherNames: Map<String, String>
    ): LibrusGradesResult {
        val grades = standard.toMutableList()
        val units = executeEndpoint("units")
        if (units?.statusCode == 401) return LibrusGradesResult.Unauthorized
        val flags = units?.body?.let { body ->
            runCatching { Json.parseToJsonElement(body) }.getOrNull()?.let(::gradeUnitFlags)
        } ?: GradeUnitFlags(null, null)

        if (flags.point == true) {
            val result = loadSource("grades-point", "point", subjectNames, teacherNames)
            if (result.unauthorized) return LibrusGradesResult.Unauthorized
            result.grades.forEach(grades::add)
        }
        if (flags.descriptive == true) {
            val result = loadSource("grades-descriptive", "descriptive", subjectNames, teacherNames)
            if (result.unauthorized) return LibrusGradesResult.Unauthorized
            result.grades.forEach(grades::add)
        }
        val text = loadSource("grades-text", "text", subjectNames, teacherNames)
        if (text.unauthorized) return LibrusGradesResult.Unauthorized
        text.grades.forEach(grades::add)

        val behaviour = loadSource("grades-behaviour", "behaviour", subjectNames, teacherNames)
        if (behaviour.unauthorized) return LibrusGradesResult.Unauthorized
        behaviour.grades.forEach(grades::add)

        return LibrusGradesResult.Success(grades.distinctBy { it.id }, pageCount)
    }

    private data class GradeUnitFlags(val point: Boolean?, val descriptive: Boolean?)
    private data class AdditionalSourceResult(
        val grades: List<LibrusGrade> = emptyList(),
        val unauthorized: Boolean = false
    )

    private fun gradeUnitFlags(root: JsonElement): GradeUnitFlags {
        val point = mutableListOf<Boolean>()
        val descriptive = mutableListOf<Boolean>()
        fun walk(value: JsonElement) {
            when (value) {
                is JsonObject -> value.forEach { (key, child) ->
                    if (key == "PointGradesEnabled" && child is JsonPrimitive &&
                        (child.content == "true" || child.content == "false")) {
                        point += child.content == "true"
                    }
                    if (key == "DescriptiveGradesEnabled" && child is JsonPrimitive &&
                        (child.content == "true" || child.content == "false")) {
                        descriptive += child.content == "true"
                    }
                    walk(child)
                }
                is JsonArray -> value.forEach(::walk)
                else -> Unit
            }
        }
        walk(root)
        return GradeUnitFlags(point.takeIf { it.isNotEmpty() }?.any { it },
            descriptive.takeIf { it.isNotEmpty() }?.any { it })
    }

    private fun loadSource(
        endpointId: String,
        sourceType: String,
        directorySubjects: Map<String, String>,
        directoryTeachers: Map<String, String>
    ): AdditionalSourceResult {
        val response = executeEndpoint(endpointId) ?: return AdditionalSourceResult()
        if (response.statusCode == 401) return AdditionalSourceResult(unauthorized = true)
        if (response.statusCode !in 200..299 ||
            response.contentType?.substringBefore(';')?.trim()?.equals("application/json", true) != true) {
            return AdditionalSourceResult()
        }
        val root = response.body?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
            ?: return AdditionalSourceResult()
        val collection = extractNamedCollection(root, listOf("Grades", "grades", "Items"))
            ?: return AdditionalSourceResult()
        val subjects = directorySubjects.toMutableMap()
        collectSubjects((root as? JsonObject)?.get("Resources") as? JsonObject, subjects)
        val teachers = directoryTeachers.toMutableMap()
        collectPeople((root as? JsonObject)?.get("Resources") as? JsonObject, teachers)

        val pointCategories = if (sourceType == "point" && collection.isNotEmpty()) {
            loadPointGradeCategories()
        } else emptyMap()
        val categoryNames = if (collection.isEmpty()) emptyMap() else when (sourceType) {
            "point" -> pointCategories.mapValues { it.value.name }
            "descriptive" -> loadLookup("grades-descriptive-skills", "Skills", "Name")
            "text" -> loadLookup("grades-text-categories", "Categories", "Name")
            "behaviour" -> loadLookup("grades-behaviour-types", "Types", "Shortcut", "ShortName", "Symbol", "Name")
            else -> emptyMap()
        }
        val commentNames = if (collection.isEmpty()) emptyMap() else when (sourceType) {
            "point" -> loadLookup("grades-point-comments", "Comments", "Text")
            "descriptive" -> loadLookup("grades-descriptive-comments", "Comments", "Text")
            "behaviour" -> loadLookup("grades-behaviour-comments", "Comments", "Text")
            else -> emptyMap()
        }
        val parsed = collection.mapNotNull { raw ->
            val item = raw as? JsonObject ?: return@mapNotNull null
            parseAdditionalGrade(
                item, sourceType, subjects, categoryNames, commentNames, teachers,
                pointCategories.mapValues { it.value.maxPoints }
            )
        }
        return AdditionalSourceResult(parsed)
    }

    /** Resolves Subject references represented only by IDs using the global directory. */
    private fun loadSubjectDirectory(target: MutableMap<String, String>) {
        val response = executeEndpoint("subjects") ?: return
        if (response.statusCode !in 200..299 ||
            response.contentType?.substringBefore(';')?.trim()?.equals("application/json", true) != true) {
            return
        }
        val root = response.body?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
            ?: return
        val values = extractNamedCollection(root, listOf("Subjects", "subjects", "Items")) ?: return
        values.forEach { element ->
            val item = element as? JsonObject ?: return@forEach
            val id = item.string("Id") ?: item.string("id") ?: return@forEach
            val name = item.string("Name") ?: item.string("name") ?: item.string("Short")
            if (!name.isNullOrBlank()) target[id] = name
        }
    }

    /** Resolves author/teacher IDs returned by grade endpoints through Librus Users. */
    private fun loadPeopleDirectory(target: MutableMap<String, String>) {
        val response = executeEndpoint("users") ?: return
        if (response.statusCode !in 200..299 ||
            response.contentType?.substringBefore(';')?.trim()?.equals("application/json", true) != true) return
        val root = response.body?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } ?: return
        val values = extractNamedCollection(root, listOf("Users", "users", "Teachers", "Items")) ?: return
        collectPeople(JsonArray(values), target)
    }

    private fun collectPeople(resources: JsonObject?, target: MutableMap<String, String>) {
        if (resources == null) return
        collectPeople(resources["Users"] ?: resources["users"] ?: resources["Teachers"], target)
    }

    private fun collectPeople(collection: JsonElement?, target: MutableMap<String, String>) {
        val values = when (collection) {
            is JsonArray -> collection.toList()
            is JsonObject -> collection.values.toList()
            else -> emptyList()
        }
        values.forEach { element ->
            val item = element as? JsonObject ?: return@forEach
            val id = item.string("Id") ?: item.string("id") ?: return@forEach
            val fullName = listOf(item.string("FirstName"), item.string("LastName"))
                .filterNotNull().filter(String::isNotBlank).joinToString(" ")
                .ifBlank { item.string("Name") ?: item.string("name").orEmpty() }
            if (fullName.isNotBlank()) target[id] = fullName
        }
    }

    private fun executeEndpoint(endpointId: String): LibrusAuthenticationHttpResponse? {
        val request = runCatching { requestFactory.create(endpointId) }.getOrNull() ?: return null
        return runCatching { executor.execute(request) }.getOrNull()
    }

    private fun extractNamedCollection(root: JsonElement, names: List<String>): List<JsonElement>? {
        if (root is JsonArray) return root
        val obj = root as? JsonObject ?: return null
        val value = names.firstNotNullOfOrNull { obj[it] } ?: return null
        return when (value) {
            is JsonArray -> value
            is JsonObject -> JsonArray(value.values.toList())
            else -> null
        }
    }

    private data class PointGradeCategoryInfo(val name: String, val maxPoints: Double?)

    private fun loadPointGradeCategories(): Map<String, PointGradeCategoryInfo> {
        val response = executeEndpoint("grades-point-categories") ?: return emptyMap()
        if (response.statusCode !in 200..299 ||
            response.contentType?.substringBefore(';')?.trim()?.equals("application/json", true) != true) {
            return emptyMap()
        }
        val root = response.body?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
            ?: return emptyMap()
        val values = extractNamedCollection(root, listOf("Categories")) ?: return emptyMap()
        return values.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val id = item.string("Id") ?: return@mapNotNull null
            id to PointGradeCategoryInfo(
                name = item.string("Name").orEmpty(),
                maxPoints = item.number("ValueTo")
            )
        }.toMap()
    }

    private fun loadLookup(
        endpointId: String,
        collectionName: String,
        vararg labelFields: String
    ): Map<String, String> {
        val response = executeEndpoint(endpointId) ?: return emptyMap()
        if (response.statusCode !in 200..299 ||
            response.contentType?.substringBefore(';')?.trim()?.equals("application/json", true) != true) {
            return emptyMap()
        }
        val root = response.body?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
            ?: return emptyMap()
        val values = extractNamedCollection(root, listOf(collectionName)) ?: return emptyMap()
        return values.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val id = item.string("Id") ?: return@mapNotNull null
            val label = labelFields.firstNotNullOfOrNull { item.string(it)?.takeIf(String::isNotBlank) }
                ?: return@mapNotNull null
            id to label
        }.toMap()
    }

    private fun parseAdditionalGrade(
        item: JsonObject,
        sourceType: String,
        subjects: Map<String, String>,
        categories: Map<String, String>,
        comments: Map<String, String>,
        directoryTeachers: Map<String, String>,
        pointCategoryMaxPoints: Map<String, Double?>
    ): LibrusGrade? {
        if (sourceType == "text" && item["ShowInGradesView"] == JsonPrimitive(false)) return null
        val categoryRef = item["Category"] as? JsonObject
        val categoryId = categoryRef?.string("Id")
            ?: (item["Skill"] as? JsonObject)?.string("Id")
            ?: (item["BehaviourGrade"] as? JsonObject)?.string("Id")
        val category = categoryId?.let(categories::get)
            ?: categoryRef?.string("Name") ?: categoryRef?.string("name")
            ?: item.string("CategoryName").orEmpty()

        val subjectRef = item["Subject"] ?: item["subject"]
        val subjectObject = subjectRef as? JsonObject
        val subjectId = subjectObject?.string("Id") ?: subjectObject?.string("id")
        var subject = when (subjectRef) {
            is JsonPrimitive -> subjects[subjectRef.content] ?: subjectRef.content
            is JsonObject -> subjectObject?.string("Name") ?: subjectObject?.string("name")
                ?: subjectObject?.string("Short") ?: subjectId?.let(subjects::get).orEmpty()
            else -> item.string("SubjectName") ?: item.string("subjectName").orEmpty()
        }.ifBlank {
            val lessonSubject = (item["Lesson"] as? JsonObject)?.get("Subject")
            when (lessonSubject) {
                is JsonPrimitive -> subjects[lessonSubject.content] ?: lessonSubject.content
                is JsonObject -> lessonSubject.string("Name") ?: lessonSubject.string("name")
                    ?: lessonSubject.string("Short")
                    ?: (lessonSubject.string("Id") ?: lessonSubject.string("id"))?.let(subjects::get)
                else -> null
            }.orEmpty()
        }.trim()

        val rawValue: String = when (sourceType) {
            "descriptive" -> item.string("Map") ?: item.string("RealGradeValue").orEmpty()
            "text" -> item.string("Grade")?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
            "behaviour" -> {
                subject = "Zachowanie"
                val behaviour = item["BehaviourGrade"] as? JsonObject
                val behaviourId = behaviour?.string("Id")
                listOf("ShortName", "Shortcut", "Symbol", "Grade").firstNotNullOfOrNull { item.string(it)?.takeIf(String::isNotBlank) }
                    ?: listOf("ShortName", "Shortcut", "Symbol", "Name", "Value").firstNotNullOfOrNull { behaviour?.string(it)?.takeIf(String::isNotBlank) }
                    ?: behaviourId?.let(categories::get).orEmpty()
            }
            else -> {
                val grade = item["Grade"] ?: item["GradeValue"] ?: item["Value"] ?: item["Text"]
                when (grade) {
                    is JsonObject -> grade.string("Value") ?: grade.string("Name") ?: grade.string("Symbol") ?: grade.string("Text").orEmpty()
                    is JsonPrimitive -> grade.content
                    else -> ""
                }
            }
        }.trim()
        if (rawValue.isBlank()) return null

        val commentIds = (item["Comments"] as? JsonArray)?.mapNotNull { entry ->
            if (entry is JsonObject) entry.string("Id") else (entry as? JsonPrimitive)?.content
        }.orEmpty()
        val directComment = item.string("Comment") ?: item.string("Description").orEmpty()
        val resolvedComments = commentIds.mapNotNull(comments::get).filter(String::isNotBlank).joinToString("; ")
        val comment = listOf(directComment, resolvedComments).filter(String::isNotBlank).joinToString(" · ")
        val date = normalizeAdditionalDate(item.string("Date") ?: item.string("AddDate") ?: item.string("AddedDate").orEmpty())
        val addedDate = normalizeAdditionalDate(
            item.string("AddDate") ?: item.string("AddedDate") ?: item.string("Created") ?: item.string("CreatedAt").orEmpty()
        )
        val teacher = resolvePersonName(item, directoryTeachers)
        val pointValue = if (sourceType == "point") item.number("GradeValue") else null
        val maxPoints = categoryId?.let(pointCategoryMaxPoints::get)
        val percentage = if (pointValue != null && maxPoints != null &&
            maxPoints > 0.0 && pointValue >= 0.0 && pointValue <= maxPoints) {
            pointValue / maxPoints * 100.0
        } else null
        val id = item.string("Id")?.let { "librus-$sourceType-$it" }
            ?: "librus-$sourceType-" + java.net.URLEncoder.encode(
                listOf(subject, date, rawValue, category).joinToString("|"), Charsets.UTF_8.name()
            )
        return LibrusGrade(
            id, rawValue, subject, category, date,
            item.string("Semester") ?: item.string("Term").orEmpty(),
            teacher, comment, sourceType, addedDate, percentage
        )
    }

    private fun normalizeAdditionalDate(raw: String): String {
        if (raw.isBlank()) return ""
        val match = Regex("^(\\d{1,2})[./-](\\d{1,2})[./-](\\d{4})").find(raw.trim())
            ?: return raw.trim().take(10)
        return "${match.groupValues[3]}-${match.groupValues[2].toInt().toString().padStart(2, '0')}-${match.groupValues[1].toInt().toString().padStart(2, '0')}"
    }

    private fun isTrustedCollectionUrl(origin: HttpUrl, candidate: HttpUrl): Boolean {
        val host = candidate.host.lowercase()
        val trusted = host == "librus.pl" || host.endsWith(".librus.pl")
        return candidate.isHttps && trusted && candidate.port == 443 &&
            candidate.username.isEmpty() && candidate.password.isEmpty() &&
            candidate.fragment == null &&
            "${candidate.scheme}://${candidate.host}:${candidate.port}" ==
                "${origin.scheme}://${origin.host}:${origin.port}" &&
            candidate.encodedPath == origin.encodedPath
    }

    private data class Collection(val items: List<JsonElement>, val resources: JsonObject?)

    private fun extractCollection(root: JsonElement): Collection? {
        if (root is JsonArray) return Collection(root, null)
        val obj = root as? JsonObject ?: return null
        val value = obj["Grades"] ?: obj["grades"] ?: obj["Items"] ?: return null
        val items = when (value) {
            is JsonArray -> value
            is JsonObject -> JsonArray(value.values.toList())
            else -> return null
        }
        return Collection(items, obj["Resources"] as? JsonObject)
    }

    private fun nextPageUrl(root: JsonElement): String? {
        val pages = (root as? JsonObject)?.get("Pages") as? JsonObject ?: return null
        return when (val next = pages["Next"]) {
            null, JsonNull -> null
            is JsonPrimitive -> next.content.takeIf(String::isNotBlank)
            is JsonObject -> (next["Url"] as? JsonPrimitive)?.content?.takeIf(String::isNotBlank)
            else -> null
        }
    }

    private fun collectSubjects(resources: JsonObject?, target: MutableMap<String, String>) {
        listOf("Subjects", "subjects").forEach { key ->
            val bucket = resources?.get(key) ?: return@forEach
            val values = when (bucket) {
                is JsonArray -> bucket.toList()
                is JsonObject -> bucket.values.toList()
                else -> emptyList()
            }
            values.forEach { value ->
                val item = value as? JsonObject ?: return@forEach
                val id = item.string("Id") ?: item.string("id") ?: return@forEach
                val name = item.string("Name") ?: item.string("name") ?: item.string("Short")
                if (!name.isNullOrBlank()) target[id] = name
            }
        }
    }

    private data class GradeCategorySettings(val weight: Double, val countsToAverage: Boolean)
    private data class GradingSettings(val plusValue: Double = 0.5, val minusValue: Double = 0.25, val countZero: Boolean = false)

    private fun loadStandardGradeCategories(): Map<String, GradeCategorySettings> {
        val response = executeEndpoint("grades-categories") ?: return emptyMap()
        if (response.statusCode !in 200..299 || response.contentType?.substringBefore(';')?.trim()?.equals("application/json", true) != true) return emptyMap()
        val root = response.body?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } ?: return emptyMap()
        val values = extractNamedCollection(root, listOf("Categories")) ?: return emptyMap()
        return values.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val id = item.string("Id") ?: return@mapNotNull null
            val weight = item.number("Weight") ?: 1.0
            val counts = (item["CountToTheAverage"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
            id to GradeCategorySettings(weight, counts)
        }.toMap()
    }

    private fun loadGradingSettings(): GradingSettings {
        val response = executeEndpoint("grading-system") ?: return GradingSettings()
        if (response.statusCode !in 200..299 || response.contentType?.substringBefore(';')?.trim()?.equals("application/json", true) != true) return GradingSettings()
        val root = response.body?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonObject ?: return GradingSettings()
        val settings = (root["GradingSystem"] as? JsonObject) ?: root
        return GradingSettings(
            plusValue = settings.number("plusValue")?.let { kotlin.math.abs(it) } ?: 0.5,
            minusValue = settings.number("minusValue")?.let { kotlin.math.abs(it) } ?: 0.25,
            countZero = (settings["countZero"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
        )
    }

    private fun parseGrade(
        item: JsonObject,
        subjects: Map<String, String>,
        teachers: Map<String, String>,
        categorySettings: Map<String, GradeCategorySettings>,
        gradingSettings: GradingSettings
    ): LibrusGrade? {
        val raw = item["Grade"] ?: item["grade"] ?: item["Value"] ?: item["value"] ?:
            item["GradeValue"] ?: item["Number"] ?: item["Symbol"] ?: item["Text"] ?: item["Name"] ?: return null
        val value = when (raw) {
            is JsonObject -> raw.string("Value") ?: raw.string("Name") ?: raw.string("Symbol") ?: raw.string("Text")
            is JsonPrimitive -> raw.content
            else -> null
        }?.trim()?.takeIf(String::isNotEmpty) ?: return null

        val subjectRef = item["Subject"] ?: item["subject"]
        val subjectObject = subjectRef as? JsonObject
        val subjectId = subjectObject?.string("Id") ?: subjectObject?.string("id")
        val subject = when (subjectRef) {
            is JsonPrimitive -> subjects[subjectRef.content] ?: subjectRef.content
            is JsonObject -> subjectObject?.string("Name") ?: subjectObject?.string("name") ?:
                subjectObject?.string("Short") ?: subjectId?.let(subjects::get).orEmpty()
            else -> item.string("SubjectName") ?: item.string("subjectName").orEmpty()
        }.ifBlank {
            val lessonSubject = (item["Lesson"] as? JsonObject)?.get("Subject")
            when (lessonSubject) {
                is JsonPrimitive -> subjects[lessonSubject.content] ?: lessonSubject.content
                is JsonObject -> lessonSubject.string("Name") ?: lessonSubject.string("name") ?:
                    lessonSubject.string("Short") ?:
                    (lessonSubject.string("Id") ?: lessonSubject.string("id"))?.let(subjects::get)
                else -> null
            }.orEmpty()
        }.trim()
        val categoryValue = item["Category"] ?: item["GradeCategory"] ?: item["Type"]
        val categoryId = (categoryValue as? JsonObject)?.string("Id")
        val category = when (categoryValue) {
            is JsonObject -> categoryValue.string("Name") ?: categoryValue.string("name") ?: categoryValue.string("Description").orEmpty()
            is JsonPrimitive -> categoryValue.content
            else -> ""
        }.trim()
        val categoryObject = categoryValue as? JsonObject
        val categoryRule = categoryId?.let(categorySettings::get)
        val embeddedCount = (item["CountToTheAverage"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
            ?: (categoryObject?.get("CountToTheAverage") as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
        val categoryKey = category.lowercase(java.util.Locale.ROOT)
            .replace('ą', 'a').replace('ć', 'c').replace('ę', 'e')
            .replace('ł', 'l').replace('ń', 'n').replace('ó', 'o')
            .replace('ś', 's').replace('ź', 'z').replace('ż', 'z')
        val isForecast = listOf(
            "IsSemesterProposition", "IsFinalProposition"
        ).any { key -> (item[key] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() == true } ||
            categoryKey.contains("przewidywan") || categoryKey.contains("proponowan")
        val isFinalGrade = !isForecast && (
            listOf("IsSemester", "IsFinal").any { key ->
                (item[key] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() == true
            } || listOf("srodrocz", "roczn", "koncow", "semestraln").any(categoryKey::contains)
        )
        val countsToAverage = embeddedCount ?: categoryRule?.countsToAverage ?: false
        val categoryWeight = categoryRule?.weight ?: categoryObject?.number("Weight") ?: 1.0
        val teacher = resolvePersonName(item, teachers).trim()
        val commentValue = item["Comment"] ?: item["Comments"] ?: item["Description"]
        val comment = when (commentValue) {
            is JsonObject -> commentValue.string("Content") ?: commentValue.string("Text") ?: commentValue.string("Name").orEmpty()
            is JsonPrimitive -> commentValue.content
            is JsonArray -> commentValue.mapNotNull { element ->
                (element as? JsonObject)?.string("Text") ?: (element as? JsonPrimitive)?.content
            }.joinToString("; ")
            else -> ""
        }.trim()
        val dateRaw = item.string("Date") ?: item.string("date") ?: item.string("AddDate") ?:
            item.string("AddedDate") ?: item.string("Created") ?: item.string("CreatedAt").orEmpty()
        val date = normalizeDate(dateRaw)
        val addedDate = normalizeDate(
            item.string("AddDate") ?: item.string("AddedDate") ?: item.string("Created") ?: item.string("CreatedAt").orEmpty()
        )
        val term = item["Semester"] ?: item["Term"] ?: item["Period"]
        val semester = when (term) {
            is JsonObject -> term.string("Name") ?: term.string("name") ?: term.string("Number").orEmpty()
            is JsonPrimitive -> term.content
            else -> ""
        }.trim()
        val id = item.string("Id")?.let { "librus-standard-$it" } ?: run {
            val stable = listOf(subject, date, value, category).joinToString("|")
            "librus-standard-" + java.net.URLEncoder.encode(stable, Charsets.UTF_8.name())
        }
        return LibrusGrade(
            id, value, subject, category, date, semester, teacher, comment,
            addedDate = addedDate,
            weight = categoryWeight,
            countsToAverage = countsToAverage && !isForecast && !isFinalGrade,
            plusValue = gradingSettings.plusValue,
            minusValue = gradingSettings.minusValue,
            countZero = gradingSettings.countZero,
            isForecast = isForecast,
            isFinalGrade = isFinalGrade
        )
    }

    private fun normalizeDate(raw: String): String {
        if (raw.isBlank()) return ""
        val match = Regex("^(\\d{1,2})[./-](\\d{1,2})[./-](\\d{4})").find(raw.trim())
            ?: return raw.trim().take(10)
        return "${match.groupValues[3]}-${match.groupValues[2].toInt().toString().padStart(2, '0')}-${match.groupValues[1].toInt().toString().padStart(2, '0')}"
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.content

    private fun JsonObject.number(key: String): Double? =
        string(key)?.replace(',', '.')?.toDoubleOrNull()

    private fun resolvePersonName(item: JsonObject, directory: Map<String, String>): String =
        listOf("Teacher", "AddedBy", "Author", "AddedByUser", "CreatedBy", "User")
            .firstNotNullOfOrNull { key ->
                val ref = item[key]?.takeUnless { it is JsonNull } ?: return@firstNotNullOfOrNull null
                val name = when (ref) {
                    is JsonPrimitive -> {
                        val raw = ref.content.trim()
                        val id = raw.trimEnd('/').substringAfterLast('/')
                        directory[raw] ?: directory[id] ?: raw
                    }
                    is JsonObject -> {
                        val first = ref.string("FirstName").orEmpty()
                        val last = ref.string("LastName").orEmpty()
                        val embeddedName = listOf(first, last).filter(String::isNotBlank).joinToString(" ")
                            .ifBlank { ref.string("Name").orEmpty().ifBlank { ref.string("name").orEmpty() } }
                        embeddedName.ifBlank {
                            (ref.string("Id") ?: ref.string("id"))?.let(directory::get).orEmpty()
                        }
                    }
                    else -> ""
                }
                name.takeIf(String::isNotBlank)
            }.orEmpty()

    companion object {
        const val ENDPOINT_ID = "grades-standard"
        private const val DEFAULT_MAX_PAGES = 100
    }
}
