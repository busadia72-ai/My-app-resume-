package com.example.audio.engine

import kotlin.math.abs
import kotlin.math.floor

enum class EngineId(val arabicLabel: String, val shortCode: String) {
    MPE_POLY("MPE Poly", "MPE"),
    SF2("SoundFont 2", "SF2"),
    AURA_FM("AURA-FM", "AFM"),
    FM6("FM 6-Op", "FM6"),
    DRONE("Harmonic Drone", "DRN"),
    AMBIENT("Ambient Space", "AMB"),
    DRUM("RIDDIM Drum", "DRM"),
    WAVETABLE("Wavetable", "WTB"),
    MOD7("MOD-7 VPM/FM", "MD7"),
    AL1("AL-1 Analog", "AL1"),
    STR1("STR-1 Plucked", "STR"),
    CX3("CX-3 Organ", "CX3"),
    EP1("EP-1 Electric", "EP1")
}

enum class LatencyProfile(val arabicLabel: String, val burstMultiplier: Int, val maxSliceFrames: Int) {
    ULTRA_LOW("فائق السرعة (~5-8 ms)", burstMultiplier = 1, maxSliceFrames = 128),
    BALANCED("متوازن (~12 ms)", burstMultiplier = 2, maxSliceFrames = 256),
    SAFE("آمن (~24 ms)", burstMultiplier = 4, maxSliceFrames = 256)
}

enum class DrumKitType(val label: String, val kickHz: Float, val snareHz: Float, val hatHz: Float, val tomHz: Float, val rimHz: Float, val percHz: Float) {
    STUDIO("STUDIO", 180f, 2200f, 8000f, 120f, 3000f, 800f),
    YARD("YARD", 170f, 1800f, 9000f, 130f, 2500f, 700f),
    DUB("DUB", 160f, 1500f, 10000f, 100f, 2000f, 600f),
    STEPPERS("STEPPERS", 200f, 2500f, 8500f, 140f, 3500f, 900f)
}

enum class RiddimMode(val label: String) {
    BASS("BASS"),
    SKANK("SKANK"),
    BUBBLE("BUBBLE"),
    HORNS("HORNS")
}

enum class LfoShape(val label: String) {
    SINE("Sine"),
    TRIANGLE("Tri"),
    SAW("Saw"),
    PULSE("Pulse"),
    RANDOM("S&H")
}

enum class ScaleGroup(val title: String) {
    ARABIC("مقامات عربية"),
    WESTERN("سلالم عالمية")
}

data class ScaleDef(
    val id: String,
    val nameAr: String,
    val group: ScaleGroup,
    val intervals: FloatArray
)

object MusicalScales {
    val ALL: List<ScaleDef> = listOf(
        ScaleDef("rast", "راست", ScaleGroup.ARABIC, floatArrayOf(0f, 2f, 3.5f, 5f, 7f, 9f, 10.5f)),
        ScaleDef("bayati", "بياتي", ScaleGroup.ARABIC, floatArrayOf(0f, 1.5f, 3f, 5f, 7f, 8f, 10f)),
        ScaleDef("hijaz", "حجاز", ScaleGroup.ARABIC, floatArrayOf(0f, 1f, 4f, 5f, 7f, 8f, 10f)),
        ScaleDef("sikah", "سيكاه", ScaleGroup.ARABIC, floatArrayOf(0f, 1.5f, 3.5f, 5.5f, 7f, 8.5f, 10.5f)),
        ScaleDef("saba", "صبا", ScaleGroup.ARABIC, floatArrayOf(0f, 1.5f, 3f, 4f, 7f, 8f, 10f)),
        ScaleDef("nahawand", "نهوند", ScaleGroup.ARABIC, floatArrayOf(0f, 2f, 3f, 5f, 7f, 8f, 11f)),
        ScaleDef("ajam", "عجم", ScaleGroup.ARABIC, floatArrayOf(0f, 2f, 4f, 5f, 7f, 9f, 11f)),
        ScaleDef("kurd", "كرد", ScaleGroup.ARABIC, floatArrayOf(0f, 1f, 3f, 5f, 7f, 8f, 10f)),
        ScaleDef("major", "Major", ScaleGroup.WESTERN, floatArrayOf(0f, 2f, 4f, 5f, 7f, 9f, 11f)),
        ScaleDef("minor", "Minor", ScaleGroup.WESTERN, floatArrayOf(0f, 2f, 3f, 5f, 7f, 8f, 10f)),
        ScaleDef("pent_maj", "Pentatonic", ScaleGroup.WESTERN, floatArrayOf(0f, 2f, 4f, 7f, 9f)),
        ScaleDef("chromatic", "Chromatic", ScaleGroup.WESTERN, floatArrayOf(0f, 1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f, 10f, 11f))
    )

    val ROOTS = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    private val NAMES_AR = listOf("دو", "دو#", "ري", "ري#", "مي", "فا", "فا#", "صول", "صول#", "لا", "لا#", "سي")

    data class NoteLabel(val western: String, val arabic: String, val isQuarterTone: Boolean)

