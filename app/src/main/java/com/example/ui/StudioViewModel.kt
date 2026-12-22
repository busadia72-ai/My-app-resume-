package com.example.ui

import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.core.AudioTelemetry
import com.example.audio.core.Wav24Exporter
import com.example.audio.engine.AuraAudioEngine
import com.example.audio.engine.DrumAndBrainEngine
import com.example.audio.engine.DrumKitType
import com.example.audio.engine.DrumPatternStyle
import com.example.audio.engine.EngineId
import com.example.audio.engine.FactoryPreset
import com.example.audio.engine.LatencyProfile
import com.example.audio.engine.LfoShape
import com.example.audio.engine.MusicalScales
import com.example.audio.engine.RiddimMode
import com.example.audio.engine.WavetableBankPreset
import com.example.audio.engine.WavetableExtractor
import com.example.audio.midi.AndroidMidiController
import com.example.audio.sf2.Sf2Parser
import com.example.audio.sf2.Sf2Preset
import com.example.data.DeviceFileEntry
import com.example.data.DeviceFileExplorer
import com.example.data.FileSearchFilter
import com.example.data.GrantedFolderInfo
import com.example.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class StudioTab(val titleAr: String) {
    PLAY("الأداء"),
    SAMPLER("السامبلر"),
    RIDDIM("الإيقاع"),
    FX("المؤثرات")
}

data class ActivePadState(
    val padIndex: Int,
    val midi: Float,
    val channel: Int,
    val engineId: EngineId,
    val normX: Float = 0.5f,
    val timbre: Float = 0.5f
)

