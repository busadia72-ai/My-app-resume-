package com.example.audio.engine

import com.example.audio.core.DspMath
import com.example.audio.core.ZdfSvfFilter
import com.example.audio.sf2.Sf2Preset
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * 16-voice synthesized RIDDIM drum machine + sample-accurate Dub Brain Euclidean sequencer
 * + Riddim Auto-Accompaniment + LFO Modulation Matrix.
 * All sequencing runs directly off the audio-thread sample clock (zero Handler/setTimeout jitter).
 */
class DrumAndBrainEngine {
    companion object {
        const val NUM_DRUM_VOICES = 16
        const val MAX_STEPS = 16
        val DRUM_VOICE_NAMES = arrayOf(
            "KICK", "HAT", "CROSS", "SNARE", "OPEN HAT", "RIMSHOT", "TOM", "SHAKER",
            "COWBELL", "STEP KICK", "WOOD", "SYNDRUM", "STICKS", "SPRING", "TIMBALE", "DUB KICK"
        )
        val DUB_VOICE_NAMES = arrayOf("Bass", "Skank", "Organ", "Horns")
    }

    // Drum State
    var bpm: Float = 100f
    var steps: Int = 16
    var kit: DrumKitType = DrumKitType.STUDIO
    var drumLevel: Float = 0.85f
    var drumPlaying: Boolean = false
    val drumPattern = Array(NUM_DRUM_VOICES) { BooleanArray(MAX_STEPS) }

    // Dub Brain State
    var brainPlaying: Boolean = false
    var brainFrozen: Boolean = false
    var evolveAmount: Float = 0.30f
    val dubPattern = Array(4) { BooleanArray(MAX_STEPS) }
    val riddimModes = BooleanArray(4) // BASS, SKANK, BUBBLE, HORNS

    // LFO Modulation Matrix (8x8)
    val matrixLinks = Array(8) { IntArray(8) { -1 } } // -1 = off, 0..4 = LfoShape ordinal
    private var matrixPhaseAcc = 0.0

    // Sample-accurate clocks + 0-200ms Sync Compensation
    @Volatile
    var syncCompensationMs: Float = 0f
    private var drumSampleCounter = 0.0
    private var brainSampleCounter = 0.0
    var currentDrumStep = -1
        private set
    var currentDubStep = -1
        private set
    var uiDrumStep = -1
        private set
    var uiDubStep = -1
        private set

    private val drumHistFrames = LongArray(32)
    private val drumHistStep = IntArray(32)
    private var drumHistHead = 0

    private val dubHistFrames = LongArray(32)
    private val dubHistStep = IntArray(32)
    private var dubHistHead = 0

    // Pre-allocated drum synth voices (no GC)
    private val drumActive = BooleanArray(NUM_DRUM_VOICES)
    private val drumPhase = DoubleArray(NUM_DRUM_VOICES)
    private val drumFreq = FloatArray(NUM_DRUM_VOICES)
    private val drumAmp = FloatArray(NUM_DRUM_VOICES)
    private val drumDecay = FloatArray(NUM_DRUM_VOICES)
    private val drumVel = FloatArray(NUM_DRUM_VOICES)
    private val drumFilters = Array(NUM_DRUM_VOICES) { ZdfSvfFilter() }
    private var lcgSeed = 0x12345678

    // Scheduled note-offs for sample-accurate Dub Brain/Accompaniment notes
    private val pendingOffFrames = LongArray(32)
    private val pendingOffEngine = IntArray(32) { -1 }
    private val pendingOffChannel = IntArray(32)
    private val pendingOffMidi = FloatArray(32)
    private var totalFramesRendered = 0L

    init {
        // Default classic Dub 1-drop / stepper pattern
        intArrayOf(0, 4, 8, 12).forEach { drumPattern[0][it] = true }
        intArrayOf(4, 12).forEach { drumPattern[3][it] = true }
        intArrayOf(0, 2, 4, 6, 8, 10, 12, 14).forEach { drumPattern[1][it] = true }
        generateEuclideanPatterns()
    }

    fun generateEuclideanPatterns() {
        val s = steps.coerceIn(8, 16)
        fillEuclidean(dubPattern[0], max(2, s / 5), s)
        fillEuclidean(dubPattern[1], max(2, s / 8), s)
        fillEuclidean(dubPattern[2], max(2, s / 4), s)
        fillEuclidean(dubPattern[3], max(1, s / 8), s)
    }

