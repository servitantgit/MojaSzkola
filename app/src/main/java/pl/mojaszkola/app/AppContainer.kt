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
import pl.mojaszkola.app.protocol.LibrusMailboxTransport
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
import pl.mojaszkola.app.protocol.LibrusMessagesRepository
import pl.mojaszkola.app.protocol.LibrusSchoolNoticesRepository
import pl.mojaszkola.app.protocol.LibrusSchoolNoticesCache
import pl.mojaszkola.app.protocol.LibrusSchoolNoticesResult
import pl.mojaszkola.app.protocol.LibrusSchoolNotice
import pl.mojaszkola.app.protocol.LibrusMessagesCache
import pl.mojaszkola.app.protocol.LibrusMessagesResult
import pl.mojaszkola.app.protocol.LibrusMessageDetailResult
import pl.mojaszkola.app.protocol.LibrusMessageDetail
import pl.mojaszkola.app.protocol.LibrusMessageSummary
import pl.mojaszkola.app.protocol.LibrusMessagesSessionBootstrap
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

private enum class AccountSyncOutcome { Updated, NeedsLogin, Unavailable }
private enum class MessagesSessionPreparation { Ready, Unauthorized, Unavailable }

data class CachedLibrusDashboard(
    val profile: LibrusProfile?,
    val classMetadata: LibrusClassMetadata?,
    val timetable: LibrusTimetableWeek?,
    val grades: List<pl.mojaszkola.app.protocol.LibrusGrade>?,
    val homework: List<pl.mojaszkola.app.protocol.LibrusHomework>?,
    val announcements: List<LibrusSchoolNotice>?
)

