package br.com.lembrahora.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import br.com.lembrahora.R
import br.com.lembrahora.util.ThemeDto

internal val accentColors = listOf(
    Color(0xFF2563EB), Color(0xFF006B5F), Color(0xFF514887), Color(0xFFAE175C), Color(0xFF875D00)
)
internal val accentNames = listOf(
    R.string.accent_default, R.string.accent_teal, R.string.accent_violet, R.string.accent_pink, R.string.accent_amber
)
internal const val CUSTOM_ACCENT = -1

internal fun ThemeDto.accentSeed(): Color =
    if (accent == CUSTOM_ACCENT && customColor != null) Color(customColor).copy(alpha = 1f)
    else accentColors.getOrElse(accent) { accentColors.first() }
private val darkBlue = Color(0xFF4285FF)
private val appShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp)
)
// Android's default sans-serif resolves to Roboto and follows the device's typography settings.
private val appTypography = Typography()

private val lightColors = lightColorScheme(
    surface = Color(0xFFF5F5F7),
    background = Color(0xFFF5F5F7),
    onSurface = Color(0xFF18181B),
    onBackground = Color(0xFF18181B),
    surfaceVariant = Color(0xFFEBEDF0),
    onSurfaceVariant = Color(0xFF62626B),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFEBEDF0),
    surfaceContainerHigh = Color(0xFFF9F9FB),
    surfaceContainerHighest = Color(0xFFE9EBEE),
    outline = Color(0xFF74747D),
    outlineVariant = Color(0xFFE0E2E6)
)

private val darkColors = darkColorScheme(
    surface = Color(0xFF121212),
    background = Color(0xFF121212),
    onSurface = Color(0xFFF5F5F7),
    onBackground = Color(0xFFF5F5F7),
    surfaceVariant = Color(0xFF252527),
    onSurfaceVariant = Color(0xFFA1A1AA),
    surfaceContainerLowest = Color(0xFF121212),
    surfaceContainerLow = Color(0xFF1C1C1E),
    surfaceContainer = Color(0xFF202022),
    surfaceContainerHigh = Color(0xFF252527),
    surfaceContainerHighest = Color(0xFF2B2B2F),
    outline = Color(0xFF83838D),
    outlineVariant = Color(0xFF303034)
)

private val amoledColors = darkColors.copy(
    surface = Color.Black,
    background = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF121212),
    surfaceContainer = Color(0xFF161616),
    surfaceContainerHigh = Color(0xFF1C1C1E),
    surfaceContainerHighest = Color(0xFF212123),
    surfaceVariant = Color(0xFF1C1C1E),
    outlineVariant = Color(0xFF262626)
)

internal val panelBorder: BorderStroke
    @Composable get() = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

@Composable
fun LembraHoraTheme(
    theme: ThemeDto,
    content: @Composable () -> Unit
) {
    val dark = when (theme.mode) {
        "LIGHT" -> false
        "DARK" -> true
        else -> isSystemInDarkTheme()
    }
    val context = LocalContext.current
    val view = LocalView.current
    val configuration = LocalConfiguration.current
    val scheme = remember(context, configuration, dark, theme) {
        val base = when {
            dark && theme.amoled -> amoledColors
            dark -> darkColors
            else -> lightColors
        }
        if (theme.dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val wallpaper = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            base.copy(
                primary = wallpaper.primary, onPrimary = wallpaper.onPrimary,
                primaryContainer = wallpaper.primaryContainer, onPrimaryContainer = wallpaper.onPrimaryContainer,
                inversePrimary = wallpaper.inversePrimary, surfaceTint = wallpaper.primary,
                secondary = wallpaper.secondary, onSecondary = wallpaper.onSecondary,
                secondaryContainer = wallpaper.secondaryContainer, onSecondaryContainer = wallpaper.onSecondaryContainer,
                tertiary = wallpaper.tertiary, onTertiary = wallpaper.onTertiary,
                tertiaryContainer = wallpaper.tertiaryContainer, onTertiaryContainer = wallpaper.onTertiaryContainer
            )
        } else {
            val accent = theme.accentSeed()
            val primary = (if (dark && theme.accent == 0) darkBlue else accent)
                .withAccentContrast(base.surfaceContainerHighest, dark)
            val container = lerp(base.surfaceContainerLow, accent, if (dark) 0.3f else 0.22f)
            val onPrimary = if (primary.luminance() >= 0.179f) Color.Black else Color.White
            val onContainer = base.onSurface.withAccentContrast(container, dark)
            base.copy(
                primary = primary,
                onPrimary = onPrimary,
                primaryContainer = container,
                onPrimaryContainer = onContainer,
                inversePrimary = if (dark) accent else lerp(accent, Color.White, 0.7f),
                surfaceTint = primary,
                secondaryContainer = base.surfaceContainerHighest,
                onSecondaryContainer = base.onSurface
            )
        }
    }
    if (!view.isInEditMode) SideEffect {
        (context as? Activity)?.window?.let { window ->
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }
    MaterialTheme(colorScheme = scheme, shapes = appShapes, typography = appTypography, content = content)
}

private fun Color.withAccentContrast(background: Color, dark: Boolean): Color {
    val baseLuminance = background.luminance()
    fun contrast(color: Color): Float {
        val foregroundLuminance = color.luminance()
        return (maxOf(foregroundLuminance, baseLuminance) + 0.05f) /
            (minOf(foregroundLuminance, baseLuminance) + 0.05f)
    }
    if (contrast(this) >= 4.5f) return this
    val endpoint = if (dark) Color.White else Color.Black
    var low = 0f
    var high = 1f
    repeat(8) {
        val fraction = (low + high) / 2
        if (contrast(lerp(this, endpoint, fraction)) >= 4.5f) high = fraction else low = fraction
    }
    return lerp(this, endpoint, high)
}
