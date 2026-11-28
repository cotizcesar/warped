package com.warped.ui.theme

import android.app.Activity
import android.os.Build
import android.view.View
import android.view.WindowInsetsController
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import com.warped.domain.model.ThemeMode

private val LocalWarpedExtendedColors = staticCompositionLocalOf { DarkExtendedColors }

/** Theme accessors for Warped tokens that Material 3 has no role for. */
object WarpedTheme {
    val extendedColors: WarpedExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalWarpedExtendedColors.current
}

/** Resolves a [ThemeMode] preference to a concrete dark/light decision. */
@Composable
fun ThemeMode.isDark(): Boolean = when (this) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun WarpedTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val useDynamic = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    // remember: dynamic schemes read system resources; avoid rebuilding
    // the 36-role scheme on every recomposition of the root.
    val colorScheme: ColorScheme = remember(darkTheme, useDynamic, context) {
        when {
            useDynamic && darkTheme -> dynamicDarkColorScheme(context)
            useDynamic -> dynamicLightColorScheme(context)
            darkTheme -> WarpedDarkColorScheme
            else -> WarpedLightColorScheme
        }
    }
    val extended = if (darkTheme) DarkExtendedColors else LightExtendedColors

    // API-02 (T-60-02): system-bar icon contrast follows the APP theme, not
    // the system night mode. enableEdgeToEdge() auto-detects from system
    // configuration, which mismatches when the app theme differs — derive
    // from darkTheme instead (dark bars get light icons and vice versa, never
    // forced). Platform APIs only: no extra dependency for a two-flag call.
    val view = LocalView.current
    SideEffect {
        if (!view.isInEditMode) {
            (view.context as? Activity)?.window?.let { window ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                    window.insetsController?.setSystemBarsAppearance(
                        if (darkTheme) 0 else mask,
                        mask
                    )
                } else {
                    @Suppress("DEPRECATION")
                    window.decorView.systemUiVisibility = if (darkTheme) {
                        window.decorView.systemUiVisibility and
                            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() and
                            View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
                    } else {
                        window.decorView.systemUiVisibility or
                            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                            View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                    }
                }
            }
        }
    }
    CompositionLocalProvider(LocalWarpedExtendedColors provides extended) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = WarpedTypography,
            shapes = WarpedShapes,
            content = content
        )
    }
}
