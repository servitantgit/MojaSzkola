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
import pl.mojaszkola.app.protocol.ProtocolAuthenticationRequestFactory
import pl.mojaszkola.app.protocol.ProtocolCatalogRepository
import pl.mojaszkola.app.protocol.ProtocolEndpointCatalog
import pl.mojaszkola.app.protocol.ProtocolRequestFactory
import pl.mojaszkola.app.protocol.ProtocolUrlResolver
import pl.mojaszkola.app.session.AndroidKeystoreSessionCipher
import pl.mojaszkola.app.session.EncryptedSessionStore
import pl.mojaszkola.app.session.LibrusAccountSessionFactory
import pl.mojaszkola.app.session.LibrusCookieSnapshotCodec
import pl.mojaszkola.app.session.LibrusSessionPersistence
import pl.mojaszkola.app.session.SharedPreferencesEncryptedValueStorage

data class LibrusSyncSummary(
    val accountsUpdated: Int,
    val accountsNeedingLogin: Int,
    val accountsUnavailable: Int,
    val accountsAlreadySyncing: Int
) {
    val shouldRetry: Boolean get() = accountsUnavailable > 0
}

private enum class AccountSyncOutcome { Updated, NeedsLogin, Unavailable }

data class CachedLibrusDashboard(
    val profile: LibrusProfile?,
    val classMetadata: LibrusClassMetadata?,
    val timetable: LibrusTimetableWeek?,
    val grades: List<pl.mojaszkola.app.protocol.LibrusGrade>?,
    val homework: List<pl.mojaszkola.app.protocol.LibrusHomework>?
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

    fun accountScopedModuleCache(accountId: LibrusAccountId): AccountScopedModuleCache =
        AccountScopedModuleCache(moduleCache, accountId)

    /** Last successful cache write for each dashboard module, isolated to the selected account. */
    fun dashboardFreshness(accountId: String?, weekStart: String): Map<String, Long?> {
        val modules = listOf("profile" to "current", "class" to "current", "timetable" to weekStart,
            "grades" to "current", "homework" to "current")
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
        listOf("timetable", "homework", "grades", "profile", "class").forEach(moduleCache::clearModule)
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
                    LibrusLoginClient(factory, accountTransport(id), runtime.cookieJar)
                        .login(login, password, ProtocolRequestFactory(endpoints, resolver).create(LibrusSessionValidator.ME_ENDPOINT_ID).url)
                },
                sessionPersistence = runtime.persistence,
                validateSession = { catalog ->
                    val endpoints = ProtocolEndpointCatalog.from(catalog)
                    val resolver = ProtocolUrlResolver(catalog, endpoints)
                    val factory = ProtocolRequestFactory(endpoints, resolver)
                    LibrusSessionValidator(factory, accountTransport(id)).validate()
                }
            )
        }

    /** Authenticates first, then registers the account. Failed logins never create registry entries. */
    fun loginLibrusAccount(login: String, password: String, initialSyncWeekStart: String? = null): String {
        val accountId = LibrusAccountId.fromLogin(login)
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
            librusAccountRegistry.add(login)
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
            val scoped = accountScopedModuleCache(id)
            listOf("timetable", "homework", "grades", "profile", "class").forEach(scoped::clearModule)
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
            homework = read("homework", "current") { Json.decodeFromString<List<pl.mojaszkola.app.protocol.LibrusHomework>>(it) }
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
        librusAccountRegistry.snapshot().accounts.forEach { account ->
            val id = LibrusAccountId.fromValue(account.accountId)
            val lock = accountSyncLocks.computeIfAbsent(id) { java.util.concurrent.locks.ReentrantLock() }
            if (!lock.tryLock()) {
                alreadySyncing++
                return@forEach
            }
            try {
                when (refreshAccountData(account.accountId, weekStart)) {
                    AccountSyncOutcome.Updated -> updated++
                    AccountSyncOutcome.NeedsLogin -> needsLogin++
                    AccountSyncOutcome.Unavailable -> unavailable++
                }
            } finally {
                lock.unlock()
            }
        }
        return LibrusSyncSummary(updated, needsLogin, unavailable, alreadySyncing)
    }

    /** Compatibility entry point; it uses local restore and the same per-account sync lock. */
    fun refreshAccountDataInBackground(accountId: String, weekStart: String): Boolean {
        val id = LibrusAccountId.fromValue(accountId)
        val lock = accountSyncLocks.computeIfAbsent(id) { java.util.concurrent.locks.ReentrantLock() }
        if (!lock.tryLock()) return true
        return try {
            refreshAccountData(accountId, weekStart) != AccountSyncOutcome.Unavailable
        } finally {
            lock.unlock()
        }
    }

    private fun refreshAccountData(accountId: String, weekStart: String): AccountSyncOutcome {
        val id = LibrusAccountId.fromValue(accountId)
        if (librusAccountRegistry.snapshot().accounts.firstOrNull { it.accountId == accountId }?.requiresLogin == true) {
            return AccountSyncOutcome.NeedsLogin
        }
        fun markRequiresLogin(): AccountSyncOutcome {
            librusAccountRegistry.markRequiresLogin(accountId)
            return AccountSyncOutcome.NeedsLogin
        }
        when (accountCoordinator(id).restoreSession()) {
            pl.mojaszkola.app.protocol.SessionRestoreResult.RestoredLocally -> Unit
            pl.mojaszkola.app.protocol.SessionRestoreResult.NoSavedSession,
            pl.mojaszkola.app.protocol.SessionRestoreResult.SessionExpired -> return markRequiresLogin()
            pl.mojaszkola.app.protocol.SessionRestoreResult.CatalogUnavailable,
            pl.mojaszkola.app.protocol.SessionRestoreResult.SessionValidationUnavailable,
            pl.mojaszkola.app.protocol.SessionRestoreResult.SessionValidationUnknown,
            pl.mojaszkola.app.protocol.SessionRestoreResult.RestoredAndValidated -> return AccountSyncOutcome.Unavailable
        }

        var transientFailure = false
        when (val profileResult = loadLibrusProfile(accountId)) {
            is LibrusProfileResult.Success -> {
                profileResult.profile.displayName?.let { librusAccountRegistry.updateDisplayName(accountId, it) }
            }
            LibrusProfileResult.Unauthorized -> return markRequiresLogin()
            LibrusProfileResult.Unavailable -> transientFailure = true
            LibrusProfileResult.Unknown -> Unit
        }
        when (loadLibrusClass(accountId)) {
            is LibrusClassResult.Success -> Unit
            LibrusClassResult.Unauthorized -> return markRequiresLogin()
            LibrusClassResult.Unavailable -> transientFailure = true
            LibrusClassResult.Unknown -> Unit
        }
        val timetable = loadLibrusTimetable(accountId, weekStart)
        val teacherSubjects = when (timetable) {
            is LibrusTimetableResult.Success -> {
                LibrusHomeworkRepository.teacherSubjectMap(timetable.week)
            }
            LibrusTimetableResult.Unauthorized -> return markRequiresLogin()
            LibrusTimetableResult.Unavailable -> {
                transientFailure = true
                emptyMap()
            }
            LibrusTimetableResult.Unknown -> emptyMap()
        }
        when (loadLibrusGrades(accountId)) {
            is LibrusGradesResult.Success -> Unit
            LibrusGradesResult.Unauthorized -> return markRequiresLogin()
            LibrusGradesResult.Unavailable -> transientFailure = true
            LibrusGradesResult.Unknown -> Unit
        }
        when (loadLibrusHomework(accountId, teacherSubjects)) {
            is LibrusHomeworkResult.Success -> Unit
            LibrusHomeworkResult.Unauthorized -> return markRequiresLogin()
            LibrusHomeworkResult.Unavailable -> transientFailure = true
            LibrusHomeworkResult.Unknown -> Unit
        }
        return if (transientFailure) AccountSyncOutcome.Unavailable else AccountSyncOutcome.Updated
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