data class StudioUiState(
    val currentTab: StudioTab = StudioTab.PLAY,
    val scaleId: String = "rast",
    val rootOffset: Int = 0,
    val baseOctave: Int = 3,
    val soloTargetEngine: EngineId = EngineId.MPE_POLY,
    val soloHold: Boolean = true,
    val heldSoloPads: Map<Int, ActivePadState> = emptyMap(),
    val activeSoloPointers: Map<Long, ActivePadState> = emptyMap(),
    val lastBendSemis: Float = 0f,
    val lastTimbreCC: Int = 64,

    // SF2
    val sf2Hold: Boolean = false,
    val heldSf2Pads: Set<Int> = emptySet(),
    val sf2Presets: List<Sf2Preset> = emptyList(),
    val sf2PresetIndexA: Int = 0,
    val sf2PresetIndexB: Int = 0,
    val sf2DualLayer: Boolean = false,
    val sf2LayerMix: Float = 0.5f,
    val sf2Cutoff: Float = 12000f,
    val sf2Resonance: Float = 0.8f,
    val sf2StatusText: String = "البنك المدمج جاهز (Int16 RAM)",
    val sf2UsedMb: Float = 0f,

    // Synth Engine inspector
    val selectedSynthTab: EngineId = EngineId.MPE_POLY,
    val mpeWaveform: Int = 0,
    val mpeModRatio: Float = 2.0f,
    val mpeModIndex: Float = 40f,
    val mpeCutoff: Float = 2400f,
    val mpeResonance: Float = 2.0f,
    val mpeAttack: Float = 0.015f,
    val mpeRelease: Float = 0.45f,
    val mpeLevel: Float = 0.70f,
    val auraFmRatio: Float = 2.0f,
    val auraFmIndex: Float = 50f,
    val fm6ModIndex: Float = 3.0f,
    val droneCutoff: Float = 900f,
    val droneDetune: Float = 0.45f,
    val ambientSpace: Float = 0.70f,

    // Kronos Engines (MOD-7, AL-1, STR-1, CX-3, EP-1) + Combi Layer
    val mod7Ratio: Float = 2.0f,
    val mod7Index: Float = 1.8f,
    val mod7Feedback: Float = 0.25f,
    val mod7Shape: Float = 0.35f,
    val al1Cutoff: Float = 2000f,
    val al1Resonance: Float = 2.2f,
    val al1Drift: Float = 0.30f,
    val al1SubMix: Float = 0.35f,
    val str1Damping: Float = 0.65f,
    val str1PickPos: Float = 0.28f,
    val str1Body: Float = 0.45f,
    val cx3Sub16: Float = 0.55f,
    val cx3Fund8: Float = 0.85f,
    val cx3Harm: Float = 0.50f,
    val cx3RotaryRate: Float = 1.2f,
    val cx3Drive: Float = 0.30f,
    val ep1Tine: Float = 0.55f,
    val ep1Bark: Float = 0.32f,
    val ep1Noise: Float = 0.25f,
    val ep1Tremolo: Float = 0.35f,
    val combiLayerEngine: EngineId? = null,
    val combiLayerMix: Float = 0.45f,

    // Wavetable
    val wtPreset: WavetableBankPreset = WavetableBankPreset.CLASSIC,
    val wtPosition: Float = 0.5f,
    val wtAttack: Float = 0.01f,
    val wtRelease: Float = 0.4f,
    val wtFrameSize: Int = 128,
    val wtStatus: String = "جاهز (16 إطار افتراضي · كلاسيك)",
    val wtWaveformPreview: List<Float> = emptyList(),

    // Drum & Dub Brain
    val bpm: Float = 100f,
    val seqSteps: Int = 16,
    val drumKit: DrumKitType = DrumKitType.STUDIO,
    val drumPatternStyle: DrumPatternStyle = DrumPatternStyle.DUB,
    val drumPlaying: Boolean = false,
    val drumGrid: List<List<Boolean>> = emptyList(),
    val brainPlaying: Boolean = false,
    val brainFrozen: Boolean = false,
    val dubEvolve: Float = 0.30f,
    val dubGrid: List<List<Boolean>> = emptyList(),
    val riddimModes: Set<RiddimMode> = emptySet(),
    val matrixGrid: List<List<Int>> = List(8) { List(8) { -1 } },

    // FX & Tape
    val gateEnabled: Boolean = false,
    val gateThresholdDb: Float = -42f,
    val compEnabled: Boolean = true,
    val compThresholdDb: Float = -18f,
    val compRatio: Float = 4f,
    val tapeEnabled: Boolean = true,
    val tapeDivision: Float = 0.75f,
    val tapeFeedback: Float = 0.55f,
    val tapeToneHz: Float = 2500f,
    val tapeWow: Float = 0.002f,
    val tapeFlutter: Float = 0.0005f,
    val tapeMix: Float = 0.30f,
    val reverbEnabled: Boolean = true,
    val reverbMix: Float = 0.28f,
    val chorusEnabled: Boolean = false,
    val chorusMix: Float = 0.32f,
    val chorusRate: Float = 0.65f,
    val driveEnabled: Boolean = false,
    val driveAmount: Float = 1.8f,
    val crushEnabled: Boolean = false,
    val crushAmount: Float = 0.35f,
    val masterLevel: Float = 0.80f,

    // Low Latency & 0-200ms Sync Compensation
    val latencyProfile: LatencyProfile = LatencyProfile.ULTRA_LOW,
    val syncCompensationMs: Float = 0f,
    val keepAudioHot: Boolean = true,

    // Recorder & Export
    val isRecording: Boolean = false,
    val recordedFilePath: String? = null,
    val recordedStatus: String = "جاهز للتسجيل بجودة 24-bit WAV",
    val isPlayingPreview: Boolean = false,
    val statusMessage: String? = null,

    // Device File & Folder Search (Zero-permission SAF + MediaStore + Local)
    val grantedFolders: List<GrantedFolderInfo> = emptyList(),
    val fileSearchQuery: String = "",
    val fileSearchFilter: FileSearchFilter = FileSearchFilter.ALL,
    val fileSearchResults: List<DeviceFileEntry> = emptyList(),
    val isSearchingFiles: Boolean = false,
    val fileSearchStatus: String = "يعرض ملفات التطبيق والتنزيلات — أضف أي مجلد من الهاتف للبحث داخله"
)

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    val engine = AuraAudioEngine(application)
    private val midiController = AndroidMidiController(application, engine)
    private val exporter = Wav24Exporter(engine.recordRingBuffer, viewModelScope)
    private val settingsRepo = SettingsRepository(application)

    private val _uiState = MutableStateFlow(StudioUiState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()
    val telemetry: StateFlow<AudioTelemetry> = engine.telemetry

    private var recTimerJob: Job? = null
    private var fileSearchJob: Job? = null
    private var previewPlayer: MediaPlayer? = null
    private var pendingWavSamples: Pair<FloatArray, Int>? = null
    private val sessionTreeUris = linkedSetOf<Uri>()

    init {
        engine.start()
        midiController.start()
        syncGridsFromEngine()
        _uiState.update {
            it.copy(
                sf2Presets = engine.refreshSf2Presets(),
                wtWaveformPreview = engine.wavetableBank.previewWaveform(it.wtPosition).toList()
            )
        }
        refreshDeviceFiles()

        viewModelScope.launch {
            val prefs = settingsRepo.preferencesFlow.first()
            val prof = LatencyProfile.entries.getOrElse(prefs.latencyProfileOrdinal) { LatencyProfile.ULTRA_LOW }
            engine.setEngineParam(AuraAudioEngine.ParamId.DRUM_BPM, prefs.bpm)
            engine.setMasterLevel(prefs.masterLevel)
            engine.setEngineParam(AuraAudioEngine.ParamId.LATENCY_PROFILE, prof.ordinal.toFloat())
            engine.setEngineParam(AuraAudioEngine.ParamId.SYNC_COMP_MS, prefs.syncCompensationMs)
            engine.setEngineParam(AuraAudioEngine.ParamId.KEEP_AUDIO_HOT, if (prefs.keepAudioHot) 1f else 0f)
            _uiState.update {
                it.copy(
                    scaleId = prefs.scaleId,
                    rootOffset = prefs.rootOffset,
                    baseOctave = prefs.baseOctave,
                    bpm = prefs.bpm,
                    masterLevel = prefs.masterLevel,
                    latencyProfile = prof,
                    syncCompensationMs = prefs.syncCompensationMs,
                    keepAudioHot = prefs.keepAudioHot
                )
            }
        }
    }

    fun onAppBackground() = engine.onAppBackground()
    fun onAppForeground() = engine.onAppForeground()

    fun selectTab(tab: StudioTab) {
        _uiState.update { it.copy(currentTab = tab) }
    }

    fun setScale(scaleId: String) {
        panicSolo()
        _uiState.update { it.copy(scaleId = scaleId) }
        saveScalePrefs()
    }

    fun setRoot(rootOffset: Int) {
        panicSolo()
        _uiState.update { it.copy(rootOffset = rootOffset) }
        saveScalePrefs()
    }

    fun setOctave(oct: Int) {
        panicSolo()
        _uiState.update { it.copy(baseOctave = oct) }
        saveScalePrefs()
    }

    fun setSoloTargetEngine(eng: EngineId) {
        midiController.targetEngine = eng
        _uiState.update { it.copy(soloTargetEngine = eng) }
    }

    private fun saveScalePrefs() {
        val st = _uiState.value
        viewModelScope.launch { settingsRepo.saveScale(st.scaleId, st.rootOffset, st.baseOctave) }
    }

    // ============== Multi-touch MPE Solo Pads ==============
    fun onSoloPadDown(pointerId: Long, padIndex: Int, midi: Float, normX: Float, timbre: Float) {
        val st = _uiState.value
        if (st.soloHold && st.heldSoloPads.containsKey(padIndex)) {
            val held = st.heldSoloPads.getValue(padIndex)
            engine.noteOff(held.engineId, held.midi, held.channel)
            _uiState.update { it.copy(heldSoloPads = it.heldSoloPads - padIndex) }
            return
        }
        val ch = 2 + (padIndex % 13)
        val pressure = 0.35f + timbre * 0.65f
        val eng = st.soloTargetEngine
        engine.noteOn(eng, midi, pressure, ch)
        engine.updateMpe(ch, 0f, timbre, pressure)
        val active = ActivePadState(padIndex, midi, ch, eng, normX, timbre)
        _uiState.update {
            it.copy(
                activeSoloPointers = it.activeSoloPointers + (pointerId to active),
                lastBendSemis = 0f,
                lastTimbreCC = (timbre * 127).toInt()
            )
        }
    }

    fun onSoloPadMove(pointerId: Long, bendSemitones: Float, normX: Float, timbre: Float) {
        val st = _uiState.value
        val active = st.activeSoloPointers[pointerId] ?: return
        val pressure = 0.35f + timbre * 0.65f
        engine.updateMpe(active.channel, bendSemitones, timbre, pressure)
        val bendDelta = kotlin.math.abs(bendSemitones - st.lastBendSemis)
        val timbreDelta = kotlin.math.abs(timbre - active.timbre)
        val xDelta = kotlin.math.abs(normX - active.normX)
        if (bendDelta >= 0.08f || timbreDelta >= 0.02f || xDelta >= 0.02f) {
            _uiState.update {
                it.copy(
                    activeSoloPointers = it.activeSoloPointers + (pointerId to active.copy(normX = normX, timbre = timbre)),
                    lastBendSemis = bendSemitones,
                    lastTimbreCC = (timbre * 127).toInt()
                )
            }
        }
    }

    fun onSoloPadUp(pointerId: Long) {
        val active = _uiState.value.activeSoloPointers[pointerId] ?: return
        val hold = _uiState.value.soloHold
        _uiState.update { state ->
            val nextPtrs = state.activeSoloPointers - pointerId
            val nextHeld = if (hold) state.heldSoloPads + (active.padIndex to active) else state.heldSoloPads
            state.copy(activeSoloPointers = nextPtrs, heldSoloPads = nextHeld)
        }
        if (!hold) {
            engine.noteOff(active.engineId, active.midi, active.channel)
        }
    }

    fun toggleSoloHold() {
        val newHold = !_uiState.value.soloHold
        _uiState.update { it.copy(soloHold = newHold) }
        if (!newHold) panicSolo()
    }

    fun panicSolo() {
        val st = _uiState.value
        st.activeSoloPointers.values.forEach { engine.noteOff(it.engineId, it.midi, it.channel) }
        st.heldSoloPads.values.forEach { engine.noteOff(it.engineId, it.midi, it.channel) }
        _uiState.update { it.copy(activeSoloPointers = emptyMap(), heldSoloPads = emptyMap()) }
    }

    // ============== SF2 24-Pad Chromatic ==============
    fun onSf2PadDown(padIndex: Int) {
        val midi = (48 + padIndex).toFloat()
        val ch = 20 + (padIndex % 12)
        val st = _uiState.value
        if (st.sf2Hold && st.heldSf2Pads.contains(padIndex)) {
            engine.noteOff(EngineId.SF2, midi, ch)
            _uiState.update { it.copy(heldSf2Pads = it.heldSf2Pads - padIndex) }
            return
        }
        engine.noteOn(EngineId.SF2, midi, 0.90f, ch)
        if (st.sf2Hold) {
            _uiState.update { it.copy(heldSf2Pads = it.heldSf2Pads + padIndex) }
        }
    }

    fun onSf2PadUp(padIndex: Int) {
        if (_uiState.value.sf2Hold) return
        val midi = (48 + padIndex).toFloat()
        val ch = 20 + (padIndex % 12)
        engine.noteOff(EngineId.SF2, midi, ch)
    }

    fun toggleSf2Hold() {
        val newHold = !_uiState.value.sf2Hold
        _uiState.update { it.copy(sf2Hold = newHold) }
        if (!newHold) panicSf2Pads()
    }

    fun panicSf2Pads() {
        _uiState.value.heldSf2Pads.forEach { idx ->
            engine.noteOff(EngineId.SF2, (48 + idx).toFloat(), 20 + (idx % 12))
        }
        _uiState.update { it.copy(heldSf2Pads = emptySet()) }
    }

    fun panicAll() {
        panicSolo()
        panicSf2Pads()
        engine.panic(null)
    }

    // ============== Factory Presets & Synth Params ==============
    fun applyFactoryPreset(preset: FactoryPreset) {
        if (preset.targetEngine == EngineId.MPE_POLY) {
            setMpeParam(AuraAudioEngine.ParamId.MPE_WAVEFORM, preset.waveform.toFloat())
            setMpeParam(AuraAudioEngine.ParamId.MPE_MOD_RATIO, preset.modRatio)
            setMpeParam(AuraAudioEngine.ParamId.MPE_MOD_INDEX, preset.modIndex)
            setMpeParam(AuraAudioEngine.ParamId.MPE_CUTOFF, preset.cutoff)
            setMpeParam(AuraAudioEngine.ParamId.MPE_RESONANCE, preset.resonance)
            setMpeParam(AuraAudioEngine.ParamId.MPE_ATTACK, preset.attack)
            setMpeParam(AuraAudioEngine.ParamId.MPE_RELEASE, preset.release)
            setSoloTargetEngine(EngineId.MPE_POLY)
        } else if (preset.targetEngine == EngineId.DRONE) {
            setEngineParam(AuraAudioEngine.ParamId.DRONE_CUTOFF, preset.cutoff)
            setEngineParam(AuraAudioEngine.ParamId.DRONE_RES, preset.resonance)
            setEngineParam(AuraAudioEngine.ParamId.DRONE_DETUNE, preset.detune)
            setSoloTargetEngine(EngineId.DRONE)
        } else {
            // Kronos / specialized engines
            when (preset.targetEngine) {
                EngineId.MOD7 -> {
                    setEngineParam(AuraAudioEngine.ParamId.MOD7_RATIO, preset.modRatio)
                    setEngineParam(AuraAudioEngine.ParamId.MOD7_INDEX, (preset.modIndex / 36f).coerceIn(0.4f, 4.5f))
                }
                EngineId.AL1 -> {
                    setEngineParam(AuraAudioEngine.ParamId.AL1_CUTOFF, preset.cutoff)
                    setEngineParam(AuraAudioEngine.ParamId.AL1_RES, preset.resonance)
                    setEngineParam(AuraAudioEngine.ParamId.AL1_DRIFT, preset.detune)
                }
                EngineId.STR1 -> {
                    setEngineParam(AuraAudioEngine.ParamId.STR1_DAMPING, 0.72f)
                    setEngineParam(AuraAudioEngine.ParamId.STR1_BODY, 0.52f)
                }
                else -> {}
            }
            setSoloTargetEngine(preset.targetEngine)
            selectSynthTab(preset.targetEngine)
        }
        _uiState.update { it.copy(statusMessage = "تم تطبيق بريست: ${preset.label}") }
    }

    fun selectSynthTab(eng: EngineId) {
        _uiState.update { it.copy(selectedSynthTab = eng) }
    }

    fun setMpeParam(paramId: Int, value: Float) {
        engine.setEngineParam(paramId, value)
        _uiState.update {
            when (paramId) {
                AuraAudioEngine.ParamId.MPE_WAVEFORM -> it.copy(mpeWaveform = value.toInt())
                AuraAudioEngine.ParamId.MPE_MOD_RATIO -> it.copy(mpeModRatio = value)
                AuraAudioEngine.ParamId.MPE_MOD_INDEX -> it.copy(mpeModIndex = value)
                AuraAudioEngine.ParamId.MPE_CUTOFF -> it.copy(mpeCutoff = value)
                AuraAudioEngine.ParamId.MPE_RESONANCE -> it.copy(mpeResonance = value)
                AuraAudioEngine.ParamId.MPE_ATTACK -> it.copy(mpeAttack = value)
                AuraAudioEngine.ParamId.MPE_RELEASE -> it.copy(mpeRelease = value)
                AuraAudioEngine.ParamId.MPE_LEVEL -> it.copy(mpeLevel = value)
                else -> it
            }
        }
    }

    fun setEngineParam(paramId: Int, value: Float) {
        engine.setEngineParam(paramId, value)
        _uiState.update {
            when (paramId) {
                AuraAudioEngine.ParamId.AURA_RATIO -> it.copy(auraFmRatio = value)
                AuraAudioEngine.ParamId.AURA_INDEX -> it.copy(auraFmIndex = value)
                AuraAudioEngine.ParamId.FM6_INDEX -> it.copy(fm6ModIndex = value)
                AuraAudioEngine.ParamId.DRONE_CUTOFF -> it.copy(droneCutoff = value)
                AuraAudioEngine.ParamId.DRONE_DETUNE -> it.copy(droneDetune = value)
                AuraAudioEngine.ParamId.AMBIENT_SPACE -> it.copy(ambientSpace = value)
                AuraAudioEngine.ParamId.WT_POSITION -> it.copy(
                    wtPosition = value,
                    wtWaveformPreview = engine.wavetableBank.previewWaveform(value).toList()
                )
                AuraAudioEngine.ParamId.WT_ATTACK -> it.copy(wtAttack = value)
                AuraAudioEngine.ParamId.WT_RELEASE -> it.copy(wtRelease = value)
                AuraAudioEngine.ParamId.MOD7_RATIO -> it.copy(mod7Ratio = value)
                AuraAudioEngine.ParamId.MOD7_INDEX -> it.copy(mod7Index = value)
                AuraAudioEngine.ParamId.MOD7_FEEDBACK -> it.copy(mod7Feedback = value)
                AuraAudioEngine.ParamId.MOD7_SHAPE -> it.copy(mod7Shape = value)
                AuraAudioEngine.ParamId.AL1_CUTOFF -> it.copy(al1Cutoff = value)
                AuraAudioEngine.ParamId.AL1_RES -> it.copy(al1Resonance = value)
                AuraAudioEngine.ParamId.AL1_DRIFT -> it.copy(al1Drift = value)
                AuraAudioEngine.ParamId.AL1_SUB -> it.copy(al1SubMix = value)
                AuraAudioEngine.ParamId.STR1_DAMPING -> it.copy(str1Damping = value)
                AuraAudioEngine.ParamId.STR1_PICK -> it.copy(str1PickPos = value)
                AuraAudioEngine.ParamId.STR1_BODY -> it.copy(str1Body = value)
                AuraAudioEngine.ParamId.CX3_SUB16 -> it.copy(cx3Sub16 = value)
                AuraAudioEngine.ParamId.CX3_FUND8 -> it.copy(cx3Fund8 = value)
                AuraAudioEngine.ParamId.CX3_HARM -> it.copy(cx3Harm = value)
                AuraAudioEngine.ParamId.CX3_ROTARY -> it.copy(cx3RotaryRate = value)
                AuraAudioEngine.ParamId.CX3_DRIVE -> it.copy(cx3Drive = value)
                AuraAudioEngine.ParamId.EP1_TINE -> it.copy(ep1Tine = value)
                AuraAudioEngine.ParamId.EP1_BARK -> it.copy(ep1Bark = value)
                AuraAudioEngine.ParamId.EP1_NOISE -> it.copy(ep1Noise = value)
                AuraAudioEngine.ParamId.EP1_TREM -> it.copy(ep1Tremolo = value)
                else -> it
            }
        }
    }

    fun setCombiLayerEngine(engineId: EngineId?) {
        panicSolo()
        engine.setEngineParam(AuraAudioEngine.ParamId.COMBI_LAYER_ENGINE, (engineId?.ordinal ?: -1).toFloat())
        _uiState.update {
            it.copy(
                combiLayerEngine = engineId,
                statusMessage = if (engineId != null) "تم تفعيل دمج Combi مع: ${engineId.arabicLabel}" else "تم إيقاف طبقة Combi"
            )
        }
    }

    fun setCombiLayerMix(mix: Float) {
        engine.setEngineParam(AuraAudioEngine.ParamId.COMBI_LAYER_MIX, mix)
        _uiState.update { it.copy(combiLayerMix = mix) }
    }

    // ============== SF2 Loading & Dual Layer ==============
    fun selectSf2Preset(slot: Int, index: Int) {
        engine.setSf2Preset(slot, index)
        _uiState.update {
            if (slot == 0) it.copy(sf2PresetIndexA = index)
            else {
                engine.setEngineParam(AuraAudioEngine.ParamId.SF2_LAYER_ON, 1f)
                it.copy(sf2PresetIndexB = index, sf2DualLayer = true)
            }
        }
    }

    fun toggleSf2DualLayer(enabled: Boolean) {
        engine.setEngineParam(AuraAudioEngine.ParamId.SF2_LAYER_ON, if (enabled) 1f else 0f)
        _uiState.update { it.copy(sf2DualLayer = enabled) }
    }

    fun setSf2LayerMix(mix: Float) {
        engine.setEngineParam(AuraAudioEngine.ParamId.SF2_LAYER_MIX, mix)
        _uiState.update { it.copy(sf2LayerMix = mix) }
    }

    fun setSf2Cutoff(hz: Float) {
        engine.setEngineParam(AuraAudioEngine.ParamId.SF2_CUTOFF, hz)
        _uiState.update { it.copy(sf2Cutoff = hz) }
    }

    fun setSf2Resonance(q: Float) {
        engine.setEngineParam(AuraAudioEngine.ParamId.SF2_RESONANCE, q)
        _uiState.update { it.copy(sf2Resonance = q) }
    }

    fun selectWavetablePreset(preset: WavetableBankPreset) {
        engine.wavetableBank.loadPreset(preset)
        val pos = _uiState.value.wtPosition
        _uiState.update {
            it.copy(
                wtPreset = preset,
                wtStatus = "بنك جاهز: ${preset.labelAr} (${preset.desc} · 16 إطار)",
                wtWaveformPreview = engine.wavetableBank.previewWaveform(pos).toList()
            )
        }
    }

    fun loadSf2FromUri(slot: Int, uri: Uri) {
        viewModelScope.launch {
            val fileName = resolveDisplayName(uri) ?: "soundfont.sf2"
            _uiState.update { it.copy(sf2StatusText = "جاري تحليل $fileName...") }
            try {
                val presets = withContext(Dispatchers.IO) {
                    val bytes = getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("تعذر فتح الملف")
                    val parsed = Sf2Parser.parse(bytes, fileName)
                    engine.sf2BankManager.addBank(fileName, parsed)
                    engine.refreshSf2Presets()
                }
                val firstNewIdx = presets.indexOfFirst { !it.isBuiltin && it.sourceName == parsedSourceOrFallback(presets, fileName) }
                    .let { if (it >= 0) it else presets.lastIndex }
                if (slot == 0) {
                    engine.setSf2Preset(0, firstNewIdx)
                } else {
                    engine.setSf2Preset(1, firstNewIdx)
                    engine.setEngineParam(AuraAudioEngine.ParamId.SF2_LAYER_ON, 1f)
                }
                val mb = engine.sf2BankManager.totalLoadedBytes() / (1024f * 1024f)
                _uiState.update {
                    it.copy(
                        sf2Presets = presets,
                        sf2PresetIndexA = if (slot == 0) firstNewIdx else it.sf2PresetIndexA,
                        sf2PresetIndexB = if (slot == 1) firstNewIdx else it.sf2PresetIndexB,
                        sf2DualLayer = if (slot == 1) true else it.sf2DualLayer,
                        sf2UsedMb = mb,
                        sf2StatusText = "تم تحميل $fileName (${presets.size} بريست · ${"%.1f".format(mb)} MB)"
                    )
                }
            } catch (e: Throwable) {
                _uiState.update { it.copy(sf2StatusText = "خطأ: ${e.message}") }
            }
        }
    }

    private fun parsedSourceOrFallback(presets: List<Sf2Preset>, fallback: String): String =
        presets.lastOrNull { !it.isBuiltin }?.sourceName ?: fallback

    // ============== Wavetable Extraction ==============
    fun loadWavForWavetable(uri: Uri) {
        viewModelScope.launch {
            val name = resolveDisplayName(uri) ?: "sample.wav"
            _uiState.update { it.copy(wtStatus = "جاري قراءة $name...") }
            try {
                val decoded = withContext(Dispatchers.IO) {
                    val bytes = getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("تعذر فتح الملف")
                    Wav24Exporter.decodeWavMono(bytes)
                }
                pendingWavSamples = decoded.samples to decoded.sampleRate
                extractWavetable(_uiState.value.wtFrameSize, name)
            } catch (e: Throwable) {
                _uiState.update { it.copy(wtStatus = "خطأ: ${e.message}") }
            }
        }
    }

    fun setWavetableFrameSize(frameSize: Int) {
        _uiState.update { it.copy(wtFrameSize = frameSize) }
        if (pendingWavSamples != null) {
            extractWavetable(frameSize, "العينة الحالية")
        }
    }

    fun extractWavetable(frameSize: Int = _uiState.value.wtFrameSize, label: String = "العينة") {
        val src = pendingWavSamples ?: return
        viewModelScope.launch {
            val res = withContext(Dispatchers.Default) {
                WavetableExtractor.extract(src.first, src.second, frameSize)
            }
            engine.wavetableBank.setFrames(res.frames)
            _uiState.update {
                it.copy(
                    wtStatus = "$label: ${res.frames.size} إطار · f0=${"%.1f".format(res.detectedPitchHz)}Hz · دورة=${res.periodSamples}",
                    wtWaveformPreview = res.waveformPreview.toList()
                )
            }
        }
    }

    // ============== Drum / Dub Brain / Matrix ==============
    fun setBpm(bpm: Float) {
        engine.setEngineParam(AuraAudioEngine.ParamId.DRUM_BPM, bpm)
        _uiState.update { it.copy(bpm = bpm) }
        viewModelScope.launch { settingsRepo.saveTransport(bpm, _uiState.value.masterLevel) }
    }

    fun setDrumKit(kit: DrumKitType) {
        engine.setEngineParam(AuraAudioEngine.ParamId.DRUM_KIT, kit.ordinal.toFloat())
        _uiState.update { it.copy(drumKit = kit) }
    }

    fun setSeqSteps(steps: Int) {
        engine.setEngineParam(AuraAudioEngine.ParamId.DRUM_STEPS, steps.toFloat())
        _uiState.update { it.copy(seqSteps = steps) }
        viewModelScope.launch {
            delay(30)
            syncGridsFromEngine()
        }
    }

    fun toggleDrumPlaying() {
        val next = !_uiState.value.drumPlaying
        engine.setDrumPlaying(next)
        _uiState.update { it.copy(drumPlaying = next) }
    }

    fun triggerDrumVoice(voiceIdx: Int) = engine.triggerDrum(voiceIdx, 0.95f)

    fun toggleDrumStep(voiceIdx: Int, step: Int) {
        val cur = _uiState.value.drumGrid.getOrNull(voiceIdx)?.getOrNull(step) ?: false
        val next = !cur
        engine.setDrumStep(voiceIdx, step, next)
        _uiState.update { st ->
            val updated = st.drumGrid.mapIndexed { v, row ->
                if (v == voiceIdx) row.mapIndexed { s, b -> if (s == step) next else b } else row
            }
            st.copy(drumGrid = updated)
        }
    }

    fun clearDrumPattern() {
        engine.clearDrumPattern()
        _uiState.update { st ->
            st.copy(drumGrid = List(DrumAndBrainEngine.NUM_DRUM_VOICES) { List(DrumAndBrainEngine.MAX_STEPS) { false } })
        }
    }

    fun setDrumPatternStyle(style: DrumPatternStyle) {
        _uiState.update { it.copy(drumPatternStyle = style) }
    }

    fun generateDrumPattern(style: DrumPatternStyle = _uiState.value.drumPatternStyle) {
        engine.generateDrumPattern(style)
        _uiState.update {
            it.copy(
                drumPatternStyle = style,
                statusMessage = "تم توليد إيقاع: ${style.labelAr}"
            )
        }
        viewModelScope.launch {
            delay(30)
            syncGridsFromEngine()
        }
    }

    fun toggleBrainPlaying() {
        val next = !_uiState.value.brainPlaying
        engine.setBrainPlaying(next)
        _uiState.update { it.copy(brainPlaying = next) }
    }

    fun toggleBrainFreeze() {
        val next = !_uiState.value.brainFrozen
        engine.setEngineParam(AuraAudioEngine.ParamId.DUB_FREEZE, if (next) 1f else 0f)
        _uiState.update { it.copy(brainFrozen = next) }
    }

    fun setDubEvolve(v: Float) {
        engine.setEngineParam(AuraAudioEngine.ParamId.DUB_EVOLVE, v)
        _uiState.update { it.copy(dubEvolve = v) }
    }

    fun mutateDubBrain() {
        engine.mutateDubBrain()
        viewModelScope.launch {
            delay(30)
            syncGridsFromEngine()
        }
    }

    fun clearDubBrain() {
        engine.clearDubBrain()
        _uiState.update { it.copy(dubGrid = List(4) { List(DrumAndBrainEngine.MAX_STEPS) { false } }) }
    }

    fun toggleDubStep(voiceIdx: Int, step: Int) {
        val cur = _uiState.value.dubGrid.getOrNull(voiceIdx)?.getOrNull(step) ?: false
        val next = !cur
        engine.setDubStep(voiceIdx, step, next)
        _uiState.update { st ->
            val updated = st.dubGrid.mapIndexed { v, row ->
                if (v == voiceIdx) row.mapIndexed { s, b -> if (s == step) next else b } else row
            }
            st.copy(dubGrid = updated)
        }
    }

    fun toggleRiddimMode(mode: RiddimMode) {
        val cur = _uiState.value.riddimModes.contains(mode)
        val next = !cur
        engine.setRiddimMode(mode, next)
        _uiState.update { st ->
            val set = if (next) st.riddimModes + mode else st.riddimModes - mode
            st.copy(riddimModes = set)
        }
    }

    fun cycleMatrixCell(src: Int, tgt: Int) {
        val curShape = _uiState.value.matrixGrid[src][tgt]
        val nextShape = if (curShape < 0) 0 else if (curShape + 1 < LfoShape.entries.size) curShape + 1 else -1
        if (nextShape >= 0) {
            engine.toggleMatrixCell(src, tgt, nextShape)
        } else {
            // toggle off by sending -1 after turning off
            engine.toggleMatrixCell(src, tgt, -1)
        }
        viewModelScope.launch {
            delay(25)
            syncGridsFromEngine()
        }
    }

    fun randomizeMatrix() {
        engine.randomizeMatrix()
        viewModelScope.launch {
            delay(30)
            syncGridsFromEngine()
        }
    }

    fun clearMatrix() {
        engine.clearMatrix()
        _uiState.update { it.copy(matrixGrid = List(8) { List(8) { -1 } }) }
    }

    private fun syncGridsFromEngine() {
        val drumSnap = engine.getDrumPatternSnapshot().map { it.toList() }
        val dubSnap = engine.getDubPatternSnapshot().map { it.toList() }
        val matSnap = engine.getMatrixSnapshot().map { it.toList() }
        _uiState.update { it.copy(drumGrid = drumSnap, dubGrid = dubSnap, matrixGrid = matSnap) }
    }

    // ============== FX & Tape Echo ==============
    fun setFxParam(fxParamId: Int, value: Float) {
        engine.setFxParam(fxParamId, value)
        _uiState.update {
            when (fxParamId) {
                AuraAudioEngine.FxParamId.GATE_ON -> it.copy(gateEnabled = value > 0.5f)
                AuraAudioEngine.FxParamId.GATE_THRESH -> it.copy(gateThresholdDb = value)
                AuraAudioEngine.FxParamId.COMP_ON -> it.copy(compEnabled = value > 0.5f)
                AuraAudioEngine.FxParamId.COMP_THRESH -> it.copy(compThresholdDb = value)
                AuraAudioEngine.FxParamId.COMP_RATIO -> it.copy(compRatio = value)
                AuraAudioEngine.FxParamId.TAPE_ON -> it.copy(tapeEnabled = value > 0.5f)
                AuraAudioEngine.FxParamId.TAPE_DIV -> it.copy(tapeDivision = value)
                AuraAudioEngine.FxParamId.TAPE_FB -> it.copy(tapeFeedback = value)
                AuraAudioEngine.FxParamId.TAPE_TONE -> it.copy(tapeToneHz = value)
                AuraAudioEngine.FxParamId.TAPE_WOW -> it.copy(tapeWow = value)
                AuraAudioEngine.FxParamId.TAPE_FLUTTER -> it.copy(tapeFlutter = value)
                AuraAudioEngine.FxParamId.TAPE_MIX -> it.copy(tapeMix = value)
                AuraAudioEngine.FxParamId.REVERB_ON -> it.copy(reverbEnabled = value > 0.5f)
                AuraAudioEngine.FxParamId.REVERB_MIX -> it.copy(reverbMix = value)
                AuraAudioEngine.FxParamId.CHORUS_ON -> it.copy(chorusEnabled = value > 0.5f)
                AuraAudioEngine.FxParamId.CHORUS_MIX -> it.copy(chorusMix = value)
                AuraAudioEngine.FxParamId.CHORUS_RATE -> it.copy(chorusRate = value)
                AuraAudioEngine.FxParamId.DRIVE_ON -> it.copy(driveEnabled = value > 0.5f)
                AuraAudioEngine.FxParamId.DRIVE_AMOUNT -> it.copy(driveAmount = value)
                AuraAudioEngine.FxParamId.CRUSH_ON -> it.copy(crushEnabled = value > 0.5f)
                AuraAudioEngine.FxParamId.CRUSH_AMOUNT -> it.copy(crushAmount = value)
                else -> it
            }
        }
    }

    fun setLatencyProfile(profile: LatencyProfile) {
        engine.setEngineParam(AuraAudioEngine.ParamId.LATENCY_PROFILE, profile.ordinal.toFloat())
        _uiState.update { it.copy(latencyProfile = profile) }
        val st = _uiState.value
        viewModelScope.launch {
            settingsRepo.saveLatencySettings(profile.ordinal, st.syncCompensationMs, st.keepAudioHot)
        }
    }

    fun setSyncCompensationMs(ms: Float) {
        val clamped = ms.coerceIn(0f, 200f)
        engine.setEngineParam(AuraAudioEngine.ParamId.SYNC_COMP_MS, clamped)
        _uiState.update { it.copy(syncCompensationMs = clamped) }
        val st = _uiState.value
        viewModelScope.launch {
            settingsRepo.saveLatencySettings(st.latencyProfile.ordinal, clamped, st.keepAudioHot)
        }
    }

    fun setKeepAudioHot(enabled: Boolean) {
        engine.setEngineParam(AuraAudioEngine.ParamId.KEEP_AUDIO_HOT, if (enabled) 1f else 0f)
        _uiState.update { it.copy(keepAudioHot = enabled) }
        val st = _uiState.value
        viewModelScope.launch {
            settingsRepo.saveLatencySettings(st.latencyProfile.ordinal, st.syncCompensationMs, enabled)
        }
    }

    fun setMasterLevel(level: Float) {
        engine.setMasterLevel(level)
        _uiState.update { it.copy(masterLevel = level) }
        viewModelScope.launch { settingsRepo.saveTransport(_uiState.value.bpm, level) }
    }

    // ============== 24-bit WAV Recording & Export ==============
    fun startRecording() {
        val outFile = File(getApplication<Application>().cacheDir, "aura_rec_latest.wav")
        val trimMs = _uiState.value.syncCompensationMs
        if (exporter.start(outFile, engine.nativeSampleRate, trimLeadMs = trimMs)) {
            val t0 = System.currentTimeMillis()
            engine.setRecordingTelemetry(true, 0f)
            _uiState.update {
                it.copy(
                    isRecording = true,
                    recordedStatus = if (trimMs > 0.5f) "جاري التسجيل 24-bit (تعويض ${trimMs.toInt()}ms)..." else "جاري التسجيل 24-bit..."
                )
            }
            recTimerJob?.cancel()
            recTimerJob = viewModelScope.launch {
                while (isActive && exporter.isRecording.get()) {
                    val sec = (System.currentTimeMillis() - t0) / 1000f
                    engine.setRecordingTelemetry(true, sec)
                    delay(150)
                }
            }
        }
    }

    fun stopRecording() {
        viewModelScope.launch {
            recTimerJob?.cancel()
            val file = exporter.stop()
            engine.setRecordingTelemetry(false, 0f)
            if (file != null && file.exists()) {
                val kb = file.length() / 1024f
                _uiState.update {
                    it.copy(
                        isRecording = false,
                        recordedFilePath = file.absolutePath,
                        recordedStatus = "جاهز: ${"%.1f".format(kb)} KB (24-bit Stereo WAV)"
                    )
                }
            } else {
                _uiState.update { it.copy(isRecording = false, recordedStatus = "لم يتم تسجيل صوت") }
            }
        }
    }

    fun togglePreviewPlayback() {
        val path = _uiState.value.recordedFilePath ?: return
        val existing = previewPlayer
        if (existing != null && existing.isPlaying) {
            existing.stop()
            existing.release()
            previewPlayer = null
            _uiState.update { it.copy(isPlayingPreview = false) }
            return
        }
        try {
            previewPlayer?.release()
            previewPlayer = MediaPlayer().apply {
                setDataSource(path)
                prepare()
                setOnCompletionListener {
                    it.release()
                    previewPlayer = null
                    _uiState.update { s -> s.copy(isPlayingPreview = false) }
                }
                start()
            }
            _uiState.update { it.copy(isPlayingPreview = true) }
        } catch (e: Throwable) {
            _uiState.update { it.copy(recordedStatus = "تعذر التشغيل: ${e.message}") }
        }
    }

    fun exportRecordedWavToUri(uri: Uri) {
        val path = _uiState.value.recordedFilePath ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    Wav24Exporter.copyFileToStream(File(path), out)
                }
                _uiState.update { it.copy(recordedStatus = "تم تصدير ملف WAV بنجاح") }
            } catch (e: Throwable) {
                _uiState.update { it.copy(recordedStatus = "فشل التصدير: ${e.message}") }
            }
        }
    }

    fun saveRecordedWavToDownloads(onNeedSafPicker: () -> Unit) {
        val path = _uiState.value.recordedFilePath ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            onNeedSafPicker()
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val app = getApplication<Application>()
                val fileName = "aura_studio_${System.currentTimeMillis() / 1000}.wav"
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "audio/wav")
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/AURA Studio")
                }
                val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("تعذر الإنشاء في التنزيلات")
                app.contentResolver.openOutputStream(uri)?.use { out ->
                    Wav24Exporter.copyFileToStream(File(path), out)
                }
                _uiState.update { it.copy(recordedStatus = "تم الحفظ في: التنزيلات (Downloads/AURA Studio/$fileName)") }
                refreshDeviceFiles()
            } catch (e: Throwable) {
                _uiState.update { it.copy(recordedStatus = "فشل الحفظ: ${e.message}") }
            }
        }
    }

    fun saveWorkletHtmlToDownloads(onNeedSafPicker: () -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            onNeedSafPicker()
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val app = getApplication<Application>()
                val fileName = "aura_multi_worklet_v4.html"
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/html")
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/AURA Studio")
                }
                val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("تعذر الإنشاء في التنزيلات")
                app.assets.open("web/aura_multi_worklet.html").use { input ->
                    app.contentResolver.openOutputStream(uri)?.use { out ->
                        input.copyTo(out)
                    }
                }
                _uiState.update {
                    it.copy(statusMessage = "تم حفظ الصفحة في: التنزيلات (Downloads/AURA Studio/$fileName)")
                }
                refreshDeviceFiles()
            } catch (e: Throwable) {
                _uiState.update { it.copy(statusMessage = "فشل حفظ الصفحة: ${e.message}") }
            }
        }
    }

    fun exportWorkletHtmlToUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                getApplication<Application>().assets.open("web/aura_multi_worklet.html").use { input ->
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                        input.copyTo(out)
                    }
                }
                _uiState.update { it.copy(statusMessage = "تم تصدير نسخة HTML AudioWorklet بنجاح") }
            } catch (e: Throwable) {
                _uiState.update { it.copy(statusMessage = "فشل تصدير HTML: ${e.message}") }
            }
        }
    }

    fun createShareHtmlIntent(): Intent? {
        return try {
            val app = getApplication<Application>()
            val cacheFile = File(app.cacheDir, "aura_multi_worklet_v4.html")
            app.assets.open("web/aura_multi_worklet.html").use { input ->
                cacheFile.outputStream().use { out -> input.copyTo(out) }
            }
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", cacheFile)
            Intent(Intent.ACTION_SEND).apply {
                type = "text/html"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }.let { Intent.createChooser(it, "مشاركة أو فتح صفحة AudioWorklet") }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } catch (_: Throwable) {
            null
        }
    }

    fun createShareWavIntent(): Intent? {
        val path = _uiState.value.recordedFilePath ?: return null
        return try {
            val app = getApplication<Application>()
            val src = File(path)
            if (!src.exists()) return null
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", src)
            Intent(Intent.ACTION_SEND).apply {
                type = "audio/wav"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }.let { Intent.createChooser(it, "مشاركة ملف الصوت 24-bit WAV") }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } catch (_: Throwable) {
            null
        }
    }

    // ============== Device File & Folder Search (Zero-Permission SAF) ==============
    fun onFolderTreeGranted(treeUri: Uri) {
        val app = getApplication<Application>()
        sessionTreeUris.add(treeUri)
        DeviceFileExplorer.takeFolderPermission(app, treeUri)
        refreshDeviceFiles()
    }

    fun removeGrantedFolder(treeUri: Uri) {
        val app = getApplication<Application>()
        sessionTreeUris.removeAll { it.toString() == treeUri.toString() }
        DeviceFileExplorer.releaseFolderPermission(app, treeUri)
        refreshDeviceFiles()
    }

    fun updateFileSearchQuery(query: String) {
        _uiState.update { it.copy(fileSearchQuery = query) }
        refreshDeviceFiles()
    }

    fun updateFileSearchFilter(filter: FileSearchFilter) {
        _uiState.update { it.copy(fileSearchFilter = filter) }
        refreshDeviceFiles()
    }

    fun refreshDeviceFiles() {
        fileSearchJob?.cancel()
        fileSearchJob = viewModelScope.launch {
            val app = getApplication<Application>()
            val snapshotQuery = _uiState.value.fileSearchQuery
            val snapshotFilter = _uiState.value.fileSearchFilter
            val snapshotSessionUris = sessionTreeUris.toSet()
            _uiState.update { it.copy(isSearchingFiles = true) }

            val (folders, searchResult) = withContext(Dispatchers.IO) {
                val granted = DeviceFileExplorer.getGrantedFolders(app, snapshotSessionUris)
                val res = DeviceFileExplorer.searchAllSources(
                    context = app,
                    sessionTreeUris = snapshotSessionUris,
                    query = snapshotQuery,
                    filter = snapshotFilter
                )
                granted to res
            }

            val folderHint = if (folders.isEmpty()) " (أضف مجلد هاتف لتوسيع البحث)" else " (${folders.size} مجلدات)"
            val truncNote = if (searchResult.truncated) " · عرض أول ${searchResult.entries.size}" else ""
            _uiState.update {
                it.copy(
                    grantedFolders = folders,
                    fileSearchResults = searchResult.entries,
                    isSearchingFiles = false,
                    fileSearchStatus = "تم العثور على ${searchResult.entries.size} ملف (فُحص ${searchResult.scannedEntriesCount} عنصر)$folderHint$truncNote"
                )
            }
        }
    }

    fun loadFoundSf2(slot: Int, entry: DeviceFileEntry) {
        loadSf2FromUri(slot, entry.uri)
        _uiState.update { it.copy(statusMessage = "تم إرسال ${entry.name} إلى SF2 ${if (slot == 0) "A" else "B"}") }
    }

    fun loadFoundWav(entry: DeviceFileEntry) {
        loadWavForWavetable(entry.uri)
        _uiState.update { it.copy(statusMessage = "تم إرسال ${entry.name} إلى مستخرج Wavetable") }
    }

    private fun resolveShareableUri(entry: DeviceFileEntry): Uri? {
        return if (entry.uri.scheme == "file") {
            val file = entry.uri.path?.let(::File) ?: return null
            val app = getApplication<Application>()
            FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
        } else {
            entry.uri
        }
    }

    fun createOpenFileIntent(entry: DeviceFileEntry): Intent? {
        return try {
            val safeUri = resolveShareableUri(entry) ?: return null
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(safeUri, entry.mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }.let { Intent.createChooser(it, "فتح ${entry.name}") }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } catch (_: Throwable) {
            null
        }
    }

    fun createShareFileIntent(entry: DeviceFileEntry): Intent? {
        return try {
            val safeUri = resolveShareableUri(entry) ?: return null
            Intent(Intent.ACTION_SEND).apply {
                type = entry.mimeType.ifBlank { "*/*" }
                putExtra(Intent.EXTRA_STREAM, safeUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }.let { Intent.createChooser(it, "مشاركة ${entry.name}") }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return getApplication<Application>().contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    }

    override fun onCleared() {
        super.onCleared()
        fileSearchJob?.cancel()
        previewPlayer?.release()
        midiController.stop()
        engine.stop()
    }
}
