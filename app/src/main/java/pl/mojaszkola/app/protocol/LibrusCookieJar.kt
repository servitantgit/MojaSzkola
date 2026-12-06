package pl.mojaszkola.app.protocol

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * In-memory cookie storage for the Librus authentication/session flow.
 *
 * OkHttp applies cookie domain, path, expiry, and Secure matching when loading
 * cookies. This jar adds an explicit Librus host boundary around that behavior.
 */
class LibrusCookieJar : CookieJar {
    @Volatile var explicitCookies: Boolean = false
    private val cookies = mutableListOf<Cookie>()
    private val messagesCookieIdentities = mutableSetOf<CookieIdentity>()

    @Volatile
    private var sessionCookieChangeListener: (() -> Unit)? = null

    /** Installs the account-scoped listener used to persist changed session cookies. */
    fun setSessionCookieChangeListener(listener: (() -> Unit)?) {
        sessionCookieChangeListener = listener
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!isTrustedLibrusUrl(url)) return

        val sessionCookiesChanged = synchronized(this) {
            val before = sessionCookieState()
            val now = System.currentTimeMillis()
            this.cookies.removeAll { cookie ->
                if (cookie.expiresAt <= now) messagesCookieIdentities.remove(CookieIdentity(cookie.name, cookie.domain, cookie.path))
                cookie.expiresAt <= now
            }

            cookies.forEach { cookie ->
                if (!isTrustedCookieDomain(cookie.domain) || !cookieMatchesResponseHost(cookie, url)) {
                    return@forEach
                }

                val identity = CookieIdentity(cookie.name, cookie.domain, cookie.path)
                this.cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
                if (url.host == MESSAGES_HOST) messagesCookieIdentities.add(identity)
                if (cookie.expiresAt > now) {
                    this.cookies.add(cookie)
                } else {
                    messagesCookieIdentities.remove(identity)
                }
            }
            before != sessionCookieState()
        }

        // Do not call persistence while holding the jar monitor. A callback may
        // take a defensive snapshot and must not block other OkHttp cookie work.
        if (sessionCookiesChanged) sessionCookieChangeListener?.invoke()
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (!isTrustedLibrusUrl(url)) return emptyList()

