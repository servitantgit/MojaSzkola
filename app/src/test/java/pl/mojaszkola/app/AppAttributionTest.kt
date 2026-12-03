package pl.mojaszkola.app

import org.junit.Assert.assertEquals
import org.junit.Test

class AppAttributionTest {
    @Test
    fun exposesAuthorAndPublicProjectPage() {
        assertEquals("Servitant", APP_AUTHOR)
        assertEquals("https://github.com/servitantgit/MojaSkola-releases", APP_PROJECT_URL)
    }
}
