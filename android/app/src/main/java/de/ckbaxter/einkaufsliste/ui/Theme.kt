package de.ckbaxter.einkaufsliste.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF2E7D5B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3EBDE),
    onPrimaryContainer = Color(0xFF0E3B28),
    secondary = Color(0xFF4F6358),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD9E7DF),
    onSecondaryContainer = Color(0xFF14281E),
    tertiary = Color(0xFF0D47A1),
    tertiaryContainer = Color(0xFFE3EEF9),
    onTertiaryContainer = Color(0xFF0D47A1),
    background = Color(0xFFF6F7F4),
    onBackground = Color(0xFF1B1F1C),
    surface = Color(0xFFF6F7F4),
    onSurface = Color(0xFF1B1F1C),
    surfaceVariant = Color(0xFFE3E8E2),
    onSurfaceVariant = Color(0xFF4A524C),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFF0F3EE),
    surfaceContainerHighest = Color(0xFFE7EBE5),
    outline = Color(0xFF727A74),
    outlineVariant = Color(0xFFDDE2DB),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF7FD3A8),
    onPrimary = Color(0xFF00391F),
    primaryContainer = Color(0xFF1F5A40),
    onPrimaryContainer = Color(0xFFC9F0DB),
    secondary = Color(0xFFB6CCBF),
    onSecondary = Color(0xFF22352B),
    secondaryContainer = Color(0xFF2F4438),
    onSecondaryContainer = Color(0xFFD5E8DD),
    tertiary = Color(0xFFA8CBFF),
    tertiaryContainer = Color(0xFF1B3A5C),
    onTertiaryContainer = Color(0xFFCFE2FF),
    background = Color(0xFF121412),
    onBackground = Color(0xFFEEF1EC),
    surface = Color(0xFF121412),
    onSurface = Color(0xFFEEF1EC),
    surfaceVariant = Color(0xFF3A403C),
    onSurfaceVariant = Color(0xFFB4BDB6),
    surfaceContainerLowest = Color(0xFF0D0F0D),
    surfaceContainerLow = Color(0xFF1E211F),
    surfaceContainer = Color(0xFF1E211F),
    surfaceContainerHigh = Color(0xFF282C29),
    surfaceContainerHighest = Color(0xFF333834),
    outline = Color(0xFF8A938C),
    outlineVariant = Color(0xFF333834),
)

@Composable
fun AppTheme(dark: Boolean, content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
