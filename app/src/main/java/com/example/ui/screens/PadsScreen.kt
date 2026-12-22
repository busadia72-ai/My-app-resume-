package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.audio.engine.EngineId
import com.example.audio.engine.FactoryPresets
import com.example.audio.engine.MusicalScales
import com.example.ui.StudioUiState
import com.example.ui.StudioViewModel
import com.example.ui.components.LocalShowPicker
import com.example.ui.components.PickerSheetData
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PadsScreen(
    state: StudioUiState,
    viewModel: StudioViewModel,
    modifier: Modifier = Modifier
) {
    val currentScale = remember(state.scaleId) {
        MusicalScales.ALL.firstOrNull { it.id == state.scaleId } ?: MusicalScales.ALL.first()
    }
    val padNotes = remember(currentScale, state.rootOffset, state.baseOctave) {
        val startMidi = (state.baseOctave + 1) * 12 + state.rootOffset
        buildList {
            for (oct in 0..1) {
                currentScale.intervals.forEachIndexed { deg, iv ->
                    add(Triple(startMidi + oct * 12 + iv, oct, deg))
                }
            }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Quick Factory Presets Strip
        item {
            StudioSectionCard(title = "بريستات سريعة (AURA Factory)", accentColor = ElectricCyan) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FactoryPresets.ALL.forEach { preset ->
                        FilterChip(
                            selected = false,
                            onClick = { viewModel.applyFactoryPreset(preset) },
                            label = { Text(preset.label, style = MaterialTheme.typography.bodyMedium) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("preset_${preset.id}"),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = StudioSurfaceElevated,
                                labelColor = MaterialTheme.colorScheme.onSurface
                            )
                        )
                    }
                }
            }
        }

        // Solo MPE Pads (Arabic Maqam + XY/Pressure Expression)
        item {
            StudioSectionCard(
                title = "لوحة Solo MPE — المقامات والتعبير ثنائي المحور",
                accentColor = DubViolet,
                headerAction = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = { viewModel.toggleSoloHold() },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("solo_hold_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (state.soloHold) ElectricCyan else StudioSurfaceElevated,
                                contentColor = if (state.soloHold) StudioObsidianBg else MaterialTheme.colorScheme.onSurface
                            )
                        ) {
                            Text("Hold")
                        }
                        OutlinedButton(
                            onClick = { viewModel.panicAll() },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("solo_panic_button"),
                            border = BorderStroke(1.dp, SignalCrimson)
                        ) {
                            Text("Panic", color = SignalCrimson)
                        }
                    }
                }
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SelectorDropdown(
                        label = "المقام: ${currentScale.nameAr}",
                        testTag = "scale_selector",
                        options = MusicalScales.ALL.map { it.id to "${it.nameAr} (${it.group.title})" },
                        onSelect = { viewModel.setScale(it) }
                    )
                    SelectorDropdown(
                        label = "الركوز: ${MusicalScales.ROOTS[state.rootOffset]}",
                        testTag = "root_selector",
                        options = MusicalScales.ROOTS.mapIndexed { idx, r -> idx to r },
                        onSelect = { viewModel.setRoot(it) }
                    )
                    SelectorDropdown(
                        label = "Oct ${state.baseOctave}-${state.baseOctave + 1}",
                        testTag = "octave_selector",
                        options = listOf(3 to "Oct 3-4", 4 to "Oct 4-5"),
                        onSelect = { viewModel.setOctave(it) }
                    )
                    SelectorDropdown(
                        label = "المحرك: ${state.soloTargetEngine.shortCode}",
                        testTag = "target_engine_selector",
                        options = listOf(
                            EngineId.MPE_POLY,
                            EngineId.SF2,
                            EngineId.MOD7,
                            EngineId.AL1,
                            EngineId.STR1,
                            EngineId.CX3,
                            EngineId.EP1,
                            EngineId.AURA_FM,
                            EngineId.FM6,
                            EngineId.DRONE,
                            EngineId.AMBIENT,
                            EngineId.WAVETABLE
                        ).map { it to it.arabicLabel },
                        onSelect = { viewModel.setSoloTargetEngine(it) }
                    )
                    SelectorDropdown(
                        label = "Combi: ${state.combiLayerEngine?.shortCode ?: "Off"}",
                        testTag = "combi_layer_selector",
                        options = listOf<Pair<EngineId?, String>>(null to "إيقاف (محرك واحد)") + listOf(
                            EngineId.SF2,
                            EngineId.EP1,
                            EngineId.CX3,
                            EngineId.AL1,
                            EngineId.MOD7,
                            EngineId.STR1,
                            EngineId.WAVETABLE,
                            EngineId.DRONE
                        ).map { it to "دمج + ${it.arabicLabel}" },
                        onSelect = { viewModel.setCombiLayerEngine(it) }
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (state.combiLayerEngine != null) {
                    com.example.ui.components.LabeledSlider(
                        label = "مزج Combi (${state.soloTargetEngine.shortCode} + ${state.combiLayerEngine.shortCode})",
                        value = state.combiLayerMix,
                        valueRange = 0.05f..1f,
                        formattedValue = "${(state.combiLayerMix * 100).toInt()}%",
                        testTag = "combi_layer_mix_slider",
                        onValueChange = { viewModel.setCombiLayerMix(it) }
                    )
                }

                // MPE Live Telemetry strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(StudioObsidianBg)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val activeCount = state.activeSoloPointers.size + state.heldSoloPads.size
                    Text("أصوات: $activeCount", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
                    Text(
                        "X Bend: ${if (state.lastBendSemis >= 0) "+" else ""}${"%.2f".format(state.lastBendSemis)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = WarmAmber
                    )
                    Text("Y CC74: ${state.lastTimbreCC}", style = MaterialTheme.typography.labelMedium, color = EmeraldMeter)
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Multi-column MPE Pad Grid
                val columns = 4
                val rows = (padNotes.size + columns - 1) / columns
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (r in 0 until rows) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (c in 0 until columns) {
                                val idx = r * columns + c
                                if (idx < padNotes.size) {
                                    val (midi, oct, deg) = padNotes[idx]
                                    val activeState = state.activeSoloPointers.values.firstOrNull { it.padIndex == idx }
                                        ?: state.heldSoloPads[idx]
                                    MpeTouchPad(
                                        padIndex = idx,
                                        midi = midi,
                                        octaveIndex = oct,
                                        isRoot = deg == 0,
                                        isActive = activeState != null,
                                        normX = activeState?.normX ?: 0.5f,
                                        timbre = activeState?.timbre ?: 0f,
                                        onDown = { ptrId, nx, tb -> viewModel.onSoloPadDown(ptrId, idx, midi, nx, tb) },
                                        onMove = { ptrId, bend, nx, tb -> viewModel.onSoloPadMove(ptrId, bend, nx, tb) },
                                        onUp = { ptrId -> viewModel.onSoloPadUp(ptrId) },
                                        modifier = Modifier.weight(1f)
                                    )
                                } else {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }

        // SF2 24-Pad Chromatic Matrix (C3 - B4)
        item {
            StudioSectionCard(
                title = "لوحة SF2 الكروماتيك — 24 مفتاحاً (C3-B4)",
                accentColor = EmeraldMeter,
                headerAction = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = { viewModel.toggleSf2Hold() },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("sf2_hold_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (state.sf2Hold) EmeraldMeter else StudioSurfaceElevated,
                                contentColor = if (state.sf2Hold) StudioObsidianBg else MaterialTheme.colorScheme.onSurface
                            )
                        ) {
                            Text("Hold")
                        }
                        OutlinedButton(
                            onClick = { viewModel.panicSf2Pads() },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("sf2_panic_button")
                        ) {
                            Text("إيقاف")
                        }
                    }
                }
            ) {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val cols = if (maxWidth > 600.dp) 12 else 6
                    val rows = 24 / cols
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (r in 0 until rows) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                for (c in 0 until cols) {
                                    val idx = r * cols + c
                                    val midi = 48 + idx
                                    val noteName = MusicalScales.ROOTS[idx % 12]
                                    val oct = (midi / 12) - 1
                                    val isHeld = state.heldSf2Pads.contains(idx)
                                    ChromaticSf2Pad(
                                        label = "$noteName$oct",
                                        isRootC = noteName == "C",
                                        isHeld = isHeld,
                                        onDown = { viewModel.onSf2PadDown(idx) },
                                        onUp = { viewModel.onSf2PadUp(idx) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("sf2_pad_$idx")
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

@Composable
private fun MpeTouchPad(
    padIndex: Int,
    midi: Float,
    octaveIndex: Int,
    isRoot: Boolean,
    isActive: Boolean,
    normX: Float,
    timbre: Float,
    onDown: (Long, Float, Float) -> Unit,
    onMove: (Long, Float, Float, Float) -> Unit,
    onUp: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val label = remember(midi) { MusicalScales.formatMidi(midi) }
    var padSize by remember { mutableStateOf(IntSize(100, 100)) }
    val borderColor = when {
        isActive -> ElectricCyan
        isRoot -> WarmAmber.copy(alpha = 0.7f)
        else -> StudioBorder
    }

    Surface(
        modifier = modifier
            .height(76.dp)
            .onSizeChanged { padSize = it }
            .testTag("solo_pad_$padIndex")
            .pointerInput(padIndex, midi) {
                awaitEachGesture {
                    var startX = 0f
                    var trackedPointerId = -1L
                    while (true) {
                        val event = awaitPointerEvent()
                        for (change in event.changes) {
                            val w = padSize.width.coerceAtLeast(1).toFloat()
                            val h = padSize.height.coerceAtLeast(1).toFloat()
                            val nx = (change.position.x / w).coerceIn(0f, 1f)
                            val tb = (1f - change.position.y / h).coerceIn(0f, 1f)
                            if (change.changedToDown() && trackedPointerId == -1L) {
                                trackedPointerId = change.id.value
                                startX = change.position.x
                                change.consume()
                                onDown(trackedPointerId, nx, tb)
                            } else if (change.id.value == trackedPointerId) {
                                if (change.changedToUp() || !change.pressed) {
                                    change.consume()
                                    onUp(trackedPointerId)
                                    trackedPointerId = -1L
                                } else {
                                    val dx = ((change.position.x - startX) / (w * 0.9f)).coerceIn(-1f, 1f)
                                    change.consume()
                                    onMove(trackedPointerId, dx * 12f, nx, tb)
                                }
                            }
                        }
                        if (event.changes.all { !it.pressed }) break
                    }
                }
            },
        shape = RoundedCornerShape(10.dp),
        color = if (isRoot) Color(0xFF211B11) else StudioSurfaceElevated,
        border = BorderStroke(if (isActive) 1.5.dp else 1.dp, borderColor)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Timbre Y fill bar
            if (isActive) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height((76f * timbre.coerceIn(0.05f, 1f)).dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(ElectricCyan.copy(alpha = 0.25f), EmeraldMeter.copy(alpha = 0.38f))
                            )
                        )
                )
                // Glowing XY cursor dot
                Box(
                    modifier = Modifier
                        .offset {
                            val xPx = (normX.coerceIn(0.08f, 0.92f) * padSize.width).roundToInt() - 10
                            val yPx = ((1f - timbre.coerceIn(0.08f, 0.92f)) * padSize.height).roundToInt() - 10
                            IntOffset(xPx, yPx)
                        }
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(6.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("#${padIndex + 1}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = if (isRoot) "أساس" else if (label.isQuarterTone) "¼" else "O${octaveIndex + 1}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isRoot || label.isQuarterTone) WarmAmber else ElectricCyan
                    )
                }
                Text(
                    text = label.western,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
                Text(
                    text = label.arabic,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
            }
        }
    }
}

@Composable
private fun ChromaticSf2Pad(
    label: String,
    isRootC: Boolean,
    isHeld: Boolean,
    onDown: () -> Unit,
    onUp: () -> Unit,
    modifier: Modifier = Modifier
) {
    var pressed by remember { mutableStateOf(false) }
    val active = pressed || isHeld
    Surface(
        modifier = modifier
            .height(54.dp)
            .pointerInput(label) {
                awaitEachGesture {
                    while (true) {
                        val ev = awaitPointerEvent()
                        for (ch in ev.changes) {
                            if (ch.changedToDown()) {
                                pressed = true
                                ch.consume()
                                onDown()
                            } else if (ch.changedToUp() || !ch.pressed) {
                                if (pressed) {
                                    pressed = false
                                    ch.consume()
                                    onUp()
                                }
                            }
                        }
                        if (ev.changes.all { !it.pressed }) break
                    }
                }
            },
        shape = RoundedCornerShape(8.dp),
        color = when {
            active -> EmeraldMeter.copy(alpha = 0.28f)
            isRootC -> Color(0xFF211B11)
            else -> StudioSurfaceElevated
        },
        border = BorderStroke(1.dp, if (active) EmeraldMeter else if (isRootC) WarmAmber.copy(alpha = 0.6f) else StudioBorder)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (active) EmeraldMeter else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
fun <T> SelectorDropdown(
    label: String,
    testTag: String,
    options: List<Pair<T, String>>,
    onSelect: (T) -> Unit
) {
    val showPicker = LocalShowPicker.current
    Surface(
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag(testTag)
            .clickable {
                showPicker(
                    PickerSheetData(
                        title = label,
                        labels = options.map { it.second },
                        onSelectIndex = { idx ->
                            options.getOrNull(idx)?.let { onSelect(it.first) }
                        }
                    )
                )
            },
        shape = RoundedCornerShape(8.dp),
        color = StudioSurfaceElevated,
        border = BorderStroke(1.dp, StudioBorder)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
