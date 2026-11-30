package com.warped.data.local.inference

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class CatalogSpeedOptimizationsTest {

    @Test
    fun `CpuTopology counts performance cores on heterogeneous big-LITTLE SoCs`() {
        // Pixel 8 Tensor G3: 4×1.70 GHz + 4×2.37 GHz + 1×2.91 GHz -> 5 performance cores
        val pixel8 = listOf(
            1_704_000L, 1_704_000L, 1_704_000L, 1_704_000L,
            2_367_000L, 2_367_000L, 2_367_000L, 2_367_000L,
            2_914_000L,
        )
        assertThat(CpuTopology.countPerformanceCores(pixel8)).isEqualTo(5)

        // Typical Snapdragon 8-core: 4×1.8 GHz + 3×2.8 GHz + 1×3.2 GHz -> 4 performance cores
        val snapdragon = listOf(
            1_800_000L, 1_800_000L, 1_800_000L, 1_800_000L,
            2_800_000L, 2_800_000L, 2_800_000L, 3_200_000L,
        )
        assertThat(CpuTopology.countPerformanceCores(snapdragon)).isEqualTo(4)

        // Homogeneous 8-core desktop/emulator -> half = 4
        val homogeneous = List(8) { 2_400_000L }
        assertThat(CpuTopology.countPerformanceCores(homogeneous)).isEqualTo(4)
    }

    @Test
    fun `LiteRTLmEngine resolveMaxNumTokens respects device RAM and model ekv cap`() {
        val gb8 = 8L * 1024 * 1024 * 1024
        val gb4 = 4L * 1024 * 1024 * 1024

        // Low-RAM always capped at LOW_RAM_MAX_NUM_TOKENS (1024)
        assertThat(LiteRTLmEngine.resolveMaxNumTokens("/models/gemma-4-E2B-it.litertlm", lowRam = true, totalMemBytes = gb4))
            .isEqualTo(LowRamDevice.LOW_RAM_MAX_NUM_TOKENS)

        // Mid-RAM (4 GB) capped at 2048
        assertThat(LiteRTLmEngine.resolveMaxNumTokens("/models/gemma-4-E2B-it.litertlm", lowRam = false, totalMemBytes = gb4))
            .isEqualTo(2048)

        // Standard phone (8 GB) capped at 4096 instead of unbounded null
        assertThat(LiteRTLmEngine.resolveMaxNumTokens("/models/gemma-4-E2B-it.litertlm", lowRam = false, totalMemBytes = gb8))
            .isEqualTo(4096)

        // Model with smaller compiled ekv cap (e.g. ekv1280 or ekv2048) is respected
        assertThat(LiteRTLmEngine.resolveMaxNumTokens("/models/qwen3_0.6b_nothink_q4_block32_ekv1280.litertlm", lowRam = false, totalMemBytes = gb8))
            .isEqualTo(1280)
        assertThat(LiteRTLmEngine.resolveMaxNumTokens("/models/LFM3-1.7B_mixed_int4_ekv2048.litertlm", lowRam = false, totalMemBytes = gb8))
            .isEqualTo(2048)
    }
}
