package com.example.audio.engine

import com.example.audio.core.Radix2Fft
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

data class WavetableExtractionResult(
    val frames: Array<FloatArray>,
    val detectedPitchHz: Float,
    val periodSamples: Int,
    val frameSize: Int,
    val waveformPreview: FloatArray
)

/**
 * Extracts pitch-synchronous single-cycle wavetable frames from a human/instrument WAV recording
 * using YIN pitch detection + Hann windowing + Radix-2 FFT spectral smoothing.
 */
object WavetableExtractor {

    fun extract(samples: FloatArray, sampleRate: Int, frameSize: Int = 128): WavetableExtractionResult {
        require(samples.size >= 256) { "العينة الصوتية قصيرة جداً للاستخراج" }
        val f0 = Radix2Fft.detectPitchHz(samples, sampleRate)
        val period = max(16, (sampleRate / f0).toInt())
        val ratio = frameSize.toDouble() / period.toDouble()
        val resampledLen = max(frameSize, (samples.size * ratio).toInt())
        val resampled = FloatArray(resampledLen)

        for (i in 0 until resampledLen) {
            val s = i / ratio
            val si = s.toInt().coerceIn(0, samples.size - 1)
            val sn = (si + 1).coerceAtMost(samples.size - 1)
            val frac = (s - si).toFloat()
            resampled[i] = samples[si] * (1f - frac) + samples[sn] * frac
        }

        val frameCount = (resampledLen / frameSize).coerceIn(1, 256)
        val frames = Array(frameCount) { f ->
            val raw = FloatArray(frameSize)
            val imag = FloatArray(frameSize)
            var peak = 0.001f
            for (i in 0 until frameSize) {
                val w = (0.5 * (1.0 - cos(2.0 * PI * i / (frameSize - 1)))).toFloat()
                val v = resampled[f * frameSize + i] * w
                raw[i] = v
                if (abs(v) > peak) peak = abs(v)
            }
            // Fast Radix-2 FFT band-limiting (zero DC & ultra-high Nyquist harmonics)
            Radix2Fft.fftInPlace(raw, imag)
            raw[0] = 0f; imag[0] = 0f
            val maxHarmonic = (frameSize / 3).coerceAtLeast(8)
            for (k in maxHarmonic until frameSize - maxHarmonic) {
                raw[k] = 0f
                imag[k] = 0f
            }
            // Inverse FFT via conjugate
            for (k in 0 until frameSize) imag[k] = -imag[k]
            Radix2Fft.fftInPlace(raw, imag)

            var normPeak = 0.001f
            for (i in 0 until frameSize) {
                raw[i] /= frameSize.toFloat()
                if (abs(raw[i]) > normPeak) normPeak = abs(raw[i])
            }
            for (i in 0 until frameSize) {
                raw[i] /= normPeak
            }
            raw
        }

        // Downsampled 120-point preview for Compose Canvas
        val previewLen = 120
        val step = max(1, samples.size / previewLen)
        val preview = FloatArray(previewLen) { idx ->
            samples[min(samples.size - 1, idx * step)]
        }

        return WavetableExtractionResult(
            frames = frames,
            detectedPitchHz = f0,
            periodSamples = period,
            frameSize = frameSize,
            waveformPreview = preview
        )
    }
}
