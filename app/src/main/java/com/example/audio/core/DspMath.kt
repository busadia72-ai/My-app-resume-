package com.example.audio.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

object DspMath {
    const val TWO_PI_D = 2.0 * PI

    fun midiToFreq(midi: Float): Double = 440.0 * 2.0.pow((midi.toDouble() - 69.0) / 12.0)

    fun fastTanh(x: Float): Float {
        if (x < -3f) return -1f
        if (x > 3f) return 1f
        val x2 = x * x
        return x * (27f + x2) / (27f + 9f * x2)
    }

    /**
     * 4-point Catmull-Rom / Hermite cubic interpolation for smooth resampling with minimal aliasing.
     */
    fun hermite4(y0: Float, y1: Float, y2: Float, y3: Float, mu: Float): Float {
        val c0 = y1
        val c1 = 0.5f * (y2 - y0)
        val c2 = y0 - 2.5f * y1 + 2f * y2 - 0.5f * y3
        val c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2)
        return ((c3 * mu + c2) * mu + c1) * mu + c0
    }

    fun clamp(v: Float, minVal: Float, maxVal: Float): Float =
        if (v < minVal) minVal else if (v > maxVal) maxVal else v
}

/**
 * Zero-Delay Feedback State Variable Filter (Cytomic SVF).
 * Unconditionally stable across rapid MPE filter sweeps and high resonance.
 */
class ZdfSvfFilter {
    private var ic1eq = 0.0
    private var ic2eq = 0.0
    private var g = 0.5
    private var k = 1.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var a3 = 0.0
    private var lastCutoff = -1f
    private var lastQ = -1f
    private var lastSr = -1

    fun reset() {
        ic1eq = 0.0
        ic2eq = 0.0
    }

    fun setParams(cutoffHz: Float, q: Float, sampleRate: Int) {
        val fc = DspMath.clamp(cutoffHz, 20f, sampleRate * 0.45f)
        val res = DspMath.clamp(q, 0.5f, 12f)
        if (abs(fc - lastCutoff) < 0.5f && abs(res - lastQ) < 0.01f && sampleRate == lastSr) return
        lastCutoff = fc
        lastQ = res
        lastSr = sampleRate
        g = tan(PI * fc.toDouble() / sampleRate.toDouble())
        k = 1.0 / res.toDouble()
        a1 = 1.0 / (1.0 + g * (g + k))
        a2 = g * a1
        a3 = g * a2
    }

    fun processLowPass(input: Float): Float {
        val v3 = input.toDouble() - ic2eq
        val v1 = a1 * ic1eq + a2 * v3
        val v2 = ic2eq + a2 * ic1eq + a3 * v3
        ic1eq = 2.0 * v1 - ic1eq
        ic2eq = 2.0 * v2 - ic2eq
        return v2.toFloat()
    }

    fun processBandPass(input: Float): Float {
        val v3 = input.toDouble() - ic2eq
        val v1 = a1 * ic1eq + a2 * v3
        val v2 = ic2eq + a2 * ic1eq + a3 * v3
        ic1eq = 2.0 * v1 - ic1eq
        ic2eq = 2.0 * v2 - ic2eq
        return v1.toFloat()
    }

    fun processHighPass(input: Float): Float {
        val v3 = input.toDouble() - ic2eq
        val v1 = a1 * ic1eq + a2 * v3
        val v2 = ic2eq + a2 * ic1eq + a3 * v3
        ic1eq = 2.0 * v1 - ic1eq
        ic2eq = 2.0 * v2 - ic2eq
        return (input.toDouble() - k * v1 - v2).toFloat()
    }
}

/**
 * Click-free ADSR Envelope with dedicated 3ms linear STEAL_FADE phase.
 */
class VoiceEnvelope {
    enum class Stage { IDLE, ATTACK, DECAY, SUSTAIN, RELEASE, STEAL_FADE }

    var stage: Stage = Stage.IDLE
        private set
    var level: Float = 0f
        private set

    private var attackInc = 0.001f
    private var decayCoef = 0.999f
    private var sustainLevel = 0.85f
    private var releaseCoef = 0.999f
    private var stealDec = 0.01f
    private var pendingAttackSec = 0.01f
    private var pendingDecaySec = 0.2f
    private var pendingSustain = 0.85f
    private var pendingReleaseSec = 0.4f
    private var pendingSr = 48000
    var onStealFadeComplete: (() -> Unit)? = null