    /**
     * Generates musical 16-voice drum grooves across multiple styles
     * (Dub, Steppers, Rai, Trap, Breakbeat, Euclidean, Random Funk).
     */
    fun generateDrumPattern(style: DrumPatternStyle) {
        val s = steps.coerceIn(8, 16)
        for (r in 0 until NUM_DRUM_VOICES) drumPattern[r].fill(false)

        fun setHits(voice: Int, vararg positions: Int) {
            if (voice !in 0 until NUM_DRUM_VOICES) return
            for (p in positions) {
                if (p in 0 until s) drumPattern[voice][p] = true
            }
        }

        when (style) {
            DrumPatternStyle.DUB -> {
                // Classic One-Drop Dub groove with off-beat hats and rimshot
                setHits(0, 8)
                setHits(15, 0, 8)
                setHits(3, 8)
                setHits(5, 4, 12, 14)
                setHits(1, 0, 2, 4, 6, 8, 10, 12, 14)
                setHits(4, 6, 14)
                setHits(7, 1, 3, 5, 7, 9, 11, 13, 15)
                if (nextRandInt(2) == 0) setHits(13, 15)
            }
            DrumPatternStyle.STEPPERS -> {
                // Driving 4-on-the-floor UK Steppers / Dubsteppers
                setHits(0, 0, 4, 8, 12)
                setHits(9, 0, 4, 8, 12)
                setHits(3, 4, 12)
                setHits(1, 0, 2, 3, 4, 6, 8, 10, 11, 12, 14)
                setHits(4, 2, 6, 10, 14)
                setHits(5, 7, 15)
                setHits(10, 3, 9, 13)
            }
            DrumPatternStyle.RAI -> {
                // North African / Maghrebi Rai bounce (syncopated Darbuka-inspired)
                setHits(0, 0, 6, 8)
                setHits(3, 4, 12)
                setHits(6, 2, 10, 14)
                setHits(14, 3, 7, 11, 15)
                setHits(1, 0, 2, 4, 6, 8, 10, 12, 14)
                setHits(7, 1, 3, 5, 7, 9, 11, 13, 15)
                setHits(5, 6, 14)
                if (nextRandInt(2) == 0) setHits(8, 2, 10)
            }
            DrumPatternStyle.TRAP -> {
                // Half-time Trap groove with rolling hats and bouncy 808 kicks
                setHits(0, 0, 7, 10)
                setHits(15, 0, 10)
                setHits(3, 8)
                setHits(5, 4, 12)
                setHits(1, 0, 1, 2, 3, 4, 6, 7, 8, 9, 10, 12, 13, 14, 15)
                setHits(4, 6, 14)
                setHits(11, 11, 15)
            }
            DrumPatternStyle.BREAKBEAT -> {
                // Classic Amen-inspired syncopated breakbeat
                setHits(0, 0, 2, 10)
                setHits(3, 4, 7, 9, 12, 15)
                setHits(1, 0, 2, 4, 6, 8, 10, 12, 14)
                setHits(4, 6, 14)
                setHits(6, 13)
                setHits(12, 3, 11)
            }
            DrumPatternStyle.EUCLIDEAN -> {
                fillEuclidean(drumPattern[0], 3 + nextRandInt(3), s)
                fillEuclidean(drumPattern[3], 2 + nextRandInt(2), s)
                fillEuclidean(drumPattern[1], 7 + nextRandInt(5), s)
                fillEuclidean(drumPattern[5], 3 + nextRandInt(3), s)
                fillEuclidean(drumPattern[6], 2 + nextRandInt(3), s)
                fillEuclidean(drumPattern[10], 3 + nextRandInt(4), s)
                fillEuclidean(drumPattern[14], 2 + nextRandInt(3), s)
            }
            DrumPatternStyle.RANDOM_FUNK -> {
                setHits(0, 0)
                for (step in 1 until s) {
                    if (nextRandInt(100) < 26) drumPattern[0][step] = true
                    if (nextRandInt(100) < 18 && step % 4 == 0) drumPattern[3][step] = true
                    if (nextRandInt(100) < 14 && step % 2 == 1) drumPattern[3][step] = true
                    if (nextRandInt(100) < 58) drumPattern[1][step] = true
                    if (nextRandInt(100) < 16) drumPattern[4][step] = true
                    if (nextRandInt(100) < 18) drumPattern[5][step] = true
                    if (nextRandInt(100) < 14) drumPattern[6][step] = true
                    if (nextRandInt(100) < 28) drumPattern[7][step] = true
                    if (nextRandInt(100) < 12) drumPattern[8 + nextRandInt(8)][step] = true
                }
                setHits(3, s / 4, (3 * s) / 4)
            }
        }
    }

