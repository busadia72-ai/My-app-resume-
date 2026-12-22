package com.example.audio.engine

import com.example.audio.core.DspMath
import com.example.audio.core.VoiceEnvelope
import com.example.audio.core.ZdfSvfFilter
import com.example.audio.sf2.Sf2Preset
import com.example.audio.sf2.Sf2Zone
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Shared parameter snapshot for melodic/sampler engines.
 * Modified via lock-free commands on the audio thread only.
 */
class EngineParamsState {
    // MPE Poly
    var mpeWaveform = 0 // 0=saw, 1=tri, 2=sine, 3=square, 4=pluck(KS), 5=fold(WestCoast), 6=supersaw
    var mpeModRatio = 2.0f
    var mpeModIndex = 40f
    var mpeCutoff = 2400f
    var mpeResonance = 2.0f
    var mpeAttack = 0.015f
    var mpeRelease = 0.45f
    var mpeLevel = 0.70f

    // SF2
    var sf2Cutoff = 12000f
    var sf2Resonance = 0.8f
    var sf2AttackScale = 1.0f
    var sf2ReleaseScale = 1.0f
    var sf2Level = 0.85f
    var sf2LayerEnabled = false
    var sf2LayerMix = 0.5f

    // AuraFM
    var auraFmRatio = 2.0f
    var auraFmIndex = 50f
    var auraFmLevel = 0.45f

    // FM6
    var fm6ModIndex = 3.0f
    var fm6Level = 0.55f

    // Drone
    var droneCutoff = 900f
    var droneResonance = 2.2f
    var droneDetune = 0.45f
    var droneLevel = 0.55f

    // Ambient
    var ambientSpace = 0.70f
    var ambientLevel = 0.45f

    // Wavetable
    var wtPosition = 0.5f
    var wtAttack = 0.01f
    var wtRelease = 0.40f
    var wtLevel = 0.75f

    // Kronos MOD-7 (VPM/FM + Waveshaping)
    var mod7Ratio = 2.0f
    var mod7Index = 1.8f
    var mod7Feedback = 0.25f
    var mod7Shape = 0.35f
    var mod7Level = 0.70f

    // Kronos AL-1 (Analog Subtractive)
    var al1Cutoff = 2000f
    var al1Resonance = 2.2f
    var al1Drift = 0.30f
    var al1SubMix = 0.35f
    var al1Level = 0.72f

    // Kronos STR-1 (Physical Plucked String)
    var str1Damping = 0.65f
    var str1PickPos = 0.28f
    var str1Body = 0.45f
    var str1Level = 0.78f

    // Kronos CX-3 (Tonewheel Organ + Rotary)
    var cx3Sub16 = 0.55f
    var cx3Fund8 = 0.85f
    var cx3Harm = 0.50f
    var cx3RotaryRate = 1.2f
    var cx3Drive = 0.30f
    var cx3Level = 0.72f

    // Kronos EP-1 (Hybrid MDS Electric Piano)
    var ep1Tine = 0.55f
    var ep1Bark = 0.32f
    var ep1Noise = 0.25f
    var ep1Tremolo = 0.35f
    var ep1Level = 0.78f

    // Multi-Engine Combi Layer (mix SF2 + Kronos or any 2 engines)
    var combiLayerEngineOrdinal = -1
    var combiLayerMix = 0.45f
}

/**
 * Pre-allocated wavetable bank holding up to 256 single-cycle FloatArray frames
 * with 5 built-in open-source-inspired morphing banks.
 */
class WavetableBank {
    @Volatile
    var frames: Array<FloatArray> = generateFrames(WavetableBankPreset.CLASSIC)
        private set

    @Volatile
    var currentPreset: WavetableBankPreset = WavetableBankPreset.CLASSIC
        private set

    fun setFrames(newFrames: Array<FloatArray>) {
        if (newFrames.isNotEmpty()) {
            frames = newFrames
        }
    }

    fun loadPreset(preset: WavetableBankPreset) {
        currentPreset = preset
        frames = generateFrames(preset)
    }

    fun previewWaveform(position: Float = 0.5f): FloatArray {
        val f = frames
        if (f.isEmpty()) return FloatArray(128)
        val idx = (DspMath.clamp(position, 0f, 1f) * (f.size - 1)).toInt().coerceIn(0, f.size - 1)
        return f[idx].copyOf()
    }

    private fun generateFrames(preset: WavetableBankPreset): Array<FloatArray> {
        val count = 16
        val size = 128
        return Array(count) { f ->
            val morph = f.toFloat() / (count - 1)
            val arr = FloatArray(size) { i ->
                val ph = i.toFloat() / size
                val ang = 2.0 * PI * ph
                when (preset) {
                    WavetableBankPreset.CLASSIC -> {
                        val sine = sin(ang).toFloat()
                        val saw = 1f - 2f * ph
                        val harmonic = (0.5f * sin(2.0 * ang) + 0.3f * sin(3.0 * ang)).toFloat()
                        sine * (1f - morph) + (saw * 0.6f + harmonic * 0.4f) * morph
                    }
                    WavetableBankPreset.WAVEFOLD -> {
                        // West-Coast Buchla/DaisySP inspired trigonometric wavefolder sweep
                        val drive = 1.0f + morph * 5.2f
                        val tri = 1f - 4f * kotlin.math.abs(ph - 0.5f)
                        val folded = sin(tri * drive * (PI.toFloat() * 0.65f))
                        val sym = sin(ang).toFloat() * 0.25f * (1f - morph)
                        DspMath.fastTanh((folded + sym) * 1.15f)
                    }
                    WavetableBankPreset.FORMANT -> {
                        // Smooth A -> E -> I -> O -> U vowel formant morph
                        val f1 = 2f + morph * 4f
                        val f2 = 6f - morph * 3f
                        val f3 = 9f + sin(morph * PI).toFloat() * 4f
                        val carrier = (sin(ang) * 0.55 +
                            sin(ang * f1.toInt().coerceAtLeast(2)) * 0.35 +
                            sin(ang * f2.toInt().coerceAtLeast(3)) * 0.25 +
                            sin(ang * f3.toInt().coerceAtLeast(5)) * 0.14).toFloat()
                        DspMath.fastTanh(carrier * 0.9f)
                    }
                    WavetableBankPreset.CHORD -> {
                        // Morph from pure root -> power 5th -> minor triad -> minor 7th
                        val root = sin(ang).toFloat()
                        val fifth = sin(ang * 1.5).toFloat() * (morph * 1.1f).coerceIn(0f, 1f)
                        val min3 = sin(ang * 1.2).toFloat() * ((morph - 0.25f) * 1.4f).coerceIn(0f, 1f)
                        val sev = sin(ang * 1.8).toFloat() * ((morph - 0.55f) * 1.8f).coerceIn(0f, 1f)
                        (root + fifth * 0.65f + min3 * 0.55f + sev * 0.45f) * 0.48f
                    }
                    WavetableBankPreset.PLUCK_BELL -> {
                        // Inharmonic FM bell -> damped warm harmonic tone
                        val idx = 0.4f + morph * 4.5f
                        val mod = sin(ang * 2.0 + sin(ang * 3.0) * (morph * 1.6)).toFloat()
                        val bell = sin(ang + mod * idx * 0.55f).toFloat()
                        val body = sin(ang).toFloat() * 0.4f
                        (bell * 0.72f + body) * 0.85f
                    }
                }
            }
            // Peak normalize each frame safely
            var peak = 0.001f
            for (i in 0 until size) {
                val a = kotlin.math.abs(arr[i])
                if (a > peak) peak = a
            }
            val norm = 0.92f / peak
            for (i in 0 until size) arr[i] *= norm
            arr
        }
    }
}

