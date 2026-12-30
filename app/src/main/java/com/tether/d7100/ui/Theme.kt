package com.tether.d7100.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Ink = Color(0xFF1D1D1F)
val Sub = Color(0xFF6E6E73)
val Bg = Color(0xFFF5F5F7)
val Card = Color(0xFFFFFFFF)
val Hair = Color(0xFFE5E5EA)
val Field = Color(0xFFF2F2F7)
val Blue = Color(0xFF0071E3)
val Green = Color(0xFF34C759)
val Red = Color(0xFFFF3B30)
val Orange = Color(0xFFFF9500)
val Purple = Color(0xFFAF52DE)

/** Centred content column width used by every page (keeps wide screens from stretching cards). */
val ContentMaxWidth = 560.dp

private val TetherColors = lightColorScheme(
    primary = Blue,
    onPrimary = Color.White,
    background = Bg,
    onBackground = Ink,
    surface = Card,
    onSurface = Ink,
    surfaceVariant = Field,
    onSurfaceVariant = Sub,
    outline = Hair,
    error = Red
)

private val TetherType = Typography(
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 16.sp, color = Ink),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp, color = Ink),
    bodySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 12.sp, color = Sub),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Ink)
)

@Composable
fun TetherTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = TetherColors,
        typography = TetherType,
        content = content
    )
}