    private fun fillEuclidean(target: BooleanArray, pulses: Int, total: Int) {
        target.fill(false)
        var bucket = 0
        for (i in 0 until total) {
            bucket += pulses
            if (bucket >= total) {
                bucket -= total
                target[i] = true
            }
        }
    }

    fun randomizeMatrix() {
        for (r in 0 until 8) matrixLinks[r].fill(-1)
        var placed = 0
        var guard = 0
        while (placed < 5 && guard < 40) {
            guard++
            val s = nextRandInt(8)
            val t = nextRandInt(8)
            if (s != t && matrixLinks[s][t] == -1) {
                matrixLinks[s][t] = nextRandInt(LfoShape.entries.size)
                placed++
            }
        }
    }

    fun clearMatrix() {
        for (r in 0 until 8) matrixLinks[r].fill(-1)
    }

    fun hasActiveDrumVoices(): Boolean {
        if (drumPlaying || brainPlaying) return true
        for (i in 0 until NUM_DRUM_VOICES) {
            if (drumActive[i]) return true
        }
        return false
    }

    fun triggerDrum(voiceIdx: Int, velocity: Float, sampleRate: Int) {
        if (voiceIdx !in 0 until NUM_DRUM_VOICES) return
        drumActive[voiceIdx] = true
        drumPhase[voiceIdx] = 0.0
        drumVel[voiceIdx] = DspMath.clamp(velocity, 0.1f, 1.2f)
        drumAmp[voiceIdx] = 1.0f
        drumFilters[voiceIdx].reset()
        when (voiceIdx) {
            0, 9, 15 -> { // Kick / Step Kick / Dub Kick
                val scale = if (voiceIdx == 15) 0.88f else if (voiceIdx == 9) 1.12f else 1.0f
                drumFreq[voiceIdx] = kit.kickHz * scale
                drumDecay[voiceIdx] = exp(-1.0 / (0.14 * sampleRate)).toFloat()
            }
            3, 2 -> { // Snare / Cross
                drumFreq[voiceIdx] = 185f
                drumFilters[voiceIdx].setParams(kit.snareHz, 1.1f, sampleRate)
                drumDecay[voiceIdx] = exp(-1.0 / (0.08 * sampleRate)).toFloat()
            }
            1, 4, 7 -> { // Hat / Open Hat / Shaker
                val cutoff = if (voiceIdx == 7) 5200f else kit.hatHz
                drumFilters[voiceIdx].setParams(cutoff, 1.2f, sampleRate)
                val dur = if (voiceIdx == 4) 0.16 else 0.025
                drumDecay[voiceIdx] = exp(-1.0 / (dur * sampleRate)).toFloat()
            }
            6, 14 -> { // Tom / Timbale
                drumFreq[voiceIdx] = if (voiceIdx == 14) kit.tomHz * 1.45f else kit.tomHz
                drumDecay[voiceIdx] = exp(-1.0 / (0.11 * sampleRate)).toFloat()
            }
            5, 10, 12 -> { // Rimshot / Wood / Sticks
                drumFilters[voiceIdx].setParams(kit.rimHz, 2.8f, sampleRate)
                drumDecay[voiceIdx] = exp(-1.0 / (0.02 * sampleRate)).toFloat()
            }
            else -> { // Cowbell / Syndrum / Spring
                drumFreq[voiceIdx] = kit.percHz
                drumDecay[voiceIdx] = exp(-1.0 / (0.06 * sampleRate)).toFloat()
            }
        }
    }