    fun trigger(attackSec: Float, decaySec: Float, sustain: Float, releaseSec: Float, sampleRate: Int) {
        val atkSamples = max(8f, attackSec * sampleRate)
        attackInc = 1f / atkSamples
        val decSamples = max(16f, decaySec * sampleRate)
        decayCoef = kotlin.math.exp(-4.6 / decSamples).toFloat()
        sustainLevel = DspMath.clamp(sustain, 0f, 1f)
        val relSamples = max(64f, releaseSec * sampleRate)
        releaseCoef = kotlin.math.exp(-6.9 / relSamples).toFloat()
        stage = Stage.ATTACK
        // Start from current level if retriggered to prevent clicks
    }

    fun startStealFade(
        newAttackSec: Float,
        newDecaySec: Float,
        newSustain: Float,
        newReleaseSec: Float,
        sampleRate: Int,
        onComplete: () -> Unit
    ) {
        pendingAttackSec = newAttackSec
        pendingDecaySec = newDecaySec
        pendingSustain = newSustain
        pendingReleaseSec = newReleaseSec
        pendingSr = sampleRate
        onStealFadeComplete = onComplete
        val fadeSamples = max(32f, 0.003f * sampleRate) // 3ms anti-click fade
        stealDec = max(level, 0.001f) / fadeSamples
        stage = Stage.STEAL_FADE
    }

    fun release(releaseSec: Float, sampleRate: Int) {
        if (stage == Stage.IDLE || stage == Stage.STEAL_FADE) return
        val relSamples = max(64f, releaseSec * sampleRate)
        releaseCoef = kotlin.math.exp(-6.9 / relSamples).toFloat()
        stage = Stage.RELEASE
    }

    fun forceKill() {
        stage = Stage.IDLE
        level = 0f
        onStealFadeComplete = null
    }

    fun nextSample(): Float {
        when (stage) {
            Stage.IDLE -> return 0f
            Stage.ATTACK -> {
                level += attackInc
                if (level >= 1f) {
                    level = 1f
                    stage = Stage.DECAY
                }
            }
            Stage.DECAY -> {
                level = sustainLevel + (level - sustainLevel) * decayCoef
                if (abs(level - sustainLevel) < 0.001f) {
                    level = sustainLevel
                    stage = Stage.SUSTAIN
                }
            }
            Stage.SUSTAIN -> {
                level = sustainLevel
            }
            Stage.RELEASE -> {
                level *= releaseCoef
                if (level < 0.0001f) {
                    level = 0f
                    stage = Stage.IDLE
                }
            }
            Stage.STEAL_FADE -> {
                level -= stealDec
                if (level <= 0f) {
                    level = 0f
                    val cb = onStealFadeComplete
                    onStealFadeComplete = null
                    cb?.invoke()
                    trigger(pendingAttackSec, pendingDecaySec, pendingSustain, pendingReleaseSec, pendingSr)
                }
            }
        }
        return level
    }
}

/**
 * Iterative Radix-2 Cooley-Tukey FFT & Autocorrelation pitch detector for fast Wavetable extraction.
 */
object Radix2Fft {
    fun fftInPlace(real: FloatArray, imag: FloatArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wLenR = cos(ang).toFloat()
            val wLenI = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var wR = 1f
                var wI = 0f
                val half = len shr 1
                for (k in 0 until half) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val idx = i + k + half
                    val vR = real[idx] * wR - imag[idx] * wI
                    val vI = real[idx] * wI + imag[idx] * wR
                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[idx] = uR - vR
                    imag[idx] = uI - vI
                    val nextWR = wR * wLenR - wI * wLenI
                    wI = wR * wLenI + wI * wLenR
                    wR = nextWR
                }
                i += len
            }
            len = len shl 1
        }
    }

    /**
     * Normalized difference pitch detector (YIN-style) avoiding octave errors and O(N^2) stalls.
     */
    fun detectPitchHz(samples: FloatArray, sampleRate: Int): Float {
        if (samples.size < 256) return 110f
        val minPeriod = max(16, sampleRate / 900)
        val maxPeriod = min(samples.size / 2, sampleRate / 55)
        if (maxPeriod <= minPeriod + 4) return 110f
        val window = min(samples.size - maxPeriod, 2048)
        var bestPeriod = minPeriod
        var bestScore = Float.MAX_VALUE
        var runningSum = 0f
        for (tau in minPeriod..maxPeriod) {
            var diff = 0f
            var i = 0
            while (i < window) {
                val d = samples[i] - samples[i + tau]
                diff += d * d
                i += 2
            }
            runningSum += diff
            val avg = runningSum / (tau - minPeriod + 1)
            val cmndf = if (avg > 1e-8f) diff / avg else 1f
            if (cmndf < bestScore) {
                bestScore = cmndf
                bestPeriod = tau
                if (cmndf < 0.08f) break
            }
        }
        return sampleRate.toFloat() / bestPeriod.toFloat()
    }
}
