package com.warped.data.local.imagegen

import com.google.common.truth.Truth.assertThat
import com.warped.data.local.imagegen.ImageProgressEstimator.Stage
import org.junit.jupiter.api.Test

class ImageProgressEstimatorTest {
    private fun p(i: Int, phase: String) = ImageGenProgress(i, 24, phase, 0)

    @Test
    fun `steps before the decode only fill the first sixth`() {
        assertThat(ImageProgressEstimator.view(null, 0, 60_000).stage).isEqualTo(Stage.PREPARE)
        val enc = ImageProgressEstimator.view(p(3, "encode"), 0, 60_000)
        assertThat(enc.stage).isEqualTo(Stage.ENCODE)
        val den = ImageProgressEstimator.view(p(20, "denoise"), 0, 60_000)
        assertThat(den.stage).isEqualTo(Stage.DENOISE)
        assertThat(den.fraction).isLessThan(0.16f)
    }

    @Test
    fun `decode advances with time, monotonic, never reaches 100 percent`() {
        val start = ImageProgressEstimator.view(p(23, "denoise"), 0, 60_000)
        val mid = ImageProgressEstimator.view(p(23, "denoise"), 30_000, 60_000)
        val late = ImageProgressEstimator.view(p(23, "denoise"), 600_000, 60_000)
        assertThat(start.stage).isEqualTo(Stage.DECODE)
        assertThat(mid.fraction).isGreaterThan(start.fraction + 0.3f)
        assertThat(late.fraction).isGreaterThan(mid.fraction)
        assertThat(late.fraction).isAtMost(0.98f)
        assertThat(ImageProgressEstimator.view(p(24, "decode"), 0, 60_000).fraction).isEqualTo(1f)
    }
}
