package pl.mojaszkola.app.protocol

import android.util.Log
import okhttp3.Request

/**
 * Reuses only successful JSON responses for global Subjects/Users directories,
 * and only within one synchronization operation.
 *
 * The exact URL is the cache key, so different query parameters are never merged.
 * No error, empty, HTML, or non-JSON response is cached.
 */
internal class LibrusSyncRequestCacheExecutor(
    private val delegate: LibrusAuthenticationExecutor,
    private val onDirectoryCacheHit: (String) -> Unit = {}
) : LibrusAuthenticationExecutor {
    private val directoryResponses = linkedMapOf<String, LibrusAuthenticationHttpResponse>()

    val directoryCacheHitCount: Int
        @Synchronized get() = cacheHits

    private var cacheHits: Int = 0

    @Synchronized
    override fun execute(request: Request): LibrusAuthenticationHttpResponse {
        val endpoint = cacheableDirectoryEndpoint(request)
        val key = endpoint?.let { request.url.toString() }
        if (key != null) {
            directoryResponses[key]?.let { cached ->
                cacheHits++
                onDirectoryCacheHit(endpoint)
                return cached
            }
        }

        val response = delegate.execute(request)
        if (key != null && response.statusCode in 200..299 &&
            response.contentType?.substringBefore(';')?.trim()
                ?.equals("application/json", ignoreCase = true) == true &&
            !response.body.isNullOrBlank()
        ) {
            directoryResponses[key] = response
        }
        return response
    }

    private fun cacheableDirectoryEndpoint(request: Request): String? {
        if (request.method != "GET" || request.url.queryParameterNames.isNotEmpty()) return null
        return when (request.url.encodedPath.trimEnd('/').substringAfterLast('/').lowercase()) {
            "subjects" -> "Subjects"
            "users" -> "Users"
            else -> null
        }
    }
}

/** Counts HTTP request attempts, including each manually followed redirect hop. */
internal class LibrusSyncNetworkRequestTracker {
    data class Snapshot(
        val totalRequests: Int,
        val byEndpoint: Map<String, Int>,
        val byStatus: Map<Int, Int>
    )

    private val endpointCounts = sortedMapOf<String, Int>()
    private val statusCounts = sortedMapOf<Int, Int>()
    private var total = 0

    @Synchronized
    fun recordRequest(host: String, path: String) {
        total++
        val endpoint = endpointLabel(path)
        endpointCounts[endpoint] = (endpointCounts[endpoint] ?: 0) + 1
    }

    @Synchronized
    fun recordResponse(exchange: LibrusHttpExchangeDiagnostic) {
        statusCounts[exchange.statusCode] = (statusCounts[exchange.statusCode] ?: 0) + 1
    }

    @Synchronized
    fun snapshot(): Snapshot = Snapshot(total, endpointCounts.toMap(), statusCounts.toMap())

    fun recordDirectoryCacheHit(endpoint: String) {
        LibrusMailboxRingBuffer.add("sync-network directory-cache-hit endpoint=$endpoint")
    }

    fun summaryLine(directoryCacheHits: Int): String {
        val value = snapshot()
        val endpoints = value.byEndpoint.entries.joinToString(",") { "${it.key}:${it.value}" }.ifBlank { "none" }
        val statuses = value.byStatus.entries.joinToString(",") { "${it.key}:${it.value}" }.ifBlank { "none" }
        return "sync-network dataHttpRequests=${value.totalRequests} directoryCacheHits=$directoryCacheHits endpoints=$endpoints responseStatuses=$statuses"
    }

    fun logSummary(directoryCacheHits: Int): String {
        val line = summaryLine(directoryCacheHits)
        Log.d(TAG, line)
        LibrusMailboxRingBuffer.add(line)
        return line
    }

    private fun endpointLabel(path: String): String {
        val segments = path.split('/').filter(String::isNotBlank)
        if (segments.isEmpty()) return "other"
        val last = segments.last().lowercase()
        val known = SAFE_ENDPOINTS[last]
        if (known != null) return known
        if (segments.last().matches(Regex("\\d+"))) {
            val parent = segments.dropLast(1).lastOrNull()?.lowercase()
            return parent?.let(SAFE_ENDPOINTS::get)?.plus("/{id}") ?: "other"
        }
        return "other"
    }

    private companion object {
        const val TAG = "LibrusSyncNetwork"
        val SAFE_ENDPOINTS = mapOf(
            "me" to "Me",
            "classes" to "Classes",
            "timetables" to "Timetables",
            "substitutions" to "Substitutions",
            "subjects" to "Subjects",
            "users" to "Users",
            "classrooms" to "Classrooms",
            "grades" to "Grades",
            "grades-standard" to "GradesStandard",
            "grades-point" to "GradesPoint",
            "grades-point-categories" to "GradesPointCategories",
            "grades-standard-categories" to "GradesStandardCategories",
            "grading-settings" to "GradingSettings",
            "homeworkassignments" to "HomeWorkAssignments",
            "homeworks" to "HomeWorks",
            "categories" to "Categories",
            "schoolnotices" to "SchoolNotices"
        )
    }
}
