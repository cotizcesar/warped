package com.warped.data.agentic

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.CalendarContract
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tier 2 & Tier 3 Android OS integrations:
 * - Zero dangerous permissions: alarms/timers, calendar events, maps, and email
 *   launch prefilled Android system intents so the user explicitly confirms.
 * - Offline device status: battery, connectivity, RAM, free storage, locale.
 * - Opt-in clipboard read/write (always gated behind user confirmation + Settings toggle).
 */
@Singleton
class AndroidSystemTools @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    fun setAlarmOrTimer(kindRaw: String, valueRaw: String, labelRaw: String): String {
        val kind = kindRaw.trim().lowercase(Locale.US)
        val label = labelRaw.trim().take(80)
        return when (kind) {
            "timer" -> {
                val seconds = parseTimerSeconds(valueRaw)
                    ?: return "Invalid timer duration '$valueRaw'. Use seconds (e.g. '300') or shorthand like '5m' or '1h30m'."
                val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                    putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                    if (label.isNotEmpty()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                launchSystemIntent(intent, "Opened Clock app to set a ${formatDuration(seconds)} timer${if (label.isNotEmpty()) " ($label)" else ""}.")
            }
            "alarm" -> {
                val (hour, minute) = parseAlarmTime(valueRaw)
                    ?: return "Invalid alarm time '$valueRaw'. Use 24-hour HH:mm format, e.g. '07:30'."
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, hour)
                    putExtra(AlarmClock.EXTRA_MINUTES, minute)
                    if (label.isNotEmpty()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val formatted = "%02d:%02d".format(Locale.US, hour, minute)
                launchSystemIntent(intent, "Opened Clock app to set an alarm for $formatted${if (label.isNotEmpty()) " ($label)" else ""}.")
            }
            else -> "Invalid kind '$kindRaw'. Use 'timer' or 'alarm'."
        }
    }

    fun createCalendarEvent(
        titleRaw: String,
        startIso: String,
        endIso: String,
        locationRaw: String,
    ): String {
        val title = titleRaw.trim().take(160)
        if (title.isEmpty()) return "Provide a non-empty event title."
        val startMs = parseIsoMillis(startIso)
            ?: return "Invalid start time '$startIso'. Use ISO-8601 format like '2026-11-30T09:00:00'."
        val endMs = if (endIso.isBlank()) {
            startMs + 3_600_000L
        } else {
            parseIsoMillis(endIso) ?: (startMs + 3_600_000L)
        }.coerceAtLeast(startMs + 300_000L)
        val location = locationRaw.trim().take(200)

        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMs)
            if (location.isNotEmpty()) {
                putExtra(CalendarContract.Events.EVENT_LOCATION, location)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launchSystemIntent(intent, "Opened Calendar app with prefilled event \"$title\" for user confirmation.")
    }

    fun openMaps(queryRaw: String): String {
        val query = queryRaw.trim().take(200)
        if (query.isEmpty()) return "Provide a place or address to open in Maps."
        val uri = Uri.parse("geo:0,0?q=${Uri.encode(query)}")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launchSystemIntent(intent, "Opened Maps for \"$query\".")
    }

    fun draftEmail(toRaw: String, subjectRaw: String, bodyRaw: String): String {
        val to = toRaw.trim().take(200)
        val subject = subjectRaw.trim().take(200)
        val body = bodyRaw.trim().take(4000)
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.fromParts("mailto", to, null)
            if (to.isNotEmpty()) putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
            if (subject.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, subject)
            if (body.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launchSystemIntent(
            intent,
            "Opened email composer draft${if (to.isNotEmpty()) " to $to" else ""}${if (subject.isNotEmpty()) " (subject: \"$subject\")" else ""}. Not sent automatically.",
        )
    }

    fun getDeviceStatus(scopeRaw: String): String {
        val scope = scopeRaw.trim().lowercase(Locale.US).ifEmpty { "all" }
        val sections = mutableListOf<String>()
        if (scope == "all" || scope == "battery") {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            sections += if (pct >= 0) {
                "Battery: $pct% (${if (charging) "charging" else "on battery"})"
            } else {
                "Battery: unavailable"
            }
        }
        if (scope == "all" || scope == "network") {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
            val netLabel = when {
                caps == null -> "Offline"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                else -> "Connected"
            }
            val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            sections += "Network: $netLabel (internet validated=${if (validated) "yes" else "no"})"
        }
        if (scope == "all" || scope == "memory") {
            val am = context.getSystemService(ActivityManager::class.java)
            val mi = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mi)
            val availGb = mi.availMem / (1024.0 * 1024.0 * 1024.0)
            val totalGb = mi.totalMem / (1024.0 * 1024.0 * 1024.0)
            sections += "RAM: %.2f GB available / %.2f GB total".format(Locale.US, availGb, totalGb)
        }
        if (scope == "all" || scope == "storage") {
            val stat = StatFs(Environment.getDataDirectory().path)
            val freeGb = stat.availableBytes / (1024.0 * 1024.0 * 1024.0)
            val totalGb = stat.totalBytes / (1024.0 * 1024.0 * 1024.0)
            sections += "Storage: %.1f GB free / %.1f GB total".format(Locale.US, freeGb, totalGb)
        }
        if (scope == "all") {
            sections += "Language: ${Locale.getDefault().toLanguageTag()}"
        }
        return if (sections.isEmpty()) {
            "Unknown scope '$scopeRaw'. Use 'all', 'battery', 'network', 'memory', or 'storage'."
        } else {
            sections.joinToString("\n")
        }
    }