    fun formatMidi(midiFloat: Float): NoteLabel {
        val oct = floor(midiFloat / 12f).toInt() - 1
        val semi = ((midiFloat % 12f) + 12f) % 12f
        val baseIdx = floor(semi).toInt() % 12
        val frac = semi - floor(semi)
        return if (abs(frac - 0.5f) < 0.08f) {
            val nextIdx = (baseIdx + 1) % 12
            NoteLabel("${ROOTS[nextIdx]}½♭$oct", "${NAMES_AR[nextIdx]} نص", true)
        } else {
            NoteLabel("${ROOTS[baseIdx]}$oct", NAMES_AR[baseIdx], false)
        }
    }
}

data class FactoryPreset(
    val id: String,
    val label: String,
    val targetEngine: EngineId,
    val waveform: Int = 0,
    val modRatio: Float = 2f,
    val modIndex: Float = 40f,
    val cutoff: Float = 2400f,
    val resonance: Float = 2f,
    val attack: Float = 0.015f,
    val release: Float = 0.45f,
    val detune: Float = 0.45f
)

enum class WavetableBankPreset(val labelAr: String, val desc: String) {
    CLASSIC("كلاسيك", "Sine→Saw"),
    WAVEFOLD("طي موجي", "West-Coast"),
    FORMANT("صوتي", "A-E-I-O-U"),
    CHORD("أكورد", "Min/Maj/7"),
    PLUCK_BELL("جرس", "FM Bell")
}

enum class DrumPatternStyle(val labelAr: String) {
    DUB("دب"),
    STEPPERS("ستيبرز"),
    RAI("راي"),
    TRAP("تراب"),
    BREAKBEAT("بريك بيت"),
    EUCLIDEAN("إقليدي"),
    RANDOM_FUNK("عشوائي")
}

object FactoryPresets {
    val ALL = listOf(
        FactoryPreset("oud", "عود", EngineId.MPE_POLY, waveform = 1, modRatio = 2f, modIndex = 55f, cutoff = 1850f, resonance = 1.8f, attack = 0.008f, release = 0.6f),
        FactoryPreset("pluck_oud", "عود فيزيائي", EngineId.MPE_POLY, waveform = 4, modRatio = 1f, modIndex = 20f, cutoff = 3200f, resonance = 1.4f, attack = 0.003f, release = 1.1f),
        FactoryPreset("nay", "ناي", EngineId.MPE_POLY, waveform = 2, modRatio = 1f, modIndex = 14f, cutoff = 2300f, resonance = 1.2f, attack = 0.075f, release = 0.45f),
        FactoryPreset("qanun", "قانون", EngineId.MPE_POLY, waveform = 4, modRatio = 3f, modIndex = 65f, cutoff = 4200f, resonance = 2.0f, attack = 0.002f, release = 1.3f),
        FactoryPreset("strings", "ربابة", EngineId.MPE_POLY, waveform = 0, modRatio = 1f, modIndex = 18f, cutoff = 1650f, resonance = 2.8f, attack = 0.14f, release = 0.75f),
        FactoryPreset("fold_west", "Wavefold", EngineId.MPE_POLY, waveform = 5, modRatio = 2f, modIndex = 70f, cutoff = 2900f, resonance = 2.2f, attack = 0.008f, release = 0.55f),
        FactoryPreset("supersaw", "SuperSaw", EngineId.MPE_POLY, waveform = 6, modRatio = 1f, modIndex = 18f, cutoff = 3600f, resonance = 1.6f, attack = 0.015f, release = 0.65f),
        FactoryPreset("dx7", "DX7", EngineId.MPE_POLY, waveform = 2, modRatio = 4f, modIndex = 88f, cutoff = 3400f, resonance = 1.0f, attack = 0.006f, release = 0.7f),
        FactoryPreset("bass", "باس", EngineId.MPE_POLY, waveform = 5, modRatio = 0.5f, modIndex = 42f, cutoff = 560f, resonance = 3.5f, attack = 0.010f, release = 0.35f),
        FactoryPreset("drone", "درون", EngineId.DRONE, cutoff = 800f, resonance = 3.8f, detune = 0.45f),
        FactoryPreset("mod7_vpm", "MOD-7 VPM", EngineId.MOD7, modRatio = 2.0f, modIndex = 65f, cutoff = 4200f, attack = 0.006f, release = 0.70f),
        FactoryPreset("al1_poly", "AL-1 Analog", EngineId.AL1, cutoff = 1900f, resonance = 2.8f, attack = 0.014f, release = 0.55f, detune = 0.35f),
        FactoryPreset("str1_oud", "STR-1 Pluck", EngineId.STR1, cutoff = 3800f, resonance = 1.6f, attack = 0.002f, release = 1.25f),
        FactoryPreset("cx3_organ", "CX-3 Organ", EngineId.CX3, cutoff = 6500f, attack = 0.004f, release = 0.14f),
        FactoryPreset("ep1_rhodes", "EP-1 MDS", EngineId.EP1, cutoff = 4800f, attack = 0.004f, release = 0.85f)
    )
}
