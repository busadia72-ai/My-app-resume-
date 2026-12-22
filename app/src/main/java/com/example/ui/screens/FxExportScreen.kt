package com.example.ui.screens

import android.annotation.SuppressLint
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.audio.core.AudioTelemetry
import com.example.audio.engine.AuraAudioEngine.FxParamId
import com.example.audio.engine.LatencyProfile
import com.example.data.DeviceFileExplorer
import com.example.data.FileSearchFilter
import com.example.ui.StudioUiState
import com.example.ui.StudioViewModel
import com.example.ui.components.LabeledSlider
import com.example.ui.components.LocalOpenWorkletPreview
import com.example.ui.components.StudioSectionCard
import com.example.ui.theme.DubViolet
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldMeter
import com.example.ui.theme.SignalCrimson
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioObsidianBg
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.WarmAmber
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FxExportScreen(
    state: StudioUiState,
    telemetry: AudioTelemetry,
    viewModel: StudioViewModel,
    modifier: Modifier = Modifier
) {
    val openWorkletPreview = LocalOpenWorkletPreview.current
    val context = LocalContext.current

    val wavExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("audio/wav")
    ) { uri ->
        if (uri != null) viewModel.exportRecordedWavToUri(uri)
    }

    val htmlExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/html")
    ) { uri ->
        if (uri != null) viewModel.exportWorkletHtmlToUri(uri)
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) viewModel.onFolderTreeGranted(uri)
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("fx_lazy_column"),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 0) Ultra-Low Latency (~5-8ms) & 0-200ms Sync Compensation
        item {
            StudioSectionCard(
                title = "الاستجابة الفائقة (5-8ms) وتعويض المزامنة (0-200ms)",
                accentColor = ElectricCyan
            ) {
                Text(
                    text = "المسار: ${telemetry.outputRouteLabel} · Buffer: ${"%.1f".format(telemetry.estimatedLatencyMs)} ms (${telemetry.trackBufferFrames}f) · قياس فعلي: ${"%.1f".format(telemetry.measuredPipelineLatencyMs)} ms · تقطّع: ${telemetry.underrunCount}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (telemetry.isBluetoothOutput) WarmAmber else EmeraldMeter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(StudioObsidianBg)
                        .padding(8.dp)
                )

                Spacer(modifier = Modifier.height(8.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LatencyProfile.entries.forEach { prof ->
                        FilterChip(
                            selected = state.latencyProfile == prof,
                            onClick = { viewModel.setLatencyProfile(prof) },
                            label = { Text(prof.arabicLabel) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("latency_profile_${prof.name.lowercase()}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = EmeraldMeter,
                                selectedLabelColor = StudioObsidianBg
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("إبقاء الصوت نشطاً (إيقاظ 0ms)", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = state.keepAudioHot,
                        onCheckedChange = { viewModel.setKeepAudioHot(it) },
                        modifier = Modifier.testTag("keep_audio_hot_switch")
                    )
                }

                LabeledSlider(
                    label = "تعويض المزامنة / البلوتوث والتسجيل",
                    value = state.syncCompensationMs,
                    valueRange = 0f..200f,
                    formattedValue = "${state.syncCompensationMs.roundToInt()} ms",
                    testTag = "sync_comp_slider",
                    onValueChange = { viewModel.setSyncCompensationMs(it.roundToInt().toFloat()) }
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(0f to "0ms سلكي", 8f to "8ms استوديو", 32f to "32ms عادي", 150f to "150ms بلوتوث", 200f to "200ms أقصى").forEach { (ms, title) ->
                        FilterChip(
                            selected = state.syncCompensationMs.roundToInt() == ms.toInt(),
                            onClick = { viewModel.setSyncCompensationMs(ms) },
                            label = { Text(title) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("sync_preset_${ms.toInt()}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ElectricCyan,
                                selectedLabelColor = StudioObsidianBg
                            )
                        )
                    }
                }
            }
        }

        // 1) DUB Tape Echo
        item {
            StudioSectionCard(
                title = "صدى الشريط (DUB Tape Echo — Cubic + Wow/Flutter)",
                accentColor = WarmAmber,
                headerAction = {
                    Switch(
                        checked = state.tapeEnabled,
                        onCheckedChange = { viewModel.setFxParam(FxParamId.TAPE_ON, if (it) 1f else 0f) },
                        modifier = Modifier.testTag("tape_enabled_switch")
                    )
                }
            ) {
                LabeledSlider(
                    label = "تقسيم الإيقاع (Beat Div)",
                    value = state.tapeDivision,
                    valueRange = 0.25f..2.0f,
                    formattedValue = "${"%.2f".format(state.tapeDivision)}×",
                    testTag = "tape_div_slider",
                    onValueChange = { viewModel.setFxParam(FxParamId.TAPE_DIV, it) }
                )
                LabeledSlider(
                    label = "الارتداد (Feedback)",
                    value = state.tapeFeedback,
                    valueRange = 0f..0.95f,
                    formattedValue = "${(state.tapeFeedback * 100).roundToInt()}%",
                    testTag = "tape_feedback_slider",
                    onValueChange = { viewModel.setFxParam(FxParamId.TAPE_FB, it) }
                )
                LabeledSlider(
                    label = "لون الشريط (LPF Tone)",
                    value = state.tapeToneHz,
                    valueRange = 250f..9000f,
                    formattedValue = "${state.tapeToneHz.roundToInt()} Hz",
                    testTag = "tape_tone_slider",
                    onValueChange = { viewModel.setFxParam(FxParamId.TAPE_TONE, it) }
                )
                LabeledSlider(
                    label = "تمايل الشريط (Wow 0.7Hz)",
                    value = state.tapeWow,
                    valueRange = 0f..0.01f,
                    formattedValue = "${"%.4f".format(state.tapeWow)}",
                    testTag = "tape_wow_slider",
                    onValueChange = { viewModel.setFxParam(FxParamId.TAPE_WOW, it) }
                )
                LabeledSlider(
                    label = "رفرفة الشريط (Flutter 6.3Hz)",
                    value = state.tapeFlutter,
                    valueRange = 0f..0.004f,
                    formattedValue = "${"%.4f".format(state.tapeFlutter)}",
                    testTag = "tape_flutter_slider",
                    onValueChange = { viewModel.setFxParam(FxParamId.TAPE_FLUTTER, it) }
                )
                LabeledSlider(
                    label = "نسبة المزج (Tape Mix)",
                    value = state.tapeMix,
                    valueRange = 0f..1f,
                    formattedValue = "${(state.tapeMix * 100).roundToInt()}%",
                    testTag = "tape_mix_slider",
                    onValueChange = { viewModel.setFxParam(FxParamId.TAPE_MIX, it) }
                )
            }
        }

        // 1b) Character FX: Stereo Chorus + Console Drive + Lo-Fi Decimate/Bitcrush
        item {
            StudioSectionCard(
                title = "التلوين الصوتي (Chorus + Drive + Lo-Fi Crush)",
                accentColor = ElectricCyan
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("كورس ستيريو (Stereo Chorus / Ensemble)", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = state.chorusEnabled,
                        onCheckedChange = { viewModel.setFxParam(FxParamId.CHORUS_ON, if (it) 1f else 0f) },
                        modifier = Modifier.testTag("chorus_enabled_switch")
                    )
                }
                if (state.chorusEnabled) {
                    LabeledSlider(
                        label = "مزج الكورس (Chorus Mix)",
                        value = state.chorusMix,
                        valueRange = 0f..1f,
                        formattedValue = "${(state.chorusMix * 100).roundToInt()}%",
                        testTag = "chorus_mix_slider",
                        onValueChange = { viewModel.setFxParam(FxParamId.CHORUS_MIX, it) }
                    )
                    LabeledSlider(
                        label = "سرعة الكورس (Rate)",
                        value = state.chorusRate,
                        valueRange = 0.1f..4.0f,
                        formattedValue = "${"%.2f".format(state.chorusRate)} Hz",
                        testTag = "chorus_rate_slider",
                        onValueChange = { viewModel.setFxParam(FxParamId.CHORUS_RATE, it) }
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("تشبّع تناظري دافئ (Console Drive)", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = state.driveEnabled,
                        onCheckedChange = { viewModel.setFxParam(FxParamId.DRIVE_ON, if (it) 1f else 0f) },
                        modifier = Modifier.testTag("drive_enabled_switch")
                    )
                }
                if (state.driveEnabled) {
                    LabeledSlider(
                        label = "قوة التشبّع (Drive)",
                        value = state.driveAmount,
                        valueRange = 1f..6f,
                        formattedValue = "${"%.1f".format(state.driveAmount)}×",
                        testTag = "drive_amount_slider",
                        onValueChange = { viewModel.setFxParam(FxParamId.DRIVE_AMOUNT, it) }
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("تخشين لو-فاي (Decimate / Bitcrush)", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = state.crushEnabled,
                        onCheckedChange = { viewModel.setFxParam(FxParamId.CRUSH_ON, if (it) 1f else 0f) },
                        modifier = Modifier.testTag("crush_enabled_switch")
                    )
                }
                if (state.crushEnabled) {
                    LabeledSlider(
                        label = "شدة التخفيض (Lo-Fi Amount)",
                        value = state.crushAmount,
                        valueRange = 0f..1f,
                        formattedValue = "${(state.crushAmount * 100).roundToInt()}%",
                        testTag = "crush_amount_slider",
                        onValueChange = { viewModel.setFxParam(FxParamId.CRUSH_AMOUNT, it) }
                    )
                }
            }
        }

        // 2) Master FX Rack (True Gate, Bus Compressor, Algorithmic Reverb, Master Level)
        item {
            StudioSectionCard(
                title = "سلسلة الماستر (Gate + Bus Comp + Reverb + Limiter)",
                accentColor = DubViolet
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("بوابة الضجيج الحقيقية (True Noise Gate)", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = state.gateEnabled,
                        onCheckedChange = { viewModel.setFxParam(FxParamId.GATE_ON, if (it) 1f else 0f) },
                        modifier = Modifier.testTag("gate_enabled_switch")
                    )
                }
                if (state.gateEnabled) {
                    LabeledSlider(
                        label = "حد البوابة (Gate Threshold)",
                        value = state.gateThresholdDb,
                        valueRange = -70f..-10f,
                        formattedValue = "${state.gateThresholdDb.roundToInt()} dB",
                        testTag = "gate_thresh_slider",
                        onValueChange = { viewModel.setFxParam(FxParamId.GATE_THRESH, it) }
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("ضاغط الباص (Bus Compressor)", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = state.compEnabled,
                        onCheckedChange = { viewModel.setFxParam(FxParamId.COMP_ON, if (it) 1f else 0f) },
                        modifier = Modifier.testTag("comp_enabled_switch")
                    )
                }
                if (state.compEnabled) {
                    LabeledSlider(
                        label = "حد الضغط (Threshold)",
                        value = state.compThresholdDb,
                        valueRange = -40f..0f,
                        formattedValue = "${state.compThresholdDb.roundToInt()} dB",
                        testTag = "comp_thresh_slider",
                        onValueChange = { viewModel.setFxParam(FxParamId.COMP_THRESH, it) }
                    )
                    LabeledSlider(
                        label = "نسبة الضغط (Ratio)",
                        value = state.compRatio,
                        valueRange = 1f..16f,
                        formattedValue = "${"%.1f".format(state.compRatio)}:1",
                        testTag = "comp_ratio_slider",
                        onValueChange = { viewModel.setFxParam(FxParamId.COMP_RATIO, it) }
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("صدى القاعة الستيريو (Algorithmic Reverb)", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = state.reverbEnabled,
                        onCheckedChange = { viewModel.setFxParam(FxParamId.REVERB_ON, if (it) 1f else 0f) },
                        modifier = Modifier.testTag("reverb_enabled_switch")
                    )
                }
                if (state.reverbEnabled) {
                    LabeledSlider(
                        label = "نسبة الصدى (Reverb Mix)",
                        value = state.reverbMix,
                        valueRange = 0f..0.9f,
                        formattedValue = "${(state.reverbMix * 100).roundToInt()}%",
                        testTag = "reverb_mix_slider",
                        onValueChange = { viewModel.setFxParam(FxParamId.REVERB_MIX, it) }
                    )
                }

                LabeledSlider(
                    label = "مستوى الماستر (Master Output)",
                    value = state.masterLevel,
                    valueRange = 0f..1f,
                    formattedValue = "${(state.masterLevel * 100).roundToInt()}%",
                    testTag = "master_level_slider",
                    onValueChange = { viewModel.setMasterLevel(it) }
                )
            }
        }

        // 3) 24-bit WAV Recorder & SAF Export
        item {
            StudioSectionCard(title = "مسجل وتصدير 24-bit Stereo WAV", accentColor = EmeraldMeter) {
                Text(
                    text = if (state.isRecording) "جاري التسجيل: ${"%.1f".format(telemetry.recordingSeconds)} ثانية" else state.recordedStatus,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (state.isRecording) SignalCrimson else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(StudioObsidianBg)
                        .padding(10.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (state.isRecording) viewModel.stopRecording() else viewModel.startRecording()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("wav_record_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isRecording) SignalCrimson else EmeraldMeter,
                            contentColor = if (state.isRecording) MaterialTheme.colorScheme.onError else StudioObsidianBg
                        )
                    ) {
                        Text(if (state.isRecording) "إيقاف التسجيل" else "بدء تسجيل 24-bit")
                    }

                    OutlinedButton(
                        onClick = { viewModel.togglePreviewPlayback() },
                        enabled = !state.isRecording && state.recordedFilePath != null,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("wav_preview_button")
                    ) {
                        Text(if (state.isPlayingPreview) "إيقاف المعاينة" else "تشغيل المعاينة")
                    }

                    OutlinedButton(
                        onClick = { viewModel.saveRecordedWavToDownloads { wavExportLauncher.launch("aura_studio_24bit.wav") } },
                        enabled = !state.isRecording && state.recordedFilePath != null,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("wav_export_button")
                    ) {
                        Text("حفظ في التنزيلات (WAV)")
                    }

                    OutlinedButton(
                        onClick = { viewModel.createShareWavIntent()?.let { context.startActivity(it) } },
                        enabled = !state.isRecording && state.recordedFilePath != null,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("wav_share_button")
                    ) {
                        Text("مشاركة WAV")
                    }
                }
            }
        }

        // 4) HTML5 WebAudio + AudioWorklet Edition (Preview + Export)
        item {
            StudioSectionCard(title = "نسخة الويب المحمولة — WebAudio AudioWorklet v4.0", accentColor = ElectricCyan) {
                Text(
                    text = "نسخة HTML مستقلة تعمل بمحرك AudioWorkletProcessor وساعة Lookahead ومخزن SF2 Int16 مضغوط، جاهزة للمعاينة الفورية أو الحفظ في التنزيلات.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { openWorkletPreview() },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("open_worklet_preview_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = StudioObsidianBg)
                    ) {
                        Text("معاينة نسخة WebAudio")
                    }
                    OutlinedButton(
                        onClick = { viewModel.saveWorkletHtmlToDownloads { htmlExportLauncher.launch("aura_multi_worklet_v4.html") } },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("export_worklet_html_button"),
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.7f))
                    ) {
                        Text("حفظ في التنزيلات (HTML)", color = ElectricCyan)
                    }
                    OutlinedButton(
                        onClick = { viewModel.createShareHtmlIntent()?.let { context.startActivity(it) } },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("share_worklet_html_button")
                    ) {
                        Text("مشاركة / فتح")
                    }
                    OutlinedButton(
                        onClick = { htmlExportLauncher.launch("aura_multi_worklet_v4.html") },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("export_worklet_saf_button")
                    ) {
                        Text("مجلد مخصص...")
                    }
                }

                if (state.statusMessage != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = state.statusMessage,
                        style = MaterialTheme.typography.labelMedium,
                        color = EmeraldMeter
                    )
                }
            }
        }

        // 5) Device File & Folder Search (Zero-permission SAF + Downloads + App Cache)
        item {
            StudioSectionCard(
                title = "باحث الملفات في الهاتف وأي مجلد",
                accentColor = WarmAmber,
                headerAction = {
                    IconButton(
                        onClick = { viewModel.refreshDeviceFiles() },
                        modifier = Modifier.testTag("file_search_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "تحديث نتائج البحث",
                            tint = ElectricCyan
                        )
                    }
                }
            ) {
                Text(
                    text = "اختر أي مجلد من هاتفك (مثل Downloads أو Documents أو Music أو بطاقة SD) للبحث داخل جميع مجلداته الفرعية عن أي ملف، مع عرض ملفات التنزيلات والتسجيلات تلقائياً.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { folderPickerLauncher.launch(null) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("pick_device_folder_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = WarmAmber,
                            contentColor = StudioObsidianBg
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("إضافة مجلد للبحث")
                    }

                    if (state.isSearchingFiles) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            color = ElectricCyan,
                            strokeWidth = 2.dp
                        )
                    }
                }

                if (state.grantedFolders.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        state.grantedFolders.forEachIndexed { idx, folder ->
                            InputChip(
                                selected = true,
                                onClick = { viewModel.refreshDeviceFiles() },
                                label = {
                                    Text(
                                        text = folder.displayName,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                trailingIcon = {
                                    IconButton(
                                        onClick = { viewModel.removeGrantedFolder(folder.uri) },
                                        modifier = Modifier.testTag("remove_folder_button_$idx")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "إزالة المجلد ${folder.displayName}",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("granted_folder_chip_$idx"),
                                colors = InputChipDefaults.inputChipColors(
                                    selectedContainerColor = StudioSurfaceElevated,
                                    selectedLabelColor = ElectricCyan
                                )
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = state.fileSearchQuery,
                    onValueChange = { viewModel.updateFileSearchQuery(it) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("device_file_search_input"),
                    singleLine = true,
                    placeholder = { Text("ابحث بالاسم أو الامتداد (مثال: aura أو sf2 أو wav أو apk)") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "أيقونة البحث",
                            tint = ElectricCyan
                        )
                    },
                    trailingIcon = {
                        if (state.fileSearchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { viewModel.updateFileSearchQuery("") },
                                modifier = Modifier.testTag("clear_file_search_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "مسح البحث"
                                )
                            }
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = StudioBorder,
                        focusedContainerColor = StudioObsidianBg,
                        unfocusedContainerColor = StudioObsidianBg
                    )
                )

                Spacer(modifier = Modifier.height(8.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FileSearchFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = state.fileSearchFilter == filter,
                            onClick = { viewModel.updateFileSearchFilter(filter) },
                            label = { Text(filter.labelAr) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("file_filter_${filter.name.lowercase()}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ElectricCyan,
                                selectedLabelColor = StudioObsidianBg
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = state.fileSearchStatus,
                    style = MaterialTheme.typography.labelSmall,
                    color = EmeraldMeter
                )
                Spacer(modifier = Modifier.height(8.dp))

                if (state.fileSearchResults.isEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = StudioObsidianBg,
                        border = BorderStroke(1.dp, StudioBorder)
                    ) {
                        Text(
                            text = "لا توجد ملفات مطابقة حالياً. اضغط «إضافة مجلد للبحث» واختر أي مجلد في هاتفك أو غيّر كلمة البحث.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.fileSearchResults.take(40).forEachIndexed { idx, entry ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("file_search_result_$idx"),
                                shape = RoundedCornerShape(10.dp),
                                color = StudioObsidianBg,
                                border = BorderStroke(1.dp, StudioBorder)
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = entry.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(modifier = Modifier.size(8.dp))
                                        Text(
                                            text = DeviceFileExplorer.formatSize(entry.sizeBytes),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ElectricCyan
                                        )
                                    }
                                    Text(
                                        text = "${entry.sourceLabel} · ${entry.relativePath}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    HorizontalDivider(color = StudioBorder.copy(alpha = 0.5f))
                                    Spacer(modifier = Modifier.height(6.dp))
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = { viewModel.createOpenFileIntent(entry)?.let { context.startActivity(it) } },
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("open_found_file_$idx")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.OpenInNew,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.size(4.dp))
                                            Text("فتح")
                                        }
                                        OutlinedButton(
                                            onClick = { viewModel.createShareFileIntent(entry)?.let { context.startActivity(it) } },
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("share_found_file_$idx")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Share,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.size(4.dp))
                                            Text("مشاركة")
                                        }
                                        if (entry.extension == "sf2") {
                                            OutlinedButton(
                                                onClick = { viewModel.loadFoundSf2(0, entry) },
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("load_found_sf2_$idx")
                                            ) {
                                                Text("تحميل في SF2 A", color = EmeraldMeter)
                                            }
                                        }
                                        if (entry.extension == "wav") {
                                            OutlinedButton(
                                                onClick = { viewModel.loadFoundWav(entry) },
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("load_found_wav_$idx")
                                            ) {
                                                Text("تحميل Wavetable", color = DubViolet)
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
    }

}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WorkletWebViewPanel(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pendingFileCallback by remember { mutableStateOf<android.webkit.ValueCallback<Array<android.net.Uri>>?>(null) }

    val webFileChooserLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val cb = pendingFileCallback
        pendingFileCallback = null
        if (cb != null) {
            cb.onReceiveValue(if (uris.isNotEmpty()) uris.toTypedArray() else null)
        }
    }

    BackHandler { onDismiss() }

    DisposableEffect(Unit) {
        onDispose {
            pendingFileCallback?.onReceiveValue(null)
            pendingFileCallback = null
            webViewRef?.let { wv ->
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.destroy()
            }
            webViewRef = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioObsidianBg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioSurface)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "AURA-MULTI v4.0 · WebAudio AudioWorklet",
                style = MaterialTheme.typography.titleSmall,
                color = ElectricCyan
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("close_worklet_dialog_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "إغلاق المعاينة",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }
        var webViewError by remember { mutableStateOf<String?>(null) }

        if (webViewError != null) {
            androidx.compose.foundation.layout.Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(StudioSurfaceElevated)
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = webViewError ?: "تعذر تشغيل معاينة WebView",
                    style = MaterialTheme.typography.bodyMedium,
                    color = WarmAmber
                )
            }
        } else {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .background(StudioSurfaceElevated),
                factory = { ctx ->
                    try {
                        WebView(ctx).apply {
                            setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = true
                            settings.allowContentAccess = true
                            settings.mediaPlaybackRequiresUserGesture = false
                            settings.cacheMode = WebSettings.LOAD_NO_CACHE
                            addJavascriptInterface(
                                object {
                                    @android.webkit.JavascriptInterface
                                    fun saveBase64File(fileName: String, mimeType: String, base64Data: String): String {
                                        return try {
                                            val bytes = android.util.Base64.decode(base64Data, android.util.Base64.DEFAULT)
                                            val cleanName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                                                val values = android.content.ContentValues().apply {
                                                    put(android.provider.MediaStore.Downloads.DISPLAY_NAME, cleanName)
                                                    put(android.provider.MediaStore.Downloads.MIME_TYPE, mimeType)
                                                    put(
                                                        android.provider.MediaStore.Downloads.RELATIVE_PATH,
                                                        "${android.os.Environment.DIRECTORY_DOWNLOADS}/AURA Studio"
                                                    )
                                                }
                                                val uri = ctx.contentResolver.insert(
                                                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                                    values
                                                )
                                                if (uri != null) {
                                                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                                                    "تم الحفظ في Downloads/AURA Studio/$cleanName"
                                                } else {
                                                    "تعذر إنشاء الملف"
                                                }
                                            } else {
                                                val out = java.io.File(ctx.cacheDir, cleanName)
                                                out.writeBytes(bytes)
                                                "تم الحفظ في ذاكرة التطبيق: ${out.name}"
                                            }
                                        } catch (e: Throwable) {
                                            "خطأ في الحفظ: ${e.message}"
                                        }
                                    }
                                },
                                "AndroidAuraBridge"
                            )
                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): WebResourceResponse? {
                                    val url = request?.url ?: return null
                                    if (url.host == "aura.local") {
                                        val assetPath = url.path?.trimStart('/') ?: return null
                                        return try {
                                            val stream = ctx.assets.open(assetPath)
                                            val mime = when {
                                                assetPath.endsWith(".html") -> "text/html"
                                                assetPath.endsWith(".js") -> "application/javascript"
                                                else -> "application/octet-stream"
                                            }
                                            WebResourceResponse(
                                                mime,
                                                "UTF-8",
                                                200,
                                                "OK",
                                                mapOf("Access-Control-Allow-Origin" to "*"),
                                                stream
                                            )
                                        } catch (_: Throwable) {
                                            WebResourceResponse(
                                                "text/plain",
                                                "UTF-8",
                                                404,
                                                "Not Found",
                                                emptyMap(),
                                                java.io.ByteArrayInputStream(ByteArray(0))
                                            )
                                        }
                                    }
                                    return super.shouldInterceptRequest(view, request)
                                }

                                override fun onRenderProcessGone(
                                    view: WebView?,
                                    detail: android.webkit.RenderProcessGoneDetail?
                                ): Boolean {
                                    webViewError = "توقفت عملية عرض WebView مؤقتاً — أغلق المعاينة وأعد فتحها أو صدّر ملف HTML."
                                    return true
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onShowFileChooser(
                                    webView: WebView?,
                                    filePathCallback: android.webkit.ValueCallback<Array<android.net.Uri>>?,
                                    fileChooserParams: FileChooserParams?
                                ): Boolean {
                                    pendingFileCallback?.onReceiveValue(null)
                                    pendingFileCallback = filePathCallback
                                    return try {
                                        webFileChooserLauncher.launch(arrayOf("*/*"))
                                        true
                                    } catch (_: Throwable) {
                                        pendingFileCallback = null
                                        filePathCallback?.onReceiveValue(null)
                                        false
                                    }
                                }
                            }
                            loadUrl("https://aura.local/web/aura_multi_worklet.html")
                            webViewRef = this
                        }
                    } catch (t: Throwable) {
                        webViewError = "WebView غير متاح على هذا الجهاز: ${t.message}"
                        android.view.View(ctx)
                    }
                }
            )
        }
    }
}
