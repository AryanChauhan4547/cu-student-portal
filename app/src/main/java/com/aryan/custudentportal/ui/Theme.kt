package com.aryan.custudentportal.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.aryan.custudentportal.R

/* Design system: true dark-black interface with deep CU-red accent (original
   palette, no official logos/artwork), warm amber sparingly, semantic green/amber. */
object Palette {
    val Ink = Color(0xFF050505); val InkCard = Color(0xFF141414); val InkLine = Color(0xFF2A2A2A)
    val Paper = Color(0xFFF6F1E7); val PaperCard = Color(0xFFFFFCF4); val PaperLine = Color(0xFFE3D9C6)
    val BrandRed = Color(0xFFB3001B); val BrandRedBright = Color(0xFFF2555A)
    val Amber = Color(0xFFC9A227); val AmberSoft = Color(0xFFE3C878)
    val Green = Color(0xFF3E9B6B); val Red = Color(0xFFC0534A); val Orange = Color(0xFFC97E2C)
    val Blue = Color(0xFF4A7FA5)
}

val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_regular, FontWeight.Medium),
    Font(R.font.inter_regular, FontWeight.SemiBold),
    Font(R.font.inter_regular, FontWeight.Bold)
)

private val DarkColors = darkColorScheme(
    primary = Palette.BrandRed, onPrimary = Color.White,
    secondary = Palette.Amber, onSecondary = Palette.Ink,
    background = Palette.Ink, onBackground = Color(0xFFF5F5F5),
    surface = Palette.InkCard, onSurface = Color(0xFFF5F5F5),
    surfaceVariant = Color(0xFF1F1F1F), onSurfaceVariant = Color(0xFFB8B8B8),
    outline = Palette.InkLine, error = Palette.Red
)
private val LightColors = lightColorScheme(
    primary = Palette.BrandRed, onPrimary = Color.White,
    secondary = Color(0xFF9A7B14), onSecondary = Color.White,
    background = Palette.Paper, onBackground = Color(0xFF1C2228),
    surface = Palette.PaperCard, onSurface = Color(0xFF1C2228),
    surfaceVariant = Color(0xFFEEE5D2), onSurfaceVariant = Color(0xFF5C665F),
    outline = Palette.PaperLine, error = Palette.Red
)

private val Type = Typography(
    displaySmall = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.4).sp),
    headlineSmall = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 27.sp),
    titleLarge = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp),
    titleMedium = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 12.5.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
    labelMedium = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 12.sp),
    labelSmall = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 11.sp)
)

@Composable
fun CuTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, typography = Type, content = content)
}
