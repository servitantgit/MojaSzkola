package pl.mojaszkola.app.protocol

import android.util.Log
import okhttp3.Request

/**
 * Reuses only successful JSON responses for global Subjects/Users/Lessons/Categories directories,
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
            "lessons" -> "Lessons"
            "categories" -> "Categories"
            else -> null
        }
    }
}

/** Counts HTTP request attempts, including each manually followed redirect hop. */
internal class LibrusSyncNetworkRequestTracker {
    enum class TrafficSource { DASHBOARD, MAILBOX }

    data class Snapshot(
        val totalRequests: Int,
        val requestsBySource: Map<TrafficSource, Int>,
        val byEndpoint: Map<String, Int>,
        val byStatus: Map<Int, Int>,
        val statusesBySource: Map<TrafficSource, Map<Int, Int>>,
        val byEndpointStatus: Map<String, Map<Int, Int>>,
        val endpointStatusesBySource: Map<TrafficSource, Map<String, Map<Int, Int>>>
    )

    private val sourceRequestCounts = mutableMapOf<TrafficSource, Int>()
    private val endpointCounts = sortedMapOf<String, Int>()
    private val statusCounts = sortedMapOf<Int, Int>()
    private val sourceStatusCounts = mutableMapOf<TrafficSource, MutableMap<Int, Int>>()
    private val endpointStatusCounts = sortedMapOf<String, MutableMap<Int, Int>>()
    private val sourceEndpointStatusCounts =
        mutableMapOf<TrafficSource, MutableMap<String, MutableMap<Int, Int>>>()
    private var total = 0

    @Synchronized
    fun recordRequest(
        host: String,
        path: String,
        source: TrafficSource = TrafficSource.DASHBOARD
    ) {
        total++
        sourceRequestCounts[source] = (sourceRequestCounts[source] ?: 0) + 1
        val endpoint = endpointLabel(host, path)
        endpointCounts[endpoint] = (endpointCounts[endpoint] ?: 0) + 1
    }

    @Synchronized
    fun recordResponse(
        exchange: LibrusHttpExchangeDiagnostic,
        source: TrafficSource = TrafficSource.DASHBOARD
    ) {
        val endpoint = endpointLabel(exchange.requestHost, exchange.requestPath)
        statusCounts[exchange.statusCode] = (statusCounts[exchange.statusCode] ?: 0) + 1
        val sourceStatuses = sourceStatusCounts.getOrPut(source) { sortedMapOf() }
        sourceStatuses[exchange.statusCode] = (sourceStatuses[exchange.statusCode] ?: 0) + 1
        val statuses = endpointStatusCounts.getOrPut(endpoint) { sortedMapOf() }
        statuses[exchange.statusCode] = (statuses[exchange.statusCode] ?: 0) + 1
        val sourceEndpoints = sourceEndpointStatusCounts.getOrPut(source) { sortedMapOf() }
        val sourceEndpoint = sourceEndpoints.getOrPut(endpoint) { sortedMapOf() }
        sourceEndpoint[exchange.statusCode] = (sourceEndpoint[exchange.statusCode] ?: 0) + 1
    }

    @Synchronized
    fun snapshot(): Snapshot = Snapshot(
        total,
        sourceRequestCounts.toMap(),
        endpointCounts.toMap(),
        statusCounts.toMap(),
        sourceStatusCounts.mapValues { it.value.toMap() },
        endpointStatusCounts.mapValues { it.value.toMap() },
        sourceEndpointStatusCounts.mapValues { (_, endpoints) ->
            endpoints.mapValues { (_, statuses) -> statuses.toMap() }
        }
    )

    fun recordDirectoryCacheHit(endpoint: String) {
        LibrusMailboxRingBuffer.add("sync-network directory-cache-hit endpoint=$endpoint")
    }

    fun summaryLine(directoryCacheHits: Int): String {
        val value = snapshot()
        val endpoints = value.byEndpoint.entries.joinToString(",") { "${it.key}:${it.value}" }.ifBlank { "none" }
        val statuses = value.byStatus.entries.joinToString(",") { "${it.key}:${it.value}" }.ifBlank { "none" }
        val endpointStatuses = value.byEndpointStatus.entries.joinToString(",") { (endpoint, counts) ->
            "${endpoint}:" + counts.entries.joinToString("+") { "${it.key}=${it.value}" }
        }.ifBlank { "none" }
        fun statusLine(counts: Map<Int, Int>): String =
            counts.entries.sortedBy { it.key }.joinToString(",") { "${it.key}:${it.value}" }.ifBlank { "none" }
        val dashboardRequests = value.requestsBySource[TrafficSource.DASHBOARD] ?: 0
        val mailboxRequests = value.requestsBySource[TrafficSource.MAILBOX] ?: 0
        val dashboardStatuses = statusLine(value.statusesBySource[TrafficSource.DASHBOARD].orEmpty())
        val mailboxStatuses = statusLine(value.statusesBySource[TrafficSource.MAILBOX].orEmpty())
        fun endpointStatusLine(source: TrafficSource): String =
            value.endpointStatusesBySource[source].orEmpty().entries.joinToString(",") { (endpoint, counts) ->
                "${endpoint}:" + statusLine(counts)
            }.ifBlank { "none" }
        val dashboardEndpointStatuses = endpointStatusLine(TrafficSource.DASHBOARD)
        val mailboxEndpointStatuses = endpointStatusLine(TrafficSource.MAILBOX)
        return "sync-network dataHttpRequests=${value.totalRequests} dashboardHttpRequests=$dashboardRequests mailboxHttpRequests=$mailboxRequests directoryCacheHits=$directoryCacheHits endpoints=$endpoints responseStatuses=$statuses dashboardResponseStatuses=$dashboardStatuses mailboxResponseStatuses=$mailboxStatuses endpointStatuses=$endpointStatuses dashboardEndpointStatuses=$dashboardEndpointStatuses mailboxEndpointStatuses=$mailboxEndpointStatuses"
    }

