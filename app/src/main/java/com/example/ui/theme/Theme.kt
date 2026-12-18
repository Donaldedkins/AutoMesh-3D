package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val AutoMeshDarkColorScheme =
  darkColorScheme(
    primary = CyanPrimary,
    onPrimary = CyanOnPrimary,
    primaryContainer = CyanContainer,
    onPrimaryContainer = CyanOnContainer,
    secondary = AmberSecondary,
    onSecondary = AmberOnSecondary,
    secondaryContainer = AmberContainer,
    onSecondaryContainer = AmberOnContainer,
    tertiary = EmeraldTertiary,
    onTertiary = EmeraldOnTertiary,
    tertiaryContainer = EmeraldContainer,
    onTertiaryContainer = EmeraldOnContainer,
    background = CarbonBackground,
    onBackground = TextPrimary,
    surface = GunmetalSurface,
    onSurface = TextPrimary,
    surfaceVariant = GunmetalElevated,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = CarbonBackground,
    surfaceContainerLow = GunmetalSurface,
    surfaceContainer = GunmetalElevated,
    surfaceContainerHigh = GunmetalHighest,
    outline = OutlineSubtle,
    error = ErrorRed,
    errorContainer = ErrorContainer,
  )

@Composable
fun AutoMeshTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = AutoMeshDarkColorScheme,
    typography = AppTypography,
    content = content,
  )
}
