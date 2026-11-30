package com.warped

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.warped.data.local.preferences.AdvancedPreferences
import com.warped.domain.model.ThemeMode
import com.warped.ui.theme.isDark
import com.warped.ui.navigation.WarpedNavGraph
import com.warped.ui.theme.WarpedTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var advancedPreferences: AdvancedPreferences
    @Inject lateinit var sharedTextInbox: com.warped.util.SharedTextInbox
    @Inject lateinit var quickAccessInbox: com.warped.util.QuickAccessInbox

    override fun onCreate(savedInstanceState: Bundle?) {
        // No splashscreen-compat (removed 3.1.1): core-splashscreen calls
        // the API-35-deprecated Window.setStatusBarColor /
        // setNavigationBarColor internally (Play flags it) with no upgrade
        // path (1.2.0 is latest). API 31+ still shows the platform splash
        // from windowSplashScreenBackground in themes.xml; older devices
        // launch straight into content over windowBackground.
        super.onCreate(savedInstanceState)
        requestNotificationPermissionIfNeeded()
        handleSharedText(intent, restored = savedInstanceState != null)
        handleQuickAccess(intent, restored = savedInstanceState != null)
        enableEdgeToEdge()
        setContent {
            // Initial values match the historical default (dark, brand palette)
            // so the first frame never flashes a different theme.
            val themeMode by advancedPreferences.themeMode
                .collectAsStateWithLifecycle(initialValue = ThemeMode.DARK)
            val dynamicColor by advancedPreferences.dynamicColorEnabled
                .collectAsStateWithLifecycle(initialValue = false)
            WarpedTheme(darkTheme = themeMode.isDark(), dynamicColor = dynamicColor) {
                WarpedNavGraph()
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSharedText(intent, restored = false)
        handleQuickAccess(intent, restored = false)
    }

    /** Widget / Quick Settings tile / app shortcut → new chat or last chat. */
    private fun handleQuickAccess(intent: android.content.Intent?, restored: Boolean) {
        quickAccessInbox.offer(com.warped.util.QuickAccessIntents.parse(intent, restored))
    }

    /** Text shared from another app (share sheet or text-selection menu) → chat draft. */
    private fun handleSharedText(intent: android.content.Intent?, restored: Boolean) {
        if (restored || intent == null) return
        if ((intent.flags and android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        val text = when (intent.action) {
            android.content.Intent.ACTION_SEND ->
                if (intent.type?.startsWith("text/") == true) {
                    intent.getStringExtra(android.content.Intent.EXTRA_TEXT)
                } else null
            android.content.Intent.ACTION_PROCESS_TEXT ->
                intent.getCharSequenceExtra(android.content.Intent.EXTRA_PROCESS_TEXT)?.toString()
            else -> null
        }
        sharedTextInbox.offer(text)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return

        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_PERMISSION_REQUEST_CODE)
    }

    private companion object {
        const val NOTIFICATION_PERMISSION_REQUEST_CODE = 1001
    }
}
