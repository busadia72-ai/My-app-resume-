package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.audio.engine.AuraAudioEngine
import com.example.audio.engine.EngineId
import com.example.audio.engine.WavetableBankPreset
import com.example.ui.StudioUiState
import com.example.ui.StudioViewModel
import com.example.ui.components.LabeledSlider
import com.example.ui.components.StudioSectionCard
import com.example.ui.theme.DubViolet
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldMeter
import com.example.ui.theme.StudioObsidianBg
import com.example.ui.theme.StudioSurfaceElevated

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SamplerSynthScreen(
    state: StudioUiState,
    viewModel: StudioViewModel,
    modifier: Modifier = Modifier
) {
    val sf2PickerA = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.loadSf2FromUri(0, uri)
    }
    val sf2PickerB = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.loadSf2FromUri(1, uri)
    }
    val wavPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.loadWavForWavetable(uri)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // SoundFont 2 Dual-Bank A/B Loader
        item {
            StudioSectionCard(title = "SoundFont 2 — دمج بنكين (Int16 RAM Budget)", accentColor = EmeraldMeter) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { sf2PickerA.launch(arrayOf("*/*")) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("load_sf2_a_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldMeter, contentColor = StudioObsidianBg)
                    ) {
                        Text("فتح SF2 A")
                    }
                    val presetAName = state.sf2Presets.getOrNull(state.sf2PresetIndexA)?.name ?: "مدمج"
                    SelectorDropdown(
                        label = "A: $presetAName",
                        testTag = "sf2_preset_a_selector",
                        options = state.sf2Presets.mapIndexed { idx, p -> idx to "${p.sourceName} · ${p.name}" },
                        onSelect = { viewModel.selectSf2Preset(0, it) }
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { sf2PickerB.launch(arrayOf("*/*")) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("load_sf2_b_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = DubViolet, contentColor = StudioObsidianBg)
                    ) {
                        Text("فتح SF2 B")
                    }
                    val presetBName = state.sf2Presets.getOrNull(state.sf2PresetIndexB)?.name ?: "اختياري"
                    SelectorDropdown(
                        label = "B: $presetBName",
                        testTag = "sf2_preset_b_selector",
                        options = state.sf2Presets.mapIndexed { idx, p -> idx to "${p.sourceName} · ${p.name}" },
                        onSelect = { viewModel.selectSf2Preset(1, it) }
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = state.sf2DualLayer,
                        onCheckedChange = { viewModel.toggleSf2DualLayer(it) },
                        modifier = Modifier.testTag("sf2_dual_layer_checkbox")
                    )
                    Text("تفعيل الطبقة المزدوجة A+B", style = MaterialTheme.typography.bodyMedium)
                }

                if (state.sf2DualLayer) {
                    LabeledSlider(
                        label = "مزج الطبقة B (Layer Mix)",
                        value = state.sf2LayerMix,
                        valueRange = 0f..1f,
                        formattedValue = "${(state.sf2LayerMix * 100).toInt()}%",
                        testTag = "sf2_layer_mix_slider",
                        onValueChange = { viewModel.setSf2LayerMix(it) }
                    )
                }

                LabeledSlider(
                    label = "فلتر السامبلر (SF2 Cutoff)",
                    value = state.sf2Cutoff,
                    valueRange = 180f..16000f,
                    formattedValue = "${state.sf2Cutoff.toInt()} Hz",
                    testTag = "sf2_cutoff_slider",
                    onValueChange = { viewModel.setSf2Cutoff(it) }
                )
                LabeledSlider(
                    label = "رنين السامبلر (SF2 Resonance)",
                    value = state.sf2Resonance,
                    valueRange = 0.5f..8f,
                    formattedValue = "${"%.1f".format(state.sf2Resonance)}",
                    testTag = "sf2_res_slider",
                    onValueChange = { viewModel.setSf2Resonance(it) }
                )

                Text(
                    text = state.sf2StatusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Wavetable Extractor
        item {
            StudioSectionCard(title = "مستخرج Wavetable (YIN + Radix-2 FFT)", accentColor = DubViolet) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { wavPicker.launch(arrayOf("audio/wav", "audio/*", "*/*")) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("load_wav_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = DubViolet, contentColor = StudioObsidianBg)
                    ) {
                        Text("تحميل WAV")
                    }
                    SelectorDropdown(
                        label = "${state.wtFrameSize} عينة",
                        testTag = "wt_framesize_selector",
                        options = listOf(64 to "64", 128 to "128", 256 to "256"),
                        onSelect = { viewModel.setWavetableFrameSize(it) }
                    )
                    OutlinedButton(
                        onClick = { viewModel.extractWavetable() },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("wt_extract_button")
                    ) {
                        Text("استخراج")
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = "بنوك جاهزة فورية (Open-Source DSP)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WavetableBankPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = state.wtPreset == preset,
                            onClick = { viewModel.selectWavetablePreset(preset) },
                            label = { Text(preset.labelAr) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("wt_preset_${preset.name.lowercase()}")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Waveform Preview Canvas
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(StudioObsidianBg)
                        .padding(4.dp)
                ) {
                    val pts = state.wtWaveformPreview
                    if (pts.isEmpty()) {
                        Text(
                            text = state.wtStatus,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    } else {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val path = Path()
                            val midY = size.height / 2f
                            val stepX = size.width / (pts.size - 1).coerceAtLeast(1)
                            pts.forEachIndexed { idx, v ->
                                val x = idx * stepX
                                val y = midY - v * (midY - 4f)
                                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                            }
                            drawPath(path, color = ElectricCyan, style = Stroke(width = 2.5f))
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(state.wtStatus, style = MaterialTheme.typography.labelSmall, color = ElectricCyan)

                LabeledSlider(
                    label = "موقع الموجة (Wavetable Morph)",
                    value = state.wtPosition,
                    valueRange = 0f..1f,
                    formattedValue = "${"%.2f".format(state.wtPosition)}",
                    testTag = "wt_position_slider",
                    onValueChange = { viewModel.setEngineParam(AuraAudioEngine.ParamId.WT_POSITION, it) }
                )
            }
        }

        // Engine Parameters Inspector
        item {
            StudioSectionCard(title = "معاملات المحركات الصوتية", accentColor = ElectricCyan) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        EngineId.MPE_POLY,
                        EngineId.MOD7,
                        EngineId.AL1,
                        EngineId.STR1,
                        EngineId.CX3,
                        EngineId.EP1,
                        EngineId.AURA_FM,
                        EngineId.FM6,
                        EngineId.DRONE,
                        EngineId.AMBIENT
                    ).forEach { eng ->
                        FilterChip(
                            selected = state.selectedSynthTab == eng,
                            onClick = { viewModel.selectSynthTab(eng) },
                            label = { Text(eng.arabicLabel) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("synth_tab_${eng.name.lowercase()}")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                when (state.selectedSynthTab) {
                    EngineId.MPE_POLY -> {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("Saw", "Tri", "Sine", "Sq", "Pluck", "Fold", "Super").forEachIndexed { idx, wName ->
                                FilterChip(
                                    selected = state.mpeWaveform == idx,
                                    onClick = { viewModel.setMpeParam(AuraAudioEngine.ParamId.MPE_WAVEFORM, idx.toFloat()) },
                                    label = { Text(wName) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("mpe_wave_$idx")
                                )
                            }
                        }
                        LabeledSlider("التردد القاطع (ZDF-SVF Cutoff)", state.mpeCutoff, 80f..12000f, "${state.mpeCutoff.toInt()} Hz", "mpe_cutoff_slider") {
                            viewModel.setMpeParam(AuraAudioEngine.ParamId.MPE_CUTOFF, it)
                        }
                        LabeledSlider("الرنين (Resonance Q)", state.mpeResonance, 0.5f..10f, "${"%.1f".format(state.mpeResonance)}", "mpe_res_slider") {
                            viewModel.setMpeParam(AuraAudioEngine.ParamId.MPE_RESONANCE, it)
                        }
                        LabeledSlider("نسبة FM (Mod Ratio)", state.mpeModRatio, 0.25f..6f, "${"%.2f".format(state.mpeModRatio)}", "mpe_ratio_slider") {
                            viewModel.setMpeParam(AuraAudioEngine.ParamId.MPE_MOD_RATIO, it)
                        }
                        LabeledSlider("عمق FM (Mod Index)", state.mpeModIndex, 0f..200f, "${state.mpeModIndex.toInt()}", "mpe_index_slider") {
                            viewModel.setMpeParam(AuraAudioEngine.ParamId.MPE_MOD_INDEX, it)
                        }
                        LabeledSlider("الهجوم (Attack)", state.mpeAttack, 0.005f..1.5f, "${(state.mpeAttack * 1000).toInt()} ms", "mpe_attack_slider") {
                            viewModel.setMpeParam(AuraAudioEngine.ParamId.MPE_ATTACK, it)
                        }
                        LabeledSlider("الإطلاق (Release)", state.mpeRelease, 0.03f..2.5f, "${(state.mpeRelease * 1000).toInt()} ms", "mpe_release_slider") {
                            viewModel.setMpeParam(AuraAudioEngine.ParamId.MPE_RELEASE, it)
                        }
                    }
                    EngineId.AURA_FM -> {
                        LabeledSlider("FM Ratio", state.auraFmRatio, 0.25f..6f, "${"%.2f".format(state.auraFmRatio)}", "aurafm_ratio_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.AURA_RATIO, it)
                        }
                        LabeledSlider("FM Index", state.auraFmIndex, 0f..200f, "${state.auraFmIndex.toInt()}", "aurafm_index_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.AURA_INDEX, it)
                        }
                    }
                    EngineId.FM6 -> {
                        LabeledSlider("6-Op Mod Index", state.fm6ModIndex, 0f..10f, "${"%.1f".format(state.fm6ModIndex)}", "fm6_index_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.FM6_INDEX, it)
                        }
                    }
                    EngineId.DRONE -> {
                        LabeledSlider("Drone Cutoff", state.droneCutoff, 80f..8000f, "${state.droneCutoff.toInt()} Hz", "drone_cutoff_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.DRONE_CUTOFF, it)
                        }
                        LabeledSlider("Harmonic Detune", state.droneDetune, 0f..1f, "${"%.2f".format(state.droneDetune)}", "drone_detune_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.DRONE_DETUNE, it)
                        }
                    }
                    EngineId.AMBIENT -> {
                        LabeledSlider("Ambient Space", state.ambientSpace, 0f..1f, "${(state.ambientSpace * 100).toInt()}%", "ambient_space_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.AMBIENT_SPACE, it)
                        }
                    }
                    EngineId.MOD7 -> {
                        LabeledSlider("MOD-7 VPM Ratio", state.mod7Ratio, 0.25f..8f, "${"%.2f".format(state.mod7Ratio)}", "mod7_ratio_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.MOD7_RATIO, it)
                        }
                        LabeledSlider("MOD-7 VPM Index", state.mod7Index, 0f..5f, "${"%.2f".format(state.mod7Index)}", "mod7_index_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.MOD7_INDEX, it)
                        }
                        LabeledSlider("MOD-7 Feedback", state.mod7Feedback, 0f..0.9f, "${(state.mod7Feedback * 100).toInt()}%", "mod7_feedback_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.MOD7_FEEDBACK, it)
                        }
                        LabeledSlider("MOD-7 Waveshape", state.mod7Shape, 0f..1f, "${(state.mod7Shape * 100).toInt()}%", "mod7_shape_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.MOD7_SHAPE, it)
                        }
                    }
                    EngineId.AL1 -> {
                        LabeledSlider("AL-1 Analog Cutoff (24dB)", state.al1Cutoff, 80f..12000f, "${state.al1Cutoff.toInt()} Hz", "al1_cutoff_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.AL1_CUTOFF, it)
                        }
                        LabeledSlider("AL-1 Resonance", state.al1Resonance, 0.5f..8.5f, "${"%.1f".format(state.al1Resonance)}", "al1_res_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.AL1_RES, it)
                        }
                        LabeledSlider("AL-1 Analog Drift", state.al1Drift, 0f..1f, "${(state.al1Drift * 100).toInt()}%", "al1_drift_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.AL1_DRIFT, it)
                        }
                        LabeledSlider("AL-1 Sub Oscillator", state.al1SubMix, 0f..1f, "${(state.al1SubMix * 100).toInt()}%", "al1_sub_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.AL1_SUB, it)
                        }
                    }
                    EngineId.STR1 -> {
                        LabeledSlider("STR-1 Brightness / Damping", state.str1Damping, 0.1f..0.98f, "${(state.str1Damping * 100).toInt()}%", "str1_damping_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.STR1_DAMPING, it)
                        }
                        LabeledSlider("STR-1 Pick Position", state.str1PickPos, 0.08f..0.48f, "${(state.str1PickPos * 100).toInt()}%", "str1_pick_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.STR1_PICK, it)
                        }
                        LabeledSlider("STR-1 Body Resonance", state.str1Body, 0f..1f, "${(state.str1Body * 100).toInt()}%", "str1_body_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.STR1_BODY, it)
                        }
                    }
                    EngineId.CX3 -> {
                        LabeledSlider("CX-3 Drawbar 16' (Sub)", state.cx3Sub16, 0f..1f, "${(state.cx3Sub16 * 100).toInt()}%", "cx3_sub16_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.CX3_SUB16, it)
                        }
                        LabeledSlider("CX-3 Drawbar 8' (Main)", state.cx3Fund8, 0f..1f, "${(state.cx3Fund8 * 100).toInt()}%", "cx3_fund8_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.CX3_FUND8, it)
                        }
                        LabeledSlider("CX-3 Harmonics (4'-1')", state.cx3Harm, 0f..1f, "${(state.cx3Harm * 100).toInt()}%", "cx3_harm_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.CX3_HARM, it)
                        }
                        LabeledSlider("CX-3 Rotary Speed", state.cx3RotaryRate, 0.2f..7.5f, "${"%.1f".format(state.cx3RotaryRate)} Hz", "cx3_rotary_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.CX3_ROTARY, it)
                        }
                        LabeledSlider("CX-3 Tube Drive", state.cx3Drive, 0f..1f, "${(state.cx3Drive * 100).toInt()}%", "cx3_drive_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.CX3_DRIVE, it)
                        }
                    }
                    EngineId.EP1 -> {
                        LabeledSlider("EP-1 Tine Bell", state.ep1Tine, 0f..1f, "${(state.ep1Tine * 100).toInt()}%", "ep1_tine_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.EP1_TINE, it)
                        }
                        LabeledSlider("EP-1 Bark / Drive", state.ep1Bark, 0f..1f, "${(state.ep1Bark * 100).toInt()}%", "ep1_bark_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.EP1_BARK, it)
                        }
                        LabeledSlider("EP-1 Hammer Noise", state.ep1Noise, 0f..1f, "${(state.ep1Noise * 100).toInt()}%", "ep1_noise_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.EP1_NOISE, it)
                        }
                        LabeledSlider("EP-1 Stereo Tremolo", state.ep1Tremolo, 0f..1f, "${(state.ep1Tremolo * 100).toInt()}%", "ep1_trem_slider") {
                            viewModel.setEngineParam(AuraAudioEngine.ParamId.EP1_TREM, it)
                        }
                    }
                    else -> {}
                }
            }
        }
    }
}
