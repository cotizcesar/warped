package com.warped.data.local.audio

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure JVM RIFF WAV writer (16-bit signed PCM) shared by on-device Voice and
 * Music generation engines. Includes optional gentle peak normalization so
 * quiet neural waveforms remain clear without clipping.
 */
object WavWriter {

    /**
     * Writes mono or interleaved [channels]-channel float samples in `[-1, 1]`
     * to a standard PCM-16 WAV [file] and returns the clip duration in ms.
     */
    fun writePcm16(
        file: File,
        samples: FloatArray,
        sampleRate: Int,
        channels: Int = 1,
        normalizePeak: Boolean = false,
    ): Long {
        require(sampleRate > 0) { "Invalid sampleRate: $sampleRate" }
        require(channels in 1..2) { "Unsupported channel count: $channels" }
        require(samples.isNotEmpty()) { "Cannot write empty audio buffer" }

        file.parentFile?.mkdirs()

        val gain = if (normalizePeak) {
            var peak = 0f
            for (s in samples) {
                if (s.isFinite()) {
                    val a = abs(s)
                    if (a > peak) peak = a
                }
            }
            if (peak > 1e-4f) (0.95f / peak).coerceAtMost(4.0f) else 1.0f
        } else {
            1.0f
        }

        val dataBytes = samples.size * 2
        val byteRate = sampleRate * channels * 2
        val blockAlign = channels * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataBytes)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM chunk size
            putShort(1) // PCM format
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(16) // bits per sample
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataBytes)
        }.array()

        val pcmBuf = ByteArray(minOf(dataBytes, 64 * 1024))
        val tmp = File(file.path + ".tmp")
        try {
            BufferedOutputStream(FileOutputStream(tmp), 64 * 1024).use { out ->
                out.write(header)
                var idx = 0
                while (idx < samples.size) {
                    var pos = 0
                    while (idx < samples.size && pos + 2 <= pcmBuf.size) {
                        val raw = samples[idx++]
                        val scaled = if (raw.isFinite()) (raw * gain).coerceIn(-1f, 1f) else 0f
                        val s16 = (scaled * 32767f).roundToInt().coerceIn(-32768, 32767)
                        pcmBuf[pos++] = (s16 and 0xFF).toByte()
                        pcmBuf[pos++] = ((s16 shr 8) and 0xFF).toByte()
                    }
                    out.write(pcmBuf, 0, pos)
                }
            }
            if (file.exists()) file.delete()
            check(tmp.renameTo(file)) { "Failed to rename WAV output to ${file.name}" }
        } catch (e: Exception) {
            runCatching { tmp.delete() }
            throw e
        }

        val frames = samples.size.toLong() / channels
        return (frames * 1000L) / sampleRate
    }
}