        val now = System.currentTimeMillis()
        cookies.removeAll { it.expiresAt <= now }
        return cookies.filter { it.matches(url) }
    }

    @Synchronized
    fun hasRequiredSessionCookies(url: HttpUrl): Boolean {
        val names = loadForRequest(url).mapTo(mutableSetOf()) { it.name }
        return REQUIRED_SESSION_COOKIES.all { it in names }
    }

    /** Checks whether at least one valid cookie will be sent to the supplied trusted URL. */
    @Synchronized
    fun hasAnyCookie(url: HttpUrl): Boolean = loadForRequest(url).isNotEmpty()

    /** Returns cookie names only; values and attributes are deliberately excluded from diagnostics. */
    @Synchronized
    fun cookieNamesForRequest(url: HttpUrl): Set<String> =
        loadForRequest(url).mapTo(sortedSetOf()) { it.name }

    /** Returns every unexpired cookie scoped to a trusted host, regardless of its path. */
    @Synchronized
    fun cookieNamesForHost(url: HttpUrl): Set<String> {
        if (!isTrustedLibrusUrl(url)) return emptySet()
        return snapshotCookies()
            .filter { cookieMatchesResponseHost(it, url) }
            .mapTo(sortedSetOf()) { it.name }
    }



    /** Copies every unexpired cookie matching the source host, following WolnaSzkola CookieJar.copyHost semantics. */
    fun copyHost(fromHost: String, toHost: String): Set<String> {
        require(isTrustedHost(fromHost) && isTrustedHost(toHost)) { "Untrusted Librus cookie host" }
        val copied = synchronized(this) {
            val now = System.currentTimeMillis()
            cookies.removeAll { it.expiresAt <= now }
            val source = cookies.filter { cookie ->
                if (cookie.hostOnly) cookie.domain == fromHost
                else fromHost == cookie.domain || fromHost.endsWith(".${cookie.domain}")
            }
            source.map { cookie ->
                val builder = Cookie.Builder().name(cookie.name).value(cookie.value)
                    .hostOnlyDomain(toHost).path("/")
                if (cookie.secure) builder.secure()
                if (cookie.httpOnly) builder.httpOnly()
                if (cookie.persistent) builder.expiresAt(cookie.expiresAt)
                builder.build()
            }.also { clones ->
                clones.forEach { clone ->
                    cookies.removeAll { it.name == clone.name && it.domain == clone.domain && it.path == clone.path }
                    cookies.add(clone)
                    messagesCookieIdentities.add(CookieIdentity(clone.name, clone.domain, clone.path))
                }
            }.mapTo(sortedSetOf()) { it.name }
        }
        explicitCookies = true
        if (copied.isNotEmpty()) sessionCookieChangeListener?.invoke()
        return copied
    }

    /**
     * Copies only explicitly allowlisted session cookies between two trusted Librus hosts.
     * The destination cookies are host-only. Messages-host copies use `/` so they reach all messages API paths; other destinations retain source paths.
     */
    fun copyCookiesToHost(fromUrl: HttpUrl, toUrl: HttpUrl, allowedNames: Set<String>): Set<String> {
        if (!isTrustedLibrusUrl(fromUrl) || !isTrustedLibrusUrl(toUrl)) return emptySet()
        val copied = synchronized(this) {
            val source = snapshotCookies().filter { it.name in allowedNames && cookieMatchesResponseHost(it, fromUrl) }
            val clones = source.map { cookie ->
                val builder = Cookie.Builder()
                    .name(cookie.name)
                    .value(cookie.value)
                    .hostOnlyDomain(toUrl.host)
                    .path(if (toUrl.host == MESSAGES_HOST) "/" else cookie.path)
                if (cookie.secure) builder.secure()
                if (cookie.httpOnly) builder.httpOnly()
                if (cookie.persistent) builder.expiresAt(cookie.expiresAt)
                builder.build()
            }
            clones.forEach { cookie ->
                val identity = CookieIdentity(cookie.name, cookie.domain, cookie.path)
                cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
                cookies.add(cookie)
                messagesCookieIdentities.add(identity)
            }
            clones.mapTo(sortedSetOf()) { it.name }
        }
        if (copied.isNotEmpty()) sessionCookieChangeListener?.invoke()
        return copied
    }

    /** Checks whether a named cookie is currently valid for the supplied trusted URL. */
    @Synchronized
    fun hasCookie(url: HttpUrl, name: String): Boolean =
        loadForRequest(url).any { it.name == name }

    /** Returns a defensive copy for encrypted session snapshot creation. */
    @Synchronized
    fun snapshotCookies(): List<Cookie> {
        cookies.removeAll { it.expiresAt <= System.currentTimeMillis() }
        return cookies.toList()
    }

    /**
     * Replaces the in-memory jar atomically. No cookie is installed unless the
     * complete candidate set is valid for the Librus trust boundary.
     */
    @Synchronized
    fun restoreCookies(restoredCookies: List<Cookie>, nowMillis: Long = System.currentTimeMillis()) {
        require(restoredCookies.size <= MAX_RESTORED_COOKIES) { "Too many session cookies" }
        require(restoredCookies.all { cookie ->
            isTrustedCookieDomain(cookie.domain) &&
                cookie.path.startsWith("/") &&
                cookie.expiresAt > nowMillis
        }) { "Session snapshot contains an untrusted or expired cookie" }

        val unique = linkedMapOf<CookieIdentity, Cookie>()
        restoredCookies.forEach { cookie ->
            unique[CookieIdentity(cookie.name, cookie.domain, cookie.path)] = cookie
        }
        cookies.clear()
        cookies.addAll(unique.values)
        messagesCookieIdentities.clear()
        cookies.filter { it.domain == MESSAGES_HOST || it.domain.endsWith(".$MESSAGES_HOST") }
            .forEach { messagesCookieIdentities.add(CookieIdentity(it.name, it.domain, it.path)) }
    }

    @Synchronized
    fun clear() {
        cookies.clear()
        messagesCookieIdentities.clear()
        explicitCookies = false
    }

    @Synchronized
    fun storedCookieCount(): Int {
        cookies.removeAll { it.expiresAt <= System.currentTimeMillis() }
        return cookies.size
    }

    private fun sessionCookieState(): Map<CookieIdentity, SessionCookieState> =
        cookies.asSequence()
            .filter { it.name in PERSISTED_SESSION_COOKIES || CookieIdentity(it.name, it.domain, it.path) in messagesCookieIdentities }
            .associate {
                CookieIdentity(it.name, it.domain, it.path) to
                    SessionCookieState(it.value, it.hostOnly, it.expiresAt, it.secure, it.httpOnly)
            }

    private fun cookieMatchesResponseHost(cookie: Cookie, url: HttpUrl): Boolean =
        if (cookie.hostOnly) {
            cookie.domain == url.host
        } else {
            url.host == cookie.domain || url.host.endsWith(".${cookie.domain}")
        }

    private fun isTrustedLibrusUrl(url: HttpUrl): Boolean =
        url.scheme == "https" &&
            url.port == 443 &&
            isTrustedHost(url.host) &&
            url.username.isEmpty() &&
            url.password.isEmpty() &&
            url.fragment == null

    private fun isTrustedCookieDomain(domain: String): Boolean {
        val normalized = domain.lowercase()
        return normalized == "librus.pl" || normalized.endsWith(".librus.pl")
    }

    private fun isTrustedHost(host: String): Boolean {
        val normalized = host.lowercase()
        return normalized == "librus.pl" || normalized.endsWith(".librus.pl")
    }

    private data class CookieIdentity(val name: String, val domain: String, val path: String)

    private data class SessionCookieState(
        val value: String,
        val hostOnly: Boolean,
        val expiresAt: Long,
        val secure: Boolean,
        val httpOnly: Boolean
    )

    companion object {
        val REQUIRED_SESSION_COOKIES = setOf("DZIENNIKSID", "SDZIENNIKSID")
        private val PERSISTED_SESSION_COOKIES = REQUIRED_SESSION_COOKIES + setOf("oauth_token", "DeviceCookie")
        private const val MAX_RESTORED_COOKIES = 100
        private const val MESSAGES_HOST = "wiadomosci.librus.pl"
    }
}
