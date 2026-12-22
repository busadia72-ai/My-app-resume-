package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Piano
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.StudioTab
import com.example.ui.StudioViewModel
import com.example.ui.components.LocalOpenWorkletPreview
import com.example.ui.components.LocalShowPicker
import com.example.ui.components.PickerSheetData
import com.example.ui.components.TelemetryHeaderBar
import com.example.ui.screens.FxExportScreen
import com.example.ui.screens.PadsScreen
import com.example.ui.screens.RiddimBrainScreen
import com.example.ui.screens.SamplerSynthScreen
import com.example.ui.screens.WorkletWebViewPanel
import com.example.ui.theme.AuraStudioTheme
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioObsidianBg
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated

class MainActivity : ComponentActivity() {
    private val viewModel: StudioViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
            try {
                window.setSustainedPerformanceMode(true)
            } catch (_: Throwable) {
            }
        }
        enableEdgeToEdge()
        setContent {
            AuraStudioTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    AuraStudioRoot(viewModel = viewModel)
                }
            }
        }
    }
}

private fun StudioTab.icon(): ImageVector = when (this) {
    StudioTab.PLAY -> Icons.Default.Piano
    StudioTab.SAMPLER -> Icons.Default.GraphicEq
    StudioTab.RIDDIM -> Icons.Default.GridView
    StudioTab.FX -> Icons.Default.Tune
}

private fun StudioTab.testTag(): String = when (this) {
    StudioTab.PLAY -> "nav_play"
    StudioTab.SAMPLER -> "nav_sampler"
    StudioTab.RIDDIM -> "nav_riddim"
    StudioTab.FX -> "nav_fx"
}

@Composable
fun AuraStudioRoot(viewModel: StudioViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    var activePicker by remember { mutableStateOf<PickerSheetData?>(null) }
    var showWorkletPreview by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> viewModel.onAppBackground()
                Lifecycle.Event.ON_RESUME -> viewModel.onAppForeground()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (activePicker != null) {
        BackHandler { activePicker = null }
    } else if (!showWorkletPreview && state.currentTab != StudioTab.PLAY) {
        BackHandler { viewModel.selectTab(StudioTab.PLAY) }
    }

    CompositionLocalProvider(
        LocalShowPicker provides { req -> activePicker = req },
        LocalOpenWorkletPreview provides { showWorkletPreview = true }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(StudioObsidianBg)
        ) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize()
            ) {
                val isWideLayout = maxWidth >= 600.dp

                if (isWideLayout) {
                    Scaffold(
                        containerColor = StudioObsidianBg,
                        contentWindowInsets = WindowInsets.safeDrawing
                    ) { innerPadding ->
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        ) {
                            NavigationRail(
                                containerColor = StudioSurface,
                                modifier = Modifier.fillMaxHeight()
                            ) {
                                Spacer(modifier = Modifier.height(12.dp))
                                StudioTab.entries.forEach { tab ->
                                    val selected = state.currentTab == tab
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = { viewModel.selectTab(tab) },
                                        icon = { Icon(tab.icon(), contentDescription = tab.titleAr) },
                                        label = { Text(tab.titleAr, style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.testTag(tab.testTag()),
                                        colors = NavigationRailItemDefaults.colors(
                                            selectedIconColor = ElectricCyan,
                                            selectedTextColor = ElectricCyan,
                                            indicatorColor = StudioSurfaceElevated
                                        )
                                    )
                                }
                            }

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Column(modifier = Modifier.widthIn(max = 900.dp)) {
                                    TelemetryHeaderBar(telemetry = telemetry)
                                    Spacer(modifier = Modifier.height(10.dp))
                                    ActiveTabContent(
                                        state = state,
                                        telemetry = telemetry,
                                        viewModel = viewModel,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Scaffold(
                        containerColor = StudioObsidianBg,
                        contentWindowInsets = WindowInsets.safeDrawing,
                        bottomBar = {
                            NavigationBar(
                                containerColor = StudioSurface,
                                windowInsets = WindowInsets.navigationBars
                            ) {
                                StudioTab.entries.forEach { tab ->
                                    val selected = state.currentTab == tab
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { viewModel.selectTab(tab) },
                                        icon = { Icon(tab.icon(), contentDescription = tab.titleAr) },
                                        label = { Text(tab.titleAr, style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.testTag(tab.testTag()),
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = ElectricCyan,
                                            selectedTextColor = ElectricCyan,
                                            indicatorColor = StudioSurfaceElevated
                                        )
                                    )
                                }
                            }
                        }
                    ) { innerPadding ->
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            TelemetryHeaderBar(telemetry = telemetry)
                            Spacer(modifier = Modifier.height(10.dp))
                            ActiveTabContent(
                                state = state,
                                telemetry = telemetry,
                                viewModel = viewModel,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // In-root Picker Overlay (avoids Android Pop-Up Window / BLASTBufferQueue dtor leaks)
            activePicker?.let { picker ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.65f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { activePicker = null }
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 460.dp)
                            .heightIn(max = 460.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {},
                        shape = RoundedCornerShape(16.dp),
                        color = StudioSurface,
                        border = BorderStroke(1.dp, StudioBorder)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = picker.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = ElectricCyan
                                )
                                IconButton(
                                    onClick = { activePicker = null },
                                    modifier = Modifier.testTag("picker_close_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "إغلاق القائمة",
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            HorizontalDivider(color = StudioBorder)
                            Spacer(modifier = Modifier.height(6.dp))
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                itemsIndexed(picker.labels) { idx, label ->
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("picker_option_$idx")
                                            .clickable {
                                                activePicker = null
                                                picker.onSelectIndex(idx)
                                            },
                                        shape = RoundedCornerShape(8.dp),
                                        color = StudioSurfaceElevated
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                            contentAlignment = Alignment.CenterStart
                                        ) {
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // In-root Full-screen Worklet WebView Overlay
            if (showWorkletPreview) {
                WorkletWebViewPanel(onDismiss = { showWorkletPreview = false })
            }
        }
    }
}

@Composable
private fun ActiveTabContent(
    state: com.example.ui.StudioUiState,
    telemetry: com.example.audio.core.AudioTelemetry,
    viewModel: StudioViewModel,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxWidth()) {
        when (state.currentTab) {
            StudioTab.PLAY -> PadsScreen(state = state, viewModel = viewModel)
            StudioTab.SAMPLER -> SamplerSynthScreen(state = state, viewModel = viewModel)
            StudioTab.RIDDIM -> RiddimBrainScreen(state = state, telemetry = telemetry, viewModel = viewModel)
            StudioTab.FX -> FxExportScreen(state = state, telemetry = telemetry, viewModel = viewModel)
        }
    }
}
