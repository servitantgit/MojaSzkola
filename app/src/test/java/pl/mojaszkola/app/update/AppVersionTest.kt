package pl.mojaszkola.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppVersionTest {
    @Test
    fun checksUpdatesFromThePublicReleaseRepository() {
        assertEquals(
            "https://api.github.com/repos/servitantgit/MojaSkola-releases/releases/latest",
            APP_RELEASES_API
        )
    }

    @Test
    fun comparesNumericPartsNumerically() {
        assertEquals(1, compareAppVersions("0.1.10", "0.1.9"))
        assertEquals(-1, compareAppVersions("1.2.0", "1.10.0"))
    }

    @Test
    fun stableReleaseIsNewerThanPrerelease() {
        assertEquals(1, compareAppVersions("0.1.8", "0.1.8-rc.1"))
        assertEquals(-1, compareAppVersions("0.1.8-rc.2", "0.1.8"))
    }

    @Test
    fun comparesPrereleaseIdentifiersAccordingToSemver() {
        assertEquals(-1, compareAppVersions("1.0.0-alpha", "1.0.0-beta"))
        assertEquals(-1, compareAppVersions("1.0.0-rc.2", "1.0.0-rc.10"))
        assertEquals(-1, compareAppVersions("1.0.0-1", "1.0.0-alpha"))
        assertEquals(0, compareAppVersions("v1.0.0+build.5", "1.0.0+build.8"))
    }

    @Test
    fun rejectsMalformedVersions() {
        assertNull(compareAppVersions("latest", "1.0.0"))
        assertNull(compareAppVersions("1.0", "1.0.0"))
        assertNull(compareAppVersions("01.0.0", "1.0.0"))
    }
}
