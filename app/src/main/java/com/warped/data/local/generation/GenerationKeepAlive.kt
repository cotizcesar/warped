package com.warped.data.local.generation

import android.content.Context
import android.content.Intent
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ref-counted start/stop of [GenerationService] around chat turns. Turns
 * start while the app is in the foreground, which is when Android allows
 * starting a foreground service; failures are logged, never thrown.
 */
@Singleton
class GenerationKeepAlive @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val active = AtomicInteger(0)

    /** True while at least one in-app chat turn is running (read by the local API server). */
    val isActive: Boolean get() = active.get() > 0

    fun begin() {
        val count = active.incrementAndGet()
        globalActive.incrementAndGet()
        if (count == 1) {
            try {
                context.startForegroundService(Intent(context, GenerationService::class.java))
            } catch (e: Exception) {
                Timber.w(e, "GenerationKeepAlive: start failed")
            }
        }
    }

    fun end() {
        val remaining = active.updateAndGet { (it - 1).coerceAtLeast(0) }
        globalActive.updateAndGet { (it - 1).coerceAtLeast(0) }
        if (remaining == 0) {
            // Never call stopService() right after startForegroundService() — if
            // onStartCommand() hasn't run yet, Android 12+ throws a fatal
            // ForegroundServiceDidNotStartInTimeException. Sending ACTION_STOP
            // lets GenerationService call startForeground() first, then stopSelf().
            try {
                context.startService(
                    Intent(context, GenerationService::class.java).setAction(GenerationService.ACTION_STOP)
                )
            } catch (e: Exception) {
                // If backgrounded when end() runs, GenerationService checks hasActiveTurns on start.
                Timber.d(e, "GenerationKeepAlive: deferred stop via flag")
            }
        }
    }

    companion object {
        private val globalActive = AtomicInteger(0)
        val hasActiveTurns: Boolean get() = globalActive.get() > 0
    }
}
