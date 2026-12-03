package pl.mojaszkola.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChildThemePaletteTest {
    @Test
    fun paletteContainsTenUniqueStableOptions() {
        assertEquals(10, ChildThemePalette.options.size)
        assertEquals(10, ChildThemePalette.options.map { it.id }.distinct().size)
    }

    @Test
    fun defaultAndUnknownSelectionsResolveToBlue() {
        assertEquals("blue", ChildThemePalette.resolve(null).id)
        assertEquals("blue", ChildThemePalette.resolve("unknown").id)
        assertEquals("blue", ChildThemePalette.resolve(ChildThemePalette.DEFAULT_ID).id)
    }

    @Test
    fun everyPaletteOptionHasDistinctLightAndDarkAccents() {
        ChildThemePalette.options.forEach { option ->
            assertNotEquals(option.lightAccent, option.darkAccent)
            assertTrue(option.labelRes != 0)
        }
    }
}
