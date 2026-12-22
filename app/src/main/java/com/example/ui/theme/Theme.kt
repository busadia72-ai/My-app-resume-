package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val StudioDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = StudioObsidianBg,
    primaryContainer = ElectricCyanContainer,
    onPrimaryContainer = StudioTextPrimary,
    secondary = DubViolet,
    onSecondary = StudioObsidianBg,
    secondaryContainer = DubVioletContainer,
    onSecondaryContainer = StudioTextPrimary,
    tertiary = WarmAmber,
    onTertiary = StudioObsidianBg,
    tertiaryContainer = WarmAmberContainer,
    onTertiaryContainer = StudioTextPrimary,
    background = StudioObsidianBg,
    onBackground = StudioTextPrimary,
    surface = StudioSurface,
    onSurface = StudioTextPrimary,
    surfaceVariant = StudioSurfaceElevated,
    onSurfaceVariant = StudioTextMuted,
    outline = StudioBorder,
    error = SignalCrimson,
    onError = StudioTextPrimary
)

private val StudioShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp)
)

@Composable
fun AuraStudioTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = StudioDarkColorScheme,
        typography = Typography,
        shapes = StudioShapes,
        content = content
    )
}