    fun processSequencersAndBlock(
        outL: FloatArray,
        outR: FloatArray,
        frameCount: Int,
        sampleRate: Int,
        voicePool: VoicePool,
        params: EngineParamsState,
        sf2A: Sf2Preset?,
        sf2B: Sf2Preset?
    ) {
        val framesPerStep = (60.0 / bpm.toDouble() / (steps.toDouble() / 4.0)) * sampleRate.toDouble()

        // 1. Sample-accurate Note-Off checks
        for (p in 0 until 32) {
            if (pendingOffEngine[p] >= 0 && totalFramesRendered >= pendingOffFrames[p]) {
                val eng = EngineId.entries[pendingOffEngine[p]]
                voicePool.noteOff(eng, pendingOffMidi[p], pendingOffChannel[p], sampleRate)
                pendingOffEngine[p] = -1
            }
        }

        // 2. Sample-accurate Drum Sequencer clock
        if (drumPlaying) {
            if (currentDrumStep == -1) drumSampleCounter = framesPerStep
            drumSampleCounter += frameCount
            if (drumSampleCounter >= framesPerStep) {
                drumSampleCounter -= framesPerStep
                currentDrumStep = (currentDrumStep + 1) % steps
                val hIdx = drumHistHead and 31
                drumHistFrames[hIdx] = totalFramesRendered
                drumHistStep[hIdx] = currentDrumStep
                drumHistHead++
                for (v in 0 until NUM_DRUM_VOICES) {
                    if (drumPattern[v][currentDrumStep]) {
                        triggerDrum(v, 0.92f, sampleRate)
                    }
                }
            }
            uiDrumStep = resolveCompensatedStep(currentDrumStep, drumHistFrames, drumHistStep, drumHistHead, sampleRate)
        } else {
            currentDrumStep = -1
            uiDrumStep = -1
            drumHistHead = 0
            drumSampleCounter = framesPerStep // immediate hit on start
        }

        // 3. Sample-accurate Dub Brain + Riddim Auto-Accompaniment
        if (brainPlaying && !brainFrozen) {
            if (currentDubStep == -1) brainSampleCounter = framesPerStep
            brainSampleCounter += frameCount
            if (brainSampleCounter >= framesPerStep) {
                brainSampleCounter -= framesPerStep
                currentDubStep = (currentDubStep + 1) % steps
                val hIdx = dubHistHead and 31
                dubHistFrames[hIdx] = totalFramesRendered
                dubHistStep[hIdx] = currentDubStep
                dubHistHead++
                fireDubBrainStep(currentDubStep, sampleRate, voicePool, params, sf2A, sf2B)
            }
            uiDubStep = resolveCompensatedStep(currentDubStep, dubHistFrames, dubHistStep, dubHistHead, sampleRate)
        } else if (!brainPlaying) {
            currentDubStep = -1
            uiDubStep = -1
            dubHistHead = 0
            brainSampleCounter = framesPerStep
        }

        // 4. Control-rate LFO Modulation Matrix
        matrixPhaseAcc += frameCount.toDouble() / sampleRate.toDouble()
        applyMatrixModulation(params)

        // 5. Render active Drum Synth Voices (Zero Allocation)
        val invSr = 1.0 / sampleRate.toDouble()
        val level = drumLevel
        for (vi in 0 until NUM_DRUM_VOICES) {
            if (!drumActive[vi]) continue
            val dec = drumDecay[vi]
            val gain = drumVel[vi] * level
            for (s in 0 until frameCount) {
                val env = drumAmp[vi]
                if (env < 0.0005f) {
                    drumActive[vi] = false
                    break
                }
                val sample = when (vi) {
                    0, 9, 15 -> { // Pitch-drop Sine Kick
                        val instFreq = 45.0 + (drumFreq[vi] - 45.0) * env * env
                        drumPhase[vi] += instFreq * invSr
                        if (drumPhase[vi] >= 1.0) drumPhase[vi] -= 1.0
                        DspMath.fastTanh(sin(DspMath.TWO_PI_D * drumPhase[vi]).toFloat() * 1.4f) * env * 0.85f
                    }
                    3, 2 -> { // Snare / Cross
                        val noise = nextWhiteNoise()
                        val filtered = drumFilters[vi].processBandPass(noise)
                        drumPhase[vi] += 180.0 * invSr
                        if (drumPhase[vi] >= 1.0) drumPhase[vi] -= 1.0
                        val body = sin(DspMath.TWO_PI_D * drumPhase[vi]).toFloat() * 0.45f * env
                        (filtered * 0.7f + body) * env
                    }
                    1, 4, 7 -> { // Hats / Shaker
                        val noise = nextWhiteNoise()
                        drumFilters[vi].processHighPass(noise) * env * 0.45f
                    }
                    6, 14 -> { // Tom / Timbale
                        val instFreq = drumFreq[vi] * (0.55 + 0.45 * env)
                        drumPhase[vi] += instFreq * invSr
                        if (drumPhase[vi] >= 1.0) drumPhase[vi] -= 1.0
                        sin(DspMath.TWO_PI_D * drumPhase[vi]).toFloat() * env * 0.65f
                    }
                    5, 10, 12 -> { // Rimshot / Wood / Sticks
                        drumFilters[vi].processBandPass(nextWhiteNoise()) * env * 0.8f
                    }
                    else -> { // Metallic / Square Perc
                        drumPhase[vi] += drumFreq[vi] * invSr
                        if (drumPhase[vi] >= 1.0) drumPhase[vi] -= 1.0
                        val sq = if (drumPhase[vi] < 0.5) 0.5f else -0.5f
                        sq * env * 0.45f
                    }
                }
                val finalS = sample * gain
                outL[s] += finalS
                outR[s] += finalS
                drumAmp[vi] *= dec
            }
        }

        totalFramesRendered += frameCount
    }

