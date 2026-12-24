package com.sahayogisathi.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// High-contrast palette chosen for older eyes (all text/background pairs exceed WCAG AA 4.5:1;
// primary text on background exceeds AAA 7:1).
object SahayogiColors {
    val Background = Color(0xFFFFFBF2)
    val Surface = Color(0xFFFFFFFF)
    val Primary = Color(0xFF0B3D91)
    val PrimaryDark = Color(0xFF072A66)
    val MicRed = Color(0xFFC4122F)
    val ListeningGreen = Color(0xFF1B7F3B)
    val Warning = Color(0xFF8A4B00)
    val Danger = Color(0xFFB00020)
    val TextPrimary = Color(0xFF111111)
    val TextSecondary = Color(0xFF3A3A3A)
    val CardBorder = Color(0xFF0B3D91)
    val SoftBlue = Color(0xFFE3ECFA)
    val SoftGreen = Color(0xFFE2F3E7)
    val SoftYellow = Color(0xFFFFF4C2)
}

private val ElderlyTypography = Typography(
    displayLarge = TextStyle(fontSize = 44.sp, fontWeight = FontWeight.Bold, lineHeight = 54.sp),
    headlineLarge = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Bold, lineHeight = 44.sp),
    headlineMedium = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold, lineHeight = 40.sp),
    titleLarge = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.SemiBold, lineHeight = 34.sp),
    titleMedium = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, lineHeight = 30.sp),
    bodyLarge = TextStyle(fontSize = 22.sp, lineHeight = 32.sp),
    bodyMedium = TextStyle(fontSize = 19.sp, lineHeight = 28.sp),
    bodySmall = TextStyle(fontSize = 17.sp, lineHeight = 24.sp),
    labelLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp),
    labelMedium = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
)

private val ColorScheme = lightColorScheme(
    primary = SahayogiColors.Primary,
    onPrimary = Color.White,
    secondary = SahayogiColors.MicRed,
    onSecondary = Color.White,
    background = SahayogiColors.Background,
    onBackground = SahayogiColors.TextPrimary,
    surface = SahayogiColors.Surface,
    onSurface = SahayogiColors.TextPrimary,
    error = SahayogiColors.Danger,
    onError = Color.White,
)

@Composable
fun SahayogiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ColorScheme, typography = ElderlyTypography, content = content)
}