    suspend fun readClipboard(): String = withContext(Dispatchers.Main) {
        runCatching {
            val cm = context.getSystemService(ClipboardManager::class.java)
                ?: return@withContext "Clipboard service unavailable."
            val clip = cm.primaryClip
            if (clip == null || clip.itemCount == 0) {
                return@withContext "Clipboard is empty."
            }
            val text = clip.getItemAt(0).coerceToText(context)?.toString()?.trim().orEmpty()
            if (text.isEmpty()) "Clipboard has no readable text."
            else "Clipboard text (${text.length} chars):\n${text.take(2000)}"
        }.getOrElse {
            "Could not read clipboard: ${it.message ?: "permission denied"}."
        }
    }

    suspend fun copyToClipboard(textRaw: String): String = withContext(Dispatchers.Main) {
        runCatching {
            val text = textRaw.take(8000)
            val cm = context.getSystemService(ClipboardManager::class.java)
                ?: return@withContext "Clipboard service unavailable."
            cm.setPrimaryClip(ClipData.newPlainText("Warped", text))
            "Copied ${text.length} characters to the device clipboard."
        }.getOrElse {
            "Could not copy to clipboard: ${it.message ?: "error"}."
        }
    }

    private fun launchSystemIntent(intent: Intent, successMessage: String): String = try {
        context.startActivity(intent)
        successMessage
    } catch (e: SecurityException) {
        "Android blocked this action (missing permission or restricted app): ${e.message ?: "SecurityException"}."
    } catch (_: android.content.ActivityNotFoundException) {
        "No compatible Android app is installed to handle this action."
    } catch (e: Exception) {
        "Could not open Android app for this action: ${e.message ?: "error"}."
    }

    companion object {
        internal fun parseTimerSeconds(raw: String): Int? {
            val clean = raw.trim().lowercase(Locale.US)
            if (clean.isEmpty()) return null
            clean.toIntOrNull()?.let { secs ->
                return secs.takeIf { it in 1..86400 }
            }
            val regex = Regex("^(?:(\\d+)h)?\\s*(?:(\\d+)m)?\\s*(?:(\\d+)s)?$")
            val match = regex.matchEntire(clean) ?: return null
            val h = match.groupValues[1].toIntOrNull() ?: 0
            val m = match.groupValues[2].toIntOrNull() ?: 0
            val s = match.groupValues[3].toIntOrNull() ?: 0
            val total = h * 3600 + m * 60 + s
            return total.takeIf { it in 1..86400 }
        }

        internal fun parseAlarmTime(raw: String): Pair<Int, Int>? {
            val match = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(raw.trim()) ?: return null
            val h = match.groupValues[1].toIntOrNull() ?: return null
            val m = match.groupValues[2].toIntOrNull() ?: return null
            if (h !in 0..23 || m !in 0..59) return null
            return h to m
        }

        internal fun parseIsoMillis(raw: String): Long? {
            val clean = raw.trim()
            if (clean.isEmpty()) return null
            return runCatching { Instant.parse(clean).toEpochMilli() }.getOrNull()
                ?: runCatching { OffsetDateTime.parse(clean).toInstant().toEpochMilli() }.getOrNull()
                ?: runCatching {
                    LocalDateTime.parse(clean).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                }.getOrNull()
        }

        private fun formatDuration(totalSec: Int): String {
            val h = totalSec / 3600
            val m = (totalSec % 3600) / 60
            val s = totalSec % 60
            return buildList {
                if (h > 0) add("${h}h")
                if (m > 0) add("${m}m")
                if (s > 0 || isEmpty()) add("${s}s")
            }.joinToString(" ")
        }
    }
}
