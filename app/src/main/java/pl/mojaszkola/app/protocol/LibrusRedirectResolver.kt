package pl.mojaszkola.app.protocol

import okhttp3.HttpUrl

/**
 * Resolves a server-provided redirect target without performing network I/O.
 *
 * Redirect destinations are accepted only on trusted HTTPS Librus hosts. The
 * caller remains responsible for issuing the next request as GET and for
 * counting each followed redirect.
 */
class LibrusRedirectResolver {
    fun resolve(
        sourceUrl: HttpUrl,
        location: String?,
        followedRedirects: Int = 0,
        isRedirect: Boolean = false
    ): HttpUrl {
        if (followedRedirects !in 0 until MAX_REDIRECTS) {
            throw CatalogValidationException("Maximum redirect count exceeded")
        }
        validateTrustedUrl(sourceUrl)

        val targetLocation = location?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: throw CatalogValidationException("Redirect location is missing")
        // Fragment never participates in redirect resolution; drop it instead of rejecting.
        val locationWithoutFragment = targetLocation.substringBefore('#')
        val target = sourceUrl.resolve(locationWithoutFragment)
            ?: throw CatalogValidationException("Redirect location is invalid")

        // Initial (non-redirect) plaintext http:// requests are rejected outright.
        // http -> https upgrade is applied only to redirect Location targets.
        val upgraded = when {
            isRedirect && target.scheme == "http" && isTrustedHost(target.host) -> {
                target.newBuilder().scheme("https").port(443).fragment(null).build()
            }
            target.scheme == "http" -> {
                throw CatalogValidationException("Plaintext Librus requests are not allowed")
            }
            else -> {
                target.newBuilder().fragment(null).build()
            }
        }

        validateTrustedUrl(upgraded)
        return upgraded
    }

    private fun validateTrustedUrl(url: HttpUrl) {
        val host = url.host.lowercase()
        val trustedHost = host == "librus.pl" || host.endsWith(".librus.pl")
        val defaultPort = when (url.scheme) {
            "https" -> 443
            "http" -> 80
            else -> -1
        }
        if (!trustedHost ||
            url.encodedUsername.isNotEmpty() || url.encodedPassword.isNotEmpty() ||
            url.port != defaultPort
        ) {
            throw CatalogValidationException("Redirect URL is not trusted")
        }
    }

    private fun isTrustedHost(host: String): Boolean {
        val normalized = host.lowercase()
        return normalized == "librus.pl" || normalized.endsWith(".librus.pl")
    }

    companion object {
        const val MAX_REDIRECTS = 10
    }
}
