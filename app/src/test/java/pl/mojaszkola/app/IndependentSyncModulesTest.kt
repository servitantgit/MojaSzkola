package pl.mojaszkola.app

import org.junit.Assert.assertEquals
import org.junit.Test

class IndependentSyncModulesTest {
    @Test
    fun independentRefreshExposesExactlyTheFiveSettingsModules() {
        assertEquals(
            listOf("profile", "class", "timetable", "grades", "homework"),
            IndependentSyncModules.keys
        )
    }
}
