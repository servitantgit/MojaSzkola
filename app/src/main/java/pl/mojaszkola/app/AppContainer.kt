package pl.mojaszkola.app

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import androidx.room.Room
import pl.mojaszkola.app.data.AccountScopedModuleCache
import pl.mojaszkola.app.data.LibrusAccountId
import pl.mojaszkola.app.data.LibrusAccountRegistry
import pl.mojaszkola.app.data.SharedPreferencesLibrusAccountRegistryStorage
import pl.mojaszkola.app.data.AndroidKeystoreCacheCipher
import pl.mojaszkola.app.data.EncryptedModuleCache
import pl.mojaszkola.app.data.MojaSzkolaCacheDatabase
import pl.mojaszkola.app.data.RoomModuleCacheStorage
import pl.mojaszkola.app.protocol.LibrusAuthenticationCoordinator
import pl.mojaszkola.app.protocol.LibrusAuthenticationTransport
import pl.mojaszkola.app.protocol.LibrusAuthenticationExecutor
import pl.mojaszkola.app.protocol.LibrusSyncNetworkRequestTracker
import pl.mojaszkola.app.protocol.LibrusSyncRequestCacheExecutor
import pl.mojaszkola.app.protocol.LibrusClassRepository
import pl.mojaszkola.app.protocol.LibrusClassResult
import pl.mojaszkola.app.protocol.LibrusClassCache
import pl.mojaszkola.app.protocol.LibrusClassMetadata
import pl.mojaszkola.app.protocol.LibrusGradesRepository
import pl.mojaszkola.app.protocol.LibrusGradesCache
import pl.mojaszkola.app.protocol.LibrusGradesCacheSnapshot
import pl.mojaszkola.app.protocol.LibrusHomeworkCache
import pl.mojaszkola.app.protocol.LibrusHomeworkRepository
import pl.mojaszkola.app.protocol.LibrusHomeworkResult
import pl.mojaszkola.app.protocol.LibrusAttendanceRepository
import pl.mojaszkola.app.protocol.LibrusAttendanceCache
import pl.mojaszkola.app.protocol.LibrusAttendanceResult
import pl.mojaszkola.app.protocol.LibrusAttendanceSnapshot
import pl.mojaszkola.app.protocol.LibrusSchoolNoticesRepository
import pl.mojaszkola.app.protocol.LibrusSchoolNoticesCache
import pl.mojaszkola.app.protocol.LibrusSchoolNoticesResult
import pl.mojaszkola.app.protocol.LibrusSchoolNotice
import pl.mojaszkola.app.protocol.LibrusGradesResult
import pl.mojaszkola.app.protocol.LibrusTimetableRepository
import pl.mojaszkola.app.protocol.LibrusTimetableCache
import pl.mojaszkola.app.protocol.LibrusTimetableWeek
import pl.mojaszkola.app.protocol.LibrusTimetableResult
import pl.mojaszkola.app.protocol.LibrusCookieJar
import pl.mojaszkola.app.protocol.LibrusLoginClient
import pl.mojaszkola.app.protocol.LibrusProfileRepository
import pl.mojaszkola.app.protocol.LibrusProfileResult
import pl.mojaszkola.app.protocol.LibrusProfileCache
import pl.mojaszkola.app.protocol.LibrusProfile
import pl.mojaszkola.app.protocol.LibrusSessionValidator
import pl.mojaszkola.app.protocol.LibrusSessionRefresher
import pl.mojaszkola.app.protocol.LibrusSessionRefreshResult
import pl.mojaszkola.app.protocol.LibrusMessagesClient
import pl.mojaszkola.app.protocol.LibrusMessagesInboxResult
import pl.mojaszkola.app.protocol.LibrusMessagesDetailResult
import pl.mojaszkola.app.protocol.LibrusMessageFolder
import pl.mojaszkola.app.protocol.LibrusMessageSummary
import pl.mojaszkola.app.protocol.LibrusMessageDetail
import pl.mojaszkola.app.protocol.LibrusMessagesCacheCodec
import pl.mojaszkola.app.protocol.LibrusMessagesCacheFreshness
import pl.mojaszkola.app.protocol.LibrusAutoSyncRetryPolicy
import pl.mojaszkola.app.protocol.LibrusAutoSyncFreshness
import pl.mojaszkola.app.protocol.LibrusMessageSendRequest
import pl.mojaszkola.app.protocol.LibrusMessagesSendResult
import pl.mojaszkola.app.protocol.LibrusMessageReceiver
import pl.mojaszkola.app.protocol.LibrusMessageReceiverGroup
import pl.mojaszkola.app.protocol.LibrusMailboxDebugLogger
import pl.mojaszkola.app.protocol.LibrusMailboxRingBuffer
import pl.mojaszkola.app.protocol.ProtocolAuthenticationRequestFactory
import pl.mojaszkola.app.protocol.ProtocolCatalogRepository
import pl.mojaszkola.app.protocol.ProtocolEndpointCatalog
import pl.mojaszkola.app.protocol.ProtocolRequestFactory
import pl.mojaszkola.app.protocol.ProtocolUrlResolver
import pl.mojaszkola.app.session.AndroidKeystoreSessionCipher
import pl.mojaszkola.app.session.EncryptedSessionStore
import pl.mojaszkola.app.session.LibrusAccountSessionFactory
import pl.mojaszkola.app.session.LibrusCredentialStore
import pl.mojaszkola.app.session.LibrusCookieSnapshotCodec
import pl.mojaszkola.app.session.LibrusSessionPersistence
import pl.mojaszkola.app.session.SharedPreferencesEncryptedValueStorage

data class LibrusSyncSummary(
    val accountsUpdated: Int,
    val accountsNeedingLogin: Int,
    val accountsUnavailable: Int,
    val accountsAlreadySyncing: Int,
    val diagnostics: List<SyncDiagnostic> = emptyList()
) {
    val shouldRetry: Boolean get() = accountsUnavailable > 0
}

data class LibrusModuleRefreshResult(
    val updated: Boolean,
    val diagnostics: List<SyncDiagnostic> = emptyList()
)

private enum class AccountSyncOutcome { Updated, NeedsLogin, Unavailable }

data class CachedLibrusDashboard(
    val profile: LibrusProfile?,
    val classMetadata: LibrusClassMetadata?,
    val timetable: LibrusTimetableWeek?,
    val grades: List<pl.mojaszkola.app.protocol.LibrusGrade>?,
    val homework: List<pl.mojaszkola.app.protocol.LibrusHomework>?,
    val announcements: List<LibrusSchoolNotice>?,
    val attendance: LibrusAttendanceSnapshot?
)