    private fun fireDubBrainStep(
        step: Int,
        sampleRate: Int,
        voicePool: VoicePool,
        params: EngineParamsState,
        sf2A: Sf2Preset?,
        sf2B: Sf2Preset?
    ) {
        val bassNotes = floatArrayOf(36f, 38f, 40f, 43f, 45f)
        val skankNotes = floatArrayOf(55f, 58f, 60f, 63f, 65f)
        val organNotes = floatArrayOf(48f, 50f, 52f, 55f, 57f)
        val hornNotes = floatArrayOf(60f, 62f, 64f, 67f, 69f)

        if (dubPattern[0][step]) {
            val n = bassNotes[nextRandInt(bassNotes.size)]
            triggerTimedNote(EngineId.AURA_FM, n, 0.88f, 10, 0.22f, sampleRate, voicePool, params, sf2A, sf2B)
        }
        if (dubPattern[1][step]) {
            val n = skankNotes[nextRandInt(skankNotes.size)]
            triggerTimedNote(EngineId.MPE_POLY, n, 0.72f, 11, 0.11f, sampleRate, voicePool, params, sf2A, sf2B)
        }
        if (dubPattern[2][step]) {
            val n = organNotes[nextRandInt(organNotes.size)]
            triggerTimedNote(EngineId.DRONE, n, 0.60f, 12, 0.35f, sampleRate, voicePool, params, sf2A, sf2B)
        }
        if (dubPattern[3][step]) {
            val n = hornNotes[nextRandInt(hornNotes.size)]
            triggerTimedNote(EngineId.SF2, n, 0.58f, 13, 0.18f, sampleRate, voicePool, params, sf2A, sf2B)
        }

        // RIDDIM Auto-Accompaniment
        val root = 48f
        val fifth = 55f
        if (riddimModes[0]) { // BASS
            if (step == 0) triggerTimedNote(EngineId.AURA_FM, root - 12f, 0.90f, 14, 0.45f, sampleRate, voicePool, params, sf2A, sf2B)
            else if (step == steps / 2) triggerTimedNote(EngineId.AURA_FM, fifth - 12f, 0.82f, 14, 0.28f, sampleRate, voicePool, params, sf2A, sf2B)
        }
        if (riddimModes[1] && (step == steps / 4 || step == (3 * steps) / 4)) { // SKANK
            triggerTimedNote(EngineId.MPE_POLY, root + 12f, 0.78f, 15, 0.09f, sampleRate, voicePool, params, sf2A, sf2B)
        }
        if (riddimModes[2] && step % 3 == 0) { // BUBBLE
            triggerTimedNote(EngineId.DRONE, root, 0.68f, 16, 0.26f, sampleRate, voicePool, params, sf2A, sf2B)
        }
        if (riddimModes[3] && (step == steps - 2 || step == steps - 1)) { // HORNS
            triggerTimedNote(EngineId.SF2, fifth + 12f, 0.72f, 17, 0.20f, sampleRate, voicePool, params, sf2A, sf2B)
        }

        // Evolve mutation on bar wrap
        if (step == 0 && evolveAmount > 0.05f && (nextRandInt(100) < (evolveAmount * 45f).toInt())) {
            val v = nextRandInt(4)
            val s = nextRandInt(steps)
            dubPattern[v][s] = !dubPattern[v][s]
        }
    }

