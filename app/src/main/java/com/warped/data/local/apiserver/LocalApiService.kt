package com.warped.data.local.apiserver

import android.app.Notification
import android.app.NotificationChannel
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
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * Hosts the Local API server while it is switched on, with a persistent
 * "Local API running on HOST:PORT" notification and a Stop action.
 *
 * Foreground service type — `specialUse` (API 34+), declared in the manifest
 * with `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`. Why not the others:
 * - `dataSync`: for bounded uploads/downloads/backups, capped at 6 h/day on
 *   API 35 and times out — a request/response server is not a data transfer.
 * - `connectedDevice`: for Bluetooth/USB/NFC/Wi-Fi-peer hardware; the default
 *   mode serves other apps on the SAME device over loopback, no external device.
 * - `shortService`: ~3 min hard limit; a server must run until the user stops it.
 * - `mediaProcessing` / others: semantically unrelated.
 * Serving an on-device model to other local apps is not covered by any
 * dedicated type, which is exactly what `specialUse` exists for; the Play
 * Console declaration should reuse the manifest subtype text. The service is
 * only ever started from a user tap in Settings (foreground), stops on the
 * notification's Stop action, and is never restarted by the system
 * (START_NOT_STICKY).
 */
@AndroidEntryPoint
class LocalApiService : Service() {

    @Inject lateinit var controller: LocalApiServerController

    @Inject lateinit var preferences: LocalApiPreferences

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var startJob: Job? = null
    private val stopping = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown()
            return START_NOT_STICKY
        }
        stopping.set(false)
        if (!enterForeground(buildNotification(this, getString(R.string.local_api_notif_starting)))) {
            stopSelf()
            return START_NOT_STICKY
        }
        startJob?.cancel()
        startJob = scope.launch {
            val config = preferences.loadConfig()
            if (!isActive || stopping.get()) return@launch
            if (controller.start(config)) {
                if (!isActive || stopping.get()) {
                    controller.stop()
                    return@launch
                }
                val status = controller.status.value as? LocalApiStatus.Running
                val text = getString(R.string.local_api_notif_running, config.bindHost, status?.port ?: config.port)
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification(this@LocalApiService, text))
            } else {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun enterForeground(notification: Notification): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        true
    } catch (e: Exception) {
        // e.g. ForegroundServiceStartNotAllowedException.
        Timber.w(e, "LocalApiService: could not enter foreground")
        false
    }

    private fun shutdown() {
        stopping.set(true)
        startJob?.cancel()
        startJob = null
        controller.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        controller.stop()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.warped.action.STOP_LOCAL_API"
        private const val CHANNEL_ID = "local_api"
        private const val NOTIFICATION_ID = 3100

        fun start(context: Context) {
            context.startForegroundService(Intent(context, LocalApiService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LocalApiService::class.java))
        }

        private fun buildNotification(context: Context, text: String): Notification {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.local_api_notif_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply { setShowBadge(false) },
            )
            val stopIntent = PendingIntent.getService(
                context, 0,
                Intent(context, LocalApiService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
            val openIntent = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(context.getString(R.string.local_api_notif_title))
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setContentIntent(openIntent)
                .addAction(0, context.getString(R.string.local_api_notif_stop), stopIntent)
                .build()
        }
    }
}
