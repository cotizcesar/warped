package com.warped.data.local.inference

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLDisplay
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

enum class BackendType { CPU, GPU, NPU }

@Singleton
class BackendDetector @Inject constructor(
    /**
     * Low-RAM (≤3 GB / Android Go) devices: prefer CPU. The GPU delegate keeps
     * its own copy of the weights plus compile caches on top of the mmap'd
     * file, which roughly doubles the footprint on phones that can't afford
     * it (and Go-class GPUs gain little). GPU-only models still work: the
     * engine's "requires one of [gpu]" error triggers EngineManager's retry.
     */
    private val preferCpu: Boolean = false,
) {

    @Volatile
    private var cachedBackend: BackendType? = null

    @Volatile
    private var cachedEglAvailable: Boolean? = null

    /** Probe GPU availability. Result cached for app process lifetime. */
    @Synchronized
    fun probeBackend(): BackendType {
        cachedBackend?.let { return it }

        cachedBackend = try {
            if (preferCpu) {
                Timber.d("BackendDetector: low-RAM device — preferring CPU backend")
                BackendType.CPU
            } else if (isOpenCLAvailable() && isEGLAvailable()) {
                Timber.d("BackendDetector: GPU backend available")
                BackendType.GPU
            } else {
                Timber.d("BackendDetector: GPU not available, falling back to CPU")
                BackendType.CPU
            }
        } catch (e: Exception) {
            Timber.w(e, "BackendDetector: probe failed, falling back to CPU")
            BackendType.CPU
        }
        return cachedBackend!!
    }

    /** Probe a vision-capable backend. Falls back to main backend if GPU unavailable. */
    @Synchronized
    fun probeVisionBackend(): BackendType {
        return if (!preferCpu && isEGLAvailable()) BackendType.GPU else BackendType.CPU
    }

    /** Probe an audio-capable backend. Currently always CPU (most compatible). */
    fun probeAudioBackend(): BackendType = BackendType.CPU

    /**
     * Check if an EGL display is usable (cached). Never calls eglTerminate on
     * a failed eglInitialize, and avoids tearing down Android's shared HWUI
     * default display repeatedly.
     */
    @Synchronized
    private fun isEGLAvailable(): Boolean {
        cachedEglAvailable?.let { return it }
        val available = try {
            val display: EGLDisplay? = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == null || display == EGL14.EGL_NO_DISPLAY) {
                false
            } else {
                val version = IntArray(2)
                if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
                    false
                } else {
                    val configs = arrayOfNulls<EGLConfig>(1)
                    val numConfigs = IntArray(1)
                    val hasConfig = EGL14.eglChooseConfig(
                        display,
                        intArrayOf(EGL14.EGL_RENDERABLE_TYPE, 4 /* EGL_OPENGL_ES2_BIT */, EGL14.EGL_NONE),
                        0,
                        configs,
                        0,
                        1,
                        numConfigs,
                        0
                    )
                    hasConfig && numConfigs[0] > 0
                }
            }
        } catch (e: Exception) {
            Timber.w(e, "BackendDetector: EGL probe failed")
            false
        }
        cachedEglAvailable = available
        return available
    }

    /** Check if OpenCL is available via system library probe. */
    private fun isOpenCLAvailable(): Boolean {
        return try {
            System.loadLibrary("OpenCL")
            Timber.d("BackendDetector: libOpenCL.so loaded successfully")
            true
        } catch (e: UnsatisfiedLinkError) {
            Timber.d("BackendDetector: libOpenCL.so not available on this device")
            false
        }
    }
}