    private fun triggerTimedNote(
        engine: EngineId,
        midi: Float,
        vel: Float,
        channel: Int,
        durationSec: Float,
        sampleRate: Int,
        voicePool: VoicePool,
        params: EngineParamsState,
        sf2A: Sf2Preset?,
        sf2B: Sf2Preset?
    ) {
        voicePool.noteOn(engine, midi, vel, channel, params, sampleRate, sf2A, sf2B)
        val offAt = totalFramesRendered + (durationSec * sampleRate).toLong()
        for (i in 0 until 32) {
            if (pendingOffEngine[i] < 0) {
                pendingOffEngine[i] = engine.ordinal
                pendingOffChannel[i] = channel
                pendingOffMidi[i] = midi
                pendingOffFrames[i] = offAt
                break
            }
        }
    }

    private fun applyMatrixModulation(params: EngineParamsState) {
        for (src in 0 until 8) {
            for (tgt in 0 until 8) {
                val shapeIdx = matrixLinks[src][tgt]
                if (shapeIdx < 0) continue
                val rate = 0.25 + src * 0.07
                val ph = ((matrixPhaseAcc * rate) % 1.0).toFloat()
                val modVal = when (shapeIdx) {
                    0 -> (sin(DspMath.TWO_PI_D * ph).toFloat() + 1f) * 0.5f // Sine
                    1 -> if (ph < 0.5f) ph * 2f else 2f - ph * 2f // Triangle
                    2 -> ph // Saw
                    3 -> if (ph < 0.5f) 1f else 0f // Pulse
                    else -> ((nextRandInt(1000)) / 1000f) // S&H
                }
                when (tgt) {
                    0 -> params.mpeCutoff = 300f + modVal * 5500f
                    1 -> {
                        params.sf2Cutoff = 600f + modVal * 11000f
                        params.al1Cutoff = 220f + modVal * 7200f
                        params.str1Damping = 0.2f + modVal * 0.75f
                    }
                    2 -> {
                        params.auraFmIndex = 10f + modVal * 140f
                        params.mod7Index = 0.3f + modVal * 4.2f
                        params.al1Resonance = 0.8f + modVal * 5.2f
                    }
                    3 -> {
                        params.fm6ModIndex = 0.5f + modVal * 7.5f
                        params.ep1Tine = 0.15f + modVal * 0.85f
                        params.cx3RotaryRate = 0.4f + modVal * 5.6f
                    }
                    4 -> {
                        params.droneCutoff = 220f + modVal * 3200f
                        params.cx3Drive = modVal * 0.85f
                        params.str1Body = 0.1f + modVal * 0.85f
                    }
                    5 -> {
                        params.ambientSpace = 0.2f + modVal * 0.75f
                        params.mod7Shape = modVal
                        params.ep1Tremolo = modVal * 0.9f
                    }
                    6 -> {
                        params.mpeModIndex = 20f + modVal * 100f
                        params.al1Drift = modVal * 0.85f
                    }
                    7 -> {
                        params.wtPosition = modVal
                        params.mod7Feedback = modVal * 0.7f
                    }
                }
            }
        }
    }

    private fun nextWhiteNoise(): Float {
        lcgSeed = lcgSeed * 1664525 + 1013904223
        return ((lcgSeed shr 16) and 0xFFFF) / 32768f - 1f
    }

    private fun resolveCompensatedStep(
        rawStep: Int,
        histFrames: LongArray,
        histSteps: IntArray,
        histHead: Int,
        sampleRate: Int
    ): Int {
        val compMs = syncCompensationMs
        if (compMs <= 0.5f || histHead == 0) return rawStep
        val targetFrame = totalFramesRendered - ((compMs / 1000.0) * sampleRate).toLong()
        val count = minOf(32, histHead)
        for (offset in 1..count) {
            val idx = (histHead - offset) and 31
            if (histFrames[idx] <= targetFrame) {
                return histSteps[idx]
            }
        }
        return -1
    }

    private fun nextRandInt(bound: Int): Int {
        lcgSeed = lcgSeed * 1664525 + 1013904223
        val v = (lcgSeed ushr 16) and 0x7FFF
        return v % bound
    }
}