/** Application-scoped dependencies. Network operations run on a background dispatcher. */
class AppContainer(
    applicationContext: Context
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

    /** Last successful cache write for each dashboard module, isolated to the selected account. */
    fun dashboardFreshness(accountId: String?, weekStart: String): Map<String, Long?> {
        val modules = listOf("profile" to "current", "class" to "current", "timetable" to weekStart,
            "grades" to "current", "homework" to "current", "announcements" to "current")
        val cache = accountId?.let { accountScopedModuleCache(LibrusAccountId.fromValue(it)) }
        return modules.associate { (module, key) ->
            module to if (cache == null) moduleCache.updatedAt(module, key) else cache.updatedAt(module, key)
        }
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
        listOf("timetable", "homework", "grades", "profile", "class", "messages", "announcements").forEach(moduleCache::clearModule)
    }


    private val accountRuntimes = java.util.concurrent.ConcurrentHashMap<LibrusAccountId, pl.mojaszkola.app.session.LibrusAccountSessionRuntime>()
    private val accountCoordinators = java.util.concurrent.ConcurrentHashMap<LibrusAccountId, LibrusAuthenticationCoordinator>()
    private val accountSyncLocks = java.util.concurrent.ConcurrentHashMap<LibrusAccountId, java.util.concurrent.locks.ReentrantLock>()

    private fun accountRuntime(accountId: LibrusAccountId) =
        accountRuntimes.computeIfAbsent(accountId) { librusAccountSessionFactory.create(it) }

    /** Uses the account-scoped cookie jar; snapshot writes are driven by actual cookie changes. */
    private fun accountTransport(accountId: LibrusAccountId): LibrusAuthenticationTransport {
        return LibrusAuthenticationTransport(accountRuntime(accountId).cookieJar)
    }

    /** Dedicated mailbox executor; write permissions never reach other repositories. */
    private fun accountMailboxTransport(accountId: LibrusAccountId): LibrusMailboxTransport =
        LibrusMailboxTransport(accountRuntime(accountId).cookieJar)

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
                    LibrusSessionRefresher(runtime.cookieJar, accountTransport(id)).refresh(gateway)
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
            check(librusAccountRegistry.snapshot().accounts.any { it.accountId == accountId.value } ||
                librusAccountRegistry.snapshot().accounts.size < 3) { "Maximum number of Librus accounts reached" }
            try {
                accountCoordinator(accountId).login(login, password)
            } catch (error: Exception) {
                accountRuntime(accountId).clear()
                throw error
            }
            messagesApiRoots.remove(accountId)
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
            messagesApiRoots.remove(id)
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
            listOf("timetable", "homework", "grades", "profile", "class", "messages", "announcements", "additional_lessons").forEach(scoped::clearModule)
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
            announcements = read("announcements", "current") { Json.decodeFromString<List<LibrusSchoolNotice>>(it) }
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
        return LibrusProfileRepository(pair.second, accountTransport(id), profileCache).load()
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
        return LibrusClassRepository(pair.second, accountTransport(id), classCache).load()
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
        return LibrusGradesRepository(pair.second, accountTransport(id), gradesCache).load()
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
        return LibrusHomeworkRepository(pair.second, accountTransport(id), homeworkCache).load(teacherSubjects)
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
        return LibrusSchoolNoticesRepository(pair.second, accountTransport(id), noticesCache).load()
    }

    private fun messagesCache(accountId: LibrusAccountId): LibrusMessagesCache {
        val cache = accountScopedModuleCache(accountId)
        return object : LibrusMessagesCache {
            override fun readInbox(): List<LibrusMessageSummary>? = cache.read("messages", "inbox")?.let {
                runCatching { Json.decodeFromString<List<LibrusMessageSummary>>(it) }
                    .getOrElse { cache.delete("messages", "inbox"); null }
            }
            override fun writeInbox(messages: List<LibrusMessageSummary>) {
                cache.save("messages", "inbox", Json.encodeToString(messages))
            }
            override fun readSent(): List<LibrusMessageSummary>? = cache.read("messages", "sent")?.let {
                runCatching { Json.decodeFromString<List<LibrusMessageSummary>>(it) }
                    .getOrElse { cache.delete("messages", "sent"); null }
            }
            override fun writeSent(messages: List<LibrusMessageSummary>) {
                cache.save("messages", "sent", Json.encodeToString(messages))
            }
            override fun readMessage(id: String): LibrusMessageDetail? {
                val key = "message_" + id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(96)
                return cache.read("messages", key)?.let {
                    runCatching { Json.decodeFromString<LibrusMessageDetail>(it) }
                        .getOrElse { cache.delete("messages", key); null }
                }
            }
            override fun writeMessage(message: LibrusMessageDetail) {
                val key = "message_" + message.id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(96)
                cache.save("messages", key, Json.encodeToString(message))
            }
        }
    }

    private fun prepareMessagesSession(accountId: String, id: LibrusAccountId): MessagesSessionPreparation {
        if (librusAccountRegistry.snapshot().accounts.firstOrNull { it.accountId == accountId }?.requiresLogin == true) {
            if (!tryAutomaticLibrusReauthentication(id)) return MessagesSessionPreparation.Unauthorized
        }
        return when (accountCoordinator(id).restoreSession()) {
            pl.mojaszkola.app.protocol.SessionRestoreResult.RestoredLocally,
            pl.mojaszkola.app.protocol.SessionRestoreResult.RestoredAndValidated -> MessagesSessionPreparation.Ready
            pl.mojaszkola.app.protocol.SessionRestoreResult.NoSavedSession,
            pl.mojaszkola.app.protocol.SessionRestoreResult.SessionExpired ->
                if (tryAutomaticLibrusReauthentication(id)) MessagesSessionPreparation.Ready
                else MessagesSessionPreparation.Unauthorized
            else -> MessagesSessionPreparation.Unavailable
        }
    }

    /**
     * In-memory only. Mirrors the reference client's 30 minute window after the Wiadomości SPA API
     * stayed unauthorized even after both recovery stages: skip bootstrap, SPA calls and password
     * re-login, and use the Synergia fallbacks directly.
     */
    private data class MessagesApiUnavailable(val untilMillis: Long, val root: String?)

    private val messagesApiUnavailable = java.util.concurrent.ConcurrentHashMap<LibrusAccountId, MessagesApiUnavailable>()
    // Matches WolnaSzkola's session-scoped apiRoot: choose once, retain until a fresh login.
    private val messagesApiRoots = java.util.concurrent.ConcurrentHashMap<LibrusAccountId, String>()

    private fun messagesApiMarker(id: LibrusAccountId): MessagesApiUnavailable? {
        val marker = messagesApiUnavailable[id] ?: return null
        if (System.currentTimeMillis() >= marker.untilMillis) {
            messagesApiUnavailable.remove(id)
            return null
        }
        return marker
    }

    private fun markMessagesApiUnavailable(id: LibrusAccountId, root: String?) {
        messagesApiUnavailable[id] = MessagesApiUnavailable(
            System.currentTimeMillis() + MESSAGES_API_UNAVAILABLE_MS, root
        )
    }

    private fun clearMessagesApiUnavailable(id: LibrusAccountId) {
        messagesApiUnavailable.remove(id)
    }

    /** Establishes Librus' separate messages-domain session on demand. */
    private fun bootstrapMessagesSession(id: LibrusAccountId): LibrusMessagesSessionBootstrap.Result {
        val requestFactory = runCatching { accountCatalogFactory()?.second }.getOrNull()
            ?: return LibrusMessagesSessionBootstrap.Result(false, "inbox_catalog=unavailable")
        val result = LibrusMessagesSessionBootstrap(
            accountTransport(id),
            accountRuntime(id).cookieJar,
            requestFactory
        ).establishWithDiagnostics(messagesApiRoots[id])
        if (result.ready) result.selectedApiRoot?.let { messagesApiRoots[id] = it }
        return result
    }

    private fun createLibrusMessagesRepository(
        id: LibrusAccountId,
        requestFactory: ProtocolRequestFactory,
        initialApiRoot: String?
    ): LibrusMessagesRepository {
        var selectedApiRoot = initialApiRoot ?: "gateway"
        return LibrusMessagesRepository(
            requestFactory,
            accountMailboxTransport(id),
            messagesCache(id),
            recoverSynergiaAccess = {
                val authenticated = tryAutomaticLibrusReauthentication(id)
                if (authenticated) {
                    val refreshed = bootstrapMessagesSession(id)
                    if (refreshed.ready) selectedApiRoot = refreshed.selectedApiRoot ?: selectedApiRoot
                }
                authenticated
            },
            apiRootProvider = { selectedApiRoot }
        )
    }

    fun loadLibrusMessages(accountId: String): LibrusMessagesResult {
        val id = LibrusAccountId.fromValue(accountId)
        val lock = accountSyncLocks.computeIfAbsent(id) { java.util.concurrent.locks.ReentrantLock() }
        if (!lock.tryLock()) return LibrusMessagesResult.Unavailable
        return try {
            when (prepareMessagesSession(accountId, id)) {
                MessagesSessionPreparation.Ready -> Unit
                MessagesSessionPreparation.Unauthorized -> return LibrusMessagesResult.Unauthorized
                MessagesSessionPreparation.Unavailable -> return LibrusMessagesResult.Failure("session_preparation=unavailable")
            }
            messagesApiMarker(id)?.let { marker ->
                val rf = runCatching { accountCatalogFactory()?.second }.getOrNull()
                    ?: return LibrusMessagesResult.Failure("inbox_catalog=unavailable")
                return createLibrusMessagesRepository(id, rf, marker.root).loadInboxFallback()
            }
            val bootstrap = bootstrapMessagesSession(id)
            if (!bootstrap.ready) return LibrusMessagesResult.Failure(bootstrap.diagnostic)
            val requestFactory = runCatching { accountCatalogFactory()?.second }.getOrNull()
                ?: return LibrusMessagesResult.Failure("inbox_catalog=unavailable")
            val repository = createLibrusMessagesRepository(id, requestFactory, bootstrap.selectedApiRoot)
            when (val primary = repository.loadInboxPrimary()) {
                is LibrusMessagesResult.Success -> {
                    if (primary.messages.isNotEmpty()) primary
                    else {
                        val fallback = repository.loadInboxFallback()
                        if (fallback is LibrusMessagesResult.Success && fallback.messages.isNotEmpty()) fallback else primary
                    }
                }
                LibrusMessagesResult.Unauthorized -> {
                    val recovery = LibrusMessagesSessionBootstrap(
                        accountTransport(id), accountRuntime(id).cookieJar, requestFactory
                    ).recoverAfterApiUnauthorized(
                        reauthenticate = { tryAutomaticLibrusReauthentication(id) },
                        validateInbox = { recoveredRoot ->
                            createLibrusMessagesRepository(id, requestFactory, recoveredRoot ?: bootstrap.selectedApiRoot)
                                .loadInboxPrimary()
                        },
                        selectedApiRoot = bootstrap.selectedApiRoot
                    )
                    if (recovery.ready) {
                        clearMessagesApiUnavailable(id)
                        recovery.selectedApiRoot?.let { messagesApiRoots[id] = it }
                    }
                    else markMessagesApiUnavailable(id, recovery.selectedApiRoot ?: bootstrap.selectedApiRoot)
                    val recoveredRepository = createLibrusMessagesRepository(
                        id, requestFactory, recovery.selectedApiRoot ?: bootstrap.selectedApiRoot
                    )
                    if (recovery.ready) {
                        val recoveredPrimary = recovery.apiResult
                        if (recoveredPrimary is LibrusMessagesResult.Success && recoveredPrimary.messages.isNotEmpty()) {
                            recoveredPrimary
                        } else {
                            val fallback = recoveredRepository.loadInboxFallback()
                            if (fallback is LibrusMessagesResult.Success && fallback.messages.isNotEmpty()) fallback
                            else recoveredPrimary ?: fallback
                        }
                    } else recoveredRepository.loadInboxFallback()
                }
                else -> repository.loadInboxFallback()
            }
        } finally { lock.unlock() }
    }

    fun loadLibrusSentMessages(accountId: String): LibrusMessagesResult {
        val id = LibrusAccountId.fromValue(accountId)
        val lock = accountSyncLocks.computeIfAbsent(id) { java.util.concurrent.locks.ReentrantLock() }
        if (!lock.tryLock()) return LibrusMessagesResult.Unavailable
        return try {
            when (prepareMessagesSession(accountId, id)) {
                MessagesSessionPreparation.Ready -> Unit
                MessagesSessionPreparation.Unauthorized -> return LibrusMessagesResult.Unauthorized
                MessagesSessionPreparation.Unavailable -> return LibrusMessagesResult.Failure("session_preparation=unavailable")
            }
            messagesApiMarker(id)?.let { marker ->
                val rf = runCatching { accountCatalogFactory()?.second }.getOrNull()
                    ?: return LibrusMessagesResult.Failure("sent_catalog=unavailable")
                return createLibrusMessagesRepository(id, rf, marker.root).loadSentFallback()
            }
            val bootstrap = bootstrapMessagesSession(id)
            if (!bootstrap.ready) return LibrusMessagesResult.Failure(bootstrap.diagnostic)
            val requestFactory = runCatching { accountCatalogFactory()?.second }.getOrNull()
                ?: return LibrusMessagesResult.Failure("sent_catalog=unavailable")
            val repository = createLibrusMessagesRepository(id, requestFactory, bootstrap.selectedApiRoot)
            when (val primary = repository.loadSentPrimary()) {
                is LibrusMessagesResult.Success -> {
                    if (primary.messages.isNotEmpty()) primary
                    else {
                        val fallback = repository.loadSentFallback()
                        if (fallback is LibrusMessagesResult.Success && fallback.messages.isNotEmpty()) fallback else primary
                    }
                }
                LibrusMessagesResult.Unauthorized -> {
                    val recovery = LibrusMessagesSessionBootstrap(
                        accountTransport(id), accountRuntime(id).cookieJar, requestFactory
                    ).recoverAfterApiUnauthorized(
                        reauthenticate = { tryAutomaticLibrusReauthentication(id) },
                        validateInbox = { recoveredRoot ->
                            createLibrusMessagesRepository(id, requestFactory, recoveredRoot ?: bootstrap.selectedApiRoot)
                                .loadSentPrimary()
                        },
                        selectedApiRoot = bootstrap.selectedApiRoot
                    )
                    if (recovery.ready) {
                        clearMessagesApiUnavailable(id)
                        recovery.selectedApiRoot?.let { messagesApiRoots[id] = it }
                    }
                    else markMessagesApiUnavailable(id, recovery.selectedApiRoot ?: bootstrap.selectedApiRoot)
                    val recoveredRepository = createLibrusMessagesRepository(
                        id, requestFactory, recovery.selectedApiRoot ?: bootstrap.selectedApiRoot
                    )
                    if (recovery.ready) {
                        val recoveredPrimary = recovery.apiResult
                        if (recoveredPrimary is LibrusMessagesResult.Success && recoveredPrimary.messages.isNotEmpty()) {
                            recoveredPrimary
                        } else {
                            val fallback = recoveredRepository.loadSentFallback()
                            if (fallback is LibrusMessagesResult.Success && fallback.messages.isNotEmpty()) fallback
                            else recoveredPrimary ?: fallback
                        }
                    } else recoveredRepository.loadSentFallback()
                }
                else -> repository.loadSentFallback()
            }
        } finally { lock.unlock() }
    }

    fun openLibrusMessage(accountId: String, messageId: String): LibrusMessageDetailResult {
        val id = LibrusAccountId.fromValue(accountId)
        val lock = accountSyncLocks.computeIfAbsent(id) { java.util.concurrent.locks.ReentrantLock() }
        if (!lock.tryLock()) return LibrusMessageDetailResult.Unavailable
        return try {
            when (prepareMessagesSession(accountId, id)) {
                MessagesSessionPreparation.Ready -> Unit
                MessagesSessionPreparation.Unauthorized -> return LibrusMessageDetailResult.Unauthorized
                MessagesSessionPreparation.Unavailable -> return LibrusMessageDetailResult.Unavailable
            }
            messagesApiMarker(id)?.let { marker ->
                val rf = runCatching { accountCatalogFactory()?.second }.getOrNull()
                    ?: return LibrusMessageDetailResult.Unavailable
                return createLibrusMessagesRepository(id, rf, marker.root).openMessageFallback(messageId, sent = false)
            }
            val bootstrap = bootstrapMessagesSession(id)
            if (!bootstrap.ready) return LibrusMessageDetailResult.Unavailable
            val requestFactory = runCatching { accountCatalogFactory()?.second }.getOrNull() ?: return LibrusMessageDetailResult.Unavailable
            val repository = createLibrusMessagesRepository(id, requestFactory, bootstrap.selectedApiRoot)
            when (val primary = repository.openMessagePrimary(messageId, sent = false)) {
                is LibrusMessageDetailResult.Success -> primary
                LibrusMessageDetailResult.Unknown -> primary
                LibrusMessageDetailResult.Unauthorized -> {
                    val recovery = LibrusMessagesSessionBootstrap(
                        accountTransport(id), accountRuntime(id).cookieJar, requestFactory
                    ).recoverAfterApiUnauthorized(
                        reauthenticate = { tryAutomaticLibrusReauthentication(id) },
                        validateInbox = { recoveredRoot ->
                            createLibrusMessagesRepository(id, requestFactory, recoveredRoot ?: bootstrap.selectedApiRoot)
                                .loadInboxPrimary()
                        },
                        selectedApiRoot = bootstrap.selectedApiRoot
                    )
                    if (recovery.ready) {
                        clearMessagesApiUnavailable(id)
                        recovery.selectedApiRoot?.let { messagesApiRoots[id] = it }
                    }
                    else markMessagesApiUnavailable(id, recovery.selectedApiRoot ?: bootstrap.selectedApiRoot)
                    val recoveredRepository = createLibrusMessagesRepository(
                        id, requestFactory, recovery.selectedApiRoot ?: bootstrap.selectedApiRoot
                    )
                    if (recovery.ready) {
                        when (val retried = recoveredRepository.openMessagePrimary(messageId, sent = false)) {
                            is LibrusMessageDetailResult.Success -> retried
                            LibrusMessageDetailResult.Unknown -> retried
                            else -> recoveredRepository.openMessageFallback(messageId, sent = false)
                        }
                    } else recoveredRepository.openMessageFallback(messageId, sent = false)
                }
                else -> repository.openMessageFallback(messageId, sent = false)
            }
        } finally { lock.unlock() }
    }
    fun openLibrusSentMessage(accountId: String, messageId: String): LibrusMessageDetailResult {
        val id = LibrusAccountId.fromValue(accountId)
        val lock = accountSyncLocks.computeIfAbsent(id) { java.util.concurrent.locks.ReentrantLock() }
        if (!lock.tryLock()) return LibrusMessageDetailResult.Unavailable
        return try {
            when (prepareMessagesSession(accountId, id)) {
                MessagesSessionPreparation.Ready -> Unit
                MessagesSessionPreparation.Unauthorized -> return LibrusMessageDetailResult.Unauthorized
                MessagesSessionPreparation.Unavailable -> return LibrusMessageDetailResult.Unavailable
            }
            messagesApiMarker(id)?.let { marker ->
                val rf = runCatching { accountCatalogFactory()?.second }.getOrNull()
                    ?: return LibrusMessageDetailResult.Unavailable
                return createLibrusMessagesRepository(id, rf, marker.root).openMessageFallback(messageId, sent = true)
            }
            val bootstrap = bootstrapMessagesSession(id)
            if (!bootstrap.ready) return LibrusMessageDetailResult.Unavailable
            val requestFactory = runCatching { accountCatalogFactory()?.second }.getOrNull()
                ?: return LibrusMessageDetailResult.Unavailable
            val repository = createLibrusMessagesRepository(id, requestFactory, bootstrap.selectedApiRoot)
            when (val primary = repository.openMessagePrimary(messageId, sent = true)) {
                is LibrusMessageDetailResult.Success -> primary
                LibrusMessageDetailResult.Unknown -> primary
                LibrusMessageDetailResult.Unauthorized -> {
                    val recovery = LibrusMessagesSessionBootstrap(
                        accountTransport(id), accountRuntime(id).cookieJar, requestFactory
                    ).recoverAfterApiUnauthorized(
                        reauthenticate = { tryAutomaticLibrusReauthentication(id) },
                        validateInbox = { recoveredRoot ->
                            createLibrusMessagesRepository(id, requestFactory, recoveredRoot ?: bootstrap.selectedApiRoot)
                                .loadSentPrimary()
                        },
                        selectedApiRoot = bootstrap.selectedApiRoot
                    )
                    if (recovery.ready) {
                        clearMessagesApiUnavailable(id)
                        recovery.selectedApiRoot?.let { messagesApiRoots[id] = it }
                    }
                    else markMessagesApiUnavailable(id, recovery.selectedApiRoot ?: bootstrap.selectedApiRoot)
                    val recoveredRepository = createLibrusMessagesRepository(
                        id, requestFactory, recovery.selectedApiRoot ?: bootstrap.selectedApiRoot
                    )
                    if (recovery.ready) {
                        when (val retried = recoveredRepository.openMessagePrimary(messageId, sent = true)) {
                            is LibrusMessageDetailResult.Success -> retried
                            LibrusMessageDetailResult.Unknown -> retried
                            else -> recoveredRepository.openMessageFallback(messageId, sent = true)
                        }
                    } else recoveredRepository.openMessageFallback(messageId, sent = true)
                }
                else -> repository.openMessageFallback(messageId, sent = true)
            }
        } finally { lock.unlock() }
    }

    fun loadLibrusMessageRecipients(accountId: String): List<pl.mojaszkola.app.protocol.LibrusMessageRecipient> {
        val id = LibrusAccountId.fromValue(accountId)
        val lock = accountSyncLocks.computeIfAbsent(id) { java.util.concurrent.locks.ReentrantLock() }
        if (!lock.tryLock()) return emptyList()
        return try {
            when (prepareMessagesSession(accountId, id)) {
                MessagesSessionPreparation.Ready -> Unit
                else -> return emptyList()
            }
            val bootstrap = bootstrapMessagesSession(id)
            if (!bootstrap.ready) return emptyList()
            val requestFactory = runCatching { accountCatalogFactory()?.second }.getOrNull() ?: return emptyList()
            createLibrusMessagesRepository(id, requestFactory, bootstrap.selectedApiRoot).loadRecipients()
        } finally {
            lock.unlock()
        }
    }

    fun sendLibrusMessage(
        accountId: String,
        recipient: pl.mojaszkola.app.protocol.LibrusMessageRecipient,
        subject: String,
        body: String
    ): Boolean {
        val id = LibrusAccountId.fromValue(accountId)
        val lock = accountSyncLocks.computeIfAbsent(id) { java.util.concurrent.locks.ReentrantLock() }
        if (!lock.tryLock()) return false
        return try {
            when (prepareMessagesSession(accountId, id)) {
                MessagesSessionPreparation.Ready -> Unit
                else -> return false
            }
            val bootstrap = bootstrapMessagesSession(id)
            if (!bootstrap.ready) return false
            val requestFactory = runCatching { accountCatalogFactory()?.second }.getOrNull() ?: return false
            createLibrusMessagesRepository(id, requestFactory, bootstrap.selectedApiRoot)
                .sendNewMessage(recipient, subject, body)
        } finally {
            lock.unlock()
        }
    }

    /** Sends a reply using the account-scoped Synergia HTML compose flow. */
    fun replyLibrusMessage(accountId: String, messageId: String, body: String): Boolean {
        val id = LibrusAccountId.fromValue(accountId)
        val lock = accountSyncLocks.computeIfAbsent(id) { java.util.concurrent.locks.ReentrantLock() }
        if (!lock.tryLock()) return false
        return try {
            when (prepareMessagesSession(accountId, id)) {
                MessagesSessionPreparation.Ready -> Unit
                else -> return false
            }
            val bootstrap = bootstrapMessagesSession(id)
            if (!bootstrap.ready) return false
            val requestFactory = runCatching { accountCatalogFactory()?.second }.getOrNull() ?: return false
            val repository = createLibrusMessagesRepository(id, requestFactory, bootstrap.selectedApiRoot)
            repository.replyToMessage(messageId, body)
        } finally {
            lock.unlock()
        }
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
        return LibrusTimetableRepository(pair.second, accountTransport(id), timetableCache).load(weekStart)
    }


    /**
     * One shared synchronization path for manual and scheduled refresh.
     * Each account is restored locally, then its data modules are fetched once in sequence.
     * A running sync for an account is never duplicated by another trigger.
     */
    fun refreshAllRegisteredAccounts(weekStart: String): LibrusSyncSummary {
        var updated = 0
        var needsLogin = 0
        var unavailable = 0
        var alreadySyncing = 0
        val diagnostics = mutableListOf<SyncDiagnostic>()
        librusAccountRegistry.snapshot().accounts.forEach { account ->
            val id = LibrusAccountId.fromValue(account.accountId)
            val lock = accountSyncLocks.computeIfAbsent(id) { java.util.concurrent.locks.ReentrantLock() }
            if (!lock.tryLock()) {
                alreadySyncing++
                return@forEach
            }
            try {
                when (refreshAccountData(account.accountId, weekStart, diagnostics)) {
                    AccountSyncOutcome.Updated -> updated++
                    AccountSyncOutcome.NeedsLogin -> needsLogin++
                    AccountSyncOutcome.Unavailable -> unavailable++
                }
            } finally {
                lock.unlock()
            }
        }
        return LibrusSyncSummary(updated, needsLogin, unavailable, alreadySyncing, diagnostics)
    }

    /** Refreshes only the requested timetable week using the established account/session path. */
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
            messagesApiRoots.remove(accountId)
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
        timetableOnly: Boolean = false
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
                return refreshAccountData(accountId, weekStart, diagnostics, sessionRetryCount, false, true, timetableOnly)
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
                return refreshAccountData(accountId, weekStart, diagnostics, sessionRetryCount, false, true, timetableOnly)
            }
            record(module, SyncDiagnosticCodes.SESSION_EXPIRED, detail)
            return AccountSyncOutcome.NeedsLogin
        }
        // A 401 from an individual data feed is not proof that the whole Librus
        // session expired. Confirm it against the protected /Me gateway endpoint.
        fun handleUnauthorized(module: String): AccountSyncOutcome {
            if (sessionRetryCount == 0 &&
                accountCoordinator(id).refreshSession() == LibrusSessionRefreshResult.Refreshed
            ) {
                diagnostics?.let {
                    while (it.size > diagnosticsStartIndex) it.removeAt(it.lastIndex)
                }
                return refreshAccountData(
                    accountId = accountId,
                    weekStart = weekStart,
                    diagnostics = diagnostics,
                    sessionRetryCount = 1,
                    skipSessionRefresh = true,
                    timetableOnly = timetableOnly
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
        if (transientFailure && successfulModules > 0) {
            record("Синхронізація", SyncDiagnosticCodes.PARTIAL_SYNC)
        }
        return if (transientFailure) AccountSyncOutcome.Unavailable else AccountSyncOutcome.Updated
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

private const val MESSAGES_API_UNAVAILABLE_MS = 30L * 60L * 1000L