/**
 * Single pre-allocated polyphonic voice capable of rendering any melodic/sampler engine
 * with zero heap allocations on the audio thread.
 */
class PolyVoice {
    var active = false
    var engineId = EngineId.MPE_POLY
    var channel = 2
    var baseMidi = 60f
    var velocity = 0.85f
    var triggerOrder = 0L

    // MPE expression
    var bendSemitones = 0f
    var timbre = 0.5f
    var pressure = 0.8f

    // Oscillator phases (Float64 to prevent phase drift over long sustains)
    var phase1 = 0.0
    var phase2 = 0.0
    var phase3 = 0.0
    var phase4 = 0.0
    var phase5 = 0.0
    var phase6 = 0.0

    // Snapshot params
    var waveform = 0
    var modRatio = 2f
    var modIndex = 40f
    var baseCutoff = 2400f
    var resonance = 2f
    var attackSec = 0.015f
    var releaseSec = 0.45f
    var gainScale = 0.35f
    var panLeft = 0.707f
    var panRight = 0.707f

    // SF2 state
    var sf2Zone: Sf2Zone? = null
    var samplePos = 0.0
    var sampleInc = 1.0

    // Pre-allocated Karplus-Strong plucked string delay line (zero heap alloc on audio thread)
    val ksBuf = FloatArray(1024)
    var ksPos = 0
    var ksLen = 256
    var ksPrev = 0f
    var ksInit = false
    var ksSeed = 0x51A7C0DE
    var voiceAgeSamples = 0L

    val env = VoiceEnvelope()
    val filter = ZdfSvfFilter()
    val filter2 = ZdfSvfFilter()

    fun isIdle(): Boolean = !active && env.stage == VoiceEnvelope.Stage.IDLE

    fun resetPhases() {
        phase1 = 0.0; phase2 = 0.0; phase3 = 0.0
        phase4 = 0.0; phase5 = 0.0; phase6 = 0.0
        samplePos = 0.0
        ksPos = 0
        ksPrev = 0f
        ksInit = false
        voiceAgeSamples = 0L
        filter.reset()
        filter2.reset()
    }

    fun initKarplusStrong(freq: Float, sampleRate: Int, brightness: Float) {
        val len = (sampleRate.toFloat() / max(48f, freq)).toInt().coerceIn(8, ksBuf.size - 1)
        ksLen = len
        ksPos = 0
        ksPrev = 0f
        ksInit = true
        val lpAlpha = DspMath.clamp(0.18f + brightness * 0.75f, 0.15f, 0.95f)
        var prev = 0f
        for (i in 0 until len) {
            ksSeed = ksSeed * 1664525 + 1013904223
            val noise = (((ksSeed ushr 16) and 0xFFFF) / 32768f) - 1f
            prev += (noise - prev) * lpAlpha
            ksBuf[i] = prev
        }
    }
}

/**
 * Pre-allocated 24-voice polyphonic pool with smart voice stealing and 3ms click-free fade.
 */
