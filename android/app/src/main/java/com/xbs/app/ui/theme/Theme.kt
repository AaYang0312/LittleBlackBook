package com.xbs.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object XbsColors {
    val BrandRed = Color(0xFFFF2442)
    val BrandRedSoft = Color(0xFFFFF0F2)
    val CollectGold = Color(0xFFFFB800)
    val RankGold = Color(0xFFFF9F1C)
    val RankSilver = Color(0xFF94A3B8)
    val RankBronze = Color(0xFFCD7F32)

    val CanvasBg = Color(0xFFF5F6F8)
    val CardWhite = Color(0xFFFFFFFF)
    val InputFill = Color(0xFFF2F3F5)
    val ImagePlaceholder = Color(0xFFF0F1F3)

    val TextPrimary = Color(0xFF1A1A1A)
    val TextSecondary = Color(0xFF666666)
    val TextMuted = Color(0xFF999999)
    val DividerLight = Color(0xFFEEEEEE)
}

private val LightScheme = lightColorScheme(
    primary = XbsColors.BrandRed,
    onPrimary = Color.White,
    primaryContainer = XbsColors.BrandRedSoft,
    onPrimaryContainer = XbsColors.BrandRed,
    secondary = XbsColors.TextSecondary,
    onSecondary = Color.White,
    background = XbsColors.CanvasBg,
    onBackground = XbsColors.TextPrimary,
    surface = XbsColors.CardWhite,
    onSurface = XbsColors.TextPrimary,
    surfaceVariant = XbsColors.InputFill,
    onSurfaceVariant = XbsColors.TextSecondary,
    outline = XbsColors.DividerLight,
    outlineVariant = XbsColors.DividerLight,
    error = Color(0xFFD93025),
)

private val XbsTypography = Typography(
    headlineMedium = TextStyle(
        fontSize = 24.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.Bold,
        color = XbsColors.TextPrimary,
    ),
    headlineSmall = TextStyle(
        fontSize = 20.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.Bold,
        color = XbsColors.TextPrimary,
    ),
    titleLarge = TextStyle(
        fontSize = 20.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.SemiBold,
        color = XbsColors.TextPrimary,
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
        color = XbsColors.TextPrimary,
    ),
    titleSmall = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
        color = XbsColors.TextPrimary,
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Normal,
        color = XbsColors.TextPrimary,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
        color = XbsColors.TextPrimary,
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Normal,
        color = XbsColors.TextSecondary,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
        color = XbsColors.TextSecondary,
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Normal,
        color = XbsColors.TextMuted,
    ),
)

private val XbsShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun XbsTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightScheme,
        typography = XbsTypography,
        shapes = XbsShapes,
        content = content,
    )
}