/** Application-scoped dependencies. Network operations run on a background dispatcher. */
class AppContainer(
    applicationContext: Context,
    private val mailboxUserAgent: String? = LibrusAuthenticationTransport.DEFAULT_USER_AGENT
) {
    val cacheDatabase: MojaSzkolaCacheDatabase by lazy {
        Room.databaseBuilder(applicationContext, MojaSzkolaCacheDatabase::class.java, "mojaszkola-cache.db").build()
    }

    /** Account list and active selection contain only opaque IDs and display labels. */
    val librusAccountRegistry: LibrusAccountRegistry by lazy {
        LibrusAccountRegistry(SharedPreferencesLibrusAccountRegistryStorage(applicationContext))
    }

    /** Factory for independent cookie jars and encrypted session stores per account. */
    val librusAccountSessionFactory: LibrusAccountSessionFactory by lazy {
        LibrusAccountSessionFactory(applicationContext)
    }

    /** Encrypted reusable credentials, isolated by the opaque account ID. */
    private val librusCredentialStore: LibrusCredentialStore by lazy {
        LibrusCredentialStore(applicationContext)
    }

    fun accountScopedModuleCache(accountId: LibrusAccountId): AccountScopedModuleCache =
        AccountScopedModuleCache(moduleCache, accountId)

    /** Timestamp of the last complete, network-successful dashboard sync for this account. */
    fun lastSuccessfulFullSyncAt(accountId: String): Long? =
        runCatching {
            accountScopedModuleCache(LibrusAccountId.fromValue(accountId))
                .read("sync_state", "last_full_sync")?.toLongOrNull()
        }.getOrNull()

    /** True when a full sync is missing or at least 30 minutes old. */
    fun isFullSyncDue(accountId: String, nowEpochMillis: Long = System.currentTimeMillis()): Boolean =
        pl.mojaszkola.app.protocol.LibrusAutoSyncFreshness.isDue(
            lastSuccessfulFullSyncAt(accountId),
            nowEpochMillis
        )

    private fun recordSuccessfulFullSync(accountId: String, completedAtEpochMillis: Long = System.currentTimeMillis()) {
        runCatching {
            accountScopedModuleCache(LibrusAccountId.fromValue(accountId))
                .save("sync_state", "last_full_sync", completedAtEpochMillis.toString())
        }
    }

    /** Last successful cache write for each dashboard module, isolated to the selected account. */
    fun dashboardFreshness(accountId: String?, weekStart: String): Map<String, Long?> {
        val modules = listOf("profile" to "current", "class" to "current", "timetable" to weekStart,
            "grades" to "current", "homework" to "current", "announcements" to "current",
            "attendance" to "current")
        val cache = accountId?.let { accountScopedModuleCache(LibrusAccountId.fromValue(it)) }
        return modules.associate { (module, key) ->
            module to if (cache == null) moduleCache.updatedAt(module, key) else cache.updatedAt(module, key)
        } + ("sync" to accountId?.let { lastSuccessfulFullSyncAt(it) })
    }

    val moduleCache: EncryptedModuleCache by lazy {
        EncryptedModuleCache(RoomModuleCacheStorage(cacheDatabase.moduleCacheDao()), AndroidKeystoreCacheCipher())
    }

    val protocolCatalogRepository: ProtocolCatalogRepository by lazy {
        ProtocolCatalogRepository {
            applicationContext.assets.open("protocol/librus-protocol.json")
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
        }
    }

    val encryptedSessionStore: EncryptedSessionStore by lazy {
        EncryptedSessionStore(
            storage = SharedPreferencesEncryptedValueStorage(applicationContext),
            cipher = AndroidKeystoreSessionCipher()
        )
    }

    val librusCookieJar: LibrusCookieJar by lazy { LibrusCookieJar() }

    val librusSessionPersistence: LibrusSessionPersistence by lazy {
        LibrusSessionPersistence(
            store = encryptedSessionStore,
            codec = LibrusCookieSnapshotCodec(),
            cookieJar = librusCookieJar
        )
    }


    private val librusClassCache: LibrusClassCache by lazy {
        object : LibrusClassCache {
            override fun read(): LibrusClassMetadata? {
                val payload = moduleCache.read("class", "current") ?: return null
                return runCatching { Json.decodeFromString<LibrusClassMetadata>(payload) }
                    .getOrElse {
                        moduleCache.delete("class", "current")
                        null
                    }
            }

            override fun write(metadata: LibrusClassMetadata) {
                moduleCache.save("class", "current", Json.encodeToString(metadata))
            }
        }
    }

    /** Loads current class metadata with the same app-scoped authenticated cookie jar. */
    fun loadLibrusClass(): LibrusClassResult {
        val catalog = when (val result = protocolCatalogRepository.refresh()) {
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Updated -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.NotModified -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Cached -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Failed -> return LibrusClassResult.Unavailable
        }
        return try {
            val endpoints = ProtocolEndpointCatalog.from(catalog)
            val resolver = ProtocolUrlResolver(catalog, endpoints)
            val factory = ProtocolRequestFactory(endpoints, resolver)
            LibrusClassRepository(factory, LibrusAuthenticationTransport(librusCookieJar), librusClassCache).load()
        } catch (_: pl.mojaszkola.app.protocol.CatalogValidationException) {
            LibrusClassResult.Unknown
        }
    }

    private val librusTimetableCache: LibrusTimetableCache by lazy {
        object : LibrusTimetableCache {
            override fun read(weekStart: String): LibrusTimetableWeek? {
                val payload = moduleCache.read("timetable", weekStart) ?: return null
                return runCatching { Json.decodeFromString<LibrusTimetableWeek>(payload) }
                    .getOrElse {
                        moduleCache.delete("timetable", weekStart)
                        null
                    }
            }

            override fun write(week: LibrusTimetableWeek) {
                moduleCache.save("timetable", week.weekStart, Json.encodeToString(week))
            }
        }
    }

    /** Loads one timetable week with the same app-scoped authenticated cookie jar. */
    fun loadLibrusTimetable(weekStart: String): LibrusTimetableResult {
        val catalog = when (val result = protocolCatalogRepository.refresh()) {
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Updated -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.NotModified -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Cached -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Failed -> return LibrusTimetableResult.Unavailable
        }
        return try {
            val endpoints = ProtocolEndpointCatalog.from(catalog)
            val resolver = ProtocolUrlResolver(catalog, endpoints)
            val factory = ProtocolRequestFactory(endpoints, resolver)
            LibrusTimetableRepository(factory, LibrusAuthenticationTransport(librusCookieJar), librusTimetableCache).load(weekStart)
        } catch (_: pl.mojaszkola.app.protocol.CatalogValidationException) {
            LibrusTimetableResult.Unknown
        }
    }

    private val librusHomeworkCache: LibrusHomeworkCache by lazy {
        object : LibrusHomeworkCache {
            override fun read(): List<pl.mojaszkola.app.protocol.LibrusHomework>? {
                val payload = moduleCache.read("homework", "current") ?: return null
                return runCatching { Json.decodeFromString<List<pl.mojaszkola.app.protocol.LibrusHomework>>(payload) }
                    .getOrElse {
                        moduleCache.delete("homework", "current")
                        null
                    }
            }

            override fun write(items: List<pl.mojaszkola.app.protocol.LibrusHomework>) {
                moduleCache.save("homework", "current", Json.encodeToString(items))
            }
        }
    }

    /** Loads actual homework assignments from the catalog-declared HomeWorkAssignments endpoint. */
    fun loadLibrusHomework(teacherSubjects: Map<String, String> = emptyMap()): LibrusHomeworkResult {
        val catalog = when (val result = protocolCatalogRepository.refresh()) {
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Updated -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.NotModified -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Cached -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Failed -> return LibrusHomeworkResult.Unavailable
        }
        return try {
            val endpoints = ProtocolEndpointCatalog.from(catalog)
            val resolver = ProtocolUrlResolver(catalog, endpoints)
            val factory = ProtocolRequestFactory(endpoints, resolver)
            LibrusHomeworkRepository(factory, LibrusAuthenticationTransport(librusCookieJar), librusHomeworkCache).load(teacherSubjects)
        } catch (_: pl.mojaszkola.app.protocol.CatalogValidationException) {
            LibrusHomeworkResult.Unknown
        }
    }

    private val librusGradesCache: LibrusGradesCache by lazy {
        object : LibrusGradesCache {
            override fun read(): LibrusGradesCacheSnapshot? {
                val payload = moduleCache.read("grades", "current") ?: return null
                return runCatching { Json.decodeFromString<LibrusGradesCacheSnapshot>(payload) }
                    .getOrElse {
                        moduleCache.delete("grades", "current")
                        null
                    }
            }

            override fun write(snapshot: LibrusGradesCacheSnapshot) {
                moduleCache.save("grades", "current", Json.encodeToString(snapshot))
            }
        }
    }

    /** Loads standard and enabled optional grades with encrypted offline fallback. */
    fun loadLibrusGrades(): LibrusGradesResult {
        val catalog = when (val result = protocolCatalogRepository.refresh()) {
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Updated -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.NotModified -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Cached -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Failed -> return LibrusGradesResult.Unavailable
        }
        return try {
            val endpoints = ProtocolEndpointCatalog.from(catalog)
            val resolver = ProtocolUrlResolver(catalog, endpoints)
            val factory = ProtocolRequestFactory(endpoints, resolver)
            LibrusGradesRepository(factory, LibrusAuthenticationTransport(librusCookieJar), librusGradesCache).load()
        } catch (_: pl.mojaszkola.app.protocol.CatalogValidationException) {
            LibrusGradesResult.Unknown
        }
    }

    private val librusProfileCache: LibrusProfileCache by lazy {
        object : LibrusProfileCache {
            override fun read(): LibrusProfile? {
                val payload = moduleCache.read("profile", "current") ?: return null
                return runCatching { Json.decodeFromString<LibrusProfile>(payload) }
                    .getOrElse {
                        moduleCache.delete("profile", "current")
                        null
                    }
            }

            override fun write(profile: LibrusProfile) {
                moduleCache.save("profile", "current", Json.encodeToString(profile))
            }
        }
    }

    /** Loads the current profile with the same app-scoped authenticated cookie jar. */
    fun loadLibrusProfile(): LibrusProfileResult {
        val catalog = when (val result = protocolCatalogRepository.refresh()) {
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Updated -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.NotModified -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Cached -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Failed -> return LibrusProfileResult.Unavailable
        }
        return try {
            val endpoints = ProtocolEndpointCatalog.from(catalog)
            val resolver = ProtocolUrlResolver(catalog, endpoints)
            val factory = ProtocolRequestFactory(endpoints, resolver)
            LibrusProfileRepository(factory, LibrusAuthenticationTransport(librusCookieJar), librusProfileCache).load()
        } catch (_: pl.mojaszkola.app.protocol.CatalogValidationException) {
            LibrusProfileResult.Unknown
        }
    }

    /** Clears the authenticated session and all user-specific offline snapshots. Call on Dispatchers.IO. */
    fun logoutLibrus() {
        librusAuthenticationCoordinator.logout()
        listOf("timetable", "homework", "grades", "profile", "class", "announcements").forEach(moduleCache::clearModule)
    }


    private val accountRuntimes = java.util.concurrent.ConcurrentHashMap<LibrusAccountId, pl.mojaszkola.app.session.LibrusAccountSessionRuntime>()
    private val accountCoordinators = java.util.concurrent.ConcurrentHashMap<LibrusAccountId, LibrusAuthenticationCoordinator>()
    private val accountSyncLocks = java.util.concurrent.ConcurrentHashMap<LibrusAccountId, java.util.concurrent.locks.ReentrantLock>()
    private val accountMessagesClients = java.util.concurrent.ConcurrentHashMap<LibrusAccountId, LibrusMessagesClient>()
    private val accountSessionRefreshers = java.util.concurrent.ConcurrentHashMap<LibrusAccountId, LibrusSessionRefresher>()
    private val activeSyncRequestExecutor = ThreadLocal<LibrusAuthenticationExecutor?>()
    private val activeSyncRequestTracker = ThreadLocal<LibrusSyncNetworkRequestTracker?>()
    private val activeSyncTrafficSource =
        ThreadLocal<LibrusSyncNetworkRequestTracker.TrafficSource?>()

    private fun accountRuntime(accountId: LibrusAccountId) =
        accountRuntimes.computeIfAbsent(accountId) { librusAccountSessionFactory.create(it) }

    private fun <T> withSyncTrafficSource(
        source: LibrusSyncNetworkRequestTracker.TrafficSource,
        block: () -> T
    ): T {
        val previous = activeSyncTrafficSource.get()
        activeSyncTrafficSource.set(source)
        return try {
            block()
        } finally {
            if (previous == null) activeSyncTrafficSource.remove()
            else activeSyncTrafficSource.set(previous)
        }
    }

    /** One account-scoped mailbox client owns the complete WolnaSzkola session lifecycle. */
    private fun messagesClient(accountId: String): LibrusMessagesClient? {
        val id = LibrusAccountId.fromValue(accountId)
        val catalog = when (val result = protocolCatalogRepository.refresh()) {
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Updated -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.NotModified -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Cached -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Failed -> return null
        }
        val roots = listOf("gateway", "api-v2", "api-v3").mapNotNull { catalog.baseUrls[it] }
        if (roots.isEmpty()) return null
        return accountMessagesClients.computeIfAbsent(id) {
            LibrusMessagesClient(
                transport = accountTransport(id, mailboxDiagnostics = true),
                apiRoots = roots,
                reauthenticate = { tryAutomaticLibrusReauthentication(id) },
                diagnostics = LibrusMailboxDebugLogger,
                refreshSession = { force -> accountCoordinator(id).refreshSession(force) }
            )
        }
    }

    private fun mailboxCache(accountId: String): AccountScopedModuleCache =
        accountScopedModuleCache(LibrusAccountId.fromValue(accountId))

    fun loadCachedLibrusMessages(accountId: String, sent: Boolean): List<LibrusMessageSummary>? =
        runCatching {
            mailboxCache(accountId).read("messages", if (sent) "sent" else "inbox")
                ?.let(LibrusMessagesCacheCodec::decodeSummaries)
        }.getOrNull()

    fun loadCachedLibrusMessagesResult(accountId: String, sent: Boolean): LibrusMessagesInboxResult? =
        loadCachedLibrusMessages(accountId, sent)?.let { LibrusMessagesInboxResult.Success(it) }

    fun loadCachedLibrusMessageDetail(accountId: String, messageId: String, sent: Boolean): LibrusMessageDetail? =
        runCatching {
            mailboxCache(accountId).read("messages", mailboxDetailCacheKey(messageId, sent))
                ?.let(LibrusMessagesCacheCodec::decodeDetail)
        }.getOrNull()

    fun isCachedLibrusMessagesFresh(accountId: String, sent: Boolean): Boolean =
        runCatching {
            val key = if (sent) "sent" else "inbox"
            LibrusMessagesCacheFreshness.isFresh(mailboxCache(accountId).updatedAt("messages", key), System.currentTimeMillis())
        }.getOrDefault(false)

    fun isCachedLibrusMessageDetailFresh(accountId: String, messageId: String, sent: Boolean): Boolean =
        runCatching {
            LibrusMessagesCacheFreshness.isFresh(
                mailboxCache(accountId).updatedAt("messages", mailboxDetailCacheKey(messageId, sent)),
                System.currentTimeMillis()
            )
        }.getOrDefault(false)

    private fun cacheLibrusMessages(accountId: String, sent: Boolean, messages: List<LibrusMessageSummary>) {
        runCatching {
            mailboxCache(accountId).save("messages", if (sent) "sent" else "inbox", LibrusMessagesCacheCodec.encodeSummaries(messages))
        }
    }

    private fun cacheLibrusMessageDetail(accountId: String, messageId: String, sent: Boolean, detail: LibrusMessageDetail) {
        runCatching {
            mailboxCache(accountId).save("messages", mailboxDetailCacheKey(messageId, sent), LibrusMessagesCacheCodec.encodeDetail(detail))
        }
    }

    private fun mailboxDetailCacheKey(messageId: String, sent: Boolean): String {
        val folder = if (sent) "sent" else "inbox"
        val safeId = messageId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        require(safeId.isNotBlank() && safeId.length <= 120) { "Invalid mailbox message cache key" }
        return "detail_" + folder + "_" + safeId
    }

    fun loadLibrusMessagesInbox(accountId: String): LibrusMessagesInboxResult =
        withSyncTrafficSource(LibrusSyncNetworkRequestTracker.TrafficSource.MAILBOX) {
            val id = LibrusAccountId.fromValue(accountId)
            val lock = accountSyncLocks.computeIfAbsent(id) { java.util.concurrent.locks.ReentrantLock() }
            lock.lock()
            try {
                val result = messagesClient(accountId)?.loadInbox() ?: LibrusMessagesInboxResult.Unavailable
                if (result is LibrusMessagesInboxResult.Success) cacheLibrusMessages(accountId, false, result.messages)
                result
            } finally {
                lock.unlock()
            }
        }

    fun loadLibrusSentMessages(accountId: String): LibrusMessagesInboxResult =
        withSyncTrafficSource(LibrusSyncNetworkRequestTracker.TrafficSource.MAILBOX) {
            val id = LibrusAccountId.fromValue(accountId)
            val lock = accountSyncLocks.computeIfAbsent(id) { java.util.concurrent.locks.ReentrantLock() }
            lock.lock()
            try {
                val result = messagesClient(accountId)?.loadSent() ?: LibrusMessagesInboxResult.Unavailable
                if (result is LibrusMessagesInboxResult.Success) cacheLibrusMessages(accountId, true, result.messages)
                result
            } finally {
                lock.unlock()
            }
        }

    fun loadLibrusMessageDetail(accountId: String, messageId: String, sent: Boolean = false): LibrusMessagesDetailResult =
        withSyncTrafficSource(LibrusSyncNetworkRequestTracker.TrafficSource.MAILBOX) {
            val result = messagesClient(accountId)?.loadMessageDetail(
                messageId, if (sent) LibrusMessageFolder.SENT else LibrusMessageFolder.INBOX
            ) ?: LibrusMessagesDetailResult.Unavailable
            if (result is LibrusMessagesDetailResult.Success) cacheLibrusMessageDetail(accountId, messageId, sent, result.detail)
            result
        }

    fun loadLibrusMessageReceiverGroups(accountId: String): List<LibrusMessageReceiverGroup> =
        withSyncTrafficSource(LibrusSyncNetworkRequestTracker.TrafficSource.MAILBOX) {
            messagesClient(accountId)?.loadReceiverGroups() ?: emptyList()
        }

    fun loadLibrusMessageReceivers(accountId: String, typeId: String): List<LibrusMessageReceiver> =
        withSyncTrafficSource(LibrusSyncNetworkRequestTracker.TrafficSource.MAILBOX) {
            messagesClient(accountId)?.loadReceivers(typeId) ?: emptyList()
        }

    fun sendLibrusMessage(accountId: String, request: LibrusMessageSendRequest): LibrusMessagesSendResult =
        withSyncTrafficSource(LibrusSyncNetworkRequestTracker.TrafficSource.MAILBOX) {
            messagesClient(accountId)?.sendMessage(request) ?: LibrusMessagesSendResult.Unavailable
        }

    /** Uses the account-scoped cookie jar; snapshot writes are driven by actual cookie changes. */
    private fun accountTransport(
        accountId: LibrusAccountId,
        mailboxDiagnostics: Boolean = false,
        trackActivity: Boolean = true
    ): LibrusAuthenticationTransport {
        val cookieJar = accountRuntime(accountId).cookieJar
        val activityCallback = if (trackActivity) {
            { accountSessionRefresher(accountId).recordActivity() }
        } else null
        val exchangeCallback: (pl.mojaszkola.app.protocol.LibrusHttpExchangeDiagnostic) -> Unit = { diagnostic ->
            if (mailboxDiagnostics) LibrusMailboxDebugLogger.logExchange(diagnostic)
            val source = activeSyncTrafficSource.get()
                ?: LibrusSyncNetworkRequestTracker.TrafficSource.DASHBOARD
            activeSyncRequestTracker.get()?.recordResponse(diagnostic, source)
        }
        val requestCallback: (String, String) -> Unit = { host, path ->
            val source = activeSyncTrafficSource.get()
                ?: LibrusSyncNetworkRequestTracker.TrafficSource.DASHBOARD
            activeSyncRequestTracker.get()?.recordRequest(host, path, source)
        }
        return LibrusAuthenticationTransport(cookieJar, exchangeCallback, mailboxUserAgent, activityCallback, requestCallback)
    }


    private fun accountExecutor(accountId: LibrusAccountId): LibrusAuthenticationExecutor =
        activeSyncRequestExecutor.get() ?: accountTransport(accountId)

    private fun <T> withSyncRequestCache(accountId: LibrusAccountId, block: () -> T): T {
        // Nested refresh calls reuse the outer account operation's request cache and tracker.
        if (activeSyncRequestExecutor.get() != null && activeSyncRequestTracker.get() != null) {
            return block()
        }
        val previousExecutor = activeSyncRequestExecutor.get()
        val previousTracker = activeSyncRequestTracker.get()
        val tracker = LibrusSyncNetworkRequestTracker()
        var cachedExecutor: LibrusSyncRequestCacheExecutor? = null
        activeSyncRequestTracker.set(tracker)
        return try {
            cachedExecutor = LibrusSyncRequestCacheExecutor(
                accountTransport(accountId),
                tracker::recordDirectoryCacheHit
            )
            activeSyncRequestExecutor.set(cachedExecutor)
            block()
        } finally {
            tracker.logSummary(cachedExecutor?.directoryCacheHitCount ?: 0)
            activeSyncRequestExecutor.set(previousExecutor)
            activeSyncRequestTracker.set(previousTracker)
        }
    }

    /** One persistent refresh policy per account, shared by sync and mailbox requests. */
    private fun accountSessionRefresher(accountId: LibrusAccountId): LibrusSessionRefresher =
        accountSessionRefreshers.computeIfAbsent(accountId) { id ->
            LibrusSessionRefresher(accountRuntime(id).cookieJar, accountTransport(id, trackActivity = false))
        }

    /** Creates an authentication coordinator bound exclusively to one account's cookie jar and encrypted store. */
    private fun accountCoordinator(accountId: LibrusAccountId): LibrusAuthenticationCoordinator =
        accountCoordinators.computeIfAbsent(accountId) { id ->
            val runtime = accountRuntime(id)
            LibrusAuthenticationCoordinator(
                loadCatalog = protocolCatalogRepository::refresh,
                loadCachedCatalog = protocolCatalogRepository::cached,
                loginAction = { catalog, login, password ->
                    val endpoints = ProtocolEndpointCatalog.from(catalog)
                    val resolver = ProtocolUrlResolver(catalog, endpoints)
                    val factory = ProtocolAuthenticationRequestFactory(endpoints, resolver)
                    val session = LibrusLoginClient(factory, accountTransport(id), runtime.cookieJar)
                        .login(login, password, ProtocolRequestFactory(endpoints, resolver).create(LibrusSessionValidator.ME_ENDPOINT_ID).url)
                    session
                },
                sessionPersistence = runtime.persistence,
                validateSession = { catalog ->
                    val endpoints = ProtocolEndpointCatalog.from(catalog)
                    val resolver = ProtocolUrlResolver(catalog, endpoints)
                    val factory = ProtocolRequestFactory(endpoints, resolver)
                    LibrusSessionValidator(factory, accountTransport(id)).validate()
                },
                refreshSessionAction = { catalog ->
                    val endpoints = ProtocolEndpointCatalog.from(catalog)
                    val resolver = ProtocolUrlResolver(catalog, endpoints)
                    val gateway = ProtocolRequestFactory(endpoints, resolver)
                        .create(LibrusSessionValidator.ME_ENDPOINT_ID).url
                    accountSessionRefresher(id).refresh(gateway)
                },
                forceRefreshSessionAction = { catalog ->
                    val endpoints = ProtocolEndpointCatalog.from(catalog)
                    val resolver = ProtocolUrlResolver(catalog, endpoints)
                    val gateway = ProtocolRequestFactory(endpoints, resolver)
                        .create(LibrusSessionValidator.ME_ENDPOINT_ID).url
                    accountSessionRefresher(id).refresh(gateway, force = true)
                }
            )
        }

    /** Authenticates first, then registers the account. Failed logins never create registry entries. */
    fun loginLibrusAccount(
        login: String,
        password: String,
        initialSyncWeekStart: String? = null,
        expectedAccountId: String? = null
    ): String {
        val accountId = LibrusAccountId.fromLogin(login)
        require(expectedAccountId == null || accountId.value == expectedAccountId) {
            "Entered Librus login does not match the selected account"
        }
        val lock = accountSyncLocks.computeIfAbsent(accountId) { java.util.concurrent.locks.ReentrantLock() }
        lock.lock()
        try {
            accountMessagesClients.remove(accountId)
            check(librusAccountRegistry.snapshot().accounts.any { it.accountId == accountId.value } ||
                librusAccountRegistry.snapshot().accounts.size < 3) { "Maximum number of Librus accounts reached" }
            try {
                accountCoordinator(accountId).login(login, password)
                accountSessionRefresher(accountId).recordSuccessfulLogin()
            } catch (error: Exception) {
                accountRuntime(accountId).clear()
                accountSessionRefreshers.remove(accountId)
                throw error
            }
            librusAccountRegistry.add(login)
            // Save only after OAuth succeeded; credentials never leave app-private storage.
            librusCredentialStore.save(accountId, login, password)
            // Initial data uses the same sync path while retaining the account lock.
            initialSyncWeekStart?.let { runCatching { refreshAccountData(accountId.value, it) } }
            return accountId.value
        } finally {
            lock.unlock()
        }
    }

    /** Restores only local encrypted cookies. Opening the app never contacts Librus. */
    fun restoreActiveLibrusAccount(): Pair<String?, pl.mojaszkola.app.protocol.SessionRestoreResult> {
        val activeId = librusAccountRegistry.snapshot().activeAccountId
            ?: return null to librusAuthenticationCoordinator.restoreSession()
        val id = LibrusAccountId.fromValue(activeId)
        val lock = accountSyncLocks.computeIfAbsent(id) { java.util.concurrent.locks.ReentrantLock() }
        lock.lock()
        return try {
            activeId to accountCoordinator(id).restoreSession()
        } finally {
            lock.unlock()
        }
    }

    /** Changes only the local active-account pointer; session restoration is deferred until sync. */
    fun selectLibrusAccount(accountId: String): pl.mojaszkola.app.protocol.SessionRestoreResult {
        require(librusAccountRegistry.snapshot().accounts.any { it.accountId == accountId }) {
            "Unknown Librus account"
        }
        librusAccountRegistry.select(accountId)
        return pl.mojaszkola.app.protocol.SessionRestoreResult.RestoredLocally
    }

    fun updateLibrusAccountDisplayName(accountId: String, displayName: String) {
        if (displayName.isNotBlank()) librusAccountRegistry.updateDisplayName(accountId, displayName)
    }

    /** Ends one account's session but retains its registry entry and offline cache. */
    fun logoutLibrusAccount(accountId: String) {
        val id = LibrusAccountId.fromValue(accountId)
        val lock = accountSyncLocks.computeIfAbsent(id) { java.util.concurrent.locks.ReentrantLock() }
        lock.lock()
        try {
            require(librusAccountRegistry.snapshot().accounts.any { it.accountId == accountId }) {
                "Unknown Librus account"
            }
            accountCoordinator(id).logout()
            accountMessagesClients.remove(id)
            accountSessionRefreshers.remove(id)
            librusAccountRegistry.markRequiresLogin(accountId)
        } finally {
            lock.unlock()
        }
    }

    /** Permanently removes one account, its authenticated session, and its offline cache. */
    fun removeLibrusAccount(accountId: String) {
        val id = LibrusAccountId.fromValue(accountId)
        val lock = accountSyncLocks.computeIfAbsent(id) { java.util.concurrent.locks.ReentrantLock() }
        lock.lock()
        try {
            if (librusAccountRegistry.snapshot().accounts.none { it.accountId == accountId }) return
            logoutLibrusAccount(accountId)
            librusCredentialStore.clear(id)
            val scoped = accountScopedModuleCache(id)
            listOf("timetable", "homework", "grades", "profile", "class", "announcements", "additional_lessons").forEach(scoped::clearModule)
            accountMessagesClients.remove(id)
            accountSessionRefreshers.remove(id)
            accountRuntimes.remove(id)
            accountCoordinators.remove(id)
            librusAccountRegistry.remove(accountId)
        } finally {
            lock.unlock()
        }
    }

    private fun accountCatalogFactory(): Pair<pl.mojaszkola.app.protocol.ProtocolCatalog, ProtocolRequestFactory>? {
        val catalog = when (val result = protocolCatalogRepository.refresh()) {
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Updated -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.NotModified -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Cached -> result.catalog
            is pl.mojaszkola.app.protocol.CatalogLoadResult.Failed -> return null
        }
        val endpoints = ProtocolEndpointCatalog.from(catalog)
        return catalog to ProtocolRequestFactory(endpoints, ProtocolUrlResolver(catalog, endpoints))
    }

    /** Reads only the selected account's encrypted local module cache. Makes no network requests. */
    fun loadCachedLibrusDashboard(accountId: String, weekStart: String): CachedLibrusDashboard {
        val cache = accountScopedModuleCache(LibrusAccountId.fromValue(accountId))
        fun <T> read(module: String, key: String, decode: (String) -> T): T? =
            cache.read(module, key)?.let { payload ->
                runCatching { decode(payload) }.getOrElse { cache.delete(module, key); null }
            }
        val gradesSnapshot = read("grades", "current") { Json.decodeFromString<LibrusGradesCacheSnapshot>(it) }
        return CachedLibrusDashboard(
            profile = read("profile", "current") { Json.decodeFromString<LibrusProfile>(it) },
            classMetadata = read("class", "current") { Json.decodeFromString<LibrusClassMetadata>(it) },
            timetable = read("timetable", weekStart) { Json.decodeFromString<LibrusTimetableWeek>(it) },
            grades = gradesSnapshot?.grades,
            homework = read("homework", "current") { Json.decodeFromString<List<pl.mojaszkola.app.protocol.LibrusHomework>>(it) },
            announcements = read("announcements", "current") { Json.decodeFromString<List<LibrusSchoolNotice>>(it) },
            attendance = read("attendance", "current") { Json.decodeFromString<LibrusAttendanceSnapshot>(it) }
        )
    }

    fun loadLibrusProfile(accountId: String): LibrusProfileResult {
        val id = LibrusAccountId.fromValue(accountId)
        val pair = try { accountCatalogFactory() } catch (_: pl.mojaszkola.app.protocol.CatalogValidationException) { return LibrusProfileResult.Unknown }
            ?: return LibrusProfileResult.Unavailable
        val cache = accountScopedModuleCache(id)
        val profileCache = object : LibrusProfileCache {
            override fun read(): LibrusProfile? = cache.read("profile", "current")?.let {
                runCatching { Json.decodeFromString<LibrusProfile>(it) }.getOrElse { cache.delete("profile", "current"); null }
            }
            override fun write(profile: LibrusProfile) { cache.save("profile", "current", Json.encodeToString(profile)) }
        }
        return LibrusProfileRepository(pair.second, accountExecutor(id), profileCache).load()
    }

    fun loadLibrusClass(accountId: String): LibrusClassResult {
        val id = LibrusAccountId.fromValue(accountId)
        val pair = try { accountCatalogFactory() } catch (_: pl.mojaszkola.app.protocol.CatalogValidationException) { return LibrusClassResult.Unknown }
            ?: return LibrusClassResult.Unavailable
        val cache = accountScopedModuleCache(id)
        val classCache = object : LibrusClassCache {
            override fun read(): LibrusClassMetadata? = cache.read("class", "current")?.let {
                runCatching { Json.decodeFromString<LibrusClassMetadata>(it) }.getOrElse { cache.delete("class", "current"); null }
            }
            override fun write(metadata: LibrusClassMetadata) { cache.save("class", "current", Json.encodeToString(metadata)) }
        }
        return LibrusClassRepository(pair.second, accountExecutor(id), classCache).load()
    }

    fun loadLibrusGrades(accountId: String): LibrusGradesResult {
        val id = LibrusAccountId.fromValue(accountId)
        val pair = try { accountCatalogFactory() } catch (_: pl.mojaszkola.app.protocol.CatalogValidationException) { return LibrusGradesResult.Unknown }
            ?: return LibrusGradesResult.Unavailable
        val cache = accountScopedModuleCache(id)
        val gradesCache = object : LibrusGradesCache {
            override fun read(): LibrusGradesCacheSnapshot? = cache.read("grades", "current")?.let {
                runCatching { Json.decodeFromString<LibrusGradesCacheSnapshot>(it) }.getOrElse { cache.delete("grades", "current"); null }
            }
            override fun write(snapshot: LibrusGradesCacheSnapshot) { cache.save("grades", "current", Json.encodeToString(snapshot)) }
        }
        return LibrusGradesRepository(pair.second, accountExecutor(id), gradesCache).load()
    }

    fun loadLibrusHomework(accountId: String, teacherSubjects: Map<String, String> = emptyMap()): LibrusHomeworkResult {
        val id = LibrusAccountId.fromValue(accountId)
        val pair = try { accountCatalogFactory() } catch (_: pl.mojaszkola.app.protocol.CatalogValidationException) { return LibrusHomeworkResult.Unknown }
            ?: return LibrusHomeworkResult.Unavailable
        val cache = accountScopedModuleCache(id)
        val homeworkCache = object : LibrusHomeworkCache {
            override fun read(): List<pl.mojaszkola.app.protocol.LibrusHomework>? = cache.read("homework", "current")?.let {
                runCatching { Json.decodeFromString<List<pl.mojaszkola.app.protocol.LibrusHomework>>(it) }.getOrElse { cache.delete("homework", "current"); null }
            }
            override fun write(items: List<pl.mojaszkola.app.protocol.LibrusHomework>) { cache.save("homework", "current", Json.encodeToString(items)) }
        }
        return LibrusHomeworkRepository(pair.second, accountExecutor(id), homeworkCache).load(teacherSubjects)
    }

    /** Loads read-only school notices using the account's existing Synergia session and encrypted cache. */
    fun loadLibrusSchoolNotices(accountId: String): LibrusSchoolNoticesResult {
        val id = LibrusAccountId.fromValue(accountId)
        val pair = try { accountCatalogFactory() } catch (_: pl.mojaszkola.app.protocol.CatalogValidationException) {
            return LibrusSchoolNoticesResult.Unknown
        } ?: return LibrusSchoolNoticesResult.Unavailable
        val cache = accountScopedModuleCache(id)
        val noticesCache = object : LibrusSchoolNoticesCache {
            override fun read(): List<LibrusSchoolNotice>? = cache.read("announcements", "current")?.let {
                runCatching { Json.decodeFromString<List<LibrusSchoolNotice>>(it) }
                    .getOrElse { cache.delete("announcements", "current"); null }
            }
            override fun write(notices: List<LibrusSchoolNotice>) {
                cache.save("announcements", "current", Json.encodeToString(notices))
            }
        }
        return LibrusSchoolNoticesRepository(pair.second, accountExecutor(id), noticesCache).load()
    }

    /** Loads attendance records and school-defined type metadata into the encrypted account cache. */
    fun loadLibrusAttendance(accountId: String): LibrusAttendanceResult {
        val id = LibrusAccountId.fromValue(accountId)
        val pair = try { accountCatalogFactory() } catch (_: pl.mojaszkola.app.protocol.CatalogValidationException) {
            return LibrusAttendanceResult.Unknown
        } ?: return LibrusAttendanceResult.Unavailable
        val cache = accountScopedModuleCache(id)
        val attendanceCache = object : LibrusAttendanceCache {
            override fun read(): LibrusAttendanceSnapshot? = cache.read("attendance", "current")?.let {
                runCatching { Json.decodeFromString<LibrusAttendanceSnapshot>(it) }
                    .getOrElse { cache.delete("attendance", "current"); null }
            }
            override fun write(snapshot: LibrusAttendanceSnapshot) {
                cache.save("attendance", "current", Json.encodeToString(snapshot))
            }
        }
        return LibrusAttendanceRepository(pair.second, accountExecutor(id), attendanceCache).load()
    }

    fun loadLibrusTimetable(accountId: String, weekStart: String): LibrusTimetableResult {
        val id = LibrusAccountId.fromValue(accountId)
        val pair = try { accountCatalogFactory() } catch (_: pl.mojaszkola.app.protocol.CatalogValidationException) { return LibrusTimetableResult.Unknown }
            ?: return LibrusTimetableResult.Unavailable
        val cache = accountScopedModuleCache(id)
        val timetableCache = object : LibrusTimetableCache {
            override fun read(key: String): LibrusTimetableWeek? = cache.read("timetable", key)?.let {
                runCatching { Json.decodeFromString<LibrusTimetableWeek>(it) }.getOrElse { cache.delete("timetable", key); null }
            }
            override fun write(week: LibrusTimetableWeek) { cache.save("timetable", week.weekStart, Json.encodeToString(week)) }
        }
        return LibrusTimetableRepository(
            pair.second,
            accountExecutor(id),
            timetableCache,
            onSubstitutionAttempt = { variant, statusCode, recordCount ->
                LibrusMailboxRingBuffer.add(
                    "sync-substitutions attempt=$variant status=${statusCode ?: "io"} records=$recordCount"
                )
            }
        ).load(weekStart)
    }

    /**
     * Runs the one account-scoped full-sync coordinator for automatic and manual refresh.
     * The manual action bypasses freshness/cooldown, but still targets only the active account.
     */
    fun refreshActiveAccountNow(accountId: String, weekStart: String): LibrusSyncSummary =
        coordinateActiveAccountSync(accountId, weekStart, System.currentTimeMillis(), force = true)
            ?: LibrusSyncSummary(0, 0, 1, 0)

    /** Timestamp-gated AutoSync entry point; shares the exact coordinator with "Refresh now". */
    fun refreshActiveAccountIfDue(
        accountId: String,
        weekStart: String,
        nowEpochMillis: Long = System.currentTimeMillis()
    ): LibrusSyncSummary? =
        coordinateActiveAccountSync(accountId, weekStart, nowEpochMillis, force = false)

    private fun coordinateActiveAccountSync(
        accountId: String,
        weekStart: String,
        nowEpochMillis: Long,
        force: Boolean
    ): LibrusSyncSummary? {
        if (librusAccountRegistry.snapshot().activeAccountId != accountId) return null

        val id = LibrusAccountId.fromValue(accountId)
        val lock = accountSyncLocks.computeIfAbsent(id) { java.util.concurrent.locks.ReentrantLock() }
        if (!lock.tryLock()) return LibrusSyncSummary(0, 0, 0, 1)
        return try {
            if (librusAccountRegistry.snapshot().activeAccountId != accountId) return null
            // One operation context spans dashboard, mailbox lists, session preparation and diagnostics.
            withSyncRequestCache(id) {
                coordinateActiveAccountSyncLocked(accountId, weekStart, nowEpochMillis, force)
            }
        } finally {
            lock.unlock()
        }
    }

    private fun coordinateActiveAccountSyncLocked(
        accountId: String,
        weekStart: String,
        nowEpochMillis: Long,
        force: Boolean
    ): LibrusSyncSummary? {
        val id = LibrusAccountId.fromValue(accountId)
        val fullSyncDue = force || isFullSyncDue(accountId, nowEpochMillis)
        if (!fullSyncDue) {
            val diagnostics = mutableListOf<SyncDiagnostic>()
            val mailboxAttempted = refreshMailboxListsIfDue(accountId, nowEpochMillis, force = false, diagnostics = diagnostics)
            return if (mailboxAttempted) LibrusSyncSummary(0, 0, 0, 0, diagnostics) else null
        }

        val scopedCache = accountScopedModuleCache(id)
        val lastAttempt = scopedCache.read("sync_state", "last_auto_attempt")?.toLongOrNull()
        if (!force && LibrusAutoSyncRetryPolicy.isInCooldown(lastAttempt, nowEpochMillis)) return null
        // A forced manual attempt bypasses the existing cooldown but starts a new cooldown
        // for any subsequent automatic retry if the request fails.
        runCatching {
            scopedCache.save("sync_state", "last_auto_attempt", nowEpochMillis.toString())
        }

        val diagnostics = mutableListOf<SyncDiagnostic>()
        return when (val outcome = refreshAccountData(accountId, weekStart, diagnostics)) {
            AccountSyncOutcome.Updated -> {
                // Mailbox list failures are isolated from the six-module dashboard success marker.
                refreshMailboxListsIfDue(accountId, nowEpochMillis, force = force, diagnostics = diagnostics)
                LibrusSyncSummary(1, 0, 0, 0, diagnostics)
            }
            AccountSyncOutcome.NeedsLogin -> LibrusSyncSummary(0, 1, 0, 0, diagnostics)
            AccountSyncOutcome.Unavailable -> LibrusSyncSummary(0, 0, 1, 0, diagnostics)
        }
    }

    /**
     * Refreshes stale Inbox/Sent summaries as part of the account coordinator.
     * A forced manual full refresh also refreshes both folders; details/attachments stay on-demand.
     * Mailbox failures never advance or invalidate the dashboard full-sync marker.
     */
    private fun refreshMailboxListsIfDue(
        accountId: String,
        nowEpochMillis: Long,
        force: Boolean,
        diagnostics: MutableList<SyncDiagnostic>? = null
    ): Boolean {
        val inboxDue = force || !isCachedLibrusMessagesFresh(accountId, sent = false)
        val sentDue = force || !isCachedLibrusMessagesFresh(accountId, sent = true)
        if (!inboxDue && !sentDue) return false

        val cache = mailboxCache(accountId)
        val lastAttempt = cache.read("messages_sync_state", "last_auto_attempt")?.toLongOrNull()
        if (!force && LibrusAutoSyncRetryPolicy.isInCooldown(lastAttempt, nowEpochMillis)) return false
        // Manual force ignores the old cooldown, then establishes a fresh retry boundary.
        runCatching {
            cache.save("messages_sync_state", "last_auto_attempt", nowEpochMillis.toString())
        }

        val accountLabel = librusAccountRegistry.snapshot().accounts
            .firstOrNull { it.accountId == accountId }?.displayName.orEmpty().ifBlank { "Обліковий запис" }
        if (inboxDue) {
            val result = runCatching { loadLibrusMessagesInbox(accountId) }
                .getOrElse { LibrusMessagesInboxResult.Unavailable }
            if (result !is LibrusMessagesInboxResult.Success) {
                diagnostics?.add(SyncDiagnosticCatalog.create(
                    accountLabel, "Inbox", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE, "mailbox_list_refresh_failed"
                ))
            }
        }
        if (sentDue) {
            val result = runCatching { loadLibrusSentMessages(accountId) }
                .getOrElse { LibrusMessagesInboxResult.Unavailable }
            if (result !is LibrusMessagesInboxResult.Success) {
                diagnostics?.add(SyncDiagnosticCatalog.create(
                    accountLabel, "Sent", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE, "mailbox_list_refresh_failed"
                ))
            }
        }
        return true
    }

    /** Loads a different timetable week for navigation under the same per-account operation lock. */
    fun refreshTimetableWeek(accountId: String, weekStart: String): Boolean {
        val id = LibrusAccountId.fromValue(accountId)
        val lock = accountSyncLocks.computeIfAbsent(id) { java.util.concurrent.locks.ReentrantLock() }
        if (!lock.tryLock()) return false
        return try {
            refreshAccountData(accountId, weekStart, timetableOnly = true) == AccountSyncOutcome.Updated
        } finally {
            lock.unlock()
        }
    }

    /** Reauthenticates once using credentials saved after a previous successful manual login. */
    private fun tryAutomaticLibrusReauthentication(accountId: LibrusAccountId): Boolean {
        val credentials = librusCredentialStore.load(accountId) ?: return false
        if (runCatching { LibrusAccountId.fromLogin(credentials.login) }.getOrNull() != accountId) {
            librusCredentialStore.clear(accountId)
            return false
        }
        return try {
            accountCoordinator(accountId).login(credentials.login, credentials.password)
            accountSessionRefresher(accountId).recordSuccessfulLogin()
            librusAccountRegistry.add(credentials.login)
            true
        } catch (_: pl.mojaszkola.app.protocol.LibrusLoginRejectedException) {
            // Do not repeatedly submit a password Librus has explicitly rejected.
            librusCredentialStore.clear(accountId)
            false
        } catch (_: Exception) {
            // A transient network or protocol failure falls back to the existing login dialog.
            false
        }
    }

    private fun refreshAccountData(
        accountId: String,
        weekStart: String,
        diagnostics: MutableList<SyncDiagnostic>? = null,
        sessionRetryCount: Int = 0,
        skipSessionRefresh: Boolean = false,
        automaticLoginAttempted: Boolean = false,
        timetableOnly: Boolean = false,
        moduleOnly: String? = null
    ): AccountSyncOutcome = withSyncRequestCache(LibrusAccountId.fromValue(accountId)) {
        refreshAccountDataInternal(
            accountId, weekStart, diagnostics, sessionRetryCount, skipSessionRefresh,
            automaticLoginAttempted, timetableOnly, moduleOnly
        )
    }

    private fun refreshAccountDataInternal(
        accountId: String,
        weekStart: String,
        diagnostics: MutableList<SyncDiagnostic>? = null,
        sessionRetryCount: Int = 0,
        skipSessionRefresh: Boolean = false,
        automaticLoginAttempted: Boolean = false,
        timetableOnly: Boolean = false,
        moduleOnly: String? = null
    ): AccountSyncOutcome {
        val diagnosticsStartIndex = diagnostics?.size ?: 0
        val id = LibrusAccountId.fromValue(accountId)
        val accountLabel = librusAccountRegistry.snapshot().accounts
            .firstOrNull { it.accountId == accountId }?.displayName.orEmpty().ifBlank { "Обліковий запис" }
        fun record(module: String, code: String, detail: String? = null) {
            diagnostics?.add(SyncDiagnosticCatalog.create(accountLabel, module, code, detail))
        }
        if (librusAccountRegistry.snapshot().accounts.firstOrNull { it.accountId == accountId }?.requiresLogin == true) {
            if (!automaticLoginAttempted && tryAutomaticLibrusReauthentication(id)) {
                return refreshAccountDataInternal(accountId, weekStart, diagnostics, sessionRetryCount, false, true, timetableOnly, moduleOnly)
            }
            record("Авторизація", SyncDiagnosticCodes.SESSION_EXPIRED, "reason=flag_already_set")
            return AccountSyncOutcome.NeedsLogin
        }
        fun markRequiresLogin(module: String, detail: String? = null): AccountSyncOutcome {
            librusAccountRegistry.markRequiresLogin(accountId)
            if (!automaticLoginAttempted && tryAutomaticLibrusReauthentication(id)) {
                diagnostics?.let {
                    while (it.size > diagnosticsStartIndex) it.removeAt(it.lastIndex)
                }
                return refreshAccountData(accountId, weekStart, diagnostics, sessionRetryCount, false, true, timetableOnly, moduleOnly)
            }
            record(module, SyncDiagnosticCodes.SESSION_EXPIRED, detail)
            return AccountSyncOutcome.NeedsLogin
        }
        // A 401 from an individual data feed is not proof that the whole Librus
        // session expired. Confirm it against the protected /Me gateway endpoint.
        fun handleUnauthorized(module: String): AccountSyncOutcome {
            if (sessionRetryCount == 0 &&
                accountCoordinator(id).refreshSession(force = true) == LibrusSessionRefreshResult.Refreshed
            ) {
                diagnostics?.let {
                    while (it.size > diagnosticsStartIndex) it.removeAt(it.lastIndex)
                }
                return refreshAccountDataInternal(
                    accountId = accountId,
                    weekStart = weekStart,
                    diagnostics = diagnostics,
                    sessionRetryCount = 1,
                    skipSessionRefresh = true,
                    timetableOnly = timetableOnly,
                    moduleOnly = moduleOnly
                )
            }
            val persistence = accountRuntime(id).persistence
            val cookieSummary = persistence.describeStoredSnapshot()
            return when (accountCoordinator(id).restoreAndValidateSession()) {
                pl.mojaszkola.app.protocol.SessionRestoreResult.SessionExpired ->
                    markRequiresLogin(module, "reason=refresh_not_refreshed; me=401; cookies=$cookieSummary")
                pl.mojaszkola.app.protocol.SessionRestoreResult.NoSavedSession ->
                    markRequiresLogin(module, "reason=restore_${persistence.lastRestoreOutcome.name.lowercase()}; cookies=${persistence.lastRestoreCookieSummary ?: "missing"}")
                pl.mojaszkola.app.protocol.SessionRestoreResult.SessionValidationUnavailable,
                pl.mojaszkola.app.protocol.SessionRestoreResult.CatalogUnavailable -> {
                    record(module, SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                    AccountSyncOutcome.Unavailable
                }
                pl.mojaszkola.app.protocol.SessionRestoreResult.SessionValidationUnknown,
                pl.mojaszkola.app.protocol.SessionRestoreResult.RestoredAndValidated,
                pl.mojaszkola.app.protocol.SessionRestoreResult.RestoredLocally -> {
                    record(module, SyncDiagnosticCodes.INVALID_RESPONSE)
                    AccountSyncOutcome.Unavailable
                }
            }
        }
        when (accountCoordinator(id).restoreSession()) {
            pl.mojaszkola.app.protocol.SessionRestoreResult.RestoredLocally -> Unit
            pl.mojaszkola.app.protocol.SessionRestoreResult.NoSavedSession,
            pl.mojaszkola.app.protocol.SessionRestoreResult.SessionExpired -> {
                val persistence = accountRuntime(id).persistence
                return markRequiresLogin("Авторизація", "reason=restore_${persistence.lastRestoreOutcome.name.lowercase()}; cookies=${persistence.lastRestoreCookieSummary ?: "missing"}")
            }
            pl.mojaszkola.app.protocol.SessionRestoreResult.CatalogUnavailable,
            pl.mojaszkola.app.protocol.SessionRestoreResult.SessionValidationUnavailable -> {
                record("Авторизація", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                return AccountSyncOutcome.Unavailable
            }
            pl.mojaszkola.app.protocol.SessionRestoreResult.SessionValidationUnknown,
            pl.mojaszkola.app.protocol.SessionRestoreResult.RestoredAndValidated -> {
                record("Авторизація", SyncDiagnosticCodes.INVALID_RESPONSE)
                return AccountSyncOutcome.Unavailable
            }
        }

        if (!skipSessionRefresh) {
            when (accountCoordinator(id).refreshSession()) {
                LibrusSessionRefreshResult.Refreshed -> Unit
                LibrusSessionRefreshResult.Unavailable -> {
                    record("Авторизація", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                    return AccountSyncOutcome.Unavailable
                }
                LibrusSessionRefreshResult.NotRefreshed -> {
                    val persistence = accountRuntime(id).persistence
                    val cookieSummary = persistence.describeStoredSnapshot()
                    when (accountCoordinator(id).restoreAndValidateSession()) {
                    pl.mojaszkola.app.protocol.SessionRestoreResult.RestoredAndValidated -> Unit
                    pl.mojaszkola.app.protocol.SessionRestoreResult.SessionExpired ->
                        return markRequiresLogin("Авторизація", "reason=refresh_not_refreshed; me=401; cookies=$cookieSummary")
                    pl.mojaszkola.app.protocol.SessionRestoreResult.NoSavedSession ->
                        return markRequiresLogin("Авторизація", "reason=refresh_not_refreshed; restore=${persistence.lastRestoreOutcome.name.lowercase()}")
                    pl.mojaszkola.app.protocol.SessionRestoreResult.SessionValidationUnavailable,
                    pl.mojaszkola.app.protocol.SessionRestoreResult.CatalogUnavailable -> {
                        record("Авторизація", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                        return AccountSyncOutcome.Unavailable
                    }
                    pl.mojaszkola.app.protocol.SessionRestoreResult.SessionValidationUnknown,
                    pl.mojaszkola.app.protocol.SessionRestoreResult.RestoredLocally -> {
                        record("Авторизація", SyncDiagnosticCodes.INVALID_RESPONSE)
                        return AccountSyncOutcome.Unavailable
                    }
                    }
                }
            }
        }

        if (moduleOnly != null) {
            return when (moduleOnly) {
                IndependentSyncModules.PROFILE -> when (val result = loadLibrusProfile(accountId)) {
                    is LibrusProfileResult.Success -> {
                        if (result.fromCache) {
                            record("Профіль", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                            AccountSyncOutcome.Unavailable
                        } else {
                            result.profile.displayName?.let { librusAccountRegistry.updateDisplayName(accountId, it) }
                            AccountSyncOutcome.Updated
                        }
                    }
                    LibrusProfileResult.Unauthorized -> handleUnauthorized("Профіль")
                    LibrusProfileResult.Unavailable -> {
                        record("Профіль", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                        AccountSyncOutcome.Unavailable
                    }
                    LibrusProfileResult.Unknown -> {
                        record("Профіль", SyncDiagnosticCodes.INVALID_RESPONSE)
                        AccountSyncOutcome.Unavailable
                    }
                }
                IndependentSyncModules.CLASS -> when (val result = loadLibrusClass(accountId)) {
                    is LibrusClassResult.Success -> if (result.fromCache) {
                        record("Клас", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                        AccountSyncOutcome.Unavailable
                    } else AccountSyncOutcome.Updated
                    LibrusClassResult.Unauthorized -> handleUnauthorized("Клас")
                    LibrusClassResult.Unavailable -> {
                        record("Клас", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                        AccountSyncOutcome.Unavailable
                    }
                    LibrusClassResult.Unknown -> {
                        record("Клас", SyncDiagnosticCodes.INVALID_RESPONSE)
                        AccountSyncOutcome.Unavailable
                    }
                }
                IndependentSyncModules.TIMETABLE -> when (val result = loadLibrusTimetable(accountId, weekStart)) {
                    is LibrusTimetableResult.Success -> if (result.fromCache) {
                        record("Розклад", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                        AccountSyncOutcome.Unavailable
                    } else AccountSyncOutcome.Updated
                    LibrusTimetableResult.Unauthorized -> handleUnauthorized("Розклад")
                    LibrusTimetableResult.Unavailable -> {
                        record("Розклад", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                        AccountSyncOutcome.Unavailable
                    }
                    LibrusTimetableResult.Unknown -> {
                        record("Розклад", SyncDiagnosticCodes.INVALID_RESPONSE)
                        AccountSyncOutcome.Unavailable
                    }
                }
                IndependentSyncModules.GRADES -> when (val result = loadLibrusGrades(accountId)) {
                    is LibrusGradesResult.Success -> if (result.fromCache) {
                        record("Оцінки", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                        AccountSyncOutcome.Unavailable
                    } else AccountSyncOutcome.Updated
                    LibrusGradesResult.Unauthorized -> handleUnauthorized("Оцінки")
                    LibrusGradesResult.Unavailable -> {
                        record("Оцінки", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                        AccountSyncOutcome.Unavailable
                    }
                    LibrusGradesResult.Unknown -> {
                        record("Оцінки", SyncDiagnosticCodes.INVALID_RESPONSE)
                        AccountSyncOutcome.Unavailable
                    }
                }
                IndependentSyncModules.HOMEWORK -> {
                    val teacherSubjects = loadCachedLibrusDashboard(accountId, weekStart).timetable
                        ?.let { LibrusHomeworkRepository.teacherSubjectMap(it) }.orEmpty()
                    when (val result = loadLibrusHomework(accountId, teacherSubjects)) {
                        is LibrusHomeworkResult.Success -> if (result.fromCache) {
                            record("Завдання", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                            AccountSyncOutcome.Unavailable
                        } else AccountSyncOutcome.Updated
                        LibrusHomeworkResult.Unauthorized -> handleUnauthorized("Завдання")
                        LibrusHomeworkResult.Unavailable -> {
                            record("Завдання", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                            AccountSyncOutcome.Unavailable
                        }
                        LibrusHomeworkResult.Unknown -> {
                            record("Завдання", SyncDiagnosticCodes.INVALID_RESPONSE)
                            AccountSyncOutcome.Unavailable
                        }
                    }
                }
                else -> AccountSyncOutcome.Unavailable
            }
        }

        if (timetableOnly) {
            return when (val result = loadLibrusTimetable(accountId, weekStart)) {
                is LibrusTimetableResult.Success ->
                    if (result.fromCache) AccountSyncOutcome.Unavailable else AccountSyncOutcome.Updated
                LibrusTimetableResult.Unauthorized -> handleUnauthorized("Розклад")
                LibrusTimetableResult.Unavailable -> {
                    record("Розклад", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                    AccountSyncOutcome.Unavailable
                }
                LibrusTimetableResult.Unknown -> {
                    record("Розклад", SyncDiagnosticCodes.INVALID_RESPONSE)
                    AccountSyncOutcome.Unavailable
                }
            }
        }

        var transientFailure = false
        var successfulModules = 0
        when (val profileResult = loadLibrusProfile(accountId)) {
            is LibrusProfileResult.Success -> {
                successfulModules++
                if (profileResult.fromCache) {
                    record("Профіль", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                    transientFailure = true
                }
                profileResult.profile.displayName?.let { librusAccountRegistry.updateDisplayName(accountId, it) }
            }
            LibrusProfileResult.Unauthorized -> return handleUnauthorized("Профіль")
            LibrusProfileResult.Unavailable -> { record("Профіль", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE); transientFailure = true }
            LibrusProfileResult.Unknown -> { record("Профіль", SyncDiagnosticCodes.INVALID_RESPONSE); transientFailure = true }
        }
        when (val classResult = loadLibrusClass(accountId)) {
            is LibrusClassResult.Success -> {
                successfulModules++
                if (classResult.fromCache) {
                    record("Клас", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                    transientFailure = true
                }
            }
            LibrusClassResult.Unauthorized -> return handleUnauthorized("Клас")
            LibrusClassResult.Unavailable -> { record("Клас", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE); transientFailure = true }
            LibrusClassResult.Unknown -> { record("Клас", SyncDiagnosticCodes.INVALID_RESPONSE); transientFailure = true }
        }
        val timetable = loadLibrusTimetable(accountId, weekStart)
        val teacherSubjects = when (timetable) {
            is LibrusTimetableResult.Success -> {
                successfulModules++
                if (timetable.fromCache) {
                    record("Розклад", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                    transientFailure = true
                }
                LibrusHomeworkRepository.teacherSubjectMap(timetable.week)
            }
            LibrusTimetableResult.Unauthorized -> return handleUnauthorized("Розклад")
            LibrusTimetableResult.Unavailable -> {
                record("Розклад", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                transientFailure = true
                emptyMap()
            }
            LibrusTimetableResult.Unknown -> { record("Розклад", SyncDiagnosticCodes.INVALID_RESPONSE); transientFailure = true; emptyMap() }
        }
        when (val gradesResult = loadLibrusGrades(accountId)) {
            is LibrusGradesResult.Success -> {
                successfulModules++
                if (gradesResult.fromCache) {
                    record("Оцінки", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                    transientFailure = true
                }
            }
            LibrusGradesResult.Unauthorized -> return handleUnauthorized("Оцінки")
            LibrusGradesResult.Unavailable -> { record("Оцінки", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE); transientFailure = true }
            LibrusGradesResult.Unknown -> { record("Оцінки", SyncDiagnosticCodes.INVALID_RESPONSE); transientFailure = true }
        }
        when (val homeworkResult = loadLibrusHomework(accountId, teacherSubjects)) {
            is LibrusHomeworkResult.Success -> {
                successfulModules++
                if (homeworkResult.fromCache) {
                    record("Завдання", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                    transientFailure = true
                }
            }
            LibrusHomeworkResult.Unauthorized -> return handleUnauthorized("Завдання")
            LibrusHomeworkResult.Unavailable -> { record("Завдання", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE); transientFailure = true }
            LibrusHomeworkResult.Unknown -> { record("Завдання", SyncDiagnosticCodes.INVALID_RESPONSE); transientFailure = true }
        }
        when (val noticesResult = loadLibrusSchoolNotices(accountId)) {
            is LibrusSchoolNoticesResult.Success -> {
                successfulModules++
                if (noticesResult.fromCache) {
                    record("Оголошення", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                    transientFailure = true
                }
            }
            LibrusSchoolNoticesResult.Unauthorized -> return handleUnauthorized("Оголошення")
            LibrusSchoolNoticesResult.Forbidden -> {
                record("Оголошення", SyncDiagnosticCodes.ACCESS_FORBIDDEN)
                transientFailure = true
            }
            LibrusSchoolNoticesResult.Unavailable -> {
                record("Оголошення", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                transientFailure = true
            }
            LibrusSchoolNoticesResult.Unknown -> {
                record("Оголошення", SyncDiagnosticCodes.INVALID_RESPONSE)
                transientFailure = true
            }
        }
        when (val attendanceResult = loadLibrusAttendance(accountId)) {
            is LibrusAttendanceResult.Success -> {
                successfulModules++
                if (attendanceResult.fromCache) {
                    record("Відвідуваність", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                    transientFailure = true
                }
            }
            LibrusAttendanceResult.Unauthorized -> return handleUnauthorized("Відвідуваність")
            LibrusAttendanceResult.Forbidden -> {
                record("Відвідуваність", SyncDiagnosticCodes.ACCESS_FORBIDDEN)
            }
            LibrusAttendanceResult.Unavailable -> {
                record("Відвідуваність", SyncDiagnosticCodes.TEMPORARILY_UNAVAILABLE)
                transientFailure = true
            }
            LibrusAttendanceResult.Unknown -> {
                record("Відвідуваність", SyncDiagnosticCodes.INVALID_RESPONSE)
                transientFailure = true
            }
        }
        if (transientFailure && successfulModules > 0) {
            record("Синхронізація", SyncDiagnosticCodes.PARTIAL_SYNC)
        }
        if (transientFailure) return AccountSyncOutcome.Unavailable

        // This timestamp represents the complete seven-module dashboard sync only.
        // Independent module and timetable-only refreshes return before reaching here.
        recordSuccessfulFullSync(accountId)
        return AccountSyncOutcome.Updated
    }
    /** User-created recurring activities are encrypted and isolated per child account. */
    fun loadAdditionalLessons(accountId: String): List<AdditionalLesson> {
        val cache = accountScopedModuleCache(LibrusAccountId.fromValue(accountId))
        val payload = cache.read("additional_lessons", "all") ?: return emptyList()
        return runCatching { Json.decodeFromString<List<AdditionalLesson>>(payload) }
            .getOrElse { cache.delete("additional_lessons", "all"); emptyList() }
    }

    fun saveAdditionalLessons(accountId: String, lessons: List<AdditionalLesson>) {
        require(lessons.map { it.id }.distinct().size == lessons.size) { "Duplicate additional lesson ID" }
        require(lessons.all { validateAdditionalLesson(it) == null }) { "Invalid additional lesson" }
        accountScopedModuleCache(LibrusAccountId.fromValue(accountId))
            .save("additional_lessons", "all", Json.encodeToString(lessons))
    }

    val librusAuthenticationCoordinator: LibrusAuthenticationCoordinator by lazy {
        LibrusAuthenticationCoordinator(
            loadCatalog = protocolCatalogRepository::refresh,
            loginAction = { catalog, login, password ->
                val endpoints = ProtocolEndpointCatalog.from(catalog)
                val resolver = ProtocolUrlResolver(catalog, endpoints)
                val factory = ProtocolAuthenticationRequestFactory(endpoints, resolver)
                LibrusLoginClient(factory, LibrusAuthenticationTransport(librusCookieJar), librusCookieJar)
                    .login(login, password, ProtocolRequestFactory(endpoints, resolver).create(LibrusSessionValidator.ME_ENDPOINT_ID).url)
            },
            sessionPersistence = librusSessionPersistence,
            validateSession = { catalog ->
                val endpoints = ProtocolEndpointCatalog.from(catalog)
                val resolver = ProtocolUrlResolver(catalog, endpoints)
                val factory = ProtocolRequestFactory(endpoints, resolver)
                LibrusSessionValidator(factory, LibrusAuthenticationTransport(librusCookieJar)).validate()
            }
        )
    }
}

