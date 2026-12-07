package pl.mojaszkola.app.protocol

import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import pl.mojaszkola.app.session.LibrusSessionPersistence

fun interface LibrusLoginAction {
    fun login(catalog: ProtocolCatalog, login: String, password: String): LibrusLoginSession
}

sealed interface SessionRestoreResult {
    data object RestoredLocally : SessionRestoreResult
    data object RestoredAndValidated : SessionRestoreResult
    data object SessionExpired : SessionRestoreResult
    data object SessionValidationUnavailable : SessionRestoreResult
    data object SessionValidationUnknown : SessionRestoreResult
    data object NoSavedSession : SessionRestoreResult
    data object CatalogUnavailable : SessionRestoreResult
}

class LibrusAuthenticationCoordinator(
    private val loadCatalog: () -> CatalogLoadResult,
    private val loginAction: LibrusLoginAction,
    private val sessionPersistence: LibrusSessionPersistence,
    private val validateSession: (ProtocolCatalog) -> LibrusSessionValidationResult = {
        LibrusSessionValidationResult.Unknown
    },
    private val loadCachedCatalog: () -> CatalogLoadResult = loadCatalog,
    private val refreshSessionAction: (ProtocolCatalog) -> LibrusSessionRefreshResult = {
        LibrusSessionRefreshResult.NotRefreshed
    },
    private val forceRefreshSessionAction: ((ProtocolCatalog) -> LibrusSessionRefreshResult)? = null
) {
    @Throws(IOException::class, LibrusLoginRejectedException::class, LibrusSessionNotEstablishedException::class)
    fun login(login: String, password: String): LibrusLoginSession {
        require(login.isNotBlank()) { "Login must not be empty" }
        require(password.isNotEmpty()) { "Password must not be empty" }

        val catalog = when (val result = loadCatalog()) {
            is CatalogLoadResult.Updated -> result.catalog
            is CatalogLoadResult.NotModified -> result.catalog
            is CatalogLoadResult.Cached -> result.catalog
            is CatalogLoadResult.Failed -> throw IOException(result.reason)
        }
        sessionPersistence.beginLoginAttempt()
        val session = loginAction.login(catalog, login, password)
        try {
            sessionPersistence.persistEstablishedSession(session.gatewayUrl)
        } catch (error: Exception) {
            sessionPersistence.clear()
            throw error
        }
        return session
    }

    /** Restores the encrypted snapshot and checks it against a protected Librus gateway resource. */
    fun restoreAndValidateSession(): SessionRestoreResult {
        val catalog = availableCatalog() ?: return if (lastCatalogFailed) {
            SessionRestoreResult.CatalogUnavailable
        } else {
            SessionRestoreResult.NoSavedSession
        }
        val gateway = trustedGateway(catalog) ?: return SessionRestoreResult.NoSavedSession
        if (!sessionPersistence.restoreSession(gateway)) return SessionRestoreResult.NoSavedSession

        return when (validateSession(catalog)) {
            LibrusSessionValidationResult.Valid -> SessionRestoreResult.RestoredAndValidated
            LibrusSessionValidationResult.Unauthorized -> {
                sessionPersistence.clear()
                SessionRestoreResult.SessionExpired
            }
            LibrusSessionValidationResult.Unavailable -> SessionRestoreResult.SessionValidationUnavailable
            LibrusSessionValidationResult.Unknown -> SessionRestoreResult.SessionValidationUnknown
        }
    }

    /** Local-only restore retained for explicit callers; it makes no server-validity claim. */
    fun restoreSession(): SessionRestoreResult {
        val catalog = availableCatalog(loadCachedCatalog) ?: return if (lastCatalogFailed) {
            SessionRestoreResult.CatalogUnavailable
        } else {
            SessionRestoreResult.NoSavedSession
        }
        val gateway = trustedGateway(catalog) ?: return SessionRestoreResult.NoSavedSession
        return if (sessionPersistence.restoreSession(gateway)) {
            SessionRestoreResult.RestoredLocally
        } else {
            SessionRestoreResult.NoSavedSession
        }
    }

    /** Renews an idle Synergia session without asking for the user's password. */
    fun refreshSession(force: Boolean = false): LibrusSessionRefreshResult {
        val catalog = availableCatalog(loadCachedCatalog)
            ?: availableCatalog(loadCatalog)
            ?: return LibrusSessionRefreshResult.Unavailable
        return if (force) {
            (forceRefreshSessionAction ?: refreshSessionAction)(catalog)
        } else {
            refreshSessionAction(catalog)
        }
    }

    private var lastCatalogFailed = false

    private fun availableCatalog(loader: () -> CatalogLoadResult = loadCatalog): ProtocolCatalog? {
        lastCatalogFailed = false
        return when (val result = loader()) {
            is CatalogLoadResult.Updated -> result.catalog
            is CatalogLoadResult.NotModified -> result.catalog
            is CatalogLoadResult.Cached -> result.catalog
            is CatalogLoadResult.Failed -> {
                lastCatalogFailed = true
                null
            }
        }
    }

    private fun trustedGateway(catalog: ProtocolCatalog) =
        catalog.baseUrls["gateway"]?.toHttpUrlOrNull()?.takeIf { gateway ->
            val host = gateway.host.lowercase()
            gateway.scheme == "https" && gateway.port == 443 &&
                (host == "librus.pl" || host.endsWith(".librus.pl")) &&
                gateway.encodedUsername.isEmpty() && gateway.encodedPassword.isEmpty() &&
                gateway.fragment == null
        }

    fun logout() {
        sessionPersistence.clear()
    }
}

/** Outcomes that permit the UI to switch to the restored account. */
fun SessionRestoreResult.isUsableForAccountSwitch(): Boolean = when (this) {
    SessionRestoreResult.RestoredLocally,
    SessionRestoreResult.RestoredAndValidated,
    SessionRestoreResult.SessionValidationUnavailable,
    SessionRestoreResult.SessionValidationUnknown -> true
    SessionRestoreResult.SessionExpired,
    SessionRestoreResult.NoSavedSession,
    SessionRestoreResult.CatalogUnavailable -> false
}