    fun logSummary(directoryCacheHits: Int) {
        val line = summaryLine(directoryCacheHits)
        Log.d(TAG, line)
        LibrusMailboxRingBuffer.add(line)
    }

    private fun endpointLabel(host: String, path: String): String {
        val segments = path.split('/').filter(String::isNotBlank)
        if (segments.isEmpty()) return when (host.lowercase()) {
            "portal.librus.pl" -> "PortalRoot"
            "synergia.librus.pl" -> "SynergiaRoot"
            "wiadomosci.librus.pl" -> "MailboxRoot"
            "api.librus.pl" -> "ApiRoot"
            else -> "other"
        }
        val normalized = segments.map { it.lowercase() }
        if ("oauth" in normalized) {
            return if ("authorization" in normalized) "OAuthAuthorization" else "OAuth"
        }
        if ("auth" in normalized) {
            val authIndex = normalized.indexOf("auth")
            return when (normalized.getOrNull(authIndex + 1)) {
                "tokeninfo" -> "AuthTokenInfo"
                "userinfo" -> "AuthUserInfo"
                "autologintoken" -> "AuthAutoLoginToken"
                else -> "Auth"
            }
        }
        if ("loguj" in normalized) return "MailboxHandoff"
        if ("wiadomosci2" in normalized || "wiadomosci3" in normalized) return "MailboxBootstrap"
        if ("refreshToken".lowercase() in normalized) return "SessionRefresh"
        if ("nowy" in normalized && "inbox" in normalized) return "MailboxPortal"
        if ("inbox" in normalized && "messages" in normalized) return "MailboxInbox"
        if ("outbox" in normalized && "messages" in normalized) return "MailboxOutbox"
        if ("sent" in normalized && "messages" in normalized) return "MailboxSent"
        if ("messages" in normalized && segments.last().matches(Regex("\\d+"))) return "MailboxMessageDetail"
        if ("calendars" in normalized && "substitutions" in normalized) return "SubstitutionsCalendar"

        // Preserve the full collection path: Librus exposes several distinct
        // nested resources whose final segment alone (for example "Categories")
        // would hide which module generated the request.
        val fullPath = normalized.joinToString("/")
        val nested = SAFE_PATHS.entries.firstOrNull { (suffix, _) ->
            fullPath == suffix || fullPath.endsWith("/$suffix")
        }?.value
        if (nested != null) return nested

        val last = normalized.last()
        val known = SAFE_ENDPOINTS[last]
        if (known != null) return known
        if (segments.last().matches(Regex("\\d+"))) {
            val parent = normalized.dropLast(1).lastOrNull()
            return parent?.let(SAFE_ENDPOINTS::get)?.plus("/{id}") ?: "other"
        }
        return when (host.lowercase()) {
            "api.librus.pl" -> "OtherApi"
            "synergia.librus.pl" -> "OtherSynergia"
            "wiadomosci.librus.pl" -> "OtherMailbox"
            "portal.librus.pl" -> "OtherPortal"
            else -> "OtherLibrusHost"
        }
    }

    private companion object {
        const val TAG = "LibrusSyncNetwork"
        val SAFE_PATHS = mapOf(
            "attendances/types" to "AttendanceTypes",
            "homeworks/categories" to "HomeworkCategories",
            "grades/categories" to "GradesCategories",
            "pointgrades/categories" to "PointGradesCategories",
            "textgrades/categories" to "TextGradesCategories",
            "pointgrades/comments" to "PointGradesComments",
            "descriptivegrades/skills" to "DescriptiveGradesSkills",
            "descriptivegrades/comments" to "DescriptiveGradesComments",
            "behaviourgrades/points" to "BehaviourGradesPoints",
            "behaviourgrades/types" to "BehaviourGradesTypes",
            "behaviourgrades/points/comments" to "BehaviourGradesPointComments"
        )
        val SAFE_ENDPOINTS = mapOf(
            "messages" to "MailboxMessagesApi",
            "me" to "Me",
            "gradingsystem" to "GradingSystem",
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
            "schoolnotices" to "SchoolNotices",
            "attendances" to "Attendances",
            "lessons" to "Lessons",
            "justifications" to "Justifications",
            "pointgrades" to "PointGrades",
            "descriptivegrades" to "DescriptiveGrades",
            "basetextgrades" to "BaseTextGrades",
            "behaviourgrades" to "BehaviourGrades",
            "units" to "Units",
            "tokeninfo" to "AuthTokenInfo",
            "userinfo" to "AuthUserInfo",
            "autologintoken" to "AuthAutoLoginToken",
            "refreshtoken" to "SessionRefresh"
        )
    }
}
