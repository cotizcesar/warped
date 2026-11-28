package com.warped.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class DeviceFitTest {
    private val gib = 1024L * 1024L * 1024L
    private val mib = 1024L * 1024L

    @Test
    fun `small file on a large phone fits`() {
        assertThat(deviceFitFor(2_340_870_772, 8 * gib)).isEqualTo(DeviceFit.GOOD)
        assertThat(deviceFitFor(584 * mib, 2 * gib)).isEqualTo(DeviceFit.GOOD)
    }

    @Test
    fun `mid file on a low-RAM phone is tight`() {
        assertThat(deviceFitFor(1 * gib, 2 * gib)).isEqualTo(DeviceFit.TIGHT)
    }

    @Test
    fun `large file on a small phone warns`() {
        assertThat(deviceFitFor(2_340_870_772, 4 * gib)).isEqualTo(DeviceFit.TOO_LARGE)
        assertThat(deviceFitFor(4 * gib, 3 * gib)).isEqualTo(DeviceFit.TOO_LARGE)
    }

    @Test
    fun `unknown device or size gives no hint`() {
        assertThat(deviceFitFor(1 * gib, 0)).isEqualTo(DeviceFit.UNKNOWN)
        assertThat(deviceFitFor(0, 8 * gib)).isEqualTo(DeviceFit.UNKNOWN)
    }

    @Test
    fun `size rule is shared with the curated catalog heuristic`() {
        assertThat(LowRamCatalog.fitsBySize((0.34 * 4 * gib).toLong(), 4f)).isTrue()
        assertThat(LowRamCatalog.fitsBySize((0.36 * 4 * gib).toLong(), 4f)).isFalse()
    }
}
