package com.warped.data.local.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Pure JVM studio audio mastering chain shared by on-device Voice and Music
 * generation engines.
 *
 * Stages:
 * 1. DC-offset removal (eliminates speaker thumps and asymmetric headroom loss)
 * 2. Smooth raised-cosine (Hann) fade-in & fade-out (prevents clicks & abrupt cutoffs)
 * 3. Active-frame RMS loudness calibration (broadcast -16 dBFS for voice, -14 dBFS for music)
 * 4. Soft-knee hyperbolic-tangent peak limiter (-1.0 dBFS voice / -0.8 dBFS music)
 *    preserving natural transients with zero hard digital clipping.
 */
object AudioMastering {

    private const val SILENCE_GATE_SQ = 0.0056f * 0.0056f // ~ -45 dBFS
    private const val VOICE_TARGET_RMS = 0.1585f // -16 dBFS broadcast speech loudness
    private const val VOICE_CEILING = 0.8913f // -1.0 dBFS true-peak headroom
    private const val VOICE_MAX_GAIN = 4.5f

    private const val MUSIC_TARGET_RMS = 0.1995f // -14 dBFS streaming music loudness
    private const val MUSIC_CEILING = 0.9120f // -0.8 dBFS headroom
    private const val MUSIC_MAX_GAIN = 4.0f

    /** Studio broadcast mastering for neural speech waveforms. */
    fun masterVoice(samples: FloatArray, sampleRate: Int): FloatArray =
        master(
            samples = samples,
            sampleRate = sampleRate,
            targetRms = VOICE_TARGET_RMS,
            ceiling = VOICE_CEILING,
            maxGain = VOICE_MAX_GAIN,
            fadeInMs = 8,
            fadeOutMs = 18,
            useActiveGate = true,
        )

    /** Studio mastering for neural music tracks with smooth musical fade-out. */
    fun masterMusic(samples: FloatArray, sampleRate: Int): FloatArray =
        master(
            samples = samples,
            sampleRate = sampleRate,
            targetRms = MUSIC_TARGET_RMS,
            ceiling = MUSIC_CEILING,
            maxGain = MUSIC_MAX_GAIN,
            fadeInMs = 20,
            fadeOutMs = 280,
            useActiveGate = false,
        )

    /**
     * Joins multiple synthesized TTS sentence chunks with clean 6 ms Hann edge
     * tapers and natural silence gaps, preventing click artifacts between chunks.
     */
    fun joinChunksWithFade(
        chunks: List<FloatArray>,
        silenceSamples: Int,
        sampleRate: Int,
    ): FloatArray {
        if (chunks.isEmpty()) return FloatArray(0)
        val edgeSamples = ((sampleRate * 6L) / 1000L).toInt().coerceAtLeast(1)
        val gap = silenceSamples.coerceAtLeast(0)
        val totalLen = chunks.sumOf { it.size } + (chunks.size - 1).coerceAtLeast(0) * gap
        val merged = FloatArray(totalLen)
        var offset = 0
        chunks.forEachIndexed { idx, raw ->
            if (idx > 0) offset += gap
            val len = raw.size
            val fade = minOf(edgeSamples, len / 4)
            for (i in 0 until len) {
                var s = raw[i]
                if (!s.isFinite()) s = 0f
                if (fade > 0) {
                    if (i < fade) {
                        val w = 0.5f * (1f - cos(PI * i / fade).toFloat())
                        s *= w
                    } else if (i >= len - fade) {
                        val rem = len - 1 - i
                        val w = 0.5f * (1f - cos(PI * rem / fade).toFloat())
                        s *= w
                    }
                }
                merged[offset + i] = s
            }
            offset += len
        }
        return merged
    }

    private fun master(
        samples: FloatArray,
        sampleRate: Int,
        targetRms: Float,
        ceiling: Float,
        maxGain: Float,
        fadeInMs: Int,
        fadeOutMs: Int,
        useActiveGate: Boolean,
    ): FloatArray {
        if (samples.isEmpty()) return FloatArray(0)
        val n = samples.size
        val out = FloatArray(n)

        // 1. Sanitize non-finite values & compute DC offset.
        var sum = 0.0
        for (i in 0 until n) {
            val s = samples[i]
            val clean = if (s.isFinite()) s else 0f
            out[i] = clean
            sum += clean
        }
        val dc = (sum / n).toFloat()

        // 2. Subtract DC offset and measure active/overall RMS.
        var energyAll = 0.0
        var energyActive = 0.0
        var activeCount = 0
        var peak = 0f
        for (i in 0 until n) {
            val s = out[i] - dc
            out[i] = s
            val sq = s * s
            energyAll += sq
            if (sq >= SILENCE_GATE_SQ) {
                energyActive += sq
                activeCount++
            }
            val a = abs(s)
            if (a > peak) peak = a
        }

        // If essentially silent, just return DC-cleaned buffer without boosting noise floor.
        if (peak < 1e-4f) return out

        val rms = if (useActiveGate && activeCount >= maxOf(64, n / 20)) {
            sqrt(energyActive / activeCount).toFloat()
        } else {
            sqrt(energyAll / n).toFloat()
        }

        val gain = if (rms > 1e-4f) {
            (targetRms / rms).coerceIn(0.35f, maxGain)
        } else {
            1.0f
        }

        // 3. Apply loudness gain + transparent soft-knee tanh limiter above knee (0.75 * ceiling).
        val knee = ceiling * 0.78f
        val head = (ceiling - knee).coerceAtLeast(0.05f)
        for (i in 0 until n) {
            val x = out[i] * gain
            val ax = abs(x)
            out[i] = if (ax <= knee) {
                x
            } else {
                val excess = (ax - knee) / head
                val limited = knee + head * tanh(excess.toDouble()).toFloat()
                if (x >= 0f) limited else -limited
            }
        }

        // 4. Apply raised-cosine fade-in & fade-out.
        val fadeIn = minOf(((sampleRate.toLong() * fadeInMs) / 1000L).toInt(), n / 4)
        val fadeOut = minOf(((sampleRate.toLong() * fadeOutMs) / 1000L).toInt(), n / 3)
        for (i in 0 until fadeIn) {
            val w = 0.5f * (1f - cos(PI * i / fadeIn).toFloat())
            out[i] *= w
        }
        for (i in 0 until fadeOut) {
            val w = 0.5f * (1f - cos(PI * i / fadeOut).toFloat())
            out[n - 1 - i] *= w
        }
        return out
    }
}
