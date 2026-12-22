package com.example.audio.engine

import com.example.audio.core.DspMath
import com.example.audio.core.ZdfSvfFilter
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Zero-allocation Stereo DSP Effects Rack:
 * 1. True Noise Gate (Envelope Follower + Hysteresis)
 * 2. Bus Compressor
 * 3. Airwindows-inspired Console Drive (warm harmonic saturation)
 * 4. Lo-Fi Sample-Rate Decimate & Bitcrusher
 * 5. Stereo Chorus / Ensemble (zero-alloc dual-tap LFO delay)
 * 6. DUB Tape Echo (2.0s pre-allocated stereo delay line + 0.7Hz Wow + 6.3Hz Flutter + LPF Tone + Tanh Tape Sat)
 * 7. Algorithmic Stereo Reverb (4-Comb + 2-Allpass Schroeder network — < 120KB RAM)
 * 8. Master Soft-Clipper / Peak Limiter
 *
 * Includes automatic module bypass when disabled or completely silent.
 */
class FxRackDsp(maxSampleRate: Int = 96000) {
    // Gate
    var gateEnabled = false
    var gateThresholdDb = -42f
    private var gateEnv = 0f
    private var gateGain = 1f

    // Compressor
    var compEnabled = true
    var compThresholdDb = -18f
    var compRatio = 4f
    private var compEnv = 0f

    // Console Drive (Airwindows-inspired soft-saturation)
    var driveEnabled = false
    var driveAmount = 1.8f

    // Lo-Fi Decimate / Bitcrush
    var crushEnabled = false
    var crushAmount = 0.35f
    private var crushCounter = 0f
    private var crushHoldL = 0f
    private var crushHoldR = 0f

    // Stereo Chorus / Ensemble
    var chorusEnabled = false
    var chorusMix = 0.32f
    var chorusRateHz = 0.65f
    private val chorusSize = 4096
    private val chorusMask = chorusSize - 1
    private val chorusBufL = FloatArray(chorusSize)
    private val chorusBufR = FloatArray(chorusSize)
    private var chorusWritePos = 0
    private var chorusPhaseL = 0.0
    private var chorusPhaseR = 0.25

    // DUB Tape Echo
    var tapeEnabled = true
    var tapeDivision = 0.75f
    var tapeFeedback = 0.55f
    var tapeToneHz = 2500f
    var tapeWowDepth = 0.0020f
    var tapeFlutterDepth = 0.0005f
    var tapeMix = 0.30f

    private val maxDelayFrames = maxSampleRate * 2 // 2 seconds max
    private val delayL = FloatArray(maxDelayFrames)
    private val delayR = FloatArray(maxDelayFrames)
    private var delayWritePos = 0
    private var wowPhase = 0.0
    private var flutterPhase = 0.0
    private val toneFilterL = ZdfSvfFilter()
    private val toneFilterR = ZdfSvfFilter()

    // Algorithmic Stereo Reverb (4 comb + 2 allpass per channel)
    var reverbEnabled = true
    var reverbMix = 0.28f
    var reverbDamping = 0.45f

    private val combLengthsL = intArrayOf(1116, 1188, 1277, 1356)
    private val combLengthsR = intArrayOf(1139, 1211, 1300, 1379)
    private val allpassLengthsL = intArrayOf(556, 441)
    private val allpassLengthsR = intArrayOf(579, 464)

    private val combsL = Array(4) { i -> FloatArray(combLengthsL[i] * 2) }
    private val combsR = Array(4) { i -> FloatArray(combLengthsR[i] * 2) }
    private val combIdxL = IntArray(4)
    private val combIdxR = IntArray(4)
    private val combFilterL = FloatArray(4)
    private val combFilterR = FloatArray(4)

    private val allpassL = Array(2) { i -> FloatArray(allpassLengthsL[i] * 2) }
    private val allpassR = Array(2) { i -> FloatArray(allpassLengthsR[i] * 2) }
    private val apIdxL = IntArray(2)
    private val apIdxR = IntArray(2)

    var masterLevel = 0.80f

