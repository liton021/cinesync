package com.liton.cinesync.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.liton.cinesync.R

private val CinesyncColors = darkColorScheme(
    primary = Violet,
    onPrimary = Ink,
    primaryContainer = VioletDeep,
    onPrimaryContainer = Lilac,
    secondary = Coral,
    onSecondary = Ink,
    tertiary = Mint,
    onTertiary = Ink,
    background = Ink,
    onBackground = TextPrimary,
    surface = InkRaised,
    onSurface = TextPrimary,
    surfaceVariant = InkCard,
    onSurfaceVariant = TextSecondary,
    outline = InkBorder,
    error = Coral,
    onError = Ink,
)

// A single variable font keeps all weights available offline.
@OptIn(ExperimentalTextApi::class)
private val Jakarta = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold)
        .map { weight ->
            Font(
                R.font.plus_jakarta_sans,
                weight = weight,
                variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
            )
        },
)

object CineType {
    private fun style(size: Int, height: Int, weight: FontWeight, tracking: Float = 0f) = TextStyle(
        fontFamily = Jakarta, fontWeight = weight, fontSize = size.sp,
        lineHeight = height.sp, letterSpacing = tracking.sp,
    )

    val Display = style(40, 47, FontWeight.ExtraBold, -1.5f)
    val H1 = style(29, 36, FontWeight.ExtraBold, -0.9f)
    val H2 = style(19, 26, FontWeight.Bold, -0.45f)
    val Body = style(15, 22, FontWeight.Normal)
    val Label = style(16, 22, FontWeight.Bold, -0.2f)
    val Caption = style(13, 19, FontWeight.Medium)
    val Code = style(17, 23, FontWeight.Bold, 1.6f)
}

private val TypeScale = Typography(
    headlineMedium = CineType.H1, titleLarge = CineType.H2, titleMedium = CineType.Label,
    bodyLarge = CineType.Body, bodyMedium = CineType.Body, bodySmall = CineType.Caption,
    labelLarge = CineType.Label, labelMedium = CineType.Caption,
)

@Composable
fun CinesyncTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CinesyncColors,
        typography = TypeScale,
        content = content,
    )
}
