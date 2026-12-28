package com.auralis.music.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import com.auralis.music.R
import com.auralis.music.data.model.ThemeMode

// Bundled Inter Font Family (SIL OFL) for flagship Figma-grade editorial typography
val AuralisInterFont = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
    Font(R.font.inter_extrabold, FontWeight.ExtraBold)
)

// Refined studio accents (tasteful, never loud cyberpunk neon)
val AuroraCyan = Color(0xFF67E8F9)
val AuroraCyanDark = Color(0xFF0E7490)
val AuroraViolet = Color(0xFFA78BFA)
val AuroraVioletDeep = Color(0xFF5B4BDB)
val AuroraRose = Color(0xFFFF4D79)

// True Emochy-grade Obsidian Dark & Porcelain Gallery Light neutral canvases
val ObsidianBg = Color(0xFF060608)
val ObsidianSurface = Color(0xFF121215)
val ObsidianSurfaceHigh = Color(0xFF1C1C21)

val PearlBg = Color(0xFFF6F6F9)
val PearlSurface = Color(0xFFFFFFFF)
val PearlSurfaceHigh = Color(0xFFECECF2)

@Immutable
data class AuralisExtendedColors(
    val isDark: Boolean,
    val glassFillStart: Color,
    val glassFillEnd: Color,
    val glassBorderTop: Color,
    val glassBorderBottom: Color,
    val chromeFill: Color,
    val chromeHairline: Color,
    val cardSurface: Color,
    val chipFill: Color,
    val chipSelectedBg: Color,
    val chipSelectedFg: Color,
    val subtleText: Color,
    val accentCyan: Color,
    val accentViolet: Color,
    val accentRose: Color,
    val playerScrimTop: Color,
    val playerScrimMid: Color,
    val playerScrimBottom: Color,
    val playerOnSurface: Color,
    val playerOnSurfaceSubtle: Color
)

val LocalAuralisColors = staticCompositionLocalOf {
    darkExtendedColors()
}

private fun darkExtendedColors() = AuralisExtendedColors(
    isDark = true,
    glassFillStart = Color(0x16FFFFFF),
    glassFillEnd = Color(0x08FFFFFF),
    glassBorderTop = Color(0x14FFFFFF),
    glassBorderBottom = Color(0x08FFFFFF),
    chromeFill = Color(0xC7131316),     // Mochy's signature #131316 @ 78%
    chromeHairline = Color(0x12FFFFFF), // Whisper-thin 2px hairline @ 7%
    cardSurface = Color(0xFF131317),
    chipFill = Color(0x16FFFFFF),
    chipSelectedBg = Color(0xFFF5F5F7),
    chipSelectedFg = Color(0xFF0A0A0C),
    subtleText = Color(0x99FFFFFF),     // Clean 60% white
    accentCyan = AuroraCyan,
    accentViolet = AuroraViolet,
    accentRose = AuroraRose,
    playerScrimTop = Color(0x88050508),
    playerScrimMid = Color(0x6606060A),
    playerScrimBottom = Color(0xE0050507),
    playerOnSurface = Color(0xFFFFFFFF),
    playerOnSurfaceSubtle = Color(0xB8FFFFFF)
)

private fun lightExtendedColors() = AuralisExtendedColors(
    isDark = false,
    glassFillStart = Color(0xEEFFFFFF),
    glassFillEnd = Color(0xD9FAFAFD),
    glassBorderTop = Color(0x22000000),
    glassBorderBottom = Color(0x14000000),
    chromeFill = Color(0xE8FFFFFF),     // Pure porcelain frosted glass @ 91%
    chromeHairline = Color(0x1F000000), // Crisp 12% hairline border on Porcelain Light
    cardSurface = Color(0xFFFFFFFF),
    chipFill = Color(0x12000000),
    chipSelectedBg = Color(0xFF111114),
    chipSelectedFg = Color(0xFFFFFFFF),
    subtleText = Color(0xFF525260),
    accentCyan = AuroraCyanDark,
    accentViolet = AuroraVioletDeep,
    accentRose = Color(0xFFE11D5A),
    playerScrimTop = Color(0xCCF7F7FA),
    playerScrimMid = Color(0xC7F5F5F9),
    playerScrimBottom = Color(0xF5F4F4F8),
    playerOnSurface = Color(0xFF0E0E12),
    playerOnSurfaceSubtle = Color(0xFF42424F)
)

val AuralisTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = AuralisInterFont,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.045).em
    ),
    headlineMedium = TextStyle(
        fontFamily = AuralisInterFont,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.04).em
    ),
    titleLarge = TextStyle(
        fontFamily = AuralisInterFont,
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.035).em
    ),
    titleMedium = TextStyle(
        fontFamily = AuralisInterFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = (-0.025).em
    ),
    bodyLarge = TextStyle(
        fontFamily = AuralisInterFont,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        letterSpacing = (-0.02).em
    ),
    bodyMedium = TextStyle(
        fontFamily = AuralisInterFont,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = (-0.015).em
    ),
    labelLarge = TextStyle(
        fontFamily = AuralisInterFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 17.sp,
        letterSpacing = (-0.02).em
    ),
    labelSmall = TextStyle(
        fontFamily = AuralisInterFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = (-0.01).em
    )
)

fun ensureLegibleAccent(color: Color, isDark: Boolean): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(color.toArgb(), hsl)
    hsl[1] = hsl[1].coerceIn(0.35f, 0.78f)
    hsl[2] = if (isDark) hsl[2].coerceIn(0.68f, 0.86f) else hsl[2].coerceIn(0.32f, 0.46f)
    return Color(ColorUtils.HSLToColor(hsl))
}

@Composable
fun AuralisTheme(
    themeMode: ThemeMode,
    dynamicPrimarySeed: Color? = null,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    // Monochrome luxury default ink; softly warms to legible album accent only when music is playing
    val rawPrimary = dynamicPrimarySeed?.let { ensureLegibleAccent(it, isDark) }
        ?: if (isDark) Color(0xFFF2F2F7) else Color(0xFF111114)
    val animatedPrimary by animateColorAsState(
        targetValue = rawPrimary,
        animationSpec = tween(600),
        label = "auralisPrimary"
    )

    val colorScheme = if (isDark) {
        darkColorScheme(
            primary = animatedPrimary,
            onPrimary = Color(0xFF0A0A0D),
            primaryContainer = Color(0xFF232329),
            onPrimaryContainer = Color(0xFFF5F5F7),
            secondary = Color(0xFFB5B5C0),
            onSecondary = Color(0xFF0A0A0D),
            secondaryContainer = Color(0xFF1D1D22),
            onSecondaryContainer = Color(0xFFE5E5EC),
            tertiary = AuroraRose,
            onTertiary = Color.White,
            background = ObsidianBg,
            onBackground = Color(0xFFF7F7FA),
            surface = ObsidianSurface,
            onSurface = Color(0xFFF7F7FA),
            surfaceVariant = ObsidianSurfaceHigh,
            onSurfaceVariant = Color(0xFFA0A0AE),
            outline = Color(0xFF2B2B33),
            outlineVariant = Color(0xFF1E1E24),
            error = Color(0xFFFF6B81),
            onError = Color(0xFF28060D)
        )
    } else {
        lightColorScheme(
            primary = animatedPrimary,
            onPrimary = Color.White,
            primaryContainer = Color(0xFFEAEAEE),
            onPrimaryContainer = Color(0xFF111114),
            secondary = Color(0xFF4C4C57),
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFEEEEF3),
            onSecondaryContainer = Color(0xFF15151A),
            tertiary = Color(0xFFE11D5A),
            onTertiary = Color.White,
            background = PearlBg,
            onBackground = Color(0xFF0E0E12),
            surface = PearlSurface,
            onSurface = Color(0xFF0E0E12),
            surfaceVariant = PearlSurfaceHigh,
            onSurfaceVariant = Color(0xFF666673),
            outline = Color(0xFFD5D5DF),
            outlineVariant = Color(0xFFE6E6EE),
            error = Color(0xFFCF2B4E),
            onError = Color.White
        )
    }

    val extended = if (isDark) darkExtendedColors() else lightExtendedColors()

    CompositionLocalProvider(LocalAuralisColors provides extended) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AuralisTypography,
            content = content
        )
    }
}