    fun processBlock(
        bufL: FloatArray,
        bufR: FloatArray,
        frameCount: Int,
        sampleRate: Int,
        bpm: Float
    ) {
        val invSr = 1.0 / sampleRate.toDouble()

        // 1. True Noise Gate (bypassed when disabled)
        if (gateEnabled) {
            val threshLin = 10f.pow(gateThresholdDb / 20f)
            val closeThresh = threshLin * 0.7f
            val envAtk = exp(-1.0 / (0.002 * sampleRate)).toFloat()
            val envRel = exp(-1.0 / (0.080 * sampleRate)).toFloat()
            val gainAtk = 0.015f
            val gainRel = 0.002f
            for (i in 0 until frameCount) {
                val peak = max(abs(bufL[i]), abs(bufR[i]))
                gateEnv = if (peak > gateEnv) envAtk * gateEnv + (1f - envAtk) * peak else envRel * gateEnv + (1f - envRel) * peak
                val target = if (gateEnv >= threshLin) 1f else if (gateEnv <= closeThresh) 0f else gateGain
                gateGain += (target - gateGain) * if (target > gateGain) gainAtk else gainRel
                bufL[i] *= gateGain
                bufR[i] *= gateGain
            }
        }

        // 2. Bus Compressor
        if (compEnabled) {
            val threshLin = 10f.pow(compThresholdDb / 20f)
            val slope = 1f - (1f / max(1f, compRatio))
            val atk = exp(-1.0 / (0.005 * sampleRate)).toFloat()
            val rel = exp(-1.0 / (0.090 * sampleRate)).toFloat()
            for (i in 0 until frameCount) {
                val peak = max(abs(bufL[i]), abs(bufR[i]))
                compEnv = if (peak > compEnv) atk * compEnv + (1f - atk) * peak else rel * compEnv + (1f - rel) * peak
                val gain = if (compEnv > threshLin && compEnv > 1e-6f) {
                    (threshLin / compEnv).pow(slope)
                } else 1f
                bufL[i] *= gain
                bufR[i] *= gain
            }
        }

        // 2b. Console Drive (warm soft-sine/tanh harmonic saturation)
        if (driveEnabled && driveAmount > 1.01f) {
            val d = DspMath.clamp(driveAmount, 1f, 6f)
            val compGain = 1f / (1f + (d - 1f) * 0.28f)
            for (i in 0 until frameCount) {
                bufL[i] = DspMath.fastTanh(bufL[i] * d) * compGain
                bufR[i] = DspMath.fastTanh(bufR[i] * d) * compGain
            }
        }

        // 2c. Lo-Fi Decimate & Bitcrusher (zero-alloc sample-hold + bit quantization)
        if (crushEnabled && crushAmount > 0.02f) {
            val amt = DspMath.clamp(crushAmount, 0f, 1f)
            val stepHold = 1f + amt * 14f // up to ~15x downsampling
            val levels = 2f.pow(12f - amt * 8.5f) // 12-bit down to ~3.5-bit
            val invLevels = 1f / levels
            for (i in 0 until frameCount) {
                crushCounter += 1f
                if (crushCounter >= stepHold) {
                    crushCounter -= stepHold
                    crushHoldL = (bufL[i] * levels).toInt().toFloat() * invLevels
                    crushHoldR = (bufR[i] * levels).toInt().toFloat() * invLevels
                }
                bufL[i] = crushHoldL
                bufR[i] = crushHoldR
            }
        }

        // 2d. Stereo Chorus / Ensemble (quadrature dual-tap modulated delay)
        if (chorusEnabled && chorusMix > 0.005f) {
            val lfoInc = DspMath.clamp(chorusRateHz, 0.1f, 5.0f).toDouble() * invSr
            val baseDelay = 0.012f * sampleRate
            val depth = 0.0045f * sampleRate
            val wet = DspMath.clamp(chorusMix, 0f, 1f)
            val dry = 1f - wet * 0.45f
            for (i in 0 until frameCount) {
                chorusPhaseL += lfoInc; if (chorusPhaseL >= 1.0) chorusPhaseL -= 1.0
                chorusPhaseR += lfoInc; if (chorusPhaseR >= 1.0) chorusPhaseR -= 1.0

                val inL = bufL[i]
                val inR = bufR[i]
                chorusBufL[chorusWritePos] = inL
                chorusBufR[chorusWritePos] = inR

                val dL = baseDelay + sin(DspMath.TWO_PI_D * chorusPhaseL).toFloat() * depth
                val dR = baseDelay + sin(DspMath.TWO_PI_D * chorusPhaseR).toFloat() * depth

                val rPosL = (chorusWritePos - dL.toInt()) and chorusMask
                val rPosR = (chorusWritePos - dR.toInt()) and chorusMask

                bufL[i] = inL * dry + chorusBufL[rPosL] * wet * 0.65f
                bufR[i] = inR * dry + chorusBufR[rPosR] * wet * 0.65f
                chorusWritePos = (chorusWritePos + 1) and chorusMask
            }
        }

        // 3. DUB Tape Echo (Fractional Cubic Delay + 0.7Hz Wow + 6.3Hz Flutter + Tone + Tape Saturation)
        if (tapeEnabled && tapeMix > 0.001f) {
            toneFilterL.setParams(tapeToneHz, 0.75f, sampleRate)
            toneFilterR.setParams(tapeToneHz, 0.75f, sampleRate)
            val baseDelaySec = DspMath.clamp((60f / max(40f, bpm)) * tapeDivision, 0.04f, 1.85f)
            val wowInc = 0.7 * invSr
            val flutterInc = 6.3 * invSr
            val fb = DspMath.clamp(tapeFeedback, 0f, 0.96f)
            val dry = 1f - tapeMix
            val wet = tapeMix

            for (i in 0 until frameCount) {
                wowPhase += wowInc; if (wowPhase >= 1.0) wowPhase -= 1.0
                flutterPhase += flutterInc; if (flutterPhase >= 1.0) flutterPhase -= 1.0

                val modSec = sin(DspMath.TWO_PI_D * wowPhase).toFloat() * tapeWowDepth +
                    sin(DspMath.TWO_PI_D * flutterPhase).toFloat() * tapeFlutterDepth
                val delaySamples = DspMath.clamp((baseDelaySec + modSec) * sampleRate, 4f, (maxDelayFrames - 4).toFloat())

                var readPos = delayWritePos - delaySamples
                if (readPos < 0f) readPos += maxDelayFrames
                val idx1 = readPos.toInt() % maxDelayFrames
                val idx0 = (idx1 - 1 + maxDelayFrames) % maxDelayFrames
                val idx2 = (idx1 + 1) % maxDelayFrames
                val idx3 = (idx1 + 2) % maxDelayFrames
                val mu = readPos - readPos.toInt()

                val tapL = DspMath.hermite4(delayL[idx0], delayL[idx1], delayL[idx2], delayL[idx3], mu)
                val tapR = DspMath.hermite4(delayR[idx0], delayR[idx1], delayR[idx2], delayR[idx3], mu)

                val tonedL = toneFilterL.processLowPass(tapL)
                val tonedR = toneFilterR.processLowPass(tapR)

                val inL = bufL[i]
                val inR = bufR[i]

                delayL[delayWritePos] = DspMath.fastTanh(inL + tonedL * fb)
                delayR[delayWritePos] = DspMath.fastTanh(inR + tonedR * fb)
                delayWritePos = (delayWritePos + 1) % maxDelayFrames

                bufL[i] = inL * dry + tonedL * wet
                bufR[i] = inR * dry + tonedR * wet
            }
        }

        // 4. Algorithmic Stereo Reverb (Freeverb/Schroeder)
        if (reverbEnabled && reverbMix > 0.001f) {
            val roomFb = 0.84f
            val damp1 = reverbDamping
            val damp2 = 1f - damp1
            val wet = reverbMix * 0.32f
            val dry = 1f - reverbMix * 0.25f

            for (i in 0 until frameCount) {
                val inMono = (bufL[i] + bufR[i]) * 0.5f
                var outL = 0f
                var outR = 0f

                for (c in 0 until 4) {
                    val bufLc = combsL[c]
                    val idxL = combIdxL[c]
                    val yL = bufLc[idxL]
                    combFilterL[c] = yL * damp2 + combFilterL[c] * damp1
                    bufLc[idxL] = inMono + combFilterL[c] * roomFb
                    combIdxL[c] = (idxL + 1) % combLengthsL[c]
                    outL += yL

                    val bufRc = combsR[c]
                    val idxR = combIdxR[c]
                    val yR = bufRc[idxR]
                    combFilterR[c] = yR * damp2 + combFilterR[c] * damp1
                    bufRc[idxR] = inMono + combFilterR[c] * roomFb
                    combIdxR[c] = (idxR + 1) % combLengthsR[c]
                    outR += yR
                }

                for (a in 0 until 2) {
                    val apBufL = allpassL[a]
                    val idxL = apIdxL[a]
                    val bufOutL = apBufL[idxL]
                    val yL = -outL + bufOutL
                    apBufL[idxL] = outL + bufOutL * 0.5f
                    apIdxL[a] = (idxL + 1) % allpassLengthsL[a]
                    outL = yL

                    val apBufR = allpassR[a]
                    val idxR = apIdxR[a]
                    val bufOutR = apBufR[idxR]
                    val yR = -outR + bufOutR
                    apBufR[idxR] = outR + bufOutR * 0.5f
                    apIdxR[a] = (idxR + 1) % allpassLengthsR[a]
                    outR = yR
                }

                bufL[i] = bufL[i] * dry + outL * wet
                bufR[i] = bufR[i] * dry + outR * wet
            }
        }

        // 5. Master Gain + Safety Soft Limiter (prevent digital clipping)
        val m = masterLevel
        for (i in 0 until frameCount) {
            bufL[i] = DspMath.fastTanh(bufL[i] * m) * 0.96f
            bufR[i] = DspMath.fastTanh(bufR[i] * m) * 0.96f
        }
    }
}
