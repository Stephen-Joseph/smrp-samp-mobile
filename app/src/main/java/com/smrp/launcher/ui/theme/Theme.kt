package com.smrp.launcher.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val LauncherDarkColorScheme = darkColorScheme(
    primary = AccentOrange,
    onPrimary = TextPrimary,
    secondary = AccentBlue,
    onSecondary = DarkBackground,
    tertiary = AccentAmber,
    background = DarkBackground,
    onBackground = TextPrimary,
    surface = CardSurface,
    onSurface = TextPrimary,
    surfaceVariant = CardSurfaceElevated,
    onSurfaceVariant = TextSecondary,
    outline = CardBorder,
    error = OfflineRed,
    onError = TextPrimary
)

@Composable
fun SMRPLauncherTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LauncherDarkColorScheme,
        typography = LauncherTypography,
        content = content
    )
}
