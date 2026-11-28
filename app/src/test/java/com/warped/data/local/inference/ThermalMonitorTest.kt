package com.warped.data.local.inference

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ThermalMonitorTest {
    @Test
    fun `thermal statuses map to coarse levels`() {
        assertThat(ThermalMonitor.map(0)).isEqualTo(ThermalMonitor.Level.NONE)
        assertThat(ThermalMonitor.map(1)).isEqualTo(ThermalMonitor.Level.NONE)
        assertThat(ThermalMonitor.map(2)).isEqualTo(ThermalMonitor.Level.WARM)
        assertThat(ThermalMonitor.map(3)).isEqualTo(ThermalMonitor.Level.HOT)
        assertThat(ThermalMonitor.map(4)).isEqualTo(ThermalMonitor.Level.CRITICAL)
        assertThat(ThermalMonitor.map(6)).isEqualTo(ThermalMonitor.Level.CRITICAL)
    }
}
