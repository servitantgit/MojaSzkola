package pl.mojaszkola.app.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import pl.mojaszkola.app.ChildThemePalette

/**
 * Application-level design tokens. Keep these values centralized so screen migrations
 * can adopt a consistent spacing and shape scale without changing data behavior.
 */
internal object MojaSzkolaSpacing {
    val xxs = 4.dp
    val xs = 8.dp
    val sm = 12.dp
    val md = 16.dp
    val lg = 20.dp
    val xl = 24.dp
    val xxl = 32.dp
}

internal object MojaSzkolaTypographyTokens {
    // Material 3 defaults are made explicit so future typography changes have one owner.
    val material = Typography()
}

internal object MojaSzkolaElevationTokens {
    val card = 1.dp
    val raised = 3.dp
    val overlay = 6.dp
}

/** Standard sizes for vector icons when emoji/text glyphs are replaced during screen migration. */
internal object MojaSzkolaIconTokens {
    val small = 16.dp
    val medium = 20.dp
    val large = 24.dp
    val extraLarge = 32.dp
}

internal object MojaSzkolaShapeTokens {
    val small = RoundedCornerShape(12.dp)
    val medium = RoundedCornerShape(19.dp)
    val large = RoundedCornerShape(26.dp)

    val material = Shapes(small = small, medium = medium, large = large)
}

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF586AF5), onPrimary = Color.White,
    primaryContainer = Color(0xFFE8EBFF), onPrimaryContainer = Color(0xFF26347F),
    secondary = Color(0xFF3FAF91), onSecondary = Color.White,
    tertiary = Color(0xFFE99455),
    background = Color(0xFFF4F6FC), onBackground = Color(0xFF1D2943),
    surface = Color.White, onSurface = Color(0xFF1D2943),
    surfaceVariant = Color(0xFFEDF0F7), onSurfaceVariant = Color(0xFF78839B),
    outline = Color(0xFFDCE2EF), error = Color(0xFFD95F66)
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFADB7FF), onPrimary = Color(0xFF17245F),
    primaryContainer = Color(0xFF35447F), onPrimaryContainer = Color(0xFFE2E6FF),
    secondary = Color(0xFF80D8BC), onSecondary = Color(0xFF063B2D),
    secondaryContainer = Color(0xFF205846), onSecondaryContainer = Color(0xFFB8F2DC),
    tertiary = Color(0xFFFFB978), onTertiary = Color(0xFF492400),
    tertiaryContainer = Color(0xFF70451F), onTertiaryContainer = Color(0xFFFFDCC0),
    background = Color(0xFF111522), onBackground = Color(0xFFE8ECF7),
    surface = Color(0xFF191F2E), onSurface = Color(0xFFE8ECF7),
    surfaceVariant = Color(0xFF252D40), onSurfaceVariant = Color(0xFFB0BAD0),
    outline = Color(0xFF414B62), error = Color(0xFFFFB4AB)
)

private fun blendThemeColor(base: Color, tint: Color, amount: Float): Color = Color(
    red = base.red + (tint.red - base.red) * amount,
    green = base.green + (tint.green - base.green) * amount,
    blue = base.blue + (tint.blue - base.blue) * amount,
    alpha = base.alpha + (tint.alpha - base.alpha) * amount
)

private fun childColorScheme(base: ColorScheme, accent: Color, darkTheme: Boolean): ColorScheme {
    val onAccent = if (darkTheme) Color(0xFF17202B) else Color.White
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = blendThemeColor(base.primaryContainer, accent, if (darkTheme) 0.34f else 0.22f),
        onPrimaryContainer = base.onSurface,
        secondary = accent,
        onSecondary = onAccent,
        secondaryContainer = blendThemeColor(base.surfaceVariant, accent, 0.22f),
        onSecondaryContainer = base.onSurface,
        background = blendThemeColor(base.background, accent, if (darkTheme) 0.075f else 0.055f),
        surface = blendThemeColor(base.surface, accent, if (darkTheme) 0.055f else 0.035f),
        surfaceVariant = blendThemeColor(base.surfaceVariant, accent, if (darkTheme) 0.16f else 0.11f),
        outline = blendThemeColor(base.outline, accent, 0.2f),
        surfaceTint = accent
    )
}

/**
 * Shared Material theme. Existing palettes and child-specific tinting are intentionally
 * preserved byte-for-byte in behavior; this extraction only changes ownership/location.
 */
@Composable
internal fun MojaSzkolaTheme(
    darkTheme: Boolean,
    childThemeColorId: String,
    content: @Composable () -> Unit
) {
    val base = if (darkTheme) DarkColorScheme else LightColorScheme
    val accent = ChildThemePalette.resolve(childThemeColorId).let {
        if (darkTheme) it.darkAccent else it.lightAccent
    }
    MaterialTheme(
        colorScheme = childColorScheme(base, accent, darkTheme),
        shapes = MojaSzkolaShapeTokens.material,
        typography = MojaSzkolaTypographyTokens.material,
        content = content
    )
}
