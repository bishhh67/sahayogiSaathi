package com.example.sahayogi_sathi.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = SathiTealLight,
    onPrimary = Color(0xFF00382F),
    primaryContainer = SathiTealDark,
    onPrimaryContainer = SathiTealContainer,
    secondary = SathiAmberLight,
    onSecondary = Color(0xFF4F1C00),
    secondaryContainer = Color(0xFF6B2A00),
    onSecondaryContainer = SathiAmberContainer,
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceMuted,
)

private val LightColorScheme = lightColorScheme(
    primary = SathiTeal,
    onPrimary = Color.White,
    primaryContainer = SathiTealContainer,
    onPrimaryContainer = Color(0xFF052E27),
    secondary = SathiAmber,
    onSecondary = Color.White,
    secondaryContainer = SathiAmberContainer,
    onSecondaryContainer = Color(0xFF3E1500),
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceMuted,
)

@Composable
fun Sahayogi_sathiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content,
    )
}
