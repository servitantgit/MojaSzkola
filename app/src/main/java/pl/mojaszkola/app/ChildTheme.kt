package pl.mojaszkola.app

import androidx.compose.ui.graphics.Color

internal data class ChildThemeColor(
    val id: String,
    val labelRes: Int,
    val lightAccent: Color,
    val darkAccent: Color
)

internal object ChildThemePalette {
    const val DEFAULT_ID = "blue"

    val options = listOf(
        ChildThemeColor("blue", R.string.theme_color_blue, Color(0xFF386FC2), Color(0xFF9ABEFF)),
        ChildThemeColor("turquoise", R.string.theme_color_turquoise, Color(0xFF217C78), Color(0xFF83D8D0)),
        ChildThemeColor("green", R.string.theme_color_green, Color(0xFF347B4A), Color(0xFF91D6A0)),
        ChildThemeColor("amber", R.string.theme_color_amber, Color(0xFF86610F), Color(0xFFFFD477)),
        ChildThemeColor("orange", R.string.theme_color_orange, Color(0xFFA85320), Color(0xFFFFB27F)),
        ChildThemeColor("coral", R.string.theme_color_coral, Color(0xFFB64D4D), Color(0xFFFFA09A)),
        ChildThemeColor("pink", R.string.theme_color_pink, Color(0xFFA83D6D), Color(0xFFF3A1C2)),
        ChildThemeColor("purple", R.string.theme_color_purple, Color(0xFF6846A4), Color(0xFFC5A8FF)),
        ChildThemeColor("indigo", R.string.theme_color_indigo, Color(0xFF4753A5), Color(0xFFAEB7FF)),
        ChildThemeColor("slate", R.string.theme_color_slate, Color(0xFF4E6275), Color(0xFFB1C6D9))
    )

    fun resolve(id: String?): ChildThemeColor =
        options.firstOrNull { it.id == id } ?: options.first()
}
