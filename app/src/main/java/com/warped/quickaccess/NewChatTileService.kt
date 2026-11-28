package com.warped.quickaccess

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.warped.R
import com.warped.util.QuickAccessAction
import com.warped.util.QuickAccessIntents

/**
 * Quick Settings tile "Warped": one tap opens a new chat with the keyboard
 * up. Stateless action tile (always STATE_INACTIVE, no on/off meaning).
 */
class NewChatTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        tile.state = Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = getString(R.string.tile_new_chat_subtitle)
        }
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { openNewChat() } else openNewChat()
    }

    private fun openNewChat() {
        val intent = QuickAccessIntents.intent(this, QuickAccessAction.NEW_CHAT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        } else {
            startActivityAndCollapseLegacy(intent)
        }
    }

    // API 28-33 only: the PendingIntent overload does not exist before
    // API 34, so the Intent overload is the sole option there.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun startActivityAndCollapseLegacy(intent: Intent) {
        startActivityAndCollapse(intent)
    }
}
