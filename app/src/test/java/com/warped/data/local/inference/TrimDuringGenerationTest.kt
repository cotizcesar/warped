package com.warped.data.local.inference

import android.content.Context
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.Runs
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TrimDuringGenerationTest {

    @TempDir
    lateinit var tempDir: File

    private fun manager(engine: LiteRTLmEngine): EngineManager {
        val detector = mockk<BackendDetector> { every { probeBackend() } returns BackendType.CPU }
        val cache = mockk<LiteRtLmCacheManager>(relaxed = true) { every { cacheRoot } returns tempDir }
        return EngineManager(engine, detector, mockk<Context>(relaxed = true), cache, mockk(relaxed = true))
    }

    private fun loaded(): Pair<EngineManager, LiteRTLmEngine> {
        val engine = mockk<LiteRTLmEngine>()
        every { engine.init(any(), any(), any(), any(), any()) } just Runs
        every { engine.close() } just Runs
        val m = manager(engine)
        m.switchToLiteRT(File(tempDir, "m.litertlm").apply { writeText("x") }.absolutePath)
        return m to engine
    }

    @Test
    fun `background trim while generating defers the unload until the answer ends`() {
        val (m, engine) = loaded()
        m.beginGeneration()

        m.handleTrimMemory(40) // TRIM_MEMORY_BACKGROUND mid-answer

        assertThat(m.getActiveEngine()).isNotNull()
        verify(exactly = 0) { engine.close() }

        m.endGeneration()

        assertThat(m.getActiveEngine()).isNull()
        verify(timeout = 5000) { engine.close() }
    }

    @Test
    fun `trim complete unloads even while generating`() {
        val (m, engine) = loaded()
        m.beginGeneration()

        m.handleTrimMemory(80)

        assertThat(m.getActiveEngine()).isNull()
        verify(timeout = 5000) { engine.close() }
    }

    @Test
    fun `ui hidden never unloads`() {
        val (m, engine) = loaded()
        m.handleTrimMemory(20)
        assertThat(m.getActiveEngine()).isNotNull()
        verify(exactly = 0) { engine.close() }
    }
}
