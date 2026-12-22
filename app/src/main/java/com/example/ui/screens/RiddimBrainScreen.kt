package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.core.AudioTelemetry
import com.example.audio.engine.DrumAndBrainEngine
import com.example.audio.engine.DrumKitType
import com.example.audio.engine.DrumPatternStyle
import com.example.audio.engine.LfoShape
import com.example.audio.engine.RiddimMode
import com.example.ui.StudioUiState
import com.example.ui.StudioViewModel
import com.example.ui.components.LabeledSlider
import com.example.ui.components.StudioSectionCard
import com.example.ui.theme.DubViolet
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldMeter
import com.example.ui.theme.SignalCrimson
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioObsidianBg
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.WarmAmber
import kotlin.math.roundToInt

private val MATRIX_SOURCES = listOf("LFO1", "LFO2", "ENV", "VEL", "RND", "AT", "MOD", "DRIFT")
private val MATRIX_TARGETS = listOf("PITCH", "CUT", "RES", "AMP", "PAN", "FM", "TAPE", "REV")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RiddimBrainScreen(
    state: StudioUiState,
    telemetry: AudioTelemetry,
    viewModel: StudioViewModel,
    modifier: Modifier = Modifier
) {
    val activeSteps = state.seqSteps.coerceIn(8, DrumAndBrainEngine.MAX_STEPS)

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1) RIDDIM 16-Voice Drum Sequencer
        item {
            StudioSectionCard(
                title = "منظم إيقاعات RIDDIM — 16 صوتاً متزامناً",
                accentColor = WarmAmber,
                headerAction = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = { viewModel.toggleDrumPlaying() },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("drum_play_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (state.drumPlaying) EmeraldMeter else WarmAmber,
                                contentColor = StudioObsidianBg
                            )
                        ) {
                            Text(if (state.drumPlaying) "إيقاف" else "تشغيل")
                        }
                        OutlinedButton(
                            onClick = { viewModel.clearDrumPattern() },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("drum_clear_button")
                        ) {
                            Text("مسح")
                        }
                    }
                }
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SelectorDropdown(
                        label = "الطقم: ${state.drumKit.label}",
                        testTag = "drum_kit_selector",
                        options = DrumKitType.entries.map { it to it.label },
                        onSelect = { viewModel.setDrumKit(it) }
                    )
                    SelectorDropdown(
                        label = "الخطوات: $activeSteps",
                        testTag = "drum_steps_selector",
                        options = listOf(8, 10, 12, 16).map { it to "$it خطوة" },
                        onSelect = { viewModel.setSeqSteps(it) }
                    )
                    Button(
                        onClick = { viewModel.generateDrumPattern() },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("drum_generate_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricCyan,
                            contentColor = StudioObsidianBg
                        )
                    ) {
                        Text("توليد إيقاع")
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DrumPatternStyle.entries.forEach { style ->
                        FilterChip(
                            selected = state.drumPatternStyle == style,
                            onClick = {
                                viewModel.setDrumPatternStyle(style)
                                viewModel.generateDrumPattern(style)
                            },
                            label = { Text(style.labelAr) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("drum_style_${style.name.lowercase()}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = WarmAmber,
                                selectedLabelColor = StudioObsidianBg
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                LabeledSlider(
                    label = "السرعة (BPM)",
                    value = state.bpm,
                    valueRange = 60f..200f,
                    formattedValue = "${state.bpm.roundToInt()} BPM",
                    testTag = "bpm_slider",
                    onValueChange = { viewModel.setBpm(it.roundToInt().toFloat()) }
                )

                Spacer(modifier = Modifier.height(6.dp))

                // Scrollable 16-voice step matrix
                val hScroll = rememberScrollState()
                Row(modifier = Modifier.fillMaxWidth()) {
                    // Fixed voice trigger labels column
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Spacer(modifier = Modifier.height(22.dp))
                        DrumAndBrainEngine.DRUM_VOICE_NAMES.forEachIndexed { vIdx, name ->
                            Surface(
                                modifier = Modifier
                                    .width(86.dp)
                                    .height(48.dp)
                                    .testTag("drum_voice_trigger_$vIdx")
                                    .clickable { viewModel.triggerDrumVoice(vIdx) },
                                shape = RoundedCornerShape(6.dp),
                                color = StudioSurfaceElevated,
                                border = BorderStroke(1.dp, StudioBorder)
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 6.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    Text(
                                        text = name,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = WarmAmber,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    // Horizontally scrollable steps
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(hScroll),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // Step index header
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (s in 0 until activeSteps) {
                                val isCurrent = state.drumPlaying && telemetry.currentDrumStep == s
                                Box(
                                    modifier = Modifier
                                        .width(48.dp)
                                        .height(22.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(if (isCurrent) ElectricCyan.copy(alpha = 0.28f) else Color.Transparent),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${s + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isCurrent) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            }
                        }

                        // Voice step rows
                        for (vIdx in 0 until DrumAndBrainEngine.NUM_DRUM_VOICES) {
                            val row = state.drumGrid.getOrNull(vIdx) ?: emptyList()
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                for (s in 0 until activeSteps) {
                                    val on = row.getOrNull(s) == true
                                    val isPlayhead = state.drumPlaying && telemetry.currentDrumStep == s
                                    val beatGroupAccent = (s % 4 == 0)
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(
                                                when {
                                                    on && isPlayhead -> ElectricCyan
                                                    on -> WarmAmber
                                                    isPlayhead -> ElectricCyan.copy(alpha = 0.22f)
                                                    beatGroupAccent -> StudioSurfaceElevated
                                                    else -> StudioObsidianBg
                                                }
                                            )
                                            .testTag("drum_step_${vIdx}_$s")
                                            .clickable { viewModel.toggleDrumStep(vIdx, s) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (on) {
                                            Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .clip(RoundedCornerShape(5.dp))
                                                    .background(StudioObsidianBg.copy(alpha = 0.65f))
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2) Dub Brain Euclidean Sequencer & Auto-Accompaniment
        item {
            StudioSectionCard(
                title = "Dub Brain + Auto-Accompaniment (إقليدي)",
                accentColor = DubViolet,
                headerAction = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = { viewModel.toggleBrainPlaying() },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("brain_play_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (state.brainPlaying) EmeraldMeter else DubViolet,
                                contentColor = StudioObsidianBg
                            )
                        ) {
                            Text(if (state.brainPlaying) "إيقاف" else "تشغيل")
                        }
                        OutlinedButton(
                            onClick = { viewModel.toggleBrainFreeze() },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("brain_freeze_button"),
                            border = BorderStroke(1.dp, if (state.brainFrozen) ElectricCyan else StudioBorder)
                        ) {
                            Text(
                                text = if (state.brainFrozen) "مجمّد" else "Freeze",
                                color = if (state.brainFrozen) ElectricCyan else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { viewModel.mutateDubBrain() },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("brain_mutate_button")
                    ) {
                        Text("توليد إقليدي")
                    }
                    OutlinedButton(
                        onClick = { viewModel.clearDubBrain() },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("brain_clear_button")
                    ) {
                        Text("تصفير")
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                LabeledSlider(
                    label = "تطور النمط (Evolve)",
                    value = state.dubEvolve,
                    valueRange = 0f..1f,
                    formattedValue = "${(state.dubEvolve * 100).roundToInt()}%",
                    testTag = "dub_evolve_slider",
                    onValueChange = { viewModel.setDubEvolve(it) }
                )

                Text(
                    text = "المرافقة الآلية (Auto-Accompaniment)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RiddimMode.entries.forEach { mode ->
                        val selected = state.riddimModes.contains(mode)
                        FilterChip(
                            selected = selected,
                            onClick = { viewModel.toggleRiddimMode(mode) },
                            label = { Text(mode.label) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("riddim_mode_${mode.name.lowercase()}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = DubViolet,
                                selectedLabelColor = StudioObsidianBg
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                val dubScroll = rememberScrollState()
                Row(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        DrumAndBrainEngine.DUB_VOICE_NAMES.forEach { label ->
                            Box(
                                modifier = Modifier
                                    .width(68.dp)
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(StudioSurfaceElevated)
                                    .padding(horizontal = 8.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Text(label, style = MaterialTheme.typography.labelMedium, color = DubViolet)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(dubScroll),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        for (vIdx in 0 until 4) {
                            val row = state.dubGrid.getOrNull(vIdx) ?: emptyList()
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                for (s in 0 until activeSteps) {
                                    val on = row.getOrNull(s) == true
                                    val isPlayhead = state.brainPlaying && telemetry.currentDubStep == s
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(
                                                when {
                                                    on && isPlayhead -> ElectricCyan
                                                    on -> DubViolet
                                                    isPlayhead -> ElectricCyan.copy(alpha = 0.22f)
                                                    else -> StudioObsidianBg
                                                }
                                            )
                                            .testTag("dub_step_${vIdx}_$s")
                                            .clickable { viewModel.toggleDubStep(vIdx, s) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "${s + 1}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (on) StudioObsidianBg else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3) 8x8 LFO Modulation Matrix
        item {
            StudioSectionCard(
                title = "مصفوفة التعديل (8×8 LFO Matrix)",
                accentColor = ElectricCyan,
                headerAction = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.randomizeMatrix() },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("matrix_random_button")
                        ) {
                            Text("عشوائي")
                        }
                        OutlinedButton(
                            onClick = { viewModel.clearMatrix() },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("matrix_clear_button")
                        ) {
                            Text("مسح", color = SignalCrimson)
                        }
                    }
                }
            ) {
                Text(
                    text = "اضغط على أي تقاطع للتبديل بين الموجات (Sine / Tri / Saw / Pulse / S&H) — تتحكم مباشرة في SF2 وWavetable ومحركات Kronos (MOD-7 / AL-1 / STR-1 / CX-3 / EP-1)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))

                val matrixScroll = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(matrixScroll),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Header row (Targets)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            Text("S\\T", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        MATRIX_TARGETS.forEach { tgt ->
                            Box(
                                modifier = Modifier
                                    .width(52.dp)
                                    .height(28.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(tgt, style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                            }
                        }
                    }

                    // 8x8 cells
                    for (src in 0 until 8) {
                        val row = state.matrixGrid.getOrNull(src) ?: List(8) { -1 }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(StudioSurfaceElevated),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(MATRIX_SOURCES[src], style = MaterialTheme.typography.labelSmall, color = WarmAmber)
                            }
                            for (tgt in 0 until 8) {
                                val shapeIdx = row.getOrNull(tgt) ?: -1
                                val shape = LfoShape.entries.getOrNull(shapeIdx)
                                Surface(
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .width(52.dp)
                                        .height(48.dp)
                                        .testTag("matrix_cell_${src}_$tgt")
                                        .clickable { viewModel.cycleMatrixCell(src, tgt) },
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (shape != null) ElectricCyan.copy(alpha = 0.24f) else StudioObsidianBg,
                                    border = BorderStroke(1.dp, if (shape != null) ElectricCyan else StudioBorder)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = shape?.label ?: "—",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (shape != null) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
