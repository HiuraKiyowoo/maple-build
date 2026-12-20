package com.maple.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.maple.app.R
import com.maple.app.data.local.AppSettings
import com.maple.app.data.local.ThemeMode
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme

/** Seed for the app's default Material 3 palette: a golden amber. */
internal val AmberSeed = Color(0xFFFFB300)

/** Tertiary seed kept in the same warm family (orange) instead of Material's default green rotation. */
private val AmberOrangeSeed = Color(0xFFE07A1F)

/**
 * Generated Material 3 amber schemes (TonalSpot). Static so the Glance widgets can reuse them through
 * [androidx.glance.material3.ColorProviders]. The dark scheme gets deep warm espresso tonal surfaces
 * for the expressive look; the light scheme stays a clean warm paper.
 */
internal val DarkScheme = dynamicColorScheme(seedColor = AmberSeed, isDark = true, tertiary = AmberOrangeSeed, style = PaletteStyle.TonalSpot).toWarm()
internal val LightScheme = dynamicColorScheme(seedColor = AmberSeed, isDark = false, tertiary = AmberOrangeSeed, style = PaletteStyle.TonalSpot)

/** Deep warm espresso tonal surfaces (Material 3 Expressive depth cue) layered under the generated amber roles. */
private fun ColorScheme.toWarm() = copy(
    background = Color(0xFF0F0B06),
    surface = Color(0xFF0F0B06),
    surfaceDim = Color(0xFF0A0704),
    surfaceBright = Color(0xFF3A3025),
    surfaceContainerLowest = Color(0xFF090603),
    surfaceContainerLow = Color(0xFF17110A),
    surfaceContainer = Color(0xFF1B150D),
    surfaceContainerHigh = Color(0xFF241D14),
    surfaceContainerHighest = Color(0xFF2E261B),
    surfaceVariant = Color(0xFF2C2419),
    onSurfaceVariant = Color(0xFFD8C7B2),
    outlineVariant = Color(0xFF4A3E2E),
)

private fun ColorScheme.toAmoled() = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0A0704),
    surfaceContainer = Color(0xFF120D07),
    surfaceContainerHigh = Color(0xFF1A140C),
    surfaceContainerHighest = Color(0xFF231B11),
)

val PlusJakarta = FontFamily(
    Font(R.font.plus_jakarta_sans_regular, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans_semibold, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans_bold, FontWeight.Bold),
    Font(R.font.plus_jakarta_sans_extrabold, FontWeight.ExtraBold),
)

private val AppTypography = Typography().run {
    copy(
        displayLarge = displayLarge.copy(fontFamily = PlusJakarta),
        displayMedium = displayMedium.copy(fontFamily = PlusJakarta),
        displaySmall = displaySmall.copy(fontFamily = PlusJakarta, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.03).em),
        headlineLarge = headlineLarge.copy(fontFamily = PlusJakarta, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em),
        headlineMedium = headlineMedium.copy(fontFamily = PlusJakarta, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em),
        headlineSmall = headlineSmall.copy(fontFamily = PlusJakarta, fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em),
        titleLarge = titleLarge.copy(fontFamily = PlusJakarta, fontWeight = FontWeight.Bold),
        titleMedium = titleMedium.copy(fontFamily = PlusJakarta, fontWeight = FontWeight.SemiBold),
        titleSmall = titleSmall.copy(fontFamily = PlusJakarta, fontWeight = FontWeight.SemiBold),
        bodyLarge = bodyLarge.copy(fontFamily = PlusJakarta),
        bodyMedium = bodyMedium.copy(fontFamily = PlusJakarta),
        bodySmall = bodySmall.copy(fontFamily = PlusJakarta),
        labelLarge = labelLarge.copy(fontFamily = PlusJakarta, fontWeight = FontWeight.SemiBold),
        labelMedium = labelMedium.copy(fontFamily = PlusJakarta),
        labelSmall = TextStyle(fontFamily = PlusJakarta, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.4.sp),
    )
}

/** Expressive shape scale: fully rounded buttons/chips come from component defaults; cards are generous. */
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/** Whether the app is currently in dark mode, so content-seeded subtrees (anime color) can match. */
val LocalMapleDark = compositionLocalOf { true }

@Composable
fun MapleTheme(settings: AppSettings = AppSettings(), content: @Composable () -> Unit) {
    val dark = when (settings.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val context = LocalContext.current
    val base = when {
        settings.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> DarkScheme
        else -> LightScheme
    }
    val scheme = if (dark && settings.amoledBlack) base.toAmoled() else base

    CompositionLocalProvider(LocalMapleDark provides dark) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography, shapes = AppShapes, content = content)
    }
}