class VoicePool(
    val maxVoices: Int = 24,
    val wavetableBank: WavetableBank = WavetableBank()
) {
    private val voices = Array(maxVoices) { PolyVoice() }
    private var orderCounter = 0L
    var stealCount = 0L
        private set

    fun activeCount(): Int {
        var c = 0
        for (i in 0 until maxVoices) {
            if (voices[i].env.stage != VoiceEnvelope.Stage.IDLE) c++
        }
        return c
    }

    fun noteOn(
        engineId: EngineId,
        midi: Float,
        velocity: Float,
        channel: Int,
        params: EngineParamsState,
        sampleRate: Int,
        sf2PresetA: Sf2Preset?,
        sf2PresetB: Sf2Preset?
    ) {
        if (engineId == EngineId.SF2) {
            if (sf2PresetA != null) {
                triggerSf2Preset(sf2PresetA, midi, velocity, channel, params, sampleRate, 1f)
            }
            if (params.sf2LayerEnabled && sf2PresetB != null && sf2PresetB !== sf2PresetA) {
                triggerSf2Preset(sf2PresetB, midi, velocity, channel, params, sampleRate, params.sf2LayerMix)
            }
            return
        }

        val voice = allocateVoice()
        val velClamped = DspMath.clamp(velocity, 0.05f, 1f)
        val setup = {
            voice.resetPhases()
            voice.active = true
            voice.engineId = engineId
            voice.channel = channel
            voice.baseMidi = midi
            voice.velocity = velClamped
            voice.bendSemitones = 0f
            voice.timbre = 0.5f
            voice.pressure = velClamped
            voice.triggerOrder = ++orderCounter
            voice.panLeft = 0.707f
            voice.panRight = 0.707f
            voice.sf2Zone = null

            when (engineId) {
                EngineId.MPE_POLY -> {
                    voice.waveform = params.mpeWaveform
                    voice.modRatio = params.mpeModRatio
                    voice.modIndex = params.mpeModIndex
                    voice.baseCutoff = params.mpeCutoff
                    voice.resonance = params.mpeResonance
                    voice.attackSec = params.mpeAttack
                    voice.releaseSec = params.mpeRelease
                    voice.gainScale = params.mpeLevel * 0.32f
                }
                EngineId.AURA_FM -> {
                    voice.modRatio = params.auraFmRatio
                    voice.modIndex = params.auraFmIndex
                    voice.baseCutoff = 8500f
                    voice.resonance = 1.1f
                    voice.attackSec = 0.012f
                    voice.releaseSec = 0.45f
                    voice.gainScale = params.auraFmLevel * 0.38f
                }
                EngineId.FM6 -> {
                    voice.modIndex = params.fm6ModIndex
                    voice.baseCutoff = 11000f
                    voice.resonance = 0.8f
                    voice.attackSec = 0.008f
                    voice.releaseSec = 0.55f
                    voice.gainScale = params.fm6Level * 0.30f
                }
                EngineId.DRONE -> {
                    voice.baseCutoff = params.droneCutoff
                    voice.resonance = params.droneResonance
                    voice.modIndex = params.droneDetune
                    voice.attackSec = 0.08f
                    voice.releaseSec = 0.80f
                    voice.gainScale = params.droneLevel * 0.28f
                }
                EngineId.AMBIENT -> {
                    voice.baseCutoff = 4200f
                    voice.resonance = 0.9f
                    voice.attackSec = 0.18f
                    voice.releaseSec = 1.10f
                    voice.gainScale = params.ambientLevel * 0.36f
                }
                EngineId.WAVETABLE -> {
                    voice.baseCutoff = 9500f
                    voice.resonance = 1.0f
                    voice.attackSec = params.wtAttack
                    voice.releaseSec = params.wtRelease
                    voice.gainScale = params.wtLevel * 0.35f
                }
                EngineId.MOD7 -> {
                    voice.baseCutoff = 9000f
                    voice.resonance = 1.1f
                    voice.attackSec = 0.006f
                    voice.releaseSec = 0.65f
                    voice.gainScale = params.mod7Level * 0.34f
                }
                EngineId.AL1 -> {
                    voice.baseCutoff = params.al1Cutoff
                    voice.resonance = params.al1Resonance
                    voice.attackSec = 0.012f
                    voice.releaseSec = 0.50f
                    voice.gainScale = params.al1Level * 0.34f
                }
                EngineId.STR1 -> {
                    voice.baseCutoff = 7200f
                    voice.resonance = 1.5f
                    voice.attackSec = 0.002f
                    voice.releaseSec = 1.25f
                    voice.gainScale = params.str1Level * 0.42f
                }
                EngineId.CX3 -> {
                    voice.baseCutoff = 8500f
                    voice.resonance = 0.8f
                    voice.attackSec = 0.004f
                    voice.releaseSec = 0.14f
                    voice.gainScale = params.cx3Level * 0.30f
                }
                EngineId.EP1 -> {
                    voice.baseCutoff = 6800f
                    voice.resonance = 0.9f
                    voice.attackSec = 0.004f
                    voice.releaseSec = 0.85f
                    voice.gainScale = params.ep1Level * 0.36f
                }
                else -> {}
            }
        }

        if (voice.isIdle()) {
            setup()
            voice.env.trigger(voice.attackSec, 0.25f, 0.85f, voice.releaseSec, sampleRate)
        } else {
            val atk = when (engineId) {
                EngineId.AMBIENT -> 0.18f
                EngineId.DRONE -> 0.08f
                EngineId.WAVETABLE -> params.wtAttack
                EngineId.CX3, EngineId.EP1 -> 0.004f
                EngineId.STR1 -> 0.002f
                else -> params.mpeAttack
            }
            val rel = when (engineId) {
                EngineId.AMBIENT -> 1.10f
                EngineId.DRONE -> 0.80f
                EngineId.WAVETABLE -> params.wtRelease
                EngineId.CX3 -> 0.14f
                EngineId.EP1 -> 0.85f
                EngineId.STR1 -> 1.25f
                else -> params.mpeRelease
            }
            voice.env.startStealFade(atk, 0.25f, 0.85f, rel, sampleRate, setup)
        }
    }

    private fun triggerSf2Preset(
        preset: Sf2Preset,
        midi: Float,
        velocity: Float,
        channel: Int,
        params: EngineParamsState,
        sampleRate: Int,
        layerGain: Float
    ) {
        val mKey = midi.toInt().coerceIn(0, 127)
        val velMidi = (velocity * 127f).toInt().coerceIn(1, 127)
        var bestZone: Sf2Zone? = null
        for (z in preset.zones) {
            if (mKey in z.keyLo..z.keyHi && velMidi in z.velLo..z.velHi) {
                bestZone = z
                break
            }
        }
        if (bestZone == null) {
            for (z in preset.zones) {
                if (mKey in z.keyLo..z.keyHi) {
                    bestZone = z
                    break
                }
            }
        }
        val zone = bestZone ?: preset.zones.firstOrNull() ?: return
        val voice = allocateVoice()
        val velClamped = DspMath.clamp(velocity, 0.06f, 1f)
        val atk = max(0.002f, zone.attackSec * params.sf2AttackScale)
        val rel = max(0.04f, zone.releaseSec * params.sf2ReleaseScale)

        val setup = {
            voice.resetPhases()
            voice.active = true
            voice.engineId = EngineId.SF2
            voice.channel = channel
            voice.baseMidi = midi
            voice.velocity = velClamped
            voice.bendSemitones = 0f
            voice.timbre = 0.5f
            voice.pressure = velClamped
            voice.triggerOrder = ++orderCounter
            voice.sf2Zone = zone
            voice.samplePos = zone.start.toDouble()
            voice.baseCutoff = min(params.sf2Cutoff, zone.filterFc)
            voice.resonance = params.sf2Resonance
            voice.attackSec = atk
            voice.releaseSec = rel
            voice.gainScale = params.sf2Level * layerGain * 0.52f
            val pAngle = (zone.pan + 1f) * 0.25f * PI.toFloat()
            voice.panLeft = cos(pAngle)
            voice.panRight = sin(pAngle)
        }

        if (voice.isIdle()) {
            setup()
            voice.env.trigger(atk, zone.decaySec, zone.sustainLevel, rel, sampleRate)
        } else {
            voice.env.startStealFade(atk, zone.decaySec, zone.sustainLevel, rel, sampleRate, setup)
        }
    }

    fun noteOff(engineId: EngineId?, midi: Float, channel: Int, sampleRate: Int) {
        for (i in 0 until maxVoices) {
            val v = voices[i]
            if (!v.active) continue
            if (engineId != null && v.engineId != engineId) continue
            val match = if (channel >= 0) v.channel == channel else kotlin.math.abs(v.baseMidi - midi) < 0.05f
            if (match) {
                v.active = false
                v.env.release(v.releaseSec, sampleRate)
            }
        }
    }

    fun updateMpe(channel: Int, bendSemitones: Float, timbre: Float, pressure: Float) {
        for (i in 0 until maxVoices) {
            val v = voices[i]
            if (!v.active || v.channel != channel) continue
            v.bendSemitones = bendSemitones
            v.timbre = DspMath.clamp(timbre, 0f, 1f)
            v.pressure = DspMath.clamp(pressure, 0.05f, 1f)
        }
    }

    fun panic(engineId: EngineId? = null) {
        for (i in 0 until maxVoices) {
            val v = voices[i]
            if (engineId == null || v.engineId == engineId) {
                v.active = false
                v.env.forceKill()
            }
        }
    }

    private fun allocateVoice(): PolyVoice {
        // 1. Completely idle voice
        for (i in 0 until maxVoices) {
            if (voices[i].isIdle()) return voices[i]
        }
        stealCount++
        // 2. Oldest releasing voice with lowest level
        var bestIdx = -1
        var bestScore = Float.MAX_VALUE
        for (i in 0 until maxVoices) {
            val v = voices[i]
            if (v.env.stage == VoiceEnvelope.Stage.RELEASE) {
                val score = v.env.level
                if (score < bestScore) {
                    bestScore = score
                    bestIdx = i
                }
            }
        }
        if (bestIdx >= 0) return voices[bestIdx]
        // 3. Oldest active voice
        var oldestIdx = 0
        var oldestOrder = Long.MAX_VALUE
        for (i in 0 until maxVoices) {
            if (voices[i].triggerOrder < oldestOrder) {
                oldestOrder = voices[i].triggerOrder
                oldestIdx = i
            }
        }
        return voices[oldestIdx]
    }

    /**
     * Renders all active voices into pre-allocated stereo buffers.
     * ZERO allocations inside this hot loop.
     */
    fun renderVoices(outL: FloatArray, outR: FloatArray, frameCount: Int, sampleRate: Int, params: EngineParamsState) {
        val invSr = 1.0 / sampleRate.toDouble()
        val wtFrames = wavetableBank.frames
        val wtCount = wtFrames.size

        for (vi in 0 until maxVoices) {
            val v = voices[vi]
            if (v.env.stage == VoiceEnvelope.Stage.IDLE) continue

            val noteMidi = v.baseMidi + v.bendSemitones
            val freq = DspMath.midiToFreq(noteMidi)
            val exprAmp = v.velocity * (0.25f + 0.75f * v.pressure) * v.gainScale

            when (v.engineId) {
                EngineId.MPE_POLY -> {
                    val dynCutoff = v.baseCutoff * (0.22f + v.timbre * 2.3f)
                    v.filter.setParams(dynCutoff, v.resonance, sampleRate)
                    val wave = params.mpeWaveform

                    if (wave == 4) {
                        // Karplus-Strong physical plucked string (inspired by Plaits/Rings)
                        if (!v.ksInit) {
                            v.initKarplusStrong(freq.toFloat(), sampleRate, v.timbre)
                        }
                        val damping = DspMath.clamp(0.986f + v.timbre * 0.011f, 0.982f, 0.9975f)
                        val ksLen = v.ksLen
                        val ksBuf = v.ksBuf
                        for (s in 0 until frameCount) {
                            val envVal = v.env.nextSample()
                            if (envVal == 0f && v.env.stage == VoiceEnvelope.Stage.IDLE) {
                                v.active = false
                                break
                            }
                            val p = v.ksPos
                            val cur = ksBuf[p]
                            val avg = 0.5f * (cur + v.ksPrev) * damping
                            v.ksPrev = cur
                            ksBuf[p] = avg
                            val nextP = p + 1
                            v.ksPos = if (nextP >= ksLen) 0 else nextP

                            val filtered = v.filter.processLowPass(cur * 1.45f) * envVal * exprAmp
                            outL[s] += filtered
                            outR[s] += filtered
                        }
                    } else if (wave == 6) {
                        // 3-detuned-saw SuperSaw unison with gentle stereo spread (Surge-inspired)
                        val spread = 0.0085 + v.timbre * 0.016
                        val inc1 = freq * invSr
                        val inc2 = freq * (1.0 + spread) * invSr
                        val inc3 = freq * (1.0 - spread) * invSr
                        for (s in 0 until frameCount) {
                            val envVal = v.env.nextSample()
                            if (envVal == 0f && v.env.stage == VoiceEnvelope.Stage.IDLE) {
                                v.active = false
                                break
                            }
                            v.phase1 += inc1; if (v.phase1 >= 1.0) v.phase1 -= 1.0
                            v.phase2 += inc2; if (v.phase2 >= 1.0) v.phase2 -= 1.0
                            v.phase3 += inc3; if (v.phase3 >= 1.0) v.phase3 -= 1.0
                            val s1 = 1f - 2f * v.phase1.toFloat()
                            val s2 = 1f - 2f * v.phase2.toFloat()
                            val s3 = 1f - 2f * v.phase3.toFloat()
                            val mono = (s1 * 0.44f + (s2 + s3) * 0.28f)
                            val filtered = v.filter.processLowPass(mono) * envVal * exprAmp
                            val side = (s2 - s3) * 0.16f * envVal * exprAmp
                            outL[s] += filtered + side
                            outR[s] += filtered - side
                        }
                    } else {
                        val inc1 = freq * invSr
                        val inc2 = (freq * params.mpeModRatio) * invSr
                        val modDepth = (params.mpeModIndex * (0.25f + v.timbre * 2.0f)) * invSr
                        val foldGain = 1.1f + (params.mpeModIndex / 32f) * (0.5f + v.timbre * 1.4f)

                        for (s in 0 until frameCount) {
                            val envVal = v.env.nextSample()
                            if (envVal == 0f && v.env.stage == VoiceEnvelope.Stage.IDLE) {
                                v.active = false
                                break
                            }
                            val mod = sin(DspMath.TWO_PI_D * v.phase2) * modDepth
                            v.phase2 += inc2
                            if (v.phase2 >= 1.0) v.phase2 -= 1.0
                            v.phase1 += inc1 + mod
                            v.phase1 -= kotlin.math.floor(v.phase1)

                            val p = v.phase1.toFloat()
                            val raw = when (wave) {
                                0 -> 1f - 2f * p // saw
                                1 -> 1f - 4f * kotlin.math.abs(p - 0.5f) // triangle
                                2 -> sin(DspMath.TWO_PI_D * v.phase1).toFloat() // sine
                                5 -> {
                                    // West-Coast trigonometric wavefolder (DaisySP / Buchla-inspired)
                                    val tri = 1f - 4f * kotlin.math.abs(p - 0.5f)
                                    sin(tri * foldGain * (PI.toFloat() * 0.65f))
                                }
                                else -> if (p < 0.5f) 0.75f else -0.75f // square
                            }
                            val sample = v.filter.processLowPass(raw) * envVal * exprAmp
                            outL[s] += sample
                            outR[s] += sample
                        }
                    }
                }

                EngineId.SF2 -> {
                    val zone = v.sf2Zone
                    if (zone == null) {
                        v.env.forceKill()
                        continue
                    }
                    val dynCutoff = DspMath.clamp(v.baseCutoff * (0.28f + v.timbre * 1.8f), 120f, 19000f)
                    v.filter.setParams(dynCutoff, params.sf2Resonance, sampleRate)
                    val cents = ((noteMidi - zone.rootKey) * (zone.scaleTuning / 100f)) + zone.coarseTune + (zone.fineTune / 100f)
                    val rateRatio = 2.0.pow(cents.toDouble() / 12.0) * (zone.sampleRate.toDouble() * invSr)
                    val pcm = zone.samples
                    val zStart = zone.start
                    val zEnd = zone.end
                    val hasLoop = zone.hasLoop && zone.loopEnd > zone.loopStart + 64
                    val loopLen = (zone.loopEnd - zone.loopStart).toDouble()
                    val crossfadeLen = min(64, (zone.loopEnd - zone.loopStart) / 4)

                    for (s in 0 until frameCount) {
                        val envVal = v.env.nextSample()
                        if (envVal == 0f && v.env.stage == VoiceEnvelope.Stage.IDLE) {
                            v.active = false
                            break
                        }
                        var pos = v.samplePos
                        if (hasLoop && pos >= zone.loopEnd) {
                            pos = zone.loopStart + ((pos - zone.loopStart) % loopLen)
                            v.samplePos = pos
                        } else if (!hasLoop && pos >= zEnd - 2) {
                            v.active = false
                            v.env.forceKill()
                            break
                        }

                        val idx = pos.toInt().coerceIn(zStart, zEnd - 1)
                        val mu = (pos - idx).toFloat()
                        val i0 = (idx - 1).coerceAtLeast(zStart)
                        val i1 = idx
                        val i2 = (idx + 1).coerceAtMost(zEnd - 1)
                        val i3 = (idx + 2).coerceAtMost(zEnd - 1)

                        var sample = DspMath.hermite4(
                            pcm[i0] / 32768f,
                            pcm[i1] / 32768f,
                            pcm[i2] / 32768f,
                            pcm[i3] / 32768f,
                            mu
                        )

                        // Equal-power loop crossfade near loopEnd to eliminate loop-wrap clicks
                        if (hasLoop && crossfadeLen > 4 && idx >= zone.loopEnd - crossfadeLen) {
                            val distIntoFade = (idx - (zone.loopEnd - crossfadeLen)).toFloat() / crossfadeLen.toFloat()
                            val fadeOut = sqrt(1f - distIntoFade)
                            val fadeIn = sqrt(distIntoFade)
                            val wrapIdx = (zone.loopStart - crossfadeLen + (idx - (zone.loopEnd - crossfadeLen))).coerceIn(zStart, zEnd - 1)
                            val wrapSample = pcm[wrapIdx] / 32768f
                            sample = sample * fadeOut + wrapSample * fadeIn
                        }

                        v.samplePos = pos + rateRatio
                        val outMono = v.filter.processLowPass(sample) * envVal * exprAmp
                        outL[s] += outMono * v.panLeft
                        outR[s] += outMono * v.panRight
                    }
                }

                EngineId.AURA_FM -> {
                    val inc1 = freq * invSr
                    val inc2 = (freq * params.auraFmRatio) * invSr
                    val modDepth = params.auraFmIndex * (0.3f + v.timbre * 1.8f) * invSr
                    for (s in 0 until frameCount) {
                        val envVal = v.env.nextSample()
                        if (envVal == 0f && v.env.stage == VoiceEnvelope.Stage.IDLE) { v.active = false; break }
                        val mod = sin(DspMath.TWO_PI_D * v.phase2) * modDepth
                        v.phase2 += inc2; if (v.phase2 >= 1.0) v.phase2 -= 1.0
                        v.phase1 += inc1 + mod; v.phase1 -= kotlin.math.floor(v.phase1)
                        val outSample = sin(DspMath.TWO_PI_D * v.phase1).toFloat() * envVal * exprAmp
                        outL[s] += outSample
                        outR[s] += outSample
                    }
                }

                EngineId.FM6 -> {
                    val mIdx = params.fm6ModIndex * 0.004 * (0.4 + v.timbre * 1.6)
                    val i1 = freq * invSr; val i2 = freq * 2.0 * invSr; val i3 = freq * 3.0 * invSr
                    val i4 = freq * 4.0 * invSr; val i5 = freq * 0.5 * invSr; val i6 = freq * 1.5 * invSr
                    for (s in 0 until frameCount) {
                        val envVal = v.env.nextSample()
                        if (envVal == 0f && v.env.stage == VoiceEnvelope.Stage.IDLE) { v.active = false; break }
                        v.phase6 += i6; if (v.phase6 >= 1.0) v.phase6 -= 1.0
                        v.phase5 += i5; if (v.phase5 >= 1.0) v.phase5 -= 1.0
                        v.phase4 += i4; if (v.phase4 >= 1.0) v.phase4 -= 1.0
                        val m6 = sin(DspMath.TWO_PI_D * v.phase6) * mIdx
                        val m5 = sin(DspMath.TWO_PI_D * v.phase5) * mIdx
                        val m4 = sin(DspMath.TWO_PI_D * v.phase4) * mIdx
                        v.phase1 += i1 + m6; v.phase1 -= kotlin.math.floor(v.phase1)
                        v.phase2 += i2 + m5; v.phase2 -= kotlin.math.floor(v.phase2)
                        v.phase3 += i3 + m4; v.phase3 -= kotlin.math.floor(v.phase3)
                        val sum = (sin(DspMath.TWO_PI_D * v.phase1) +
                            0.7 * sin(DspMath.TWO_PI_D * v.phase2) +
                            0.5 * sin(DspMath.TWO_PI_D * v.phase3)).toFloat() * 0.45f
                        val outSample = sum * envVal * exprAmp
                        outL[s] += outSample
                        outR[s] += outSample
                    }
                }

                EngineId.DRONE -> {
                    v.filter.setParams(params.droneCutoff * (0.3f + v.timbre * 2.0f), params.droneResonance, sampleRate)
                    val det = params.droneDetune * 0.018
                    val i1 = freq * invSr
                    val i2 = freq * 2.0 * (1.0 + det) * invSr
                    val i3 = freq * 3.0 * (1.0 - det) * invSr
                    val i4 = freq * 4.0 * (1.0 + det * 0.5) * invSr
                    val i5 = freq * 0.5 * invSr
                    for (s in 0 until frameCount) {
                        val envVal = v.env.nextSample()
                        if (envVal == 0f && v.env.stage == VoiceEnvelope.Stage.IDLE) { v.active = false; break }
                        v.phase1 += i1; if (v.phase1 >= 1.0) v.phase1 -= 1.0
                        v.phase2 += i2; if (v.phase2 >= 1.0) v.phase2 -= 1.0
                        v.phase3 += i3; if (v.phase3 >= 1.0) v.phase3 -= 1.0
                        v.phase4 += i4; if (v.phase4 >= 1.0) v.phase4 -= 1.0
                        v.phase5 += i5; if (v.phase5 >= 1.0) v.phase5 -= 1.0
                        val sawMix = (1f - 2f * v.phase1.toFloat()) * 0.35f +
                            (1f - 2f * v.phase2.toFloat()) * 0.22f +
                            (1f - 2f * v.phase3.toFloat()) * 0.16f +
                            (1f - 2f * v.phase4.toFloat()) * 0.12f +
                            sin(DspMath.TWO_PI_D * v.phase5).toFloat() * 0.30f
                        val outSample = v.filter.processLowPass(sawMix) * envVal * exprAmp
                        outL[s] += outSample
                        outR[s] += outSample
                    }
                }

                EngineId.AMBIENT -> {
                    val i1 = freq * invSr
                    val i2 = freq * 1.003 * invSr
                    val i3 = freq * 0.997 * invSr
                    for (s in 0 until frameCount) {
                        val envVal = v.env.nextSample()
                        if (envVal == 0f && v.env.stage == VoiceEnvelope.Stage.IDLE) { v.active = false; break }
                        v.phase1 += i1; if (v.phase1 >= 1.0) v.phase1 -= 1.0
                        v.phase2 += i2; if (v.phase2 >= 1.0) v.phase2 -= 1.0
                        v.phase3 += i3; if (v.phase3 >= 1.0) v.phase3 -= 1.0
                        val s1 = sin(DspMath.TWO_PI_D * v.phase1).toFloat()
                        val s2 = sin(DspMath.TWO_PI_D * v.phase2).toFloat()
                        val s3 = sin(DspMath.TWO_PI_D * v.phase3).toFloat()
                        outL[s] += (s1 * 0.5f + s2 * 0.5f) * envVal * exprAmp
                        outR[s] += (s1 * 0.5f + s3 * 0.5f) * envVal * exprAmp
                    }
                }

                EngineId.WAVETABLE -> {
                    if (wtCount == 0) {
                        v.env.forceKill()
                        continue
                    }
                    val posNorm = DspMath.clamp(params.wtPosition * (0.4f + v.timbre * 0.8f), 0f, 1f)
                    val fFloat = posNorm * (wtCount - 1)
                    val fA = fFloat.toInt().coerceIn(0, wtCount - 1)
                    val fB = (fA + 1).coerceIn(0, wtCount - 1)
                    val morph = fFloat - fA
                    val frameA = wtFrames[fA]
                    val frameB = wtFrames[fB]
                    val frameLen = frameA.size
                    val inc = freq * invSr
                    val subInc = inc * 0.5
                    val subMix = 0.20f * (0.3f + v.timbre)

                    for (s in 0 until frameCount) {
                        val envVal = v.env.nextSample()
                        if (envVal == 0f && v.env.stage == VoiceEnvelope.Stage.IDLE) { v.active = false; break }
                        v.phase1 += inc
                        if (v.phase1 >= 1.0) v.phase1 -= 1.0
                        v.phase2 += subInc
                        if (v.phase2 >= 1.0) v.phase2 -= 1.0
                        val p = v.phase1 * frameLen
                        val idx0 = p.toInt() % frameLen
                        val idx1 = (idx0 + 1) % frameLen
                        val frac = (p - idx0).toFloat()
                        val valA = frameA[idx0] * (1f - frac) + frameA[idx1] * frac
                        val valB = frameB[idx0] * (1f - frac) + frameB[idx1] * frac
                        val morphed = valA * (1f - morph) + valB * morph
                        val sub = sin(DspMath.TWO_PI_D * v.phase2).toFloat() * subMix
                        val outSample = (morphed + sub) * envVal * exprAmp
                        outL[s] += outSample
                        outR[s] += outSample
                    }
                }

                EngineId.MOD7 -> {
                    // Korg Kronos MOD-7 inspired: VPM/FM with modulator self-feedback + waveshaper
                    val incCar = freq * invSr
                    val incMod = freq * params.mod7Ratio.toDouble() * invSr
                    val fmIdx = params.mod7Index * (0.35f + v.timbre * 1.4f)
                    val fb = params.mod7Feedback
                    val shapeGain = 1.0f + params.mod7Shape * 2.8f
                    v.filter.setParams(DspMath.clamp(2200f + v.timbre * 9000f, 300f, 16000f), 1.0f, sampleRate)
                    for (s in 0 until frameCount) {
                        val envVal = v.env.nextSample()
                        if (envVal == 0f && v.env.stage == VoiceEnvelope.Stage.IDLE) { v.active = false; break }
                        v.phase2 += incMod; if (v.phase2 >= 1.0) v.phase2 -= 1.0
                        val modRaw = sin(DspMath.TWO_PI_D * (v.phase2 + v.ksPrev * fb)).toFloat()
                        v.ksPrev = modRaw
                        v.phase1 += incCar; if (v.phase1 >= 1.0) v.phase1 -= 1.0
                        val vpm = sin(DspMath.TWO_PI_D * v.phase1 + modRaw * fmIdx).toFloat()
                        val shaped = DspMath.fastTanh(sin(vpm * shapeGain) * 1.15f)
                        val outSample = v.filter.processLowPass(shaped) * envVal * exprAmp
                        outL[s] += outSample
                        outR[s] += outSample
                    }
                }

                EngineId.AL1 -> {
                    // Korg Kronos AL-1 inspired: Dual detuned analog osc + sub + drift + 24dB ZDF-SVF
                    val cutoff = DspMath.clamp(params.al1Cutoff * (0.30f + v.timbre * 2.2f), 80f, 15500f)
                    v.filter.setParams(cutoff, params.al1Resonance, sampleRate)
                    v.filter2.setParams(cutoff, 0.85f, sampleRate)
                    val driftAmt = params.al1Drift * 0.0085
                    val inc1 = freq * invSr
                    val inc2 = freq * (1.0 + driftAmt) * invSr
                    val incSub = freq * 0.5 * invSr
                    val incLfo = 0.7 * invSr
                    val subMix = params.al1SubMix
                    for (s in 0 until frameCount) {
                        val envVal = v.env.nextSample()
                        if (envVal == 0f && v.env.stage == VoiceEnvelope.Stage.IDLE) { v.active = false; break }
                        v.phase4 += incLfo; if (v.phase4 >= 1.0) v.phase4 -= 1.0
                        val drift = sin(DspMath.TWO_PI_D * v.phase4) * driftAmt * 0.35
                        v.phase1 += inc1 * (1.0 + drift); if (v.phase1 >= 1.0) v.phase1 -= 1.0
                        v.phase2 += inc2 * (1.0 - drift); if (v.phase2 >= 1.0) v.phase2 -= 1.0
                        v.phase3 += incSub; if (v.phase3 >= 1.0) v.phase3 -= 1.0
                        val saw1 = 1f - 2f * v.phase1.toFloat()
                        val pw = 0.5f + sin(DspMath.TWO_PI_D * v.phase4).toFloat() * 0.18f
                        val pulse2 = if (v.phase2.toFloat() < pw) 0.7f else -0.7f
                        val sub = sin(DspMath.TWO_PI_D * v.phase3).toFloat() * subMix
                        val preSat = DspMath.fastTanh((saw1 * 0.45f + pulse2 * 0.38f + sub) * 1.25f)
                        val stage1 = v.filter.processLowPass(preSat)
                        val outSample = v.filter2.processLowPass(stage1) * envVal * exprAmp
                        outL[s] += outSample
                        outR[s] += outSample
                    }
                }

                EngineId.STR1 -> {
                    // Korg Kronos STR-1 inspired: Karplus-Strong physical plucked string + pick position + body resonance
                    val bright = DspMath.clamp(params.str1Damping * 0.7f + v.timbre * 0.35f, 0.12f, 0.98f)
                    if (!v.ksInit) {
                        v.initKarplusStrong(freq.toFloat(), sampleRate, bright)
                        // Apply pick-position comb shaping onto the initial excitation buffer
                        val pickOffset = max(1, (v.ksLen * DspMath.clamp(params.str1PickPos, 0.08f, 0.48f)).toInt())
                        for (i in v.ksLen - 1 downTo pickOffset) {
                            v.ksBuf[i] -= v.ksBuf[i - pickOffset] * 0.45f
                        }
                    }
                    val damping = DspMath.clamp(0.982f + bright * 0.0155f, 0.980f, 0.9978f)
                    val bodyCut = DspMath.clamp(220f + params.str1Body * 1400f, 180f, 3200f)
                    v.filter.setParams(bodyCut, 1.8f, sampleRate)
                    val bodyMix = params.str1Body * 0.55f
                    val ksLen = v.ksLen
                    val ksBuf = v.ksBuf
                    for (s in 0 until frameCount) {
                        val envVal = v.env.nextSample()
                        if (envVal == 0f && v.env.stage == VoiceEnvelope.Stage.IDLE) { v.active = false; break }
                        val p = v.ksPos
                        val cur = ksBuf[p]
                        val avg = 0.5f * (cur + v.ksPrev) * damping
                        v.ksPrev = cur
                        ksBuf[p] = avg
                        val nextP = p + 1
                        v.ksPos = if (nextP >= ksLen) 0 else nextP
                        val bodyRes = v.filter.processBandPass(cur) * bodyMix
                        val outSample = (cur * 1.35f + bodyRes) * envVal * exprAmp
                        outL[s] += outSample
                        outR[s] += outSample
                    }
                }

                EngineId.CX3 -> {
                    // Korg Kronos CX-3 inspired: 9-drawbar tonewheel organ + key click + rotary Leslie swirl + drive
                    val sub16 = params.cx3Sub16
                    val fund8 = params.cx3Fund8
                    val harm = params.cx3Harm
                    val drv = 1.0f + params.cx3Drive * 3.0f
                    val rotInc = DspMath.clamp(params.cx3RotaryRate, 0.2f, 8.0f).toDouble() * invSr
                    val inc = freq * invSr
                    val incLfo = rotInc
                    for (s in 0 until frameCount) {
                        val envVal = v.env.nextSample()
                        if (envVal == 0f && v.env.stage == VoiceEnvelope.Stage.IDLE) { v.active = false; break }
                        v.phase4 += incLfo; if (v.phase4 >= 1.0) v.phase4 -= 1.0
                        val vibrato = 1.0 + sin(DspMath.TWO_PI_D * v.phase4) * 0.0045
                        v.phase1 += inc * vibrato; if (v.phase1 >= 1.0) v.phase1 -= 1.0
                        val a = DspMath.TWO_PI_D * v.phase1
                        // Tonewheel partials: 16'(0.5x), 5⅓'(1.5x), 8'(1x), 4'(2x), 2⅔'(3x), 2'(4x), 1⅗'(5x), 1⅓'(6x), 1'(8x)
                        val wheel = (sin(a * 0.5) * sub16 * 0.42 +
                            sin(a * 1.5) * sub16 * 0.20 +
                            sin(a) * fund8 * 0.50 +
                            sin(a * 2.0) * harm * 0.28 +
                            sin(a * 3.0) * harm * 0.20 +
                            sin(a * 4.0) * harm * 0.14 +
                            sin(a * 5.0) * harm * 0.08 * v.timbre +
                            sin(a * 6.0) * harm * 0.07 * v.timbre +
                            sin(a * 8.0) * harm * 0.06 * v.timbre).toFloat()
                        // Subtle key-click transient for first 6ms
                        val click = if (v.voiceAgeSamples < (sampleRate * 0.006f).toLong()) {
                            v.ksSeed = v.ksSeed * 1664525 + 1013904223
                            (((v.ksSeed ushr 16) and 0xFFFF) / 32768f - 1f) * 0.22f
                        } else 0f
                        v.voiceAgeSamples++
                        val driven = DspMath.fastTanh((wheel + click) * drv) * 0.72f
                        val panMod = sin(DspMath.TWO_PI_D * v.phase4).toFloat() * 0.30f
                        val outSample = driven * envVal * exprAmp
                        outL[s] += outSample * (0.85f + panMod)
                        outR[s] += outSample * (0.85f - panMod)
                    }
                }

                EngineId.EP1 -> {
                    // Korg Kronos EP-1 Hybrid MDS inspired: warm tine body + FM bell attack + hammer noise + stereo tremolo
                    val tineAmt = params.ep1Tine * (0.4f + v.velocity * 0.8f)
                    val bark = 1.0f + params.ep1Bark * 2.8f
                    val noiseAmt = params.ep1Noise
                    val tremDepth = params.ep1Tremolo * 0.42f
                    val incBody = freq * invSr
                    val incTine = freq * 14.0 * invSr // classic glassy tine partial ratio
                    val incTrem = 4.2 * invSr
                    val srF = sampleRate.toFloat()
                    for (s in 0 until frameCount) {
                        val envVal = v.env.nextSample()
                        if (envVal == 0f && v.env.stage == VoiceEnvelope.Stage.IDLE) { v.active = false; break }
                        val ageSec = v.voiceAgeSamples.toFloat() / srF
                        val tineEnv = kotlin.math.exp(-ageSec * 7.5f)
                        val noiseEnv = kotlin.math.exp(-ageSec * 65f)
                        v.voiceAgeSamples++

                        v.phase1 += incBody; if (v.phase1 >= 1.0) v.phase1 -= 1.0
                        v.phase2 += incTine; if (v.phase2 >= 1.0) v.phase2 -= 1.0
                        v.phase4 += incTrem; if (v.phase4 >= 1.0) v.phase4 -= 1.0

                        val modBell = sin(DspMath.TWO_PI_D * v.phase2).toFloat() * tineEnv * tineAmt * 1.3f
                        val body = sin(DspMath.TWO_PI_D * v.phase1 + modBell * 0.35).toFloat()
                        val tine = sin(DspMath.TWO_PI_D * v.phase1 * 4.0 + modBell).toFloat() * tineEnv * tineAmt * 0.28f
                        val barkSat = DspMath.fastTanh((body + tine) * bark) * 0.78f

                        v.ksSeed = v.ksSeed * 1664525 + 1013904223
                        val hammer = (((v.ksSeed ushr 16) and 0xFFFF) / 32768f - 1f) * noiseEnv * noiseAmt * 0.25f

                        val trem = sin(DspMath.TWO_PI_D * v.phase4).toFloat() * tremDepth
                        val mono = (barkSat + hammer) * envVal * exprAmp
                        outL[s] += mono * (0.9f + trem)
                        outR[s] += mono * (0.9f - trem)
                    }
                }

                else -> {}
            }
        }
    }
}
