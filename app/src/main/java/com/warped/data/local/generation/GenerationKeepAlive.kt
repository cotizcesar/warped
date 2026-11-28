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
        if (active.incrementAndGet() == 1) {
            try {
                context.startForegroundService(Intent(context, GenerationService::class.java))
            } catch (e: Exception) {
                Timber.w(e, "GenerationKeepAlive: start failed")
            }
        }
    }

    fun end() {
        if (active.decrementAndGet() <= 0) {
            active.set(0)
            try {
                context.stopService(Intent(context, GenerationService::class.java))
            } catch (e: Exception) {
                Timber.w(e, "GenerationKeepAlive: stop failed")
            }
        }
    }
}
