package com.riyadm.appset.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.riyadm.appset.R
import com.riyadm.appset.data.ThemeMode

private val Light = lightColorScheme(
    primary = Color(0xFF0E6B4E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC9F0DB),
    onPrimaryContainer = Color(0xFF00301F),
    inversePrimary = Color(0xFF8CE0B8),
    secondary = Color(0xFF4A6356),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCEBE1),
    onSecondaryContainer = Color(0xFF14291F),
    tertiary = Color(0xFF7A5200),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE3B5),
    onTertiaryContainer = Color(0xFF3A2600),
    background = Color(0xFFF5F8F3),
    onBackground = Color(0xFF161D19),
    surface = Color(0xFFF5F8F3),
    onSurface = Color(0xFF161D19),
    surfaceVariant = Color(0xFFDFE6DF),
    onSurfaceVariant = Color(0xFF4A554E),
    surfaceTint = Color(0xFF0E6B4E),
    outline = Color(0xFF78857D),
    outlineVariant = Color(0xFFCBD4CC),
    surfaceBright = Color.White,
    surfaceDim = Color(0xFFD9DFD8),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFEDF2EB),
    surfaceContainerHigh = Color(0xFFE6ECE4),
    surfaceContainerHighest = Color(0xFFDFE6DD),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8CE0B8),
    onPrimary = Color(0xFF003825),
    primaryContainer = Color(0xFF0C5039),
    onPrimaryContainer = Color(0xFFC9F0DB),
    inversePrimary = Color(0xFF0E6B4E),
    secondary = Color(0xFFB3CCBD),
    onSecondary = Color(0xFF1F352A),
    secondaryContainer = Color(0xFF2A3D33),
    onSecondaryContainer = Color(0xFFD3E8DB),
    tertiary = Color(0xFFF5C26B),
    onTertiary = Color(0xFF412C00),
    tertiaryContainer = Color(0xFF5B3F05),
    onTertiaryContainer = Color(0xFFFFE3B5),
    background = Color(0xFF0E1512),
    onBackground = Color(0xFFE0E7E1),
    surface = Color(0xFF0E1512),
    onSurface = Color(0xFFE0E7E1),
    surfaceVariant = Color(0xFF3B463F),
    onSurfaceVariant = Color(0xFFB3BFB6),
    surfaceTint = Color(0xFF8CE0B8),
    outline = Color(0xFF86928A),
    outlineVariant = Color(0xFF38423C),
    surfaceBright = Color(0xFF343C37),
    surfaceDim = Color(0xFF0E1512),
    surfaceContainerLowest = Color(0xFF090F0C),
    surfaceContainerLow = Color(0xFF19211C),
    surfaceContainer = Color(0xFF1C2520),
    surfaceContainerHigh = Color(0xFF263029),
    surfaceContainerHighest = Color(0xFF313B34),
)

private fun ColorScheme.pureBlack() = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF121614),
    surfaceContainer = Color(0xFF161B18),
)

@OptIn(ExperimentalTextApi::class)
private val Figtree = FontFamily(
    listOf(400, 500, 600, 700).map { weight ->
        Font(R.font.figtree, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))
    },
)

private fun style(size: Int, line: Int, weight: Int, tracking: Double = 0.0) = TextStyle(
    fontFamily = Figtree,
    fontWeight = FontWeight(weight),
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp,
)

private val AppTypography = Typography(
    displaySmall = style(34, 40, 700, -0.6),
    headlineLarge = style(30, 36, 700, -0.5),
    headlineMedium = style(26, 32, 700, -0.4),
    headlineSmall = style(22, 28, 700, -0.3),
    titleLarge = style(20, 26, 600, -0.2),
    titleMedium = style(16, 22, 600),
    titleSmall = style(14, 20, 600),
    bodyLarge = style(16, 23, 400),
    bodyMedium = style(14, 20, 400),
    bodySmall = style(13, 18, 400),
    labelLarge = style(15, 20, 600),
    labelMedium = style(13, 16, 600),
    labelSmall = style(12, 16, 600),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun AppSetTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = false,
    pureBlack: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = isDark(mode)
    val base = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (dark) {
                dynamicDarkColorScheme(context)
            } else {
                // Cards need to stand out from the page in every palette.
                dynamicLightColorScheme(context).let { it.copy(background = it.surfaceContainer, surface = it.surfaceContainer, surfaceContainerLow = it.surfaceBright) }
            }
        }
        dark -> Dark
        else -> Light
    }
    MaterialTheme(
        colorScheme = if (dark && pureBlack) base.pureBlack() else base,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
