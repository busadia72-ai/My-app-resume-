package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.audio.core.AudioTelemetry
import com.example.ui.theme.DubViolet
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldMeter
import com.example.ui.theme.SignalCrimson
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.WarmAmber

data class PickerSheetData(
    val title: String,
    val labels: List<String>,
    val onSelectIndex: (Int) -> Unit
)

val LocalShowPicker = compositionLocalOf<(PickerSheetData) -> Unit> { {} }
val LocalOpenWorkletPreview = compositionLocalOf<() -> Unit> { {} }

@Composable
fun TelemetryHeaderBar(
    telemetry: AudioTelemetry,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = StudioSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, StudioBorder)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "AURA STUDIO",
                        style = MaterialTheme.typography.titleSmall,
                        color = ElectricCyan,
                        fontWeight = FontWeight.Bold
                    )
                    StatusPill(
                        text = if (telemetry.isIdleSleeping) "IDLE" else if (telemetry.estimatedLatencyMs <= 8.5f) "ULTRA-LOW" else if (telemetry.isLowLatencyMode) "LOW-LAT" else "PCM-F32",
                        color = if (telemetry.isIdleSleeping) WarmAmber else EmeraldMeter
                    )
                    StatusPill(
                        text = telemetry.outputRouteLabel,
                        color = if (telemetry.isBluetoothOutput) WarmAmber else ElectricCyan
                    )
                    if (telemetry.syncCompensationMs >= 1f) {
                        StatusPill(text = "COMP ${telemetry.syncCompensationMs.toInt()}ms", color = DubViolet)
                    }
                    if (telemetry.midiDeviceName != null) {
                        StatusPill(text = "MIDI", color = DubViolet)
                    }
                    if (telemetry.isRecording) {
                        StatusPill(text = "REC ${"%.1f".format(telemetry.recordingSeconds)}s", color = SignalCrimson)
                    }
                }
                Text(
                    text = "${"%.1f".format(telemetry.estimatedLatencyMs)}ms · ${telemetry.sampleRate / 1000}kHz",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (telemetry.estimatedLatencyMs <= 8.5f) EmeraldMeter else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MetricChip("VOICES", "${telemetry.activeVoices}/${telemetry.maxVoices}")
                MetricChip("SLICE", "${telemetry.bufferFrames}f")
                MetricChip("TRACK", "${telemetry.trackBufferFrames}f")
                MetricChip("CPU", "${"%.1f".format(telemetry.cpuLoadPercent)}%")
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PeakMeterBar(label = "L", level = telemetry.peakLeft, modifier = Modifier.weight(1f))
                PeakMeterBar(label = "R", level = telemetry.peakRight, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun MetricChip(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text = value, style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
    }
}

@Composable
fun PeakMeterBar(label: String, level: Float, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(StudioSurfaceElevated)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(level.coerceIn(0f, 1f))
                    .height(6.dp)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(EmeraldMeter, WarmAmber, SignalCrimson)
                        )
                    )
            )
        }
    }
}

@Composable
fun StudioSectionCard(
    title: String,
    accentColor: Color = StudioBorder,
    modifier: Modifier = Modifier,
    headerAction: @Composable (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = StudioSurface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                headerAction?.invoke()
            }
            Spacer(modifier = Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
fun LabeledSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    formattedValue: String,
    testTag: String,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(text = formattedValue, style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag),
            colors = SliderDefaults.colors(
                thumbColor = ElectricCyan,
                activeTrackColor = ElectricCyan,
                inactiveTrackColor = StudioSurfaceElevated
            )
        )
    }
}
