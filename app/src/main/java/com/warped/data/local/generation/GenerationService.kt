package com.warped.data.local.generation

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.warped.MainActivity
import com.warped.R
import timber.log.Timber

/**
 * Keeps the process alive while an answer is being generated, so switching
 * apps mid-reply no longer lets Android kill the generation (and lose the
 * unsaved answer) — common on 2 GB phones.
 *
 * `shortService` foreground type (API 34+): no extra permission or Play
 * declaration; the system allows ~3 minutes, after which [onTimeout] stops
 * the service (the generation itself keeps running best-effort). Below API
 * 34 it is a plain foreground service for the same duration.
 */
class GenerationService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android 12+ requires EVERY startForegroundService() call to be matched
        // by startForeground() inside the service, even when the turn ended
        // milliseconds later (e.g. fast low-RAM rejection). Always promote first,
        // then stop cleanly if no turn is active anymore.
        try {
            val notification = buildNotification(this)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            // e.g. ForegroundServiceStartNotAllowedException: never crash a turn.
            Timber.w(e, "GenerationService: could not enter foreground")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP || !GenerationKeepAlive.hasActiveTurns) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    // API 34 signature.
    @Deprecated("Superseded by onTimeout(Int, Int) on API 35")
    override fun onTimeout(startId: Int) {
        Timber.d("GenerationService: shortService timeout — stopping")
        stopSelf()
    }

    // API 35+ signature.
    override fun onTimeout(startId: Int, fgsType: Int) {
        Timber.d("GenerationService: shortService timeout — stopping")
        stopSelf()
    }

    companion object {
        const val ACTION_STOP = "com.warped.action.STOP_GENERATION_SERVICE"
        const val CHANNEL_ID = "generation"
        const val NOTIFICATION_ID = 3000

        fun buildNotification(context: Context): android.app.Notification {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                android.app.NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notif_generation_channel),
                    NotificationManager.IMPORTANCE_LOW
                ).apply { setShowBadge(false) }
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(context.getString(R.string.notif_generation_title))
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setProgress(0, 0, true)
                .setContentIntent(
                    PendingIntent.getActivity(
                        context, 0,
                        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        PendingIntent.FLAG_IMMUTABLE
                    )
                )
                .build()
        }
    }
}
