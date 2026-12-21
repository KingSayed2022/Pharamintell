package com.example.apqr.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R

object PqColors {
    val ClinicalNavy = Color(0xFF0F2942)
    val ClinicalNavySoft = Color(0xFF1A3D5C)
    val AnalyticalTeal = Color(0xFF0D7C8C)
    val AnalyticalTealDark = Color(0xFF095F6C)
    val AnalyticalTealTint = Color(0xFFE6F4F6)
    val PorcelainCanvas = Color(0xFFF5F7FA)
    val PureSurface = Color(0xFFFFFFFF)
    val SubtleSurface = Color(0xFFEEF2F6)
    val CrispBorder = Color(0xFFDDE3EC)
    val StrongBorder = Color(0xFFC5CEDB)

    val InkPrimary = Color(0xFF112031)
    val InkSecondary = Color(0xFF475569)
    val InkMuted = Color(0xFF64748B)

    val PassEmerald = Color(0xFF15803D)
    val PassEmeraldTint = Color(0xFFECFDF3)
    val PassEmeraldBorder = Color(0xFFBBF7D0)

    val WarnAmber = Color(0xFFB45309)
    val WarnAmberTint = Color(0xFFFFFBEB)
    val WarnAmberBorder = Color(0xFFFDE68A)

    val FailCrimson = Color(0xFFB91C1C)
    val FailCrimsonTint = Color(0xFFFEF2F2)
    val FailCrimsonBorder = Color(0xFFFECACA)

    val InfoSlateBlue = Color(0xFF1E40AF)
    val InfoSlateTint = Color(0xFFEFF6FF)

    val ChartPurple = Color(0xFF6D28D9)
}

val PqDisplayFont = FontFamily(
    Font(R.font.space_grotesk, FontWeight.Normal),
    Font(R.font.space_grotesk, FontWeight.Medium),
    Font(R.font.space_grotesk, FontWeight.SemiBold),
    Font(R.font.space_grotesk, FontWeight.Bold)
)

val PqBodyFont = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans, FontWeight.Bold)
)

val PqMonoFont = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
    Font(R.font.jetbrains_mono, FontWeight.Medium),
    Font(R.font.jetbrains_mono, FontWeight.SemiBold),
    Font(R.font.jetbrains_mono, FontWeight.Bold)
)

private val PharmaQlinesLightColorScheme = lightColorScheme(
    primary = PqColors.AnalyticalTeal,
    onPrimary = Color.White,
    primaryContainer = PqColors.AnalyticalTealTint,
    onPrimaryContainer = PqColors.ClinicalNavy,
    secondary = PqColors.ClinicalNavy,
    onSecondary = Color.White,
    secondaryContainer = PqColors.SubtleSurface,
    onSecondaryContainer = PqColors.ClinicalNavy,
    tertiary = PqColors.PassEmerald,
    onTertiary = Color.White,
    tertiaryContainer = PqColors.PassEmeraldTint,
    onTertiaryContainer = PqColors.PassEmerald,
    background = PqColors.PorcelainCanvas,
    onBackground = PqColors.InkPrimary,
    surface = PqColors.PureSurface,
    onSurface = PqColors.InkPrimary,
    surfaceVariant = PqColors.SubtleSurface,
    onSurfaceVariant = PqColors.InkSecondary,
    outline = PqColors.CrispBorder,
    outlineVariant = PqColors.StrongBorder,
    error = PqColors.FailCrimson,
    onError = Color.White,
    errorContainer = PqColors.FailCrimsonTint,
    onErrorContainer = PqColors.FailCrimson
)

val PharmaQlinesTypography = Typography(
    displaySmall = TextStyle(fontFamily = PqDisplayFont, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontFamily = PqDisplayFont, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.25).sp),
    headlineSmall = TextStyle(fontFamily = PqDisplayFont, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp),
    titleLarge = TextStyle(fontFamily = PqDisplayFont, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp),
    titleMedium = TextStyle(fontFamily = PqBodyFont, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp),
    titleSmall = TextStyle(fontFamily = PqBodyFont, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp),
    bodyLarge = TextStyle(fontFamily = PqBodyFont, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodyMedium = TextStyle(fontFamily = PqBodyFont, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp),
    bodySmall = TextStyle(fontFamily = PqBodyFont, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = PqBodyFont, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 16.sp),
    labelMedium = TextStyle(fontFamily = PqBodyFont, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.2.sp),
    labelSmall = TextStyle(fontFamily = PqMonoFont, fontWeight = FontWeight.Medium, fontSize = 10.sp, lineHeight = 12.sp, letterSpacing = 0.3.sp)
)

val PharmaQlinesShapes = Shapes(
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

@Composable
fun PharmaQlinesTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = PharmaQlinesLightColorScheme,
        typography = PharmaQlinesTypography,
        shapes = PharmaQlinesShapes,
        content = content
    )
}
