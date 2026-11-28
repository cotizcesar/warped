package com.warped.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val Sans = FontFamily.SansSerif

private fun style(weight: FontWeight, size: Int, line: Int, tracking: Float = 0f) = TextStyle(
    fontFamily = Sans,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp,
)

/**
 * Full Material 3 type scale (all 15 roles). Previously only 9 roles were
 * set, so displayX / headlineSmall / titleSmall / labelSmall fell back to the
 * baseline Roboto metrics and looked inconsistent next to the custom ones.
 * System sans-serif keeps APK size and memory at zero cost (no bundled font).
 */
val WarpedTypography = Typography(
    displayLarge = style(FontWeight.Normal, 57, 64, -0.25f),
    displayMedium = style(FontWeight.Normal, 45, 52),
    displaySmall = style(FontWeight.Normal, 36, 44),
    headlineLarge = style(FontWeight.Bold, 28, 36),
    headlineMedium = style(FontWeight.SemiBold, 24, 32),
    headlineSmall = style(FontWeight.SemiBold, 22, 28),
    titleLarge = style(FontWeight.SemiBold, 20, 28),
    titleMedium = style(FontWeight.Medium, 16, 24, 0.15f),
    titleSmall = style(FontWeight.Medium, 14, 20, 0.1f),
    bodyLarge = style(FontWeight.Normal, 16, 24, 0.15f),
    bodyMedium = style(FontWeight.Normal, 14, 20, 0.25f),
    bodySmall = style(FontWeight.Normal, 12, 16, 0.4f),
    labelLarge = style(FontWeight.Medium, 14, 20, 0.1f),
    labelMedium = style(FontWeight.Medium, 12, 16, 0.5f),
    labelSmall = style(FontWeight.Medium, 11, 16, 0.5f),
)
