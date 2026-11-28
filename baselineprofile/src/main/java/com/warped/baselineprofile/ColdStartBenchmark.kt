package com.warped.baselineprofile

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cold-start macrobenchmark (PERF-16).
 *
 * Measures the time from `am start` until the first frame is fully drawn
 * for the launcher activity. Target: <1s on Pixel 7 / Android 14 (normative
 * PERF-16 target; emulator numbers are recorded with an explicit
 * emulator-vs-Pixel note in BENCHMARKS.md, never compared to the target).
 *
 * Run on a connected device with:
 *   ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.warped.benchmark.ColdStartBenchmark
 */
@RunWith(AndroidJUnit4::class)
class ColdStartBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    /** Without any AOT: what a fresh install got before the generated profile. */
    @Test
    fun coldStartNoCompilation() = coldStart(CompilationMode.None())

    /** With the committed Baseline Profile (what Play installs deliver). */
    @Test
    fun coldStartBaselineProfile() = coldStart(CompilationMode.Partial(BaselineProfileMode.Require))

    private fun coldStart(mode: CompilationMode) {
        rule.measureRepeated(
            packageName = "com.warped.app",
            metrics = listOf(StartupTimingMetric(), FrameTimingMetric()),
            compilationMode = mode,
            startupMode = StartupMode.COLD,
            iterations = 5,
        ) {
            pressHome()
            startActivityAndWait()
        }
    }
}
