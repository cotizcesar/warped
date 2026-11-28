package com.warped.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Material 3 color system for Warped.
 *
 * Every role of the M3 [ColorScheme] is defined explicitly (primary /
 * secondary / tertiary / error families, the full surface-container
 * ladder, outlines, inverse roles). Before this, only a handful of roles
 * were set and the rest silently fell back to the M3 baseline purple —
 * which leaked into chips, switches, containers and tonal buttons.
 *
 * Seed: the Warped terracotta `#D97757`, warm-neutral surfaces.
 * Light primary uses a darker tone of the seed so `onPrimary` text meets
 * WCAG AA (white on #D97757 is only 3.1:1; on #A64B2D it is 5.7:1).
 */

/** Brand seed. Use `MaterialTheme.colorScheme.primary` in UI code instead. */
val WarpedSeed = Color(0xFFD97757)

val WarpedLightColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFFA64B2D),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDBCF),
    onPrimaryContainer = Color(0xFF3A0B00),
    inversePrimary = Color(0xFFFFB59D),
    secondary = Color(0xFF77574C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFDBCF),
    onSecondaryContainer = Color(0xFF2C160D),
    tertiary = Color(0xFF6A5E2F),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF3E2A7),
    onTertiaryContainer = Color(0xFF221B00),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFFCFAF8),
    onBackground = Color(0xFF1C1B1A),
    surface = Color(0xFFFCFAF8),
    onSurface = Color(0xFF1C1B1A),
    surfaceVariant = Color(0xFFF2E6E1),
    onSurfaceVariant = Color(0xFF52443F),
    surfaceTint = Color(0xFFA64B2D),
    inverseSurface = Color(0xFF31302E),
    inverseOnSurface = Color(0xFFF4F0ED),
    outline = Color(0xFF85736D),
    outlineVariant = Color(0xFFD8C2BB),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFCFAF8),
    surfaceDim = Color(0xFFDDD9D6),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F4F2),
    surfaceContainer = Color(0xFFF2EFEC),
    surfaceContainerHigh = Color(0xFFECE9E6),
    surfaceContainerHighest = Color(0xFFE6E3E0),
)

val WarpedDarkColorScheme: ColorScheme = darkColorScheme(
    primary = WarpedSeed,
    onPrimary = Color(0xFF1C1C1C),
    primaryContainer = Color(0xFF7B2E15),
    onPrimaryContainer = Color(0xFFFFDBCF),
    inversePrimary = Color(0xFFA64B2D),
    secondary = Color(0xFFE7BDB0),
    onSecondary = Color(0xFF442A20),
    secondaryContainer = Color(0xFF5D4035),
    onSecondaryContainer = Color(0xFFFFDBCF),
    tertiary = Color(0xFFD6C68D),
    onTertiary = Color(0xFF3A3005),
    tertiaryContainer = Color(0xFF524619),
    onTertiaryContainer = Color(0xFFF3E2A7),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF1F1F1E),
    onBackground = Color(0xFFE8E6E3),
    surface = Color(0xFF1F1F1E),
    onSurface = Color(0xFFE8E6E3),
    surfaceVariant = Color(0xFF3A3734),
    onSurfaceVariant = Color(0xFFCFC6C1),
    surfaceTint = WarpedSeed,
    inverseSurface = Color(0xFFE8E6E3),
    inverseOnSurface = Color(0xFF31302E),
    outline = Color(0xFF948C87),
    outlineVariant = Color(0xFF4A4542),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF3B3B39),
    surfaceDim = Color(0xFF141413),
    surfaceContainerLowest = Color(0xFF141413),
    surfaceContainerLow = Color(0xFF1B1B1A),
    surfaceContainer = Color(0xFF232322),
    surfaceContainerHigh = Color(0xFF2B2B29),
    surfaceContainerHighest = Color(0xFF353534),
)

/**
 * Semantic status colors that M3 has no role for (success / warning /
 * "connected" traffic light). Resolved per theme through [WarpedExtendedColors].
 */
data class WarpedExtendedColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
)

val LightExtendedColors = WarpedExtendedColors(
    success = Color(0xFF2E6B30),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFB1F1AA),
    onSuccessContainer = Color(0xFF002204),
    warning = Color(0xFF7A5900),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFFDEA6),
    onWarningContainer = Color(0xFF261900),
)

val DarkExtendedColors = WarpedExtendedColors(
    success = Color(0xFF96D58F),
    onSuccess = Color(0xFF00390A),
    successContainer = Color(0xFF14521A),
    onSuccessContainer = Color(0xFFB1F1AA),
    warning = Color(0xFFF5BD48),
    onWarning = Color(0xFF402D00),
    warningContainer = Color(0xFF5C4200),
    onWarningContainer = Color(0xFFFFDEA6),
)
