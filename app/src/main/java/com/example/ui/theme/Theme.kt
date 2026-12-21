package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val InstitutionalDarkScheme = darkColorScheme(
    primary = GoldPrimary,
    onPrimary = GoldDarkText,
    primaryContainer = GoldContainer,
    onPrimaryContainer = GoldContainerText,
    secondary = SignalCyan,
    onSecondary = ObsidianBg,
    secondaryContainer = SignalCyanContainer,
    onSecondaryContainer = SignalCyanText,
    tertiary = EmeraldOk,
    onTertiary = ObsidianBg,
    tertiaryContainer = EmeraldContainer,
    onTertiaryContainer = EmeraldText,
    error = CrimsonError,
    onError = ObsidianBg,
    errorContainer = CrimsonContainer,
    onErrorContainer = CrimsonText,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = CarbonSurface,
    onSurface = TextPrimary,
    surfaceVariant = SteelCard,
    onSurfaceVariant = TextSecondary,
    outline = HairlineBorder,
    outlineVariant = SlateElevated
)

private val InstitutionalShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun MetaSmcTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = InstitutionalDarkScheme,
        typography = AppTypography,
        shapes = InstitutionalShapes,
        content = content
    )
}
