package com.warped.data.local.inference

import android.content.Context
import android.os.Build
import android.os.PowerManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Device thermal state for on-device inference. Sustained LLM decoding heats
 * phones until the SoC throttles hard; the chat warns when it gets hot and
 * stops a running local generation at critical levels to protect the device.
 * API 29+ (PowerManager thermal API); below that it always reports NONE.
 */
@Singleton
class ThermalMonitor @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    enum class Level { NONE, WARM, HOT, CRITICAL }

    private val _level = MutableStateFlow(Level.NONE)
    val level: StateFlow<Level> = _level.asStateFlow()

    @Volatile
    private var started = false

    fun start() {
        if (started || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        started = true
        runCatching {
            val pm = context.getSystemService(PowerManager::class.java) ?: return
            _level.value = map(pm.currentThermalStatus)
            pm.addThermalStatusListener(context.mainExecutor) { status -> _level.value = map(status) }
        }.onFailure { Timber.w(it, "ThermalMonitor: listener unavailable") }
    }

    companion object {
        /** PowerManager.THERMAL_STATUS_* → coarse level. Pure (unit-tested). */
        fun map(status: Int): Level = when {
            status >= 4 -> Level.CRITICAL // CRITICAL(4), EMERGENCY(5), SHUTDOWN(6)
            status == 3 -> Level.HOT      // SEVERE
            status == 2 -> Level.WARM     // MODERATE
            else -> Level.NONE            // NONE(0), LIGHT(1)
        }
    }
}
